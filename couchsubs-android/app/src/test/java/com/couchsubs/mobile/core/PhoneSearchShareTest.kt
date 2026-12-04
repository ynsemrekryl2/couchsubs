// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Android'de altyazı hattı telefon açık değilken izleyicinin near'sız aramasını kullanır ([GamePhoneTracker.unaided]),
 * telefonu kare iş parçacığında ikinci kez aramaz (CS-5KWE5M, HUAWEI P8 Lite 2017: arama ~104 ms, 30 sn'de 145 arama;
 * altyazı okuması saniyede ~2'ye düşmüş, çeviri ~1 sn geç geliyordu). Paylaşılan sonuç altyazı hattının kendi aramasıyla
 * birebir aynı olmalı: gerçek karelerde (telefonlu ve telefonsuz, gece hâlleriyle) telefon ve aday aynı.
 */
class PhoneSearchShareTest {
    private val helper = GamePhoneFirstSightingTest()

    @Test
    fun sharedSearchMatchesTheSubtitleSearchOnRealFrames() {
        val directory = helper.frames
        assumeTrue("gerçek kare yok", directory != null)
        val manifest = JSONObject(File(directory, "frames.json").readText()).getJSONArray("frames")
        val names = (0 until manifest.length()).map { manifest.getJSONObject(it).getString("file").removeSuffix(".jpg") }
            .filter { it.startsWith("gta6") }.distinct()
        assumeTrue(names.isNotEmpty())
        var phones = 0
        for (name in names) {
            for (transform in listOf("none", "night")) {
                val frame = helper.load(name, transform)
                val tracker = GamePhoneTracker()
                tracker.sample(frame, 1_000)
                val shared = tracker.unaided(1_000)
                assertNotNull("$name ($transform): izleyicinin araması paylaşılmadı", shared)
                assertEquals(frame.width, shared!!.width)
                assertEquals(frame.height, shared.height)
                val own = ScreenPhoneCard.search(frame)
                if (own.phone != null) phones++
                val got = ScreenPhoneCard.search(shared.search, shared.width, shared.height)
                assertEquals("$name ($transform): telefon", own.phone, got.phone)
                assertEquals("$name ($transform): aday", own.candidate, got.candidate)
            }
            GamePhoneFirstSightingTest.cache.remove(name)
        }
        assertTrue("telefonlu kare yok", phones > 0)
    }

    @Test
    fun sharedSearchIsOnlyTheUnaidedOneAndExpires() {
        val frame = helper.load("gta6-telefon-sohbet-1", "none")
        val tracker = GamePhoneTracker()
        tracker.sample(frame, 0)
        assertNotNull(tracker.unaided(0))
        // Aralıktan eski sonuç kullanılmaz; saat geri giderse de.
        assertNull(tracker.unaided(GamePhoneTracker.INTERVAL_MS + 1))
        assertNull(tracker.unaided(-1))
        // Telefon (ya da bekleyen gözlem) varken arama near'lıdır: altyazı hattı kendi aramasını yapar.
        tracker.sample(frame, GamePhoneTracker.INTERVAL_MS)
        assertNull(tracker.unaided(GamePhoneTracker.INTERVAL_MS))
        tracker.reset()
        assertNull(tracker.unaided(GamePhoneTracker.INTERVAL_MS))
    }
}
