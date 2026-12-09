// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core.LgTv;

/// <summary>
/// Android TV'nin adresi değişince altyazı akışına bağlanan TV uygulamasından yeni adresi öğrenme (#1757; Mac/iPhone
/// <c>AndroidTVFollow</c>, Android <c>AndroidTvFollow</c> ile aynı kural).
/// </summary>
/// <remarks>
/// CS-SZ4Q7R: modem Android TV'ye yeni adres verdi (.100 → .101), eski adresi PS5 aldı. Kayıtlı .100'e ADB (5555) bağlantısı
/// reddediliyordu; reddetme "adreste bir cihaz var" sayıldığı için TV ağda hiç aranmıyordu (<see cref="TvReach"/>). TV
/// uygulaması yeni adresten altyazı akışına bağlansa da "başka TV" sayılıyor, kayıt güncellenmiyordu. Kural: kayıtlı TV
/// Android TV iken başka adresten TV uygulaması bağlanırsa ve kayıtlı adreste ADB bağlantı kabul etmiyorsa, bağlanan
/// adresteki cihaz Android TV olarak tanınırsa (Cast cihaz tanımı ya da açık ADB) kayıt o adrese taşınır. Kimlik (Cast UUID)
/// iki tarafta da biliniyorsa eşleşmesi gerekir; bilinmiyorsa ağda (kayıtlı adres dışında) başka Android TV olmamalıdır. Son
/// dakikalarda kayıtsız iki farklı adresten TV uygulaması bağlandıysa (iki Android TV) değiştirilmez.
/// </remarks>
public static class AndroidTvFollow
{
    /// <summary>ADB'nin ağ üzerinden hata ayıklama kapısı.</summary>
    public const int AdbPort = 5555;

    /// <summary>Kayıtsız adreslerden gelen bağlantıların hatırlandığı süre.</summary>
    public static readonly TimeSpan RecentWindow = TimeSpan.FromMinutes(10);

    /// <summary>Aynı adres için en çok bu sıklıkla bakılır.</summary>
    public static readonly TimeSpan CheckInterval = TimeSpan.FromMinutes(1);

    /// <summary>"Android TV yeni adreste: eski → yeni (UUID ile)".</summary>
    public static string MovedLine(string oldHost, string newHost, TvMatch how) =>
        $"Android TV yeni adreste: {oldHost} → {newHost} ({TvIdentity.Describe(how)})";

    /// <summary>
    /// Ağa çıkmadan önceki ön koşul: kayıtlı TV Android TV, bağlanan adres kayıtlı adres değil ve son dakikalarda kayıtsız
    /// başka bir adresten TV uygulaması bağlanmamış.
    /// </summary>
    public static bool WorthChecking(LgTv? saved, string reporter, IReadOnlySet<string> recentOthers)
    {
        reporter = reporter.Trim();
        if (saved is null || saved.Brand != TvBrand.AndroidTv || saved.Host.Length == 0 || reporter.Length == 0) return false;
        if (SubtitleServer.IsFromSavedTv(reporter, saved.Host)) return false;
        return recentOthers.All(host => host == reporter);
    }

    /// <summary>
    /// Bağlanan adresteki cihaz kayıtlı Android TV mi. <paramref name="reporterTv"/>: o adresin tanınması;
    /// <paramref name="found"/>: ağdaki TV'ler (kimlikle karar verilemezse gerekir; null: aranmadı). Taşınacak kayıt
    /// (kayıttaki ad korunur, kimlik tamamlanır) ve nasıl tanındığı; emin olunamazsa null.
    /// </summary>
    public static (LgTv Tv, TvMatch How)? Verdict(LgTv saved, string reporter, LgTv? reporterTv, IReadOnlyList<LgTv>? found)
    {
        if (reporterTv is null || reporterTv.Brand != TvBrand.AndroidTv || reporterTv.Host != reporter) return null;
        var moved = TvIdentity.Identified(saved with { Host = reporter }, reporterTv);
        if (TvIdentity.SameDevice(saved, reporterTv) is { } same)
        {
            if (!same) return null;
            var byUuid = TvIdentity.NormalizedUuid(saved.Uuid) is not null && TvIdentity.NormalizedUuid(reporterTv.Uuid) is not null;
            return (moved, byUuid ? TvMatch.Uuid : TvMatch.Mac);
        }
        // Kimlikle karar verilemiyor: ağda başka Android TV varsa hangisi olduğu bilinemez. Kayıtlı adres sayılmaz: orada ADB
        // kapalı ve adresi başka bir cihaz almış olabilir (CS-SZ4Q7R'de PS5).
        if (found is null) return null;
        if (found.Any(tv => tv.Brand == TvBrand.AndroidTv && tv.Host != reporter && tv.Host != saved.Host)) return null;
        return (moved, TvMatch.OnlyOne);
    }

    /// <summary>Ağ adımları: kayıtlı adreste ADB açıksa bir şey yapılmaz; bağlanan adres tanınır, kimlik yetmezse ağ aranır.</summary>
    public static async Task<(LgTv Tv, TvMatch How)?> FindAsync(LgTv saved, string reporter, Func<string, Task<bool>> adbOpen,
        Func<string, Task<LgTv?>> identify, Func<Task<IReadOnlyList<LgTv>>> search)
    {
        if (await adbOpen(saved.Host)) return null;
        var reporterTv = await identify(reporter);
        if (reporterTv is null && await adbOpen(reporter)) reporterTv = new LgTv("Android TV", reporter, TvBrand.AndroidTv);
        if (reporterTv is null) return null;
        if (TvIdentity.HasIdentity(saved) && TvIdentity.HasIdentity(reporterTv)) return Verdict(saved, reporter, reporterTv, null);
        return Verdict(saved, reporter, reporterTv, await search());
    }

    /// <summary>Gerçek ağ adımlarıyla <see cref="FindAsync(LgTv, string, Func{string, Task{bool}}, Func{string, Task{LgTv?}}, Func{Task{IReadOnlyList{LgTv}}})"/>.</summary>
    public static Task<(LgTv Tv, TvMatch How)?> FindAsync(LgTv saved, string reporter) =>
        FindAsync(saved, reporter,
            host => DevModeInstaller.IsPortOpenAsync(host, AdbPort, TimeSpan.FromMilliseconds(1500)),
            host => AndroidTvDiscovery.IdentifyAsync(host),
            () => AndroidTvDiscovery.SearchAsync());

    /// <summary>Kayıtsız adreslerden gelen bağlantıların ve son bakışların izi.</summary>
    public sealed class Tracker
    {
        private readonly Dictionary<string, DateTime> seen = [];
        private readonly Dictionary<string, DateTime> checkedAt = [];
        private readonly object gate = new();

        /// <summary>Kayıtsız adresten bağlantı geldi; son <see cref="RecentWindow"/> içindeki kayıtsız adresler döner.</summary>
        public IReadOnlySet<string> Note(string reporter, DateTime now)
        {
            lock (gate)
            {
                seen[reporter] = now;
                foreach (var old in seen.Where(pair => now - pair.Value >= RecentWindow).Select(pair => pair.Key).ToList()) seen.Remove(old);
                return seen.Keys.ToHashSet();
            }
        }

        /// <summary>Bu adrese şimdi bakılmalı mı (en çok <see cref="CheckInterval"/>'da bir).</summary>
        public bool Due(string reporter, DateTime now)
        {
            lock (gate)
            {
                if (checkedAt.TryGetValue(reporter, out var last) && now - last < CheckInterval) return false;
                checkedAt[reporter] = now;
                return true;
            }
        }
    }
}
