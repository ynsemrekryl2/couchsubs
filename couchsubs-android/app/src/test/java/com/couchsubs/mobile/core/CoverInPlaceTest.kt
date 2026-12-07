// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Sinan Bey: #1300/#1320'den beri menü, görev kartı ve istem Türkçesi yanına ya da ikiz kutuya yazılıyordu; yer her okumada
 * boş alana göre yeniden seçildiği için ekranda kararlı durmuyordu. Varsayılan yine yerinde örtme: Türkçe özgün yazının
 * kendi dikdörtgenine, o kutunun ölçülen zemin renginde çizilir; simge ve kişi resmi örtülmez. Yanına yazma yalnız
 * "Menülerde Türkçeyi yanına yaz" açıkken ([RegionWatcher.writesBeside]). Gerçek GTA 6 menü/görev kartı kareleri
 * (testdata/frames, kayıtlı okumalar ocr/screen). Mac/iPhone (CoverInPlaceTests.swift) ve Windows (CoverInPlaceTests.cs) aynı.
 */
class CoverInPlaceTest {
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

    /** Kareyi masaüstü JDK'nın ImageIO'suyla okur (ScreenFramesTest gibi). */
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

    private fun reading(lines: JSONArray) = Reading((0 until lines.length()).map { i ->
        val line = lines.getJSONObject(i)
        val words = line.optJSONArray("words")?.let { list ->
            (0 until list.length()).map { k -> TextWord(list.getJSONObject(k).getString("text"), box(list.getJSONObject(k).getJSONArray("box"))) }
        }
        TextLine(line.getString("text"), line.optJSONArray("box")?.let(::box), words = words,
            confidence = if (line.has("confidence")) line.getDouble("confidence").toFloat() else null)
    })

    /** [within]: denetlenen yer (harita kartı karesinde kartın çevresi); yalnız ortası burada olan bloklar. */
    private class Shot(val id: String, val image: Picture, val clear: List<TextBox>, val areas: List<Pair<ExtraArea, Reading>>,
                       val within: TextBox? = null) {
        fun holds(box: TextBox): Boolean {
            val w = within ?: return true
            val x = (box.left + box.right) / 2
            val y = (box.top + box.bottom) / 2
            return x >= w.left && x <= w.right && y >= w.top && y <= w.bottom
        }
    }

    private fun shots(): List<Shot> {
        val frames = JSONObject(File(directory, "frames.json").readText()).getJSONArray("frames")
        return (0 until frames.length()).mapNotNull { i ->
            val frame = frames.getJSONObject(i)
            val screen = frame.optJSONObject("screen") ?: return@mapNotNull null
            val id = frame.getString("id")
            val fixture = JSONObject(File(directory, "ocr/screen/$id.json").readText())
            val clear = screen.optJSONArray("clear")?.let { list -> (0 until list.length()).map { box(list.getJSONArray(it)) } } ?: emptyList()
            val areas = fixture.getJSONArray("areas").let { list ->
                (0 until list.length()).map { list.getJSONObject(it) }.filter { it.getJSONArray("lines").length() > 0 }.map { area ->
                    val r = area.getJSONArray("region")
                    ExtraArea(id = area.getString("id"), name = area.getString("id"),
                        region = CropRegion(r.getDouble(1), r.getDouble(3), r.getDouble(0), r.getDouble(2)), auto = true,
                        menu = area.optBoolean("menu", false)) to reading(area.getJSONArray("lines"))
                }
            }
            Shot(id, load(File(directory, frame.getString("file"))), clear, areas, screen.optJSONArray("within")?.let(::box))
        }
    }

    private class Recorder : RegionSender {
        val current = mutableMapOf<String, List<ScreenTranslation.Item>>()
        override fun sendRegion(id: String, text: String, box: TextBox?, lineHeight: Double?) = sendRegion(id, text, box, lineHeight, null, null)
        override fun sendRegion(
            id: String, text: String, box: TextBox?, lineHeight: Double?, icons: List<IconPlacement>?, blocks: List<ScreenTranslation.Item>?,
        ) {
            if (text.isEmpty()) current.remove(id) else current[id] = blocks ?: emptyList()
        }
        override fun clearRegions() = current.clear()
    }

    /** Alanları üç tur okur (kararlı okuma); çizilen öğeler. */
    private fun drawn(shot: Shot, beside: Boolean): List<ScreenTranslation.Item> =
        drawnByArea(shot, beside).flatMap { it }

    /** Alanları üç tur okur (kararlı okuma); her alanın çizilen öğeleri. */
    private fun drawnByArea(shot: Shot, beside: Boolean): List<List<ScreenTranslation.Item>> {
        val recorder = Recorder()
        val readings = shot.areas.associate { (area, reading) -> area.id to reading }
        var time = 0L
        // Sahte çeviri özgününe benzemez (ters yazı): uzun tek paragrafta "çeviri: …" özgünüyle aynı sayılıp gösterilmiyordu.
        val watcher = RegionWatcher({ readings[it.pixels as String] ?: Reading.Empty }, { "çeviri: ${it.reversed()}" }, recorder, clock = { time })
        watcher.writesBeside = beside
        val offered = shot.areas.map { (area, _) ->
            val part = crop(shot.image, area.region)
            area to RegionWatcher.Crop(area.id, ByteArray(RegionSignature.WIDTH * RegionSignature.HEIGHT) { 1 }, part.gray, part.color,
                shot.image.gray, shot.image.color)
        }
        repeat(3) {
            watcher.pass(shot.areas.map { it.first.id }.toSet(), offered)
            time += RegionWatcher.DEFAULT_INTERVAL_MS
        }
        return shot.areas.map { recorder.current[it.first.id] ?: emptyList() }
    }

    private fun intersects(a: TextBox, b: TextBox) =
        minOf(a.right, b.right) > maxOf(a.left, b.left) + 1.0 / 1920 && minOf(a.bottom, b.bottom) > maxOf(a.top, b.top) + 1.0 / 1080

    @Test
    fun menusCardsAndPromptsAreCoveredInPlaceByDefault() {
        val shots = shots()
        // #1717: dört portreli harita kartı karesi ve simgeli alt başlıklı etkinlik kartı (Xbox); yalnız kartın çevresi
        // denetlenir (within).
        assertEquals(8, shots.size)
        for (shot in shots) {
            val first = drawn(shot, false)
            val second = drawn(shot, false)
            assertEquals(shot.id, first.map { it.paint }, second.map { it.paint })
            val painted = first.filter { shot.holds(it.box) }.mapNotNull { item -> item.paint?.let { item to it } }
            // Kart karesinde yalnız kartın parçaları sayılır (başlık ve açıklama en az).
            assertTrue(shot.id, painted.size > (if (shot.within == null) 3 else 1))
            for ((item, paint) in painted) {
                assertEquals(shot.id, TextPaint.MODE_COVER, paint.mode)
                assertNull(shot.id, paint.twin)
                assertNull(shot.id, paint.spot)
                assertTrue(shot.id, paint.background.startsWith("#"))
                val line = maxOf(1e-6, item.lineHeight)
                assertTrue(shot.id, abs(paint.cover.top - item.box.top) / line <= 0.5)
                assertTrue(shot.id, abs(paint.cover.bottom - item.box.bottom) / line <= 0.5)
                for (zone in shot.clear) assertFalse("${shot.id}: $zone", intersects(paint.cover, zone))
            }
        }
    }

    /**
     * #1391 (beta.109, Windows): GTA 6 haritası menü sayılmayınca "Screen text" alanı menü türü almıyor, her grubun türü
     * yazısından çıkıyordu; kartın kısa etiketleri ("MEDIUM", "TAKE VALUE", sekmeler) diğer sayılıp yanına, başlık ve
     * açıklama yerinde örtülüyordu (günlükte aynı okumada "örtü … yan …"). Yanına yazma kapalıyken okumada arayüz yazısı
     * varsa aynı okumanın bütün grupları yerinde örtülür; bir okumada örtü ile yan karışmaz. Aynı gerçek kareler, alan menü
     * bilgisi olmadan.
     */
    @Test
    fun mapCardIsNotMixedWhenAreaIsNotAMenu() {
        var covered = 0
        for (shot in shots()) {
            val plain = Shot(shot.id, shot.image, shot.clear, shot.areas.map { (area, reading) -> area.copy(menu = false) to reading })
            for (items in drawnByArea(plain, false)) {
                val modes = items.mapNotNull { it.paint?.mode }
                assertTrue("${shot.id}: $modes", modes.toSet().size <= 1)
                // Kartın kısa satırlara sarılmış açıklaması tek blok (wrappedRun, #1555): okumada tek örtü de sayılır.
                if (modes.isNotEmpty() && modes.toSet() == setOf(TextPaint.MODE_COVER)) covered++
            }
        }
        // Kartlı okumalar (başlık, açıklama, ayrıntı; görev listesi) yerinde örtülür.
        assertTrue("$covered", covered >= 3)
    }

    /**
     * #1391 (beta.109 fotoğraf 2 ve 4): kartın solundaki işaretin uzaklığı ("1.13 km") açıklamanın bir satırıyla aynı boyda
     * ve hizada okununca o satıra katılıyordu; çeviriye "1,13 km kulübü" diye giriyor, örtü kartın dışına taşıyor, açıklama
     * bölünüyordu. Gerçek harita kartı karesi; "4 ft" yazısının kutusu açıklamanın son satırıyla aynı boyda.
     */
    @Test
    fun distanceBesideCardDoesNotJoinTheDescription() {
        val shot = shots().single { it.id == "gta6-harita-kart" }
        val (area, reading) = shot.areas[0]
        val row = reading.lines.single { it.text == "summer wear." }.box!!
        val lines = reading.lines.map { line ->
            if (line.text == "4 ft") line.copy(box = TextBox(line.box!!.left, row.top, line.box!!.right, row.bottom), words = null) else line
        }
        val aspect = (area.region.right - area.region.left) * 16 / ((area.region.bottom - area.region.top) * 9)
        val joined = RegionWatcher.joinedPieces(lines, aspect)
        // Açıklamanın satırı kendi kutusunda kalır (kartın sol kenarı alanın %13'ünde), uzaklık ona katılmaz.
        val description = joined.single { it.text.contains("summer wear.") }
        assertEquals("summer wear.", description.text)
        assertTrue("${description.box}", description.box!!.left >= 0.12)
        val items = drawnByArea(Shot(shot.id, shot.image, shot.clear, listOf(area to Reading(lines))), false).single()
        assertFalse("${items.map { it.source }}", items.any { it.source.contains("ft") })
    }

    /** Ortak veri (testdata/frames/ocr/map-card-distance.json): Mac/iPhone ve Windows aynı dosyayı okur. */
    private fun mapCardDistance() = JSONObject(File(directory, "ocr/map-card-distance.json").readText())

    /**
     * #1391 (beta.115, Windows): yazı tanıma işaretin uzaklığını kartın satırıyla tek satır okuyordu ("1.00km Vicki wants…",
     * "km When ready, pack up and"); satır haritaya uzanıyor, açıklamanın örtüsü kartın dışına taşıyordu. #1589 (beta.118,
     * Windows + Xbox): uzaklık işaretin çizgisiyle ("207m-") ya da simgesinden okunan kırıntıyla ("J 207m") okununca
     * ayrılmıyordu; açıklamanın Türkçesi kartın sol kenarından taşan, "Sadece Jason"dan iri yazılı bir kutuda çiziliyordu.
     * Aynı gerçek kart karesi; işaretin sözcükleri "4 ft" kutusunda, kartın satırına yazı tanımanın tek satırı olarak katılmış.
     * Mac/iPhone ve Windows aynı.
     */
    @Test
    fun distanceReadIntoTheCardLineIsCutOff() {
        val shot = shots().single { it.id == "gta6-harita-kart" }
        val (area, reading) = shot.areas[0]
        val label = reading.lines.single { it.text == "4 ft" }.box!!
        val row = reading.lines.single { it.text == "summer wear." }.box!!
        val split = row.left + 0.45 * (row.right - row.left)
        val labels = mapCardDistance().getJSONArray("labels")
        for (n in 0 until labels.length()) {
            val parts = (0 until labels.getJSONArray(n).length()).map { labels.getJSONArray(n).getString(it) }
            val step = (label.right - label.left) / parts.size
            val words = parts.mapIndexed { i, part ->
                TextWord(part, TextBox(label.left + i * step, row.top, label.left + (i + 1) * step - 0.005, row.bottom))
            } + listOf(TextWord("summer", TextBox(row.left, row.top, split, row.bottom)),
                TextWord("wear.", TextBox(split + 0.02, row.top, row.right, row.bottom)))
            // İşaretin kutusu satırdan yüksek: birleşik satırın kutusu ikisini de kapsar.
            val merged = TextLine(words.joinToString(" ") { it.text },
                TextBox(label.left, minOf(label.top, row.top), row.right, maxOf(label.bottom, row.bottom)), words = words,
                confidence = 0.9f)
            val lines = (reading.lines.filter { it.text != "4 ft" && it.text != "summer wear." } + merged).sortedBy { it.box!!.top }
            // Okuma yolu (RegionWatcher: withoutEdgeDistance, sonra joinedPieces): açıklamanın satırı kendi kutusunda kalır.
            val aspect = (area.region.right - area.region.left) * 16 / ((area.region.bottom - area.region.top) * 9)
            val joined = RegionWatcher.joinedPieces(lines.map { RegionWatcher.withoutEdgeDistance(it, aspect) }, aspect)
            val description = joined.single { it.text.contains("summer wear.") }
            assertEquals("$parts", "summer wear.", description.text)
            assertTrue("$parts ${description.box}", description.box!!.left >= 0.12)
            val items = drawnByArea(Shot(shot.id, shot.image, shot.clear, listOf(area to Reading(lines))), false).single()
            assertFalse("$parts ${items.map { it.source }}",
                items.any { item -> item.source.split(" ").any { it in parts || it == "207m" } })
            for (item in items) {
                val cover = item.paint?.cover ?: continue
                assertTrue("$parts $cover", cover.left >= area.region.left + 0.12 * (area.region.right - area.region.left))
            }
        }
    }

    @Test
    fun edgeDistanceIsCutOnlyWhenItStandsApart() {
        fun l(words: List<TextWord>) = TextLine(words.joinToString(" ") { it.text },
            words.drop(1).fold(words[0].box) { a, b -> a.union(b.box) }, words = words, confidence = 0.9f)
        // Uzak duran uzaklık (başta ya da sonda; çizgisi, işaret kırıntısıyla) atılır, kutu kalan sözcüklerindir. Cümlenin
        // içindeki ya da bitişik birim, tek başına harf ("J Jason only", "A 4 ft") atılmaz.
        val edges = mapCardDistance().getJSONArray("edges")
        for (n in 0 until edges.length()) {
            val edge = edges.getJSONObject(n)
            val list = edge.getJSONArray("words")
            val line = l((0 until list.length()).map {
                val word = list.getJSONArray(it)
                TextWord(word.getString(0), TextBox(word.getDouble(1), 0.5, word.getDouble(2), 0.55))
            })
            val cut = RegionWatcher.withoutEdgeDistance(line, 16.0 / 9)
            val expected = edge.getString("text")
            assertEquals(expected, cut.text)
            assertEquals(expected, edge.getDouble("left"), cut.box!!.left, 1e-6)
            if (expected == line.text) assertTrue(expected, line === cut)
        }
    }

    @Test
    fun markerCrumbIsNotAWord() {
        assertTrue(ScreenText.isMarkerCrumb("J"))
        assertTrue(ScreenText.isMarkerCrumb("@"))
        assertTrue(ScreenText.isMarkerCrumb("(!)"))
        assertFalse(ScreenText.isMarkerCrumb("A"))
        assertFalse(ScreenText.isMarkerCrumb("I"))
        assertFalse(ScreenText.isMarkerCrumb("Jo"))
        assertFalse(ScreenText.isMarkerCrumb("m"))
        assertFalse(ScreenText.isMarkerCrumb("207"))
        assertTrue(ScreenText.isMapDistance("207m-"))
        assertTrue(ScreenText.isMapDistance("- 1.13 km."))
        assertFalse(ScreenText.isMapDistance("-"))
    }

    @Test
    fun readWithUiTextCoversItsLabelsToo() {
        assertEquals(listOf(null, null), RegionWatcher.inPlaceKinds(listOf(ScreenTextKind.MISSION, ScreenTextKind.OTHER), false))
        assertEquals(listOf(ScreenTextKind.OTHER, ScreenTextKind.OTHER),
            RegionWatcher.inPlaceKinds(listOf(ScreenTextKind.OTHER, ScreenTextKind.OTHER), false))
        assertEquals(listOf(ScreenTextKind.MISSION, ScreenTextKind.OTHER),
            RegionWatcher.inPlaceKinds(listOf(ScreenTextKind.MISSION, ScreenTextKind.OTHER), true))
    }

    /**
     * #1606: kullanıcının kendi ek alanında (sabit yer) "TAUNT", "LOCALS" gibi tek sözcüklük istemler "diğer" sayılıyor,
     * "Menülerde Türkçeyi yanına yaz" kapalıyken de yanına yazılıyordu. Sabit alanda hepsi yerinde örtülür; ayar açıkken
     * türler korunur, otomatik alandaki sahne yazısı (#1300) değişmez.
     */
    @Test
    fun ownAreaLabelsAreCoveredInPlaceWhenBesideIsOff() {
        val others = listOf(ScreenTextKind.OTHER, ScreenTextKind.OTHER, ScreenTextKind.OTHER)
        assertEquals(listOf(null, null, null), RegionWatcher.inPlaceKinds(others, false, fixed = true))
        assertEquals(others, RegionWatcher.inPlaceKinds(others, true, fixed = true))
        assertEquals(others, RegionWatcher.inPlaceKinds(others, false, fixed = false))
    }

    /**
     * #1391: satırın saklı kipi yan iken yeni ölçüm onu yerinde örtüyorsa (yanına yazma kapalı) örtü kazanır; önceden eski
     * yan geri taşınıyordu, aynı satır başka alanda da ("Help: 1 satırın çizim kipi korundu", sonra "yan") yanına çiziliyordu.
     */
    @Test
    fun coverInPlaceWinsOverRememberedBeside() {
        val box = TextBox(0.4, 0.5, 0.5, 0.53)
        val beside = TextPaint("#203040", 0.03, box, mode = TextPaint.MODE_BESIDE, spot = TextBox(0.51, 0.5, 0.6, 0.53))
        val cover = TextPaint("#203040", 0.03, box)
        fun block(paint: TextPaint) = RegionWatcher.Block(0, 1, box, 0.03, paint = paint)
        val memory = mutableMapOf<String, RegionWatcher.RowPaint>()
        RegionWatcher.steadyPaints(listOf(block(beside)), listOf("MEDIUM"), memory, false, inPlace = true)
        assertEquals(TextPaint.MODE_COVER,
            RegionWatcher.steadyPaints(listOf(block(cover)), listOf("MEDIUM"), memory, false, inPlace = true)[0].paint?.mode)
        assertEquals(TextPaint.MODE_COVER,
            RegionWatcher.steadyPaints(listOf(block(beside)), listOf("MEDIUM"), memory, false, inPlace = true)[0].paint?.mode)
        // Yanına yazma açıkken eski davranış: saklı yan korunur.
        val open = mutableMapOf<String, RegionWatcher.RowPaint>()
        RegionWatcher.steadyPaints(listOf(block(beside)), listOf("MEDIUM"), open, false)
        assertEquals(TextPaint.MODE_BESIDE, RegionWatcher.steadyPaints(listOf(block(cover)), listOf("MEDIUM"), open, false)[0].paint?.mode)
    }

    @Test
    fun besideStaysAvailableAsAnOption() {
        val modes = shots().flatMap { drawn(it, true) }.mapNotNull { it.paint?.mode }
        assertTrue("$modes", modes.any { it != TextPaint.MODE_COVER })
    }

    @Test
    fun onlyUiKindsAreCoveredScenesKeepTheirKind() {
        assertNull(RegionWatcher.inPlaceKind(ScreenTextKind.MENU, false))
        assertNull(RegionWatcher.inPlaceKind(ScreenTextKind.MISSION, false))
        assertNull(RegionWatcher.inPlaceKind(ScreenTextKind.HELP, false))
        assertEquals(ScreenTextKind.OTHER, RegionWatcher.inPlaceKind(ScreenTextKind.OTHER, false))
        assertEquals(ScreenTextKind.MENU, RegionWatcher.inPlaceKind(ScreenTextKind.MENU, true))
        val twin = TextPaint("#203040", 0.03, TextBox(0.1, 0.1, 0.3, 0.13), mode = TextPaint.MODE_TWIN,
            twin = TextBox(0.4, 0.1, 0.6, 0.2), spot = TextBox(0.41, 0.11, 0.59, 0.14))
        val covered = RegionWatcher.coveredInPlace(twin)
        assertEquals(TextPaint.MODE_COVER, covered.mode)
        assertEquals(twin.cover, covered.cover)
        assertEquals("#203040", covered.background)
        assertNull(covered.twin)
        assertNull(covered.spot)
    }
}
