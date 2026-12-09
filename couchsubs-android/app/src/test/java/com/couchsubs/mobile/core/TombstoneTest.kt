// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/** Yerel çökmenin tombstone (protobuf) özeti (#1757). Alan numaraları AOSP debuggerd/proto/tombstone.proto ile aynı. */
class TombstoneTest {
    private class Proto {
        val out = ByteArrayOutputStream()
        private fun raw(value: Long) {
            var v = value
            while (true) {
                if (v and 0x7fL.inv() == 0L) { out.write(v.toInt()); return }
                out.write(((v and 0x7f) or 0x80).toInt())
                v = v ushr 7
            }
        }
        fun varint(field: Int, value: Long) = apply { raw((field shl 3).toLong()); raw(value) }
        fun bytes(field: Int, value: ByteArray) = apply { raw((field shl 3 or 2).toLong()); raw(value.size.toLong()); out.write(value) }
        fun string(field: Int, value: String) = bytes(field, value.toByteArray(Charsets.UTF_8))
        fun message(field: Int, value: Proto) = bytes(field, value.out.toByteArray())
        fun fixed64(field: Int) = apply { raw((field shl 3 or 1).toLong()); out.write(ByteArray(8)) }
        fun build(): ByteArray = out.toByteArray()
    }

    private fun frame(relPc: Long, function: String, offset: Long, file: String) = Proto().varint(1, relPc).varint(2, relPc + 0x7000_0000)
        .apply { if (function.isNotEmpty()) string(4, function) }.varint(5, offset).string(6, file).string(8, "abcdef")

    private fun thread(id: Int, name: String, frames: Int) = Proto().varint(1, id.toLong()).string(2, name)
        .message(3, Proto().string(1, "x0").varint(2, 1)).apply {
            for (i in 0 until frames) message(4, frame(0x1000L + i, if (i == 1) "" else "fn$i", 0x10L * i, "/data/app/lib/arm64/libchiaki$i.so"))
        }

    private fun tombstone(): ByteArray = Proto()
        .varint(1, 3).string(2, "google/oriole").varint(5, 4321).varint(6, 4400).varint(7, 10123)
        .string(9, "com.couchsubs.mobile")
        .message(10, Proto().varint(1, 6).string(2, "SIGABRT").varint(3, -6).string(4, "SI_TKILL").varint(5, 1).varint(8, 1).varint(9, 0xdeadL))
        .string(14, "FORTIFY: pthread_mutex_lock called on a destroyed mutex")
        .message(16, Proto().varint(1, 4321).message(2, thread(4321, "main", 3)))
        .message(16, Proto().varint(1, 4400).message(2, thread(4400, "SubtitleServer", 12)))
        .fixed64(30)
        .message(17, Proto().string(7, "/system/lib64/libc.so"))
        .build()

    @Test fun readsSignalAbortCrashedThreadAndFirstEightFrames() {
        val summary = Tombstone.parse(tombstone())!!
        assertEquals(6, summary.signalNumber)
        assertEquals("SIGABRT", summary.signalName)
        assertEquals("SI_TKILL", summary.codeName)
        assertEquals(0xdeadL, summary.faultAddress)
        assertEquals("SubtitleServer", summary.threadName)
        assertEquals(4400, summary.tid)
        assertEquals(Tombstone.MAX_FRAMES, summary.frames.size)
        val text = Tombstone.text(summary)
        assertEquals(
            "Sinyal: SIGABRT (6), SI_TKILL, adres 0xdead\n" +
                "Abort iletisi: FORTIFY: pthread_mutex_lock called on a destroyed mutex\n" +
                "Çöken iş parçacığı: SubtitleServer (4400)\n" +
                "Yığın:\n" +
                "  #00 libchiaki0.so (fn0+0x0)\n" +
                "  #01 libchiaki1.so (pc 0x1001)\n" +
                "  #02 libchiaki2.so (fn2+0x20)\n" +
                "  #03 libchiaki3.so (fn3+0x30)\n" +
                "  #04 libchiaki4.so (fn4+0x40)\n" +
                "  #05 libchiaki5.so (fn5+0x50)\n" +
                "  #06 libchiaki6.so (fn6+0x60)\n" +
                "  #07 libchiaki7.so (fn7+0x70)\n",
            text,
        )
        assertTrue(Tombstone.line(summary).startsWith("SIGABRT (6), SI_TKILL, adres 0xdead; iş parçacığı SubtitleServer (4400); abort: FORTIFY"))
        assertTrue(Tombstone.line(summary).endsWith("#07 libchiaki7.so (fn7+0x70)"))
    }

    @Test fun truncatedTombstoneKeepsWhatWasRead() {
        val bytes = tombstone()
        // Bellek haritaları sonda: kesik dosyada sinyal ve çöken iş parçacığı yine okunur.
        val summary = Tombstone.parse(bytes.copyOf(bytes.size - 10))!!
        assertEquals("SIGABRT", summary.signalName)
        assertEquals("SubtitleServer", summary.threadName)
        assertEquals(8, summary.frames.size)
        // Çöken iş parçacığının ortasında kesilirse sinyal yine okunur.
        val early = Tombstone.parse(bytes.copyOf(bytes.size / 2))!!
        assertEquals("SIGABRT", early.signalName)
    }

    @Test fun garbageIsNotASummary() {
        assertNull(Tombstone.parse(ByteArray(0)))
        assertNull(Tombstone.parse("*** *** *** *** *** ***\nBuild fingerprint".toByteArray()))
    }

    @Test fun nativeExitSummaryCarriesTombstoneLines() {
        val text = CrashSummaries.exitSummary("crash_native", 0, "crash", 100, 1024, 2048,
            Tombstone.text(Tombstone.parse(tombstone())!!))
        assertTrue(text.contains("Neden: crash_native\n"))
        assertTrue(text.contains("Bellek: pss 1 MB, rss 2 MB\nSinyal: SIGABRT (6)"))
        assertTrue(text.contains("Çöken iş parçacığı: SubtitleServer (4400)\nYığın:\n  #00 libchiaki0.so"))
        assertTrue(!text.contains("İz:"))
    }
}
