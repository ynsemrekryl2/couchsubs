// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Sözlüğün tam satır karşılıkları (`lines`: "BONFIRE LIT" → "KAMP ATEŞİ YAKILDI", "Reloading!" → "Şarjör
/// değiştiriyorum!") her motorda aynı. Eskiden yalnız ücretsiz çeviri kullanıyordu; DeepL ve yapay zekâ (Gemini, Claude,
/// OpenAI, DeepSeek) satırı motora gönderiyor, aynı başlık motora göre başka Türkçe çıkıyordu (#1713). Karşılığı olan
/// cümle motora hiç gitmez; biçim ücretsiz çeviriyle aynıdır (`TurkishPostEdit`). Önbelleğe yazılmaz: sözlük değişince
/// eski karşılık önbellekten dönmesin, karşılık her seferinde sözlükten okunur. Windows (GlossaryLines.cs) ve Android
/// (GlossaryLines.kt) aynı.
public enum GlossaryLines {
    /// Her parçanın hazır Türkçesi; çevrilmeyen parçada (etiket, ayraç) ya da karşılığı olmayan cümlede nil.
    public static func ready(_ pieces: [SubtitleSegmenter.Piece], glossary: Glossary) -> [String?] {
        pieces.map { piece in
            guard piece.translate, let fixed = glossary.line(piece.text) else { return nil }
            TranslationProbe.current?.noteGlossary()
            return TurkishPostEdit.apply(source: piece.text, translation: fixed)
        }
    }

    /// Metnin çevrilecek bütün cümlelerinin karşılığı varsa birleşik çevirisi (konuşan etiketi ve ayraçlar olduğu gibi);
    /// yoksa nil.
    public static func whole(_ text: String, glossary: Glossary) -> String? {
        let pieces = SubtitleSegmenter.split(text)
        let fixed = ready(pieces, glossary: glossary)
        guard covers(pieces, fixed) else { return nil }
        return zip(pieces, fixed).map { $1 ?? $0.text }.joined()
    }

    /// Çevrilecek en az bir cümle var ve hepsinin karşılığı var.
    public static func covers(_ pieces: [SubtitleSegmenter.Piece], _ fixed: [String?]) -> Bool {
        pieces.contains(where: \.translate) && zip(pieces, fixed).allSatisfy { !$0.translate || $1 != nil }
    }
}
