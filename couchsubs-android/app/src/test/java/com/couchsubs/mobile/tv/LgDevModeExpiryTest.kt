// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** #1725: TV yanıt veriyor ama 9922 kapalı → LG Developer Mode süresi dolmuş (Mac/iPhone/Windows ile aynı). */
class LgDevModeExpiryTest {
    @Test
    fun expiredOnlyWhenTheTvAnswersWithDevModeOff() {
        assertTrue(LgDevModeExpiry.detect(tvResponds = true, devModeOn = false))
        assertFalse(LgDevModeExpiry.detect(tvResponds = true, devModeOn = true))
        assertFalse(LgDevModeExpiry.detect(tvResponds = false, devModeOn = false))
    }

    @Test
    fun checkAsksTheTvOnlyWhenDevModeIsOff() {
        var asked = 0
        assertTrue(LgDevModeExpiry.check("192.168.0.4", devModeOn = { false }, responds = { asked++; true }))
        assertFalse(LgDevModeExpiry.check("192.168.0.4", devModeOn = { false }, responds = { asked++; false }))
        assertFalse(LgDevModeExpiry.check("192.168.0.4", devModeOn = { true }, responds = { asked++; true }))
        assertFalse(LgDevModeExpiry.check("", devModeOn = { false }, responds = { asked++; true }))
        assertTrue(asked == 2)
        assertTrue(LgDevModeExpiry.logLine("192.168.0.4").contains("192.168.0.4"))
    }
}
