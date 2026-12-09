// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv

import android.content.Context
import com.couchsubs.mobile.Services
import com.couchsubs.mobile.core.SubtitleServer
import com.couchsubs.mobile.tv.android.AndroidTvInstaller

/**
 * Android TV'nin adresi değişince altyazı akışına bağlanan TV uygulamasından yeni adresi öğrenme (#1757; Mac/iPhone
 * `AndroidTVFollow`, Windows `AndroidTvFollow` ile aynı kural).
 *
 * CS-SZ4Q7R: modem Android TV'ye yeni adres verdi (.100 → .101), eski adresi PS5 aldı. Telefon kayıtlı .100'e ADB (5555)
 * ile bağlanmaya çalışıyor, bağlantı reddediliyordu; reddetme "adreste bir cihaz var" sayıldığı için TV ağda hiç
 * aranmıyordu ([TvReach.responds]). TV uygulaması yeni adresten altyazı akışına bağlansa da "başka TV" sayılıyor, kayıt
 * güncellenmiyordu. LG ve Samsung'da yeniden bulma vardı (#1540), Android TV'de yoktu.
 *
 * Kural: kayıtlı TV Android TV iken başka adresten TV uygulaması bağlanırsa ve kayıtlı adreste ADB bağlantı kabul
 * etmiyorsa, bağlanan adresteki cihaz Android TV olarak tanınırsa (Cast cihaz tanımı ya da açık ADB) kayıt o adrese
 * taşınır. Kimlik (Cast UUID) iki tarafta da biliniyorsa eşleşmesi gerekir; bilinmiyorsa ağda (kayıtlı adres dışında)
 * başka Android TV olmamalıdır. Son dakikalarda kayıtsız iki farklı adresten TV uygulaması bağlandıysa (iki Android TV)
 * değiştirilmez.
 */
object AndroidTvFollow {
    /** ADB'nin ağ üzerinden hata ayıklama kapısı. */
    const val ADB_PORT = 5555

    /** Kayıtsız adreslerden gelen bağlantıların hatırlandığı süre (iki farklı TV varsa taşınmaz). */
    const val RECENT_WINDOW_MS = 600_000L

    /** Aynı adres için en çok bu sıklıkla bakılır (TV uygulaması kopup bağlandıkça ağ yoklanmasın). */
    const val CHECK_INTERVAL_MS = 60_000L

    /** "Android TV yeni adreste: eski → yeni (UUID ile)". */
    fun movedLine(old: String, new: String, how: TvIdentity.Match) = "Android TV yeni adreste: $old → $new (${how.text})"

    /**
     * Ağa çıkmadan önceki ön koşul: kayıtlı TV Android TV, bağlanan adres kayıtlı adres değil ve son dakikalarda kayıtsız
     * başka bir adresten TV uygulaması bağlanmamış.
     */
    fun worthChecking(saved: FoundTv?, reporter: String, recentOthers: Set<String>): Boolean {
        val from = reporter.trim()
        if (saved == null || saved.brand != TvBrand.ANDROID_TV || saved.host.isBlank() || from.isEmpty()) return false
        if (SubtitleServer.isFromSavedTv(from, saved.host)) return false
        return (recentOthers - from).isEmpty()
    }

    /**
     * Bağlanan adresteki cihaz kayıtlı Android TV mi. [reporterTv]: o adresin tanınması (Android TV değilse null ya da başka
     * marka). [found]: ağdaki TV'ler (kimlikle karar verilemezse gerekir; null: aranmadı). Taşınacak kayıt (kayıttaki ad
     * korunur, kimlik tamamlanır) ve nasıl tanındığı; emin olunamazsa null.
     */
    fun verdict(saved: FoundTv, reporter: String, reporterTv: FoundTv?, found: List<FoundTv>?): Pair<FoundTv, TvIdentity.Match>? {
        if (reporterTv == null || reporterTv.brand != TvBrand.ANDROID_TV || reporterTv.host != reporter) return null
        val moved = TvIdentity.identified(saved.copy(host = reporter), reporterTv)
        TvIdentity.sameDevice(saved, reporterTv)?.let { same ->
            if (!same) return null
            val byUuid = TvIdentity.normalizedUuid(saved.uuid) != null && TvIdentity.normalizedUuid(reporterTv.uuid) != null
            return moved to if (byUuid) TvIdentity.Match.UUID else TvIdentity.Match.MAC
        }
        // Kimlikle karar verilemiyor: ağda başka Android TV varsa hangisi olduğu bilinemez. Kayıtlı adres sayılmaz: orada ADB
        // kapalı ve adresi başka bir cihaz almış olabilir (CS-SZ4Q7R'de PS5; DIAL yanıtı veren cihaz Android TV görünür).
        found ?: return null
        if (found.any { it.brand == TvBrand.ANDROID_TV && it.host != reporter && it.host != saved.host }) return null
        return moved to TvIdentity.Match.ONLY_ONE
    }

    /** Ağ adımları (bloklar): kayıtlı adreste ADB açıksa bir şey yapılmaz; bağlanan adres tanınır, kimlik yetmezse ağ aranır. */
    fun find(saved: FoundTv, reporter: String, adbOpen: (String) -> Boolean, identify: (String) -> FoundTv?,
             search: () -> List<FoundTv>): Pair<FoundTv, TvIdentity.Match>? {
        if (adbOpen(saved.host)) return null
        val known = identify(reporter)
        // Tanıma LG ya da Samsung dediyse Android TV değildir.
        if (known != null && known.brand != TvBrand.ANDROID_TV) return null
        val reporterTv = known ?: if (adbOpen(reporter)) FoundTv("Android TV", reporter, TvBrand.ANDROID_TV) else null
        reporterTv ?: return null
        if (TvIdentity.hasIdentity(saved) && TvIdentity.hasIdentity(reporterTv)) return verdict(saved, reporter, reporterTv, null)
        return verdict(saved, reporter, reporterTv, search())
    }

    /** Kayıtsız adreslerden gelen bağlantıların ve son bakışların izi. */
    class Tracker {
        private val seen = mutableMapOf<String, Long>()
        private val checked = mutableMapOf<String, Long>()

        /** Kayıtsız adresten bağlantı geldi; son [RECENT_WINDOW_MS] içindeki kayıtsız adresler döner. */
        @Synchronized fun note(reporter: String, now: Long): Set<String> {
            seen[reporter] = now
            seen.entries.removeAll { now - it.value >= RECENT_WINDOW_MS }
            return seen.keys.toSet()
        }

        /** Bu adrese şimdi bakılmalı mı (en çok [CHECK_INTERVAL_MS]'de bir). */
        @Synchronized fun due(reporter: String, now: Long): Boolean {
            val last = checked[reporter]
            if (last != null && now - last < CHECK_INTERVAL_MS) return false
            checked[reporter] = now
            return true
        }
    }

    private val tracker = Tracker()

    /** Testlerde ağa çıkılmaz. */
    @Volatile var adbOpen: (String) -> Boolean = { host -> AndroidTvInstaller.isReachable(host, ADB_PORT, 1_500) }
    @Volatile var identify: (String) -> FoundTv? = { host -> runCatching { PairedTv.identify(host) }.getOrNull() }
    @Volatile var search: () -> List<FoundTv> = { runCatching { TvDiscovery.search() }.getOrDefault(emptyList()) }

    /**
     * TV uygulaması kayıtlı TV'nin adresi dışından bağlandı ([TvAppUpdate.reported]): ön koşul tutarsa arka planda bakılır,
     * aynı Android TV ise kayıt taşınır ve sürüm bildirimi kayıtlı TV'ninki olarak yeniden işlenir.
     */
    fun reportedFromOther(context: Context, host: String, version: String) {
        val now = System.currentTimeMillis()
        val others = tracker.note(host.trim(), now)
        if (!worthChecking(TvRelocation.savedTv(), host, others) || !tracker.due(host.trim(), now)) return
        Thread({
            runCatching {
                if (follow(context, host.trim())) TvAppUpdate.reported(context, version, host)
            }
        }, "CouchSubsAndroidTvFollow").apply { isDaemon = true }.start()
    }

    /** Bloklar. Kayıt taşındıysa true. */
    internal fun follow(context: Context, reporter: String): Boolean {
        val saved = TvRelocation.savedTv() ?: return false
        val (moved, how) = find(saved, reporter, adbOpen, identify, search) ?: return false
        // Arada kayıt değiştiyse (eşleşme kaldırıldı, başka TV seçildi) eski kayıt için taşınmaz.
        if (Services.settings.installedTv?.host != saved.host) return false
        TvRelocation.moveTo(moved, TvRelocation.log(context), line = movedLine(saved.host, moved.host, how))
        return true
    }
}
