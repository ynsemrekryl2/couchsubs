// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap

/**
 * Yapay zekâ hizmetinin "kota doldu" (QUOTA_EXCEEDED) beklemesi; anahtar ve hizmet başına uygulama genelinde ortak
 * (altyazı, ek alan ve ekran çevirisi ayrı çevirmenler kurar; biri kotayı öğrenince ötekiler de denemez). Windows:
 * CouchSubs.Translation/QuotaHold.cs, Mac/iPhone: CouchSubsCore/QuotaHold.swift ile aynı.
 *
 * CS-5KWE5M: Gemini'nin ücretsiz günlük kotası dolunca uygulama hizmeti dakikada bir yeniden deniyordu (2,5 saatte 53
 * kez 429); her denemede o satır 429 yanıtını bekleyip ancak sonra yedek motora düşüyordu ("çeviriler bir cümle geriden
 * geliyor"). Şimdi:
 * - Hata gövdesi günlük kotayı söylüyorsa (Gemini QuotaFailure quotaId "…PerDay…", ör.
 *   "GenerateRequestsPerDayPerProjectPerModel-FreeTier") hizmet bir sonraki Pasifik gece yarısına kadar (Google'ın
 *   günlük kotayı sıfırladığı an; Türkiye'de 10:00/11:00) + [RESET_MARGIN_MS] denenmez.
 * - Gövde türü söylemiyorsa (CS-5KWE5M'deki gibi yalnız "Resource has been exhausted (e.g. check quota)") kota türü
 *   bilinmez: bekleme her ardışık kota hatasında ikiye katlanır, 1 dakikadan [MAX_PAUSE_MS]'e (15 dk) kadar. Aynı
 *   günlükte arada bir başarılı yanıt da var; türü bilinmeyen 429'u bütün güne yaymak gereksiz yere Gemini'den vazgeçmek
 *   olurdu. 15 dk'lık tavanla 2,5 saatte en çok ~13 deneme kalır.
 * - Hizmet bir kez başarılı yanıt verince bekleme ve sayaç sıfırlanır.
 * Dakikalık sınır (quotaId "…PerMinute…") buraya gelmez: o [AiRateLimit] ile kısa bekler.
 */
class QuotaHold {
    private var until = 0L
    private var streak = 0

    /** Beklemenin bittiği an (ms); bekleme yoksa 0. */
    @Synchronized fun until(): Long = until

    /** Ardışık kota hatası sayısı (başarılı yanıtta sıfırlanır). */
    @Synchronized fun streak(): Int = streak

    /** Kota hatası: beklemenin bittiği an (ms) döner. [daily]: hata gövdesi günlük kotayı söylüyor. */
    @Synchronized fun noteQuota(daily: Boolean, nowMs: Long): Long {
        streak++
        until = if (daily) nextPacificMidnight(nowMs) + RESET_MARGIN_MS else nowMs + pauseFor(streak)
        return until
    }

    /** Hizmet çevirdi: bekleme ve sayaç sıfırlanır. */
    @Synchronized fun noteSuccess() {
        streak = 0
        until = 0
    }

    companion object {
        /** Türü bilinmeyen ilk kota hatasından sonraki bekleme (eski davranış: bir dakika). */
        const val FIRST_PAUSE_MS = 60_000L
        /** Türü bilinmeyen kota hatasında en uzun bekleme. */
        const val MAX_PAUSE_MS = 15 * 60_000L
        /** Pasifik gece yarısından sonra saat farkı ve sıfırlama gecikmesi için pay. */
        const val RESET_MARGIN_MS = 2 * 60_000L

        val PACIFIC: ZoneId = ZoneId.of("America/Los_Angeles")

        /** [streak]. ardışık kota hatasından sonraki bekleme: 1, 2, 4, 8, 15, 15… dk. */
        fun pauseFor(streak: Int): Long {
            var pause = FIRST_PAUSE_MS
            repeat(maxOf(0, minOf(streak, 8) - 1)) { pause *= 2 }
            return minOf(pause, MAX_PAUSE_MS)
        }

        /** [nowMs]'den sonraki ilk Pasifik gece yarısı (yaz/kış saati dahil). */
        fun nextPacificMidnight(nowMs: Long): Long =
            Instant.ofEpochMilli(nowMs).atZone(PACIFIC).toLocalDate().plusDays(1).atStartOfDay(PACIFIC).toInstant().toEpochMilli()

        /** Günlük satırındaki saat (cihazın saat diliminde "HH:mm"). */
        fun clockText(ms: Long, zone: TimeZone = TimeZone.getDefault()): String =
            SimpleDateFormat("HH:mm", Locale.US).apply { timeZone = zone }.format(Date(ms))

        /** Günlük satırı (Windows ve Mac/iPhone ile aynı metin). */
        fun logLine(name: String, daily: Boolean, streak: Int, until: Long, zone: TimeZone = TimeZone.getDefault()): String {
            val kind = if (daily) "günlük kota doldu" else if (streak > 1) "kota doldu ($streak. kez üst üste)" else "kota doldu"
            return "çeviri: $name $kind, yedek motor kullanılıyor (yeniden deneme ${clockText(until, zone)})"
        }

        private val registry = ConcurrentHashMap<String, QuotaHold>()

        /** Hizmet ve anahtar için ortak bekleme; anahtar registry'de açık tutulmaz. */
        fun shared(provider: AiProvider, apiKey: String): QuotaHold {
            val keyHash = MessageDigest.getInstance("SHA-256")
                .digest(apiKey.trim().toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            return registry.getOrPut("${provider.id}:$keyHash") { QuotaHold() }
        }
    }
}

/**
 * Satır başına motor yanıt süreleri (CS-5KWE5M: "bir cümle geriden geliyor" günlükte ölçülebilsin). Mac/iPhone ve
 * Windows'ta her satır "çeviri:<motor> N ms" olarak altyazi.log'a gider; Android'in kalıcı ceviri.log'u şişmesin diye
 * süreler [WINDOW_MS]'lik pencerelerde toplanır ve pencere dolunca tek satır yazılır:
 * "motor yanıt süreleri (30 sn): gemini 4× ort 812 en çok 1540 ms; gemini hata 1× ort 230 en çok 230 ms; ücretsiz yedek 2× …".
 * İş parçacığı güvenli.
 */
class EngineTimes(private val windowMs: Long = WINDOW_MS) {
    private class Tally(var count: Int = 0, var total: Long = 0, var max: Long = 0)

    private val tallies = LinkedHashMap<String, Tally>()
    private var start: Long? = null

    /** Bir yanıt süresi; pencere dolduysa yazılacak özet satırı döner (içinde bu süre de vardır). */
    @Synchronized
    fun record(name: String, ms: Long, nowMs: Long): String? {
        val begun = start ?: nowMs.also { start = it }
        val tally = tallies.getOrPut(name) { Tally() }
        tally.count++
        tally.total += maxOf(0, ms)
        tally.max = maxOf(tally.max, ms)
        if (nowMs - begun < windowMs) return null
        val seconds = (nowMs - begun) / 1000
        val line = "motor yanıt süreleri ($seconds sn): " + tallies.entries.joinToString("; ") { (key, t) ->
            "$key ${t.count}× ort ${t.total / t.count} en çok ${t.max} ms"
        }
        tallies.clear()
        start = null
        return line
    }

    companion object {
        const val WINDOW_MS = 30_000L
    }
}
