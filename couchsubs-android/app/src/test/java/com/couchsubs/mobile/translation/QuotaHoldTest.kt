// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.util.TimeZone

/**
 * Gemini kotası dolunca hizmet her dakika yeniden denenmez (CS-5KWE5M; Windows: QuotaHoldTests, Mac/iPhone:
 * QuotaHoldTests ile aynı kurallar).
 */
class QuotaHoldTest {
    private class Clock(var now: Long) {
        fun read() = now
    }

    private class ScriptedHttp(vararg replies: Pair<Int, String>) : Http {
        private val replies = replies.toMutableList()
        var count = 0
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): Pair<Int, String> {
            count++
            return if (replies.size > 1) replies.removeAt(0) else replies.first()
        }
    }

    private val model = AiModel("gemini-x", "Hızlı")
    private val ok = 200 to """{"candidates":[{"content":{"parts":[{"text":"[\"Koş!\"]"}]}}]}"""
    /** Gemini ücretsiz katmanın günlük kota yanıtı (QuotaFailure + RetryInfo). */
    private val perDay = 429 to """{"error":{"code":429,"message":"You exceeded your current quota, please check your plan and billing details.",
        "status":"RESOURCE_EXHAUSTED","details":[
        {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[
            {"quotaMetric":"generativelanguage.googleapis.com/generate_content_free_tier_requests",
             "quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","quotaValue":"250"}]},
        {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"17s"}]}}"""
    /** CS-5KWE5M'deki yanıt: türü söylemiyor. */
    private val unknown = 429 to """{"error":{"code":429,"message":"Resource has been exhausted (e.g. check quota).","status":"RESOURCE_EXHAUSTED"}}"""
    private val perMinute = 429 to """{"error":{"code":429,"status":"RESOURCE_EXHAUSTED","details":[
        {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[
            {"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier","quotaValue":"10"}]},
        {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"7s"}]}}"""

    private fun ms(text: String) = ZonedDateTime.parse(text).toInstant().toEpochMilli()

    @Test
    fun quotaKindIsReadFromErrorBody() {
        assertTrue(AiRequest.isDailyQuota(perDay.first, perDay.second))
        assertTrue(AiRequest.isDailyQuota(429, """{"error":{"details":[{"violations":[{"quotaId":"requests_per_day"}]}]}}"""))
        assertFalse(AiRequest.isDailyQuota(unknown.first, unknown.second))
        assertFalse(AiRequest.isDailyQuota(perMinute.first, perMinute.second))
        assertFalse(AiRequest.isDailyQuota(500, perDay.second))
        // Dakikalık sınır kısa bekler; günlük ve türü bilinmeyen kota hatasıdır.
        assertNotNull(AiRequest.rateLimit(perMinute.first, perMinute.second))
        val daily = AiRequest.error(perDay.first, perDay.second, AiProvider.GEMINI) as OnlineException
        assertEquals(OnlineKeyState.QUOTA_EXCEEDED, daily.state)
        assertTrue(daily.dailyQuota)
        val other = AiRequest.error(unknown.first, unknown.second, AiProvider.GEMINI) as OnlineException
        assertEquals(OnlineKeyState.QUOTA_EXCEEDED, other.state)
        assertFalse(other.dailyQuota)
    }

    /** Google günlük kotayı Pasifik gece yarısı sıfırlar: Türkiye'de kışın 11:00, yazın 10:00. */
    @Test
    fun dailyHoldLastsUntilPacificMidnight() {
        // Kış (PST, UTC-8): 4 Ara 01:43 TR → 4 Ara 11:00 TR.
        assertEquals(ms("2026-12-04T08:00:00Z"), QuotaHold.nextPacificMidnight(ms("2026-12-03T22:43:00Z")))
        // Pasifik'te gün yeni başladıysa bir sonraki gece yarısı.
        assertEquals(ms("2026-12-05T08:00:00Z"), QuotaHold.nextPacificMidnight(ms("2026-12-04T08:00:00Z")))
        // Yaz (PDT, UTC-7): 10:00 TR.
        assertEquals(ms("2026-07-02T07:00:00Z"), QuotaHold.nextPacificMidnight(ms("2026-07-01T20:00:00Z")))
        // Saat değişim günleri (8 Mart 2026, 1 Kasım 2026).
        assertEquals(ms("2026-03-09T07:00:00Z"), QuotaHold.nextPacificMidnight(ms("2026-03-08T12:00:00Z")))
        assertEquals(ms("2026-11-02T08:00:00Z"), QuotaHold.nextPacificMidnight(ms("2026-11-01T12:00:00Z")))

        val hold = QuotaHold()
        val until = hold.noteQuota(daily = true, nowMs = ms("2026-12-03T22:43:00Z"))
        assertEquals(ms("2026-12-04T08:00:00Z") + QuotaHold.RESET_MARGIN_MS, until)
        assertEquals("çeviri: gemini günlük kota doldu, yedek motor kullanılıyor (yeniden deneme 11:02)",
            QuotaHold.logLine("gemini", true, hold.streak(), until, TimeZone.getTimeZone("Europe/Istanbul")))
    }

    @Test
    fun unknownQuotaPauseGrowsAndResetsOnSuccess() {
        assertEquals(listOf(1L, 2L, 4L, 8L, 15L, 15L, 15L, 15L, 15L, 15L),
            (1..10).map { QuotaHold.pauseFor(it) / 60_000L })
        val hold = QuotaHold()
        assertEquals(1_000L + 60_000L, hold.noteQuota(false, 1_000L))
        assertEquals(2_000L + 120_000L, hold.noteQuota(false, 2_000L))
        assertEquals("çeviri: gemini kota doldu (2. kez üst üste), yedek motor kullanılıyor (yeniden deneme 00:02)",
            QuotaHold.logLine("gemini", false, hold.streak(), 122_000L, TimeZone.getTimeZone("UTC")))
        hold.noteSuccess()
        assertEquals(0, hold.streak())
        assertEquals(0L, hold.until())
        assertEquals(3_000L + 60_000L, hold.noteQuota(false, 3_000L))
    }

    /** CS-5KWE5M: günlük kota dolunca satırlar Gemini'yi beklemeden yedek motorla çevrilir, Gemini gün boyu denenmez. */
    @Test
    fun dailyQuotaIsNotRetriedEveryMinute() {
        val clock = Clock(ms("2026-12-03T22:43:00Z"))
        val http = ScriptedHttp(perDay, ok)
        val logs = mutableListOf<String>()
        SentenceTranslator.responseLog = { logs.add(it) }
        try {
            val translator = AiTranslator(AiProvider.GEMINI, "key", model, { "yerel: $it" }, http, clock = clock::read,
                budget = RequestBudget(1000, clock::read))
            assertEquals("yerel: Run!", translator.translate("Run!"))
            // Kullanıcı bildirimi korunur.
            assertEquals(OnlineKeyState.QUOTA_EXCEEDED, translator.lastError)
            assertTrue(logs.toString(), logs.any { it.startsWith("çeviri: gemini günlük kota doldu, yedek motor kullanılıyor (yeniden deneme ") })
            // Eskiden her dakika yeniden denenirdi: 2,5 saat boyunca istek gitmez.
            repeat(150) {
                clock.now += 60_000L
                assertEquals("yerel: Go!", translator.translate("Go!"))
            }
            assertEquals(1, http.count)
            // Pasifik gece yarısından sonra denenir; hizmet çevirince bildirim kalkar.
            clock.now = ms("2026-12-04T08:00:00Z") + QuotaHold.RESET_MARGIN_MS
            assertEquals("Koş!", translator.translate("Run!"))
            assertEquals(2, http.count)
            assertNull(translator.lastError)
        } finally {
            SentenceTranslator.responseLog = null
        }
    }

    /** Türü bilinmeyen kota hatasında bekleme artar; ortak bekleme öteki çevirmeni de durdurur. */
    @Test
    fun unknownQuotaBacksOffAndIsShared() {
        val clock = Clock(1_000_000L)
        val http = ScriptedHttp(unknown)
        val hold = QuotaHold()
        val subtitles = AiTranslator(AiProvider.GEMINI, "key", model, { "yerel: $it" }, http, clock = clock::read,
            budget = RequestBudget(1000, clock::read), quotaHold = hold)
        val area = AiTranslator(AiProvider.GEMINI, "key", model, { "alan: $it" }, http, clock = clock::read,
            budget = RequestBudget(1000, clock::read), quotaHold = hold)
        subtitles.translate("One.")
        assertEquals(1, http.count)
        // Ek alan çevirmeni hatayı görmedi ama ortak bekleme yüzünden istek göndermez.
        assertEquals("alan: Two.", area.translate("Two."))
        assertEquals(1, http.count)
        clock.now += 60_000L
        subtitles.translate("Three.")
        assertEquals(2, http.count)
        // İkinci hatadan sonra iki dakika.
        clock.now += 60_000L
        subtitles.translate("Four.")
        assertEquals(2, http.count)
        clock.now += 60_000L
        subtitles.translate("Five.")
        assertEquals(3, http.count)
        assertEquals(3, hold.streak())
    }

    @Test
    fun engineTimesAreSummarizedPerWindow() {
        val times = EngineTimes(30_000L)
        assertNull(times.record("gemini", 800, 0))
        assertNull(times.record("gemini", 1_600, 10_000))
        assertNull(times.record("gemini hata", 230, 20_000))
        assertEquals("motor yanıt süreleri (30 sn): gemini 2× ort 1200 en çok 1600 ms; gemini hata 1× ort 230 en çok 230 ms; " +
            "ücretsiz yedek 1× ort 300 en çok 300 ms", times.record("ücretsiz yedek", 300, 30_000))
        assertNull(times.record("gemini", 500, 31_000))
    }
}
