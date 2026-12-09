// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

/**
 * Az önce sahne yazısı sayılıp atılan satır (plaka, tabela, telefon mesajı) bir sonraki karede başka okununca altyazı
 * olmaz. Altyazı kapısı ([SceneText], [Reading.subtitleBlock], telefon süzgeci) her kareye ayrı karar verir; yazı tanıma
 * aynı tabelayı kare kare başka okuduğu için bir karede atılan yazı ötekinde kuralın dışında kalıp çevriliyordu.
 * Kullanıcı bildirimi (#1411, GTA 6, Mac, beta-105, "Ekran yazılarını otomatik çevir" ve telefon okuması kapalı):
 * plakanın "GOOD TIME STATE" yazısı çoğu karede "plaka/tabela" sayılıp atılıyor, "NECE / & COCOTIME STATE O." okunan
 * karede ise çevriliyordu; telefon bir karede bulunup mesajı atıldıktan sonra telefon ıskalanınca aynı mesaj altyazı
 * olarak çevriliyordu; sola yaslı sohbet mesajı bir karede "menü açıklaması" sayılıp ötekinde çevriliyordu.
 * Güvenilir nedenle ([remembers]) atılan satırlar [HOLD_MS] boyunca hatırlanır; okumadaki satır onlardan birine
 * [SIMILARITY] oranında benziyorsa altyazı bloğu seçilmeden çıkarılır. Kamerayla kayan yazı, düşük güven, ortadaki kısa
 * satır, ürün yazısı ve menü listesi hatırlanmaz (ortadaki rozet sözcüğü hatırlanır, bkz. [BADGE_SIMILARITY]); [MIN_LETTERS] harften kısa satır ne hatırlanır ne çıkarılır,
 * [EXACT_LETTERS] harften kısa satır yalnız harfleri birebir aynıysa çıkarılır; konuşan adlı satır hiç çıkarılmaz; eğik
 * satır (tabela) diye hatırlanan satırın sözcük yerleriyle yatay ölçülen okunuşu çıkarılmaz (beta.112, Mafia: "me in San
 * Celeste" zincirleme atılıyordu); süre
 * her atılışta tazelenir. Mac/iPhone (SceneTextMemory.swift) ve Windows (SceneTextMemory.cs) aynı kuralları ve eşikleri
 * uygular; ortak deneme dosyası fixtures/scene-text-memory.json.
 */
class SceneTextMemory {
    companion object {
        /** Atılan satır bu kadar süre hatırlanır (son atılışından). */
        const val HOLD_MS = 8000L
        /** Boşluklar dışında en az bu kadar harf/rakamlı satır hatırlanır ve karşılaştırılır. */
        const val MIN_LETTERS = 5
        /** Bu kadar harften kısa satırlar yalnız harfleri (boşluksuz) birebir aynıysa aynı yazı sayılır. */
        const val EXACT_LETTERS = 10
        /** Sadeleştirilmiş iki satırın Levenshtein benzerliği bu orandan azsa aynı yazı sayılmaz. */
        const val SIMILARITY = 0.75
        /** En çok bu kadar satır hatırlanır (en eskisi düşer). */
        const val CAPACITY = 40
        /** Telefonun ekranında okunup atılan satırın nedeni. */
        const val PHONE_REASON = "telefon yazısı"

        /**
         * Telefonun ekranında atılan kısa düğme/etiket satırı ("Call", "Open"; [MIN_LETTERS] harften kısa) en az bu kadar
         * harfliyse hatırlanır ve yalnız harfleri birebir aynı, konuşma izi ([SceneText.looksSpoken]) taşımayan okunuşu
         * çıkarılır. Kullanıcı bildirimi (#1411, Mac beta.122, GTA 6): telefon kapanırken ekranındaki "Call" düğmesi bir
         * sonraki karede tek başına okunup paketten "Ara." diye altyazıya veriliyordu. "Yeah." gibi noktalamalı kısa konuşma
         * dokunulmaz. Mac/iPhone (phoneLetters) ve Windows (PhoneLetters) aynı.
         */
        const val PHONE_LETTERS = 3
        /** Günlükte atılma nedeni (ardından ilk atılışın nedeni yazılır). */
        const val REASON = "az önce sahne yazısı sayılan satırın yeniden okunuşu"
        /** Bloğun kalan satırının günlükteki atılma nedeni (ardından bloğun ilk atılış nedeni yazılır, bkz. [leftovers]). */
        const val BLOCK_REASON = "sahne yazısı sayılan bloğun kalan satırı"

        private val REMEMBERED = setOf(
            SceneText.SIGN_REASON, SceneText.NUMBER_REASON, SceneText.PLATE_NUMBER_REASON, SceneText.MENU_ITEM_REASON,
            SceneText.TILTED_REASON, InkTone.REASON, Reading.OFF_BAND_REASON, PHONE_REASON, SceneText.BADGE_REASON,
        )

        /**
         * Rozet sözcüğü ([SceneText.badgeWord]) olarak hatırlanan satır yalnız yine rozet biçimli okunuşla, baştaki/sondaki
         * noktalama ve kırıntı atılmış sözcükleri en az bu oranda benzerse çıkarılır (#1777: "Carbonizzare" rozeti
         * "Carbonierare!", "Cartonizzare!", "Carbonizzare L" diye okunuyordu; her atılan okunuş da hatırlanır). Rozet okunuşu
         * bloğun kalanını götürmez (rozet altyazıyla aynı bloğa düşebiliyor). Mac/iPhone (badgeSimilarity) ve Windows aynı.
         */
        const val BADGE_SIMILARITY = 0.6

        /** Bu nedenle atılan satır hatırlanır mı. */
        fun remembers(reason: String) = reason in REMEMBERED

        private fun letters(key: String) = key.replace(" ", "")
        private fun isLongEnough(key: String) = letters(key).length >= MIN_LETTERS
    }

    private data class Entry(val text: String, val reason: String, val seenAt: Long)

    private val entries = mutableListOf<Entry>()

    /** Son [filter] çağrısında çıkarılan satırlar ve ilk atılışlarının nedeni (günlük için). */
    var removed: List<Pair<TextLine, String>> = emptyList()
        private set

    /**
     * Son [filter] çağrısında, satırlarının en az yarısı az önce sahne yazısı sayıldığı için kalanıyla birlikte çıkarılan
     * bloğun kalan satırları ve bloğun ilk atılış nedeni (günlük için). Tabela, kitap kapağı ya da telefon sohbeti satır
     * satır hatırlanıp çıkarılınca aynı bloğun tek kalan satırı ("A LIBERTY CITY MEMOIR", "bring it 2 me •",
     * "Locatlng...") tek başına altyazı sanılıp çevriliyordu (#1414'ün yan etkisi). Blok [Reading.blocks] ile (aynı sütun,
     * yakın satır aralığı) ayrılır; konuşan adlı satır taşıyan blok ve bütünüyle oyunun konuşma altyazısının okunduğu
     * yükseklikte duran blok ([SubtitleBand.holds]) hiç çıkarılmaz. Kitap kapağının altyazı yüksekliğine sarkan alt satırı
     * çıkarılır: kapağın bütünü o yüksekliğe sığmaz. Çıkarılan satır da hatırlanır. Mac/Windows aynı.
     */
    var leftovers: List<Pair<TextLine, String>> = emptyList()
        private set

    /** Atılan satırları hatırlar ([reason] hatırlanan nedenlerden değilse hiçbir şey yapmaz). [time]: milisaniye saati. */
    fun remember(lines: List<String>, reason: String, time: Long) {
        if (!remembers(reason)) return
        for (line in lines) {
            if (reason == SceneText.BADGE_REASON) {
                val word = SceneText.badgeWord(line) ?: continue
                entries.removeAll { it.text == word }
                entries.add(Entry(word, reason, time))
                continue
            }
            val key = TextMatch.normalize(line)
            if (!isLongEnough(key) && !(reason == PHONE_REASON && letters(key).length >= PHONE_LETTERS)) continue
            entries.removeAll { it.text == key }
            entries.add(Entry(key, reason, time))
        }
        while (entries.size > CAPACITY) entries.removeAt(0)
    }

    /**
     * Okumanın az önce atılan satırlara benzeyenleri çıkarılmış hali. [area] verilirse satırlarının en az yarısı böyle
     * çıkarılan bloğun kalan satırları da çıkarılır ([leftovers]; satır kutuları [area]'ya oranlı); [band]: bu oturumda
     * altyazının okunduğu yükseklikler.
     */
    fun filter(reading: Reading, time: Long, area: TextBox? = null, band: SubtitleBand? = null): Reading {
        val out = mutableListOf<Pair<TextLine, String>>()
        val rest = mutableListOf<Pair<TextLine, String>>()
        removed = out
        leftovers = rest
        entries.removeAll { time - it.seenAt > HOLD_MS || time < it.seenAt }
        if (entries.isEmpty()) return reading
        val lines = reading.lines
        val reasons = HashMap<Int, String>()
        for ((index, line) in lines.withIndex()) {
            val entry = match(line.text) ?: continue
            // Eğik sayılan satırın yatay ölçülen yeniden okunuşu tabela değildir: eğiklik her karede ölçülür (zincir kırılır).
            if (entry.reason == SceneText.TILTED_REASON && SceneText.isLevel(line)) continue
            out.add(line to entry.reason)
            reasons[index] = entry.reason
        }
        if (out.isEmpty()) return reading
        if (area != null) {
            val boxed = lines.indices.filter { lines[it].box != null }
            for (whole in Reading.blocks(boxed.map { lines[it] }, area).map { block -> block.map { boxed[it] } }) {
                // Rozet okunuşu bloğun kalanını götürmez: rozet altyazıyla aynı bloğa düşebiliyor (#1777).
                val block = whole.filter { reasons[it] != SceneText.BADGE_REASON }
                val gone = block.filter { it in reasons }
                if (gone.isEmpty() || gone.size == block.size) continue
                // Konuşan adlı satırın bloğu konuşmadır; bloğu oyunun altyazısının okunduğu yükseklikteyse altyazıdır.
                if (block.any { SpeakerPrefix.split(lines[it].text) != null }) continue
                val box = Reading(block.map { lines[it] }).box?.placedIn(area)
                if (band != null && !band.isEmpty && box != null && band.holds(box) { match(it) != null }) continue
                // Bloğun kalanı yalnız en az yarısı çıkarıldıysa gider; [MIN_LETTERS] harf/rakamdan kısa satır ("[TOM E")
                // oylamaya katılmaz.
                val judged = block.count { it !in reasons && lines[it].text.count { c -> c.isLetterOrDigit() } >= MIN_LETTERS }
                if (gone.size < judged) continue
                val first = reasons.getValue(gone[0])
                for (index in block) {
                    if (index in reasons) continue
                    rest.add(lines[index] to first)
                    reasons[index] = first
                }
            }
        }
        for ((line, first) in rest) remember(listOf(line.text), first, time)
        return Reading(lines.indices.filter { it !in reasons }.map { lines[it] })
    }

    /** Bu nedenle hatırlanan satırları unutur (oyunun altyazısı koyu yazı sayılınca [InkTone.REASON]). */
    fun forget(reason: String) {
        entries.removeAll { it.reason == reason }
    }

    fun reset() {
        entries.clear()
        removed = emptyList()
        leftovers = emptyList()
    }

    /** Satırın benzediği hatırlanan satır (en yenisi); yoksa null. */
    private fun match(text: String): Entry? {
        if (SpeakerPrefix.split(text) != null) return null
        val key = TextMatch.normalize(text)
        val own = letters(key)
        if (!isLongEnough(key)) {
            // Telefonun kısa düğme/etiket satırı ([PHONE_LETTERS]).
            if (own.length < PHONE_LETTERS || SceneText.looksSpoken(text)) return null
            return entries.lastOrNull { it.reason == PHONE_REASON && letters(it.text) == own }
        }
        val badge = SceneText.badgeWord(text)
        return entries.lastOrNull { entry ->
            if (entry.reason == SceneText.BADGE_REASON) return@lastOrNull badge != null &&
                TextMatch.isSimilar(badge, entry.text, BADGE_SIMILARITY)
            val other = letters(entry.text)
            if (own.length < EXACT_LETTERS || other.length < EXACT_LETTERS) own == other
            else TextMatch.isSimilar(key, entry.text, SIMILARITY)
        }
    }
}
