// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.tv

import com.couchsubs.mobile.R
import com.couchsubs.mobile.tv.android.AndroidInstallError
import com.couchsubs.mobile.tv.android.AndroidInstallException

/**
 * Çeviri başlayınca TV uygulamasını kendiliğinden açma neden olmadı (son deneme). Ana ekranda TV uygulaması bağlı değilken
 * tek satırla söylenir. Windows (TvOpenProblem) ve Mac/iPhone'daki (TVOpenProblem) ile aynı. Eskiden açma sessizce
 * başarısız oluyordu: kullanıcı TV'de CouchSubs'ı kendisinin açması gerektiğini bilmiyordu ("ilk başta olmadı, sonra oldu;
 * TV'den de uygulamayı açmak lazımmış", 21 Kas).
 */
enum class TvOpenProblem {
    /** LG/Samsung: TV yanıt vermedi (kapalı, başka ağda ya da açmayı reddetti). */
    UNREACHABLE,
    /** LG/Samsung: bu telefonun TV'den aldığı izin (anahtar) yok; TV'ye yeniden bağlanılmalı. */
    NOT_PAIRED,
    /** Android TV: ADB portuna ulaşılamadı (TV kapalı ya da ağ üzerinden hata ayıklama kapalı). */
    DEBUG_OFF,
    /** Android TV: TV bu telefonun hata ayıklama iznini onaylamamış (ADB eşleşmesi yok). */
    DEBUG_NOT_APPROVED,
    /** Samsung: açma komutu gitti ama TV uygulaması [TvSessionLauncher.SAMSUNG_OPEN_CHECK_MS] içinde bağlanmadı (TV komutu yok saydı). */
    NOT_OPENED,
    /**
     * Samsung: TV, CouchSubs'ın kurulu olduğunu doğrulamadı (listede yok ya da liste 3 sn'de gelmedi); açma komutu
     * gönderilmedi. Kurulu olmayan uygulamaya DEEP_LINK Smart Hub'ı mağazaya yollar, TV "Samsung sunucusuna bağlanılamıyor
     * (AS400)" der (Samsung 7 Series 2018, 21 Kas).
     */
    NOT_INSTALLED;

    companion object {
        /**
         * Bildirilen sorun, ekranda gösterilecek olana çevrilir: LG/Samsung'da kayıtlı anahtar yokken yanıt vermeyen TV "izin
         * yok" sayılır (TV'nin izin sorusu yanıtlanmamış).
         */
        fun shown(reported: TvOpenProblem?, brand: TvBrand, hasKey: Boolean): TvOpenProblem? =
            if (reported == UNREACHABLE && brand != TvBrand.ANDROID_TV && !hasKey) NOT_PAIRED else reported

        /** Android TV'de açılamamanın nedeni: TV hata ayıklama iznini onaylamadıysa ayrı, gerisi "ulaşılamıyor". */
        fun ofAndroidTv(error: Throwable): TvOpenProblem =
            when ((error as? AndroidInstallException)?.error) {
                AndroidInstallError.NOT_APPROVED, AndroidInstallError.NOT_PAIRED -> DEBUG_NOT_APPROVED
                else -> DEBUG_OFF
            }

        /** TV markasına göre tek cümle: CouchSubs TV'de nerede bulunur. */
        fun openOnTv(brand: TvBrand): Int =
            if (brand == TvBrand.ANDROID_TV) R.string.tv_open_on_tv_android else R.string.tv_open_on_tv_app_list

        /** Otomatik açmanın neden olmadığı (bilinmiyorsa null). */
        fun reason(problem: TvOpenProblem?): Int? = when (problem) {
            null -> null
            UNREACHABLE -> R.string.tv_open_unreachable
            NOT_PAIRED -> R.string.tv_open_not_paired
            DEBUG_OFF -> R.string.tv_open_debug_off
            DEBUG_NOT_APPROVED -> R.string.tv_open_debug_not_approved
            NOT_OPENED -> R.string.tv_open_not_opened
            NOT_INSTALLED -> R.string.tv_open_not_installed
        }
    }
}

/**
 * "Otomatik açmayı dene": ana ekrandan istenir, çeviri hizmetindeki açma döngüleri (LG bekçisi, Samsung, Android TV) bir
 * sonraki turda beklemeden açar.
 */
object TvOpenRetry {
    private val requested = java.util.concurrent.atomic.AtomicBoolean(false)
    fun request() = requested.set(true)
    /** İstek varsa bir kez true döner. */
    fun take(): Boolean = requested.getAndSet(false)
    fun clear() = requested.set(false)

    /**
     * En çok [ms] bekler; "Otomatik açmayı dene" istenirse hemen döner (açma döngülerinin varsayılan beklemesi). İstek
     * yüzünden döndüyse true.
     */
    fun waitOrRetry(ms: Long, step: Long = 1_000L): Boolean {
        var left = ms
        while (left > 0) {
            if (take()) return true
            Thread.sleep(minOf(step, left))
            left -= step
        }
        return false
    }
}

/**
 * LG'de TV uygulaması kendiliğinden açılmadığında TV yanıt verdiği hâlde geliştirici modu kapısı (9922) kapalı mı (Mac/iPhone'daki
 * LGDevModeExpiry ve Windows'taki LgDevModeExpiry ile aynı).
 *
 * LG Developer Mode oturumu uzatılmazsa (yaklaşık 50 saat) kapanır ve geliştirici moduyla kurulan uygulamalar TV'den silinir.
 * #1725 (LG OLED55B7V-Z, Windows beta.123): TV ağda yanıt veriyordu ama 9922 kapalıydı; ana ekran yalnız genel "TV yanıt
 * vermedi"yi söylüyor, kullanıcı sorunu yeni sürümde sanıyordu. Artık ana ekran nedeni ve yapılacağı söyler, günlüğe satır düşer.
 */
object LgDevModeExpiry {
    /** TV adreste yanıt veriyor (kapı açık ya da reddediyor) ve geliştirici modu kapalıysa evet. */
    fun detect(tvResponds: Boolean, devModeOn: Boolean): Boolean = tvResponds && !devModeOn

    /** Yoklama (bloklar): önce geliştirici modu, kapalıysa TV'nin yanıt verip vermediği. */
    fun check(host: String, devModeOn: (String) -> Boolean = { com.couchsubs.mobile.tv.lg.LgInstaller.isDevModeOn(it) },
              responds: (String) -> Boolean = { TvReach.responds(it, TvBrand.LG) }): Boolean {
        if (host.isBlank()) return false
        if (devModeOn(host)) return false
        return detect(responds(host), devModeOn = false)
    }

    /** ceviri.log satırı. */
    fun logLine(host: String): String =
        "LG: TV uygulaması kendiliğinden açılmadı; TV $host adresinde yanıt veriyor ama geliştirici modu kapalı (9922/9991 kapalı): Developer Mode süresi dolmuş, TV uygulaması TV'den silinmiş olabilir"
}

/**
 * Samsung'da TV uygulaması kendiliğinden açılmadığında TV'deki Host PC IP ile bu telefonun şimdiki adresi farklı mı
 * (Mac/iPhone ve Windows'taki SamsungHostPcDrift ile aynı).
 *
 * Tizen 9.0'da uygulamayı açmanın çalışan yolu geliştirici bağlantısı (sdb `was_execute`): 8002'deki açma komutunu TV sessizce
 * yok sayıyor (#412). sdb'yi TV yalnız geliştirici modundaki Host PC IP'den kabul ediyor (#343). Telefonun adresi modemde
 * değişince (DHCP, rastgele Wi-Fi adresi) her açılışta sdb reddediliyor, ana ekranda yalnız "TV açma komutunu aldı ama
 * açmadı" görünüyordu; kullanıcılar her seferinde TV'de Host PC IP'yi elle değiştiriyordu (X, Samsung QN70F ve beta.122;
 * 3 kişi). Artık ana ekran nedeni iki adresle söyler ve kalıcı çözümü (modemde sabit IP) önerir.
 */
data class SamsungHostPcDrift(val device: String, val hostPcIp: String) {
    val logLine: String
        get() = "Samsung: TV uygulaması kendiliğinden açılmadı; TV'deki Host PC IP $hostPcIp, bu cihazın TV'ye giden adresi $device (sdb reddediliyor, adres değişmiş)"

    companion object {
        /** Geliştirici modu kapalı değilse ve Host PC IP bu telefonunkinden farklıysa sonuç döner; biri bilinmiyorsa null. */
        fun detect(info: com.couchsubs.mobile.tv.samsung.SamsungTvInfo?, device: String?): SamsungHostPcDrift? {
            if (info == null || info.developerMode == false) return null
            val ip = info.developerIp?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val mine = device?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return if (ip != mine) SamsungHostPcDrift(mine, ip) else null
        }
    }
}

/**
 * Android TV bekçisinin "şimdi açmayı dene" kararı (Mac/iPhone'daki AndroidTVOpenRule ve Windows'taki AndroidTvOpenRule ile
 * aynı kural).
 *
 * X'te bildirildi (Android TV 8, çeviri MacBook'tan, beta.74): "TV'den uygulamayı açtığımda çevirili ekran gelip hemen başka
 * bir ekrana geçiyor, HDMI seçemiyorum". Bekçi TV uygulaması bağlı görünmediği her an, 30 sn'de bir ve sınırsız `am start`
 * gönderiyordu; kullanıcı CouchSubs'ı kumandadan açınca katmanın bağlantısı kapanıp sayfanınki kurulana kadar geçen birkaç
 * saniye de buna yetiyordu. TV uygulaması (0.9.54 ve öncesi) parametreli açılışta kayıtlı katman tercihine dönüp ekranı
 * kapatıyordu. Artık: bu çeviride bir kez bağlanan uygulama bir daha açılmaz; hiç bağlanmadıysa en çok [maxOpens] kez,
 * aralarında en az [intervalMs]; "Otomatik açmayı dene" ([reset]) sıfırlar. Uygulama TV'de zaten çalışıyorsa `am start` hiç
 * gönderilmez (AndroidTvInstaller.ALREADY_RUNNING).
 *
 * X'te bildirildi (Android TV, beta.77): "izni sürekli yeniden istiyor". Kanıtlı (kod): sınır yalnız gerçekten gönderilen
 * `am start`'ları sayıyordu. TV bu cihazı "Her zaman izin ver" işaretlenmeden onayladıysa ya da hiç onaylamadıysa her deneme
 * "açılamadı" oluyor, uygulama TV'de çalışıp bağlı değilse "zaten açık" oluyor, ikisi de sayılmıyordu: bekçi çeviri boyunca
 * 30 sn'de bir yeni ADB bağlantısı açıyor, TV her seferinde "Hata ayıklamaya izin verilsin mi?" diye soruyordu. (ADB anahtarı
 * kalıcıdır; soru anahtar değiştiği için değil, onay kalıcı verilmediği için yineleniyordu.) Artık her ADB bağlantısı, sonucu
 * ne olursa olsun bir deneme sayılır: çeviri başına en çok [maxOpens] bağlantı.
 */
class AndroidTvOpenRule(private val maxOpens: Int = DEFAULT_MAX_OPENS, private val intervalMs: Long = DEFAULT_INTERVAL_MS) {
    companion object {
        const val DEFAULT_MAX_OPENS = 3
        const val DEFAULT_INTERVAL_MS = 30_000L
    }

    /** Açılan ADB bağlantıları (açıldı, zaten açık ya da açılamadı); sınır bunu sayar. */
    var attempts = 0
        private set
    /** Gerçekten gönderilen `am start`'lar. */
    var opens = 0
        private set
    var everConnected = false
        private set
    private var lastAttempt: Long? = null

    /**
     * Bu kontrolde ADB bağlantısı açılıp açma denensin mi ([now]: ms, tekdüze saat); true dönerse deneme sayılır. Uygulama
     * bağlıyken hiç bağlantı açılmaz.
     */
    @Synchronized fun shouldTry(connected: Boolean, now: Long): Boolean {
        if (connected) { everConnected = true; return false }
        if (everConnected || attempts >= maxOpens) return false
        lastAttempt?.let { if (now - it < intervalMs) return false }
        lastAttempt = now
        attempts++
        return true
    }

    /** `am start` gerçekten gönderildi (uygulama kapalıydı). */
    @Synchronized fun opened() { opens++ }

    /** "Otomatik açmayı dene": yeniden en çok [maxOpens] deneme, beklemeden. */
    @Synchronized fun reset() {
        attempts = 0
        opens = 0
        everConnected = false
        lastAttempt = null
    }
}

/**
 * Samsung bekçisinin "şimdi açmayı dene" kararı (Mac/iPhone'daki ve Windows'taki SamsungOpenRule ile aynı kural).
 *
 * TV uygulaması bağlı değilken bekçi her denemede TV'ye yeni bir uzaktan kumanda bağlantısı açıp açma komutu gönderir.
 * Eskiden bu 30 sn'de bir ve çeviri boyunca sınırsızdı; kullanıcılar bir süre sonra "Otomatik açılamadı" uyarısı alıyor, TV
 * fişten çekilince düzeliyordu (döngü TV'nin uzaktan kumanda servisini tıkıyor olabilir). Artık denemeler arası LG'deki gibi
 * seyrelir ([intervalMs]'nin 1, 2, 4 ve 10 katı: 30 sn, 1, 2, 5 dk; sonra 5 dk'da bir); çeviri başına en çok [maxAttempts]
 * deneme (sonucu ne olursa olsun her bağlantı sayılır); uygulama [HEALTHY_RESET_MS] boyunca kesintisiz bağlı kalırsa sayaç
 * sıfırlanır; "Otomatik açmayı dene" ve çevirinin yeniden başlaması ([reset]) sayacı sıfırlar.
 */
class SamsungOpenRule(val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS, private val intervalMs: Long = DEFAULT_INTERVAL_MS) {
    companion object {
        const val DEFAULT_MAX_ATTEMPTS = 6
        const val DEFAULT_INTERVAL_MS = 30_000L
        /** Ardışık denemeler arası bekleme, [intervalMs]'nin katı olarak (30 sn, 1, 2, 5 dk). */
        val BACKOFF_STEPS = longArrayOf(1, 2, 4, 10)
        /** Uygulama bu kadar kesintisiz bağlı kalınca sayaç sıfırlanır. */
        const val HEALTHY_RESET_MS = 600_000L
    }

    /** Bu sayaçtaki denemeler (açma komutu gitti, TV yanıt vermedi ya da kurulu değil); sınır bunu sayar. */
    var attempts = 0
        private set
    private var lastAttempt: Long? = null
    private var connectedSince: Long? = null

    /** Sınır doldu: bekçi [reset]e kadar TV'ye dokunmaz. */
    val exhausted: Boolean @Synchronized get() = attempts >= maxAttempts

    /** Son denemeden sonra en az bu kadar ms beklenir. */
    val waitMs: Long @Synchronized get() =
        if (attempts == 0) 0L else intervalMs * BACKOFF_STEPS[minOf(attempts - 1, BACKOFF_STEPS.size - 1)]

    /**
     * Bu kontrolde TV'ye bağlanıp açma denensin mi ([now]: ms, tekdüze saat); true dönerse deneme sayılır. Uygulama bağlıyken
     * TV'ye hiç dokunulmaz.
     */
    @Synchronized fun shouldTry(connected: Boolean, now: Long): Boolean {
        if (connected) {
            val since = connectedSince ?: now
            connectedSince = since
            if (now - since >= HEALTHY_RESET_MS) { attempts = 0; lastAttempt = null }
            return false
        }
        connectedSince = null
        if (attempts >= maxAttempts) return false
        lastAttempt?.let { if (now - it < waitMs) return false }
        lastAttempt = now
        attempts++
        return true
    }

    /** "Otomatik açmayı dene" ya da çevirinin yeniden başlaması: yeniden en çok [maxAttempts], beklemeden. */
    @Synchronized fun reset() {
        attempts = 0
        lastAttempt = null
        connectedSince = null
    }
}
