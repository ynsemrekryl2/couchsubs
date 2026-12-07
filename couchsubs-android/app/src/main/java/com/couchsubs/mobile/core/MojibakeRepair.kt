// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

/**
 * Bozuk kodlamalı çeviri onarımı (#1551). Yapay zekâ motoru bazen Türkçe harflerin UTF-8 baytlarını Mac Roman ya da
 * Windows-1252/Latin-1 harfleri olarak yazıyor: "Sağ ol" → "Saƒü ol" (ğ = C4 9F; Mac Roman'da C4 = ƒ, 9F = ü),
 * "yapıyor" → "yapƒ±yor" (ı = C4 B1), "gördün" → "g√∂rd√ºn" (ö = C3 B6), Windows'ta "SaÄŸ ol". Onarım baytları geri
 * çevirir: bayt dizisi geçerli bir UTF-8 harfi (U+00A0–U+017F, U+2010–U+203A, €) veriyorsa yerine o yazılır. Gerçek
 * Türkçe metin bozulmaz. Mac/iPhone (MojibakeRepair.swift) ve Windows (MojibakeRepair.cs) ile aynı; ortak deneme
 * dosyası fixtures/mojibake-repair.json.
 */
object MojibakeRepair {
    /** Mac Roman'ın 0x80–0xFF harfleri. */
    private val MAC_ROMAN_HIGH = intArrayOf(
        0x00C4, 0x00C5, 0x00C7, 0x00C9, 0x00D1, 0x00D6, 0x00DC, 0x00E1, 0x00E0, 0x00E2, 0x00E4, 0x00E3, 0x00E5, 0x00E7, 0x00E9, 0x00E8,
        0x00EA, 0x00EB, 0x00ED, 0x00EC, 0x00EE, 0x00EF, 0x00F1, 0x00F3, 0x00F2, 0x00F4, 0x00F6, 0x00F5, 0x00FA, 0x00F9, 0x00FB, 0x00FC,
        0x2020, 0x00B0, 0x00A2, 0x00A3, 0x00A7, 0x2022, 0x00B6, 0x00DF, 0x00AE, 0x00A9, 0x2122, 0x00B4, 0x00A8, 0x2260, 0x00C6, 0x00D8,
        0x221E, 0x00B1, 0x2264, 0x2265, 0x00A5, 0x00B5, 0x2202, 0x2211, 0x220F, 0x03C0, 0x222B, 0x00AA, 0x00BA, 0x03A9, 0x00E6, 0x00F8,
        0x00BF, 0x00A1, 0x00AC, 0x221A, 0x0192, 0x2248, 0x2206, 0x00AB, 0x00BB, 0x2026, 0x00A0, 0x00C0, 0x00C3, 0x00D5, 0x0152, 0x0153,
        0x2013, 0x2014, 0x201C, 0x201D, 0x2018, 0x2019, 0x00F7, 0x25CA, 0x00FF, 0x0178, 0x2044, 0x20AC, 0x2039, 0x203A, 0xFB01, 0xFB02,
        0x2021, 0x00B7, 0x201A, 0x201E, 0x2030, 0x00C2, 0x00CA, 0x00C1, 0x00CB, 0x00C8, 0x00CD, 0x00CE, 0x00CF, 0x00CC, 0x00D3, 0x00D4,
        0xF8FF, 0x00D2, 0x00DA, 0x00DB, 0x00D9, 0x0131, 0x02C6, 0x02DC, 0x00AF, 0x02D8, 0x02D9, 0x02DA, 0x00B8, 0x02DD, 0x02DB, 0x02C7,
    )

    /** Windows-1252'nin 0x80–0x9F harfleri; tanımsız beşi (81 8D 8F 90 9D) Latin-1 gibi denetim karakteri kalır. */
    private val WINDOWS_1252_LOW = intArrayOf(
        0x20AC, 0x0081, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x008D, 0x017D, 0x008F,
        0x0090, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x009D, 0x017E, 0x0178,
    )

    /** Harf → bayt tabloları: önce Mac Roman, sonra Windows-1252 (Latin-1'in 0x80–0x9F denetim karakterleri dahil). */
    private val TABLES: List<Map<Int, Int>> = run {
        val mac = HashMap<Int, Int>()
        MAC_ROMAN_HIGH.forEachIndexed { index, value -> mac[value] = 0x80 + index }
        val windows = HashMap<Int, Int>()
        WINDOWS_1252_LOW.forEachIndexed { index, value -> windows[value] = 0x80 + index }
        for (byte in 0xA0..0xFF) windows[byte] = byte
        for (byte in 0x80..0x9F) windows.putIfAbsent(byte, byte)
        listOf(mac, windows)
    }

    /** Başlangıç baytından sonra gelmesi gereken devam baytı sayısı (C2–C5: Latin harfleri, E2: tire/tırnak/üç nokta). */
    private fun continuations(lead: Int): Int = if (lead in 0xC2..0xC5) 1 else if (lead == 0xE2) 2 else 0

    private fun acceptable(value: Int): Boolean = value in 0xA0..0x17F || value in 0x2010..0x203A || value == 0x20AC

    /** Metnin onarılmış hali; bozuk dizi yoksa metin aynen döner. İki kez bozulmuş metin için en çok üç tur. */
    fun repair(text: String): String {
        val plain = unescaped(text)
        if (plain.none { it.code >= 0x80 }) return plain
        var points = plain.codePoints().toArray()
        repeat(3) {
            val next = repairOnce(points)
            if (next.contentEquals(points)) return String(points, 0, points.size)
            points = next
        }
        return String(points, 0, points.size)
    }

    /**
     * Çözülmemiş JSON kaçışları (X @bbzzcc85, CS-ZKMCM6, Gemini ekran çevirisi): model Türkçe harfleri `\u0131` (ı),
     * `\u00fc` (ü) diye yazıyor ya da kaçışı iki kez yapıyor (`\\u0131`); JSON çözümünden sonra metinde düz `\u0131`
     * kalıyor, ekranda "f\u0131rsat" görünüyordu. Bir ya da iki ters bölüyle gelen `\uXXXX` harfine çevrilir; vekil
     * çifti birleşir. Denetim karakterleri (U+0000–U+001F, U+007F) ve tek kalan vekil çözülmez. Mac/iPhone ve Windows aynı.
     */
    fun unescaped(text: String): String {
        if (!text.contains("\\u")) return text
        fun hex(start: Int): Int? {
            if (start + 4 > text.length) return null
            var value = 0
            for (i in start until start + 4) {
                val digit = Character.digit(text[i], 16)
                if (digit < 0) return null
                value = value shl 4 or digit
            }
            return value
        }
        // `\uXXXX` ya da `\\uXXXX`: kaçışın uzunluğu ve değeri.
        fun escape(index: Int): Pair<Int, Int>? {
            var start = index
            if (start >= text.length || text[start] != '\\') return null
            if (start + 1 < text.length && text[start + 1] == '\\') start++
            if (start + 1 >= text.length || text[start + 1] != 'u') return null
            val value = hex(start + 2) ?: return null
            return Pair(start + 6 - index, value)
        }
        val output = StringBuilder(text.length)
        var index = 0
        while (index < text.length) {
            val first = escape(index)
            if (first != null) {
                val value = first.second
                val second = if (value in 0xD800..0xDBFF) escape(index + first.first) else null
                if (second != null && second.second in 0xDC00..0xDFFF) {
                    output.append(value.toChar()).append(second.second.toChar())
                    index += first.first + second.first
                    continue
                }
                if (value >= 0x20 && value != 0x7F && value !in 0xD800..0xDFFF) {
                    output.append(value.toChar())
                    index += first.first
                    continue
                }
            }
            output.append(text[index])
            index++
        }
        return output.toString()
    }

    private fun repairOnce(points: IntArray): IntArray {
        val output = ArrayList<Int>(points.size)
        var index = 0
        while (index < points.size) {
            var replaced = false
            for (table in TABLES) {
                val lead = table[points[index]] ?: continue
                val extra = continuations(lead)
                if (extra == 0 || index + extra >= points.size) continue
                var value = lead and (if (extra == 1) 0x1F else 0x0F)
                var valid = true
                for (offset in 1..extra) {
                    val byte = table[points[index + offset]]
                    if (byte == null || byte !in 0x80..0xBF) {
                        valid = false
                        break
                    }
                    value = (value shl 6) or (byte and 0x3F)
                }
                if (valid && acceptable(value)) {
                    output.add(value)
                    index += extra + 1
                    replaced = true
                    break
                }
            }
            if (!replaced) {
                output.add(points[index])
                index++
            }
        }
        return output.toIntArray()
    }

    /**
     * Onarımdan sonra hâlâ bozuk kodlama izi var mı: yerine geçen karakter (U+FFFD), denetim karakteri (U+0080–U+009F)
     * ya da ardından devam baytı gelen başlangıç harfi (ƒ√≈¬‚ÃÄÅ). Â ve â Türkçe harf olduğu için başlangıç sayılmaz.
     */
    fun isBroken(text: String): Boolean {
        val points = text.codePoints().toArray()
        if (points.any { it == 0xFFFD || it in 0x80..0x9F }) return true
        for (index in points.indices) {
            val point = points[index]
            if (point < 0x80 || point == 0xC2 || point == 0xE2) continue
            for (table in TABLES) {
                val lead = table[point] ?: continue
                val extra = continuations(lead)
                if (extra == 0 || index + extra >= points.size) continue
                if ((1..extra).all { offset -> table[points[index + offset]]?.let { it in 0x80..0xBF } == true }) return true
            }
        }
        return false
    }
}
