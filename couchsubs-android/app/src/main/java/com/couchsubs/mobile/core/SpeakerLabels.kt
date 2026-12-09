// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max

/**
 * Oturumda bilinen konuşan adlarıyla bozuk okunan konuşan etiketinin onarımı. GTA 6'da renkli ad her karede başka
 * okunuyor, [OcrNoise] kısa kırıntıları atıyordu ama uzun bozuk okunuşlar ("ancic;co:" = Francisco, "Cecal:" = Local,
 * "acai:"; g1257: "Dre Quan:", "IDI VQ)uan:" = Dre'Quan) cümleyle birlikte DeepL'e ve TV'ye yanlış ad olarak gidiyordu
 * (GitHub #1735, Windows beta.125). Etiket en çok üç parçadır; harfleri bilinen adla aynıysa o ada düzeltilir.
 * Altyazı hattı çeviriye giden satırların temiz konuşan adlarını öğrenir ([learn]). Okunan etiket ([repair]): bilinen
 * adsa dokunulmaz; temiz büyük harfli adsa (en az 4 harf) ve en az iki satırda geçmiş bir bilinen ada benzerliği en az %60
 * ise o ada düzeltilir (aynı etiket iki ayrı cümlede okunduysa gerçek addır); harf dışı im taşıyan ya da küçük harfle
 * başlayan etiket bilinen bir ada ya da kenardan kesik parçasına %60 benziyorsa o ada düzeltilir, benzemiyorsa (yalnız tek
 * parçalı etiket) atılır (cümle kalır). Kısa gerçek adlar ("Cal", "Iao") dokunulmaz. Mac/iPhone (SpeakerLabels.swift) ve Windows
 * (SpeakerLabels.cs) aynı; ortak deneme dosyası fixtures/speaker-labels.json.
 */
class SpeakerLabels {
    data class Fix(val label: String, val name: String?)
    data class Result(val text: String, val fix: Fix?)

    private val known = HashMap<String, Int>()
    private val order = ArrayList<String>()
    private val raw = HashMap<String, Pair<String, Int>>()

    /** Çeviriye giden satırın temiz konuşan adı öğrenilir. */
    @Synchronized
    fun learn(source: String) {
        val name = SpeakerPrefix.split(source)?.name ?: return
        if (!isClean(name) || name.count { it.isLetter() } < 3 || name.lowercase(Locale.ROOT) in OcrNoise.commonWords) return
        if (name !in known) {
            order.add(name)
            if (order.size > CAPACITY) known.remove(order.removeAt(0))
        }
        known[name] = (known[name] ?: 0) + 1
    }

    /** Etiketi onarılmış satır ve yapılan iş (atıldıysa ad null); değişmediyse fix null. */
    @Synchronized
    fun repair(line: String): Result {
        val unchanged = Result(line, null)
        val tokens = line.split(Regex("\\s+")).filter { it.isNotEmpty() }
        // Etiket en çok üç parça ("Dre Quan:", "IDI VQ)uan:"); ilk iki noktayla biten parçada biter.
        val end = tokens.take(3).indexOfFirst { it.endsWith(':') || it.endsWith('：') }
        if (end < 0 || end + 1 >= tokens.size) return unchanged
        val label = tokens.take(end + 1).joinToString(" ").dropLast(1)
        if (label.isEmpty() || label.length > OcrNoise.GARBLED_LABEL_CHARS || label.none { it.isLetter() } || label in known) return unchanged
        val body = tokens.drop(end + 1).joinToString(" ")
        if (!startsSentence(body)) return unchanged
        val letters = letters(label)
        // Harfleri bilinen bir adla birebir aynı ("Dre Quan" = "Dre'Quan"): yalnız boşluk/im farkı.
        if (letters.length >= 3) known.keys.firstOrNull { letters(it) == letters }?.let { return Result("$it: $body", Fix(label, it)) }
        if (isClean(label)) {
            val lower = label.lowercase(Locale.ROOT)
            if (letters.length < 4 || lower in OcrNoise.commonWords || lower in SubtitleSegmenter.notNames) return unchanged
            if (sentences(label, body) >= 2) return unchanged
            val name = nearest(label, cut = false, minCount = 2) ?: return unchanged
            return Result("$name: $body", Fix(label, name))
        }
        if (letters.length < 3) return unchanged
        nearest(label, cut = true, minCount = 1)?.let { return Result("$it: $body", Fix(label, it)) }
        val marked = label.any { !it.isLetter() && it !in "'’- " }
        val lowerStart = label[0].isLowerCase() && label.lowercase(Locale.ROOT) !in OcrNoise.commonWords
        // Atma yalnız tek parçalı etikette: çok parçalı olan ("you know what:", "Wait, listen:") cümlenin kendisi olabilir.
        if (end != 0 || (!marked && !lowerStart)) return unchanged
        return Result(body, Fix(label, null))
    }

    /** Temiz bilinmeyen etiketin okunduğu ayrı cümle sayısı (bu okuma dahil). */
    private fun sentences(label: String, body: String): Int {
        val key = body.filter { it.isLetter() }.lowercase(Locale.ROOT).take(12)
        if (raw.size > CAPACITY) raw.clear()
        val entry = raw[label] ?: return 1.also { raw[label] = key to 1 }
        if (entry.first == key) return entry.second
        val next = key to entry.second + 1
        raw[label] = next
        return next.second
    }

    /**
     * Etikete en çok benzeyen bilinen ad (benzerlik ≥ [MIN_SIMILARITY]); iki ayrı ad aynı benzerlikteyse null. [cut]: adın
     * kenardan kesik parçası da (en az 3 harf) karşılaştırılır.
     */
    private fun nearest(label: String, cut: Boolean, minCount: Int): String? {
        val core = label.filter { it.isLetter() }.lowercase(Locale.ROOT)
        var best: String? = null
        var bestScore = 0.0
        var tie = false
        for ((name, count) in known) {
            if (count < minCount) continue
            val full = name.filter { it.isLetter() }.lowercase(Locale.ROOT)
            var score = similarity(core, full)
            if (cut) {
                for (length in max(3, core.length - 1) until full.length) {
                    score = max(score, similarity(core, full.take(length)))
                    score = max(score, similarity(core, full.takeLast(length)))
                }
            }
            if (score < MIN_SIMILARITY - 1e-9) continue
            if (best == null || score > bestScore + 1e-9) {
                best = name
                bestScore = score
                tie = false
            } else if (abs(score - bestScore) <= 1e-9) {
                tie = true
            }
        }
        return if (tie) null else best
    }

    companion object {
        const val MIN_SIMILARITY = 0.6
        internal const val CAPACITY = 64

        /** En çok üç sözcük, her sözcük büyük harfle başlıyor, harf ve kesme/tireden başka im yok. */
        internal fun isClean(label: String): Boolean {
            val words = label.split(' ').filter { it.isNotEmpty() }
            return words.isNotEmpty() && words.all { word -> word[0].isUpperCase() && word.all { it.isLetter() || it in "'’-" } }
        }

        private fun letters(text: String) = text.filter { it.isLetter() }.lowercase(Locale.ROOT)

        private fun startsSentence(body: String): Boolean {
            val start = body.dropWhile { it in "\"'“‘¿¡" }
            return start.isNotEmpty() && start[0].isUpperCase() && body.any { it.isLowerCase() }
        }

        /** 1 - düzenleme uzaklığı / uzun olanın uzunluğu. */
        internal fun similarity(a: String, b: String): Double {
            val longest = max(a.length, b.length)
            if (longest == 0) return 1.0
            var previous = IntArray(b.length + 1) { it }
            for (i in 1..a.length) {
                val current = IntArray(b.length + 1)
                current[0] = i
                for (j in 1..b.length) {
                    current[j] = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                }
                previous = current
            }
            return 1 - previous[b.length].toDouble() / longest
        }
    }
}
