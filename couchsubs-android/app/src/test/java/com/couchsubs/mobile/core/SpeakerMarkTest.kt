// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Satır başındaki konuşma işaretinin okunuşu ("II Let's go.") atılır, aynı repliğin iki okunuşu (işaretli/işaretsiz,
 * adlı/adsız) birbirinin yerine geçip TV'de sürekli yeniden çizilmez (GitHub #1443, GTA 6). Kurallar ortak deneme dosyasından
 * (fixtures/speaker-mark.json, core/Tests/CouchSubsCoreTests/Fixtures kopyası; Mac SpeakerMarkTests.swift ve Windows
 * SpeakerMarkTests.cs aynı dosyayı okur).
 */
class SpeakerMarkTest {
    private val root = JSONObject(Fixtures.text("speaker-mark.json"))

    private fun objects(name: String) = root.getJSONArray(name).let { array -> (0 until array.length()).map { array.getJSONObject(it) } }

    private fun strings(array: JSONArray) = (0 until array.length()).map { array.getString(it) }

    @Test fun cleanDropsLeadingMark() {
        for (vector in objects("clean")) assertEquals(vector.getString("in"), vector.getString("out"), OcrNoise.clean(vector.getString("in")))
    }

    @Test fun joinedRowDropsLeadingMark() {
        for (vector in objects("joined")) {
            assertEquals(vector.getString("in"), vector.getString("out"), OcrNoise.withoutLeadingMark(vector.getString("in")))
        }
    }

    /** Satır sonundaki eşsiz kapanış imi ("You in?)") atılır; eşli parantez ve gülen yüz kalır (#1735 beta.124). */
    @Test fun trailingCloserIsDropped() {
        for (vector in objects("trailing")) {
            assertEquals(vector.getString("in"), vector.getString("out"), OcrNoise.withoutTrailingMark(vector.getString("in"), vector.getString("others")))
        }
    }

    /** Ayrı okunan ")" satır birleşince cümleye yapışmaz; iki satıra bölünen parantez ("(Laughs and" / "coughs)") kalır. */
    @Test fun readingDropsTrailingCloser() {
        val split = Reading(listOf(TextLine("Lucia: Yeah. You in?", TextBox(0.30, 0.80, 0.60, 0.85)), TextLine(")", TextBox(0.61, 0.80, 0.62, 0.85))))
        assertEquals(listOf("Lucia: Yeah. You in?"), split.withoutOcrNoise().joiningRows().withoutLeadingMarks().lines.map { it.text })
        val glued = Reading(listOf(TextLine("Lucia: Yeah. You in?)", TextBox(0.30, 0.80, 0.60, 0.85))))
        assertEquals(listOf("Lucia: Yeah. You in?"), glued.withoutOcrNoise().lines.map { it.text })
        val wrapped = Reading(listOf(TextLine("(Laughs and", TextBox(0.30, 0.80, 0.60, 0.85)), TextLine("coughs)", TextBox(0.30, 0.86, 0.50, 0.91))))
        assertEquals(listOf("(Laughs and", "coughs)"), wrapped.withoutOcrNoise().lines.map { it.text })
    }

    @Test fun joiningRowsKeepsMarkOutOfSentence() {
        val reading = Reading(listOf(TextLine("II", TextBox(0.10, 0.80, 0.12, 0.85)), TextLine("Let's go.", TextBox(0.13, 0.80, 0.30, 0.85))))
        assertEquals(listOf("Let's go."), reading.withoutOcrNoise().joiningRows().withoutLeadingMarks().lines.map { it.text })
    }

    @Test fun poolRejectsMarkedLine() {
        for (vector in objects("pool")) {
            val text = vector.getString("text")
            assertEquals(text, vector.getBoolean("accepts"), LinePool.accepts(text))
        }
    }

    @Test fun speakerColonReadAsParenthesis() {
        for (vector in objects("speaker")) {
            val text = vector.getString("in")
            val split = SpeakerPrefix.split(text)
            assertEquals(text, vector.optString("name").takeIf { !vector.isNull("name") }, split?.name)
            assertEquals(text, vector.optString("body").takeIf { !vector.isNull("body") }, split?.body)
        }
    }

    @Test fun prefixedRereadIsNotNewLine() {
        for (vector in objects("prefixedReread")) {
            val source = vector.getString("source")
            assertEquals(source, vector.getBoolean("reread"), isPrefixedReread(source, vector.getString("previous")))
        }
    }

    /**
     * Günlükteki dizi (#1443 beta.113): çevrilen satırın ardından başına çöp ya da bozuk ad okunmuş hali gelir; replik
     * ikinci kez çevrilmez. Bölge temizlendikten sonra aynı replik yine çevrilir.
     */
    @Test fun prefixedReadingIsTranslatedOnce() {
        val cases = listOf(
            "That sounds nice." to "Jason- That sounds nice.", "Mind your step." to "lil.-- Mind your step.",
            "Mind your step." to "D/ Eiit: Mind your step.", "Stranger: Ha! Never!!" to "Strat-Iger: Ha! Never!",
            "Okay, that's cool. Whenever you want to go.." to "1_• Okay, that's cool. Whenever you want to go..",
            "Good, head upstairs." to "Rati\" Good, head upstairs.",
        )
        for ((line, prefixed) in cases) for (hold in listOf(false, true)) {
            assertEquals(prefixed, 1, replay(List(6) { line } + List(10) { prefixed }, hold).size)
        }
        assertEquals(2, replay(List(6) { "That sounds nice." } + List(12) { "" } + List(6) { "Jason- That sounds nice." }, true).size)
    }

    private fun replay(frames: List<String>, hold: Boolean): List<String> {
        val executor = Executors.newSingleThreadExecutor()
        val requested = Collections.synchronizedList(mutableListOf<String>())
        val translator = object : TextTranslator {
            override fun translate(text: String): String {
                requested.add(text)
                return "TR: $text"
            }
        }
        val sender = object : SubtitleSender {
            override fun sendSubtitle(text: String, durationMs: Int, box: TextBox?, replaces: Boolean) {}
            override fun clear() {}
        }
        var time = 0L
        val pipeline = SubtitlePipeline(translator, sender, { time }, executor)
        pipeline.holdReadings = hold
        try {
            for (frame in frames) {
                val lines = if (frame.isEmpty()) emptyList() else listOf(TextLine(frame, TextBox(0.30, 0.85, 0.70, 0.90)))
                pipeline.process(Reading(lines), TextBox(0.0, 0.0, 1.0, 1.0))
                executor.submit {}.get(5, TimeUnit.SECONDS)
                time += 150
            }
            return requested.toList()
        } finally {
            executor.shutdownNow()
        }
    }

    @Test fun variantsDoNotReplaceEachOther() {
        for (vector in objects("stabilizer")) {
            var time = 0L
            val stabilizer = SubtitleStabilizer(clock = { time })
            val actions = mutableListOf<String>()
            for (read in strings(vector.getJSONArray("reads"))) {
                val action = stabilizer.feed(read)
                if (action.kind != StabilizerKind.NONE) actions.add("${action.kind.name.lowercase()}: ${action.text ?: ""}")
                time += 100
            }
            assertEquals(vector.getString("name"), strings(vector.getJSONArray("actions")), actions)
        }
    }
}
