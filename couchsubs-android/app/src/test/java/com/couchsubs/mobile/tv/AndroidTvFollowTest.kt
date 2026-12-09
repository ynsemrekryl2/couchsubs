// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Android TV'nin yeni adresini bağlanan TV uygulamasından öğrenme (#1757; Mac/iPhone `AndroidTVFollowTests`, Windows
 * `AndroidTvFollowTests` ile aynı vakalar).
 */
class AndroidTvFollowTest {
    private val saved = FoundTv("Salon TV", "192.168.1.100", TvBrand.ANDROID_TV)
    private val uuidA = "11111111-2222-3333-4444-555555555555"
    private val uuidB = "99999999-2222-3333-4444-555555555555"

    private fun find(saved: FoundTv, openAdb: Set<String>, cast: Map<String, FoundTv> = emptyMap(), network: List<FoundTv>? = null,
                     reporter: String = "192.168.1.101") =
        AndroidTvFollow.find(saved, reporter, { it in openAdb }, { cast[it] }) { network ?: run { fail("ağ aranmamalıydı"); emptyList() } }

    /** CS-SZ4Q7R: eski adreste (PS5 aldı) ADB reddediliyor, TV uygulaması .101'den bağlandı, ağdaki tek Android TV orada. */
    @Test fun movesToReporterWhenSavedAdbIsClosedAndItIsTheOnlyAndroidTv() {
        val result = find(saved, setOf("192.168.1.101"), network = listOf(FoundTv("Android TV", "192.168.1.101", TvBrand.ANDROID_TV)))
        assertEquals(FoundTv("Salon TV", "192.168.1.101", TvBrand.ANDROID_TV), result?.first)
        assertEquals(TvIdentity.Match.ONLY_ONE, result?.second)
    }

    /** Eski adresi alan cihaz (PS5) DIAL'a yanıt verip Android TV görünse de engel değil. */
    @Test fun deviceThatTookTheOldAddressDoesNotBlock() {
        val result = find(saved, setOf("192.168.1.101"), network = listOf(FoundTv("Android TV", "192.168.1.100", TvBrand.ANDROID_TV),
            FoundTv("Android TV", "192.168.1.101", TvBrand.ANDROID_TV)))
        assertEquals("192.168.1.101", result?.first?.host)
    }

    @Test fun staysWhenSavedAdbStillAnswers() {
        assertNull(find(saved, setOf("192.168.1.100", "192.168.1.101")))
    }

    @Test fun staysWhenAnotherAndroidTvIsOnTheNetwork() {
        assertNull(find(saved, setOf("192.168.1.101"), network = listOf(FoundTv("Android TV", "192.168.1.101", TvBrand.ANDROID_TV),
            FoundTv("Yatak Odası", "192.168.1.120", TvBrand.ANDROID_TV))))
    }

    @Test fun movesByUuidWithoutSearching() {
        val identified = saved.copy(uuid = uuidA)
        val result = find(identified, emptySet(), cast = mapOf("192.168.1.101" to FoundTv("Google TV", "192.168.1.101", TvBrand.ANDROID_TV, uuidA)))
        assertEquals(FoundTv("Salon TV", "192.168.1.101", TvBrand.ANDROID_TV, uuidA), result?.first)
        assertEquals(TvIdentity.Match.UUID, result?.second)
    }

    @Test fun differentUuidIsAnotherTv() {
        val identified = saved.copy(uuid = uuidA)
        assertNull(find(identified, emptySet(), cast = mapOf("192.168.1.101" to FoundTv("Google TV", "192.168.1.101", TvBrand.ANDROID_TV, uuidB))))
    }

    @Test fun reporterThatIsNotAnAndroidTvIsIgnored() {
        assertNull(find(saved, emptySet()))
        // Android telefonda tanıma LG/Samsung da döndürebilir: Android TV değilse taşınmaz.
        assertNull(find(saved, setOf("192.168.1.101"), cast = mapOf("192.168.1.101" to FoundTv("LG TV", "192.168.1.101", TvBrand.LG))))
    }

    @Test fun worthCheckingOnlyForAnotherAddressOfASavedAndroidTv() {
        assertTrue(AndroidTvFollow.worthChecking(saved, "192.168.1.101", setOf("192.168.1.101")))
        assertFalse(AndroidTvFollow.worthChecking(saved, "192.168.1.100", emptySet()))
        assertFalse(AndroidTvFollow.worthChecking(saved, "", emptySet()))
        assertFalse(AndroidTvFollow.worthChecking(FoundTv("LG", "192.168.1.100", TvBrand.LG), "192.168.1.101", emptySet()))
        assertFalse(AndroidTvFollow.worthChecking(null, "192.168.1.101", emptySet()))
        // İki kayıtsız adresten TV uygulaması bağlandı: hangisi olduğu bilinemez.
        assertFalse(AndroidTvFollow.worthChecking(saved, "192.168.1.101", setOf("192.168.1.101", "192.168.1.120")))
    }

    @Test fun trackerForgetsOldReportersAndLimitsChecks() {
        val tracker = AndroidTvFollow.Tracker()
        val start = 1_000_000_000L
        assertEquals(setOf("192.168.1.120"), tracker.note("192.168.1.120", start))
        assertEquals(setOf("192.168.1.101"), tracker.note("192.168.1.101", start + AndroidTvFollow.RECENT_WINDOW_MS + 1))
        assertTrue(tracker.due("192.168.1.101", start))
        assertFalse(tracker.due("192.168.1.101", start + 30_000))
        assertTrue(tracker.due("192.168.1.101", start + AndroidTvFollow.CHECK_INTERVAL_MS))
    }

    @Test fun movedLine() {
        assertEquals("Android TV yeni adreste: 192.168.1.100 → 192.168.1.101 (ağdaki tek TV)",
            AndroidTvFollow.movedLine("192.168.1.100", "192.168.1.101", TvIdentity.Match.ONLY_ONE))
    }
}
