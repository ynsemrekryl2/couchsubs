// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import kotlin.math.abs

/**
 * GTA 6 haritasında bir göreve ya da konuma basınca açılan bilgi kartı: BÜYÜK HARFLİ görev adı, altında (varsa) kısa
 * alt başlık satırları, bir iki cümlelik açıklama ve en altta kısa ayrıntı satırları (ödül, uzaklık). Kart yazıların
 * dizilişinden tanınır: başlığın hemen altında, aynı sol kenarda başlayan cümle satırları; kart ekranın bir parçası
 * kadar dardır, yardım kutularının durduğu sol üst köşede değildir ve (kare varsa) düz bir panelin üstündedir.
 *
 * Tanınan kartın parçaları ayrı ayrı çevrilir ve kendi yerlerinde, özgün stilde çizilir (başlık büyük harfle): başlık
 * açıklamanın ilk cümlesine katılmaz, uzun başlık da ayrı kalır. Otomatik ekran yazısında kart "Görev ve hedef yazısı"
 * türündendir ([ScreenTextKind.MISSION]), menüde açılsa da. Mac/iPhone (MissionCard.swift) ve Windows (MissionCard.cs)
 * aynı kuralları ve eşikleri uygular; ortak deneme dosyası fixtures/mission-card.json.
 */
object MissionCard {
    /** Başlık en çok bu kadar sözcük. */
    const val TITLE_WORDS = 7
    /** Açıklamanın ilk satırı başlığın altından en çok başlık yüksekliğinin bu katı aşağıda başlar. */
    const val TITLE_GAP = 1.4
    /** Açıklama satırları arasında en çok satır yüksekliğinin bu katı boşluk; paragraf arası [PARAGRAPH_GAP]. */
    const val LINE_GAP = 1.0
    const val PARAGRAPH_GAP = 2.2
    /** Ayrıntı satırları (ödül, uzaklık) açıklamanın altından en çok bu kat aşağıda ve en çok [DETAIL_WORDS] sözcük. */
    const val DETAIL_GAP = 1.8
    const val DETAIL_WORDS = 5
    /** Sol kenarların hizası, satır yüksekliğinin bu katı (kare 16:9 sayılır; yatayda ~1 harf). */
    const val ALIGNMENT = 0.9
    /** Kart ekranın en çok bu kadarı genişliğindedir (tam genişlik yazı kart değildir). */
    const val MAX_WIDTH = 0.55
    /** Açıklama en az bu kadar sözcük. */
    const val BODY_WORDS = 6
    /** Başlığın solundaki görev resmi en çok başlık yüksekliğinin bu katı genişliktedir; açıklama resmin altından başlar. */
    const val PICTURE_WIDTH = 2.5
    /**
     * Alt başlığın başındaki simge (GTA 6 harita kartı: "? New activity", "★ Ultimate Edition exclusive") yazı tanımada
     * okunmayınca satır başlıktan en çok başlık yüksekliğinin bu katı sağda başlar (#1717, Windows: 0,019-0,029).
     */
    const val ICON_INDENT = 2.0
    /** Açıklamanın ilk satırı başlıktan en çok bu kat uzun okunabilir (Vision kırpılmış alanda başlığı kısa ölçüyor, #1717). */
    const val TALL_LINE = 1.4
    /** Yarı saydam kartın arkasındaki harita yazısı ("istrict") kartın yazısından alçaktır: başlık yüksekliğinin en çok bu katı. */
    const val FAINT_HEIGHT = 0.65

    /** Bulunan kart: satırların sırası (verilen listede), yukarıdan aşağı. */
    /** [place]: konum kartı (#1391: dükkân, garaj; başlığı yer adı, [isPlaceTitle]): başlık çevrilmez, açıklama tek paragraf. */
    data class Card(
        val title: List<Int>,
        val subtitles: List<Int>,
        val body: List<Int>,
        val details: List<Int>,
        val place: Boolean = false,
    ) {
        val all: List<Int> get() = title + subtitles + body + details
    }

    /**
     * Satırlardaki kartlar. [lines] kareye oranla yerleşmiş (kutusu olmayan satır atlanır); [place] verilirse kutular o
     * alana oranlıdır ve önce kareye taşınır.
     */
    fun find(lines: List<TextLine>, place: TextBox? = null): List<Card> {
        val boxes = lines.map { line -> line.box?.let { if (place != null) it.placedIn(place) else it } }
        val order = lines.indices.filter { boxes[it] != null }.sortedBy { boxes[it]!!.top }
        val used = mutableSetOf<Int>()
        val cards = mutableListOf<Card>()
        fun height(i: Int) = boxes[i]!!.bottom - boxes[i]!!.top
        fun aligned(i: Int, j: Int, h: Double) = abs(boxes[i]!!.left - boxes[j]!!.left) <= h * ALIGNMENT * 9 / 16
        for ((position, start) in order.withIndex()) {
            if (start in used || !isTitle(lines[start].text)) continue
            val title = mutableListOf(start)
            val subtitles = mutableListOf<Int>()
            val details = mutableListOf<Int>()
            // Kartın sütunu: başlığın sol kenarının tümüyle solunda biten ya da kart genişliğinden sağda başlayan satır
            // (haritada kartın yanındaki uzaklık "124 ft", simge kırıntısı, yan menü) karta ait değildir; kartın satırları
            // arasına girip kartı bölüyordu (X: chiaki, harita kartı tanınmıyor, çevirisi sola kayıyordu).
            fun inColumn(i: Int) = boxes[i]!!.right > boxes[start]!!.left && boxes[i]!!.left < boxes[start]!!.left + MAX_WIDTH
            val rest = ArrayDeque(order.drop(position + 1).filter { it !in used && inColumn(it) })
            // Kartın yanındaki yazı: kartın şimdiye dek bulunan satırlarının tümüyle sağında başlayan satır (haritada kartın
            // sağındaki yer adı "Vice Beach", "Ocean") karta ait değildir; kartın satırları arasına girip kartı bölüyordu
            // (#1717, Xbox: kart tanınmıyor, başlık açıklamayla tek örtü). Böyle satır atlanır, kartı bitirmez.
            var reach = boxes[start]!!.right
            fun beside(i: Int) = boxes[i]!!.left > reach + height(start) * 9 / 16
            // Kart yarı saydamdır: arkasındaki haritanın yer adı kırıntısı ("istrict", 0,019 boy; başlık 0,035) başlıkla
            // alt başlık arasına girip kartı bölüyordu (#1717, CS-C95UME). Açıklama başlamadan önce, başlığın simge payından
            // da sağda başlayan alçak bir iki sözcük karta ait değildir.
            var opened = false
            fun faint(i: Int) = !opened && height(i) <= height(start) * FAINT_HEIGHT && words(lines[i].text) <= 2 &&
                boxes[i]!!.left - boxes[start]!!.left > height(start) * ICON_INDENT * 9 / 16
            fun front(): Int? {
                while (rest.isNotEmpty() && (beside(rest.first()) || faint(rest.first()))) rest.removeFirst()
                return rest.firstOrNull()
            }
            fun second(): Int? = rest.drop(1).firstOrNull { !beside(it) }
            fun take(i: Int) {
                reach = maxOf(reach, boxes[i]!!.right)
                rest.removeFirst()
            }
            // Açıklamanın ilk satırı: cümle satırı ya da sözcükleri cümle gibi yazılmış kısa satır ("Nautical-themed
            // souvenir") ki altında küçük harfle süren cümle satırı var; böyle satır alt başlık değildir.
            fun opensBody(i: Int, next: Int?): Boolean {
                // Fiyatla başlayan kısa satır ("$150 - Collectibles to sell") alt başlıktır: açıklamaya katılıp cümleyi bozuyordu (#1391).
                if (startsWithPrice(lines[i].text) && words(lines[i].text) <= DETAIL_WORDS) return false
                // "ⓘ Safe code: 1680" bilgi satırıdır, açıklamayı açmaz (#1717).
                if (isInfoLine(lines[i].text)) return false
                if (isSentence(lines[i].text)) return true
                return sentenceCased(lines[i].text, 2) && next != null && aligned(next, i, height(i)) &&
                    lines[next].text.firstOrNull()?.isLowerCase() == true && isSentence(lines[next].text) &&
                    abs(height(next) - height(i)) <= height(i) * 0.3 && boxes[next]!!.top - boxes[i]!!.bottom <= height(i) * LINE_GAP
            }
            // Başlık iki satıra sarılmış olabilir.
            front()?.let { next ->
                if (isTitle(lines[next].text) && aligned(next, start, height(start)) &&
                    boxes[next]!!.top - boxes[start]!!.bottom <= height(start) * 0.6) {
                    title.add(next)
                    take(next)
                }
            }
            var last = title.last()
            val titleHeight = height(start)
            // Başlığın solunda görev resmi (portre) olabilir: açıklama resmin altından, başlıktan daha solda başlar (#856).
            fun underTitle(i: Int) = aligned(i, start, titleHeight) || (boxes[i]!!.left < boxes[start]!!.left &&
                boxes[start]!!.left - boxes[i]!!.left <= titleHeight * PICTURE_WIDTH * 9 / 16)
            // Simgeli alt başlık ("? New activity", "★ No vehicle to sell"): simge okunmayınca satır başlıktan simge payı kadar
            // sağda başlar ve cümle gibi yazılmış olabilir; açıklama başlıkla hizalı başladığı için alt başlıktır. Hizalı
            // sayılmadığı için kart tanınmıyor, kartın bütün yazısı tek, iri örtüde çiziliyordu (#1717, CS-C95UME: dört kart).
            fun iconLed(i: Int): Boolean {
                val indent = boxes[i]!!.left - boxes[start]!!.left
                return indent > titleHeight * ALIGNMENT * 9 / 16 && indent <= titleHeight * ICON_INDENT * 9 / 16
            }
            // Alt başlık başlıkla hizalı; portreli kartta "ⓘ Safe code: 1680" bilgi satırı portrenin altından başlar (#1717).
            while (true) {
                val next = front() ?: break
                if (words(lines[next].text) > DETAIL_WORDS || isTitle(lines[next].text) ||
                    !(iconLed(next) || (!opensBody(next, second()) &&
                        (aligned(next, start, titleHeight) || (isInfoLine(lines[next].text) && underTitle(next))))) ||
                    boxes[next]!!.top - boxes[last]!!.bottom > titleHeight * TITLE_GAP) break
                subtitles.add(next)
                last = next
                take(next)
            }
            // Yazı tanıma açıklamanın ilk satırının kutusunu bazen alttaki satıra binecek kadar uzun ölçüyor (#1717, Vision:
            // 0,054 boyunda satır, altındaki 0,023): satırın boyu o zaman kutusu binen, hizalı devam satırınınkidir. Başlıktan
            // TALL_LINE katına kadar uzun okunan satır kendi boyundadır (#1717, otomatik alanda başlık 0,028, satır 0,037).
            fun lineHeight(i: Int): Double? {
                if (height(i) <= titleHeight * TALL_LINE) return height(i)
                val next = second() ?: return null
                return if (boxes[next]!!.top < boxes[i]!!.bottom && aligned(next, i, height(next)) &&
                    height(next) <= titleHeight * 1.1) height(next) else null
            }
            val first = front() ?: continue
            if (!opensBody(first, second()) || !underTitle(first) ||
                boxes[first]!!.top - boxes[last]!!.bottom > titleHeight * TITLE_GAP) continue
            val line = lineHeight(first) ?: continue
            val body = mutableListOf(first)
            last = first
            opened = true
            take(first)
            while (true) {
                val next = front() ?: break
                // Alt satır cümlenin devamı: yazı boyu benzer; küçük harfle başlayan kısa son satır ("treasure.") harfleri
                // kısa diye daha alçak okunabilir. Sıradaki görevin BÜYÜK HARFLİ başlığı açıklamaya katılmaz (görev listesi).
                val unfinished = !SubtitleStabilizer.endsSentence(lines[last].text.trim())
                // Bitmemiş cümlenin altındaki bir iki sözcüklük kısa satır ("No", "and") harfleri kısa diye daha alçak okunsa da
                // cümlenin devamıdır: ayrıntı sanılıp tek başına çevriliyordu ("Hayır!", #1391).
                val shortTail = words(lines[next].text) <= TAIL_WORDS && height(next) >= line * 0.5 && height(next) <= line * 1.5 &&
                    unfinished
                // Yazı tanıma cümlenin sonraki iki üç satırını tek satır kutusunda okuyabiliyor (#1717, Xbox: "Dimez perform
                // their new track at the / Jack of Hearts." 2,9 satır boyunda): bitmemiş cümlenin altındaki, MULTI_ROWS satıra
                // kadar uzun cümle satırı da devamdır; açıklama ilk satırında kesilip kalanı ayrı çevriliyordu.
                val multiRow = height(next) <= line * MULTI_ROWS && isSentence(lines[next].text) && unfinished
                val continuation = shortTail || multiRow ||
                    (lines[next].text.firstOrNull()?.isLowerCase() == true && height(next) <= line * 1.5 && unfinished)
                if (!aligned(next, first, line) || isTitle(lines[next].text) ||
                    (abs(height(next) - line) > line * 0.3 && !continuation)) break
                val gap = boxes[next]!!.top - boxes[last]!!.bottom
                // Satır ya cümlenin devamı (dar boşluk) ya da yeni bir açıklama paragrafı: daha geniş boşluk, önceki satır
                // cümleyi bitirmiş ve yeni satır ayrıntı satırından uzun bir cümle ("Distance 2.4 mi" ayrıntıdır).
                val paragraph = gap <= line * PARAGRAPH_GAP && isSentence(lines[next].text) && words(lines[next].text) > 3 &&
                    SubtitleStabilizer.endsSentence(lines[last].text.trim())
                if (gap > line * LINE_GAP && !paragraph) break
                body.add(next)
                last = next
                take(next)
            }
            val right = body.maxOf { boxes[it]!!.right }
            // Altında cümle olan BÜYÜK HARFLİ satır ayrıntı değil, sıradaki görevin başlığıdır.
            fun nextTitle(i: Int): Boolean {
                if (!isTitle(lines[i].text)) return false
                val after = order.firstOrNull { it != i && boxes[it]!!.top > boxes[i]!!.bottom - 1e-9 } ?: return false
                return isSentence(lines[after].text) && boxes[after]!!.top - boxes[i]!!.bottom <= height(i) * TITLE_GAP
            }
            while (true) {
                val next = front() ?: break
                if (nextTitle(next) || words(lines[next].text) > DETAIL_WORDS || height(next) > line * 1.3 ||
                    boxes[next]!!.top - boxes[last]!!.bottom > line * DETAIL_GAP ||
                    !(aligned(next, first, line) || abs(boxes[next]!!.right - right) <= line * ALIGNMENT * 9 / 16)) break
                details.add(next)
                last = next
                take(next)
            }
            val card = Card(title, subtitles, body, details, isPlaceTitle(title.joinToString(" ") { lines[it].text }))
            val span = card.all.map { boxes[it]!! }
            if (body.sumOf { words(lines[it].text) } < BODY_WORDS || span.maxOf { it.right } - span.minOf { it.left } > MAX_WIDTH) continue
            used.addAll(card.all)
            cards.add(card)
        }
        return cards
    }

    /**
     * Bilgi satırı (#1717, GTA 6 haritasında portreli görev kartı: "ⓘ Safe code: 1680"): başında simge kırıntısı olabilen
     * (yazı tanıma ⓘ'yi "i", "®", "(i)" okuyor ya da hiç okumuyor) kısa "Etiket: değer" satırı. Açıklamayı açmaz, alt
     * başlıktır: açıklamaya katılıp başlıkla birlikte tek örtüde çiziliyordu. Etiket bir üç sözcük, satır en çok
     * [DETAIL_WORDS] sözcük. Mac/iPhone ve Windows aynı.
     */
    fun isInfoLine(text: String): Boolean {
        val parts = IconText.plain(text).split(Regex("\\s+")).filter { it.isNotEmpty() }.toMutableList()
        if (parts.size > 1 && (parts[0] in INFO_ICONS || parts[0].none { it.isLetter() })) parts.removeAt(0)
        val joined = parts.joinToString(" ")
        val colon = joined.indexOf(':')
        if (parts.size > DETAIL_WORDS || colon < 0) return false
        val label = joined.substring(0, colon).split(' ').filter { it.isNotEmpty() }
        val value = joined.substring(colon + 1)
        return label.size in 1..3 && label.all { word -> word.all { it.isLetter() } } && value.any { it.isLetterOrDigit() }
    }

    /** Bilgi simgesinin (ⓘ) okunuşları. */
    val INFO_ICONS = setOf("i", "I", "(i)", "ⓘ", "®", "©", "@", "0", "O", "o")

    /**
     * Başlık: en az üç harf, harflerinin çoğu büyük, en çok [TITLE_WORDS] sözcük, nokta ile bitmez; noktalı kısaltmayla
     * biten işletme adı ("HIT DONOVAN BANKS & CO.", #1717) başlıktır.
     */
    fun isTitle(text: String): Boolean {
        val plain = IconText.plain(text).trim()
        return plain.count { it.isLetter() } >= 3 && TextStyleSampler.isUpper(plain) && words(plain) in 1..TITLE_WORDS &&
            (!plain.endsWith(".") || plain.split(' ').last().uppercase() in TITLE_ABBREVIATIONS)
    }

    /** Başlığın sonundaki noktalı kısaltmalar (işletme adı). */
    val TITLE_ABBREVIATIONS = setOf("CO.", "INC.", "LTD.", "CORP.", "BROS.", "JR.", "SR.")

    /**
     * Cümle satırı: en az üç sözcük, harflerinin en az %40'ı küçük ve ilkinden sonra küçük harfle başlayan bir sözcüğü
     * var (her sözcüğü büyük harfle başlayan "Lucia · Story Mission" alt başlıktır).
     */
    fun isSentence(text: String): Boolean = sentenceCased(text, 3)

    /** En az [words] sözcük, harflerin en az %40'ı küçük, ilkinden sonra küçük harfle başlayan sözcük var. */
    fun sentenceCased(text: String, words: Int): Boolean {
        val letters = text.filter { it.isLetter() }
        val parts = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        return parts.size >= words && letters.isNotEmpty() && letters.count { it.isLowerCase() } >= 0.4 * letters.length &&
            parts.drop(1).any { it.first().isLowerCase() }
    }

    private fun words(text: String) = text.split(Regex("\\s+")).count { it.isNotEmpty() }

    /** Açıklamanın sonuna katılan kısa satır en çok bu kadar sözcük. */
    const val TAIL_WORDS = 2

    /** Tek kutuda okunan birkaç satırlık açıklama devamı en çok satır yüksekliğinin bu katı boydadır. */
    const val MULTI_ROWS = 4.5

    /** Satır fiyatla başlıyor ("$150 - Collectibles to sell", "150$"). */
    fun startsWithPrice(text: String): Boolean {
        val first = IconText.plain(text).trim().split(' ').firstOrNull { it.isNotEmpty() } ?: return false
        return (first[0] in "$€£" || first[0].isDigit()) && first.any { it.isDigit() }
    }

    /**
     * Konum kartının başlığı bir yer adıdır (#1391, GTA 6 haritası: "PAY 'N' SPRAY - PORT GELLHORN", "BUCK'S JEWELRY &
     * PAWN", "PAWN GUN - PORT GELLHORN"): çevrilmez, özgün yazı görünür kalır. Motor yer adını sözcük sözcük çeviriyor
     * ("LİMAN GELLHORN"), başlığı açıklamayla bir tutup kartın üstüne taşan tek kutu çiziyordu. Görev başlığı ("STEAL
     * VEHICLES FOR MOSES", fiille başlar) değildir. Yer adı: "AD - SEMT", iyelik ("BUCK'S"), "&", "'N'" ya da son sözcüğü
     * işletme/yer türü. Mac/iPhone ve Windows aynı.
     */
    fun isPlaceTitle(text: String): Boolean {
        val plain = IconText.plain(text).trim()
        if (!TextStyleSampler.isUpper(plain)) return false
        val tokens = plain.split(' ').filter { it.isNotEmpty() }.map { it.uppercase(java.util.Locale.ROOT) }
        if (tokens.isEmpty() || tokens[0] in MISSION_VERBS) return false
        if (tokens.any { it == "-" || it == "–" || it == "&" || it == "'N'" || it == "’N’" }) return true
        if (tokens.any { it.length > 2 && (it.endsWith("'S") || it.endsWith("’S")) }) return true
        return tokens.last() in PLACE_NOUNS
    }

    /** Görev başlığını açan fiiller (BÜYÜK HARFLİ başlıkta; UiCommands görev fiilleri ve haritadaki görev türleri). */
    val MISSION_VERBS = setOf(
        "HIT", "ROB", "MEET", "VISIT", "FIND", "CHECK", "GO", "HEAD", "RETURN", "CALL", "FOLLOW", "STEAL", "PROTECT", "CHASE",
        "RESCUE", "DEFEND", "EXPLORE", "INVESTIGATE", "PICK", "HELP", "DELIVER", "COLLECT", "ESCAPE", "KILL", "TAKE", "GET",
        "LOSE", "DESTROY", "DRIVE", "BUY", "SELL", "WIN", "SURVIVE",
    )

    /** Konum kartı başlığının son sözcüğü olan işletme ve yer türleri. */
    val PLACE_NOUNS = setOf(
        "PAWN", "GARAGE", "CABARET", "CLUB", "BAR", "DINER", "MOTEL", "HOTEL", "SHOP", "STORE", "BANK", "MARKET", "SALON", "GYM",
        "CLINIC", "HOSPITAL", "DEALERSHIP", "CUSTOMS", "LOUNGE", "CASINO", "MARINA", "PIER", "MALL", "PLAZA", "MOTORS", "AUTOS",
        "TATTOO", "BARBER", "CAFE", "RESTAURANT", "NIGHTCLUB", "THEATER", "THEATRE", "ARCADE", "AMMU-NATION", "SPRAY", "BOWLING",
        "LIQUOR", "PHARMACY",
    )

    /** [trace]: en çok bu kadar satır ve blok yazılır. */
    const val TRACE_ROWS = 10
    /** [trace]: satırın metni en çok bu kadar karakter. */
    const val TRACE_TEXT = 20

    /**
     * Harita kartının tanı satırı (#1717, Windows beta.123, Xbox): kart satırlarının karedeki kutuları (oranla x,y g×y),
     * her satırın kartta ne olduğu (B başlık, A alt başlık, G açıklama, Y ayrıntı, - kart dışı), kartın tanınıp
     * tanınmadığı ve çizilen blokların kutuları. Günlükte yalnız çizilen kutuların boyu vardı; açıklamanın örtüsü kartın
     * solundan haritaya taşıyor, portreli başlık açıklamanın üstüne biniyordu, satırların yeri bilinmediği için neden
     * bulunamıyordu. Kart bulunmadığında da başlık ve cümle satırı birlikteyse (kart adayı) yazılır; öbür okumalarda null.
     * Satır metninin yalnız ilk [TRACE_TEXT] karakteri. Kutular [place] verilirse önce kareye taşınır. Windows
     * (MissionCard.Trace) ve Mac/iPhone (MissionCard.trace) aynı biçim.
     */
    fun trace(lines: List<TextLine>, cards: List<Card>, groups: List<ScreenTranslation.Group>, place: TextBox? = null): String? {
        if (lines.isEmpty() || lines.any { it.box == null }) return null
        if (cards.isEmpty() && !(lines.any { isTitle(it.text) } && lines.any { isSentence(it.text) })) return null
        fun n(value: Double) = String.format(java.util.Locale.ROOT, "%.3f", value)
        fun placed(box: TextBox) = if (place != null) box.placedIn(place) else box
        fun box(b: TextBox) = "${n(b.left)},${n(b.top)} ${n(b.right - b.left)}×${n(b.bottom - b.top)}"
        fun short(text: String): String {
            val plain = IconText.plain(text).replace('"', '\'').trim()
            return if (plain.length <= TRACE_TEXT) plain else plain.take(TRACE_TEXT).trimEnd()
        }
        val roles = Array(lines.size) { "-" }
        for (card in cards) {
            card.title.forEach { roles[it] = "B" }
            card.subtitles.forEach { roles[it] = "A" }
            card.body.forEach { roles[it] = "G" }
            card.details.forEach { roles[it] = "Y" }
        }
        val order = lines.indices.sortedBy { lines[it].box!!.top }
        val head = cards.firstOrNull()?.let { lines[it.title[0]].text }
            ?: order.map { lines[it].text }.firstOrNull { isTitle(it) } ?: lines[order[0]].text
        val state = if (cards.isEmpty()) "kart tanınmadı"
            else "kart tanındı ×${cards.size}${if (cards.any { it.place }) " (konum kartı)" else ""}"
        val rows = order.take(TRACE_ROWS).joinToString(" | ") { "${roles[it]} \"${short(lines[it].text)}\" ${box(placed(lines[it].box!!))}" }
        val more = if (order.size > TRACE_ROWS) " | +${order.size - TRACE_ROWS}" else ""
        val blocks = if (groups.isEmpty()) "" else ": " + groups.take(TRACE_ROWS).joinToString(" | ") { box(placed(it.box)) } +
            (if (groups.size > TRACE_ROWS) " | +${groups.size - TRACE_ROWS}" else "")
        return "kart izi \"${short(head)}\": $state; satırlar ${lines.size}: $rows$more; bloklar ${groups.size}$blocks"
    }

    /** Kartın kutusu yardım kutularının durduğu sol üst köşede mi (oradaki başlıklı kutu bir ipucudur, görev kartı değil). */
    fun inHelpCorner(box: TextBox): Boolean = box.left < 0.25 && box.top < 0.3

    /** Kart paneli düz zemin sayılırken izin verilen sapma, düz zemin eşiğinin bu katı. */
    const val PANEL_SLACK = 1.5

    /**
     * Kartın yazıları düz bir panelin üstünde mi (harita ya da oyun dünyasının dokulu zemininde duran yazı kart değildir).
     * Harita kartı yarı saydamdır: arkadaki harita zemini satırdan satıra biraz değiştirir, sıkıştırılmış görüntüde harf
     * kenarları da zemine karışır; kart bu yüzden düz zemin eşiğinin [PANEL_SLACK] katına kadar paneldir (X: chiaki,
     * harita kartı tanınmıyordu). Dokulu dünya zemini bu sınırın çok üstündedir.
     */
    fun onPanel(frame: GrayFrame, lines: List<TextLine>): Boolean {
        val boxes = lines.mapNotNull { it.box }
        if (boxes.isEmpty()) return false
        val box = boxes.reduce { a, b -> a.union(b) }
        val heights = boxes.map { it.bottom - it.top }.sorted()
        val style = TextStyleSampler.sample(
            frame, (box.left * frame.width).toInt(), (box.top * frame.height).toInt(),
            kotlin.math.ceil(box.right * frame.width).toInt(), kotlin.math.ceil(box.bottom * frame.height).toInt(),
            heights[heights.size / 2] * frame.height, lines.joinToString(" ") { it.text },
            boxes.map { it.left to it.right }, flatLimit = TextStyleSampler.FLAT_DEVIATION * PANEL_SLACK,
        ) ?: return false
        return style.surface.flat
    }

    /** Kartın çeviri grupları: başlık (sarılmışsa tek parça), alt başlıklar ve ayrıntılar tek tek, açıklama paragraflarıyla. */
    fun groups(card: Card, lines: List<TextLine>): List<ScreenTranslation.Group> {
        fun group(indices: List<Int>, joined: Boolean): ScreenTranslation.Group {
            val own = indices.map { lines[it] }
            val boxes = own.map { it.box!! }
            val heights = boxes.map { it.bottom - it.top }.sorted()
            val icons = ScreenText.paragraphIcons(own)
            val paragraphs = if (joined) listOf(own.joinToString(" ") { it.text.trim() }) else ScreenText.paragraphs(own)
            val slots = if (joined) listOf(icons.flatten()) else icons
            return ScreenTranslation.Group(paragraphs, boxes.reduce { a, b -> a.union(b) }, heights[heights.size / 2],
                if (slots.any { it.isNotEmpty() }) slots else null, rows = ScreenTranslation.rows(own))
        }
        // Konum kartında başlık (yer adı) çevrilmez; açıklamanın sarılmış satırları tek cümle olarak birlikte çevrilir ve
        // tek blokta çizilir (#1391: satır satır bölünüp yarısı çevriliyordu).
        val title = if (card.place) emptyList() else listOf(group(card.title, true))
        return title + card.subtitles.map { group(listOf(it), true) } +
            listOf(group(card.body, card.place)) + card.details.map { group(listOf(it), true) }
    }
}
