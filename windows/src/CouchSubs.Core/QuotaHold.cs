// SPDX-License-Identifier: AGPL-3.0-only

using System.Collections.Concurrent;
using System.Globalization;

namespace CouchSubs.Core;

/// <summary>
/// Yapay zekâ hizmetinin "kota doldu" (QuotaExceeded) beklemesi; hizmet ve anahtar başına uygulama genelinde ortak
/// olabilir (<see cref="Shared"/>). Android: translation/QuotaHold.kt, Mac/iPhone: CouchSubsCore/QuotaHold.swift ile aynı.
/// CS-5KWE5M: Gemini'nin ücretsiz günlük kotası dolunca uygulama hizmeti dakikada bir yeniden deniyordu (2,5 saatte 53
/// kez 429); her denemede o satır 429 yanıtını bekleyip ancak sonra yedek motora düşüyordu. Şimdi:
/// <list type="bullet">
/// <item>Hata gövdesi günlük kotayı söylüyorsa (Gemini QuotaFailure quotaId "…PerDay…") hizmet bir sonraki Pasifik gece
/// yarısına (Google'ın günlük kotayı sıfırladığı an; Türkiye'de kışın 11:00, yazın 10:00) + <see cref="ResetMargin"/>
/// kadar denenmez.</item>
/// <item>Gövde türü söylemiyorsa ("Resource has been exhausted (e.g. check quota)") bekleme her ardışık kota hatasında
/// ikiye katlanır: 1, 2, 4, 8, en çok 15 dk. Aynı günlükte arada başarılı yanıt da vardı; türü bilinmeyen 429'u bütün
/// güne yaymak gereksiz yere hizmetten vazgeçmek olurdu.</item>
/// <item>Hizmet bir kez çevirince bekleme ve sayaç sıfırlanır.</item>
/// </list>
/// Dakikalık sınır buraya gelmez: o <c>AiRateLimit</c> ile kısa bekler.
/// </summary>
public sealed class QuotaHold
{
    /// <summary>Türü bilinmeyen ilk kota hatasından sonraki bekleme (eski davranış: bir dakika).</summary>
    public static readonly TimeSpan FirstPause = TimeSpan.FromMinutes(1);
    /// <summary>Türü bilinmeyen kota hatasında en uzun bekleme.</summary>
    public static readonly TimeSpan MaxPause = TimeSpan.FromMinutes(15);
    /// <summary>Pasifik gece yarısından sonra saat farkı ve sıfırlama gecikmesi için pay.</summary>
    public static readonly TimeSpan ResetMargin = TimeSpan.FromMinutes(2);

    private static readonly ConcurrentDictionary<string, QuotaHold> Registry = new(StringComparer.Ordinal);
    private static readonly Lazy<TimeZoneInfo?> Pacific = new(FindPacific);

    private readonly object gate = new();
    private DateTimeOffset until = DateTimeOffset.MinValue;
    private int streak;

    /// <summary>Beklemenin bittiği an; bekleme yoksa <see cref="DateTimeOffset.MinValue"/>.</summary>
    public DateTimeOffset Until
    {
        get { lock (gate) return until; }
    }

    /// <summary>Ardışık kota hatası sayısı (başarılı yanıtta sıfırlanır).</summary>
    public int Streak
    {
        get { lock (gate) return streak; }
    }

    /// <summary>Kota hatası: beklemenin bittiği an döner. <paramref name="daily"/>: hata gövdesi günlük kotayı söylüyor.</summary>
    public DateTimeOffset NoteQuota(bool daily, DateTimeOffset now)
    {
        lock (gate)
        {
            streak++;
            until = daily ? NextPacificMidnight(now) + ResetMargin : now + PauseFor(streak);
            return until;
        }
    }

    /// <summary>Hizmet çevirdi: bekleme ve sayaç sıfırlanır.</summary>
    public void NoteSuccess()
    {
        lock (gate)
        {
            streak = 0;
            until = DateTimeOffset.MinValue;
        }
    }

    /// <summary><paramref name="streak"/>. ardışık kota hatasından sonraki bekleme: 1, 2, 4, 8, 15, 15… dk.</summary>
    public static TimeSpan PauseFor(int streak)
    {
        var pause = FirstPause;
        for (var i = 1; i < Math.Min(streak, 8); i++) pause += pause;
        return pause < MaxPause ? pause : MaxPause;
    }

    /// <summary><paramref name="now"/>'dan sonraki ilk Pasifik gece yarısı (yaz/kış saati dahil).</summary>
    public static DateTimeOffset NextPacificMidnight(DateTimeOffset now)
    {
        if (Pacific.Value is { } zone)
        {
            var local = TimeZoneInfo.ConvertTime(now, zone);
            var midnight = local.Date.AddDays(1);
            return new DateTimeOffset(midnight, zone.GetUtcOffset(midnight));
        }
        // Saat dilimi bilgisi yoksa ABD kuralı: UTC-8, Mart'ın 2. pazarından Kasım'ın 1. pazarına UTC-7.
        var utc = DateTime.SpecifyKind(now.UtcDateTime, DateTimeKind.Unspecified);
        var date = (utc + UsOffset(utc.AddHours(-8))).Date.AddDays(1);
        return new DateTimeOffset(date, UsOffset(date));
    }

    private static TimeSpan UsOffset(DateTime pacificLocal)
    {
        var year = pacificLocal.Year;
        var start = NthSunday(year, 3, 2).AddHours(2);
        var end = NthSunday(year, 11, 1).AddHours(2);
        return pacificLocal >= start && pacificLocal < end ? TimeSpan.FromHours(-7) : TimeSpan.FromHours(-8);
    }

    private static DateTime NthSunday(int year, int month, int n)
    {
        var first = new DateTime(year, month, 1);
        var offset = ((int)DayOfWeek.Sunday - (int)first.DayOfWeek + 7) % 7;
        return first.AddDays(offset + 7 * (n - 1));
    }

    private static TimeZoneInfo? FindPacific()
    {
        foreach (var id in new[] { "America/Los_Angeles", "Pacific Standard Time" })
        {
            try { return TimeZoneInfo.FindSystemTimeZoneById(id); }
            catch (Exception error) when (error is TimeZoneNotFoundException or InvalidTimeZoneException) { }
        }
        return null;
    }

    /// <summary>Günlük satırı (Android ve Mac/iPhone ile aynı metin); saat bu bilgisayarın saat diliminde.</summary>
    public static string LogLine(string name, bool daily, int streak, DateTimeOffset until, TimeZoneInfo? zone = null)
    {
        var kind = daily ? "günlük kota doldu" : streak > 1 ? $"kota doldu ({streak}. kez üst üste)" : "kota doldu";
        var clock = TimeZoneInfo.ConvertTime(until, zone ?? TimeZoneInfo.Local).ToString("HH:mm", CultureInfo.InvariantCulture);
        return $"çeviri: {name} {kind}, yedek motor kullanılıyor (yeniden deneme {clock})";
    }

    /// <summary>Hizmet ve anahtar için ortak bekleme; anahtar kayıtta açık tutulmaz.</summary>
    public static QuotaHold Shared(AiProvider provider, string apiKey)
    {
        var keyHash = Convert.ToHexString(System.Security.Cryptography.SHA256.HashData(
            System.Text.Encoding.UTF8.GetBytes(apiKey.Trim())));
        return Registry.GetOrAdd($"{provider}:{keyHash}", _ => new QuotaHold());
    }
}
