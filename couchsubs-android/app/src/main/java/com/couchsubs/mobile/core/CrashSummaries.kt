// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bir çökme ya da beklenmedik kapanış özeti (yalnız metin). */
data class CrashSummary(val name: String, val date: Date, val text: String)

/**
 * "Günlüğü gönder" paketinin "=== çökme özetleri ===" bölümü. Android'de kaynaklar: Android 11+ ApplicationExitInfo
 * (yerel çökme, bellek yetmedi, ANR, Java çökmesi; ANR'de sistemin iz metni) ve yakalanmamış Java hatasının yığını
 * (files/cokme; [CrashLog]). Son 7 günün en yeni 5 özeti, her biri en çok 64 KB (büyükse başı ve sonu kalır), günlüklerle
 * aynı maskelemeyle ([LogShare.redact]) eklenir. Windows CrashSummaries.cs ve Mac/iPhone CrashSummaries.swift ile aynı
 * biçim; üçü de ortak deneme dosyası crash-section.json (ve unexpected-end.json) ile sınanır.
 */
object CrashSummaries {
    const val HEADER = "=== çökme özetleri ==="
    const val MAX_AGE_MS = 7L * 24 * 3600 * 1000
    const val MAX_COUNT = 5
    const val MAX_BYTES = 64 * 1024
    /** Uygulamanın kendi yazdığı özet klasöründe en çok bu kadar dosya tutulur. */
    const val KEEP_FILES = 10
    /** "önceki oturum beklenmedik bitti" satırındaki son günlük satırının en uzun hâli (karakter). */
    const val LAST_LINE_LENGTH = 200

    private fun minuteFormat() = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)
    private fun secondFormat() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { isLenient = false }

    /** Bölümün metni: başlık, sonra her özet "--- ad (yyyy-MM-dd HH:mm) ---" satırıyla, en yenisi başta. */
    fun section(summaries: List<CrashSummary>, now: Date, maxCount: Int = MAX_COUNT, maxBytes: Int = MAX_BYTES): String {
        val chosen = summaries
            .filter { now.time - it.date.time <= MAX_AGE_MS }
            .sortedWith(compareByDescending<CrashSummary> { it.date.time }.thenByDescending { it.name })
            .take(maxCount)
        if (chosen.isEmpty()) return "$HEADER\n\n(son 7 günde çökme özeti yok)"
        val format = minuteFormat()
        val parts = mutableListOf(HEADER)
        for (summary in chosen) {
            val text = summary.text.replace("\r\n", "\n").trimEnd('\n')
            val body = if (text.isEmpty()) "(boş)" else clip(LogShare.redact(text), maxBytes)
            parts += "--- ${summary.name} (${format.format(summary.date)}) ---\n$body"
        }
        return parts.joinToString("\n\n")
    }

    private fun bytes(text: String) = text.toByteArray(Charsets.UTF_8).size

    /**
     * [maxBytes]'ı (UTF-8) aşan metnin baştan 5/8'i ve sondan 1/4'ü kadar bütün satırı kalır; arası tek satırla
     * belirtilir.
     */
    fun clip(text: String, maxBytes: Int): String {
        if (bytes(text) <= maxBytes) return text
        val lines = text.split("\n")
        val headBudget = maxBytes * 5 / 8
        val tailBudget = maxBytes / 4
        var head = 0
        var used = 0
        while (head < lines.size && used + bytes(lines[head]) + 1 <= headBudget) used += bytes(lines[head++]) + 1
        var last = lines.size - 1
        used = 0
        while (last >= head && used + bytes(lines[last]) + 1 <= tailBudget) used += bytes(lines[last--]) + 1
        return (lines.subList(0, head) + "… (${last + 1 - head} satır atlandı) …" + lines.subList(last + 1, lines.size))
            .joinToString("\n")
    }

    /**
     * Önceki oturum (Android/iPhone: çeviri oturumu; Windows/Mac: uygulamanın çalışması) olağan biçimde kapanmadıysa
     * açılışta günlüğe yazılan satır; dört platformda aynı biçim (unexpected-end.json).
     */
    fun unexpectedEndLine(started: Date, lastAt: Date?, lastLine: String?): String {
        val head = "önceki oturum beklenmedik bitti: başlangıç ${secondFormat().format(started)}"
        if (lastAt == null || lastLine == null) return "$head, süre bilinmiyor, son satır yok"
        val line = if (lastLine.length > LAST_LINE_LENGTH) lastLine.take(LAST_LINE_LENGTH - 1) + "…" else lastLine
        if (lastAt.before(started)) return "$head, süre bilinmiyor, son satır (oturumdan önce): $line"
        val seconds = (lastAt.time - started.time) / 1000
        val duration = if (seconds < 120) "$seconds sn" else "${seconds / 60} dk ${seconds % 60} sn"
        return "$head, süre $duration, son satır: $line"
    }

    /** Günlükte [before] anına kadarki son zamanlı satır ("[yyyy-AA-gg SS:dd:ss…"; salise sayılmaz). Yoksa null. */
    fun lastLogLine(lines: List<String>, before: Date): Pair<Date, String>? {
        val format = secondFormat()
        var found: Pair<Date, String>? = null
        for (raw in lines) {
            val line = raw.trimEnd('\r')
            if (line.length < 20 || line[0] != '[') continue
            val time = runCatching { format.parse(line.substring(1, 20)) }.getOrNull() ?: continue
            if (!time.after(before) && (found == null || !time.before(found.first))) found = time to line
        }
        return found
    }

    // --- Dosyalar (files/cokme) ---

    /** Klasördeki son 7 günün özetleri (.txt; tarih dosyanın değişme anı, en çok ilk 1 MB). */
    fun load(folder: File, now: Date = Date()): List<CrashSummary> =
        (folder.listFiles() ?: emptyArray()).filter { it.isFile && it.name.endsWith(".txt") && now.time - it.lastModified() <= MAX_AGE_MS }
            .mapNotNull { file ->
                runCatching {
                    val bytes = file.inputStream().use { it.readNBytesCompat(1 shl 20) }
                    CrashSummary(file.name, Date(file.lastModified()), String(bytes, Charsets.UTF_8))
                }.getOrNull()
            }

    /** Özeti yazar ("20261130-141500-tur.txt") ve klasörde en yeni [KEEP_FILES] dosyayı bırakır. */
    fun save(folder: File, text: String, kind: String, date: Date = Date()): File? = runCatching {
        folder.mkdirs()
        val name = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(date)
        val file = File(folder, "$name-$kind.txt")
        file.writeText(text)
        file.setLastModified(date.time)
        (folder.listFiles() ?: emptyArray()).filter { it.name.endsWith(".txt") }.sortedByDescending { it.name }
            .drop(KEEP_FILES).forEach { it.delete() }
        file
    }.getOrNull()

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    /**
     * Yakalanmamış Java hatasının yığını [folder]'a özet olarak yazılır, sonra önceki işleyiciye (Crashlytics, sistem)
     * bırakılır. Bir kez kurulur.
     */
    fun installJavaCrashLog(folder: File) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is JavaCrashHandler) return
        Thread.setDefaultUncaughtExceptionHandler(JavaCrashHandler(folder, previous))
    }

    private class JavaCrashHandler(val folder: File, val previous: Thread.UncaughtExceptionHandler?) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(thread: Thread, error: Throwable) {
            runCatching {
                save(folder, "Tür: yakalanmamış Java hatası\nİş parçacığı: ${thread.name}\n${error.stackTraceToString()}", "java")
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** Kapanış anı ("yyyy-MM-dd HH:mm:ss"). */
    fun exitTime(timestamp: Long): String = secondFormat().format(Date(timestamp))

    /**
     * ApplicationExitInfo kaydının özeti (Android 11+; [ExitRecord] alanları). [trace]: ANR'de sistemin iz metni ("İz:"
     * altında); yerel çökmede tombstone özeti ([Tombstone.text]: Sinyal, Abort iletisi, Çöken iş parçacığı, Yığın) olduğu
     * gibi eklenir.
     */
    fun exitSummary(reason: String, timestamp: Long, description: String?, importance: Int, pssKb: Long, rssKb: Long,
                    trace: String? = null): String = buildString {
        val tombstone = reason == "crash_native"
        append("Tür: önceki kapanış (Android ApplicationExitInfo)\n")
        append("Zaman: ").append(secondFormat().format(Date(timestamp))).append('\n')
        append("Neden: ").append(reason).append('\n')
        append("Açıklama: ").append(description ?: "-").append('\n')
        append("Önem: ").append(importance).append(if (importance <= 100) " (ön planda)" else " (arka planda)").append('\n')
        append("Bellek: pss ").append(pssKb / 1024).append(" MB, rss ").append(rssKb / 1024).append(" MB\n")
        if (!trace.isNullOrEmpty()) {
            if (tombstone) append(trace.trimEnd('\n')).append('\n') else append("İz:\n").append(trace).append('\n')
        }
    }
}
