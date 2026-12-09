// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Kamerayla kayan yazı (plaka, tabela, dükkân adı, haritadaki yer adı) altyazı değildir. Oyunun altyazısı ekranda hep
 * aynı yerde ve aynı boyda durur; oyun dünyasındaki yazı ise kamera, araç ya da harita oynadıkça yana kayar ya da
 * yaklaşıp büyür. Kullanıcı bildirimleri (GitHub #1259, #1203, GTA 6): "MOTOR OIL MOTOR OIL" tabelası, "Game Base" dükkân
 * adı, haritada "Tola Bay", teknedeki "Charters" yazısı altyazı alanından okunup çevriliyor, "Charters / We're doing that
 * tomorrow." diye konuşmanın başına yapışıyordu; kısa tek satır oldukları için [SceneText]'in plaka ve eğik satır
 * kurallarına takılmıyorlardı.
 *
 * Aynı yazı (birebir aynı okunan satır) [WINDOW_MS] içinde yatay ortası karenin genişliğinin [SHIFT] kadarı kaydıysa ya
 * da boyu [SCALE] katı değiştiyse kayan yazıdır; son kaydığı andan [HOLD_MS] sonrasına dek okumadan çıkarılır. Gerçek
 * altyazıyı düşürmemek için konuşan adlı satır ve küçük harfli, [MAX_WORDS]'ten uzun satır hiç çıkarılmaz; yalnız yatay
 * kayma ve boy değişimi sayılır (yukarı itilen altyazı satırı kalır); yalnız birebir aynı okuma, önceki okumalarla
 * karşılaştırılır. Tek karede hiçbir şey çıkarılmaz. Mac/iPhone (SceneMotion.swift) ve Windows (SceneMotion.cs) aynı
 * kuralları ve eşikleri uygular; ortak deneme dosyası fixtures/scene-motion.json.
 *
 * Yatay kayma iki kenarın da aynı yöne en az [SHIFT] kaymasıdır, boy değişimi de genişliğin aynı yönde [WIDTH_SCALE] katı
 * değişmesiyle birliktedir: araçta ya da at üstünde arka plan kayarken yazı tanıma yerinde duran altyazının yanındaki
 * zemin lekesini kutuya katıyor, [OcrNoise] lekeyi metinden siliyor ama kutu lekeyle kalıyordu; altyazı "kayan yazı"
 * sayılıp atılıyordu (beta.112, Mafia: The Old Country, "ENZO•. Come on,"). Tek başına okunan konuşan adı ("LEO:",
 * [SpeakerPrefix.nameOnly]) da çıkarılmaz: ortalanmış altyazıda yeri her cümlede kayar.
 *
 * Büyük harfli uzun araç/tabela yazısı yazı tanımada kare kare başka okunur; birebir aynı okuma gelmeyince kayması hiç
 * ölçülmüyordu. Kullanıcı bildirimi (#1606, Android beta.125, GTA 6, CS-8ADD37): önde giden taksinin arkasındaki "THIS
 * VEHICLE STOPS FREQUENTLY" yazısı "THS VEHBCLE STOPS FREDUENTLY", "THIS VEHICE STOPS FREQUENTLY 23" diye okunup altyazı
 * olarak çevriliyordu; aynı taksinin her karede aynı okunan "PARADISE TAXI 305-555-0122" yazısı kayan yazı sayılıyordu.
 * Birebir eşi olmayan küçük harfsiz satır (en az [FUZZY_LETTERS] harf/rakam) yine küçük harfsiz bir yazıya sadeleştirilmiş
 * haliyle en az [FUZZY_SIMILARITY] oranında benziyorsa aynı yazı sayılır. Yerinde duran büyük harfli altyazı (Mortal
 * Shell II) kaymadığı için kalır.
 */
class SceneMotion {
    companion object {
        /** Kayma bu süre içindeki ilk görüşe göre ölçülür (yavaş kayan yazı birikerek yakalanır). */
        const val WINDOW_MS = 2000L
        /** Yatay ortanın en az bu kadar kayması (karenin genişliğine oranla). */
        const val SHIFT = 0.02
        /** Satır boyu en az bu kat değişirse (yaklaşan/uzaklaşan tabela) kayan yazıdır. */
        const val SCALE = 1.4
        /**
         * Boy [SCALE] katı değişen yazının genişliği de aynı yönde en az bu kat değişmeli (yaklaşan tabela bütünüyle büyür;
         * zemin lekesi kutuyu yalnız yukarı ya da aşağı uzatır).
         */
        const val WIDTH_SCALE = 1.18
        /** Son kaymadan bu kadar sonra yazı yeniden aday olur. */
        const val HOLD_MS = 1000L
        /** Küçük harfli satır en çok bu kadar sözcükse kayan yazı sayılabilir. */
        const val MAX_WORDS = 3
        /** Birebir eşi olmayan küçük harfsiz satırın benzerlikle eşlenmesi için en az harf/rakamı. */
        const val FUZZY_LETTERS = 10
        /** Küçük harfsiz iki okunuşun ([TextMatch.normalize]) aynı yazı sayılması için en az Levenshtein benzerliği. */
        const val FUZZY_SIMILARITY = 0.75
        /** Günlükte atılma nedeni. */
        const val REASON = "kayan yazı (kamerayla kayan tabela/plaka)"

        /**
         * Satır kayan yazı sayılabilir mi: konuşan adı yok (tek başına ad da), en az üç harf/rakam; küçük harf taşıyorsa en
         * çok [MAX_WORDS] sözcük (konuşma cümlesi hiç çıkarılmaz).
         */
        internal fun eligible(text: String): Boolean {
            if (SpeakerPrefix.split(text) != null || SpeakerPrefix.nameOnly(text) != null ||
                text.count { it.isLetterOrDigit() } < 3
            ) return false
            return text.none { it.isLowerCase() } || SceneText.wordCount(text) <= MAX_WORDS
        }

        private fun key(text: String) = text.trim().lowercase()

        /** Benzerlikle eşlenebilen satırın sadeleştirilmiş hali (küçük harfsiz, en az [FUZZY_LETTERS] harf/rakam); değilse null. */
        internal fun fuzzyKey(text: String): String? {
            if (text.any { it.isLowerCase() } || !text.any { it.isUpperCase() }) return null
            val key = TextMatch.normalize(text)
            return if (key.count { it != ' ' } >= FUZZY_LETTERS) key else null
        }
    }

    private class Anchor(
        val text: String,
        val fuzzy: String?,
        var left: Double,
        var right: Double,
        var height: Double,
        var since: Long,
        var lastSeen: Long,
        var movedAt: Long? = null,
    ) {
        val center: Double get() = (left + right) / 2

        /**
         * Kutu kaydı mı: iki kenar da aynı yöne en az [SHIFT] kaydıysa ya da boy en az [SCALE] katı değiştiyse ve genişlik
         * de aynı yönde [WIDTH_SCALE] katı değiştiyse. Bir kenarı yerinde kalan kutu kaymaz.
         */
        fun moved(box: TextBox): Boolean {
            val leftShift = box.left - left
            val rightShift = box.right - right
            if (leftShift * rightShift > 0 && min(abs(leftShift), abs(rightShift)) >= SHIFT) return true
            val height = box.bottom - box.top
            val width = box.right - box.left
            val anchorWidth = right - left
            if (this.height <= 0 || height <= 0 || anchorWidth <= 0 || width <= 0) return false
            if (max(height, this.height) < SCALE * min(height, this.height)) return false
            return if (height > this.height) width >= WIDTH_SCALE * anchorWidth else anchorWidth >= WIDTH_SCALE * width
        }
    }

    private val anchors = mutableListOf<Anchor>()

    /** Son [filter] çağrısında kayan yazı sayılıp okumadan çıkarılan satırlar (günlük için). */
    var removed: List<TextLine> = emptyList()
        private set

    /**
     * Okumanın kayan yazıları çıkarılmış hali. Satır kutuları [area]'ya oranlıdır; [area] okunan alanın karedeki yeridir.
     * [time]: milisaniye saati.
     */
    fun filter(reading: Reading, area: TextBox, time: Long): Reading {
        val dropped = mutableListOf<TextLine>()
        anchors.removeAll { time - it.lastSeen > WINDOW_MS }
        val previous = anchors.filter { it.since < time }
        val used = mutableSetOf<Anchor>()
        val fresh = mutableListOf<Anchor>()
        val kept = mutableListOf<TextLine>()
        for (line in reading.lines) {
            val relative = line.box
            if (relative == null || !eligible(line.text)) {
                kept += line
                continue
            }
            val box = relative.placedIn(area)
            val text = key(line.text)
            val center = (box.left + box.right) / 2
            val height = box.bottom - box.top
            val fuzzy = fuzzyKey(line.text)
            val match = previous.filter { it !in used && it.text == text }.minByOrNull { abs(it.center - center) }
                ?: fuzzy?.let { own ->
                    previous.filter { it !in used && it.fuzzy != null && TextMatch.isSimilar(own, it.fuzzy, FUZZY_SIMILARITY) }
                        .minByOrNull { abs(it.center - center) }
                }
            if (match == null) {
                fresh += Anchor(text, fuzzy, box.left, box.right, height, time, time)
                kept += line
                continue
            }
            used += match
            match.lastSeen = time
            if (match.moved(box)) {
                match.movedAt = time
                match.left = box.left
                match.right = box.right
                match.height = height
                match.since = time
            } else if (time - match.since > WINDOW_MS) {
                // Yerinde duran yazının ölçüsü tazelenir: çok yavaş kayma (pencere başına SHIFT'ten az) birikmez.
                match.left = box.left
                match.right = box.right
                match.height = height
                match.since = time
            }
            val moved = match.movedAt
            if (moved != null && time - moved <= HOLD_MS) dropped += line else kept += line
        }
        anchors += fresh
        removed = dropped
        return if (dropped.isEmpty()) reading else Reading(kept)
    }

    fun reset() {
        anchors.clear()
        removed = emptyList()
    }
}
