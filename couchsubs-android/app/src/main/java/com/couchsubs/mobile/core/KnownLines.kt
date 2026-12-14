// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.io.File
import java.util.concurrent.Executors

/**
 * Oyunun bilinen altyazı satırları (Mac/iPhone: CouchSubsCore/KnownLines.swift; Windows: KnownLines.cs; aynı kurallar ve
 * eşikler, ortak deneme verisi core/Tests/CouchSubsCoreTests/Fixtures/known-lines.json). Altyazı alanında okunan yazı
 * oyunun metin dökümünün diyalog satırlarında yoksa tabela, telefon mesajı ya da HUD yazısıdır ve gösterilmez. Küme
 * (tools/packs/knownlines.py) İngilizce metin taşımaz: yalnız [PackKey] anahtarları ve [PackFuzzy] imzaları. Dosya: gzip'li
 * JSON {"format":1,"kind":"known","id","title","count","keys","fuzzy"}; keys işaretsiz sıralı u64 anahtarların 8 baytlık
 * little-endian dizisi (base64). Kimlik "-known" ile biter.
 *
 * Satır kuralları: konuşan adı atılır. Adsız satır en çok [SPOKEN_WORDS] sözcükse küçük harf ve cümle noktalaması ister, her
 * uzunlukta da tümü büyük harfli ve noktalamasız olamaz (tabela "OPEN", "NO PARKING" dökümde de birinin cümlesi olarak
 * geçiyor). En çok [SHORT_WORDS] sözcüklü satır yalnız tam anahtarla; daha uzunu tam anahtarla, cümle cümle, tek OCR
 * düzeltmesiyle ya da bulanık imzayla bulunur.
 */
class KnownLines private constructor(
    val id: String,
    val title: String,
    /** Dosyadaki sıra (işaretsiz sıralı); bulanık imzaların sırası buna bağlı. */
    keys: LongArray,
    private val fuzzy: PackFuzzyIndex?,
) {
    /** İşaretli karşılaştırmayla sıralı olsun diye işaret biti çevrilmiş anahtarlar (ikili arama). */
    private val flipped = LongArray(keys.size) { keys[it] xor Long.MIN_VALUE }

    val count get() = flipped.size
    internal val hasFuzzy get() = fuzzy != null

    /** Bulunuş (zayıflık sırasıyla); günlükteki adı [label]. */
    enum class How(val label: String) { EXACT("tam"), SENTENCES("cümle cümle"), CORRECTED("düzeltmeyle"), FUZZY("bulanık") }

    /** Okumanın bilinen kısmı: gösterilecek yazı, atılan satırlar ve bulunan satırların en zayıf bulunuşu. */
    data class Verdict(val text: String, val dropped: List<String>, val how: How)

    companion object {
        const val SHORT_WORDS = 3
        const val SPOKEN_WORDS = 5
        const val MAX_JOINED_LINES = 3
        const val ID_SUFFIX = "-known"

        /** Dosya adı küme dosyası mı ("gta-6-known.json.gz"). */
        fun isKnownFile(name: String) = GamePackLibrary.baseName(name).endsWith(ID_SUFFIX)

        /** @throws InvalidPackException dosya küme değil ya da bozuk. */
        fun decode(data: ByteArray, name: String): KnownLines {
            val json = if (data.size >= 2 && data[0] == 0x1f.toByte() && data[1] == 0x8b.toByte()) GamePack.decompress(data) else data
            val parsed = PackJson.parse(json, { _, _ -> })
            val strings = parsed.rootStrings.toMap()
            if (strings["kind"] != "known" || parsed.format != 1.0) throw InvalidPackException("Bilinen satır kümesi değil")
            val raw = try {
                java.util.Base64.getDecoder().decode(strings["keys"] ?: "")
            } catch (error: IllegalArgumentException) {
                throw InvalidPackException("Küme anahtarları bozuk", error)
            }
            if (raw.isEmpty() || raw.size % 8 != 0) throw InvalidPackException("Küme anahtarları bozuk")
            val buffer = java.nio.ByteBuffer.wrap(raw).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val keys = LongArray(raw.size / 8) { buffer.getLong(it * 8) }
            // Yazılan sayı anahtarlarla uyuşmazsa dosya yarım ya da bozuk (Mac ve Windows aynı).
            parsed.count?.let { if (it != keys.size.toDouble()) throw InvalidPackException("Küme sayısı uyuşmuyor") }
            for (index in 1 until keys.size) {
                if (java.lang.Long.compareUnsigned(keys[index - 1], keys[index]) >= 0) throw InvalidPackException("Küme sırasız")
            }
            val id = parsed.id?.takeIf { it.isNotEmpty() } ?: name
            val title = parsed.title?.takeIf { it.isNotEmpty() } ?: id
            return KnownLines(id, title, keys, parsed.fuzzy?.let { PackFuzzyIndex.decode(it, keys) })
        }

        /** Kısa satır konuşma gibi mi: küçük harf var ve cümle noktalamasıyla biter ya da ayraç içinde ses notu ("[grunts]"). */
        internal fun looksSpoken(text: String): Boolean {
            val trimmed = text.trim()
            if (!hasLowercase(trimmed)) return false
            if (trimmed.isNotEmpty() && trimmed.first() in "[(" && trimmed.last() in "])") return true
            return endsCard(trimmed)
        }

        /** Altyazı kartının sonu: cümle noktalaması ya da kartı bölen virgül, noktalı virgül, iki nokta, kesilen konuşmanın
         *  tiresi ("Two years for you,", "Hey, wait a sec-"); kapanan tırnak ve parantez yok sayılır (Mac ve Windows aynı). */
        internal fun endsCard(text: String): Boolean {
            val trimmed = text.trim().trimEnd('"', '\'', '”', '’', '»', ')', ']')
            return trimmed.isNotEmpty() && trimmed.last() in ".!?…,;:-–—"
        }

        /**
         * Altyazıya yapışmış çöp kırpılmış hâller ("Appreciate you. BLORIANA", "Worthless asshole! 866", "EA - LEONIDA - E
         * You fuckin' suck!", "You're one of the good ones. Deepe", "ạSup, bro?"): baştaki ve sondaki küçük harfsiz
         * kırıntılar (büyük harfli sözcük, sayı, işaret; tek başına "I" ve "A" sözcüktür); cümle bittikten sonra kalan
         * noktalamasız tek sözcük; başa yapışmış ASCII dışı harf. Kalan yazıda küçük harf olmalı (Mac ve Windows aynı).
         */
        internal fun junkTrimmed(text: String): List<String> {
            val tokens = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            fun isJunk(token: String): Boolean {
                val lower = token.codePoints().anyMatch { Character.isLetter(it) && Character.isLowerCase(it) }
                return !lower && token != "I" && token != "A"
            }
            var start = 0
            var end = tokens.size
            while (start < end && isJunk(tokens[start])) start++
            while (end > start && isJunk(tokens[end - 1])) end--
            val output = mutableListOf<String>()
            fun add(parts: List<String>) {
                val candidate = parts.joinToString(" ")
                if (hasLowercase(candidate) && candidate != text && candidate !in output) output += candidate
            }
            val kept = tokens.subList(start, end)
            add(kept)
            if (kept.size >= 3 && !SubtitleStabilizer.endsSentence(kept.last()) && SubtitleStabilizer.endsSentence(kept[kept.size - 2])) {
                add(kept.dropLast(1))
            }
            if (kept.isNotEmpty()) {
                val points = kept[0].codePoints().toArray()
                var cut = 0
                while (cut < points.size && Character.isLetter(points[cut]) && points[cut] >= 128) cut++
                if (cut > 0 && cut < points.size && points[cut] < 128) add(listOf(String(points, cut, points.size - cut)) + kept.drop(1))
            }
            return output
        }

        internal fun hasLowercase(text: String) = text.any { it.isLowerCase() }

        /**
         * Yazı tanıma satır sonundaki "!"yi sık sık "l", "I", "1" ya da "|" okuyor ("Ay, my bad, brol", "A'ightl"); küçük
         * harften sonra satır sonunda bu harflerden biri varsa "!" konmuş hâli, yoksa null. Tabela büyük harfli olduğu için
         * etkilenmez (Mac ve Windows aynı).
         */
        /** Satırın canon hâlinin tek bir boşluk düzeltmesiyle olabileceği hâller: bir sözcük ikiye bölünür ya da yan yana
         *  iki sözcük birleşir (kod noktası sınırında). */
        internal fun respaced(text: String): List<String> {
            val words = PackKey.canon(text).split(' ').filter { it.isNotEmpty() }
            val output = mutableListOf<String>()
            for ((index, word) in words.withIndex()) {
                for (cut in 1 until word.length) {
                    if (word[cut].isLowSurrogate()) continue
                    val parts = words.toMutableList()
                    parts[index] = word.substring(0, cut) + " " + word.substring(cut)
                    output += parts.joinToString(" ")
                }
            }
            for (index in 0 until words.size - 1) {
                val parts = words.take(index) + (words[index] + words[index + 1]) + words.drop(index + 2)
                output += parts.joinToString(" ")
            }
            return output
        }

        internal fun bangRepaired(text: String): String? {
            val trimmed = text.trim()
            var end = trimmed.length
            while (end > 0 && trimmed[end - 1] in "\"'”’)]") end--
            if (end < 2 || trimmed[end - 1] !in "lI1|" || !trimmed[end - 2].isLowerCase()) return null
            return trimmed.substring(0, end - 1) + "!" + trimmed.substring(end)
        }
    }

    private fun contains(key: Long) = java.util.Arrays.binarySearch(flipped, key xor Long.MIN_VALUE) >= 0

    private fun containsText(text: String) = PackKey.keyNumber(text)?.let(::contains) ?: false

    /**
     * Okumanın bilinen kısmı; hiçbir satırı bilinmiyorsa null. Önce okumanın tamamı (satırlar boşlukla birleşik); bulanık
     * eşleşme fazlalığı da kabul ettiği için çok satırlı okumada o zaman önce satır satır bakılır: her satırdan başlayarak
     * alt alta en çok [MAX_JOINED_LINES] satır birlikte, uzundan kısaya; bulunmayan satır atılır.
     */
    fun check(text: String): Verdict? {
        val lines = text.replace("\r\n", "\n").split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        if (lines.isEmpty()) return null
        val whole = knows(lines.joinToString(" "))
        val all = whole?.let { how ->
            Verdict(if (lines.size == 1) shown(lines[0], how) else lines.joinToString("\n"), emptyList(), how)
        }
        // Bulanık ya da düzeltmeli eşleşme fazlalığı (köşe yazısı, tabela: "From the hook spot. / PATRIOT BEER") da kabul
        // eder: çok satırlı okumada önce satır satır bakılır, bir satır bile bulunamazsa bütün okumanın eşleşmesi kalır.
        if (lines.size == 1 || (whole != null && whole < How.CORRECTED)) return all
        lineByLine(lines)?.let { return it }
        if (whole != null) withoutCrumbs(lines)?.let { (kept, dropped, how) -> return Verdict(kept.joinToString("\n"), dropped, how) }
        return all
    }

    /**
     * Düzeltmeyle ya da bulanık bulunan satır grubunun başındaki ve sonundaki küçük harfsiz kırıntı satırları (canlı GTA 6
     * denemesi: "ALO 344 / Let's get some new clothes."): çöp kırpma grubu kırıntıyla birlikte kabul ediyordu, kırıntı
     * çeviriye gidiyordu. Onlarsız grup da bulunuyorsa (kalan, atılan, bulunuş); değilse null (Mac ve Windows aynı).
     */
    private fun withoutCrumbs(group: List<String>): Triple<List<String>, List<String>, How>? {
        var start = 0
        var end = group.size
        while (start < end && !hasLowercase(group[start])) start++
        while (end > start && !hasLowercase(group[end - 1])) end--
        if (start >= end || end - start >= group.size) return null
        val how = knows(group.subList(start, end).joinToString(" ")) ?: return null
        val kept = if (end - start == 1) listOf(shown(group[start], how)) else group.subList(start, end).toList()
        return Triple(kept, group.subList(0, start) + group.subList(end, group.size), how)
    }

    private fun lineByLine(lines: List<String>): Verdict? {
        val kept = mutableListOf<String>()
        val dropped = mutableListOf<String>()
        var weakest = How.EXACT
        var start = 0
        while (start < lines.size) {
            var found = false
            for (end in minOf(lines.size, start + MAX_JOINED_LINES) downTo start + 1) {
                // Okumanın tamamı yukarıda denendi.
                if (start == 0 && end == lines.size) continue
                val how = knows(lines.subList(start, end).joinToString(" ")) ?: continue
                val trimmed = if (end - start > 1 && how >= How.CORRECTED) withoutCrumbs(lines.subList(start, end)) else null
                if (trimmed != null) {
                    kept += trimmed.first
                    dropped += trimmed.second
                    if (trimmed.third > weakest) weakest = trimmed.third
                } else {
                    if (end - start == 1) kept += shown(lines[start], how) else kept += lines.subList(start, end)
                    if (how > weakest) weakest = how
                }
                start = end
                found = true
                break
            }
            if (!found) {
                dropped += lines[start]
                start++
            }
        }
        return if (kept.isEmpty()) null else Verdict(kept.joinToString("\n"), dropped, weakest)
    }

    /** Tek satır (ya da birleştirilmiş satırlar) bilinen bir altyazı mı. Konuşan adı varsa önce adsız gövde aranır. */
    internal fun knows(line: String): How? {
        SpeakerPrefix.split(line)?.let { return knowsBody(it.body, named = true) ?: knowsBody(line, named = false) }
        knowsBody(line, named = false)?.let { return it }
        return PackLookup.looseLabel(line)?.let { knowsBody(it.second, named = true) }
    }

    /** Satır bulunamazsa sonundaki ünlem okuma hatası düzeltilip bir kez daha denenir ([bangRepaired]). */
    private fun knowsBody(body: String, named: Boolean): How? {
        knowsRead(body, named)?.let { return it }
        bangRepaired(body)?.let { repaired -> knowsRead(repaired, named)?.let { return maxOf(it, How.CORRECTED) } }
        if (knowsRespaced(body)) return How.CORRECTED
        return if (junkTrimmed(body).any { knowsTrimmed(it, named) }) How.CORRECTED else null
    }

    /** Bulunan tek satırın gösterilecek hâli: düzeltmeyle bulunduysa yapışık çöp kırpılmış hâli ([shown]), cümle cümle
     *  bulunduysa her cümlesinin ([shownSentences]); tam ya da bulanık bulunduysa satırın kendisi. */
    internal fun shown(line: String, how: How): String = when (how) {
        How.EXACT, How.FUZZY -> line
        How.SENTENCES -> shownSentences(line)
        How.CORRECTED -> shown(line)
    }

    /**
     * Cümle cümle bulunan satırda cümlelerden birinin yapışık çöpü kırpılarak bulunmuş olabilir (canlı GTA 6 günlüğü:
     * "INTWS VC8 It's complicated. You know, they were Guardia Brothers." kapıdan geçti ama pakete çöpüyle gitti, TV'de
     * "INTWS VC8 Karmaşık. …" göründü). Her cümle [shown] ile kırpılır; hiçbiri değişmediyse satırın kendisi.
     * Mac/iPhone ve Windows aynı.
     */
    internal fun shownSentences(line: String): String {
        var changed = false
        val text = SubtitleSegmenter.split(line).joinToString("") { piece ->
            if (!piece.translate) piece.text else shown(piece.text).also { if (it != piece.text) changed = true }
        }
        return if (changed) text else line
    }

    /**
     * Düzeltmeyle bulunan tek satır yapışık çöp kırpılarak bulunuyorsa kırpılmış hâli (çeviriye "BLORIANA", "866", "ạ"
     * gitmesin; konuşan adı kalır); satırın kendisi tam bulunuyorsa ya da kırpılmış hâli bulunmuyorsa satırın kendisi.
     */
    internal fun shown(line: String): String {
        SpeakerPrefix.split(line)?.let { speaker ->
            if (knowsRead(speaker.body, named = true) == How.EXACT) return line
            val candidate = junkTrimmed(speaker.body).firstOrNull { knowsTrimmed(it, named = true) } ?: return line
            return speaker.name + ": " + candidate
        }
        if (knowsRead(line, named = false) == How.EXACT) return line
        return junkTrimmed(line).firstOrNull { knowsTrimmed(it, named = false) } ?: line
    }

    /** Kırpılan uzun satırda sondaki noktalama çöple birlikte gitmiş olabilir ("The fuck is going on 260"): noktalama şartı
     *  aranmaz; kısa satır yine konuşma gibi olmalı. */
    private fun knowsTrimmed(candidate: String, named: Boolean): Boolean {
        val long = PackKey.canon(candidate).split(' ').count { it.isNotEmpty() } > SHORT_WORDS
        return knowsRead(candidate, named || long) != null
    }

    /**
     * Yazı tanıma kısa satırda sözcük arasındaki boşluğu ve sondaki noktalamayı birlikte yutabiliyor ("Whatup", dökümde
     * "What up?"; "Aight, man.", dökümde "A'ight, man."). Küçük harfli, en çok [SPOKEN_WORDS] sözcüklü satır olduğu gibi bulunamadıysa tek bir sözcük
     * bölme ya da iki sözcük birleştirme düzeltmesiyle ([respaced]) tam anahtar aranır. Doğru okunmuş tabela düzeltme
     * gerektirmediği için yine reddedilir (Mac ve Windows aynı).
     */
    private fun knowsRespaced(body: String): Boolean {
        if (!hasLowercase(body) || PackKey.canon(body).split(' ').count { it.isNotEmpty() } > SPOKEN_WORDS) return false
        return respaced(body).any { text -> PackKey.canonNumber(text)?.let(::contains) ?: false }
    }

    private fun knowsVariant(body: String) = PackFuzzy.variants(body).any { variant ->
        // ASCII canon metin yeniden sadeleştirilince değişmez (GamePackLibrary.corrected ile aynı).
        val number = if (variant.all { it.code < 128 }) PackKey.canonNumber(variant) else PackKey.keyNumber(variant)
        number != null && contains(number)
    }

    private fun knowsRead(body: String, named: Boolean): How? {
        val words = PackKey.canon(body).split(' ').count { it.isNotEmpty() }
        if (words == 0) return null
        if (!named) {
            if (words <= SPOKEN_WORDS && !looksSpoken(body)) return null
            if (!hasLowercase(body) && !SubtitleStabilizer.endsSentence(body)) return null
        }
        if (containsText(body)) return How.EXACT
        // Kısa satır (konuşma gibi olduğu yukarıda sınandı) yalnız tek harf düzeltmesiyle ("Cool quy." → "Cool guy.").
        if (words <= SHORT_WORDS) return if (knowsVariant(body)) How.CORRECTED else null
        val sentences = SubtitleSegmenter.split(body).filter { it.translate }.map { it.text }
        if (sentences.size > 1 && sentences.all { knowsBody(it, named = false) != null }) return How.SENTENCES
        if (knowsVariant(body) || PackFuzzy.editKeys(body).any(::contains)) return How.CORRECTED
        if (fuzzy?.nearest(body) { "" } != null) return How.FUZZY
        return null
    }
}

/**
 * Altyazı hattının bilinen satırlar kapısı ([SubtitlePipeline.knownLookup]; Mac: KnownGate, Windows: KnownGate). [Open]:
 * oynanan oyunun kümesi yok, okuma bugünkü gibi işlenir; [Known]: yalnız `verdict.text` işlenir; [Unknown]: gösterilmez.
 */
sealed class KnownGate {
    object Open : KnownGate()
    object Unknown : KnownGate()
    data class Known(val verdict: KnownLines.Verdict) : KnownGate()

    companion object {
        /** Kümeyle karar (küme yoksa [Open]). */
        fun check(text: String, lines: KnownLines?): KnownGate =
            if (lines == null) Open else lines.check(text)?.let { Known(it) } ?: Unknown
    }
}

/**
 * Paket klasörlerindeki küme dosyaları ([KnownLines.isKnownFile]); oyuna göre bir küme verir. Altyazı hattı beklemez:
 * dosyalar arka planda okunur, okunana dek küme yokmuş gibi davranılır. Klasör en çok [RECHECK_MS]'de bir yeniden taranır
 * (paket güncellemesi yeni kümeyi indirince kendiliğinden yüklenir). Mac/iPhone ve Windows aynı.
 */
class KnownLinesLibrary(private val directories: List<File>, private val clock: () -> Long = System::currentTimeMillis) {
    companion object {
        const val RECHECK_MS = 60_000L
        /** Son kararlardan bu kadarı saklanır (aynı okuma yeniden gelince hesaplanmaz). */
        const val CACHED_VERDICTS = 64
        /** Bundan uzun süren kontrol günlüğe yazılır (Mac yayın derlemesinde en kötü ~2 ms ölçüldü). */
        const val SLOW_CHECK_MS = 20.0
        private val loader = Executors.newSingleThreadExecutor { Thread(it, "known-lines").apply { isDaemon = true } }

        internal fun pick(sets: List<KnownLines>, key: String): KnownLines? = sets.lastOrNull { set ->
            GameName.key(set.title) == key || GameName.key(set.id.removeSuffix(KnownLines.ID_SUFFIX)) == key
        }
    }

    private val lock = Any()
    private var loaded: List<KnownLines>? = null
    private var signature: List<String> = emptyList()
    private var checkedAt = Long.MIN_VALUE / 2
    private var loading = false

    /** Oyunun kümesi ([GameName.key] ile kimliğinin "-known"suz hâli ya da başlığı aynı); yoksa ya da henüz okunmadıysa null. */
    fun forGame(name: String?): KnownLines? {
        val key = name?.let(GameName::key)?.takeIf { it.isNotEmpty() } ?: return null
        return pick(current(), key)
    }

    /** Kurulu kümeler; okunmadıysa şimdi (bu iş parçacığında) okunur. Denemeler içindir. */
    val all: List<KnownLines>
        get() {
            synchronized(lock) { loaded }?.let { return it }
            load()
            return synchronized(lock) { loaded ?: emptyList() }
        }

    /**
     * Okumayı arka planda başlatır, beklemez ([gate] kurulurken çağrılır): kapı ilk altyazı okumasına kadar kümeyi hazır
     * bulsun. Okuma sürüyorsa ikincisi başlamaz (Mac ve Windows aynı).
     */
    fun warmUp() {
        current()
    }

    private fun current(): List<KnownLines> = synchronized(lock) {
        val now = clock()
        if (!loading && (loaded == null || now - checkedAt >= RECHECK_MS)) {
            loading = true
            checkedAt = now
            loader.execute { load() }
        }
        loaded ?: emptyList()
    }

    private fun files(): List<File> = directories.flatMap { directory ->
        directory.listFiles()?.filter { it.isFile && (it.name.endsWith(".json.gz") || it.name.endsWith(".json")) && KnownLines.isKnownFile(it.name) }
            ?.sortedBy { it.name } ?: emptyList()
    }

    /**
     * Kümeleri okur. Arka plan iş parçacığında çalışır: beklenmedik bir hata (büyük kümede bellek yetmezliği, izin hatası)
     * yakalanmazsa Android uygulamayı kapatırdı ve `loading` açık kalıp küme bir daha okunmazdı. Okunamayan küme atlanır;
     * `loading` her durumda kapanır, sonraki taramada yeniden denenir.
     */
    private fun load() {
        try {
            val files = files()
            val stamp = files.map { it.path + "|" + it.lastModified() }
            synchronized(lock) {
                if (loaded != null && stamp == signature) return
            }
            val found = mutableListOf<KnownLines>()
            for (file in files) {
                val set = try {
                    KnownLines.decode(file.readBytes(), GamePackLibrary.baseName(file.name))
                } catch (error: Throwable) {
                    // IOException, InvalidPackException, OutOfMemoryError, SecurityException…: bu küme kullanılmaz.
                    continue
                }
                found.removeAll { it.id == set.id }
                found += set
            }
            synchronized(lock) {
                loaded = found
                signature = stamp
                checkedAt = clock()
            }
        } catch (error: Throwable) {
            // Klasör okunamadı: elde olan kümeler kalır.
        } finally {
            synchronized(lock) { loading = false }
        }
    }

    /** Altyazı hattının kapısı: her okumada oynanan oyunun ([game]) kümesiyle karar verir; küme değişince günlüğe bir satır
     *  yazılır ve önbellek boşalır (Mac ve Windows aynı metin ve kurallar). */
    fun gate(game: () -> String?, log: (String) -> Unit): (String) -> KnownGate {
        warmUp()
        var first = true
        var last: String? = null
        var owner: KnownLines? = null
        val cache = HashMap<String, KnownGate>()
        val order = ArrayDeque<String>()
        return { text ->
            val lines = forGame(game())
            if (first || lines?.id != last) {
                first = false
                last = lines?.id
                log(lines?.let { "bilinen satırlar: ${it.title} kümesi etkin (${it.count} satır); oyun metninde olmayan altyazı gösterilmez" }
                    ?: "bilinen satırlar: oynanan oyunun kümesi yok, altyazı süzülmüyor")
            }
            if (lines == null) {
                KnownGate.Open
            } else {
                // Küme değişti ya da yeniden okundu (aynı kimlik, yeni dosya): eski kararlar geçmez.
                if (owner !== lines) {
                    owner = lines
                    cache.clear()
                    order.clear()
                }
                cache[text] ?: run {
                    val started = System.nanoTime()
                    val result = KnownGate.check(text, lines)
                    val ms = (System.nanoTime() - started) / 1_000_000.0
                    if (ms >= SLOW_CHECK_MS) log("bilinen satırlar: yavaş kontrol (${ms.toInt()} ms): ${text.replace('\n', ' ').take(120)}")
                    cache[text] = result
                    order.addLast(text)
                    if (order.size > CACHED_VERDICTS) cache.remove(order.removeFirst())
                    result
                }
            }
        }
    }
}
