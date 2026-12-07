// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.io.File
import kotlin.math.ceil
import kotlin.math.floor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * #1662 (Windows, TV): "Görev ve İpuçları" haritada görev kartıyla birlikte sağ alttaki tuş çubuğunu (Add Marker, Set
 * Destination, Exit) ve sekmeleri de çeviriyordu; eski "yalnız görev" ayarı ayarlar sadeleşince seçilemez olmuştu. Alt
 * anahtar "Tuş ipuçlarını da çevir" (screenTextHelp) kapalıyken tuş çubuğu satırları hazır alanın ve menü dışı otomatik
 * alanın okumasından atılır, yardım türü (sekmeler, tuş çubuğu) çevrilmez; görev kartı çevrilir. Gerçek kare
 * (testdata/frames/gta6-harita-kart.jpg, kayıtlı okuma ocr/screen). Mac/iPhone (ButtonBarSwitchTests.swift) ve Windows
 * (ButtonBarSwitchTests.cs) aynı.
 */
class ButtonBarSwitchTest {
    private val directory: File = generateSequence(File(System.getProperty("user.dir")!!).absoluteFile) { it.parentFile }
        .map { File(it, "testdata/frames") }
        .first { File(it, "frames.json").isFile }

    private class Picture(val gray: GrayFrame, val color: (Int, Int) -> Int, val rgb: IntArray, val width: Int, val height: Int)

    private fun picture(rgb: IntArray, width: Int, height: Int): Picture {
        val luma = ByteArray(rgb.size) { i ->
            val c = rgb[i]
            ((299 * ((c shr 16) and 0xff) + 587 * ((c shr 8) and 0xff) + 114 * (c and 0xff)) / 1000).toByte()
        }
        return Picture(GrayFrame(luma, width, height), { x, y -> rgb[y * width + x] }, rgb, width, height)
    }

    /** Kareyi masaüstü JDK'nın ImageIO'suyla okur (CoverInPlaceTest gibi). */
    private fun load(file: File): Picture {
        val buffered = Class.forName("javax.imageio.ImageIO").getMethod("read", File::class.java).invoke(null, file)
        val type = buffered.javaClass
        val width = type.getMethod("getWidth").invoke(buffered) as Int
        val height = type.getMethod("getHeight").invoke(buffered) as Int
        val rgb = type.getMethod("getRGB", Int::class.java, Int::class.java, Int::class.java, Int::class.java, IntArray::class.java,
            Int::class.java, Int::class.java).invoke(buffered, 0, 0, width, height, null, 0, width) as IntArray
        for (i in rgb.indices) rgb[i] = rgb[i] and 0xFFFFFF
        return picture(rgb, width, height)
    }

    private fun crop(source: Picture, region: CropRegion): Picture {
        val x0 = floor(source.width * region.left).toInt().coerceIn(0, source.width)
        val x1 = ceil(source.width * region.right).toInt().coerceIn(0, source.width)
        val y0 = floor(source.height * region.top).toInt().coerceIn(0, source.height)
        val y1 = ceil(source.height * region.bottom).toInt().coerceIn(0, source.height)
        val width = x1 - x0
        val height = y1 - y0
        return picture(IntArray(width * height) { i -> source.rgb[(y0 + i / width) * source.width + x0 + i % width] }, width, height)
    }

    private fun box(array: JSONArray) = TextBox(array.getDouble(0), array.getDouble(1), array.getDouble(2), array.getDouble(3))

    private fun line(line: JSONObject): TextLine {
        val words = line.optJSONArray("words")?.let { list ->
            (0 until list.length()).map { k -> TextWord(list.getJSONObject(k).getString("text"), box(list.getJSONObject(k).getJSONArray("box"))) }
        }
        return TextLine(line.getString("text"), line.optJSONArray("box")?.let(::box), words = words,
            confidence = if (line.has("confidence")) line.getDouble("confidence").toFloat() else null)
    }

    private fun lines(list: JSONArray) = (0 until list.length()).map { line(list.getJSONObject(it)) }

    private fun region(r: JSONArray) = CropRegion(r.getDouble(1), r.getDouble(3), r.getDouble(0), r.getDouble(2))

    @Test
    fun buttonBarLinesTable() {
        val data = JSONObject(File(directory, "ocr/button-bar-lines.json").readText())
        val bar = data.getJSONArray("bar")
        for (i in 0 until bar.length()) assertTrue(bar.getString(i), ScreenTextKind.isButtonBarLine(bar.getString(i)))
        val kept = data.getJSONArray("kept")
        for (i in 0 until kept.length()) assertFalse(kept.getString(i), ScreenTextKind.isButtonBarLine(kept.getString(i)))
    }

    /** Haritanın alanları: görev kartı, sekmeler (bulucunun bulduğu), sağ alttaki tuş çubuğu ve hazır mesaj alanı. */
    private fun mapAreas(): List<Pair<ExtraArea, Reading>> {
        val fixture = JSONObject(File(directory, "ocr/screen/gta6-harita-kart.json").readText())
        val areas = mutableListOf<Pair<ExtraArea, Reading>>()
        // #1662 fotoğrafları: harita menü sayılmadığında (#1391) sekmeler ve kart menü dışı otomatik alandır.
        val auto = fixture.getJSONArray("areas")
        for (i in 0 until auto.length()) {
            val area = auto.getJSONObject(i)
            val read = lines(area.getJSONArray("lines"))
            if (read.isEmpty()) continue
            areas += ExtraArea(id = area.getString("id"), name = "Auto", region = region(area.getJSONArray("region")), auto = true) to Reading(read)
        }
        // Sağ alttaki tuş çubuğu: karenin okumasından, alana oranlı kutularla.
        val bar = CropRegion(top = 0.68, bottom = 0.98, left = 0.82, right = 0.99)
        val width = bar.right - bar.left
        val height = bar.bottom - bar.top
        val barLines = lines(fixture.getJSONArray("lines")).mapNotNull { item ->
            val b = item.box ?: return@mapNotNull null
            if (b.left < bar.left || b.top < bar.top || b.bottom > bar.bottom) return@mapNotNull null
            TextLine(item.text, TextBox((b.left - bar.left) / width, (b.top - bar.top) / height, (b.right - bar.left) / width,
                (b.bottom - bar.top) / height), confidence = item.confidence)
        }
        assertEquals(5, barLines.size)
        areas += ExtraArea(id = "auto-bar", name = "Auto", region = bar, auto = true) to Reading(barLines)
        val presets = fixture.getJSONArray("presets")
        for (i in 0 until presets.length()) {
            val preset = presets.getJSONObject(i)
            areas += ExtraArea(id = preset.getString("id"), name = "Preset", region = region(preset.getJSONArray("region"))) to
                Reading(lines(preset.getJSONArray("lines")))
        }
        return areas
    }

    /** RegionWatcher'ın okuma yolu: kapalı türün alanı okunmaz, tuş çubuğu atılır, aday kurulur, türü kapalıysa çizilmez. */
    private fun drawn(buttonPrompts: Boolean): Map<String, List<String>> {
        val allows: (ScreenTextKind) -> Boolean = { kind ->
            when (kind) {
                ScreenTextKind.HELP -> buttonPrompts
                ScreenTextKind.MENU, ScreenTextKind.OTHER -> false
                else -> true
            }
        }
        val image = load(File(directory, "gta6-harita-kart.jpg"))
        val drawn = mutableMapOf<String, List<String>>()
        for ((area, original) in mapAreas()) {
            if (!ScreenTextKind.reads(area, allows)) continue
            // Harita açıkken hazır mesaj alanı tuş çubuğunu okumaz (#1717, CS-YE6CTV); RegionWatcher ile aynı.
            val source = if (ScreenTextKind.dropsMapBar(area, original.lines.map { it.text })) Reading(emptyList()) else original
            val reading = if (ScreenTextKind.dropsButtonBar(area, allows)) ScreenTextKind.withoutButtonBar(source) else source
            val part = crop(image, area.region)
            val made = RegionWatcher.candidate(reading, area.region, part.gray, keepPrompts = area.menu, auto = area.auto, styled = true,
                color = part.color, menu = area.menu, kind = ScreenTextKind.of(area))
            if (made.paragraphs.isEmpty()) continue
            if (area.auto && RegionWatcher.kind(area, made)?.let { !allows(it) } == true) continue
            drawn[area.id] = made.paragraphs
        }
        return drawn
    }

    private val barWords = listOf("RECENTER", "VIEW", "MARKER", "DESTINATION", "EXIT", "R3", "L3")

    @Test
    fun switchOffKeepsTheMissionCardAndDropsTheButtonBar() {
        val drawn = drawn(buttonPrompts = false)
        val card = drawn["auto-1"]
        assertNotNull(drawn.keys.toString(), card)
        assertTrue(card.toString(), card!!.any { it.contains("summer wear.") })
        assertFalse(drawn.keys.toString(), "auto-bar" in drawn)
        assertFalse(drawn.keys.toString(), "auto-2" in drawn)
        for ((id, paragraphs) in drawn) assertFalse("$id: $paragraphs", paragraphs.any { p -> barWords.any { p.contains(it) } })
    }

    @Test
    fun switchOnTranslatesTheButtonBarToo() {
        val drawn = drawn(buttonPrompts = true)
        assertTrue(drawn.keys.toString(), "auto-1" in drawn)
        val bar = drawn["auto-bar"]
        assertNotNull(drawn.keys.toString(), bar)
        assertTrue(bar.toString(), bar!!.any { it.contains("MARKER") })
        assertTrue(drawn.keys.toString(), "auto-2" in drawn)
        // Gerçek karede mesaj alanı tuş çubuğunu ("RECENTER L3", "2D VIEW") ve kartın kesik satırlarını okuyor; çizilmez,
        // tuş çubuğu yalnız otomatik alandan (#1717, CS-YE6CTV).
        assertFalse(drawn.keys.toString(), GameAreaPresets.PHONE_ID in drawn)
    }

    /**
     * #1717 (CS-YE6CTV, Windows beta.125, Xbox): harita açıkken hazır mesaj alanı tuş çubuğunu okuyunca yer adları
     * ("STREETWEAR", "Bayside", kartın "DONKS" etiketi) satıra katılıyor, örtüler 5,6-6,3 boyda çiziliyordu. Günlükteki 5
     * okuma mesaj alanında çizilmez; otomatik alanda ve gerçek mesaj kartında okuma sürer. Ortak veri
     * (testdata/frames/ocr/map-bar-messages.json): Mac/iPhone ve Windows aynı dosyayı okur.
     */
    @Test
    fun messagesAreaLeavesTheMapButtonBarToTheAutoArea() {
        val data = JSONObject(File(directory, "ocr/map-bar-messages.json").readText())
        val messages = GameAreaPresets.areas("GTA 6").single { it.id == GameAreaPresets.PHONE_ID }
        val auto = ExtraArea(id = "auto-2", name = "Auto", region = CropRegion(0.69, 1.0, 0.84, 1.0), auto = true)
        fun lines(item: JSONArray) = (0 until item.length()).map { item.getString(it) }
        val dropped = data.getJSONArray("dropped")
        for (i in 0 until dropped.length()) {
            val lines = lines(dropped.getJSONArray(i))
            assertTrue(lines.toString(), ScreenTextKind.dropsMapBar(messages, lines))
            assertFalse(lines.toString(), ScreenTextKind.dropsMapBar(auto, lines))
        }
        val kept = data.getJSONArray("kept")
        for (i in 0 until kept.length()) {
            val lines = lines(kept.getJSONArray(i))
            assertFalse(lines.toString(), ScreenTextKind.dropsMapBar(messages, lines))
        }
    }
}
