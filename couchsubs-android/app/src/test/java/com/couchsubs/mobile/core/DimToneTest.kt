// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Soluk görüntü (#1385, CS-XV9U5D; [DimTone]): Xbox yayınının parlaklığı dar aralığa sıkışınca (günlükte en koyu %2'si
 * 37–48, en açık %98'i 89–134) ekran yazısı bulucu hiçbir alan bulmuyordu. Gerçek kareler aynı aralığa sıkıştırılır:
 * bulucu önce yine 0 alan bulur, birkaç saniye sonra görüntüyü açıp alanları bulur. Normal kareler hiç açılmaz.
 * Mac/iPhone (DimToneTests.swift) ve Windows (DimToneTests.cs) aynı durumlar.
 */
class DimToneTest {
    private val directory: File = generateSequence(File(System.getProperty("user.dir")!!).absoluteFile) { it.parentFile }
        .map { File(it, "testdata/frames") }
        .first { File(it, "frames.json").isFile }

    /** Karenin sınırlı aralıklı parlaklığı (Android Y düzlemi gibi, 16–235). */
    private class Luma(val values: IntArray, val width: Int, val height: Int)

    private fun load(file: File): Luma {
        val buffered = Class.forName("javax.imageio.ImageIO").getMethod("read", File::class.java).invoke(null, file)
        val type = buffered.javaClass
        val width = type.getMethod("getWidth").invoke(buffered) as Int
        val height = type.getMethod("getHeight").invoke(buffered) as Int
        val rgb = type.getMethod("getRGB", Int::class.java, Int::class.java, Int::class.java, Int::class.java, IntArray::class.java,
            Int::class.java, Int::class.java).invoke(buffered, 0, 0, width, height, null, 0, width) as IntArray
        return Luma(IntArray(rgb.size) { i ->
            val c = rgb[i]
            16 + (299 * ((c shr 16) and 0xff) + 587 * ((c shr 8) and 0xff) + 114 * (c and 0xff)) / 1000 * 219 / 255
        }, width, height)
    }

    /** CS-XV9U5D'deki gibi sıkışık aralık: siyah 40, beyaz 136. */
    private fun squeezed(luma: Luma) = Luma(IntArray(luma.values.size) { 40 + (luma.values[it] - 16) * 96 / 219 }, luma.width, luma.height)

    private fun ScreenTextDetector.step(luma: Luma, now: Long): List<ExtraArea> =
        update(sample(luma.width, luma.height) { x, y -> luma.values[y * luma.width + x] }, emptyList(), now)

    @Test
    fun squeezedGta6MenusFindTheirAreasOnceTheStreamIsKnownDim() {
        for (name in listOf("gta6-menu-harita.jpg", "gta6-menu-gorevler.jpg", "gta6-harita-kart.jpg", "gta6-20-gorev.jpg")) {
            val frame = squeezed(load(File(directory, name)))
            val detector = ScreenTextDetector { 0L }
            val notes = mutableListOf<String>()
            detector.onLog = { notes.add(it) }
            var areas = emptyList<ExtraArea>()
            // Soluk sayılmadan önce (beta.119'daki gibi) hiçbir karo aday olmaz.
            for (i in 0 until DimTone.RUN - 1) areas = detector.step(frame, i * 100L)
            assertFalse(name, detector.dim)
            assertTrue(name, areas.isEmpty())
            for (i in DimTone.RUN - 1 until DimTone.RUN + 15) areas = detector.step(frame, i * 100L)
            assertTrue(name, detector.dim)
            assertTrue("$name: ${areas.size} alan", areas.isNotEmpty())
            assertTrue(name, notes.any { it.startsWith("ekran yazısı: görüntü soluk") })
        }
    }

    @Test
    fun normalFramesAreNeverOpenedUp() {
        val frames = directory.listFiles()!!.filter { it.name.endsWith(".jpg") }.sortedBy { it.name }
        assertTrue(frames.size > 50)
        for (file in frames) {
            val frame = load(file)
            val detector = ScreenTextDetector { 0L }
            for (i in 0..DimTone.RUN + 5) detector.step(frame, i * 100L)
            assertFalse(file.name, detector.dim)
        }
    }

    private fun histogram(vararg pairs: Pair<Int, Int>): IntArray = IntArray(256).also { h -> pairs.forEach { (v, n) -> h[v] += n } }

    @Test
    fun brightOrBlackSampleEndsTheDimStateAtOnce() {
        val tone = DimTone.limited()
        val dim = histogram(42 to 300, 60 to 600, 130 to 100)
        var line: String? = null
        repeat(DimTone.RUN) { line = tone.observe(dim, 1000) ?: line }
        val table = tone.table!!
        assertTrue(line!!.startsWith("ekran yazısı: görüntü soluk"))
        // En koyu → 16, en açık → 235.
        assertEquals(16, table[42])
        assertEquals(235, table[130])
        // Gerçek beyaz görüldü: hemen bırakılır.
        assertTrue(tone.observe(histogram(42 to 300, 60 to 600, 230 to 100), 1000)!!.contains("artık soluk değil"))
        assertNull(tone.table)
        // Yeniden soluk sayılmak için yine RUN örnek gerekir; gerçek siyah görülürse sayım baştan.
        repeat(DimTone.RUN - 1) { tone.observe(dim, 1000) }
        assertNull(tone.table)
        tone.observe(histogram(16 to 300, 60 to 600, 130 to 100), 1000)
        repeat(DimTone.RUN - 1) { tone.observe(dim, 1000) }
        assertNull(tone.table)
        tone.observe(dim, 1000)
        assertNotNull(tone.table)
    }

    @Test
    fun darkSceneOfADimStreamKeepsItOpenUntilRealBlackOrWhite() {
        // CS-YX3SRZ (#1385, beta.122): siyahı 22–27, beyazı ≤155 olan yayında karanlık sahne en koyuyu 27'ye indirince kural
        // 97 kez bırakılıyordu (beyaz hiç görülmemişken). Soluk durumda yalnız gerçek siyah (<20) ya da beyaz (≥180) bırakır.
        val tone = DimTone.limited()
        val dim = histogram(30 to 300, 60 to 600, 142 to 100)
        repeat(DimTone.RUN) { tone.observe(dim, 1000) }
        assertNotNull(tone.table)
        assertNull(tone.observe(histogram(27 to 500, 50 to 400, 120 to 100), 1000))
        assertNotNull(tone.table)
        assertNull(tone.observe(histogram(22 to 900, 23 to 100), 1000))
        assertNotNull(tone.table)
        assertTrue(tone.observe(histogram(17 to 300, 60 to 600, 142 to 100), 1000)!!.contains("artık soluk değil"))
        assertNull(tone.table)
        // Başlamak için yine siyahın hiç olmaması gerekir: en koyu 27 olan örnekler soluk sayılmaz.
        repeat(DimTone.RUN + 5) { tone.observe(histogram(27 to 300, 60 to 600, 142 to 100), 1000) }
        assertNull(tone.table)
        repeat(DimTone.RUN) { tone.observe(dim, 1000) }
        assertTrue(tone.observe(histogram(27 to 300, 60 to 600, 200 to 100), 1000)!!.contains("artık soluk değil"))
    }

    @Test
    fun squeezedGta6MapKeepsItsAreasWhenTheSceneDarkensSlightly() {
        // Gerçek kare: soluk sayıldıktan sonra yayın biraz koyulaşınca (siyah 32 → 24) bulucu alanları bırakmıyor.
        val source = load(File(directory, "gta6-harita-kart.jpg"))
        fun squeeze(black: Int) = Luma(IntArray(source.values.size) { black + (source.values[it] - 16) * (142 - black) / 219 },
            source.width, source.height)
        val detector = ScreenTextDetector { 0L }
        var areas = emptyList<ExtraArea>()
        val bright = squeeze(32)
        for (i in 0 until DimTone.RUN + 15) areas = detector.step(bright, i * 100L)
        assertTrue(detector.dim)
        assertTrue(areas.isNotEmpty())
        val darker = squeeze(24)
        for (i in DimTone.RUN + 15 until DimTone.RUN + 30) areas = detector.step(darker, i * 100L)
        assertTrue(detector.dim)
        assertTrue("${areas.size} alan", areas.isNotEmpty())
    }

    @Test
    fun darkSceneIsNotStretchedBeyondTheMinimumWhite() {
        // Soluk yayında karanlık sahne: açık uç [DimTone] minWhite'tan (120) küçük sayılmaz, gürültü aşırı büyümez.
        val tone = DimTone.limited()
        repeat(DimTone.RUN) { tone.observe(histogram(40 to 500, 60 to 400, 80 to 100), 1000) }
        val table = tone.table!!
        assertEquals(16, table[40])
        assertEquals(235, table[120])
        assertTrue(table[80] < 160)
    }
}
