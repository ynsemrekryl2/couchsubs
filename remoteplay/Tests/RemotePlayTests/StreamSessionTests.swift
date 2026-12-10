// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import RemotePlay
import CChiaki

final class FrameThrottleTests: XCTestCase {
    func testThirtyFramesPerSecondPassAtMostFourTimes() {
        var clock = Date(timeIntervalSince1970: 0)
        var throttle = FrameThrottle(minInterval: 0.25, now: { clock })
        var passed = 0
        for _ in 0..<30 {
            if throttle.shouldPass() { passed += 1 }
            clock.addTimeInterval(1.0 / 30)
        }
        XCTAssertLessThanOrEqual(passed, 5)
        XCTAssertGreaterThanOrEqual(passed, 4)
    }
}

final class VideoSampleSizeTests: XCTestCase {
    /// iPhone 1.0.3 çökmesi: libchiaki'den eksi (üst biti dolu `size_t`) boy gelince `Data(bytes:count:)` tuzağa düşüyordu.
    func testRejectsNegativeEmptyAndHugeSizes() {
        XCTAssertFalse(StreamSession.isPlausibleSample(size: -1))
        XCTAssertFalse(StreamSession.isPlausibleSample(size: Int(bitPattern: UInt(1) << 63)))
        XCTAssertFalse(StreamSession.isPlausibleSample(size: 0))
        XCTAssertFalse(StreamSession.isPlausibleSample(size: StreamSession.maxSampleBytes + 1))
    }

    func testAcceptsRealFrames() {
        XCTAssertTrue(StreamSession.isPlausibleSample(size: 1))
        XCTAssertTrue(StreamSession.isPlausibleSample(size: 2_000_000))
    }
}

final class ReconnectPolicyTests: XCTestCase {
    func testBackoffDoublesUpToSixtySeconds() {
        var policy = ReconnectPolicy()
        XCTAssertEqual((0..<8).map { _ in policy.nextDelay() }, [2, 4, 8, 16, 32, 60, 60, 60])
    }

    func testResetStartsOver() {
        var policy = ReconnectPolicy()
        _ = policy.nextDelay(); _ = policy.nextDelay()
        policy.reset()
        XCTAssertEqual(policy.nextDelay(), 2)
    }

    /// Bağlanıp birkaç saniyede düşen oturum aralığı sıfırlamaz: aç-kapa döngüsü 2 sn'de bir değil, giderek seyrek döner.
    func testShortSessionsKeepBackingOff() {
        var policy = ReconnectPolicy()
        let start = Date(timeIntervalSince1970: 0)
        var delays: [Int] = []
        for round in 0..<6 {
            let connected = start.addingTimeInterval(Double(round) * 100)
            policy.connected(at: connected)
            policy.ended(at: connected.addingTimeInterval(5))
            delays.append(policy.nextDelay())
        }
        // Bağlı oturum kopunca PS5 eski oturumu bıraksın diye en az 8 sn.
        XCTAssertEqual(delays, [8, 16, 32, 60, 60, 60])
    }

    /// TestFlight (iPad): kablosuz ağ bozulunca oturumlar birer dakika sürüp düşüyordu; 60 sn'lik oturum aralığı
    /// sıfırladığı için her seferinde 2 sn sonra yeniden bağlanılıyor, "her dakika bağlanıp kopuyor" döngüsü sürüyordu.
    func testMinuteLongSessionsKeepBackingOff() {
        var policy = ReconnectPolicy()
        let start = Date(timeIntervalSince1970: 0)
        var delays: [Int] = []
        for round in 0..<4 {
            let connected = start.addingTimeInterval(Double(round) * 1000)
            policy.connected(at: connected)
            policy.ended(at: connected.addingTimeInterval(90))
            delays.append(policy.nextDelay())
        }
        XCTAssertEqual(delays, [8, 16, 32, 60])
    }

    /// Üç dört dakikada bir kopan ağda bekleme büyümez: eskiden (5 dk kuralı) 8, 16, 32, 60 sn diye büyüyüp 60 sn'de
    /// kalıyor, her kopma bir dakikadan uzun sürüyordu.
    func testSessionsOfAFewMinutesRetryAfterEightSeconds() {
        var policy = ReconnectPolicy()
        let start = Date(timeIntervalSince1970: 0)
        var delays: [Int] = []
        for round in 0..<4 {
            let connected = start.addingTimeInterval(Double(round) * 1000)
            policy.connected(at: connected)
            policy.ended(at: connected.addingTimeInterval(180))
            delays.append(policy.nextDelay())
        }
        XCTAssertEqual(delays, [8, 8, 8, 8])
    }

    func testAStableSessionStartsTheBackoffOver() {
        var policy = ReconnectPolicy()
        _ = policy.nextDelay(); _ = policy.nextDelay(); _ = policy.nextDelay(); _ = policy.nextDelay()
        let connected = Date(timeIntervalSince1970: 0)
        policy.connected(at: connected)
        policy.ended(at: connected.addingTimeInterval(ReconnectPolicy.stableAfter + 1))
        XCTAssertEqual(policy.nextDelay(), 8)
        // Bağlanamayan (oturumu hiç açılmayan) denemeler en kısadan başlamaz, büyümeye devam eder.
        XCTAssertEqual(policy.nextDelay(), 16)
    }

    func testFailedConnectAttemptsStartAtTwoSeconds() {
        var policy = ReconnectPolicy()
        policy.ended()
        XCTAssertEqual(policy.nextDelay(), 2)
    }

    func testInUseWaitsAtLeastEightSeconds() {
        var policy = ReconnectPolicy()
        XCTAssertEqual(policy.nextDelay(inUse: true), 8)
        XCTAssertEqual(policy.nextDelay(inUse: true), 16)
        XCTAssertEqual(policy.nextDelay(inUse: true), 32)
    }
}

/// Kablosuz ağda akış sık kopuyordu (GitHub #388, #401): on dakikada iki kopmadan sonra 720p istenir.
final class QualityFallbackTests: XCTestCase {
    private let start = Date(timeIntervalSince1970: 0)

    func testTwoDropsWithinWindowLowerTo720p() {
        var quality = QualityFallback()
        XCTAssertFalse(quality.dropped(at: start))
        XCTAssertFalse(quality.lowered)
        XCTAssertTrue(quality.dropped(at: start.addingTimeInterval(120)))
        XCTAssertTrue(quality.lowered)
        // Bir kez düşürülür; sonraki kopmalar yeniden bildirmez.
        XCTAssertFalse(quality.dropped(at: start.addingTimeInterval(130)))
        XCTAssertTrue(quality.lowered)
    }

    func testDropsFarApartKeep1080p() {
        var quality = QualityFallback()
        XCTAssertFalse(quality.dropped(at: start))
        XCTAssertFalse(quality.dropped(at: start.addingTimeInterval(QualityFallback.window + 1)))
        XCTAssertFalse(quality.dropped(at: start.addingTimeInterval(2 * QualityFallback.window + 2)))
        XCTAssertFalse(quality.lowered)
    }

    func testOnlyNetworkLikeDropsCount() {
        XCTAssertTrue(QualityFallback.countsAsDrop(.network))
        XCTAssertTrue(QualityFallback.countsAsDrop(.other(PictureWatchdog.reason)))
        XCTAssertFalse(QualityFallback.countsAsDrop(.inUse))
        XCTAssertFalse(QualityFallback.countsAsDrop(.rejected(0x80108bff)))
        XCTAssertFalse(QualityFallback.countsAsDrop(.registrationInvalid))
        XCTAssertFalse(QualityFallback.countsAsDrop(.stopped))
    }

    func testDecoderFallbackLowersOnlyOnce() {
        var quality = QualityFallback()
        XCTAssertTrue(quality.lower())
        XCTAssertTrue(quality.lowered)
        XCTAssertFalse(quality.lower())
        XCTAssertFalse(quality.dropped(at: start))
    }
}

/// CS-55WBMD (Galaxy S7 Edge, yazılım çözücü): 150 karenin ~50'si çözücüce reddediliyor, FEC kaybı yok.
final class DecoderFallbackTests: XCTestCase {
    private let start = Date(timeIntervalSince1970: 0)

    private func line(_ elapsed: Int, _ frames: Int, _ refused: Int, fec: Int = 0) -> String {
        "Video in the last \(elapsed) ms: \(frames) frames, \(frames - refused - 45) delivered, \(fec) FEC failed, "
            + "0 skipped waiting for IDR, 45 missing reference, \(refused) refused by decoder, 99 corrupt reports, 0 IDR requests, 0 IDR received"
    }

    private func stats(_ elapsed: TimeInterval, _ frames: Int, _ refused: Int, fec: Int = 0) -> DecoderFallback.VideoStats {
        DecoderFallback.VideoStats(elapsed: elapsed, frames: frames, delivered: frames - refused, fecFailed: fec, refused: refused)
    }

    func testStatsLineIsParsed() {
        XCTAssertEqual(DecoderFallback.parse(line(5005, 150, 54)),
                       DecoderFallback.VideoStats(elapsed: 5.005, frames: 150, delivered: 51, fecFailed: 0, refused: 54))
        XCTAssertNil(DecoderFallback.parse("Missing reference frame 5890 for decoding frame 5891"))
    }

    func testDecoderThatRefusesFramesSwitchesTo720pOnce() throws {
        var fallback = DecoderFallback()
        XCTAssertNil(fallback.report(try XCTUnwrap(DecoderFallback.parse(line(5005, 150, 54))), at: start.addingTimeInterval(5.005)))
        let verdict = fallback.report(try XCTUnwrap(DecoderFallback.parse(line(5033, 151, 38))), at: start.addingTimeInterval(10.04))
        XCTAssertEqual(verdict, DecoderFallback.Verdict(refused: 92, frames: 301))
        XCTAssertEqual(DecoderFallback.line(try XCTUnwrap(verdict)), "PS5: çözücü yetişemiyor (92/301 kare reddedildi), 720p'ye geçiliyor")
        XCTAssertTrue(fallback.switched)
        // Oturum başına bir kez: sonraki kötü pencereler yeniden geçiş istemez.
        fallback.reset()
        XCTAssertNil(fallback.report(stats(5, 150, 60), at: start.addingTimeInterval(20)))
        XCTAssertNil(fallback.report(stats(5, 150, 60), at: start.addingTimeInterval(25)))
    }

    func testNetworkLossOrFewRefusalsKeep1080p() {
        // FEC kaybı yüksek: sorun ağ, kopma kuralına kalır.
        var lossy = DecoderFallback()
        _ = lossy.report(stats(5, 150, 50, fec: 10), at: start.addingTimeInterval(5))
        XCTAssertNil(lossy.report(stats(5, 150, 50, fec: 10), at: start.addingTimeInterval(10)))
        // %20 ve altı ret geçiş yapmaz.
        var mild = DecoderFallback()
        _ = mild.report(stats(5, 150, 30), at: start.addingTimeInterval(5))
        XCTAssertNil(mild.report(stats(5, 150, 30), at: start.addingTimeInterval(10)))
        XCTAssertFalse(mild.switched)
    }

    func testShortOrSeparatedBadSpellsKeep1080p() {
        var fallback = DecoderFallback()
        // Tek 5 sn'lik kötü pencere yetmez.
        XCTAssertNil(fallback.report(stats(5, 150, 60), at: start.addingTimeInterval(5)))
        // Arada sağlıklı (yazılmamış) süre: pencere baştan başlar.
        XCTAssertNil(fallback.report(stats(5, 150, 60), at: start.addingTimeInterval(30)))
        // Yeni oturum: önceki oturumun sayıları sayılmaz.
        fallback.reset()
        XCTAssertNil(fallback.report(stats(5, 150, 60), at: start.addingTimeInterval(35)))
        XCTAssertFalse(fallback.switched)
        // Neredeyse hiç kare yok: görüntü bekçisinin işi.
        var starved = DecoderFallback()
        _ = starved.report(stats(5, 20, 15), at: start.addingTimeInterval(5))
        XCTAssertNil(starved.report(stats(5, 20, 15), at: start.addingTimeInterval(10)))
    }
}

final class PictureWatchdogTests: XCTestCase {
    /// Kopma günlüğündeki özet nedeni ayırır: görüntü son ana kadar geldi mi, önce dondu mu, hiç gelmedi mi.
    func testSummaryTellsHowTheSessionEnded() {
        var watchdog = PictureWatchdog()
        let connected = Date(timeIntervalSince1970: 10)
        XCTAssertNil(watchdog.summary(at: connected))
        watchdog.connected(at: connected)
        XCTAssertEqual(watchdog.summary(at: connected.addingTimeInterval(8)), "oturum 8 sn sürdü, hiç görüntü gelmedi")
        watchdog.picture(at: connected.addingTimeInterval(1))
        watchdog.picture(at: connected.addingTimeInterval(2))
        XCTAssertEqual(watchdog.summary(at: connected.addingTimeInterval(17.5)), "oturum 17 sn sürdü, 2 görüntü geldi, sonuncusu 15.5 sn önce")
        watchdog.ended()
        XCTAssertNil(watchdog.summary(at: connected.addingTimeInterval(18)))
    }

    private let start = Date(timeIntervalSince1970: 0)

    /// Hata: istenen IDR karesi de bozuk gelince libchiaki yeniden istemiyor, bağlantı açık kalıp hiç kare gelmiyordu;
    /// oturum hiç yeniden kurulmuyor, altyazı ancak uygulamayı kapatıp açınca dönüyordu.
    func testConnectedWithoutPictureForFifteenSecondsIsStalled() {
        var watchdog = PictureWatchdog()
        watchdog.connected(at: start)
        for second in 1...120 { watchdog.picture(at: start.addingTimeInterval(Double(second))) }
        // İki dakika görüntü geldi, sonra kesildi.
        XCTAssertNil(watchdog.stalled(at: start.addingTimeInterval(134)))
        XCTAssertEqual(watchdog.stalled(at: start.addingTimeInterval(135)), PictureWatchdog.stallAfter)
    }

    /// GitHub #593: ağ birkaç saniye bozulunca oturum 8 sn'de kapatılıyordu; libchiaki IDR'yi saniyede bir yeniden
    /// isterken 8-14 sn'lik boşluk oturumu kapatmaz.
    func testIDRRetryWindowIsNotAStall() {
        var watchdog = PictureWatchdog()
        watchdog.connected(at: start)
        watchdog.picture(at: start.addingTimeInterval(1))
        XCTAssertNil(watchdog.stalled(at: start.addingTimeInterval(1 + 14)))
    }

    /// Olağan FEC duraklaması (IDR bir saniyeden kısa sürede gelir) oturumu yeniden kurdurmaz.
    func testShortGapIsNotAStall() {
        var watchdog = PictureWatchdog()
        watchdog.connected(at: start)
        watchdog.picture(at: start.addingTimeInterval(1))
        watchdog.picture(at: start.addingTimeInterval(2.5))
        XCTAssertNil(watchdog.stalled(at: start.addingTimeInterval(9)))
    }

    /// Bağlandıktan sonra ilk kare hiç gelmezse de yakalanır.
    func testNoFirstPictureIsStalled() {
        var watchdog = PictureWatchdog()
        watchdog.connected(at: start)
        XCTAssertNil(watchdog.stalled(at: start.addingTimeInterval(PictureWatchdog.firstPictureAfter - 1)))
        XCTAssertNotNil(watchdog.stalled(at: start.addingTimeInterval(PictureWatchdog.firstPictureAfter)))
    }

    /// Hata: hiç görüntü gelmeyen oturum sonsuza dek yeniden kuruluyordu ("Yeniden bağlanılıyor…"). Art arda 3
    /// görüntüsüz oturumdan sonra durulur; görüntü gelirse sayaç sıfırlanır (Android'deki eşi ile aynı).
    func testNoPictureSessionsGiveUpAfterThree() {
        var watchdog = PictureWatchdog()
        watchdog.connected(at: start)
        XCTAssertEqual(watchdog.afterStall(), .reconnect)
        watchdog.ended()
        watchdog.connected(at: start)
        watchdog.picture(at: start.addingTimeInterval(1))
        XCTAssertEqual(watchdog.noPictureSessions, 0)
        XCTAssertEqual(watchdog.afterStall(), .reconnect)
        for _ in 1..<PictureWatchdog.maxNoPictureSessions {
            watchdog.connected(at: start)
            XCTAssertEqual(watchdog.afterStall(), .reconnect)
        }
        watchdog.connected(at: start)
        XCTAssertEqual(watchdog.afterStall(), .giveUp)
        watchdog.reset()
        XCTAssertEqual(watchdog.noPictureSessions, 0)
    }

    /// Bağlı değilken (bağlanıyor, koptu, durduruldu) görüntü beklenmez; geç gelen eski kare de bekçiyi kurmaz.
    func testNotConnectedIsNeverStalled() {
        var watchdog = PictureWatchdog()
        watchdog.picture(at: start)
        XCTAssertNil(watchdog.stalled(at: start.addingTimeInterval(600)))
        watchdog.connected(at: start)
        watchdog.ended()
        XCTAssertNil(watchdog.stalled(at: start.addingTimeInterval(600)))
    }
}

final class RegisteredConsoleTests: XCTestCase {
    func testWakeCredentialIsHexOfRegistKey() {
        let console = RegisteredConsole(host: "192.168.1.253", name: "PS5", registKey: Data("1a2b3c4d".utf8) + Data(repeating: 0, count: 8),
                                        morning: Data(repeating: 7, count: 16))
        XCTAssertEqual(console.wakeCredential, 0x1a2b3c4d)
    }
}

final class ConsoleSubnetTests: XCTestCase {
    func testSlash24ListsOtherHosts() {
        let hosts = Console.hosts(address: 0xC0A8_010A, netmask: 0xFFFF_FF00)   // 192.168.1.10/24
        XCTAssertEqual(hosts.count, 253)
        XCTAssertEqual(hosts.first, 0xC0A8_0101)
        XCTAssertEqual(hosts.last, 0xC0A8_01FE)
        XCTAssertFalse(hosts.contains(0xC0A8_010A))
    }

    func testCellularAdapterIsNotSearched() {
        XCTAssertTrue(Console.isCellular("pdp_ip0"))
        XCTAssertFalse(Console.isCellular("en0"))
    }

    func testLargeNetworksAreSkipped() {
        XCTAssertTrue(Console.hosts(address: 0x0A00_0001, netmask: 0xFFFF_0000).isEmpty)
    }
}

final class StreamSessionLifecycleTests: XCTestCase {
    /// Bağlanamayan bir adreste yeniden deneme beklerken durdurup bırakmak çökmemeli ve bloklamamalı.
    func testStopWhileReconnectingDoesNotCrashOrBlock() throws {
        var session: StreamSession? = StreamSession(
            console: RegisteredConsole(host: "127.0.0.1", name: "test", registKey: Data(repeating: 0x31, count: 16), morning: Data(repeating: 1, count: 16)),
            accountId: Data(repeating: 1, count: 8))
        let disconnected = expectation(description: "kopma bildirildi")
        disconnected.assertForOverFulfill = false
        session?.onState = { if case .disconnected = $0 { disconnected.fulfill() } }
        session?.start()
        wait(for: [disconnected], timeout: 15)

        let begin = Date()
        session?.stop()
        XCTAssertLessThan(Date().timeIntervalSince(begin), 0.2)
        session = nil
        // Bekleyen yeniden deneme bloğu çalışacağı zamanı geçir; süreç hâlâ ayaktaysa çökme yok.
        Thread.sleep(forTimeInterval: 3)
    }

    /// GitHub #21: oturum iş parçacığı çalışırken sahibi (`StreamSession`) bırakılıp oturum arka planda kapatılınca
    /// kapanan iş parçacığı günlüğe yazar. Günlük kutuyla birlikte yaşamalı; yoksa serbest kalmış belleğe yazılır.
    /// İş parçacığı 9295 portunda bağlanıp yanıt bekleyen sessiz bir dinleyiciyle canlı tutulur. Bozuk sürümü
    /// kesin yakalamak için `MallocScribble=1` ile çalıştırılabilir (serbest bellek 0x55 ile dolar).
    func testSessionThreadLogsIntoLiveLoggerWhileTornDownAfterOwnerIsGone() throws {
        let listener: SilentListener
        do { listener = try SilentListener(port: 9295) } catch { throw XCTSkip("9295 portu kullanılamıyor: \(error)") }
        defer { listener.close() }

        weak var weakLogger: ChiakiLogger?
        var box: ChiakiSessionBox? = ChiakiSessionBox(generation: 1, owner: nil)
        weakLogger = box?.logger
        let console = RegisteredConsole(host: "127.0.0.1", name: "test", registKey: Data(repeating: 0x31, count: 16),
                                        morning: Data(repeating: 1, count: 16))
        XCTAssertTrue(box!.initialize(console: console, accountId: Data(repeating: 1, count: 8)).isSuccess)
        XCTAssertTrue(chiaki_session_start(box!.pointer).isSuccess)
        XCTAssertTrue(listener.waitForConnection(timeout: 10), "oturum iş parçacığı PS5'e bağlanmayı denemedi")

        // Sahibi gitmiş, oturum hâlâ açık: StreamSession'ın deinit'i gibi kapatma arka planda.
        let closed = expectation(description: "oturum kapandı")
        let pending = box!
        box = nil
        DispatchQueue.global().async {
            pending.tearDown()
            closed.fulfill()
        }
        wait(for: [closed], timeout: 15)
        XCTAssertNotNil(weakLogger, "günlük, kutu yaşarken bırakılmamalı")
        _ = pending
    }
}

/// Bağlantıyı kabul edip hiçbir şey yanıtlamayan TCP dinleyicisi (yalnız 127.0.0.1).
private final class SilentListener {
    private let socketFD: Int32
    private var accepted: [Int32] = []
    private let lock = NSLock()
    private let connected = DispatchSemaphore(value: 0)

    init(port: UInt16) throws {
        socketFD = socket(AF_INET, SOCK_STREAM, 0)
        guard socketFD >= 0 else { throw POSIXError(.EIO) }
        var yes: Int32 = 1
        setsockopt(socketFD, SOL_SOCKET, SO_REUSEADDR, &yes, socklen_t(MemoryLayout<Int32>.size))
        var address = sockaddr_in()
        address.sin_len = UInt8(MemoryLayout<sockaddr_in>.size)
        address.sin_family = sa_family_t(AF_INET)
        address.sin_port = port.bigEndian
        address.sin_addr.s_addr = inet_addr("127.0.0.1")
        let bound = withUnsafePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { bind(socketFD, $0, socklen_t(MemoryLayout<sockaddr_in>.size)) }
        }
        guard bound == 0, listen(socketFD, 4) == 0 else {
            Darwin.close(socketFD)
            throw POSIXError(.EADDRINUSE)
        }
        let fd = socketFD
        Thread.detachNewThread { [weak self] in
            while true {
                let client = accept(fd, nil, nil)
                guard client >= 0, let self else { return }
                self.lock.lock()
                self.accepted.append(client)
                self.lock.unlock()
                self.connected.signal()
            }
        }
    }

    func waitForConnection(timeout: TimeInterval) -> Bool {
        connected.wait(timeout: .now() + timeout) == .success
    }

    func close() {
        lock.lock()
        accepted.forEach { Darwin.close($0) }
        accepted.removeAll()
        lock.unlock()
        shutdown(socketFD, SHUT_RDWR)
        Darwin.close(socketFD)
    }
}

final class DisconnectReasonTests: XCTestCase {
    func testQuitReasonsMapToUserFacingCases() {
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_IN_USE), .inUse)
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_STOPPED), .stopped)
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_CONNECTION_REFUSED), .refused)
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_CTRL_CONNECTION_REFUSED), .refused)
        // TCP reddi eşleme sorunu değildir; yalnız PSN eşlemesinin reddi yeniden eşleme ister.
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_PSN_REGIST_FAILED), .registrationInvalid)
        // altyazi.log'a adres yazılmaz, nedenin türü yazılır.
        XCTAssertEqual(DisconnectReason.notFound("192.168.1.5").logName, "notFound")
        XCTAssertEqual(DisconnectReason.rejected(0x80108b12).logName, "rejected 0x80108b12")
        XCTAssertEqual(DisconnectReason.other("no picture from the PS5").logName, "other: no picture from the PS5")
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_UNKNOWN), .network)
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_CTRL_CONNECT_FAILED), .network)
    }

    /// X, 21 Kas: oyun sırasında PS5'te ana hesaba geçince PS5 akışı kendisi kapatıyor. Bu ağ kopması değildir: ayrı neden,
    /// PS5'in metni günlükte, 720p'ye düşürme sayılmaz, "bulunamadı"ya da çevrilmez.
    func testConsoleClosedStreamIsNotANetworkDrop() {
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_REMOTE_DISCONNECTED, remoteText: "Client disconnected"),
                       .consoleClosed("Client disconnected"))
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_REMOTE_SHUTDOWN, remoteText: "Server shutting down"),
                       .consoleClosed("Server shutting down"))
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_REMOTE_DISCONNECTED), .consoleClosed(""))
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_REMOTE_DISCONNECTED, sessionRequestHint: nil,
                                        remoteText: "x"), .consoleClosed("x"))
        XCTAssertFalse(QualityFallback.countsAsDrop(.consoleClosed("x")))
        XCTAssertEqual(DisconnectReason.classify(.consoleClosed("x"), searchAnswered: false, host: "192.168.1.70"), .consoleClosed("x"))
        XCTAssertEqual(DisconnectReason.consoleClosed("x").logName, "consoleClosed: x")
        XCTAssertEqual(DisconnectReason.consoleClosed("").logName, "consoleClosed")
    }

    /// GitHub #1752 (CS-A246EU): PS5 UDP kapısını kapatınca Takion'un okuma iş parçacığı biter; yama oturumu hemen ağ
    /// kopmasıyla kapatır ve nedeni yazar. Ağ kopması sayılır, günlüğe tek Türkçe satır yazılır (Windows/Android ile aynı).
    func testTakionClosedIsANetworkDropWithItsOwnLogLine() {
        let text = "Takion closed: Connection refused"
        let reason = DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_UNKNOWN, sessionRequestHint: nil, remoteText: text)
        XCTAssertEqual(reason, .network)
        XCTAssertTrue(QualityFallback.countsAsDrop(reason))
        XCTAssertEqual(DisconnectReason.takionClosedLine(reason, remoteText: text),
                       "PS5 akışı kapattı (Connection refused), hemen yeniden bağlanılıyor")
        XCTAssertEqual(DisconnectReason.takionClosedLine(.network, remoteText: "Takion closed: 10054"),
                       "PS5 akışı kapattı (Connection refused), hemen yeniden bağlanılıyor")
        XCTAssertEqual(DisconnectReason.takionClosedLine(.network, remoteText: "Takion closed: Network is unreachable"),
                       "PS5 akışı kesildi (Network is unreachable), hemen yeniden bağlanılıyor")
        XCTAssertNil(DisconnectReason.takionClosedLine(.network, remoteText: nil))
        XCTAssertNil(DisconnectReason.takionClosedLine(.network, remoteText: "Takion closed: "))
        XCTAssertNil(DisconnectReason.takionClosedLine(.consoleClosed(text), remoteText: text))
    }

    /// GitHub #519: PS5'teki Uzaktan Oynatma çöktüyse İngilizce libchiaki metni (.other) değil, ayrı bir neden.
    func testConsoleRemotePlayCrashIsItsOwnReason() {
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_CRASH), .consoleRemotePlayCrashed)
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_CRASH, sessionRequestHint: .rejected(0x80108b10)),
                       .consoleRemotePlayCrashed)
        // PS5 aramaya yanıt vermese de "bulunamadı" sayılmaz; 720p'ye düşürme nedeni de değildir.
        XCTAssertEqual(DisconnectReason.classify(.consoleRemotePlayCrashed, searchAnswered: false, host: "192.168.1.70"),
                       .consoleRemotePlayCrashed)
        XCTAssertFalse(QualityFallback.countsAsDrop(.consoleRemotePlayCrashed))
    }

    /// "Unknown Session Request Error"ın asıl nedeni libchiaki'nin günlük satırındadır (satırlar session.c'deki gibi).
    func testSessionRequestLogLinesAreClassified() {
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Reported Application Reason: 0x80108b09 (Regist failed, probably invalid PIN)"),
                       .registrationInvalid)
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Reported Application Reason: 0x80108B02 (Invalid PSN ID)"),
                       .registrationInvalid)
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Reported Application Reason: 0x80108bff (unknown)"),
                       .rejected(0x80108bff))
        // PS5 bu cihazın kayıt anahtarını eşli cihazlarında bulamadı: yeniden eşlenmeli (sonsuz yeniden deneme yok).
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Reported Application Reason: 0x80108b26 (unknown)"),
                       .registrationInvalid)
        // PS5'te Uzaktan Oynatma kapalı (GitHub #9): kod korunur, ekranda ayarın yolu gösterilir.
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Reported Application Reason: 0x80108b12 (unknown)"),
                       .rejected(DisconnectReason.remotePlayDisabled))
        XCTAssertNil(DisconnectReason.sessionRequestHint(fromLog: "Reported Application Reason: garbage"))
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Session request connect failed eventually."), .network)
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Failed to receive session request response"), .network)
        XCTAssertEqual(DisconnectReason.sessionRequestHint(fromLog: "Failed to send session request"), .network)
        XCTAssertNil(DisconnectReason.sessionRequestHint(fromLog: "Session request successful"))
        XCTAssertNil(DisconnectReason.sessionRequestHint(fromLog: "Failed to parse session request response"))
    }

    /// Günlükten anlaşılan neden yalnız bilinmeyen oturum isteği hatasının yerine geçer.
    func testSessionRequestHintRefinesOnlyUnknownSessionRequest() {
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_UNKNOWN, sessionRequestHint: .registrationInvalid),
                       .registrationInvalid)
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_UNKNOWN, sessionRequestHint: .network), .network)
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_UNKNOWN, sessionRequestHint: .rejected(0x80108bff)),
                       .rejected(0x80108bff))
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_UNKNOWN, sessionRequestHint: nil), .rejected(nil))
        // PS5 oturum isteğine yanıt verdi: reddetmesi "bulunamadı" değildir.
        XCTAssertEqual(DisconnectReason.classify(.rejected(nil), searchAnswered: false, host: "192.168.1.70"), .rejected(nil))
        XCTAssertEqual(DisconnectReason(quit: CHIAKI_QUIT_REASON_SESSION_REQUEST_RP_IN_USE, sessionRequestHint: .network), .inUse)
        // PS5 aramaya yanıt vermediyse bağlanamama "bulunamadı"dır; geçersiz kayıt öyle kalır.
        XCTAssertEqual(DisconnectReason.classify(.registrationInvalid, searchAnswered: false, host: "192.168.1.70"), .registrationInvalid)
    }

    /// PS5 aramaya yanıt vermediyse ve oturum ağ hatasıyla düştüyse neden "bulunamadı"dır; yanıt verdiyse olduğu gibi kalır.
    func testMissingConsoleIsReportedAsNotFound() {
        XCTAssertEqual(DisconnectReason.classify(.network, searchAnswered: false, host: "192.168.1.70"), .notFound("192.168.1.70"))
        XCTAssertEqual(DisconnectReason.classify(.other("x"), searchAnswered: false, host: "192.168.1.70"), .notFound("192.168.1.70"))
        XCTAssertEqual(DisconnectReason.classify(.network, searchAnswered: true, host: "192.168.1.70"), .network)
        XCTAssertEqual(DisconnectReason.classify(.inUse, searchAnswered: false, host: "192.168.1.70"), .inUse)
    }

    /// Adresi değişen PS5 yalnız eminken seçilir (Windows'taki PickMoved).
    func testMovedConsoleIsPickedOnlyWhenCertain() {
        let a = ConsoleInfo(host: "192.168.1.20", name: "PS5-A", isAwake: true)
        let b = ConsoleInfo(host: "192.168.1.21", name: "PS5-B", isAwake: true)
        // Ağda tek PS5 olsa bile adı tutmuyorsa başka evin/odanın PS5'idir (GitHub #425).
        XCTAssertNil(StreamSession.pickMoved([a], name: "other"))
        XCTAssertEqual(StreamSession.pickMoved([a], name: "PS5-A"), a)
        XCTAssertEqual(StreamSession.pickMoved([a, b], name: "PS5-B"), b)
        XCTAssertNil(StreamSession.pickMoved([a, b], name: "other"))
        XCTAssertNil(StreamSession.pickMoved([], name: "PS5-A"))
    }

    /// Adresi değişen PS5 adı harf/boşluk farkıyla gelse de yeni adreste bulunur; kayıtta ad yoksa ağdaki tek PS5 seçilir.
    func testMovedConsoleIsFoundDespiteCaseOrSpacing() {
        let a = ConsoleInfo(host: "192.168.1.35", name: "PS5-A ", isAwake: false)
        let b = ConsoleInfo(host: "192.168.1.36", name: "PS5-B", isAwake: true)
        XCTAssertEqual(StreamSession.pickMoved([a, b], name: "ps5-a"), a)
        XCTAssertTrue(StreamSession.isRegistered(a, name: " PS5-a"))
        XCTAssertEqual(StreamSession.pickMoved([b], name: ""), b)
        XCTAssertNil(StreamSession.pickMoved([a, b], name: ""))
    }

    /// Kayıtlı adreste başka PS5 yanıt verirse kayıtlı PS5 sayılmaz (GitHub #425).
    func testOtherConsoleAtSavedAddressIsNotTheRegisteredOne() {
        let a = ConsoleInfo(host: "192.168.1.20", name: "PS5-A", isAwake: true)
        XCTAssertTrue(StreamSession.isRegistered(a, name: "PS5-A"))
        XCTAssertFalse(StreamSession.isRegistered(a, name: "PS5-B"))
        XCTAssertTrue(StreamSession.isRegistered(a, name: ""))
    }
}

/// PS5 giriş şifresi: kayıtlıysa ilk istekte gönderilir; yoksa ya da yanlışsa oturum kapanır (döngü yok).
final class LoginPasscodeTests: XCTestCase {
    func testOnlyFourDigitsAreKept() {
        XCTAssertEqual(LoginPasscode.normalized(" 1234 "), "1234")
        XCTAssertEqual(LoginPasscode.normalized("0007"), "0007")
        XCTAssertNil(LoginPasscode.normalized(nil))
        XCTAssertNil(LoginPasscode.normalized(""))
        XCTAssertNil(LoginPasscode.normalized("123"))
        XCTAssertNil(LoginPasscode.normalized("12345"))
        XCTAssertNil(LoginPasscode.normalized("12a4"))
        XCTAssertNil(LoginPasscode.normalized("١٢٣٤"))
    }

    func testSavedPasscodeIsSentAsAsciiOnFirstRequest() {
        XCTAssertEqual(LoginPasscode.reply(saved: "1234", incorrect: false), .send(Data([0x31, 0x32, 0x33, 0x34])))
    }

    func testMissingPasscodeStopsTheSession() {
        XCTAssertEqual(LoginPasscode.reply(saved: nil, incorrect: false), .stop(.loginPasscode))
        XCTAssertEqual(LoginPasscode.reply(saved: "12", incorrect: false), .stop(.loginPasscode))
    }

    /// PS5 şifreyi yeniden istiyorsa önceki yanlıştı: aynı şifre tekrar gönderilmez.
    func testIncorrectPasscodeIsNotResent() {
        XCTAssertEqual(LoginPasscode.reply(saved: "1234", incorrect: true), .stop(.loginPasscodeIncorrect))
    }
}

/// Kullanıcı PS5'i kapatınca (dinlenme modu) yeniden bağlanma döngüsü PS5'i yeniden açmamalı; eskiden açıyordu ve ana
/// ekran PS5 kapatılmış görünürken "PS5 bağlı" diyordu.
final class WakePolicyTests: XCTestCase {
    func testWakesOnlyBeforeFirstConnection() {
        var policy = WakePolicy()
        XCTAssertEqual(policy.action(awake: false), .wake)
        XCTAssertEqual(policy.action(awake: true), .connect)
        XCTAssertEqual(policy.action(awake: nil), .connect)
        policy.streamed()
        XCTAssertEqual(policy.action(awake: false), .waitUntilOn)
        XCTAssertEqual(policy.action(awake: true), .connect)
        XCTAssertEqual(policy.action(awake: nil), .connect)
    }

    func testNewStartWakesAgain() {
        var policy = WakePolicy()
        policy.streamed()
        policy.reset()
        XCTAssertEqual(policy.action(awake: false), .wake)
    }
}

final class CrashRetryLimitTests: XCTestCase {
    /// GitHub #519: PS5 çöktü dedikçe sonsuza kadar "Yeniden bağlanılıyor…" yerine iki denemeden sonra durulur.
    func testStopsAfterTwoRetries() {
        var limit = CrashRetryLimit()
        XCTAssertEqual(CrashRetryLimit.maxRetries, 2)
        XCTAssertTrue(limit.crashed())
        XCTAssertTrue(limit.crashed())
        XCTAssertFalse(limit.crashed())
        XCTAssertFalse(limit.crashed())
        XCTAssertEqual(limit.crashes, 4)
    }

    /// Çeviri yeniden başlatılınca, ağ değişince ya da bağlanınca sayaç baştan.
    func testResetAllowsRetriesAgain() {
        var limit = CrashRetryLimit()
        for _ in 0...CrashRetryLimit.maxRetries { _ = limit.crashed() }
        limit.reset()
        XCTAssertEqual(limit.crashes, 0)
        XCTAssertTrue(limit.crashed())
    }
}

final class ReconnectLimitTests: XCTestCase {
    private let start = Date(timeIntervalSince1970: 1_000)

    /// GitHub #353: PS5 akışı kendisi kapattı (ikinci hesap PS5'te seçildi) → en çok bir yeniden deneme, sonra dur.
    func testConsoleClosedRetriesOnceThenStops() {
        var limit = ReconnectLimit()
        XCTAssertEqual(ReconnectLimit.maxConsoleClosedRetries, 1)
        let closed = DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_REMOTE_DISCONNECTED, remoteText: "Client disconnected")
        limit.connected(at: start)
        XCTAssertNil(limit.ended(closed, at: start.addingTimeInterval(20)))          // 1. kapatma: bir kez yeniden dene
        limit.connected(at: start.addingTimeInterval(40))                            // yeniden bağlandı, kısa sürdü
        XCTAssertEqual(limit.ended(.consoleClosed("Server shutting down"), at: start.addingTimeInterval(60)),
                       .consoleClosedRepeatedly)                                     // 2. kapatma: dur
    }

    /// Ağ kopmasında beş hızlı denemeden sonra durulmaz (GitHub #1590, #1592: PS5 Wi-Fi'dan düşünce 3-10 dk sonra
    /// dönüyor); ilk ağ hatasından `networkGiveUpAfter` geçene kadar denenir, sonra "Yeniden bağlan".
    func testNetworkDropsKeepRetryingUntilGiveUpTime() {
        var limit = ReconnectLimit()
        XCTAssertEqual(ReconnectLimit.maxNetworkRetries, 5)
        XCTAssertGreaterThanOrEqual(ReconnectLimit.networkGiveUpAfter, 10 * 60)
        let drops: [DisconnectReason] = [.network, .notFound("192.168.1.70"), .refused, .other(PictureWatchdog.reason), .network]
        for drop in drops { XCTAssertNil(limit.ended(drop, at: start)) }
        XCTAssertFalse(limit.isWaiting)
        // Altıncı hata: eskiden durulurdu; şimdi uzun bekleme başlar.
        XCTAssertNil(limit.ended(.notFound("192.168.1.70"), at: start.addingTimeInterval(60)))
        XCTAssertTrue(limit.isWaiting)
        var at = start.addingTimeInterval(60)
        while at.timeIntervalSince(start) < ReconnectLimit.networkGiveUpAfter - 30 {
            at = at.addingTimeInterval(30)
            XCTAssertNil(limit.ended(.notFound("192.168.1.70"), at: at))
        }
        XCTAssertEqual(limit.ended(DisconnectReason(quit: CHIAKI_QUIT_REASON_STREAM_CONNECTION_UNKNOWN),
                                   at: start.addingTimeInterval(ReconnectLimit.networkGiveUpAfter)), .reconnectGaveUp)
    }

    /// Uzun beklemede ana ekran "PS5'e ulaşılamıyor" (`.unreachable`) der, bekleme en çok 30 sn'dir.
    func testWaitingStepShowsUnreachableAndCapsDelay() {
        var limit = ReconnectLimit()
        var delays: [Int] = []
        var shown: [DisconnectReason] = []
        var policy = ReconnectPolicy()
        for i in 0..<12 {
            guard case .retry(let delay, let state, let waiting) = limit.next(after: .notFound("192.168.1.188"), running: true,
                                                                               baseDelay: policy.nextDelay(),
                                                                               at: start.addingTimeInterval(Double(i) * 30)) else {
                return XCTFail("deneme \(i) yeniden denenmeli")
            }
            XCTAssertEqual(waiting, i >= ReconnectLimit.maxNetworkRetries)
            delays.append(delay)
            shown.append(state)
        }
        XCTAssertEqual(delays, [2, 4, 8, 16, 30, 30, 30, 30, 30, 30, 30, 30])
        XCTAssertEqual(shown[0], .notFound("192.168.1.188"))
        XCTAssertEqual(shown[5], .unreachable)
        XCTAssertEqual(shown[11], .unreachable)
    }

    /// InUse ağ hatası değildir: sayılmaz, "PS5'e ulaşılamıyor" denmez, bekleme 30 sn ile sınırlanmaz (eski davranış).
    func testInUseIsNotTreatedAsNetwork() {
        var limit = ReconnectLimit()
        for _ in 0..<6 { _ = limit.next(after: .network, running: true, baseDelay: 2, at: start) }
        XCTAssertTrue(limit.isWaiting)
        XCTAssertEqual(limit.next(after: .inUse, running: true, baseDelay: 60, at: start),
                       .retry(delay: 60, shown: .inUse, waiting: false))
        XCTAssertEqual(limit.next(after: .consoleClosed(""), running: true, baseDelay: 8, at: start),
                       .retry(delay: 8, shown: .consoleClosed(""), waiting: false))
        XCTAssertEqual(limit.next(after: .consoleClosed(""), running: true, baseDelay: 8, at: start), .stop(.consoleClosedRepeatedly))
        XCTAssertEqual(limit.networkFailures, 6)
        XCTAssertFalse(ReconnectLimit.isNetwork(.inUse))
        XCTAssertFalse(ReconnectLimit.isNetwork(.registrationInvalid))
        XCTAssertTrue(ReconnectLimit.isNetwork(.notFound("x")))
    }

    /// Kullanıcı durdurunca (ya da yeni oturum açılınca) deneme kurulmaz ve hiçbir şey sayılmaz.
    func testStoppedCancelsRetries() {
        var limit = ReconnectLimit()
        for _ in 0..<7 { _ = limit.next(after: .notFound("x"), running: true, baseDelay: 30, at: start) }
        XCTAssertEqual(limit.next(after: .notFound("x"), running: false, baseDelay: 30, at: start), .cancelled)
        XCTAssertEqual(limit.networkFailures, 7)
        limit.reset()
        XCTAssertFalse(limit.isWaiting)
        XCTAssertEqual(limit.waitedSeconds(at: start), 0)
    }

    /// PS5 geri gelince satır yazılır ve bekleme süresi baştan sayılır; bağlan-kop döngüsü sınırsız sürmez.
    func testCameBackRestartsWindowButUnstableSessionsStop() {
        var limit = ReconnectLimit()
        XCTAssertNil(limit.cameBackLine(at: start))
        for i in 0..<8 { XCTAssertNil(limit.ended(.notFound("x"), at: start.addingTimeInterval(Double(i) * 30))) }
        XCTAssertEqual(limit.cameBackLine(at: start.addingTimeInterval(240)),
                       "PS5 geri geldi, oturum yeniden kuruldu (8 denemeden sonra, 240 sn)")
        // PS5 14. dakikada döndü, oturum kısa sürdü: hemen durulmaz (bekleme yeniden sayılır).
        var at = start.addingTimeInterval(14 * 60)
        for cycle in 1...ReconnectLimit.maxUnstableSessions {
            limit.connected(at: at)
            at = at.addingTimeInterval(30)
            XCTAssertNil(limit.ended(.network, at: at), "döngü \(cycle)")
        }
        limit.connected(at: at)
        XCTAssertEqual(limit.ended(.network, at: at.addingTimeInterval(30)), .reconnectGaveUp)
    }

    func testWaitingLineFormat() {
        XCTAssertEqual(ReconnectLimit.waitingLine(reason: "notFound", attempt: 7, delay: 30, waited: 95),
                       "PS5 oturumu: PS5'e ulaşılamıyor (kopma nedeni notFound), yeniden deneme 7, bekleme 30 sn; 95 sn'dir deneniyor, en çok 15 dk")
    }

    /// PS5 kapalıyken açılması beklenir, başka cihazda kullanılırken beklenir: bunlar sayılmaz.
    func testWaitingReasonsAreNotCounted() {
        var limit = ReconnectLimit()
        for _ in 0..<20 {
            XCTAssertNil(limit.ended(.consoleAsleep, at: start))
            XCTAssertNil(limit.ended(.inUse, at: start))
        }
        XCTAssertEqual(limit.networkFailures, 0)
        XCTAssertEqual(limit.consoleClosed, 0)
    }

    /// Uzun (kararlı) oturumdan sonraki kapatma yeni sayılır; kullanıcı saatler sonra yine hesap değiştirirse bir deneme var.
    func testStableSessionResetsCounters() {
        var limit = ReconnectLimit()
        XCTAssertNil(limit.ended(.consoleClosed(""), at: start))
        for _ in 0..<5 { XCTAssertNil(limit.ended(.network, at: start)) }
        limit.connected(at: start)
        XCTAssertNil(limit.ended(.consoleClosed(""), at: start.addingTimeInterval(ReconnectPolicy.stableAfter)))
        XCTAssertEqual(limit.networkFailures, 0)
        XCTAssertEqual(limit.consoleClosed, 1)
    }

    /// Çeviri yeniden başlayınca, ağ değişince ya da "Yeniden bağlan"a basınca sayaçlar baştan.
    func testResetAllowsRetriesAgain() {
        var limit = ReconnectLimit()
        _ = limit.ended(.consoleClosed(""), at: start)
        XCTAssertEqual(limit.ended(.consoleClosed(""), at: start), .consoleClosedRepeatedly)
        limit.reset()
        XCTAssertNil(limit.ended(.consoleClosed(""), at: start))
    }

    func testLogNames() {
        XCTAssertEqual(DisconnectReason.consoleClosedRepeatedly.logName, "consoleClosedRepeatedly")
        XCTAssertEqual(DisconnectReason.reconnectGaveUp.logName, "reconnectGaveUp")
        XCTAssertEqual(DisconnectReason.unreachable.logName, "unreachable")
    }
}

final class ConsoleSearchStateTests: XCTestCase {
    /// Arama yanıtı kaçıp "yine de bağlanılıyor" ile kurulan oturum saatlerce sürse de sonraki kopma eskiden
    /// "PS5 … adresinde bulunamadı" oluyordu. Bağlanınca PS5'e ulaşıldığı bilinir.
    func testConnectedSessionDropIsNotLabelledNotFound() {
        var search = ConsoleSearchState()
        _ = search.searched(answered: false)
        XCTAssertEqual(search.classify(.network, host: "192.168.1.70"), .notFound("192.168.1.70"))
        search.connected()
        XCTAssertEqual(search.classify(.network, host: "192.168.1.70"), .network)
        XCTAssertEqual(search.classify(.other(PictureWatchdog.reason), host: "192.168.1.70"), .other(PictureWatchdog.reason))
    }

    /// Bağlandıktan sonraki aramada da yanıt yoksa (PS5 gerçekten ağdan düştü) yine "bulunamadı".
    func testUnansweredSearchAfterConnectingIsNotFoundAgain() {
        var search = ConsoleSearchState()
        search.connected()
        _ = search.searched(answered: false)
        XCTAssertEqual(search.classify(.network, host: "10.0.0.2"), .notFound("10.0.0.2"))
        XCTAssertEqual(search.classify(.refused, host: "10.0.0.2"), .refused)
    }

    func testDiagnosisIsWrittenOnFirstAndEveryFifthUnansweredSearch() {
        var search = ConsoleSearchState()
        let written = (1...11).map { _ in search.searched(answered: false) }
        XCTAssertEqual(written, [true, false, false, false, true, false, false, false, false, true, false])
        XCTAssertEqual(search.unanswered, 11)
        XCTAssertFalse(search.searched(answered: true))
        XCTAssertEqual(search.unanswered, 0)
        XCTAssertTrue(search.searched(answered: false))
    }

    func testResetForgetsUnansweredSearch() {
        var search = ConsoleSearchState()
        _ = search.searched(answered: false)
        search.reset()
        XCTAssertTrue(search.answered)
        XCTAssertEqual(search.unanswered, 0)
    }
}

final class DeviceDiagnosticsTests: XCTestCase {
    func testLineFormat() {
        XCTAssertEqual(DeviceDiagnostics.describe(openFiles: 37, limit: 256, networks: ["en0 192.168.1.23/24"]),
                       "açık tanıtıcı 37/256; IPv4 en0 192.168.1.23/24")
        XCTAssertEqual(DeviceDiagnostics.describe(openFiles: 255, limit: 256, networks: []), "açık tanıtıcı 255/256; IPv4 ağı yok")
    }

    func testOpenFileCountSeesNewDescriptors() {
        let before = DeviceDiagnostics.openFileCount()
        var fds: [Int32] = [0, 0]
        XCTAssertEqual(pipe(&fds), 0)
        defer { close(fds[0]); close(fds[1]) }
        XCTAssertEqual(DeviceDiagnostics.openFileCount(), before + 2)
    }

    func testRaiseKeepsLimitAtLeastWanted() {
        var limit = rlimit()
        XCTAssertEqual(getrlimit(RLIMIT_NOFILE, &limit), 0)
        let raised = DeviceDiagnostics.raiseOpenFileLimit()
        XCTAssertGreaterThanOrEqual(raised, Int(min(limit.rlim_max, DeviceDiagnostics.wantedOpenFiles)))
    }
}

/// X, 21 Kas: "çeviri başlayınca konsol kapanıyor". libchiaki'de PS5'i bekleme moduna alan tek istek ctrl'deki GOTO_BED
/// (0x50) iletisidir (`chiaki_session_goto_bed` / `chiaki_ctrl_goto_bed`); `chiaki_session_stop` bunu göndermez, yalnız
/// chiaki-ng arayüzü kapanırken isteğe bağlı çağırır. CouchSubs PS5'i hiçbir zaman kapatmamalı ya da bekleme moduna
/// almamalı (yeniden bağlanırken eski oturum kapatılırken de): dört platformun kaynağında bu çağrı bulunmaz.
final class NoRestModeRequestTests: XCTestCase {
    func testNoPlatformPutsThePS5IntoRestMode() throws {
        let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
            .deletingLastPathComponent().deletingLastPathComponent()
        let folders = ["remoteplay/Sources", "windows/native", "windows/src", "couchsubs-android/app/src/main",
                       "mac/CouchSubs", "couchsubs-ios/CouchSubs"]
        let extensions: Set<String> = ["swift", "c", "h", "cs", "kt", "java"]
        var scanned = 0
        for folder in folders {
            let base = root.appendingPathComponent(folder)
            guard let files = FileManager.default.enumerator(at: base, includingPropertiesForKeys: nil) else { continue }
            for case let file as URL in files where extensions.contains(file.pathExtension) {
                guard !file.path.contains("/bin/"), !file.path.contains("/obj/"), !file.path.contains("/build/") else { continue }
                let text = try String(contentsOf: file, encoding: .utf8)
                scanned += 1
                XCTAssertFalse(text.contains("goto" + "_bed"), "\(file.path) PS5'i bekleme moduna alıyor")
            }
        }
        XCTAssertGreaterThan(scanned, 50)
    }
}

/// CouchSubs kendi PS5 oturumunu kapatınca günlükte nedeniyle görünür (Windows ve Android ile aynı metin).
final class SessionClosingLineTests: XCTestCase {
    func testClosingLineNamesOurOwnConnectionAndTheReason() {
        XCTAssertEqual(StreamSession.closingLine("çeviri durdu"), "PS5 oturumu: CouchSubs kendi PS5 bağlantısını kapatıyor (çeviri durdu)")
    }
}
