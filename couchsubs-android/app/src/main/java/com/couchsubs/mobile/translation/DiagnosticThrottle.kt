// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.translation

/**
 * Telefon ve ekran yazısı tanı satırlarının kalıcı günlüğe ([TranslationLog], ceviri.log) giden seyreltilmiş kopyası (#1654,
 * CS-X8XTQS). Bu satırlar Android'de yalnız logcat'e gidiyordu; logcat'in halka tamponu yalnız "Günlüğü gönder" anını
 * kapsadığından olay geçtikten sonra gönderilen günlükte telefon bulundu/kayboldu, telefon düzeni, liste kartı/avatar,
 * otomatik ekran yazısı ve harita düzeni satırlarından iz kalmıyordu. Mac/iPhone ve Windows'ta aynı satırlar altyazi.log'a
 * gider; bu sınıf Android'de dosyanın şişmemesi için onları seyreltir:
 * - aynı satır (sayıları dışında, ilk [KEY_LENGTH] karakteri) en çok [REPEAT_MS]'de bir,
 * - dakikada en çok [PER_MINUTE] satır; aşan satırlar sayılır ve sonraki yazılan satırın sonunda bildirilir. Telefon,
 *   otomatik ekran yazısı ve ekran menüsü satırları ([PRIORITY]) bu sınıra takılmaz (ek alan satırları çoğalınca telefonun
 *   açılıp kapandığı kaybolmasın); onlar da yalnız [REPEAT_MS] kuralıyla seyreltilir,
 * - satır en çok [MAX_LENGTH] karakter.
 * Saat ms (çağıran verir); iş parçacığı güvenli.
 */
class DiagnosticThrottle {
    private val seen = HashMap<String, Long>()
    private var windowStart: Long? = null
    private var written = 0
    private var suppressed = 0

    /** Kalıcı günlüğe yazılacak satır; yakın zamanda benzeri yazıldıysa ya da dakikalık sınır dolduysa null. */
    @Synchronized
    fun accept(line: String, nowMs: Long): String? {
        val key = keyOf(line)
        seen[key]?.let { if (nowMs >= it && nowMs - it < REPEAT_MS) return null }
        if (PRIORITY.none { line.startsWith(it) } && !line.contains(CARD_TRACE)) {
            val start = windowStart
            if (start != null && nowMs >= start && nowMs - start < 60_000) {
                if (written >= PER_MINUTE) {
                    suppressed++
                    return null
                }
            } else {
                windowStart = nowMs
                written = 0
            }
            written++
        }
        seen[key] = nowMs
        if (seen.size > MEMORY) {
            seen.entries.removeAll { nowMs - it.value >= REPEAT_MS }
            if (seen.size > MEMORY) seen.clear()
        }
        val max = when {
            line.contains(CARD_TRACE) -> CARD_TRACE_LENGTH
            PHONE_LINES.any { line.startsWith(it) } -> PHONE_LENGTH
            else -> MAX_LENGTH
        }
        var out = if (line.length > max) line.take(max) + "…" else line
        if (suppressed > 0) {
            out += " (+$suppressed tanı satırı sınır yüzünden yazılmadı)"
            suppressed = 0
        }
        return out
    }

    companion object {
        const val REPEAT_MS = 15_000L
        const val PER_MINUTE = 20
        const val MAX_LENGTH = 300
        const val KEY_LENGTH = 48
        /**
         * Harita kartının tanı satırı (#1717, "ek alan …: kart izi …"): satırların ve blokların kutuları sığsın diye daha
         * uzun olabilir; dakikalık sınıra takılmaz (kartın kendi seyreltmesi var, RegionWatcher.CARD_TRACE_MS).
         */
        const val CARD_TRACE = ": kart izi \""
        const val CARD_TRACE_LENGTH = 1200
        /**
         * Telefonun okunan satırları ve gönderilen düzeni en alttaki grubun tam metnini taşır (X @ErgencMehdi, CS-Q4QVHN):
         * 300 karakterde kesilmesin.
         */
        val PHONE_LINES = listOf("telefon satırları:", "telefon düzeni (")
        const val PHONE_LENGTH = 900
        private const val MEMORY = 256
        private val digits = Regex("""\d+""")
        /** Dakikalık sınıra takılmayan satırların başı. */
        val PRIORITY = listOf("telefon", "otomatik ekran yazısı", "ekran menüsü", "düşen satır [PhoneTrace]")

        /** Benzer satırların ortak anahtarı: sayılar "#", ilk [KEY_LENGTH] karakter. */
        fun keyOf(line: String): String = digits.replace(line, "#").take(KEY_LENGTH)
    }
}
