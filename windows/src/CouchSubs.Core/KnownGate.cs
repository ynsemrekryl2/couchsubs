// SPDX-License-Identifier: AGPL-3.0-only

namespace CouchSubs.Core;

/// <summary>Bilinen satırın nasıl bulunduğu (zayıflık sırasıyla; Mac: KnownLines.How).</summary>
public enum KnownHow { Exact, Sentences, Corrected, Fuzzy }

public static class KnownHowNames
{
    /// <summary>Günlükteki adı (Mac ve Android aynı).</summary>
    public static string Name(this KnownHow how) => how switch
    {
        KnownHow.Exact => "tam",
        KnownHow.Sentences => "cümle cümle",
        KnownHow.Corrected => "düzeltmeyle",
        _ => "bulanık",
    };
}

/// <summary>Okumanın bilinen kısmı: gösterilecek yazı (okumanın tamamı ya da yalnız bilinen satırları), atılan satırlar
/// ve bulunan satırların en zayıf bulunuşu.</summary>
public sealed record KnownVerdict(string Text, IReadOnlyList<string> Dropped, KnownHow How);

/// <summary>
/// Altyazı hattının bilinen satırlar kapısı (<see cref="SubtitlePipeline.KnownLookup"/>; Mac: KnownGate). Open: oynanan
/// oyunun kümesi yok, okuma bugünkü gibi işlenir; Known: yalnız <see cref="KnownVerdict.Text"/> işlenir; Unknown: kümede
/// yok, gösterilmez.
/// </summary>
public sealed class KnownGate
{
    public static readonly KnownGate Open = new(null, false);
    public static readonly KnownGate Unknown = new(null, true);

    public KnownVerdict? Verdict { get; }
    public bool IsUnknown { get; }

    private KnownGate(KnownVerdict? verdict, bool unknown)
    {
        Verdict = verdict;
        IsUnknown = unknown;
    }

    public static KnownGate Known(KnownVerdict verdict) => new(verdict, false);
}
