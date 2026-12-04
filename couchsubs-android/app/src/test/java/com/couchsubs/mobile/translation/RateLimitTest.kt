// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Gemini'nin dakikalık sınırı (Windows: AiTranslatorTests, Mac/iPhone: AITranslationTests ile aynı kurallar). */
class RateLimitTest {
    private class Clock(var now: Long = 1_000_000L) {
        fun read() = now
    }

    /** Sırayla verilen yanıtları döner; bitince son yanıt tekrar eder. */
    private class ScriptedHttp(vararg replies: Pair<Int, String>) : Http {
        private val replies = replies.toMutableList()
        var count = 0
        override fun send(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): Pair<Int, String> {
            count++
            return if (replies.size > 1) replies.removeAt(0) else replies.first()
        }
    }

    private val ok = 200 to """{"candidates":[{"content":{"parts":[{"text":"[\"Koş!\"]"}]}}]}"""
    private val perMinute = 429 to """{"error":{"code":429,"details":[
        {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[
            {"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier","quotaValue":"5"}]},
        {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"7s"}]}}"""
    private val perDay = 429 to """{"error":{"code":429,"details":[
        {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[
            {"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","quotaValue":"20"}]}]}}"""

    private val model = AiModel("gemini-x", "Hızlı")

    /**
     * Anahtar denemesinde Gemini yoğunsa (503, zaman aşımı, dakikalık sınır) anahtar reddedilmez, kaydedilir; bağlantı
     * kurulamadıysa kaydedilmez. Günlük sınır kota hatasıdır.
     */
    @Test
    fun busyServiceDoesNotRejectTheKey() {
        val overloaded = 503 to """{"error":{"code":503,"message":"The model is overloaded. Please try again later.","status":"UNAVAILABLE"}}"""
        for ((reply, expected) in listOf(overloaded to OnlineKeyState.BUSY, perMinute to OnlineKeyState.BUSY,
                                         perDay to OnlineKeyState.QUOTA_EXCEEDED, ok to OnlineKeyState.VALID)) {
            val state = KeyCheck.ai(AiProvider.GEMINI, "key", model, ScriptedHttp(reply))
            assertEquals(reply.first.toString(), expected, state)
            assertTrue(KeyCheck.accepted(state))
        }
        val slow = object : Http {
            override fun send(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): Pair<Int, String> =
                throw java.net.SocketTimeoutException("timeout")
        }
        assertEquals(OnlineKeyState.BUSY, KeyCheck.ai(AiProvider.GEMINI, "key", model, slow))
        val offline = object : Http {
            override fun send(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): Pair<Int, String> =
                throw java.net.UnknownHostException("generativelanguage.googleapis.com")
        }
        val state = KeyCheck.ai(AiProvider.GEMINI, "key", model, offline)
        assertEquals(OnlineKeyState.UNREACHABLE, state)
        assertFalse(KeyCheck.accepted(state))
    }

    @Test
    fun perMinuteLimitIsParsed() {
        assertEquals(AiRateLimit(7_000L, 5), AiRequest.rateLimit(perMinute.first, perMinute.second))
        assertNull(AiRequest.rateLimit(perDay.first, perDay.second))
        assertNull(AiRequest.rateLimit(429, "{}"))
        assertNull(AiRequest.rateLimit(500, perMinute.second))
    }

    @Test
    fun budgetSlidesOverOneMinute() {
        val clock = Clock()
        val budget = RequestBudget(2, clock::read)
        assertTrue(budget.take())
        assertTrue(budget.take())
        assertFalse(budget.take())
        clock.now += RequestBudget.WINDOW_MS
        assertTrue(budget.take())
        budget.lower(1)
        assertEquals(1, budget.perMinute)
        budget.lower(10)
        assertEquals(1, budget.perMinute)
    }

    @Test
    fun perMinuteLimitFallsBackSilentlyAndRetriesSoon() {
        val clock = Clock()
        val http = ScriptedHttp(perMinute, ok)
        val budget = RequestBudget(15, clock::read)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, { "yerel: $it" }, http, clock = clock::read, budget = budget)
        assertEquals("yerel: Run!", translator.translate("Run!"))
        // Dakikalık sınır hata değildir: ana ekranda uyarı çıkmaz, hizmetin bildirdiği sınıra inilir.
        assertNull(translator.lastError)
        assertEquals(5, budget.perMinute)
        // Hizmetin önerdiği 7 saniye dolmadan istek gitmez, dolunca gider (eskiden bir dakika beklenirdi).
        clock.now += 6_000
        assertEquals("yerel: Go!", translator.translate("Go!"))
        assertEquals(1, http.count)
        clock.now += 1_000
        assertEquals("Koş!", translator.translate("Run!"))
        assertEquals(2, http.count)
    }

    /**
     * Model cümleyi çevirmeden geri verirse cümle yerel çeviriyle yeniden denenir ve yanıt önbelleğe yazılmaz (#245:
     * qwen2.5:3b "You think I'm on the run?" cümlesini olduğu gibi döndürdü, hat onu Türkçe sanıp göstermedi). Yerel
     * çeviri de aynı kalırsa (ad) modelin yanıtı kalır ve önbelleğe yazılır.
     */
    @Test
    fun echoedSentenceIsRetriedLocallyAndNotCached() {
        val echo = 200 to """{"candidates":[{"content":{"parts":[{"text":"[\"You think I'm on the run?\"]"}]}}]}"""
        val http = ScriptedHttp(echo)
        val asked = mutableListOf<String>()
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, { asked.add(it); "yerel: $it" }, http,
            budget = RequestBudget(1000))
        assertEquals("Tommy: yerel: You think I'm on the run?", translator.translate("Tommy: You think I'm on the run?"))
        assertEquals(listOf("You think I'm on the run?"), asked)
        translator.translate("Tommy: You think I'm on the run?")
        assertEquals(2, http.count)

        val name = 200 to """{"candidates":[{"content":{"parts":[{"text":"[\"Thomas Angelo.\"]"}]}}]}"""
        val names = ScriptedHttp(name)
        val same = AiTranslator(AiProvider.GEMINI, "key", model, { it }, names, budget = RequestBudget(1000))
        assertEquals("Thomas Angelo.", same.translate("Thomas Angelo."))
        same.translate("Thomas Angelo.")
        assertEquals(1, names.count)
    }

    /**
     * Model dizide cümleyi boş bırakırsa (#296) cümle yerel çeviriyle denenir; yerel çeviri de boşsa cümle olduğu gibi
     * kalır. İki durumda da boş yanıt önbelleğe yazılmaz (Windows: EmptyItemIsRetriedLocallyAndNotCached).
     */
    @Test
    fun emptyItemIsRetriedLocallyAndNotCached() {
        val empty = 200 to """{"candidates":[{"content":{"parts":[{"text":"[\"\"]"}]}}]}"""
        val http = ScriptedHttp(empty)
        val asked = mutableListOf<String>()
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, { asked.add(it); "yerel: $it" }, http,
            budget = RequestBudget(1000))
        assertEquals("yerel: Doesn't 00k good.", translator.translate("Doesn't 00k good."))
        assertEquals(listOf("Doesn't 00k good."), asked)
        translator.translate("Doesn't 00k good.")
        assertEquals(2, http.count)

        val blankHttp = ScriptedHttp(empty)
        val blank = AiTranslator(AiProvider.GEMINI, "key", model, { "" }, blankHttp, budget = RequestBudget(1000))
        assertEquals("Doesn't 00k good.", blank.translate("Doesn't 00k good."))
        blank.translate("Doesn't 00k good.")
        assertEquals(2, blankHttp.count)
    }

    @Test
    fun perMinutePauseIsAtMostTwentySeconds() {
        val clock = Clock()
        val slow = 429 to perMinute.second.replace("\"7s\"", "\"45s\"")
        val http = ScriptedHttp(slow, ok)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, { "yerel: $it" }, http, clock = clock::read,
            budget = RequestBudget(15, clock::read))
        translator.translate("Run!")
        clock.now += SentenceTranslator.RATE_LIMIT_PAUSE_MS
        assertEquals("Koş!", translator.translate("Run!"))
    }

    @Test
    fun spentBudgetSendsNoRequest() {
        val clock = Clock()
        val http = ScriptedHttp(ok)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, { "yerel: $it" }, http, clock = clock::read,
            budget = RequestBudget(1, clock::read))
        assertEquals("Koş!", translator.translate("Run!"))
        assertEquals("yerel: Go!", translator.translate("Go!"))
        assertEquals(1, http.count)
        assertNull(translator.lastError)
        clock.now += RequestBudget.WINDOW_MS
        translator.translate("Stop!")
        assertEquals(2, http.count)
    }

    @Test
    fun cachedSentencesSurviveServicePauseWithoutLocalWork() {
        for (failure in listOf("server", "timeout", "invalid-reply", "daily-quota", "minute-quota")) {
            val clock = Clock()
            var requests = 0
            val http = object : Http {
                override fun send(method: String, url: String, headers: Map<String, String>, body: String?, timeoutMs: Int): Pair<Int, String> {
                    requests++
                    return when (failure) {
                        "timeout" -> throw java.net.SocketTimeoutException("timeout")
                        "invalid-reply" -> 200 to "{}"
                        "daily-quota" -> perDay
                        "minute-quota" -> perMinute
                        else -> 503 to "{}"
                    }
                }
            }
            val cache = TranslationCache()
            cache.store("Run!", "Koş!")
            cache.store("Hide!", "Saklan!")
            val calls = mutableListOf<String>()
            val translator = AiTranslator(AiProvider.GEMINI, "key", model,
                { calls.add(it); "yerel: $it" }, http, cache, clock = clock::read, budget = RequestBudget(15, clock::read))
            assertEquals("yerel: Wait!", translator.translate("Wait!"))
            val error = translator.lastError
            assertEquals(failure, "KRATOS: Koş! Saklan!", translator.translate("KRATOS: Run! Hide!"))
            assertEquals(failure, 1, requests)
            assertEquals(failure, listOf("Wait!"), calls)
            assertEquals(failure, error, translator.lastError)
            // Eksik parçada hata sonrası yerel yol ve HTTP beklemesi korunur.
            assertEquals("yerel: Run! Jump!", translator.translate("Run! Jump!"))
            assertEquals(listOf("Wait!", "Run! Jump!"), calls)
            assertEquals(1, requests)
            assertNull(cache.get("Run! Jump!"))
        }
    }

    /** Günlük sınır uyarıyla gösterilir ve hizmet Pasifik gece yarısına kadar denenmez (CS-5KWE5M; eskiden bir dakika). */
    @Test
    fun dailyLimitIsShownAndPausesUntilPacificMidnight() {
        val clock = Clock()
        val http = ScriptedHttp(perDay, ok)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, { "yerel: $it" }, http, clock = clock::read,
            budget = RequestBudget(15, clock::read))
        assertEquals("yerel: Run!", translator.translate("Run!"))
        assertEquals(OnlineKeyState.QUOTA_EXCEEDED, translator.lastError)
        clock.now += SentenceTranslator.RETRY_AFTER_MS
        translator.translate("Go!")
        assertEquals(1, http.count)
        clock.now = QuotaHold.nextPacificMidnight(clock.now) + QuotaHold.RESET_MARGIN_MS
        translator.translate("Run!")
        assertEquals(2, http.count)
    }

    @Test
    fun modelLimitComesFromTheCatalog() {
        val limited = AiModel("gemini-rpm-test", "Hızlı", requestsPerMinute = 3)
        assertEquals(3, RequestBudget.shared(AiProvider.GEMINI, limited)?.perMinute)
        assertNull(RequestBudget.shared(AiProvider.GEMINI, model))
    }

    // --- Yerel çeviri yokken (Windows: AiTranslatorTests, DeepLTranslatorTests; Mac/iPhone: AITranslationTests) ---

    private fun failsWithoutLocal(block: () -> Unit) {
        try { block(); throw AssertionError("yerel çeviri yokken hata beklenirdi") } catch (_: java.io.IOException) {}
    }

    /**
     * Dakikalık hak uygulamanın temkinli tahminidir. Yerel çeviri yokken hak bitince satır denenmeden düşüyordu; ara
     * sahnede satırların yarısı hiç çevrilmiyordu. İstek yine gönderilmeli.
     */
    @Test
    fun overBudgetWithoutLocalStillSendsRequest() {
        val clock = Clock()
        val http = ScriptedHttp(ok)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, null, http, clock = clock::read,
            budget = RequestBudget(1, clock::read))
        assertEquals("Koş!", translator.translate("Run!"))
        assertEquals("Koş!", translator.translate("Go!"))
        assertEquals(2, http.count)
    }

    /** Yerel çeviri hata verirse de (motor açılamadı) hak bitince istek gönderilir. */
    @Test
    fun overBudgetWithFailingLocalStillSendsRequest() {
        val clock = Clock()
        val http = ScriptedHttp(ok)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, { throw IllegalStateException("model yok") }, http,
            clock = clock::read, budget = RequestBudget(1, clock::read))
        assertEquals("Koş!", translator.translate("Run!"))
        assertEquals("Koş!", translator.translate("Go!"))
        assertEquals(2, http.count)
    }

    /** Hata sonrası bir dakikalık beklemede yerel çeviri yoksa hizmet yine denenir; satır düşmez. */
    @Test
    fun errorPauseWithoutLocalStillTriesService() {
        val clock = Clock()
        val http = ScriptedHttp(503 to "{}", ok)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, null, http, clock = clock::read,
            budget = RequestBudget(1000, clock::read))
        failsWithoutLocal { translator.translate("Run!") }
        assertEquals("Koş!", translator.translate("Go!"))
        assertEquals(2, http.count)
    }

    /** Hizmetin dakikalık 429'undan sonraki kısa bekleme yerel çeviri olmasa da korunur. */
    @Test
    fun perMinutePauseHoldsWithoutLocal() {
        val clock = Clock()
        val http = ScriptedHttp(perMinute, ok)
        val translator = AiTranslator(AiProvider.GEMINI, "key", model, null, http, clock = clock::read,
            budget = RequestBudget(1000, clock::read))
        failsWithoutLocal { translator.translate("Run!") }
        failsWithoutLocal { translator.translate("Go!") }
        assertEquals(1, http.count)
    }

    private val deepLOk = 200 to """{"translations":[{"text":"Koş!"}]}"""

    /** DeepL'de de hata sonrası beklemede yerel çeviri yoksa DeepL yine denenir. */
    @Test
    fun deepLErrorPauseWithoutLocalStillTriesDeepL() {
        val http = ScriptedHttp(503 to "{}", deepLOk)
        val translator = DeepLTranslator("abc:fx", null, http)
        failsWithoutLocal { translator.translate("Run!") }
        assertEquals("Koş!", translator.translate("Go!"))
        assertEquals(2, http.count)
    }

    /** DeepL 429 (çok sık istek) sonrası bekleme yerel çeviri olmasa da korunur. */
    @Test
    fun deepLTooManyRequestsPauseHoldsWithoutLocal() {
        val http = ScriptedHttp(429 to "{}", deepLOk)
        val translator = DeepLTranslator("abc:fx", null, http)
        failsWithoutLocal { translator.translate("Run!") }
        failsWithoutLocal { translator.translate("Go!") }
        assertEquals(1, http.count)
    }

    /**
     * #1461: sınır, kota ya da red yanıtında HTTP kodu ve hata gövdesinin özeti (status, reason, quotaId, ileti) en çok
     * 200 karakter; anahtar hiçbir biçimde yazılmaz (Mac/iPhone AITranslationTests, Windows AiTranslatorTests ile aynı).
     */
    @Test
    fun errorSummaryShowsStatusAndQuotaWithoutKey() {
        val day = """{"error":{"code":429,"message":"You exceeded your current quota.","status":"RESOURCE_EXHAUSTED","details":[
            {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[
                {"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","quotaValue":"20"}]}]}}"""
        assertEquals("HTTP 429 RESOURCE_EXHAUSTED quota=GenerateRequestsPerDayPerProjectPerModel-FreeTier: You exceeded your current quota.",
            AiRequest.errorSummary(429, day, "AIzaSyTestKey1234567890abcdef"))
        val key = "AIzaSyTestKey1234567890abcdef"
        val invalid = """{"error":{"code":400,"message":"API key not valid: $key AIzaSyOtherKey1234567890abcd","status":"INVALID_ARGUMENT",
            "details":[{"@type":"type.googleapis.com/google.rpc.ErrorInfo","reason":"API_KEY_INVALID"}]}}"""
        val summary = AiRequest.errorSummary(400, invalid, key)
        assertEquals("HTTP 400 INVALID_ARGUMENT reason=API_KEY_INVALID: API key not valid: *** ***", summary)
        assertEquals("HTTP 403", AiRequest.errorSummary(403, "", key))
        assertEquals("HTTP 502: <html> bad gateway </html>", AiRequest.errorSummary(502, "<html>\n bad gateway\n</html>", key))
        val long = AiRequest.errorSummary(429, """{"error":{"status":"RESOURCE_EXHAUSTED","message":"${"x".repeat(500)}"}}""", key)
        assertEquals(AiRequest.ERROR_SUMMARY_LENGTH, long.length)
        assertTrue(long.endsWith("…"))
    }

    /** #1461: Gemini'nin günlük sınır yanıtı uyarıyla birlikte günlüğe de yazılır; dakikalık sınır da yazılır. */
    @Test
    fun limitResponseIsLogged() {
        val lines = mutableListOf<String>()
        SentenceTranslator.responseLog = { lines.add(it) }
        try {
            val key = "AIzaSyTestKey1234567890abcdef"
            val translator = AiTranslator(AiProvider.GEMINI, key, model, { "yerel: $it" }, ScriptedHttp(perDay), budget = RequestBudget(1000))
            assertEquals("yerel: Run!", translator.translate("Run!"))
            assertEquals(OnlineKeyState.QUOTA_EXCEEDED, translator.lastError)
            assertEquals("çeviri: gemini hizmet yanıtı: HTTP 429 quota=GenerateRequestsPerDayPerProjectPerModel-FreeTier", lines.first())
            // Günlük kota: Pasifik gece yarısına kadar yedek motor (CS-5KWE5M).
            assertEquals(2, lines.size)
            assertTrue(lines[1], lines[1].startsWith("çeviri: gemini günlük kota doldu, yedek motor kullanılıyor (yeniden deneme "))
            assertFalse(lines.any { key in it })
        } finally {
            SentenceTranslator.responseLog = null
        }
    }

    @Test
    fun translationLogKeepsItsTail() {
        val file = java.io.File.createTempFile("ceviri", ".log")
        try {
            TranslationLog.file = file
            TranslationLog.reset()
            // Her satır bir dakikadan uzun arayla (yinelenen satır birleştirmesi devreye girmez).
            val start = 1_700_000_000_000L
            repeat(6000) { TranslationLog.write("satır $it ${"x".repeat(120)}", java.util.Date(start + it * 61_000L)) }
            assertTrue(file.length() <= TranslationLog.MAX_BYTES + 400)
            val text = file.readText()
            assertTrue(text.length < 6000 * 120)
            assertTrue(text.trimEnd().endsWith("satır 5999 ${"x".repeat(120)}"))
            assertTrue(text.startsWith("["))
        } finally {
            TranslationLog.file = null
            file.delete()
        }
    }

    @Test
    fun repeatedLinesAreCollapsed() {
        val collapser = RepeatCollapser()
        assertEquals(listOf("PS5 oturumu: kopma nedeni NETWORK; (ağ 1/10): 2 sn sonra"),
            collapser.accept("PS5 oturumu: kopma nedeni NETWORK; (ağ 1/10): 2 sn sonra", 0))
        // Sayıları dışında aynı satır pencere içinde: yazılmaz, sayılır.
        assertEquals(emptyList<String>(), collapser.accept("PS5 oturumu: kopma nedeni NETWORK; (ağ 2/10): 4 sn sonra", 5_000))
        assertEquals(emptyList<String>(), collapser.accept("PS5 oturumu: kopma nedeni NETWORK; (ağ 3/10): 8 sn sonra", 9_000))
        // Başka satır: önce özet, sonra satır.
        assertEquals(listOf(
            "(üstteki satır 60 sn içinde 2 kez daha yinelendi; sonuncusu: PS5 oturumu: kopma nedeni NETWORK; (ağ 3/10): 8 sn sonra)",
            "PS5 geri geldi",
        ), collapser.accept("PS5 geri geldi", 20_000))
        assertNull(collapser.pending())
        // Pencere dolunca aynı satır yeniden yazılır.
        assertEquals(emptyList<String>(), collapser.accept("PS5 geri geldi", 30_000))
        assertEquals(listOf("(üstteki satır 60 sn içinde 1 kez daha yinelendi)", "PS5 geri geldi"),
            collapser.accept("PS5 geri geldi", 81_000))
    }

    @Test
    fun noteWritesTimestampedLinesAndFlushesRepeats() {
        val file = java.io.File.createTempFile("ceviri", ".log")
        try {
            TranslationLog.file = file
            TranslationLog.reset()
            val start = 1_700_000_000_000L
            TranslationLog.note("ısı: ısı normal", java.util.Date(start))
            repeat(50) { TranslationLog.note("TV bağlandı: 192.168.1.3, bağlı TV 1", java.util.Date(start + 1000 + it)) }
            TranslationLog.flush(java.util.Date(start + 2000))
            val lines = file.readLines()
            assertEquals(3, lines.size)
            assertTrue(lines[0].matches(Regex("""\[\d{4}-\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}] ısı: ısı normal""")))
            assertTrue(lines[1].endsWith("] TV bağlandı: 192.168.1.3, bağlı TV 1"))
            assertTrue(lines[2].endsWith("] (üstteki satır 60 sn içinde 49 kez daha yinelendi)"))
        } finally {
            TranslationLog.file = null
            file.delete()
        }
    }
}
