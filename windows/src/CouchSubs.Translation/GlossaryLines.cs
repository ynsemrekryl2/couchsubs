// SPDX-License-Identifier: AGPL-3.0-only

using CouchSubs.Core;

namespace CouchSubs.Translation;

/// <summary>
/// Sözlüğün tam satır karşılıkları (<c>lines</c>: "BONFIRE LIT" → "KAMP ATEŞİ YAKILDI", "Reloading!" → "Şarjör
/// değiştiriyorum!") her motorda aynı. Eskiden yalnız ücretsiz çeviri kullanıyordu; DeepL ve yapay zekâ (Gemini, Claude,
/// OpenAI, DeepSeek) satırı motora gönderiyor, aynı başlık motora göre başka Türkçe çıkıyordu (#1713). Karşılığı olan
/// cümle motora hiç gitmez; biçim ücretsiz çeviriyle aynıdır (<see cref="TurkishPostEdit"/>). Önbelleğe yazılmaz:
/// sözlük değişince eski karşılık önbellekten dönmesin, karşılık her seferinde sözlükten okunur. Mac/iPhone
/// (GlossaryLines.swift) ve Android (GlossaryLines.kt) aynı.
/// </summary>
internal static class GlossaryLines
{
    /// <summary>Her parçanın hazır Türkçesi; çevrilmeyen parçada (etiket, ayraç) ya da karşılığı olmayan cümlede null.</summary>
    public static List<string?> Ready(IReadOnlyList<SubtitleSegmenter.Piece> pieces, Glossary glossary) =>
        [.. pieces.Select(piece => piece.Translate && glossary.Line(piece.Text) is { } line ? Noted(TurkishPostEdit.Apply(piece.Text, line)) : null)];

    /// <summary>Sözlükten gelen karşılık altyazı kaynak özetinde "sözlük" sayılır (<see cref="TranslationProbe"/>).</summary>
    private static string Noted(string translation)
    {
        TranslationProbe.Current?.NoteGlossary();
        return translation;
    }

    /// <summary>
    /// Metnin çevrilecek bütün cümlelerinin karşılığı varsa birleşik çevirisi (konuşan etiketi ve ayraçlar olduğu gibi);
    /// yoksa null.
    /// </summary>
    public static string? Whole(string text, Glossary glossary)
    {
        var pieces = SubtitleSegmenter.Split(text);
        var ready = Ready(pieces, glossary);
        return Covers(pieces, ready) ? Join(pieces, ready) : null;
    }

    /// <summary>Çevrilecek en az bir cümle var ve hepsinin karşılığı var.</summary>
    public static bool Covers(IReadOnlyList<SubtitleSegmenter.Piece> pieces, IReadOnlyList<string?> ready) =>
        pieces.Any(piece => piece.Translate) && pieces.Select((piece, i) => !piece.Translate || ready[i] is not null).All(ok => ok);

    public static string Join(IReadOnlyList<SubtitleSegmenter.Piece> pieces, IReadOnlyList<string?> translations) =>
        string.Concat(pieces.Select((piece, i) => translations[i] ?? piece.Text));
}
