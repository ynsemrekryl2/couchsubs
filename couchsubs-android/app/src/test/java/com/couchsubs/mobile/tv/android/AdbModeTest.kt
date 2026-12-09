// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** GitHub #478: TV'de 5555 kapalıyken kurulum ekranı kablosuz hata ayıklamaya yönlendirmeli. */
class AdbModeTest {
    @Test
    fun closedLegacyPortSelectsWireless() {
        assertTrue(AdbMode.prefersWireless(legacyAdbReachable = false))
        assertFalse(AdbMode.prefersWireless(legacyAdbReachable = true))
    }

    @Test
    fun unreachableOnNetworkModeOffersWireless() {
        assertTrue(AdbMode.offersWireless(wireless = false, error = AndroidInstallError.UNREACHABLE))
        assertFalse(AdbMode.offersWireless(wireless = true, error = AndroidInstallError.UNREACHABLE))
        assertFalse(AdbMode.offersWireless(wireless = false, error = AndroidInstallError.NOT_APPROVED))
        assertFalse(AdbMode.offersWireless(wireless = false, error = null))
    }

    @Test
    fun switchingKeepsOnlyTheHost() {
        assertEquals("192.168.1.40", AdbMode.hostOnly("192.168.1.40:5555"))
        assertEquals("192.168.1.40", AdbMode.hostOnly(" 192.168.1.40 "))
        assertEquals("tv.local", AdbMode.hostOnly("tv.local:37000"))
    }

    /** #1757: kayıtlı port reddedince ağda bulunan yeni port; aynı port, bulunamayan ya da bağlantı kabul etmeyen port değil. */
    @Test
    fun changedWirelessPortIsFollowedOnlyWhenItAnswers() {
        assertEquals(38981, AdbMode.followPort(41153, reachable = { it == 38981 }, discover = { 38981 }))
        assertEquals(null, AdbMode.followPort(41153, reachable = { true }, discover = { 41153 }))
        assertEquals(null, AdbMode.followPort(41153, reachable = { true }, discover = { null }))
        assertEquals(null, AdbMode.followPort(41153, reachable = { false }, discover = { 38981 }))
        assertEquals(null, AdbMode.followPort(41153, reachable = { true }, discover = { 0 }))
        assertEquals("kablosuz hata ayıklama portu değişti: 41153 → 38981", AdbMode.portChangedLine(41153, 38981))
    }
}
