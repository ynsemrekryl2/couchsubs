// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import kotlin.math.abs

/**
 * Görev/hedef satırı altyazıdan ayrı, kendi yerinde: altyazı hattının altyazı bloğundan çıkardığı satırlardan
 * ([StickyRows.removed]) konuşan adı taşımayan ve en az [SETTLE_MS] ekranda kalan satırlar görevdir. Bölgesi
 * "auto-mission" ek alanı olarak sürekli okunur, çevirisi özgün stilinde kendi yerinde görünür ([RegionWatcher]). Görev
 * yerinde durdukça bölge değişmez: altyazı her değiştiğinde görev kutusu yeniden gönderilmez, yanıp sönmez. Windows
 * (MissionLine.cs) ve Mac/iPhone (MissionLine.swift) aynı kuralları uygular.
 */
class MissionLine {
    companion object {
        const val AREA_ID = "auto-mission"
        /** Satır bu kadar ekranda kalınca görev sayılır. */
        const val SETTLE_MS = 3000L
        /** Bu kadar görülmeyen satır ekrandan kalkmış sayılır. */
        const val FORGET_MS = 1500L
        /**
         * Görev sayılmış (kendi kutusunda gösterilen) satır ancak bu kadar görülmezse kalkar (histerezis): tek okumada ya da
         * kamera geçişinde kaçan görev satırının kutusu kalkıp gelmez (Sinan Bey, GTA 6 beta.105; Mac/iPhone ve Windows aynı).
         */
        const val HOLD_MS = 4000L
        /**
         * Görev çevirisinin kutusu: koyu kehribar zemin, beyaz yazı. Kullanıcı bildirimi (beta.100): görev yazısının
         * Türkçesi altyazıyla ve öbür ekran yazılarıyla aynı görünüyor, hangisinin görev olduğu anlaşılmıyordu. TV ve
         * önizlemeler bu zemini öğenin yüzeyinden çizer (Mac/iPhone: MissionLine.style, Windows: MissionLine.Style).
         */
        val STYLE = TextSurface("#7A4E00", "#FFFFFF")
        /** Görev çevirisinin başındaki hedef imi (yaygın yazı tiplerinde bulunan dolu üçgen; emoji değildir). */
        const val MARKER = "\u25BA "

        /**
         * Satır (kutusu karede) görev olabilir mi. Görev satırı ortadadır ve sözcüklerden oluşur; ekranın bir yanındaki HUD
         * yazısı ([ScreenNotices.isNotice]: GTA 6'da arama kartının yanındaki küçük yazı) ya da okuma kırıntısı
         * ([OcrNoise.isCrumb]) görev sayılıp kendi yerinde çevrilmez. Kullanıcı bildirimi (GitHub #882, GTA 6): telefon
         * araması sürerken arama kartının yanında "kulaklı ar." diye küçük bir çeviri kutusu çıkıyordu.
         */
        fun isCandidate(text: String, box: TextBox) = !ScreenNotices.isNotice(box) && !OcrNoise.isCrumb(text)

        /** Hatırlanan görev bu kadar görülmezse unutulur (on dakika). */
        const val KNOWN_MS = 600_000L
        /** En çok bu kadar görev hatırlanır (en eskisi düşer). */
        const val KNOWN_COUNT = 8
        /**
         * Görevin yarım okunuşu ("Fitld a way into the"): görev metninin başıyla bu benzerlikte ve en az yarısı kadar
         * uzunsa aynı satır sayılır.
         */
        const val PART_SIMILARITY = 0.8
        /** Yarım okunuş en az bu kadar karakter taşımalı. */
        const val PART_MIN_LENGTH = 8

        /** Okunan satır görev metninin kendisi ya da yarım (baştan) okunuşu mu (sadeleştirilmiş metinler). */
        internal fun sameObjective(objective: String, text: String): Boolean {
            if (TextMatch.isSimilar(objective, text)) return true
            if (text.length < PART_MIN_LENGTH || text.length >= objective.length || 2 * text.length < objective.length) return false
            return TextMatch.isSimilar(objective.substring(0, text.length), text, PART_SIMILARITY)
        }

        /** Satır (kutusu karede) görevin yerinde mi: dikeyde en az yarı yüksekliği kadar örtüşür. */
        private fun samePlace(placed: TextBox, box: TextBox): Boolean {
            val height = minOf(placed.bottom - placed.top, box.bottom - box.top)
            val overlap = minOf(placed.bottom, box.bottom) - maxOf(placed.top, box.top)
            return overlap >= 0.5 * height
        }

        /** İki kutu satır boyunun çeyreğinden az oynamış mı. */
        internal fun near(a: TextBox, b: TextBox): Boolean {
            val tolerance = 0.25 * minOf(a.bottom - a.top, b.bottom - b.top)
            return abs(a.top - b.top) <= tolerance && abs(a.bottom - b.bottom) <= tolerance &&
                abs(a.left - b.left) <= tolerance * 2 && abs(a.right - b.right) <= tolerance * 2
        }

        private fun within(a: CropRegion, b: CropRegion, tolerance: Double) =
            abs(a.top - b.top) <= tolerance && abs(a.bottom - b.bottom) <= tolerance &&
                abs(a.left - b.left) <= tolerance * 2 && abs(a.right - b.right) <= tolerance * 2
    }

    /** [settled]: görev sayıldı ([SETTLE_MS] doldu); [HOLD_MS] histerezisi ve [claim] uygulanır. */
    private class Track(val text: String, val source: String, val since: Long, var lastSeen: Long, var box: TextBox,
                        var settled: Boolean = false)

    private val tracks = mutableListOf<Track>()

    /**
     * Görev sayılmış satırlar ekrandan kalktıktan sonra da hatırlanır (en çok [KNOWN_COUNT], son görülmeden [KNOWN_MS]).
     * GitHub #1735 (Windows beta.123–125, GTA 6): görev yazısı ("Find a way into the bunker") karanlık sahnede okumadan
     * kaçıp geri geldikçe, duraklatma menüsünden ya da konuşmadan sonra yeniden belirdikçe görev kutusu [HOLD_MS] sonra
     * unutuluyor, satır her dönüşünde yeniden altyazı olarak gösteriliyordu (9 dakikada 26 kez). Hatırlanan görev aynı
     * yerde (dikeyde) yeniden okununca altyazı olmaz ([claim]), beklemeden görev kutusunda gösterilir ([observe]). Cümle
     * sonu imiyle biten satır (konuşma) hatırlanmaz. Windows (MissionLine.cs) ve Mac/iPhone (MissionLine.swift) aynı.
     */
    private class Known(var text: String, var box: TextBox, var lastSeen: Long)

    private val known = mutableListOf<Known>()

    /** Görevin karedeki bölgesi; görev yoksa null. */
    var region: CropRegion? = null
        private set

    /**
     * Ekranda duran görev satırlarının karedeki yeri ([SETTLE_MS] dolmadan da): TV ve OBS sayfası altyazı kutusunu bunun
     * üstüne taşır, kutu oyundaki görev satırını örtmez. Kullanıcı bildirimi (X, beta.100–104, GTA 6): "Örtsün"de iki
     * satırlık Türkçe İngilizce satırın ortasına göre büyüyor, alttaki görev satırının ("Get in the speedboat") üst yarısını
     * kapatıyordu. Okuma kutusunun küçük oynaması değer değiştirmez. Mac/iPhone ve Windows aynı.
     */
    var clearance: TextBox? = null
        private set

    /**
     * Son [observe]'da görev sayılmadan ([SETTLE_MS] dolmadan) ekrandan kalkan satırlar, özgün metinleriyle: altyazıdan da
     * çıkarıldıkları için hiç çevrilmediler; altyazı günlüğüne bir kez yazılır (Mac/iPhone ve Windows aynı).
     */
    var dropped: List<String> = emptyList()
        private set

    /** Altyazı bloğundan çıkarılan satırlar (yeri [area]'ya oranla). Görev bölgesi değiştiyse true. */
    fun observe(removed: List<TextLine>, area: TextBox, time: Long): Boolean {
        for (line in removed) {
            val box = line.box ?: continue
            if (SpeakerPrefix.split(line.text) != null) continue
            val text = TextMatch.normalize(line.text)
            if (text.length < 3) continue
            val placed = box.placedIn(area)
            if (!isCandidate(line.text, placed)) continue
            val track = tracks.firstOrNull { sameObjective(it.text, text) }
            if (track != null) {
                track.lastSeen = time
                track.box = placed
            } else {
                // Hatırlanan görev geri geldi: beklemeden görev kutusunda.
                val recalled = known.any { samePlace(placed, it.box) && sameObjective(it.text, text) }
                tracks.add(Track(text, line.text, time, time, placed, settled = recalled))
            }
        }
        dropped = tracks.filter { !it.settled && time - it.lastSeen > FORGET_MS && it.lastSeen - it.since < SETTLE_MS }
            .map { it.source }
        tracks.removeAll { time - it.lastSeen > (if (it.settled) HOLD_MS else FORGET_MS) }
        for (track in tracks) if (time - track.since >= SETTLE_MS) track.settled = true
        remember(time)
        val shown = tracks.firstOrNull()?.let { first -> tracks.drop(1).fold(first.box) { total, track -> total.union(track.box) } }
        val current = clearance
        if (shown == null || current == null || !near(shown, current)) clearance = shown
        val settled = tracks.filter { it.settled }
        var next: CropRegion? = null
        if (settled.isNotEmpty()) {
            val union = settled.drop(1).fold(settled[0].box) { total, track -> total.union(track.box) }
            val line = settled.minOf { it.box.bottom - it.box.top }
            var candidate = CropRegion(
                top = maxOf(0.0, union.top - 0.35 * line), bottom = minOf(1.0, union.bottom + 0.35 * line),
                left = maxOf(0.0, union.left - 0.01), right = minOf(1.0, union.right + 0.01),
            )
            // Okuma kutusunun küçük oynaması bölgeyi değiştirmez (bölge değişirse görev yeniden okunur).
            region?.let { current -> if (within(candidate, current, line * 0.5)) candidate = current }
            next = candidate
        }
        if (next == region) return false
        region = next
        return true
    }

    /**
     * Görev sayılmış satırın okumadaki yeni okunuşları okumadan çıkarılır (first) ve görev satırı olarak [observe]a verilir
     * (second): görev tek başına kaldığında ya da ıskadan sonra döndüğünde altyazı kutusunda çevrilmez, sabit satır süzgeci de
     * konuşmayı görev saymaz. Aynı yazı ([TextMatch.isSimilar]), görevin yerinde (dikeyde örtüşür); konuşan adlı satır
     * alınmaz (Mac/iPhone: MissionLine.claim, Windows aynı).
     */
    fun claim(reading: Reading, area: TextBox): Pair<Reading, List<TextLine>> {
        val shown = tracks.filter { it.settled }.map { it.text to it.box } + known.map { it.text to it.box }
        if (shown.isEmpty()) return reading to emptyList()
        val kept = mutableListOf<TextLine>()
        val claimed = mutableListOf<TextLine>()
        for (line in reading.lines) {
            val box = line.box
            if (box == null || SpeakerPrefix.split(line.text) != null) { kept.add(line); continue }
            val placed = box.placedIn(area)
            val text = TextMatch.normalize(line.text)
            val ours = text.length >= 3 && shown.any { (objective, place) ->
                samePlace(placed, place) && sameObjective(objective, text)
            }
            if (ours) claimed.add(line) else kept.add(line)
        }
        return if (claimed.isEmpty()) reading to emptyList() else Reading(kept) to claimed
    }

    /** Görev sayılan (cümle sonu imsiz) satırları hatırlar; uzun süre görülmeyenleri unutur. */
    private fun remember(time: Long) {
        for (track in tracks) {
            if (!track.settled || SubtitleStabilizer.endsSentence(track.source)) continue
            val hit = known.firstOrNull { sameObjective(it.text, track.text) || sameObjective(track.text, it.text) }
            if (hit == null) {
                known.add(Known(track.text, track.box, time))
            } else {
                if (track.text.length > hit.text.length) hit.text = track.text
                hit.box = track.box
                hit.lastSeen = time
            }
        }
        known.removeAll { time - it.lastSeen > KNOWN_MS }
        while (known.size > KNOWN_COUNT) known.remove(known.minBy { it.lastSeen })
    }

    fun reset() {
        tracks.clear()
        known.clear()
        dropped = emptyList()
        region = null
        clearance = null
    }
}
