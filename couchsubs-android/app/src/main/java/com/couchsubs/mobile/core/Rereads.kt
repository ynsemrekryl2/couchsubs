// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

/**
 * Aynı altyazının farklı okumalarını tanıma kuralları (Windows: SubtitlePipeline.cs içindeki IsRereadOf, Related,
 * KeepMissingLines, LooksComplete; Mac/iPhone: Rereads.swift). Hat, yarım ya da bozuk okumayı kısa süre bekletip aynı
 * satırın en iyi okumasını çevirir; bu kurallar hangi okumanın aynı satır sayılacağını söyler.
 */
object Rereads {
    /**
     * Okuma bozuk mu (OCR izi taşıyor mu). Satır başındaki konuşan adı denetlenmez, yalnız cümle: adın harfi ("César:",
     * "Andrés:") temiz satırı 800 ms bekletiyordu (#1735 g1033; Windows: SubtitlePipeline.LooksMisread, Mac:
     * Rereads.looksMisread).
     */
    fun looksMisread(text: String): Boolean = PackFuzzy.damaged(PackFuzzy.withoutNames(text))

    /**
     * Bekleyen bozuk okuma, yerine başka satır gelince ya da bölge boşalınca atılır mı. Yalnız addaki harf ("Andrés:")
     * ya da tek bir başıboş harf ("Y 'know") yüzünden bozuk sayılan okunur cümle atılmaz, çevrilir: OCR izi yok
     * ([PackFuzzy.readable]), çöp değil, en az üç sözcük ve puanı harflerinin en az yarısı. Gerçek çöp ("Dre'Quan:
     * Alight, a)ght,", "Gb tb f.he.") yine atılır (#1735 g1335; Windows: SubtitlePipeline.Discards, Mac: Rereads.discards).
     */
    fun discards(text: String): Boolean {
        if (!looksMisread(text)) return false
        val body = PackFuzzy.withoutNames(text)
        if (!PackFuzzy.readable(body) || OcrNoise.looksGarbled(body)) return true
        val words = body.split(Regex("\\s+")).count { token -> token.count { it.isLetter() } >= 2 }
        return (words < 3 && !shortReply(body)) || score(body) * 2 < body.count { it.isLetter() }
    }

    /**
     * Adı atılmış temiz kısa replik ("Okay.", "What?"): OCR izi yok ve en az bir sık sözcük var. Üç sözcük şartı buna
     * uygulanmaz (#1735 g1033; Windows: SubtitlePipeline.ShortReply, Mac: Rereads.shortReply).
     */
    fun shortReply(body: String): Boolean {
        if (PackFuzzy.damaged(body)) return false
        return body.split(Regex("\\s+")).any { token ->
            token.filter { it.isLetter() }.lowercase(java.util.Locale.ROOT) in OcrNoise.commonWords
        }
    }

    /** Okumanın puanı: daha çok gerçek sözcük, daha uzun. */
    fun score(text: String): Int = OcrNoise.score(text)

    private fun words(text: String) = TextMatch.normalize(text).split(' ').filter { it.isNotEmpty() }

    /** Her satırı büyük harfle başlayıp nokta, soru, ünlem ya da üç noktayla biten okuma. */
    fun looksComplete(text: String): Boolean {
        val lines = text.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        return lines.isNotEmpty() && lines.all { line ->
            val first = line.firstOrNull { it.isLetter() }
            first != null && first.isUpperCase() && SubtitleStabilizer.endsSentence(line)
        }
    }

    /**
     * İki okuma aynı altyazının okunuşları mı: ortak sözcükler kısa olanın en az yarısı (iki sözcükten kısa satırlarda
     * biri ötekini içermeli).
     */
    fun related(a: String, b: String): Boolean {
        val x = words(a)
        val y = words(b)
        if (x.isEmpty() || y.isEmpty()) return false
        val remaining = y.toMutableList()
        val shared = x.count { remaining.remove(it) }
        val shorter = minOf(x.size, y.size)
        return if (shorter <= 1) shared >= 1 else shared >= 2 && shared * 2 >= shorter
    }

    /** [x] sözcükleri [y]'de aynı sırada geçiyor ama bitişik bir parça değil. */
    private fun isGappedSubsequence(x: List<String>, y: List<String>): Boolean {
        var i = 0
        var firstMatch = -1
        var lastMatch = -1
        for (j in y.indices) {
            if (i >= x.size) break
            if (y[j] != x[i]) continue
            if (firstMatch < 0) firstMatch = j
            lastMatch = j
            i++
        }
        return i == x.size && lastMatch - firstMatch + 1 > x.size
    }

    /**
     * [newer], [older]'ın yeniden okuması mı: biri bozuksa ortak sözcükler yeter; ikisi de temizse yeni okuma eskinin
     * kesilmiş bir parçası olmalı ve cümle sonu işareti taşımamalı ("Get Franklin close to the").
     */
    fun isRereadOf(newer: String, older: String): Boolean {
        // Eskide olmayan olumsuzluk ya da sayı taşıyan okuma yeniden okuma değil, düzeltmedir.
        if (TextMatch.addsMeaning(newer, older)) return false
        val normNewer = TextMatch.normalize(newer)
        val normOlder = TextMatch.normalize(older)
        val x = normNewer.split(' ').filter { it.isNotEmpty() }
        val y = normOlder.split(' ').filter { it.isNotEmpty() }
        if (normNewer.length >= 4 && x.size == y.size && TextMatch.isSimilar(normNewer, normOlder, 0.75)) return true
        if (x.size >= 2 && x.size == y.size) {
            val differing = x.indices.filter { x[it] != y[it] }
            if (differing.isNotEmpty() && differing.size * 2 <= x.size && differing.all { looksMisread(x[it]) }) return true
        }
        // Bölünmüş ya da birleşmiş sözcüklü bozuk okuma ("That smo e...") harf harf aynı satırdır (#296).
        if (looksMisread(newer) || looksMisread(older)) return TextMatch.sameLetters(normNewer, normOlder) || related(newer, older)
        if (x.isEmpty() || x.size > y.size) return false
        if (x.size >= 2 && x.size < y.size && isGappedSubsequence(x, y)) return true
        val head = newer.trimStart().firstOrNull()
        val startsLower = head == null || !head.isUpperCase()
        if (SubtitleStabilizer.endsSentence(newer) && !(startsLower && x.size < y.size)) return false
        for (start in 0..(y.size - x.size)) if (y.subList(start, start + x.size) == x) return true
        return false
    }

    private fun covered(line: String, previous: String): Boolean {
        val norm = TextMatch.normalize(line)
        if (norm.isEmpty()) return true
        if (isRereadOf(line, previous.replace('\n', ' '))) return true
        return previous.split('\n').any { old -> TextMatch.normalize(old) == norm || isRereadOf(line, old) }
    }

    /** Okumanın her satırı az önce çevrilenin (aynı ya da yeniden okunmuş) bir satırı mı. */
    /**
     * Kısa süre içinde (SubtitlePipeline.MISREAD_VARIANT_MS) aynı yerde gelen iki okumadan biri bozuksa ve harfleri
     * (boşluksuz, sadeleştirilmiş) en az %60 benziyorsa aynı satırın bozuk okunuşlarıdır: "Come on, Come on. Let's yo." /
     * "Conmion. Corns on Lers gjo." (GTA 5, ML Kit, CS-5EVH2Y). Sözcükler o kadar bozuk ki [isRereadOf] tutmuyor, her
     * okunuş ayrı çevrilip Geçmiş bozuk varyantlarla doluyordu. Bozuk sayılan okuma [looksMisread] ya da sözcüklerinin en
     * az yarısı (en az iki) bilinen sözcük listesinde ([OcrLetters.knownWords]) olmayan okumadır. İki okunuşun harf sayısı
     * birbirine yakın olmalı (kısası uzunun en az %75'i): kesilmiş ya da uzamış okuma ayrı satırdır. Olumsuzluk ya da sayı
     * ekleyen okuma düzeltmedir, sayılmaz. Mac/iPhone ve Windows aynı.
     */
    fun isMisreadVariant(a: String, b: String): Boolean {
        if (!looksMisread(a) && !looksMisread(b) && !garbled(a) && !garbled(b)) return false
        if (TextMatch.addsMeaning(a, b) || TextMatch.addsMeaning(b, a)) return false
        val x = TextMatch.normalize(a).replace(" ", "")
        val y = TextMatch.normalize(b).replace(" ", "")
        val shorter = minOf(x.length, y.length)
        val longer = maxOf(x.length, y.length)
        return shorter >= 8 && shorter * 4 >= longer * 3 && TextMatch.isSimilar(x, y, 0.6)
    }

    private fun garbled(text: String): Boolean {
        val known = OcrLetters.knownWords
        if (known.isEmpty()) return false
        val words = letterWords(text)
        val unknown = words.count { it !in known }
        return unknown >= 2 && unknown * 2 >= words.size
    }

    /**
     * Aynı satırın iki bozuk okunuşundan hangisi iyi: daha çok bilinen sözcük, eşitse [score]. Uzun çöp okuma ("Conmion.
     * Corns on Lers gjo.") puanda kısa temiz okumayı geçebiliyor.
     */
    fun readsBetter(a: String, than: String): Boolean {
        val x = knownWords(a)
        val y = knownWords(than)
        return if (x != y) x > y else score(a) > score(than)
    }

    private fun letterWords(text: String) = text.lowercase().split(Regex("[^a-z]+")).filter { it.length >= 2 }

    fun knownWords(text: String) = letterWords(text).count { it in OcrLetters.knownWords }

    /** İki kutu aynı yerde mi (dikeyde örtüşüyor); yeri bilinmeyen okuma aynı yerde sayılır. */
    fun sameSpot(a: TextBox?, b: TextBox?): Boolean = a == null || b == null || (a.top < b.bottom && b.top < a.bottom)

    fun allLinesCovered(reading: String, previous: String): Boolean {
        val lines = reading.split('\n').map { it.trim() }.filter { it.isNotEmpty() }
        return lines.isNotEmpty() && lines.all { covered(it, previous) }
    }

    /**
     * Daha iyi okuma bekleyenin yerine geçerken bekleyende olup yenisinde olmayan temiz satırlar korunur (iki satırlı
     * altyazının ikinci satırı bir okumada çıkıp ötekinde kaçabiliyor).
     */
    fun keepMissingLines(better: String, older: String): String {
        val correctedLines = better.split('\n')
        val extra = older.split('\n').map { it.trim() }
            .filter { it.isNotEmpty() && !looksMisread(it) && !covered(it, better) }
            .filter { line ->
                correctedLines.none { TextMatch.addsMeaning(it, line) && TextMatch.isSimilar(TextMatch.normalize(it), TextMatch.normalize(line)) }
            }
        return if (extra.isEmpty()) better else better.trimEnd() + "\n" + extra.joinToString("\n")
    }
}
