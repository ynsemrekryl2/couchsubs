// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv.lg

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * LG kurulum düğmesi pasifken altında nedeni yazılır (#1788). Ortak deneme dosyası fixtures/lg-install-block.json
 * (core/Tests/CouchSubsCoreTests/Fixtures kopyası; Mac/iPhone LGInstallBlockTests.swift aynı dosyayı okur).
 */
class LgInstallBlockTest {
    @Test fun reasonMatchesFixture() {
        val stream = javaClass.classLoader!!.getResourceAsStream("fixtures/lg-install-block.json")!!
        val cases = JSONObject(stream.bufferedReader(Charsets.UTF_8).readText()).getJSONArray("cases")
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val item = cases.getJSONObject(i)
            val reason = LgInstallBlock.reason(item.getBoolean("working"), item.getString("host"), item.getBoolean("phone"),
                item.getString("passphrase"), item.getBoolean("hasKey"))
            val expected = when (if (item.isNull("reason")) null else item.getString("reason")) {
                "working" -> LgInstallBlock.WORKING
                "noAddress" -> LgInstallBlock.NO_ADDRESS
                "phoneAddress" -> LgInstallBlock.PHONE_ADDRESS
                "passphrase" -> LgInstallBlock.PASSPHRASE
                else -> null
            }
            assertEquals(item.getString("name"), expected, reason)
        }
    }
}
