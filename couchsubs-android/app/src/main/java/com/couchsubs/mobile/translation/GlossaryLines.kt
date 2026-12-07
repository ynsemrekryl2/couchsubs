// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import com.couchsubs.mobile.core.SubtitleSegmenter

/**
 * Sözlüğün tam satır karşılıkları (`lines`: "BONFIRE LIT" → "KAMP ATEŞİ YAKILDI", "Reloading!" → "Şarjör
 * değiştiriyorum!") her motorda aynı. Eskiden yalnız ücretsiz çeviri kullanıyordu; DeepL ve yapay zekâ (Gemini, Claude,
 * OpenAI, DeepSeek) satırı motora gönderiyor, aynı başlık motora göre başka Türkçe çıkıyordu (#1713). Karşılığı olan
 * cümle motora hiç gitmez; biçim ücretsiz çeviriyle aynıdır ([TurkishPostEdit]). Önbelleğe yazılmaz: sözlük değişince
 * eski karşılık önbellekten dönmesin, karşılık her seferinde sözlükten okunur. Mac/iPhone (GlossaryLines.swift) ve
 * Windows (GlossaryLines.cs) aynı.
 */
object GlossaryLines {
    /** Her parçanın hazır Türkçesi; çevrilmeyen parçada (etiket, ayraç) ya da karşılığı olmayan cümlede null. */
    fun ready(pieces: List<SubtitleSegmenter.Piece>, glossary: Glossary): List<String?> =
        pieces.map { piece ->
            if (piece.translate) glossary.line(piece.text)?.let {
                com.couchsubs.mobile.core.TranslationProbe.current?.noteGlossary()
                TurkishPostEdit.apply(piece.text, it)
            } else null
        }

    /** Metnin çevrilecek bütün cümlelerinin karşılığı varsa birleşik çevirisi (konuşan etiketi ve ayraçlar olduğu gibi); yoksa null. */
    fun whole(text: String, glossary: Glossary): String? {
        val pieces = SubtitleSegmenter.split(text)
        val fixed = ready(pieces, glossary)
        return if (covers(pieces, fixed)) join(pieces, fixed) else null
    }

    /** Çevrilecek en az bir cümle var ve hepsinin karşılığı var. */
    fun covers(pieces: List<SubtitleSegmenter.Piece>, fixed: List<String?>): Boolean =
        pieces.any { it.translate } && pieces.indices.all { !pieces[it].translate || fixed[it] != null }

    fun join(pieces: List<SubtitleSegmenter.Piece>, translations: List<String?>): String =
        pieces.indices.joinToString("") { translations[it] ?: pieces[it].text }
}
