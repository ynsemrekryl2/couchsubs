// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * "Ekranı çevir" günlük satırları (CS-K8SY6V). Ortak deneme dosyası fixtures/screen-translate-log.json (core/Tests/
 * CouchSubsCoreTests/Fixtures kopyası; Mac/iPhone ScreenTranslateLogTests.swift ve Windows ScreenTranslateLogTests.cs aynı
 * dosyayı okur).
 */
class ScreenTranslateLogTest {
    private fun fixture(): JSONObject {
        val stream = javaClass.classLoader!!.getResourceAsStream("fixtures/screen-translate-log.json")!!
        return JSONObject(stream.bufferedReader().use { it.readText() })
    }

    @Test fun linesMatchOtherPlatforms() {
        val root = fixture()
        assertEquals(root.getString("started"), ScreenTranslateLog.STARTED)
        assertEquals(root.getString("removed"), ScreenTranslateLog.REMOVED)
        assertEquals(root.getInt("maxMessage"), ScreenTranslateLog.MAX_MESSAGE)
        val done = root.getJSONArray("done")
        for (i in 0 until done.length()) {
            val item = done.getJSONObject(i)
            assertEquals(item.getString("line"),
                ScreenTranslateLog.done(item.getInt("items"), item.getLong("ms"), item.getString("reader")))
        }
        val failed = root.getJSONArray("failed")
        for (i in 0 until failed.length()) {
            val item = failed.getJSONObject(i)
            assertEquals(item.getString("line"), ScreenTranslateLog.failed(item.getString("message"), item.getLong("ms")))
        }
    }

    @Test fun longMessageIsCut() {
        assertEquals("ekranı çevir: hata, 1 ms: " + "a".repeat(159) + "…", ScreenTranslateLog.failed("a".repeat(200), 1))
    }
}
