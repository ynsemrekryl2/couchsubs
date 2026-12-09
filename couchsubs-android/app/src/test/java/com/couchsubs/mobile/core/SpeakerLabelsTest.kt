// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bozuk okunan konuşan etiketinin bilinen adla onarımı (#1735 g1209): ortak deneme dosyası (fixtures/speaker-labels.json,
 * core/Tests/CouchSubsCoreTests/Fixtures kopyası; Mac/iPhone SpeakerLabelsTests ve Windows SpeakerLabelsTests aynı dosyayı okur).
 */
class SpeakerLabelsTest {
    @Test
    fun sharedCases() {
        val cases = JSONArray(Fixtures.text("speaker-labels.json"))
        assertTrue(cases.length() >= 8)
        for (i in 0 until cases.length()) {
            val item = cases.getJSONObject(i)
            val name = item.getString("name")
            val labels = SpeakerLabels()
            val learn = item.getJSONArray("learn")
            for (j in 0 until learn.length()) labels.learn(learn.getString(j))
            val steps = item.getJSONArray("steps")
            for (j in 0 until steps.length()) {
                val step = steps.getJSONObject(j)
                val line = step.getString("line")
                assertEquals("$name: $line", step.getString("expect"), labels.repair(line).text)
            }
        }
    }

    @Test
    fun similarity() {
        assertEquals(0.6, SpeakerLabels.similarity("cecal", "local"), 1e-9)
        assertEquals(0.0, SpeakerLabels.similarity("", "abc"), 1e-9)
        assertEquals(1.0, SpeakerLabels.similarity("abc", "abc"), 1e-9)
    }
}
