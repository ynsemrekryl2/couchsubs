// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv

import com.couchsubs.mobile.tv.samsung.SamsungTvInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** Telefonun adresi modemde değişince sdb reddedilir; ana ekran iki adresi söyler (X, 3 kişi; Mac/iPhone/Windows ile aynı). */
class SamsungHostPcDriftTest {
    private fun info(mode: Boolean?, ip: String?) = SamsungTvInfo(null, null, mode, ip)

    @Test
    fun differentHostPcIpIsReportedWithBothAddresses() {
        assertEquals(SamsungHostPcDrift("192.168.1.34", "192.168.1.50"),
            SamsungHostPcDrift.detect(info(true, " 192.168.1.50 "), "192.168.1.34"))
        // TV geliştirici modunu bildirmiyorsa da Host PC IP'ye bakılır.
        assertNotNull(SamsungHostPcDrift.detect(info(null, "192.168.1.50"), "192.168.1.34"))
    }

    @Test
    fun sameOrUnknownAddressOrDeveloperModeOffIsNotReported() {
        assertNull(SamsungHostPcDrift.detect(info(true, "192.168.1.34"), "192.168.1.34"))
        assertNull(SamsungHostPcDrift.detect(info(false, "192.168.1.50"), "192.168.1.34"))
        assertNull(SamsungHostPcDrift.detect(info(true, null), "192.168.1.34"))
        assertNull(SamsungHostPcDrift.detect(info(true, "192.168.1.50"), null))
        assertNull(SamsungHostPcDrift.detect(null, "192.168.1.34"))
    }
}
