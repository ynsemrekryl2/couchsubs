// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.io.File
import java.nio.file.Files
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/**
 * Bilinen satırlar kapısı ([KnownLines]): ortak deneme dosyası fixtures/known-lines.json (core/Tests/CouchSubsCoreTests/
 * Fixtures kopyası, tools/packs/knownfixture.py; Mac KnownLinesTests.swift ve Windows KnownLinesTests.cs aynı dosyayı okur).
 */
class KnownLinesTest {
    private val fixture get() = JSONObject(Fixtures.text("known-lines.json"))

    private fun known() = KnownLines.decode(fixture.getJSONObject("set").toString().toByteArray(), "gta-6-known")

    private val names = mapOf("exact" to KnownLines.How.EXACT, "sentences" to KnownLines.How.SENTENCES,
        "corrected" to KnownLines.How.CORRECTED, "fuzzy" to KnownLines.How.FUZZY)

    @Test fun decode() {
        val lines = known()
        assertEquals("gta-6-known", lines.id)
        assertEquals("Grand Theft Auto VI (bilinen satırlar)", lines.title)
        assertTrue(lines.count > 10)
        assertTrue(lines.hasFuzzy)
        assertThrows(InvalidPackException::class.java) {
            KnownLines.decode("""{"format":2,"entries":{"0123456789abcdef":"x"}}""".toByteArray(), "x")
        }
        // Yazılan sayı anahtarlarla uyuşmayan küme (yarım ya da bozuk dosya) Mac ve Windows'taki gibi okunmaz.
        val wrongCount = fixture.getJSONObject("set").put("count", lines.count + 1).toString().toByteArray()
        assertThrows(InvalidPackException::class.java) { KnownLines.decode(wrongCount, "gta-6-known") }
    }

    @Test fun cases() {
        val lines = known()
        val cases = fixture.getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val item = cases.getJSONObject(i)
            val read = item.getString("read")
            val verdict = lines.check(read)
            if (item.isNull("text")) {
                assertNull("$read: ${item.optString("why")}", verdict)
                continue
            }
            assertEquals(read, item.getString("text"), verdict?.text)
            val dropped = item.optJSONArray("dropped")?.let { array -> (0 until array.length()).map { array.getString(it) } } ?: emptyList()
            assertEquals(read, dropped, verdict?.dropped)
            assertEquals(read, names[item.getString("how")], verdict?.how)
        }
    }

    @Test fun libraryFindsSetByGameAndPacksSkipIt() {
        val directory = Files.createTempDirectory("known").toFile()
        try {
            File(directory, "gta-6-known.json").writeText(fixture.getJSONObject("set").toString())
            File(directory, "gta-6.json").writeText("""{"format":1,"id":"gta-6","title":"Grand Theft Auto VI","entries":{"0123456789abcdef":"Tamam."}}""")
            val library = KnownLinesLibrary(listOf(directory))
            // İlk istek beklemez (okuma arka planda başlar); hazır olunca küme gelir.
            library.all
            assertEquals(known().count, library.forGame("Grand Theft Auto VI")?.count)
            assertNotNull(library.forGame("GTA 6"))
            assertNull(library.forGame("Mafia: The Old Country"))
            assertNull(library.forGame(null))
            assertFalse(GamePackLibrary.isPackFile("gta-6-known.json.gz"))
            assertTrue(GamePackLibrary.isPackFile("gta-6.json.gz"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun gateLogsSetChangesAndCachesVerdicts() {
        val directory = Files.createTempDirectory("known").toFile()
        try {
            File(directory, "gta-6-known.json").writeText(fixture.getJSONObject("set").toString())
            val library = KnownLinesLibrary(listOf(directory))
            library.all
            var game: String? = "Grand Theft Auto VI"
            val log = mutableListOf<String>()
            val gate = library.gate({ game }) { log.add(it) }
            assertEquals(KnownGate.Unknown, gate("OPEN"))
            assertSame(gate("OPEN"), gate("OPEN"))
            assertEquals("Okay.", (gate("Okay.") as? KnownGate.Known)?.verdict?.text)
            assertEquals(log.toString(), 1, log.size)
            assertTrue(log[0], log[0].contains("kümesi etkin"))
            game = "Mafia: The Old Country"
            assertEquals(KnownGate.Open, gate("OPEN"))
            assertEquals(log.toString(), 2, log.size)
            assertTrue(log[1], log[1].contains("kümesi yok"))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun pipeline() {
        val lines = known()
        val cases = fixture.getJSONArray("pipeline")
        for (i in 0 until cases.length()) {
            val item = cases.getJSONObject(i)
            val name = item.getString("name")
            val packJson = item.getJSONObject("pack")
            val pack = packJson.keys().asSequence().associateWith { packJson.getString(it) }
            val reads = mutableListOf<String>()
            val parts = item.getJSONArray("reads")
            for (j in 0 until parts.length()) {
                val read = parts.getJSONObject(j)
                repeat(read.getInt("times")) { reads.add(read.getString("text")) }
            }
            val frameMs = item.getLong("frameMs")
            val executor = Executors.newSingleThreadExecutor()
            val requested = Collections.synchronizedList(mutableListOf<String>())
            val sent = Collections.synchronizedList(mutableListOf<String>())
            val offers = Collections.synchronizedList(mutableListOf<String>())
            val log = Collections.synchronizedList(mutableListOf<String>())
            var clears = 0
            val translator = object : TextTranslator {
                override fun translate(text: String): String {
                    requested.add(text)
                    return "TR: " + GrowingLinesTest.rot13(text)
                }
            }
            val sender = object : SubtitleSender {
                override fun sendSubtitle(text: String, durationMs: Int, box: TextBox?, replaces: Boolean) { sent.add(text) }
                override fun clear() { clears++ }
            }
            var time = 0L
            val gate = item.getBoolean("gate")
            val pipeline = SubtitlePipeline(translator, sender, { time }, executor).apply {
                packLookup = { text -> pack[text]?.let { PackMatch(it) } }
                onPackMissed = { offers.add(it) }
                if (gate) knownLookup = { text -> KnownGate.check(text, lines) }
                val packOnlyMode = item.optBoolean("packOnly", false)
                packOnly = { packOnlyMode }
                onLog = { log.add(it) }
            }
            try {
                for (text in reads) {
                    pipeline.process(Reading.fromText(text), CropRegion().box)
                    executor.submit {}.get(5, TimeUnit.SECONDS)
                    time += frameMs
                }
                executor.submit {}.get(5, TimeUnit.SECONDS)
            } finally {
                executor.shutdownNow()
            }
            val shown = sent.map { if (it.startsWith("TR: ")) GrowingLinesTest.rot13(it.removePrefix("TR: ")) else it }
            val trace = "$name\nmotor: $requested\ngösterilen: $shown\nhavuz: $offers\ntemizleme: $clears\n" + log.joinToString("\n")
            val expect = item.getJSONObject("expect")
            fun list(key: String) = expect.getJSONArray(key).let { array -> (0 until array.length()).map { array.getString(it) } }
            assertEquals(trace, list("engineCalls"), requested.toList())
            assertEquals(trace, list("shown"), shown)
            assertEquals(trace, list("poolOffers"), offers.toList())
            assertTrue(trace, clears >= expect.getInt("minClears"))
            if (expect.has("maxClears")) assertTrue(trace, clears <= expect.getInt("maxClears"))
            if (expect.has("logContains")) assertTrue(trace, log.any { it.contains(expect.getString("logContains")) })
            assertEquals(trace, expect.getBoolean("skippedLog"), log.any { it.contains("oyun metninde yok, atlandı") })
        }
    }
}
