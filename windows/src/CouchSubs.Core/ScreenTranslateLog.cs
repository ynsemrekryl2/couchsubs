// SPDX-License-Identifier: AGPL-3.0-only

using System.Globalization;
using System.Text.RegularExpressions;

namespace CouchSubs.Core;

/// <summary>
/// "Ekranı çevir" (tek seferlik ekran çevirisi) günlük satırları (CS-K8SY6V: "Ekranı çevir'e basınca 5-10 sn'de uygulama
/// kapanıyor" bildirimi; günlükte ekran çevirisinin başlayıp bittiği yazılmıyordu, kapanış anı ona bağlanamıyordu).
/// Düğmeye basılınca "başladı", bitince öğe sayısı, süre ve okuyucu, hata olursa nedeni. Davranış değişmez. Mac/iPhone
/// (ScreenTranslateLog.swift) ve Android (ScreenTranslateLog.kt) aynı biçim; ortak deneme dosyası
/// core/Tests/CouchSubsCoreTests/Fixtures/screen-translate-log.json.
/// </summary>
public static partial class ScreenTranslateLog
{
    public const string Started = "ekranı çevir: başladı";
    /// <summary>Çeviri sürerken ya da sonuçlar ekrandayken tuşa yeniden basıldı: çeviriler kaldırıldı.</summary>
    public const string Removed = "ekranı çevir: kaldırıldı";
    /// <summary>Hata metninin en çok uzunluğu (tek satır).</summary>
    public const int MaxMessage = 160;

    /// <summary>"ekranı çevir: 5 öğe, 1840 ms (okuyucu: WindowsOcrReader)"</summary>
    public static string Done(int items, long milliseconds, string reader) =>
        string.Create(CultureInfo.InvariantCulture,
            $"ekranı çevir: {Math.Max(0, items)} öğe, {Math.Max(0L, milliseconds)} ms (okuyucu: {reader})");

    /// <summary>"ekranı çevir: hata, 920 ms: TranslatorException: …"</summary>
    public static string Failed(string message, long milliseconds) =>
        string.Create(CultureInfo.InvariantCulture, $"ekranı çevir: hata, {Math.Max(0L, milliseconds)} ms: {OneLine(message)}");

    /// <summary>Satır sonları ve art arda boşluklar tek boşluk, en çok <see cref="MaxMessage"/> karakter ("…" ile).</summary>
    public static string OneLine(string text)
    {
        var flat = Whitespace().Replace(text, " ").Trim();
        var info = new StringInfo(flat);
        return info.LengthInTextElements <= MaxMessage ? flat : info.SubstringByTextElements(0, MaxMessage - 1) + "…";
    }

    [GeneratedRegex(@"\s+")]
    private static partial Regex Whitespace();
}
