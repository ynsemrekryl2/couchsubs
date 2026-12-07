// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Harita kartının tanı satırı ([MissionCard.trace], #1717): satırların karedeki kutuları, kartta ne oldukları, kartın
 * tanınıp tanınmadığı ve blokları. Ortak deneme dosyası fixtures/card-trace.json (core/Tests/CouchSubsCoreTests/Fixtures
 * kopyası; Windows MissionCardTraceTests.cs ve Mac MissionCardTraceTests.swift aynı dosyayı okur).
 */
class MissionCardTraceTest {
    @Test
    fun sharedVectors() {
        val cases = JSONObject(Fixtures.text("card-trace.json")).getJSONArray("cases")
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val array = case.getJSONArray("lines")
            val lines = (0 until array.length()).map { j ->
                val line = array.getJSONObject(j)
                val box = line.getJSONArray("box")
                TextLine(line.getString("text"), TextBox(box.getDouble(0), box.getDouble(1), box.getDouble(2), box.getDouble(3)))
            }
            val cards = MissionCard.find(lines)
            val groups = cards.flatMap { MissionCard.groups(it, lines) }
            val expected = if (case.isNull("expected")) null else case.getString("expected")
            assertEquals(case.getString("name"), expected, MissionCard.trace(lines, cards, groups))
        }
    }

    @Test
    fun boxesArePlacedInTheFrame() {
        val lines = listOf(
            TextLine("STEAL THE CAR FOR RAUL", TextBox(0.0, 0.0, 0.5, 0.1)),
            TextLine("Brian's contact wants a car stolen from a", TextBox(0.0, 0.12, 0.8, 0.18)),
            TextLine("chop shop in Salton before he'll agree to meet.", TextBox(0.0, 0.19, 0.82, 0.25)),
        )
        val trace = MissionCard.trace(lines, emptyList(), emptyList(), TextBox(0.5, 0.5, 1.0, 1.0))
        assertTrue(trace, trace!!.contains("- \"STEAL THE CAR FOR RA\" 0.500,0.500 0.250×0.050"))
    }
}
