// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.remoteplay

import android.os.SystemClock
import android.util.Log
import com.couchsubs.mobile.account.Backend
import com.couchsubs.mobile.account.Telemetry
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Bağlantının neden koptuğu; kullanıcıya anlatılabilecek biçimde (Windows: DisconnectKind). */
enum class DisconnectKind {
    STOPPED, IN_USE,
    /**
     * PS5'in adresi oturum ya da ctrl bağlantısını (TCP 9295) reddetti: PS5 yeni uyanıyor ya da adres başka bir cihaza
     * geçmiş. Eşleme sorunu değildir; beklenip yeniden denenir ve PS5 ağda yeniden aranır.
     */
    REFUSED,
    NETWORK, NOT_FOUND, CONSOLE_ASLEEP,
    /** PS5 bu hesap için giriş şifresi istiyor, Ayarlar'da kayıtlı şifre yok. */
    LOGIN_PASSCODE,
    /** PS5 Ayarlar'daki giriş şifresini kabul etmedi; yeniden gönderilmez. */
    LOGIN_PASSCODE_INCORRECT,
    /**
     * PS5 oturum isteğinde kaydı kabul etmedi (0x80108b09 kayıt geçersiz, 0x80108b02 hesap tanınmıyor, 0x80108b26 PS5 bu
     * cihazın eşlemesini bulamadı). Yeniden denemek aynı yere çıkar; PS5 ikinci hesapla yeniden eşlenmelidir.
     */
    REGISTRATION_INVALID,
    /**
     * Bağlantı kuruluyor ama art arda [PictureWatchdog.MAX_NO_PICTURE_SESSIONS] oturumda PS5'ten hiç görüntü gelmedi
     * (iki çözücü türüyle de). Sonsuz "Bağlantı koptu, yeniden bağlanılıyor" döngüsü yerine durulur.
     */
    NO_PICTURE,
    /**
     * PS5 oturum isteğini kayıt dışı bir nedenle reddetti ya da yanıtı okunamadı; libchiaki bunu yalnız "Unknown Session
     * Request Error" diye verir (GitHub #33, #202). Ayrıntı: PS5'in "Reported Application Reason" kodu (ör. 0x80108bff;
     * günlükte kod yoksa null).
     */
    REJECTED,
    /**
     * PS5'teki Uzaktan Oynatma çöktü (libchiaki CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_CRASH, "Remote Play on Console has
     * crashed"). PS5 tamamen kapatılıp açılana kadar her oturum isteği aynı yanıtı alır; eskiden İngilizce metinle sonsuza
     * kadar "yeniden bağlanılıyor" deneniyordu (GitHub #519). [CrashRetryLimit.MAX_RETRIES] denemeden sonra durulur.
     */
    CONSOLE_RP_CRASHED,
    /**
     * PS5 akışı kendisi kapattı: Takion bağlantısında "disconnect" iletisi gönderdi (libchiaki
     * STREAM_CONNECTION_REMOTE_DISCONNECTED / _REMOTE_SHUTDOWN). Ağ kopması değildir; ağ gidince PS5'ten ileti gelmez.
     * Kullanıcılar bunu oyun sırasında PS5'te ana hesaba geçince görüyor (X, 21 Kas); eskiden NETWORK sayılıp "kabloyla
     * bağla" deniyor ve kopma görüntüyü 720p'ye düşürüyordu. Ayrıntı: PS5'in neden metni. En çok
     * [ReconnectLimit.MAX_CONSOLE_CLOSED_RETRIES] kez yeniden bağlanılır.
     */
    CONSOLE_CLOSED,
    /**
     * PS5 yeniden bağlanmadan sonra da akışı kapattı; yeniden bağlanma durduruldu (GitHub #353). Kullanıcı PS5'te
     * CouchSubs'ın ikinci hesabıyla oynuyordur; eskiden sınırsız denenip PS5'te durmadan bildirim çıkıyordu.
     */
    CONSOLE_CLOSED_REPEATEDLY,
    /**
     * Ağ kopmasından sonra PS5 [ReconnectLimit.NETWORK_GIVE_UP_AFTER_MS] boyunca dönmedi (ya da bağlan-kop döngüsü sürdü);
     * yeniden bağlanma durduruldu.
     */
    RECONNECT_GAVE_UP,
    /**
     * Hızlı ağ denemeleri tutmadı; PS5 ağa dönene kadar seyrek denenir (en çok [ReconnectLimit.NETWORK_GIVE_UP_AFTER_MS]).
     * Ana ekran ve TV "PS5'e ulaşılamıyor, ağa dönünce kendiliğinden bağlanacak" der (GitHub #1590, #1592).
     */
    UNREACHABLE,
    OTHER;

    companion object {
        /** Yerel köprünün CS_QUIT_* değeri (Mac/iPhone: DisconnectReason(quit:), Windows: DisconnectReasons.FromNative). */
        fun fromNative(reason: Int): DisconnectKind = when (reason) {
            NativeBridge.QUIT_STOPPED -> STOPPED
            NativeBridge.QUIT_IN_USE -> IN_USE
            NativeBridge.QUIT_REFUSED -> REFUSED
            NativeBridge.QUIT_NETWORK -> NETWORK
            NativeBridge.QUIT_RP_CRASHED -> CONSOLE_RP_CRASHED
            NativeBridge.QUIT_CONSOLE_CLOSED -> CONSOLE_CLOSED
            // PSN üzerinden eşleme reddedildi: yeniden eşleme gerekir (eskiden TCP reddiyle aynı REFUSED'du).
            NativeBridge.QUIT_PSN_REGIST_FAILED -> REGISTRATION_INVALID
            else -> OTHER
        }

        /**
         * CHIAKI_RP_APPLICATION_REASON_REGIST_FAILED, _INVALID_PSN_ID ve 0x80108b26. 0x80108b26'yı libchiaki tanımaz: PS5
         * gönderilen kayıt anahtarını (RP-Registkey) kendi eşli cihaz listesinde bulamadı (eşleme PS5'te silinmiş ya da PS5
         * sıfırlanmış). Yeniden denemek aynı yere çıkar; PS5 yeniden eşlenmelidir.
         */
        val REGISTRATION_REJECTED_CODES = setOf(0x80108b09L, 0x80108b02L, 0x80108b26L)

        /**
         * PS5'te Uzaktan Oynatma kapalı (Ayarlar › Sistem › Uzaktan Oynatma › Uzaktan Oynatmayı Etkinleştir); [REJECTED]
         * ayrıntısında bu yazımla gelir. libchiaki tanımaz; GitHub #9'da kullanıcı ayarı açınca düzeldi. Ayar açılınca
         * bağlanılsın diye yeniden denenir.
         */
        const val REMOTE_PLAY_DISABLED = "0x80108b12"
        private val unreachableLines = listOf(
            "Session request connect failed eventually",
            "Failed to send session request",
            "Failed to receive session request response",
        )

        /** libchiaki'nin CHIAKI_QUIT_REASON_SESSION_REQUEST_UNKNOWN metni. */
        const val UNKNOWN_SESSION_REQUEST = "Unknown Session Request Error"

        /**
         * libchiaki oturum isteği (TCP 9295) düşünce yalnız "Unknown Session Request Error" der; asıl neden günlük
         * satırındadır. Satırdan anlaşılan neden; anlaşılmıyorsa null (Mac/iPhone: DisconnectReason.sessionRequestHint).
         * PS5 kayıt dışı bir kodla reddettiyse [REJECTED], ayrıntıda kod.
         */
        fun sessionRequestHint(line: String): SessionState.Disconnected? {
            val marker = "Reported Application Reason:"
            val at = line.indexOf(marker)
            if (at >= 0) {
                val token = line.substring(at + marker.length).trimStart(' ').takeWhile { !it.isWhitespace() }.lowercase()
                val code = token.removePrefix("0x").toLongOrNull(16) ?: return null
                return if (code in REGISTRATION_REJECTED_CODES) SessionState.Disconnected(REGISTRATION_INVALID)
                    else SessionState.Disconnected(REJECTED, "0x%08x".format(code))
            }
            // PS5'e bağlanılamadı ya da yanıt gelmedi: PS5 dinlenmeden yeni uyandıysa ilk denemelerde olağandır.
            return if (unreachableLines.any { line.contains(it) }) SessionState.Disconnected(NETWORK) else null
        }

        /**
         * chiaki-takion-thread-end.patch: Takion'un okuma iş parçacığı akış sürerken soket hatasıyla bitti (PS5 UDP kapısını
         * kapattı: "Connection refused"). Oturum artık [NETWORK] ile hemen biter; eskiden 11-16 sn kapalı sokete
         * "Bad file descriptor" ile kalp atışı gönderip 15 sn'lik görüntü bekçisini bekliyordu (GitHub #1752, CS-A246EU).
         * Ağ kopması değilse ya da metin yamadan gelmiyorsa null (Mac/iPhone ve Windows'ta aynı satır).
         */
        fun takionClosedLine(kind: DisconnectKind, text: String?): String? {
            val prefix = "Takion closed: "
            if (kind != NETWORK || text == null || !text.startsWith(prefix)) return null
            var detail = text.substring(prefix.length).trim()
            if (detail.isEmpty()) return null
            if (detail == "10054" || detail == "10061") detail = "Connection refused"
            val closed = detail.equals("Connection refused", ignoreCase = true)
            return "PS5 akışı ${if (closed) "kapattı" else "kesildi"} ($detail), hemen yeniden bağlanılıyor"
        }

        /** Günlük satırlarından anlaşılan son neden (sonraki satır öncekinden daha yenidir). */
        fun sessionRequestHint(lines: List<String>): SessionState.Disconnected? =
            lines.mapNotNull(::sessionRequestHint).lastOrNull()
    }
}

/** Art arda oturumlarda PS5'ten hiç görüntü gelmedi (Crashlytics'e günlüğüyle birlikte gider). */
class NoPictureException(message: String) : RuntimeException(message)

/** PS5 oturum giriş şifresi (4 hane). PS5 ikinci hesapta şifre isterse Ayarlar'da kayıtlı şifre gönderilir. */
object LoginPasscode {
    const val LENGTH = 4

    /** Boşlukları atar; tam 4 rakam değilse null. */
    fun normalized(value: String?): String? {
        val trimmed = value?.trim() ?: return null
        return trimmed.takeIf { it.length == LENGTH && it.all { c -> c in '0'..'9' } }
    }

    sealed class Reply {
        /** libchiaki rakamları ASCII bekler (chiaki-ng'deki gibi). */
        class Send(val pin: ByteArray) : Reply()
        data class Stop(val kind: DisconnectKind) : Reply()
    }

    /** Şifre yoksa ya da PS5 önceki şifreyi kabul etmediyse oturum kapanır; yanlış şifreyle döngüye girilmez. */
    fun reply(saved: String?, incorrect: Boolean): Reply {
        if (incorrect) return Reply.Stop(DisconnectKind.LOGIN_PASSCODE_INCORRECT)
        val pin = normalized(saved) ?: return Reply.Stop(DisconnectKind.LOGIN_PASSCODE)
        return Reply.Send(pin.toByteArray(Charsets.US_ASCII))
    }
}

sealed class SessionState {
    data object Connecting : SessionState()
    data object Streaming : SessionState()
    data class Disconnected(val kind: DisconnectKind, val detail: String? = null) : SessionState()
}

/**
 * Son PS5 aramasının sonucu ve "bulunamadı" etiketi (Mac/iPhone ve Windows'taki ConsoleSearchState ile aynı kural).
 * Oturum ağ hatasıyla düşer ve PS5 son aramada da yanıt vermediyse neden "bulunamadı"dır. Eskiden aramanın sonucu PS5'e
 * bağlanınca unutulmuyordu: arama yanıtı kaçıp "yine de bağlanılıyor" ile kurulan oturum saatlerce sürse de sonraki her
 * kopma (görüntü bekçisininki dahil) "PS5 … adresinde bulunamadı" diye gösteriliyordu (X'te bildirim, iPad, 60-70 dk
 * sonra). Art arda yanıtsız aramalarda bu cihazın ağ durumu günlüğe yazılır (bkz. [DeviceDiagnostics]).
 */
class ConsoleSearchState {
    companion object {
        /** İlk yanıtsız aramada ve sonra her bu kadar yanıtsız aramada bir tanı satırı yazılır. */
        const val DIAGNOSE_EVERY = 5
    }

    /** Son aramada PS5 yanıt verdi mi (ya da o aramadan sonra PS5'e bağlanıldı mı). */
    var answered = true
        private set
    /** Art arda yanıtsız arama sayısı. */
    var unanswered = 0
        private set

    fun reset() {
        answered = true
        unanswered = 0
    }

    /** Arama bitti; tanı satırı yazılacaksa true. */
    fun searched(answered: Boolean): Boolean {
        this.answered = answered
        if (answered) {
            unanswered = 0
            return false
        }
        unanswered++
        return unanswered == 1 || unanswered % DIAGNOSE_EVERY == 0
    }

    /** Oturum bağlandı: PS5'e ulaşılıyor, sonraki kopma "bulunamadı" sayılmaz. */
    fun connected() {
        answered = true
        unanswered = 0
    }

    fun classify(state: SessionState.Disconnected, host: String): SessionState.Disconnected =
        if (!answered && (state.kind == DisconnectKind.NETWORK || state.kind == DisconnectKind.OTHER))
            SessionState.Disconnected(DisconnectKind.NOT_FOUND, host) else state
}

/**
 * PS5 aramaya yanıt vermeyince bu cihazın kendi ağ durumu (Mac/iPhone ve Windows'taki DeviceDiagnostics ile aynı satır):
 * açık dosya tanıtıcısı sayısı ve sınırı, IPv4 ağları. "PS5 ağdan düştü" ile "bu cihaz PS5'e paket gönderemiyor"
 * günlükten ayrılsın.
 */
object DeviceDiagnostics {
    fun line(): String = describe(openFiles(), openFileLimit(), ipv4Networks())

    fun describe(openFiles: Int, limit: Int?, networks: List<String>): String =
        "açık tanıtıcı $openFiles/${limit?.toString() ?: "-"}; " +
            if (networks.isEmpty()) "IPv4 ağı yok" else "IPv4 " + networks.joinToString(", ")

    private fun openFiles(): Int = java.io.File("/proc/self/fd").list()?.size ?: -1

    private fun openFileLimit(): Int? = try {
        java.io.File("/proc/self/limits").readLines().firstOrNull { it.startsWith("Max open files") }
            ?.split(Regex("\\s{2,}"))?.getOrNull(1)?.trim()?.toIntOrNull()
    } catch (error: Exception) {
        null
    }

    private fun ipv4Networks(): List<String> = try {
        java.net.NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { adapter ->
                adapter.interfaceAddresses.filter { it.address is java.net.Inet4Address }
                    .map { "${adapter.name} ${it.address.hostAddress}/${it.networkPrefixLength}" }
            }
    } catch (error: Exception) {
        listOf("okunamadı (${error.javaClass.simpleName})")
    }
}

/**
 * PS5'teki Uzaktan Oynatma çöktüyse ([DisconnectKind.CONSOLE_RP_CRASHED]) kaç kez yeniden denenir (Mac/iPhone ve
 * Windows'taki CrashRetryLimit ile aynı kural). PS5 tamamen kapatılıp açılmadan her oturum isteği aynı yanıtı alır; eskiden
 * sonsuza kadar "yeniden bağlanılıyor" deneniyordu (GitHub #519). Art arda [MAX_RETRIES] denemeden sonra durulur ve
 * kullanıcıya PS5'i tamamen kapatıp açması söylenir. Sayaç çeviri başlayınca, ağ değişince ve bağlanınca sıfırlanır.
 */
class CrashRetryLimit {
    companion object {
        const val MAX_RETRIES = 2
    }

    /** Art arda bildirilen çökme sayısı. */
    var crashes = 0
        private set

    fun reset() {
        crashes = 0
    }

    /** PS5 çöktü dedi: yeniden denenecekse true, durulacaksa false. */
    fun crashed(): Boolean = ++crashes <= MAX_RETRIES
}

/**
 * Yeniden bağlanma ne kadar sürer (Mac/iPhone ve Windows'taki ReconnectLimit ile aynı kural; GitHub #353, #1590, #1592).
 * PS5 akışı kendisi kapattıysa ([DisconnectKind.CONSOLE_CLOSED]: kullanıcı PS5'te kolu açıp CouchSubs'ın giriş yaptığı
 * ikinci hesabı seçti ya da PS5 başka bir uzaktan oynatmayı tercih etti) en çok [MAX_CONSOLE_CLOSED_RETRIES] kez yeniden
 * denenir. Eskiden 8 sn'den 60 sn'ye büyüyen beklemeyle sınırsız deneniyordu: PS5'te durmadan "uzaktan oynatma
 * bağlandı/koptu" bildirimi çıkıyor, kullanıcının oyunu bölünüyordu.
 *
 * Ağ kopmasında (ağ, bulunamadı, TCP reddi, görüntü yok, diğer) önce [MAX_NETWORK_RETRIES] hızlı deneme yapılır (2, 4, 8,
 * 16, 30 sn). PS5 yine yanıt vermezse uzun bekleme başlar: en çok [MAX_NETWORK_DELAY_SECONDS] sn arayla, ilk ağ hatasından
 * [NETWORK_GIVE_UP_AFTER_MS] geçene kadar denenir; ana ekran ve TV "PS5'e ulaşılamıyor, ağa dönünce kendiliğinden
 * bağlanacak" der ([DisconnectKind.UNREACHABLE]). Eskiden beş denemeden (~1 dk) sonra duruluyordu; PS5 Wi-Fi'dan düşünce
 * 3-10 dk sonra ağa dönüyor, kullanıcı çeviriyi elle yeniden başlatmak zorunda kalıyordu (GitHub #1590, #1592). Her
 * denemede yalnız kayıtlı adres sorulur ve tek oturum isteği gönderilir; ağ taraması [RelocateSchedule] ile seyrek kalır.
 * Ekran kapalıyken de pil yükü küçüktür (30 sn'de bir birkaç paket); süre dolunca durulur.
 *
 * Bağlanıp kısa sürede ([ReconnectPolicy.STABLE_AFTER_MS]'den önce) kopan oturumlar ayrıca sayılır: art arda
 * [MAX_UNSTABLE_SESSIONS] kez olursa durulur. Sayaçlar çeviri başlayınca, ağ değişince ("Yeniden bağlan" dahil) ve kararlı
 * oturumdan sonra sıfırlanır.
 */
class ReconnectLimit {
    companion object {
        const val MAX_CONSOLE_CLOSED_RETRIES = 1
        /** Uzun beklemeden önceki hızlı ağ denemeleri. */
        const val MAX_NETWORK_RETRIES = 5
        /** Ağ hatasında denemeler ilk hatadan bu kadar süre sürer (PS5 ağa 3-10 dk sonra dönüyor). */
        const val NETWORK_GIVE_UP_AFTER_MS = 15 * 60_000L
        /** Ağ hatasında iki deneme arasındaki en uzun bekleme (sn). */
        const val MAX_NETWORK_DELAY_SECONDS = 30
        /** Art arda bağlanıp kısa sürede kopan oturum sınırı. */
        const val MAX_UNSTABLE_SESSIONS = 5

        /** Kopma nedeni ağ kaynaklı mı (PS5'e ulaşılamıyor). IN_USE, PS5'in kapatması, uyku, kayıt/şifre sorunları değildir. */
        fun isNetwork(kind: DisconnectKind): Boolean = when (kind) {
            DisconnectKind.NETWORK, DisconnectKind.NOT_FOUND, DisconnectKind.REFUSED, DisconnectKind.OTHER -> true
            else -> false
        }

        /** Uzun beklemedeki deneme satırı (Mac/iPhone ve Windows'ta aynı biçim). */
        fun waitingLine(reason: String, attempt: Int, delay: Int, waited: Int): String =
            "PS5 oturumu: PS5'e ulaşılamıyor (kopma nedeni $reason), yeniden deneme $attempt, bekleme $delay sn; " +
                "$waited sn'dir deneniyor, en çok ${NETWORK_GIVE_UP_AFTER_MS / 60_000} dk"
    }

    /** Art arda PS5'in kendisinin kapattığı oturum sayısı. */
    var consoleClosed = 0
        private set
    /** Art arda ağ kaynaklı kopma ya da açılamayan oturum sayısı. */
    var networkFailures = 0
        private set
    /** Art arda bağlanıp kısa sürede ağ hatasıyla kopan oturum sayısı. */
    var unstableSessions = 0
        private set
    private var connectedAt: Long? = null
    /** Bu ağ hatası dizisinin (son bağlanmadan beri) ilk hatası. */
    private var networkSince: Long? = null

    /** Hızlı denemeler bitti, uzun beklemede miyiz. */
    val isWaiting: Boolean get() = networkFailures > MAX_NETWORK_RETRIES

    fun reset() {
        consoleClosed = 0
        networkFailures = 0
        unstableSessions = 0
        networkSince = null
        connectedAt = null
    }

    /** Oturum bağlandı: PS5 yanıt verdi, bekleme süresi baştan sayılır (sayaçlar kararlı oturumdan sonra sıfırlanır). */
    fun connected(nowMs: Long) {
        connectedAt = nowMs
        networkSince = null
    }

    /** İlk ağ hatasından beri geçen süre (sn). */
    fun waitedSeconds(nowMs: Long): Int = networkSince?.let { maxOf(0L, (nowMs - it) / 1000).toInt() } ?: 0

    /** Oturum kapandı ya da açılamadı: yeniden denenecekse null, durulacaksa kullanıcıya gösterilecek neden. */
    fun ended(kind: DisconnectKind, nowMs: Long): DisconnectKind? {
        val wasConnected = connectedAt != null
        val at = connectedAt
        if (at != null && nowMs - at >= ReconnectPolicy.STABLE_AFTER_MS) reset()
        val unstable = wasConnected && connectedAt != null
        connectedAt = null
        if (kind == DisconnectKind.CONSOLE_CLOSED) {
            return if (++consoleClosed > MAX_CONSOLE_CLOSED_RETRIES) DisconnectKind.CONSOLE_CLOSED_REPEATEDLY else null
        }
        if (!isNetwork(kind)) return null
        networkFailures++
        val since = networkSince ?: nowMs.also { networkSince = it }
        if (unstable) unstableSessions++
        if (unstableSessions > MAX_UNSTABLE_SESSIONS) return DisconnectKind.RECONNECT_GAVE_UP
        return if (isWaiting && nowMs - since >= NETWORK_GIVE_UP_AFTER_MS) DisconnectKind.RECONNECT_GAVE_UP else null
    }

    /** Kopma sonrası ne yapılacak (StreamSession.scheduleReconnect bunu uygular). */
    sealed class Step {
        /** Çeviri durduruldu ya da yeni oturum açıldı: deneme kesilir. */
        data object Cancelled : Step()
        /** Yeniden denenmez; kullanıcıya bu neden ve "Yeniden bağlan" gösterilir. */
        data class Stop(val kind: DisconnectKind) : Step()
        /** [delay] sn sonra yeniden denenir; ana ekranda [shown] görünür. [waiting]: uzun bekleme (PS5'e ulaşılamıyor). */
        data class Retry(val delay: Int, val shown: SessionState.Disconnected, val waiting: Boolean) : Step()
    }

    /**
     * Kopmadan sonraki adım. [running]: çeviri hâlâ bu oturum için sürüyor mu (durdurulduysa hiçbir şey sayılmaz).
     * [baseDelay]: [ReconnectPolicy.nextDelaySeconds] beklemesi; ağ hatasında [MAX_NETWORK_DELAY_SECONDS] ile sınırlanır.
     */
    fun next(state: SessionState.Disconnected, running: Boolean, baseDelay: Int, nowMs: Long): Step {
        if (!running) return Step.Cancelled
        ended(state.kind, nowMs)?.let { return Step.Stop(it) }
        if (!isNetwork(state.kind)) return Step.Retry(baseDelay, state, false)
        val delay = minOf(baseDelay, MAX_NETWORK_DELAY_SECONDS)
        return if (isWaiting) Step.Retry(delay, SessionState.Disconnected(DisconnectKind.UNREACHABLE), true)
        else Step.Retry(delay, state, false)
    }

    /** Ağ hatalarından sonra oturum yeniden kurulduysa yazılan satır; ağ hatası yoksa null. */
    fun cameBackLine(nowMs: Long): String? =
        if (networkFailures > 0) "PS5 geri geldi, oturum yeniden kuruldu ($networkFailures denemeden sonra, ${waitedSeconds(nowMs)} sn)" else null
}

/**
 * Bağlantı koptuğunda yeniden deneme aralıkları: 2, 4, 8, 16, 32, en çok 60 sn (Mac/iPhone ve Windows ile aynı). Aralık
 * bağlanınca hemen değil, oturum [STABLE_AFTER_MS] kadar sürdükten sonra kapanınca baştan başlar. Eskiden her bağlanışta
 * sıfırlanıyordu: PS5 oturumu açılıp birkaç saniyede düşürünce 2 sn sonra yeniden bağlanılıyor, PS5'te ikinci hesap
 * durmadan girip çıkıyordu.
 *
 * Akış sürerken kopan oturumdan sonra en az 8 sn beklenir; aralık 2 dk süren oturumdan sonra baştan başlar. Eskiden
 * 60 sn yetiyordu ve en çok 30 sn beklenirdi: kablosuz ağ bozulunca oturumlar birer dakika sürüp düşüyor, her seferinde
 * 2 sn sonra yeniden deneniyor, bağlan-kop döngüsü uzun süre sürüyordu (Redmi Pad, iPad). Yeni oturum istekleri PS5'in
 * eski oturumu bırakmasını beklemeden geldikçe PS5 30 sn ile birkaç dakika yanıt vermiyordu (GitHub #593). Bir ara
 * 5 dk'ydı: üç dört dakikada bir kopan ağda bekleme 8, 16, 32, 60 sn diye büyüyüp 60 sn'de kalıyor, her kopma bir
 * dakikadan uzun sürüyordu ("sürekli kopuyor").
 */
class ReconnectPolicy {
    companion object {
        const val STABLE_AFTER_MS = 2 * 60_000L
        const val MAX_DELAY_SECONDS = 60
        /** Akış sürerken kopan oturumdan sonraki en kısa bekleme: 2 shl 2 = 8 sn. */
        const val AFTER_DROP_ATTEMPT = 2
    }

    private var attempt = 0
    private var connectedAt: Long? = null

    /** [inUse]: Uzaktan Oynatma başka cihazda; sık denemek boşuna, en az 8 sn beklenir (8, 16, 32). */
    fun nextDelaySeconds(inUse: Boolean = false): Int {
        if (inUse) attempt = maxOf(attempt, 2)
        val delay = minOf(MAX_DELAY_SECONDS, 2 shl attempt)
        attempt = minOf(attempt + 1, 5)
        return delay
    }

    fun reset() {
        attempt = 0
        connectedAt = null
    }

    fun connected(nowMs: Long) {
        connectedAt = nowMs
    }

    /**
     * Oturum kapandı: uzun sürdüyse aralık baştan başlar, kısa sürdüyse büyümeye devam eder. Bağlı oturum kapandıysa PS5
     * eski oturumu bıraksın diye en az 8 sn beklenir.
     */
    fun ended(nowMs: Long) {
        val at = connectedAt
        if (at != null) {
            if (nowMs - at >= STABLE_AFTER_MS) attempt = 0
            attempt = maxOf(attempt, AFTER_DROP_ATTEMPT)
        }
        connectedAt = null
    }
}

/**
 * Dinlenme modundaki PS5 uyandırılsın mı (Mac/iPhone ve Windows'taki WakePolicy ile aynı kural). Yalnız kullanıcı çeviriyi
 * başlattıktan sonra, PS5'e henüz bağlanılmamışken uyandırılır. Eskiden yeniden bağlanma döngüsü de uyandırıyordu: oyuncu
 * PS5'i kapatınca (dinlenme modu) uygulama birkaç saniye sonra PS5'i yeniden açıp bağlanıyor, TV kapalıyken ana ekran
 * "PS5 bağlı" diyordu. Bu çeviride akış bir kez kurulduysa dinlenmedeki PS5'e dokunulmaz; açılınca bağlanılır.
 */
class WakePolicy {
    enum class Action {
        /** PS5 uyanık ya da aramaya yanıt vermedi: oturum açılmaya çalışılır. */
        CONNECT,
        /** PS5 dinlenmede, çeviri yeni başladı: uyandırılır. */
        WAKE,
        /** PS5 dinlenmede ve bu çeviride zaten bağlanılmıştı (kullanıcı kapattı): açılması beklenir. */
        WAIT_UNTIL_ON,
    }

    private var hasStreamed = false

    /** Kullanıcı çeviriyi başlattı. */
    fun reset() {
        hasStreamed = false
    }

    /** PS5'e bağlanıldı. */
    fun streamed() {
        hasStreamed = true
    }

    /** [awake]: aramada PS5'in durumu (null: yanıt vermedi). */
    fun action(awake: Boolean?): Action = when {
        awake != false -> Action.CONNECT
        hasStreamed -> Action.WAIT_UNTIL_ON
        else -> Action.WAKE
    }
}

/**
 * Bağlantı sık kopuyorsa görüntü 720p'ye düşürülür (Mac/iPhone ve Windows'taki QualityFallback ile aynı kural). 1080p akış
 * ~15 Mbit/sn, 720p ~10 Mbit/sn ister. Kablosuz ağda PS5 akışı birkaç dakikada bir kopuyor ya da görüntü takılıyordu
 * (GitHub #388, #401); altyazı okumak için 720p yeterlidir. [WINDOW_MS] içinde [DROPS_TO_LOWER] kopma olursa bu çeviri
 * boyunca 720p kullanılır.
 */
class QualityFallback {
    companion object {
        const val WINDOW_MS = 10 * 60_000L
        const val DROPS_TO_LOWER = 2

        /**
         * Kopma ağ kaynaklı mı (akış sürerken PS5 ile bağlantı gitti ya da görüntü kesildi). PS5'in reddi, başka cihazda
         * kullanım ya da durdurma sayılmaz: düşük çözünürlük bunlara çare değildir.
         */
        fun countsAsDrop(kind: DisconnectKind) = kind == DisconnectKind.NETWORK || kind == DisconnectKind.OTHER
    }

    private val drops = ArrayDeque<Long>()

    /** Görüntü 720p'ye düşürüldü mü. */
    var lowered = false
        private set

    /** Akış sürerken bağlantı koptu ya da görüntü takıldı. Bu kopmayla 720p'ye geçildiyse true. */
    fun dropped(nowMs: Long): Boolean {
        if (lowered) return false
        drops.addLast(nowMs)
        while (drops.isNotEmpty() && nowMs - drops.first() > WINDOW_MS) drops.removeFirst()
        if (drops.size < DROPS_TO_LOWER) return false
        lowered = true
        return true
    }

    /** Çözücü yetişemiyor ([DecoderFallback]): kopma beklemeden 720p. Bu çağrıyla geçildiyse true. */
    fun lower(): Boolean {
        if (lowered) return false
        lowered = true
        return true
    }
}

/**
 * Çözücü PS5'in 1080p akışına yetişemiyorsa (eski telefonda yazılım çözücü, CS-55WBMD Galaxy S7 Edge, CS-5KWE5M P8 Lite)
 * çeviri boyunca bir kez 720p'ye geçilir. chiaki-stream-recovery.patch akışta sorun olan her ~5 sn'yi tek satırla yazar
 * ("Video in the last …"); sağlıklı süreler yazılmaz. Art arda gelen satırlar en az [WINDOW_MS] kapsadığında gelen karelerin
 * %20'sinden fazlası çözücüce reddedilmişse ve FEC onarımı tutmayan kare (ağ kaybı) %2'yi geçmiyorsa sorun ağ değil
 * çözücüdür: [QualityFallback.lower] ile 720p istenir ve oturum bir kez yeniden kurulur. Ağ kaybı kopma kuralına kalır.
 * Çözücü türü ve sırası değişmez (Mac/iPhone ve Windows'taki DecoderFallback ile aynı kural).
 */
class DecoderFallback {
    companion object {
        const val WINDOW_MS = 10_000L
        /** Satırların süreleri ölçüm aralığından birkaç ms kısa ya da uzun olabilir (5005 + 5004 ms). */
        const val WINDOW_SLACK_MS = 500L
        /** Satırlar arasında bundan uzun boşluk: arada akış sağlıklıydı (yazılmadı), pencere baştan başlar. */
        const val GAP_MS = 2_000L
        const val REFUSED_SHARE = 0.20
        const val MAX_FEC_SHARE = 0.02
        /** Bundan az kare gelen pencerede karar verilmez (akış neredeyse durmuş: görüntü bekçisinin işi). */
        const val MIN_FRAMES = 60

        private val LINE = Regex(
            "Video in the last (\\d+) ms: (\\d+) frames, (\\d+) delivered, (\\d+) FEC failed, \\d+ skipped waiting for IDR, " +
                "\\d+ missing reference, (\\d+) refused by decoder")

        /** libchiaki'nin kare özeti satırı; başka satırda null. */
        fun parse(line: String): VideoStats? {
            val match = LINE.find(line) ?: return null
            val (elapsed, frames, delivered, fec, refused) = match.destructured
            return VideoStats(elapsed.toLong(), frames.toInt(), delivered.toInt(), fec.toInt(), refused.toInt())
        }

        /** Geçişin günlük satırı (Mac/iPhone ve Windows'ta aynı biçim). */
        fun line(verdict: Verdict) =
            "PS5: çözücü yetişemiyor (${verdict.refused}/${verdict.frames} kare reddedildi), 720p'ye geçiliyor"
    }

    data class VideoStats(val elapsedMs: Long, val frames: Int, val delivered: Int, val fecFailed: Int, val refused: Int)
    data class Verdict(val refused: Int, val frames: Int)

    private class Entry(val atMs: Long, val stats: VideoStats)
    private val entries = ArrayDeque<Entry>()

    /** Bu çeviride 720p'ye geçildi mi (yalnız bir kez). */
    var switched = false
        private set

    /** Yeni oturum: önceki oturumun sayıları sayılmaz. */
    fun reset() = entries.clear()

    /** Kare özeti satırı geldi ([nowMs]: satırın alındığı an). Geçiş gerekiyorsa sayılarla döner, yalnız bir kez. */
    fun report(stats: VideoStats, nowMs: Long): Verdict? {
        if (switched) return null
        entries.lastOrNull()?.let { if (nowMs - stats.elapsedMs - it.atMs > GAP_MS) entries.clear() }
        entries.addLast(Entry(nowMs, stats))
        var covered = entries.sumOf { it.stats.elapsedMs }
        while (entries.size > 1 && covered - entries.first().stats.elapsedMs >= WINDOW_MS) {
            covered -= entries.removeFirst().stats.elapsedMs
        }
        if (covered < WINDOW_MS - WINDOW_SLACK_MS) return null
        val frames = entries.sumOf { it.stats.frames }
        val refused = entries.sumOf { it.stats.refused }
        val fec = entries.sumOf { it.stats.fecFailed }
        if (frames < MIN_FRAMES || refused <= frames * REFUSED_SHARE || fec > frames * MAX_FEC_SHARE) return null
        switched = true
        return Verdict(refused, frames)
    }
}

/**
 * Bağlı oturumda PS5'ten görüntü gelmiyor mu (Mac ve Windows'taki PictureWatchdog ile aynı kural).
 * libchiaki bir karenin FEC onarımı tutmayınca PS5'ten yeni anahtar kare (IDR) ister ve o gelene kadar bütün kareleri
 * atlar (enable_idr_on_fec_failure). İstek ya da IDR karesi kaybolursa eskiden bir daha istenmiyordu: bağlantı açık
 * kalıyor, ama bir daha hiç kare gelmiyordu. chiaki-stream-recovery.patch ile istek saniyede bir yinelenir. Bağlıyken
 * [STALL_AFTER_MS] boyunca hiç görüntü gelmezse oturum yine yeniden kurulur; yeni oturum anahtar kareyle başlar.
 * [STALL_AFTER_MS] eskiden 8 sn'ydi: ağ birkaç saniye bozulunca IDR yinelenmeden oturum kapatılıyor, PS5 ardından 30 sn
 * ile birkaç dakika yanıt vermiyordu (GitHub #593).
 */
class PictureWatchdog {
    companion object {
        /** Saniyede bir yinelenen IDR isteğine ve libchiaki'nin 5 sn'lik yeniden gönderme süresine yer kalır. */
        const val STALL_AFTER_MS = 15_000L
        /** Bağlandıktan sonra ilk kare bu sürede gelmezse çözücü türü değiştirilip yeniden denenir. */
        const val FIRST_PICTURE_MS = 5_000L
        /** Art arda bu kadar oturumda hiç görüntü gelmezse yeniden bağlanma bırakılır. */
        const val MAX_NO_PICTURE_SESSIONS = 3
        /** Yeniden bağlanırken görünen neden. */
        const val REASON = "no picture from the PS5"
    }

    /** Takılma sonrası ne yapılacak. */
    enum class Next {
        /** Oturumda görüntü gelmişti, sonra kesildi: aynı çözücüyle yeniden kur. */
        RECONNECT,
        /** Oturumda hiç görüntü gelmedi: çözücü türünü değiştirip ([swapDecoder]) yeniden kur. */
        RECONNECT_OTHER_DECODER,
        /** Art arda [MAX_NO_PICTURE_SESSIONS] oturumda görüntü yok: döngüyü bırak. */
        GIVE_UP,
    }

    /** Bağlıyken son görüntünün (ya da bağlanmanın) anı; bağlı değilken null. */
    private var since: Long? = null
    /** Bu oturumda görüntü geldi mi. */
    private var hasPicture = false
    /** Art arda hiç görüntü gelmeyen oturum sayısı; görüntü gelince sıfırlanır. */
    private var noPictureSessions = 0
    /** Oturumun bağlandığı an (ms) ve o andan beri gelen görüntü sayısı: kopma günlüğü için. */
    private var connectedAt = 0L
    private var pictures = 0L

    /** Bir sonraki oturum, üreticiye göre seçilen çözücü türünün (yazılım/donanım) tersiyle başlasın mı. */
    val swapDecoder: Boolean @Synchronized get() = noPictureSessions % 2 == 1

    /** Art arda görüntüsüz oturum sayısı (tanı). */
    val noPictureStreak: Int @Synchronized get() = noPictureSessions

    /** Kullanıcı başlattı ya da ağ değişti: sayaç sıfırdan. */
    @Synchronized fun reset() {
        since = null
        hasPicture = false
        noPictureSessions = 0
    }

    /** Oturum bağlandı: süre bağlanma anından sayılır (ilk kare hiç gelmezse de yakalanır). */
    @Synchronized fun connected(nowMs: Long) {
        since = nowMs
        hasPicture = false
        connectedAt = nowMs
        pictures = 0
    }

    /** Görüntü geldi (kare iş parçacığından). */
    @Synchronized fun picture(nowMs: Long) {
        if (since != null) {
            since = nowMs
            hasPicture = true
            pictures++
            noPictureSessions = 0
        }
    }

    /**
     * Kopma günlüğüne eklenen özet: oturum kaç saniye sürdü, kaç görüntü geldi, son görüntü kaç saniye önceydi. Bağlı
     * değilken null. Kopmanın nedenini ayırır: görüntü son ana kadar geliyorsa bağlantıyı PS5 ya da ağ kesmiştir;
     * saniyelerdir gelmiyorsa akış önce donmuştur.
     */
    @Synchronized fun summary(nowMs: Long): String? {
        val last = since ?: return null
        val lasted = (nowMs - connectedAt) / 1000
        return if (hasPicture) "oturum $lasted sn sürdü, $pictures görüntü geldi, sonuncusu ${(nowMs - last) / 100 / 10.0} sn önce"
        else "oturum $lasted sn sürdü, hiç görüntü gelmedi"
    }

    /** [stalledMs] boşluk bildirdi; oturum kapatılırken ne yapılacağı. */
    @Synchronized fun stalled(): Next {
        if (hasPicture) return Next.RECONNECT
        noPictureSessions++
        return if (noPictureSessions >= MAX_NO_PICTURE_SESSIONS) Next.GIVE_UP else Next.RECONNECT_OTHER_DECODER
    }

    /** Oturum kapandı ya da yeniden kuruluyor. */
    @Synchronized fun ended() {
        since = null
    }

    /**
     * Bağlıyken [STALL_AFTER_MS]'den (oturumda henüz hiç görüntü gelmediyse [FIRST_PICTURE_MS]'den) uzun süredir
     * görüntü yoksa boşluğun süresi (ms); yoksa null.
     */
    @Synchronized fun stalledMs(nowMs: Long): Long? {
        val last = since ?: return null
        val gap = nowMs - last
        return if (gap >= (if (hasPicture) STALL_AFTER_MS else FIRST_PICTURE_MS)) gap else null
    }
}

/**
 * PS5'e (ikinci hesapla) Remote Play bağlantısı kurar; görüntü MediaCodec'le yüzeysiz çözülür, her karenin parlaklık
 * düzlemi yerel tarafta kopyalanıp [onFrame]'e verilir (kare yalnız çağrı süresince geçerlidir; çözücünün iş
 * parçacığında çağrılır, kısa sürmeli). Ses kapalıdır, kol girdisi gönderilmez. Bağlantı koparsa
 * kendiliğinden yeniden bağlanır; PS5 uyuyorsa uyandırılır, adresi değiştiyse ağda yeniden bulunur. Windows'taki
 * StreamSession.cs ile aynı akış.
 */
class StreamSession(
    console: RegisteredConsole,
    private val accountId: ByteArray,
    private val onFrame: (VideoFrame) -> Unit,
    private val onState: (SessionState) -> Unit,
    private val onConsoleMoved: (RegisteredConsole) -> Unit = {},
    private val width: Int = 1920,
    private val height: Int = 1080,
    /** PS5 bu hesap için giriş şifresi isterse gönderilecek 4 hane (Ayarlar'da kayıtlıysa). */
    private val loginPasscode: String? = null,
) : FrameSource {
    internal companion object {
        const val TAG = "CouchSubsSession"

        /** CouchSubs'ın kendi PS5 oturumunu kapattığı satır. Yalnız kendi bağlantımız kapanır; başka bir Remote Play
         *  uygulamasına (PS Remote Play) dokunulmaz. */
        fun closingLine(why: String) = "PS5 oturumu: CouchSubs kendi PS5 bağlantısını kapatıyor ($why)"
    }

    /**
     * Kayıtlı PS5'i kayıtlı adreste ya da (adresi değiştiyse) ağda kimliğiyle bulur; kayıt değişince [onConsoleMoved]. Tüm ağı
     * taramak pahalı; PS5 kapalıyken her yeniden denemede yapılmaz ([RelocateSchedule]).
     */
    private val finder = ConsoleFinder(console).also { it.onChange = onConsoleMoved }
    private val console: RegisteredConsole get() = finder.console
    private val queue = Executors.newSingleThreadScheduledExecutor { Thread(it, "CouchSubs session").apply { isDaemon = true } }
    private val policy = ReconnectPolicy()
    /** Dinlenmedeki PS5 yalnız çeviri başlarken uyandırılır (yalnız kuyrukta). */
    private val wakePolicy = WakePolicy()
    /** Bağlantı sık koparsa görüntü 720p'ye düşürülür (yalnız kuyrukta). */
    private val quality = QualityFallback()
    /** Çözücü 1080p'ye yetişemiyorsa bir kez 720p'ye geçilir (yalnız kuyrukta). */
    private val decoderFallback = DecoderFallback()
    /** Geçerli oturum bağlandı mı (yalnız kuyrukta): yalnız akış sürerken olan kopmalar sayılır. */
    private var streaming = false
    /** Bağlıyken görüntü gelmezse oturum yeniden kurulur. */
    private val watchdog = PictureWatchdog()
    /** PS5'teki Uzaktan Oynatma çöktüyse en çok iki kez yeniden denenir (yalnız kuyrukta). */
    private val crashLimit = CrashRetryLimit()
    /** PS5 akışı kendisi kapattıysa en çok bir kez; ağ kopmasında PS5 ağa dönene kadar (en çok 15 dk) yeniden denenir (yalnız kuyrukta). */
    private val retryLimit = ReconnectLimit()
    private val stateLock = Any()
    private var running = false
    private var generation = 0
    /** Son aramanın sonucu ve "bulunamadı" etiketi (yalnız kuyrukta). */
    private val search = ConsoleSearchState()

    /** Yalnız kuyrukta okunur/yazılır. */
    private var native = 0L
    private var nativeGeneration = 0

    override fun start() {
        val current = bump(true)
        queue.execute {
            policy.reset()
            wakePolicy.reset()
            watchdog.reset()
            crashLimit.reset()
            retryLimit.reset()
            search.reset()
            connect(current)
        }
    }

    /** Bloklamaz: oturum arka planda kapatılır. */
    fun stop() {
        bump(false)
        queue.execute { closeNative("çeviri durdu") }
    }

    override fun dispose() {
        stop()
        queue.execute { queue.shutdown() }
    }

    /** Ağ değiştiğinde uygulama çağırır. */
    fun reconnectNow() {
        if (!isRunning) return
        val current = bump(true)
        queue.execute {
            closeNative("uyku ya da ağ değişti; yeniden bağlanılıyor")
            policy.reset()
            watchdog.reset()
            crashLimit.reset()
            retryLimit.reset()
            connect(current)
        }
    }

    /** Çözücüden gelen kare sayısı (tanı: görüntü geliyor mu). */
    @Volatile override var framesReceived = 0L
        private set

    private val isRunning get() = synchronized(stateLock) { running }

    private fun bump(value: Boolean) = synchronized(stateLock) {
        running = value
        gaveUp = false
        ++generation
    }

    /**
     * Oturum yeniden denemeyi kendisi bıraktı mı (görüntü hiç gelmiyor, PS5'te Uzaktan Oynatma çöktü, kayıt ya da giriş
     * şifresi geçersiz); [reconnectNow] o zaman bir şey yapmaz, hizmet yeni oturum açmalıdır (Mac/iPhone ile aynı).
     */
    override val hasGivenUp: Boolean get() = synchronized(stateLock) { gaveUp }

    /** Bağlanırken son adım (kuyrukta yazılır, her iş parçacığından okunur). */
    override val connectStep: com.couchsubs.mobile.core.ConnectStep? get() = step
    @Volatile private var step: com.couchsubs.mobile.core.ConnectStep? = null
    private var gaveUp = false

    /** Yeniden deneme bırakılır ([stop]'tan farkı: kullanıcı durdurmadı). */
    private fun giveUp() = synchronized(stateLock) {
        bump(false)
        gaveUp = true
    }

    private fun isCurrent(value: Int) = synchronized(stateLock) { running && generation == value }

    private fun connect(current: Int) {
        if (!isCurrent(current) || native != 0L) return
        emit(SessionState.Connecting)
        // Kayıtlı adreste yanıt yoksa ya da başka bir PS5 yanıt verirse (aynı evde iki PS5, modem adresleri değiştirmiş;
        // GitHub #425) kayıtlı PS5 ağda kimliğiyle (eski kayıtta adıyla) aranır. Bulunamazsa ve kayıtlı adreste yanıt veren
        // PS5'in başka bir PS5 olduğu kimlikten belli değilse eskisi gibi o adrese bağlanılır.
        val located = finder.locate()
        val info = located.info
            ?: located.atHost?.takeIf { console.hostId == null || it.hostId == null }
        if (search.searched(answered = info != null)) {
            val text = "PS5 aranıyor: art arda ${search.unanswered}. yanıtsız arama; bu cihaz: ${DeviceDiagnostics.line()}"
            Log.w(TAG, text)
            Backend.breadcrumb(text)
        }
        val action = wakePolicy.action(info?.isAwake)
        step = when {
            info == null -> com.couchsubs.mobile.core.ConnectStep.NO_ANSWER
            action == WakePolicy.Action.WAKE -> com.couchsubs.mobile.core.ConnectStep.WAKING
            else -> com.couchsubs.mobile.core.ConnectStep.OPENING
        }
        Log.i(TAG, if (info == null) "PS5 ${console.host} aramaya yanıt vermedi, yine de bağlanılıyor"
            else "PS5 ${info.name} ${info.host} " + when {
                info.isAwake -> "uyanık"
                action == WakePolicy.Action.WAKE -> "dinlenmede, uyandırılıyor"
                else -> "dinlenmede, açılması bekleniyor"
            })
        when (action) {
            WakePolicy.Action.CONNECT -> openSession(current)
            WakePolicy.Action.WAKE -> {
                try {
                    ConsoleDiscovery.wake(console)
                } catch (error: Exception) {
                    Log.w(TAG, "wake: ${error.message}")
                }
                waitForWake(current, System.currentTimeMillis() + 20_000)
            }
            // Kullanıcı PS5'i kapattı: yeniden açılmaz; aralıklı bakılır, PS5 açılınca bağlanılır.
            WakePolicy.Action.WAIT_UNTIL_ON ->
                scheduleReconnect(current, SessionState.Disconnected(DisconnectKind.CONSOLE_ASLEEP))
        }
    }

    private fun waitForWake(current: Int, deadline: Long) {
        queue.schedule({
            if (!isCurrent(current)) return@schedule
            val atHost = ConsoleDiscovery.discover(console.host, 2000, listOf(console.kind))
            when {
                atHost.any { it.isAwake } -> {
                    step = com.couchsubs.mobile.core.ConnectStep.OPENING
                    openSession(current)
                }
                // Kayıtlı adreste hiç yanıt yok: uyanan PS5 yeni adres almış olabilir (modem yeniden başladı); ağda kimliğiyle
                // bulunduysa oraya bağlanılır.
                atHost.isEmpty() && finder.relocate()?.let { it.isAwake && it.host == console.host } == true -> {
                    step = com.couchsubs.mobile.core.ConnectStep.OPENING
                    openSession(current)
                }
                System.currentTimeMillis() < deadline -> waitForWake(current, deadline)
                else -> scheduleReconnect(current, SessionState.Disconnected(DisconnectKind.CONSOLE_ASLEEP))
            }
        }, 2, TimeUnit.SECONDS)
    }

    private fun openSession(current: Int) {
        if (!isCurrent(current) || native != 0L) return
        var described = false
        // Çözücünün çıkış iş parçacığından gelir. Kare Java'nın arabelleğindedir (Image.getPlanes yok): okunamayan
        // kare yerel tarafta atlanır, burada JNI'yi durduracak bir çağrı kalmadı.
        val frames = NativeFrameListener { buffer, frameWidth, frameHeight, rowStride, colorFormat, chroma ->
            framesReceived++
            watchdog.picture(SystemClock.elapsedRealtime())
            if (!described) {
                described = true
                val text = "PS5: ilk kare ${frameWidth}x$frameHeight biçim 0x${Integer.toHexString(colorFormat)}"
                Log.i(TAG, text)
                Backend.breadcrumb(text)
            }
            try {
                onFrame(VideoFrame(buffer, frameWidth, frameHeight, rowStride, colorFormat,
                    if (chroma) ChromaPlanes.after(buffer, frameWidth, frameHeight) else null))
            } catch (error: RuntimeException) {
                Log.e(TAG, "frame handler", error)
            }
        }
        val outcome = NativeOutcome()
        val listener = NativeSessionListener { type, reason, text -> handle(type, reason, text, current) }
        val c = console
        val swapDecoder = watchdog.swapDecoder
        if (swapDecoder) Backend.breadcrumb("PS5: önceki oturumda görüntü gelmedi; öbür çözücü türüyle deneniyor")
        // Bağlantı sık koptuysa 720p (yerel taraf yüksekliğe göre 720p ön ayarını seçer).
        val low = quality.lowered && height > 720
        val ptr = NativeBridge.sessionStart(c.host, c.registKey, c.morning, accountId, if (low) 1280 else width,
            if (low) 720 else height, c.kind == ConsoleKind.PS5, frames,
            swapDecoder, listener, outcome)
        if (ptr == 0L) {
            Log.w(TAG, "PS5 oturumu başlatılamadı (${c.host}): ${outcome.errors}")
            scheduleReconnect(current, SessionState.Disconnected(DisconnectKind.OTHER, outcome.errorLines.lastOrNull() ?: "session could not be started"))
            return
        }
        native = ptr
        nativeGeneration = current
    }

    /**
     * Oturumu kapatır (join içerir; yalnız kuyrukta, asla yerel geri çağrıdan değil). Kapatılan her oturum nedeniyle
     * günlüğe yazılır (Windows ve Mac/iPhone'daki closingLine ile aynı).
     */
    private fun closeNative(why: String) {
        streaming = false
        val ptr = native
        if (ptr != 0L) {
            native = 0L
            val line = closingLine(why)
            Log.i(TAG, line)
            Backend.breadcrumb(line)
            // Çözücünün çıkış iş parçacığını da bekler: dönünce [onFrame] bir daha çağrılmaz.
            NativeBridge.sessionStop(ptr)
        }
        // Kapanırken gelen son kare bekçiyi yeniden kurmasın diye durdurmadan sonra.
        watchdog.ended()
    }

    /** libchiaki'nin iş parçacığından çağrılır. */
    private fun handle(type: Int, reason: Int, text: String?, eventGeneration: Int) {
        when (type) {
            NativeBridge.EVENT_CONNECTED -> queue.execute {
                if (nativeGeneration != eventGeneration || native == 0L) return@execute
                policy.connected(SystemClock.elapsedRealtime())
                wakePolicy.streamed()
                crashLimit.reset()
                retryLimit.cameBackLine(SystemClock.elapsedRealtime())?.let { line ->
                    Log.i(TAG, line)
                    Backend.breadcrumb(line)
                }
                retryLimit.connected(SystemClock.elapsedRealtime())
                search.connected()
                streaming = true
                decoderFallback.reset()
                watchdog.connected(SystemClock.elapsedRealtime())
                emit(SessionState.Streaming)
                scheduleWatch(eventGeneration)
            }
            // libchiaki olayı kilit tutarken verir; şifre kuyrukta gönderilir.
            NativeBridge.EVENT_LOGIN_PIN -> {
                val reply = LoginPasscode.reply(loginPasscode, incorrect = reason == 1)
                queue.execute {
                    if (nativeGeneration != eventGeneration || native == 0L) return@execute
                    when (reply) {
                        is LoginPasscode.Reply.Send -> {
                            Log.i(TAG, "PS5 giriş şifresi istedi; Ayarlar'daki şifre gönderiliyor")
                            NativeBridge.sessionSetLoginPin(native, reply.pin)
                        }
                        // Şifre yok ya da yanlış: yeniden denemek aynı yere çıkar.
                        is LoginPasscode.Reply.Stop -> {
                            giveUp()
                            closeNative("PS5 giriş şifresi yok ya da yanlış")
                            emit(SessionState.Disconnected(reply.kind))
                        }
                    }
                }
            }
            NativeBridge.EVENT_QUIT -> {
                val general = DisconnectKind.fromNative(reason)
                queue.execute {
                    if (nativeGeneration != eventGeneration || native == 0L) return@execute
                    // "Unknown Session Request Error": asıl neden libchiaki'nin hata satırlarındadır (iPhone ve Mac ile aynı).
                    // Satırlarda neden yoksa PS5 oturumu başlatmamıştır: anlamsız İngilizce metin yerine REJECTED.
                    val hint = if (general == DisconnectKind.OTHER && text?.contains("Session Request", ignoreCase = true) == true)
                        DisconnectKind.sessionRequestHint(NativeBridge.sessionErrors(native)?.split('\n').orEmpty())
                        else null
                    val state = hint
                        ?: if (general == DisconnectKind.OTHER && text == DisconnectKind.UNKNOWN_SESSION_REQUEST)
                            SessionState.Disconnected(DisconnectKind.REJECTED)
                        // Ağ kopmasının metni (yamadaki "Takion closed: …") ekranda gösterilmez (Mac/iPhone ve Windows'ta da yok).
                        else SessionState.Disconnected(general, if (general == DisconnectKind.NETWORK) null else text)
                    val kind = state.kind
                    Log.i(TAG, "Oturum kapandı: $kind ${state.detail.orEmpty()} $text")
                    DisconnectKind.takionClosedLine(kind, text)?.let {
                        Log.i(TAG, it)
                        Backend.breadcrumb(it)
                    }
                    // Bekçi değil libchiaki kapattı (PS5 ya da ağ); görüntünün son ana kadar gelip gelmediği nedeni ayırır.
                    watchdog.summary(SystemClock.elapsedRealtime())?.let {
                        val note = "PS5 oturumunu libchiaki kapattı ($kind); $it"
                        Log.i(TAG, note)
                        Backend.breadcrumb(note)
                    }
                    if (kind == DisconnectKind.CONSOLE_CLOSED) {
                        val note = "PS5 Uzaktan Oynatma'yı kendisi kapattı (PS5'in nedeni: \"${text.orEmpty()}\"); ağ kopması değil, " +
                            "çoğunlukla PS5'te kullanıcı değişince olur"
                        Log.i(TAG, note)
                        Backend.breadcrumb(note)
                    }
                    val wasStreaming = streaming
                    closeNative("PS5 ya da ağ oturumu kapattı")
                    policy.ended(SystemClock.elapsedRealtime())
                    if (wasStreaming && QualityFallback.countsAsDrop(kind)) noteDrop()
                    if (kind == DisconnectKind.REGISTRATION_INVALID) {
                        // Kayıt geçersiz: yeniden denemek aynı yere çıkar (eskiden sonsuza kadar "Yeniden bağlanılıyor…").
                        giveUp()
                        emit(SessionState.Disconnected(kind, text))
                        return@execute
                    }
                    if (kind == DisconnectKind.CONSOLE_RP_CRASHED) {
                        val retry = crashLimit.crashed()
                        val note = "PS5'teki Uzaktan Oynatma çöktü (art arda ${crashLimit.crashes}); " +
                            if (retry) "yeniden deneniyor" else "yeniden bağlanma bırakıldı, PS5 tamamen kapatılıp açılmalı"
                        Log.w(TAG, note)
                        Backend.breadcrumb(note)
                        if (!retry) {
                            // PS5 kapatılıp açılmadan her deneme aynı yanıtı alır (eskiden sonsuz "yeniden bağlanılıyor").
                            giveUp()
                            emit(SessionState.Disconnected(kind))
                            return@execute
                        }
                    }
                    // PS5'in adresi TCP bağlantısını reddetti: PS5 yeni uyanıyor olabilir ya da adres başka bir cihaza geçmiş
                    // olabilir. Bir sonraki denemede beklemeden ağda da aranır (eşlemeyi yenilemek bunu çözmez).
                    // Akış sürerken koptuysa da ilk yeniden denemede beklemeden aranır (PS5 ya da modem yeniden başlamış olabilir).
                    if (kind == DisconnectKind.REFUSED || wasStreaming) finder.connectionFailed()
                    scheduleReconnect(eventGeneration, state)
                }
            }
        }
    }

    /**
     * Bağlıyken saniyede bir bakılır: görüntü [PictureWatchdog.STALL_AFTER_MS]'den uzun süredir gelmiyorsa bağlantı açık
     * görünse de oturum kapatılıp yeniden kurulur (bkz. [PictureWatchdog]).
     */
    private fun scheduleWatch(sessionGeneration: Int) {
        try {
            queue.schedule({
                if (nativeGeneration != sessionGeneration || native == 0L || !isCurrent(sessionGeneration)) return@schedule
                val gap = watchdog.stalledMs(SystemClock.elapsedRealtime())
                if (gap == null) {
                    if (decoderFallsBehind(sessionGeneration)) return@schedule
                    scheduleWatch(sessionGeneration)
                    return@schedule
                }
                val next = watchdog.stalled()
                val streak = watchdog.noPictureStreak
                val text = "PS5: ${gap / 1000} sn'dir görüntü yok (bağlantı açık, kare $framesReceived, " +
                    "art arda görüntüsüz oturum $streak); oturumu görüntü bekçisi kapatıyor: ${next.name}; " +
                    watchdog.summary(SystemClock.elapsedRealtime()).orEmpty()
                Log.w(TAG, text)
                Backend.breadcrumb(text)
                Telemetry.event("no_picture", "next" to next.name.lowercase(), "streak" to streak, "frames" to framesReceived)
                closeNative("görüntü gelmiyor; oturum yeniden kuruluyor")
                policy.ended(SystemClock.elapsedRealtime())
                noteDrop()
                if (next == PictureWatchdog.Next.GIVE_UP) {
                    // İki çözücü türüyle de görüntü gelmedi: sonsuz "yeniden bağlanılıyor" döngüsü yerine dur ve söyle.
                    giveUp()
                    Backend.recordError(NoPictureException(text))
                    emit(SessionState.Disconnected(DisconnectKind.NO_PICTURE, PictureWatchdog.REASON))
                    return@schedule
                }
                scheduleReconnect(sessionGeneration, SessionState.Disconnected(DisconnectKind.OTHER, PictureWatchdog.REASON))
            }, 1, TimeUnit.SECONDS)
        } catch (error: java.util.concurrent.RejectedExecutionException) {
            // Oturum kapatıldı (dispose); bakacak bir şey yok.
        }
    }

    /**
     * libchiaki'nin son kare özetine bakar (yalnız kuyrukta): çözücü 1080p'ye yetişemiyorsa ([DecoderFallback]) 720p istenir
     * ve oturum bir kez yeniden kurulur. Yeniden kurulduysa true.
     */
    private fun decoderFallsBehind(current: Int): Boolean {
        val line = NativeBridge.sessionVideoStats(native) ?: return false
        val stats = DecoderFallback.parse(line) ?: return false
        if (quality.lowered || height <= 720) return false
        val verdict = decoderFallback.report(stats, SystemClock.elapsedRealtime()) ?: return false
        quality.lower()
        val text = DecoderFallback.line(verdict)
        Log.w(TAG, text)
        Backend.breadcrumb(text)
        closeNative("çözücü yetişemiyor; oturum 720p ile yeniden kuruluyor")
        connect(current)
        return true
    }

    /** Akış sürerken bağlantı koptu: sık oluyorsa sonraki oturumlar 720p açılır. */
    private fun noteDrop() {
        if (!quality.dropped(SystemClock.elapsedRealtime())) return
        val text = "PS5 bağlantısı ${QualityFallback.WINDOW_MS / 60_000} dk içinde ${QualityFallback.DROPS_TO_LOWER} kez koptu; " +
            "görüntü 720p'ye düşürülüyor (daha az bant genişliği)"
        Log.w(TAG, text)
        Backend.breadcrumb(text)
    }

    private fun scheduleReconnect(current: Int, state: SessionState.Disconnected) {
        NetworkLoad.shared.retry()
        // Ağ hatasıyla düştüyse ve PS5 aramaya da yanıt vermediyse neden "bulunamadı"dır.
        val classified = search.classify(state, console.host)
        val now = SystemClock.elapsedRealtime()
        when (val step = retryLimit.next(classified, isCurrent(current), policy.nextDelaySeconds(inUse = state.kind == DisconnectKind.IN_USE), now)) {
            // Çeviri durduruldu ya da yeni oturum açıldı: deneme kurulmaz.
            ReconnectLimit.Step.Cancelled -> emit(classified)
            is ReconnectLimit.Step.Stop -> {
                // PS5 kapattı ya da ağ denemeleri bitti: sınırsız döngü yerine dur, nedeni ve "Yeniden bağlan"ı göster (GitHub #353).
                val text = "PS5 oturumu: yeniden bağlanma durduruldu (${step.kind}; PS5 kapattı ${retryLimit.consoleClosed}, " +
                    "ağ ${retryLimit.networkFailures} kez, ${retryLimit.waitedSeconds(now)} sn)"
                Log.w(TAG, text)
                Backend.breadcrumb(text)
                giveUp()
                emit(SessionState.Disconnected(step.kind))
            }
            is ReconnectLimit.Step.Retry -> {
                emit(step.shown)
                // Kopmanın nedeni ve kaçıncı sessiz deneme olduğu tek satırda (Mac/iPhone ve Windows'ta aynı biçim).
                val text = if (step.waiting) {
                    ReconnectLimit.waitingLine(classified.kind.toString(), retryLimit.networkFailures, step.delay, retryLimit.waitedSeconds(now))
                } else {
                    "PS5 oturumu: kopma nedeni ${classified.kind}; sessiz yeniden bağlanma (ağ ${retryLimit.networkFailures}/" +
                        "${ReconnectLimit.MAX_NETWORK_RETRIES}, PS5 kapattı ${retryLimit.consoleClosed}/${ReconnectLimit.MAX_CONSOLE_CLOSED_RETRIES}): " +
                        "${step.delay} sn sonra yeniden denenecek"
                }
                Log.i(TAG, text)
                Backend.breadcrumb(text)
                queue.schedule({ connect(current) }, step.delay.toLong(), TimeUnit.SECONDS)
            }
        }
    }

    private fun emit(state: SessionState) {
        try {
            onState(state)
        } catch (error: RuntimeException) {
            Log.e(TAG, "state handler", error)
        }
    }
}
