// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

/**
 * Yerel çökmenin (ApplicationExitInfo REASON_CRASH_NATIVE) kısa özeti. Android 12+ `getTraceInputStream()` çökmenin
 * tombstone'unu protobuf olarak verir (AOSP system/core/debuggerd/proto/tombstone.proto). "Günlüğü gönder"in çökme
 * bölümünde yalnız "crash_native: signal 11" görünüyordu, hangi kitaplığın çöktüğü yoktu (#1757: TV bağlantı
 * fırtınasından 1-2 sn sonra iki yerel çökme). Burada protobuf kitaplığı olmadan yalnız gereken alanlar okunur: sinyal,
 * abort iletisi, çöken iş parçacığının adı ve ilk [MAX_FRAMES] çerçevesi (kitaplık + işlev). Dosya sonu kesik ya da
 * bozuksa okunabilen kadarı kullanılır. Mac/iPhone/Windows çökme özetleri yığını zaten içerir (.ips, MetricKit
 * callStackTree, couchsubs_crash.c).
 */
object Tombstone {
    const val MAX_FRAMES = 8
    private const val MAX_TEXT = 300

    data class Frame(val relPc: Long, val functionName: String, val functionOffset: Long, val fileName: String)
    data class Summary(
        val signalNumber: Int?, val signalName: String, val codeName: String, val faultAddress: Long?,
        val abortMessage: String, val threadName: String, val tid: Int?, val frames: List<Frame>,
    )

    /** Tombstone protobuf'undan özet; hiçbir alan okunamadıysa null. */
    fun parse(bytes: ByteArray): Summary? {
        var tid: Int? = null
        var signal: ByteArray? = null
        var abort = ""
        val threads = mutableMapOf<Int, ByteArray>()
        Reader(bytes, 0, bytes.size).forEach { field, wire, reader ->
            when {
                field == 6 && wire == VARINT -> tid = reader.varint().toInt()
                field == 10 && wire == LEN -> signal = reader.bytes()
                field == 14 && wire == LEN -> abort = reader.string()
                field == 16 && wire == LEN -> {
                    // map<uint32, Thread>: her giriş { 1: anahtar, 2: Thread }.
                    var key: Int? = null
                    var value: ByteArray? = null
                    Reader.of(reader.bytes()).forEach { f, w, r ->
                        when {
                            f == 1 && w == VARINT -> key = r.varint().toInt()
                            f == 2 && w == LEN -> value = r.bytes()
                            else -> r.skip(w)
                        }
                    }
                    val k = key
                    val v = value
                    if (k != null && v != null) threads[k] = v
                }
                else -> reader.skip(wire)
            }
        }
        var signalNumber: Int? = null
        var signalName = ""
        var codeName = ""
        var fault: Long? = null
        signal?.let { data ->
            var hasFault = false
            var address = 0L
            Reader.of(data).forEach { f, w, r ->
                when {
                    f == 1 && w == VARINT -> signalNumber = r.varint().toInt()
                    f == 2 && w == LEN -> signalName = r.string()
                    f == 4 && w == LEN -> codeName = r.string()
                    f == 8 && w == VARINT -> hasFault = r.varint() != 0L
                    f == 9 && w == VARINT -> address = r.varint()
                    else -> r.skip(w)
                }
            }
            if (hasFault) fault = address
        }
        var threadName = ""
        val frames = mutableListOf<Frame>()
        val crashed = tid?.let { threads[it] } ?: threads.values.firstOrNull().takeIf { threads.size == 1 }
        crashed?.let { data ->
            Reader.of(data).forEach { f, w, r ->
                when {
                    f == 2 && w == LEN -> threadName = r.string()
                    f == 4 && w == LEN -> {
                        val frame = r.bytes()
                        if (frames.size < MAX_FRAMES) frames += frame(frame)
                    }
                    else -> r.skip(w)
                }
            }
        }
        if (signalNumber == null && signalName.isEmpty() && abort.isEmpty() && frames.isEmpty() && threadName.isEmpty()) return null
        return Summary(signalNumber, signalName, codeName, fault, abort, threadName, tid, frames)
    }

    private fun frame(data: ByteArray): Frame {
        var relPc = 0L
        var function = ""
        var offset = 0L
        var file = ""
        Reader.of(data).forEach { f, w, r ->
            when {
                f == 1 && w == VARINT -> relPc = r.varint()
                f == 4 && w == LEN -> function = r.string()
                f == 5 && w == VARINT -> offset = r.varint()
                f == 6 && w == LEN -> file = r.string()
                else -> r.skip(w)
            }
        }
        return Frame(relPc, function, offset, file)
    }

    private fun clean(text: String) = text.replace(Regex("[\\u0000-\\u001f\\u007f]+"), " ").trim().let {
        if (it.length > MAX_TEXT) it.take(MAX_TEXT - 1) + "…" else it
    }

    /** "libfoo.so (işlev+0x1c)" ya da işlev adı yoksa "libfoo.so (pc 0x1a2b)"; kitaplık yalnız dosya adıyla. */
    fun frameText(frame: Frame): String {
        val library = frame.fileName.substringAfterLast('/').ifEmpty { "?" }
        val where = if (frame.functionName.isNotEmpty()) clean(frame.functionName) + "+0x" + frame.functionOffset.toString(16)
        else "pc 0x" + frame.relPc.toString(16)
        return "$library ($where)"
    }

    private fun signalText(summary: Summary): String {
        val parts = mutableListOf<String>()
        val name = summary.signalName.ifEmpty { summary.signalNumber?.let { "signal $it" } ?: "?" }
        parts += if (summary.signalNumber != null && summary.signalName.isNotEmpty()) "$name (${summary.signalNumber})" else name
        if (summary.codeName.isNotEmpty()) parts += summary.codeName
        summary.faultAddress?.let { parts += "adres 0x" + it.toString(16) }
        return parts.joinToString(", ")
    }

    private fun threadText(summary: Summary) =
        (summary.threadName.ifEmpty { "?" }.let(::clean)) + (summary.tid?.let { " ($it)" } ?: "")

    /** Çökme özetine giren satırlar ("Sinyal:", "Abort iletisi:", "Çöken iş parçacığı:", "Yığın:"). */
    fun text(summary: Summary): String = buildString {
        append("Sinyal: ").append(signalText(summary)).append('\n')
        if (summary.abortMessage.isNotBlank()) append("Abort iletisi: ").append(clean(summary.abortMessage)).append('\n')
        append("Çöken iş parçacığı: ").append(threadText(summary)).append('\n')
        if (summary.frames.isNotEmpty()) {
            append("Yığın:\n")
            summary.frames.forEachIndexed { i, frame -> append("  #").append(i.toString().padStart(2, '0')).append(' ').append(frameText(frame)).append('\n') }
        }
    }

    /** Günlüğe tek satır: "SIGSEGV (11), SEGV_MAPERR, adres 0x0; iş parçacığı RenderThread (123); abort …; #00 … | #01 …". */
    fun line(summary: Summary): String = buildString {
        append(signalText(summary))
        append("; iş parçacığı ").append(threadText(summary))
        if (summary.abortMessage.isNotBlank()) append("; abort: ").append(clean(summary.abortMessage))
        if (summary.frames.isNotEmpty()) {
            append("; ")
            append(summary.frames.mapIndexed { i, frame -> "#" + i.toString().padStart(2, '0') + " " + frameText(frame) }.joinToString(" | "))
        }
    }

    /** Akıştan en çok [limit] bayt okuyup özetler (tombstone'un bellek haritaları/günlükleri sondadır; kesilse de olur). */
    fun read(stream: java.io.InputStream, limit: Int = 4 shl 20): Summary? {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16384)
        while (out.size() < limit) {
            val n = stream.read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return parse(out.toByteArray())
    }

    private const val VARINT = 0
    private const val I64 = 1
    private const val LEN = 2
    private const val I32 = 5

    /** En küçük protobuf okuyucusu; bozuk/kesik veride sessizce durur. */
    private class Reader(val data: ByteArray, var pos: Int, val end: Int) {
        var broken = false

        companion object {
            fun of(data: ByteArray) = Reader(data, 0, data.size)
        }

        fun forEach(each: (field: Int, wire: Int, reader: Reader) -> Unit) {
            while (!broken && pos < end) {
                val tag = varint()
                if (broken) return
                val field = (tag ushr 3).toInt()
                val wire = (tag and 7).toInt()
                if (field <= 0) return
                val before = pos
                each(field, wire, this)
                if (broken || pos <= before && wire != VARINT) return
            }
        }

        fun varint(): Long {
            var result = 0L
            var shift = 0
            while (pos < end && shift < 64) {
                val b = data[pos++].toInt()
                result = result or ((b and 0x7f).toLong() shl shift)
                if (b and 0x80 == 0) return result
                shift += 7
            }
            broken = true
            return 0
        }

        fun bytes(): ByteArray {
            val length = varint()
            if (broken || length < 0 || length > end - pos) { broken = true; return ByteArray(0) }
            val result = data.copyOfRange(pos, pos + length.toInt())
            pos += length.toInt()
            return result
        }

        fun string(): String = String(bytes(), Charsets.UTF_8)

        fun skip(wire: Int) {
            when (wire) {
                VARINT -> varint()
                I64 -> if (end - pos >= 8) pos += 8 else broken = true
                LEN -> {
                    val length = varint()
                    if (broken || length < 0 || length > end - pos) broken = true else pos += length.toInt()
                }
                I32 -> if (end - pos >= 4) pos += 4 else broken = true
                else -> broken = true
            }
        }
    }
}
