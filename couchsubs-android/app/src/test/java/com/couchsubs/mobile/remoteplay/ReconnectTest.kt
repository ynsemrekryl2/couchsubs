// SPDX-License-Identifier: AGPL-3.0-only
package com.couchsubs.mobile.remoteplay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectTest {
    /** PS5 oturumu birkaç saniyede düşürüyorsa aralık sıfırlanmaz; uzun süren oturumdan sonra baştan başlar (Mac ve Windows ile aynı). */
    @Test
    fun shortSessionsKeepBackingOff() {
        val policy = ReconnectPolicy()
        assertEquals(2, policy.nextDelaySeconds())
        policy.connected(10_000)
        policy.ended(14_000)
        // Bağlı oturum kopunca PS5 eski oturumu bıraksın diye en az 8 sn.
        assertEquals(8, policy.nextDelaySeconds())
        policy.connected(20_000)
        policy.ended(20_000 + ReconnectPolicy.STABLE_AFTER_MS)
        assertEquals(8, policy.nextDelaySeconds())
        // Bağlanamayan denemeler büyümeye devam eder.
        assertEquals(16, policy.nextDelaySeconds())
    }

    /** Redmi Pad, iPad: birer dakika süren oturumlar aralığı sıfırlıyor, her dakika bağlanıp kopuyordu. */
    @Test
    fun minuteLongSessionsKeepBackingOff() {
        val policy = ReconnectPolicy()
        val delays = List(4) { round ->
            val connected = round * 1_000_000L
            policy.connected(connected)
            policy.ended(connected + 90_000)
            policy.nextDelaySeconds()
        }
        assertEquals(listOf(8, 16, 32, 60), delays)
    }

    /** Üç dört dakikada bir kopan ağda bekleme büyümez (5 dk kuralında 8, 16, 32, 60 sn diye büyüyüp 60 sn'de kalıyordu). */
    @Test
    fun sessionsOfAFewMinutesRetryAfterEightSeconds() {
        val policy = ReconnectPolicy()
        val delays = List(4) { round ->
            val connected = round * 1_000_000L
            policy.connected(connected)
            policy.ended(connected + 180_000)
            policy.nextDelaySeconds()
        }
        assertEquals(listOf(8, 8, 8, 8), delays)
    }

    @Test
    fun backoffDoublesUpToSixtySeconds() {
        val policy = ReconnectPolicy()
        assertEquals(listOf(2, 4, 8, 16, 32, 60, 60), List(7) { policy.nextDelaySeconds() })
    }

    @Test
    fun inUseWaitsAtLeastEightSeconds() {
        val policy = ReconnectPolicy()
        assertEquals(listOf(8, 16, 32), List(3) { policy.nextDelaySeconds(inUse = true) })
    }

    /** Kablosuz ağda akış sık kopuyordu (GitHub #388, #401): on dakikada iki kopmadan sonra 720p istenir. */
    @Test
    fun twoDropsWithinWindowLowerTo720p() {
        val quality = QualityFallback()
        assertFalse(quality.dropped(0))
        assertFalse(quality.lowered)
        assertTrue(quality.dropped(120_000))
        assertTrue(quality.lowered)
        assertFalse(quality.dropped(130_000))
        assertTrue(quality.lowered)
    }

    @Test
    fun dropsFarApartKeep1080p() {
        val quality = QualityFallback()
        assertFalse(quality.dropped(0))
        assertFalse(quality.dropped(QualityFallback.WINDOW_MS + 1))
        assertFalse(quality.dropped(2 * QualityFallback.WINDOW_MS + 2))
        assertFalse(quality.lowered)
    }

    /** CS-55WBMD (Galaxy S7 Edge, yazılım çözücü): 150 karenin ~50'si çözücüce reddediliyor, FEC kaybı yok. */
    private fun statsLine(elapsed: Int, frames: Int, refused: Int, fec: Int = 0) =
        "Video in the last $elapsed ms: $frames frames, ${frames - refused - 45} delivered, $fec FEC failed, " +
            "0 skipped waiting for IDR, 45 missing reference, $refused refused by decoder, 99 corrupt reports, 0 IDR requests, 0 IDR received"

    @Test
    fun statsLineIsParsed() {
        val stats = DecoderFallback.parse("12-09 22:46:46.975 I CouchSubsChiaki: " + statsLine(5005, 150, 54))
        assertEquals(DecoderFallback.VideoStats(5005, 150, 51, 0, 54), stats)
        assertEquals(null, DecoderFallback.parse("Missing reference frame 5890 for decoding frame 5891"))
    }

    @Test
    fun decoderThatRefusesFramesSwitchesTo720pOnce() {
        val fallback = DecoderFallback()
        assertEquals(null, fallback.report(DecoderFallback.parse(statsLine(5005, 150, 54))!!, 5_005))
        val verdict = fallback.report(DecoderFallback.parse(statsLine(5033, 151, 38))!!, 10_040)
        assertEquals(DecoderFallback.Verdict(92, 301), verdict)
        assertEquals("PS5: çözücü yetişemiyor (92/301 kare reddedildi), 720p'ye geçiliyor", DecoderFallback.line(verdict!!))
        assertTrue(fallback.switched)
        // Oturum başına bir kez: sonraki kötü pencereler yeniden geçiş istemez.
        fallback.reset()
        assertEquals(null, fallback.report(DecoderFallback.parse(statsLine(5000, 150, 60))!!, 20_000))
        assertEquals(null, fallback.report(DecoderFallback.parse(statsLine(5000, 150, 60))!!, 25_000))
    }

    @Test
    fun networkLossOrFewRefusalsKeep1080p() {
        // FEC kaybı yüksek: sorun ağ, kopma kuralına kalır.
        val lossy = DecoderFallback()
        lossy.report(DecoderFallback.VideoStats(5000, 150, 60, 10, 50), 5_000)
        assertEquals(null, lossy.report(DecoderFallback.VideoStats(5000, 150, 60, 10, 50), 10_000))
        // %20 ve altı ret geçiş yapmaz.
        val mild = DecoderFallback()
        mild.report(DecoderFallback.VideoStats(5000, 150, 120, 0, 30), 5_000)
        assertEquals(null, mild.report(DecoderFallback.VideoStats(5000, 150, 120, 0, 30), 10_000))
        assertFalse(mild.switched)
    }

    @Test
    fun shortOrSeparatedBadSpellsKeep1080p() {
        val fallback = DecoderFallback()
        // Tek 5 sn'lik kötü pencere yetmez.
        assertEquals(null, fallback.report(DecoderFallback.VideoStats(5000, 150, 50, 0, 60), 5_000))
        // Arada sağlıklı (yazılmamış) süre: pencere baştan başlar.
        assertEquals(null, fallback.report(DecoderFallback.VideoStats(5000, 150, 50, 0, 60), 30_000))
        // Yeni oturum: önceki oturumun sayıları sayılmaz.
        fallback.reset()
        assertEquals(null, fallback.report(DecoderFallback.VideoStats(5000, 150, 50, 0, 60), 35_000))
        assertFalse(fallback.switched)
        // Neredeyse hiç kare yok: görüntü bekçisinin işi.
        val starved = DecoderFallback()
        starved.report(DecoderFallback.VideoStats(5000, 20, 5, 0, 15), 5_000)
        assertEquals(null, starved.report(DecoderFallback.VideoStats(5000, 20, 5, 0, 15), 10_000))
    }

    @Test
    fun decoderFallbackLowersQualityOnlyOnce() {
        val quality = QualityFallback()
        assertTrue(quality.lower())
        assertTrue(quality.lowered)
        assertFalse(quality.lower())
        assertFalse(quality.dropped(0))
    }

    @Test
    fun onlyNetworkLikeDropsCount() {
        assertTrue(QualityFallback.countsAsDrop(DisconnectKind.NETWORK))
        assertTrue(QualityFallback.countsAsDrop(DisconnectKind.OTHER))
        for (kind in listOf(DisconnectKind.IN_USE, DisconnectKind.REJECTED, DisconnectKind.REGISTRATION_INVALID, DisconnectKind.STOPPED))
            assertFalse(QualityFallback.countsAsDrop(kind))
    }

    /** 0x80108b26: PS5 bu cihazın eşlemesini bulamadı (yeniden eşlenmeli); 0x80108b12: PS5'te Uzaktan Oynatma kapalı (GitHub #9). */
    @Test
    fun knownApplicationReasonsAreClassified() {
        assertEquals(DisconnectKind.REGISTRATION_INVALID,
            DisconnectKind.sessionRequestHint("Reported Application Reason: 0x80108b26 (unknown)")?.kind)
        assertEquals(SessionState.Disconnected(DisconnectKind.REJECTED, DisconnectKind.REMOTE_PLAY_DISABLED),
            DisconnectKind.sessionRequestHint("Reported Application Reason: 0x80108b12 (unknown)"))
    }

    /**
     * GitHub #1752 (CS-A246EU): PS5 UDP kapısını kapatınca Takion'un okuma iş parçacığı biter; yama oturumu hemen ağ
     * kopmasıyla kapatır ve nedeni yazar. Ağ kopması sayılır, günlüğe tek Türkçe satır yazılır (Mac/iPhone, Windows ile aynı).
     */
    @Test
    fun takionClosedIsANetworkDropWithItsOwnLogLine() {
        val kind = DisconnectKind.fromNative(NativeBridge.QUIT_NETWORK)
        assertEquals(DisconnectKind.NETWORK, kind)
        assertTrue(QualityFallback.countsAsDrop(kind))
        assertEquals("PS5 akışı kapattı (Connection refused), hemen yeniden bağlanılıyor",
            DisconnectKind.takionClosedLine(kind, "Takion closed: Connection refused"))
        assertEquals("PS5 akışı kapattı (Connection refused), hemen yeniden bağlanılıyor",
            DisconnectKind.takionClosedLine(kind, "Takion closed: 10054"))
        assertEquals("PS5 akışı kesildi (Network is unreachable), hemen yeniden bağlanılıyor",
            DisconnectKind.takionClosedLine(kind, "Takion closed: Network is unreachable"))
        assertNull(DisconnectKind.takionClosedLine(kind, null))
        assertNull(DisconnectKind.takionClosedLine(kind, "Takion closed: "))
        assertNull(DisconnectKind.takionClosedLine(DisconnectKind.CONSOLE_CLOSED, "Takion closed: Connection refused"))
    }

    /**
     * X, 21 Kas: oyun sırasında PS5'te ana hesaba geçince PS5 akışı kendisi kapatıyor. Ağ kopması değildir: ayrı neden,
     * 720p'ye düşürme sayılmaz, PS5 aramaya yanıt vermese de "bulunamadı"ya çevrilmez.
     */
    @Test
    fun consoleClosedStreamIsNotANetworkDrop() {
        assertEquals(DisconnectKind.CONSOLE_CLOSED, DisconnectKind.fromNative(NativeBridge.QUIT_CONSOLE_CLOSED))
        assertFalse(QualityFallback.countsAsDrop(DisconnectKind.CONSOLE_CLOSED))
        val closed = SessionState.Disconnected(DisconnectKind.CONSOLE_CLOSED, "Client disconnected")
        assertEquals(closed, ConsoleSearchState().classify(closed, "192.168.1.70"))
    }

    /** GitHub #519: PS5'teki Uzaktan Oynatma çöktüyse İngilizce libchiaki metni (OTHER) değil, ayrı bir neden. */
    @Test
    fun consoleRemotePlayCrashIsItsOwnKind() {
        assertEquals(DisconnectKind.CONSOLE_RP_CRASHED, DisconnectKind.fromNative(NativeBridge.QUIT_RP_CRASHED))
        assertEquals(DisconnectKind.STOPPED, DisconnectKind.fromNative(NativeBridge.QUIT_STOPPED))
        assertEquals(DisconnectKind.IN_USE, DisconnectKind.fromNative(NativeBridge.QUIT_IN_USE))
        assertEquals(DisconnectKind.REFUSED, DisconnectKind.fromNative(NativeBridge.QUIT_REFUSED))
        assertEquals(DisconnectKind.NETWORK, DisconnectKind.fromNative(NativeBridge.QUIT_NETWORK))
        assertEquals(DisconnectKind.OTHER, DisconnectKind.fromNative(NativeBridge.QUIT_OTHER))
        // TCP reddi eşleme sorunu değildir; yalnız PSN eşlemesinin reddi yeniden eşleme ister.
        assertEquals(DisconnectKind.REGISTRATION_INVALID, DisconnectKind.fromNative(NativeBridge.QUIT_PSN_REGIST_FAILED))
        // 720p'ye düşürme nedeni değildir.
        assertFalse(QualityFallback.countsAsDrop(DisconnectKind.CONSOLE_RP_CRASHED))
    }

    /** GitHub #519: PS5 çöktü dedikçe sonsuza kadar yeniden bağlanmak yerine iki denemeden sonra durulur. */
    @Test
    fun consoleRemotePlayCrashStopsAfterTwoRetries() {
        val limit = CrashRetryLimit()
        assertEquals(2, CrashRetryLimit.MAX_RETRIES)
        assertTrue(limit.crashed())
        assertTrue(limit.crashed())
        assertFalse(limit.crashed())
        assertFalse(limit.crashed())
        assertEquals(4, limit.crashes)
        // Çeviri yeniden başlatılınca, ağ değişince ya da bağlanınca sayaç baştan.
        limit.reset()
        assertEquals(0, limit.crashes)
        assertTrue(limit.crashed())
    }

    /** GitHub #353: PS5 akışı kendisi kapattı (ikinci hesap PS5'te seçildi) → en çok bir yeniden deneme, sonra dur. */
    @Test
    fun consoleClosedRetriesOnceThenStops() {
        val limit = ReconnectLimit()
        assertEquals(1, ReconnectLimit.MAX_CONSOLE_CLOSED_RETRIES)
        val closed = DisconnectKind.fromNative(NativeBridge.QUIT_CONSOLE_CLOSED)
        limit.connected(1_000)
        assertNull(limit.ended(closed, 21_000))          // 1. kapatma: bir kez yeniden dene
        limit.connected(41_000)                           // yeniden bağlandı, kısa sürdü
        assertEquals(DisconnectKind.CONSOLE_CLOSED_REPEATEDLY, limit.ended(DisconnectKind.CONSOLE_CLOSED, 61_000))
    }

    /**
     * Ağ kopmasında beş hızlı denemeden sonra durulmaz (GitHub #1590, #1592: PS5 Wi-Fi'dan düşünce 3-10 dk sonra dönüyor);
     * ilk ağ hatasından [ReconnectLimit.NETWORK_GIVE_UP_AFTER_MS] geçene kadar denenir, sonra "Yeniden bağlan".
     */
    @Test
    fun networkDropsKeepRetryingUntilGiveUpTime() {
        val limit = ReconnectLimit()
        val giveUp = ReconnectLimit.NETWORK_GIVE_UP_AFTER_MS
        assertEquals(5, ReconnectLimit.MAX_NETWORK_RETRIES)
        assertTrue(giveUp >= 10 * 60_000L)
        for (kind in listOf(DisconnectKind.NETWORK, DisconnectKind.NOT_FOUND, DisconnectKind.REFUSED, DisconnectKind.OTHER,
                DisconnectKind.fromNative(NativeBridge.QUIT_NETWORK))) assertNull(limit.ended(kind, 0))
        assertFalse(limit.isWaiting)
        // Altıncı hata: eskiden durulurdu; şimdi uzun bekleme başlar.
        assertNull(limit.ended(DisconnectKind.NOT_FOUND, 60_000))
        assertTrue(limit.isWaiting)
        var at = 90_000L
        while (at < giveUp) {
            assertNull(limit.ended(DisconnectKind.NOT_FOUND, at))
            at += 30_000
        }
        assertEquals(DisconnectKind.RECONNECT_GAVE_UP, limit.ended(DisconnectKind.NETWORK, giveUp))
    }

    /** Uzun beklemede ana ekran "PS5'e ulaşılamıyor" (UNREACHABLE) der, bekleme en çok 30 sn'dir. */
    @Test
    fun waitingStepShowsUnreachableAndCapsDelay() {
        val limit = ReconnectLimit()
        val policy = ReconnectPolicy()
        val steps = (0 until 12).map { i ->
            limit.next(SessionState.Disconnected(DisconnectKind.NOT_FOUND, "192.168.1.188"), true, policy.nextDelaySeconds(), i * 30_000L)
                as ReconnectLimit.Step.Retry
        }
        assertEquals(listOf(2, 4, 8, 16, 30, 30, 30, 30, 30, 30, 30, 30), steps.map { it.delay })
        assertEquals(steps.indices.map { it >= ReconnectLimit.MAX_NETWORK_RETRIES }, steps.map { it.waiting })
        assertEquals(SessionState.Disconnected(DisconnectKind.NOT_FOUND, "192.168.1.188"), steps[0].shown)
        assertEquals(DisconnectKind.UNREACHABLE, steps[5].shown.kind)
        assertEquals(DisconnectKind.UNREACHABLE, steps[11].shown.kind)
    }

    /** IN_USE ağ hatası değildir: sayılmaz, "PS5'e ulaşılamıyor" denmez, bekleme 30 sn ile sınırlanmaz (eski davranış). */
    @Test
    fun inUseIsNotTreatedAsNetwork() {
        val limit = ReconnectLimit()
        repeat(6) { limit.next(SessionState.Disconnected(DisconnectKind.NETWORK), true, 2, 0) }
        assertTrue(limit.isWaiting)
        assertEquals(ReconnectLimit.Step.Retry(60, SessionState.Disconnected(DisconnectKind.IN_USE), false),
            limit.next(SessionState.Disconnected(DisconnectKind.IN_USE), true, 60, 0))
        assertEquals(ReconnectLimit.Step.Retry(8, SessionState.Disconnected(DisconnectKind.CONSOLE_CLOSED), false),
            limit.next(SessionState.Disconnected(DisconnectKind.CONSOLE_CLOSED), true, 8, 0))
        assertEquals(ReconnectLimit.Step.Stop(DisconnectKind.CONSOLE_CLOSED_REPEATEDLY),
            limit.next(SessionState.Disconnected(DisconnectKind.CONSOLE_CLOSED), true, 8, 0))
        assertEquals(6, limit.networkFailures)
        assertFalse(ReconnectLimit.isNetwork(DisconnectKind.IN_USE))
        assertFalse(ReconnectLimit.isNetwork(DisconnectKind.REGISTRATION_INVALID))
        assertTrue(ReconnectLimit.isNetwork(DisconnectKind.NOT_FOUND))
    }

    /** Kullanıcı durdurunca (ya da yeni oturum açılınca) deneme kurulmaz ve hiçbir şey sayılmaz. */
    @Test
    fun stoppedCancelsRetries() {
        val limit = ReconnectLimit()
        repeat(7) { limit.next(SessionState.Disconnected(DisconnectKind.NOT_FOUND, "x"), true, 30, 0) }
        assertEquals(ReconnectLimit.Step.Cancelled, limit.next(SessionState.Disconnected(DisconnectKind.NOT_FOUND, "x"), false, 30, 0))
        assertEquals(7, limit.networkFailures)
        limit.reset()
        assertFalse(limit.isWaiting)
        assertEquals(0, limit.waitedSeconds(0))
    }

    /** PS5 geri gelince satır yazılır ve bekleme süresi baştan sayılır; bağlan-kop döngüsü sınırsız sürmez. */
    @Test
    fun cameBackRestartsWindowButUnstableSessionsStop() {
        val limit = ReconnectLimit()
        assertNull(limit.cameBackLine(0))
        for (i in 0 until 8) assertNull(limit.ended(DisconnectKind.NOT_FOUND, i * 30_000L))
        assertEquals("PS5 geri geldi, oturum yeniden kuruldu (8 denemeden sonra, 240 sn)", limit.cameBackLine(240_000))
        // PS5 14. dakikada döndü, oturum kısa sürdü: hemen durulmaz (bekleme yeniden sayılır).
        var at = 14 * 60_000L
        repeat(ReconnectLimit.MAX_UNSTABLE_SESSIONS) {
            limit.connected(at)
            at += 30_000
            assertNull(limit.ended(DisconnectKind.NETWORK, at))
        }
        limit.connected(at)
        assertEquals(DisconnectKind.RECONNECT_GAVE_UP, limit.ended(DisconnectKind.NETWORK, at + 30_000))
    }

    @Test
    fun waitingLineFormat() {
        assertEquals("PS5 oturumu: PS5'e ulaşılamıyor (kopma nedeni notFound), yeniden deneme 7, bekleme 30 sn; 95 sn'dir deneniyor, en çok 15 dk",
            ReconnectLimit.waitingLine("notFound", 7, 30, 95))
    }

    /** PS5 kapalıyken açılması, başka cihazda kullanılırken bırakılması beklenir: bunlar sayılmaz. */
    @Test
    fun waitingReasonsAreNotCounted() {
        val limit = ReconnectLimit()
        repeat(20) {
            assertNull(limit.ended(DisconnectKind.CONSOLE_ASLEEP, 0))
            assertNull(limit.ended(DisconnectKind.IN_USE, 0))
        }
        assertEquals(0, limit.networkFailures)
        assertEquals(0, limit.consoleClosed)
    }

    /** Uzun (kararlı) oturumdan sonraki kapatma yeni sayılır; saatler sonra yine hesap değişirse bir deneme var. */
    @Test
    fun stableSessionResetsLimitCounters() {
        val limit = ReconnectLimit()
        assertNull(limit.ended(DisconnectKind.CONSOLE_CLOSED, 0))
        repeat(5) { assertNull(limit.ended(DisconnectKind.NETWORK, 0)) }
        limit.connected(0)
        assertNull(limit.ended(DisconnectKind.CONSOLE_CLOSED, ReconnectPolicy.STABLE_AFTER_MS))
        assertEquals(0, limit.networkFailures)
        assertEquals(1, limit.consoleClosed)
        // Çeviri yeniden başlayınca, ağ değişince ya da "Yeniden bağlan"a basınca sayaçlar baştan.
        assertEquals(DisconnectKind.CONSOLE_CLOSED_REPEATEDLY, limit.ended(DisconnectKind.CONSOLE_CLOSED, 0))
        limit.reset()
        assertNull(limit.ended(DisconnectKind.CONSOLE_CLOSED, 0))
    }

    /** CouchSubs kendi PS5 oturumunu kapatınca günlükte nedeniyle görünür (Windows ve Mac/iPhone ile aynı metin). */
    @Test
    fun closingLineNamesOurOwnConnectionAndTheReason() {
        assertEquals(
            "PS5 oturumu: CouchSubs kendi PS5 bağlantısını kapatıyor (çeviri durdu)",
            StreamSession.closingLine("çeviri durdu"),
        )
    }
}
