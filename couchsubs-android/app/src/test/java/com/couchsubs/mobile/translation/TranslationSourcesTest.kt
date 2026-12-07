// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import com.couchsubs.mobile.core.CropRegion
import com.couchsubs.mobile.core.PackMatch
import com.couchsubs.mobile.core.Reading
import com.couchsubs.mobile.core.SubtitlePipeline
import com.couchsubs.mobile.core.SubtitleSender
import com.couchsubs.mobile.core.TextBox
import com.couchsubs.mobile.core.TranslationProbe
import com.couchsubs.mobile.core.TranslationSources
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Altyazı satırlarının kaynak özeti (CS-UPX35S): 30 sn'lik pencerede paket/önbellek/sözlük/aslı/motor sayıları, motor
 * adları ve motora giden ilk üç satırın başı. Ortak deneme dosyası fixtures/translation-sources.json (core/Tests/
 * CouchSubsCoreTests/Fixtures kopyası; Mac/iPhone TranslationSourcesTests.swift ve Windows TranslationSourcesTests.cs aynı
 * dosyayı okur).
 */
class TranslationSourcesTest {
    private fun fixture(): JSONObject {
        val stream = javaClass.classLoader!!.getResourceAsStream("fixtures/translation-sources.json")!!
        return JSONObject(stream.bufferedReader(Charsets.UTF_8).readText())
    }

    @Test fun summaryLines() {
        val root = fixture()
        val sources = TranslationSources(root.getLong("windowMs"))
        val records = root.getJSONArray("records")
        for (i in 0 until records.length()) {
            val item = records.getJSONObject(i)
            val line = sources.record(item.getString("origin"), item.optString("engine").takeIf { !item.isNull("engine") },
                item.getString("source"), item.getLong("at"))
            val expected = if (item.isNull("line")) null else item.getString("line")
            assertEquals(item.toString(), expected, line)
        }
    }

    @Test fun probeOrigin() {
        val probe = TranslationProbe()
        assertEquals(TranslationSources.ENGINE to null, probe.origin())
        probe.noteHit()
        assertEquals(TranslationSources.CACHE to null, probe.origin())
        probe.noteGlossary()
        assertEquals(TranslationSources.GLOSSARY to null, probe.origin())
        probe.noteFresh("deepl")
        probe.noteFresh("ücretsiz")
        assertEquals(TranslationSources.ENGINE to "ücretsiz", probe.origin())
    }

    /** Ücretsiz çevirmen: motora giden cümle "ücretsiz", ikinci kez önbellek, sözlükteki tam satır sözlük sayılır. */
    @Test fun freeTranslatorNotesItsSources() {
        val glossary = Glossary.parse("""{ "lines": { "Reloading!": "Şarjör değiştiriyorum!" } }""")
        val translator = FreeLineTranslator(TranslationCache(), glossary) { "TR " + it }
        fun origin(text: String): Pair<String, String?> {
            val probe = TranslationProbe()
            TranslationProbe.current = probe
            try {
                translator.translate(text)
            } finally {
                TranslationProbe.current = null
            }
            return probe.origin()
        }
        assertEquals(TranslationSources.ENGINE to FreeLineTranslator.FREE_ENGINE, origin("Where are you going?"))
        assertEquals(TranslationSources.CACHE to null, origin("Where are you going?"))
        assertEquals(TranslationSources.GLOSSARY to null, origin("Reloading!"))
        assertEquals("Şarjör değiştiriyorum!", translator.translate("Reloading!"))
    }

    /** Okuma hattı: paket satırı, motor satırı ve ünlem sayılır; pencere dolunca özet bir kez yazılır. */
    @Test fun pipelineWritesSummary() {
        val executor = Executors.newSingleThreadExecutor()
        val summaries = Collections.synchronizedList(mutableListOf<String>())
        val translator = FreeLineTranslator(TranslationCache()) { com.couchsubs.mobile.core.GrowingLinesTest.rot13(it) }
        val sender = object : SubtitleSender {
            override fun sendSubtitle(text: String, durationMs: Int, box: TextBox?, replaces: Boolean) {}
            override fun clear() {}
        }
        var time = 0L
        val pack = mapOf("Get in the car." to "Arabaya bin.")
        val pipeline = SubtitlePipeline(translator, sender, { time }, executor).apply {
            packLookup = { text -> pack[text]?.let { PackMatch(it) } }
            onSourceSummary = { summaries.add(it) }
        }
        fun show(text: String) = repeat(4) {
            pipeline.process(Reading.fromText(text), CropRegion().box)
            executor.submit {}.get(5, TimeUnit.SECONDS)
            time += 100
        }
        try {
            show("Get in the car.")
            show("Where the hell are you going now?")
            show("Hey!")
            show("We need to leave this place right now.")
            assertTrue(summaries.toString(), summaries.isEmpty())
            // Pencere doldu: sonraki yeni satırla özet yazılır.
            time += TranslationSources.WINDOW_MS
            show("This one closes the window for sure.")
            executor.submit {}.get(5, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
        val summary = summaries.lastOrNull()
        assertTrue(summaries.toString(), summary != null)
        assertTrue(summary!!, summary.contains("paket 1,"))
        assertTrue(summary, summary.contains("aslı 1,"))
        assertTrue(summary, summary.contains("(ücretsiz "))
        assertTrue(summary, summary.contains("motora giden: \"Where the hell are you going now?\""))
        assertNull(TranslationProbe.current)
    }
}
