// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Telefon ve ekran yazısı tanı satırlarının kalıcı günlüğe seyreltilmiş kopyası (#1654, CS-X8XTQS): aynı satır (sayıları
 * dışında) 15 sn'de bir, dakikada en çok 20 satır (telefon satırları sınırsız), satır kısaltılır.
 */
class DiagnosticThrottleTest {
    @Test
    fun sameLineApartFromNumbersIsWrittenOncePerWindow() {
        val throttle = DiagnosticThrottle()
        assertEquals("telefon kapandı (1141 ms görülmedi, 3 ıska)", throttle.accept("telefon kapandı (1141 ms görülmedi, 3 ıska)", 0))
        assertNull(throttle.accept("telefon kapandı (980 ms görülmedi, 2 ıska)", 5_000))
        assertEquals("telefon açıldı", throttle.accept("telefon açıldı", 6_000))
        assertTrue(throttle.accept("telefon kapandı (700 ms görülmedi, 1 ıska)", 15_000) != null)
    }

    @Test
    fun otherLinesAreCappedPerMinuteAndTheDropIsReported() {
        val throttle = DiagnosticThrottle()
        repeat(DiagnosticThrottle.PER_MINUTE) { assertTrue(throttle.accept("ek alan $it: çizim kip ${"x".repeat(it + 1)}", 1_000L + it) != null) }
        assertNull(throttle.accept("ek alan görev: çizim yeni", 2_000))
        assertNull(throttle.accept("ek alan yardım: çizim yeni", 2_001))
        // Telefon satırı sınıra takılmaz; yazılmayan satırların sayısı onunla bildirilir.
        assertEquals("telefon açıldı (+2 tanı satırı sınır yüzünden yazılmadı)", throttle.accept("telefon açıldı", 2_002))
        assertNull(throttle.accept("ek alan görev: çizim eski", 3_000))
        assertEquals("ek alan harita: boşaldı (+1 tanı satırı sınır yüzünden yazılmadı)", throttle.accept("ek alan harita: boşaldı", 62_000))
    }

    @Test
    fun longLinesAreShortened() {
        val line = DiagnosticThrottle().accept("ek alan Help: " + "a".repeat(1000), 0)!!
        assertEquals(DiagnosticThrottle.MAX_LENGTH + 1, line.length)
        assertTrue(line.endsWith("…"))
        // Telefonun okunan satırları ve düzeni en alttaki grubun tam metnini taşır (CS-Q4QVHN): daha uzun.
        val phone = DiagnosticThrottle().accept("telefon satırları: " + "a".repeat(1000), 0)!!
        assertEquals(DiagnosticThrottle.PHONE_LENGTH + 1, phone.length)
        val layout = "telefon düzeni (Yanda Panel, kısmi gönderiden sonra): 2 öğe [message 1, option 1]; liste kartı yok; en alttaki: option \"" +
            "a".repeat(160) + "\""
        assertEquals(layout, DiagnosticThrottle().accept(layout, 0))
    }

    /** Harita kartının tanı satırı (#1717) uzun olabilir ve dakikalık sınıra takılmaz; aynı kart 15 sn'de bir. */
    @Test
    fun cardTraceIsLongerAndNotCapped() {
        val throttle = DiagnosticThrottle()
        repeat(DiagnosticThrottle.PER_MINUTE) { throttle.accept("ek alan $it: çizim kip ${"x".repeat(it + 1)}", 1_000L + it) }
        val trace = "ek alan Screen text: kart izi \"STEAL THE CAR FOR RA\": kart tanınmadı; satırlar 4: " + "- \"a\" 0.350,0.270 0.166×0.042 | ".repeat(12)
        val written = throttle.accept(trace, 2_000)!!
        assertTrue(written.startsWith(trace.take(DiagnosticThrottle.MAX_LENGTH + 10)))
        assertNull(throttle.accept(trace, 3_000))
    }
}
