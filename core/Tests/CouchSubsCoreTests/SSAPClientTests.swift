// SPDX-License-Identifier: AGPL-3.0-only

import Network
import XCTest
@testable import CouchSubsCore

/// SSAP konuşan sahte bir TV: register'a client-key ile, isteklere sırayla verilen yanıtlarla döner.
final class FakeLGTV: @unchecked Sendable {
    private let listener: NWListener
    private let queue = DispatchQueue(label: "fake-lgtv")
    private(set) var receivedURIs: [String] = []
    private(set) var receivedPayloads: [[String: Any]] = []
    var foregroundApps: [String] = []
    /// true ise register'a yalnız "soru gösterildi" yanıtı verir, onay hiç gelmez.
    var neverApprove = false

    init() throws {
        let parameters = NWParameters.tcp
        parameters.defaultProtocolStack.applicationProtocols.insert(NWProtocolWebSocket.Options(), at: 0)
        listener = try NWListener(using: parameters, on: .any)
    }

    func start() async -> UInt16 {
        await withCheckedContinuation { continuation in
            listener.newConnectionHandler = { [weak self] connection in
                guard let self else { return }
                connection.start(queue: self.queue)
                self.receive(on: connection)
            }
            listener.stateUpdateHandler = { [listener] state in
                if case .ready = state { continuation.resume(returning: listener.port!.rawValue) }
            }
            listener.start(queue: queue)
        }
    }

    func stop() { listener.cancel() }

    private func receive(on connection: NWConnection) {
        connection.receiveMessage { [weak self] data, context, _, error in
            guard let self, error == nil, let data else { return }
            // Gerçek LG TV ikili çerçeveyi reddeder; yalnız metin çerçevesi kabul edilir.
            let frame = context?.protocolMetadata(definition: NWProtocolWebSocket.definition) as? NWProtocolWebSocket.Metadata
            guard frame?.opcode == .text else {
                self.send(["type": "error", "id": "", "error": "400 binary messages not supported", "payload": [:]], on: connection)
                return self.receive(on: connection)
            }
            guard let message = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
            self.handle(message, on: connection)
            self.receive(on: connection)
        }
    }

    private func handle(_ message: [String: Any], on connection: NWConnection) {
        let id = message["id"] as? String ?? ""
        if message["type"] as? String == "register" {
            send(["type": "response", "id": id, "payload": ["pairingType": "PROMPT", "returnValue": true]], on: connection)
            if !neverApprove { send(["type": "registered", "id": id, "payload": ["client-key": "fake-key"]], on: connection) }
            return
        }
        let uri = message["uri"] as? String ?? ""
        receivedURIs.append(uri)
        receivedPayloads.append(message["payload"] as? [String: Any] ?? [:])
        var payload: [String: Any] = ["returnValue": true]
        if uri.hasSuffix("getForegroundAppInfo") {
            payload["appId"] = foregroundApps.isEmpty ? "" : foregroundApps.removeFirst()
        }
        send(["type": "response", "id": id, "payload": payload], on: connection)
    }

    private func send(_ object: [String: Any], on connection: NWConnection) {
        let data = try! JSONSerialization.data(withJSONObject: object)
        let metadata = NWProtocolWebSocket.Metadata(opcode: .text)
        let context = NWConnection.ContentContext(identifier: "send", metadata: [metadata])
        connection.send(content: data, contentContext: context, isComplete: true, completion: .contentProcessed { _ in })
    }
}

final class SSAPClientTests: XCTestCase {
    func testConnectReturnsClientKeyAndLaunchSendsUri() async throws {
        let tv = try FakeLGTV()
        let port = await tv.start()
        defer { tv.stop() }

        let client = SSAPClient(endpoints: [URL(string: "ws://127.0.0.1:\(port)")!], clientKey: nil)
        let key = try await client.connect()
        XCTAssertEqual(key, "fake-key")

        try await client.launch(appId: "com.couchsubs.tv", params: ["server": "http://1.2.3.4:8787"])
        XCTAssertEqual(tv.receivedURIs.last, "ssap://system.launcher/launch")
        XCTAssertEqual(tv.receivedPayloads.last?["id"] as? String, "com.couchsubs.tv")
        client.close()
    }

    func testForegroundAppId() async throws {
        let tv = try FakeLGTV()
        tv.foregroundApps = ["com.webos.app.hdmi2"]
        let port = await tv.start()
        defer { tv.stop() }

        let client = SSAPClient(endpoints: [URL(string: "ws://127.0.0.1:\(port)")!], clientKey: "fake-key")
        _ = try await client.connect()
        let app = try await client.foregroundAppId()
        XCTAssertEqual(app, "com.webos.app.hdmi2")
        client.close()
    }

    func testUnansweredPairingPromptTimesOut() async throws {
        let tv = try FakeLGTV()
        tv.neverApprove = true
        let port = await tv.start()
        defer { tv.stop() }

        let client = SSAPClient(endpoints: [URL(string: "ws://127.0.0.1:\(port)")!], clientKey: nil, approvalTimeout: .seconds(1))
        let begin = Date()
        do {
            _ = try await client.connect()
            XCTFail("Onaysız eşleşme başarılı olmamalı")
        } catch {}
        XCTAssertLessThan(Date().timeIntervalSince(begin), 5)
    }

    func testEndpointThatNeverAnswersIsAbandonedQuickly() async throws {
        // Adres artık başka bir cihazdaysa TCP kabul edilip yanıt gelmeyebilir; yeniden arama gecikmesin.
        let silent = try NWListener(using: .tcp, on: .any)
        let queue = DispatchQueue(label: "silent")
        var held: [NWConnection] = []
        silent.newConnectionHandler = { connection in queue.async { held.append(connection); connection.start(queue: queue) } }
        let ready = expectation(description: "dinliyor")
        silent.stateUpdateHandler = { if case .ready = $0 { ready.fulfill() } }
        silent.start(queue: queue)
        await fulfillment(of: [ready], timeout: 3)
        defer { silent.cancel() }

        let client = SSAPClient(endpoints: [URL(string: "ws://127.0.0.1:\(silent.port!.rawValue)")!], clientKey: "k",
                                handshakeTimeout: .milliseconds(300))
        let begin = Date()
        do {
            _ = try await client.connect()
            XCTFail("Yanıtsız adres başarılı olmamalı")
        } catch {}
        XCTAssertLessThan(Date().timeIntervalSince(begin), 3)
        // #1725: adresin neden bağlanmadığı günlük için saklanır.
        XCTAssertEqual(client.connectFailures, ["ws:\(silent.port!.rawValue) zaman aşımı (5 sn)"])
        XCTAssertEqual(TVReach.connectFailuresLine(client.connectFailures), "SSAP bağlantısı olmadı: ws:\(silent.port!.rawValue) zaman aşımı (5 sn)")
        XCTAssertNil(TVReach.connectFailuresLine([]))
        client.close()
    }

    func testFallsBackToNextEndpoint() async throws {
        let tv = try FakeLGTV()
        let port = await tv.start()
        defer { tv.stop() }

        // İlk adreste kimse dinlemiyor; ikinciye düşmeli.
        let client = SSAPClient(endpoints: [URL(string: "ws://127.0.0.1:1")!, URL(string: "ws://127.0.0.1:\(port)")!], clientKey: nil)
        let key = try await client.connect()
        XCTAssertEqual(key, "fake-key")
        client.close()
    }
}

final class TVKeeperTests: XCTestCase {
    final class FakeControl: TVControlling, @unchecked Sendable {
        var foreground: [String]
        var launches: [(String, [String: String])] = []
        var failNext = false
        var launchError: Error?
        var closes = 0
        init(foreground: [String]) { self.foreground = foreground }
        func close() { closes += 1 }
        func foregroundAppId() async throws -> String {
            if failNext { failNext = false; throw URLError(.networkConnectionLost) }
            return foreground.isEmpty ? "com.couchsubs.tv" : foreground.removeFirst()
        }
        func launch(appId: String, params: [String: Any]) async throws {
            if let launchError { throw launchError }
            launches.append((appId, params.compactMapValues { $0 as? String }))
        }
    }

    func testRelaunchesOnlyWhenHdmiInputIsInFront() async throws {
        let control = FakeControl(foreground: ["com.couchsubs.tv", "com.webos.app.hdmi2", "com.couchsubs.tv", "netflix"])
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: ["server": "http://1.2.3.4:8787"])
        await keeper.tick()   // bağlanır ve uygulamayı bir kez başlatır
        await keeper.tick()   // önde HDMI girişi → geri getir
        await keeper.tick()   // önde bizimki
        await keeper.tick()   // kullanıcı Netflix'i açtı → dokunma
        XCTAssertEqual(control.launches.count, 2)
        XCTAssertEqual(control.launches.last?.0, "com.couchsubs.tv")
        XCTAssertEqual(control.launches.last?.1["server"], "http://1.2.3.4:8787")
    }

    func testStandsDownWhenTheUserKeepsReturningToTheInput() async throws {
        // Kullanıcı PS5 kapalıyken TV'yi başka girişe alıyor; bekçi her seferinde CouchSubs'ı geri getiriyordu.
        let hdmi = "com.webos.app.hdmi1"
        let control = FakeControl(foreground: ["com.couchsubs.tv", hdmi, hdmi, hdmi, hdmi, hdmi, "com.couchsubs.tv", hdmi])
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:], now: { time })
        await keeper.tick()   // bağlanır ve başlatır
        await keeper.tick()   // uygulama önde
        for _ in 0..<TVKeeper.standDownAfter {
            time += .seconds(10)
            await keeper.tick()   // girişte → geri getir
        }
        XCTAssertEqual(control.launches.count, 1 + TVKeeper.standDownAfter)
        time += .seconds(10)
        await keeper.tick()   // yine girişte: kullanıcı ısrarlı → bekçi çekilir
        XCTAssertTrue(keeper.stoodDown)
        time += .seconds(600)
        await keeper.tick()   // sonra da zorlamaz
        XCTAssertEqual(control.launches.count, 1 + TVKeeper.standDownAfter)
        await keeper.tick()   // kullanıcı CouchSubs'ı TV'de kendisi açtı → bekçi işine döner
        XCTAssertFalse(keeper.stoodDown)
        await keeper.tick()   // TV yine girişe geçti (SimpLink) → geri getir
        XCTAssertEqual(control.launches.count, 2 + TVKeeper.standDownAfter)
    }

    func testOccasionalInputSwitchesNeverStandDown() async throws {
        // SimpLink/CEC arada bir TV'yi girişe geçirir: aralıklı geçişler sınıra takılmaz.
        let control = FakeControl(foreground: ["com.couchsubs.tv"] + Array(repeating: "com.webos.app.hdmi2", count: 12))
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:], now: { time })
        await keeper.tick()
        await keeper.tick()
        for _ in 0..<12 {
            time += .seconds(60)
            await keeper.tick()
        }
        XCTAssertFalse(keeper.stoodDown)
        XCTAssertEqual(control.launches.count, 13)
    }

    func testPSButtonOnTheConsoleInputIsNeverCountedAsInsisting() async throws {
        // X (Kas 2026): oyunda PS tuşu TV'yi PS5'in girişine (CEC) geçiriyor. Eskiden her basış "ısrar" sayılıyordu;
        // 90 sn'de dördüncü basışta bekçi çekiliyor, çeviri bir daha TV'ye gelmiyordu (Windows ile aynı test).
        let presses = 8
        var foreground = ["com.couchsubs.tv"]
        for _ in 0..<presses { foreground += ["com.webos.app.hdmi2", "com.couchsubs.tv"] }
        let control = FakeControl(foreground: foreground)
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:], consolePort: { 2 }, now: { time })
        await keeper.tick()
        await keeper.tick()
        for _ in 0..<presses {
            time += .seconds(5)
            await keeper.tick()   // PS tuşu → konsol girişi → hemen geri getir
            time += .seconds(3)
            await keeper.tick()   // uygulama yine önde
        }
        XCTAssertFalse(keeper.stoodDown)
        XCTAssertEqual(control.launches.count, 1 + presses)
    }

    func testAnotherHdmiNumberIsStillRespected() async throws {
        // Konsol HDMI 2'de; kullanıcı HDMI 1'e (başka cihaz) geçiyor: eskisi gibi üç geri getirmeden sonra bekçi çekilir.
        let control = FakeControl(foreground: ["com.couchsubs.tv"] + Array(repeating: "com.webos.app.hdmi1", count: 5))
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:], consolePort: { 2 }, now: { time })
        await keeper.tick()
        await keeper.tick()
        for _ in 0...TVKeeper.standDownAfter {
            time += .seconds(10)
            await keeper.tick()
        }
        XCTAssertTrue(keeper.stoodDown)
        XCTAssertEqual(control.launches.count, 1 + TVKeeper.standDownAfter)
    }

    func testKeeperTellsTheTvAppWhichOtherHdmiInputTheTvWentTo() async throws {
        // #1598 (LG OLED C6): PS5 HDMI 1'de, TV uygulaması kayıtlı HDMI 2'yi açıyordu; TV HDMI 1'e dönünce uygulama girişi
        // bildirerek (seenInput) açılır, kayıtlı giriş yanlışsa TV uygulaması doğru girişe geçer. Gösterilen girişe dönüş
        // (PS tuşu) ve yayın ekranı bildirilmez.
        let control = FakeControl(foreground: ["com.couchsubs.tv", "com.webos.app.hdmi1", "com.webos.app.hdmi2", "com.webos.app.livetv"])
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: ["server": "http://1.2.3.4:8787"],
                              consolePort: { 2 }, now: { time })
        await keeper.tick()
        for _ in 0..<4 {
            time += .seconds(10)
            await keeper.tick()
        }
        XCTAssertEqual(control.launches.count, 4)
        XCTAssertEqual(control.launches[1].1["seenInput"], "1")
        XCTAssertEqual(control.launches[1].1["server"], "http://1.2.3.4:8787")
        XCTAssertNil(control.launches[2].1["seenInput"])
        XCTAssertNil(control.launches[3].1["seenInput"])
        XCTAssertEqual(TVKeeper.seenInput("com.webos.app.hdmi3", port: nil), 3)
        XCTAssertNil(TVKeeper.seenInput("com.webos.app.hdmi2", port: 2))
        XCTAssertNil(TVKeeper.seenInput("com.webos.app.hdmi7", port: 2))
        XCTAssertNil(TVKeeper.seenInput("com.webos.app.externalinput.av1", port: 2))
    }

    func testEndlessConsoleBounceStandsDown() async throws {
        let control = FakeControl(foreground: ["com.couchsubs.tv"] + Array(repeating: "com.webos.app.hdmi3", count: 30))
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:], consolePort: { 3 }, now: { time })
        await keeper.tick()
        await keeper.tick()
        for _ in 0..<20 {
            time += .seconds(3)
            await keeper.tick()
        }
        XCTAssertTrue(keeper.stoodDown)
        XCTAssertEqual(control.launches.count, 1 + TVKeeper.consoleLoopLimit)
    }

    func testWaitsForTheAppToComeForwardBeforeLookingAgain() async throws {
        let control = FakeControl(foreground: ["com.couchsubs.tv", "com.webos.app.hdmi1", "com.webos.app.hdmi1", "com.couchsubs.tv"])
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:], now: { time })
        await keeper.tick()
        await keeper.tick()
        time += .seconds(1)
        await keeper.tick()   // girişte → geri getir
        time += .seconds(1)
        await keeper.tick()   // daha öne gelmedi: bekle
        XCTAssertEqual(control.launches.count, 2)
    }

    func testLGPollsEverySecondSamsungKeepsItsInterval() {
        let control = FakeControl(foreground: [])
        let lg = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:])
        let samsung = TVKeeper(connect: { control }, appId: "x", params: [:], appConnected: { true })
        XCTAssertEqual(lg.pollInterval(.seconds(5)), .seconds(1))
        XCTAssertEqual(samsung.pollInterval(.seconds(5)), .seconds(5))
        XCTAssertTrue(TVKeeper.isConsoleInput("com.webos.app.hdmi2", port: 2))
        XCTAssertFalse(TVKeeper.isConsoleInput("com.webos.app.hdmi2", port: 1))
        XCTAssertFalse(TVKeeper.isConsoleInput("com.webos.app.hdmi2", port: nil))
        XCTAssertFalse(TVKeeper.isConsoleInput("com.webos.app.livetv", port: 2))
    }

    func testReconnectsWhenTVWasOffOrConnectionDropped() async throws {
        struct Off: Error {}
        let control = FakeControl(foreground: [])
        var attempts = 0
        let keeper = TVKeeper(connect: {
            attempts += 1
            if attempts == 1 { throw Off() }   // TV kapalı
            return control
        }, appId: "com.couchsubs.tv", params: [:])
        await keeper.tick()
        XCTAssertTrue(control.launches.isEmpty)
        await keeper.tick()                     // TV açıldı → bağlan ve başlat
        XCTAssertEqual(control.launches.count, 1)

        control.failNext = true                 // bağlantı koptu
        await keeper.tick()
        await keeper.tick()                     // yeniden bağlanır ve tekrar başlatır
        XCTAssertEqual(attempts, 3)
        XCTAssertEqual(control.launches.count, 2)
        XCTAssertEqual(control.closes, 1, "kopan bağlantı kapatılır")
    }

    /// #1055 (LG OLED C4, beta.86): her yeni SSAP bağlantısı açık ve bağlı uygulamaya da açma komutu gönderiyordu; webOS
    /// uygulamayı yeniden başlatıp HDMI görüntüsünü yeniden kuruyor, ekran kararıyordu. 30 dk boyunca bağlantı 20 sn'de bir
    /// kopup bekçi her dakika yenilense de (alındı kesintisi) açık ve bağlı uygulamaya tek açma komutu gitmez.
    func testOpenConnectedAppGetsNoLaunchFor30MinutesEvenWhenSSAPKeepsReconnecting() async throws {
        let control = FakeControl(foreground: [])   // önde hep CouchSubs
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: ["server": "http://1.2.3.4:8787"],
                              tvConnected: { true }, now: { time })
        for second in 0..<(30 * 60) {
            time += .seconds(1)
            if second % 20 == 0 { control.failNext = true }   // SSAP koptu
            if second % 60 == 30 { keeper.reconnect() }        // alındı kesildi, bekçi yenilendi
            await keeper.tick()
        }
        XCTAssertEqual(control.launches.count, 0)
    }

    /// Uygulama önde ama bağlı değil (yanıtsız): yeniden kurulan bağlantıda geri çekilerek açılır (30 sn, 1, 2, 5 dk), her
    /// kopuşta değil. İlk açılışta bağlı değilse eskisi gibi hemen açılır.
    func testUnresponsiveAppIsReopenedWithBackoff() async throws {
        let control = FakeControl(foreground: [])
        var time = ContinuousClock.now
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: [:], tvConnected: { false }, now: { time })
        await keeper.tick()
        XCTAssertEqual(control.launches.count, 1, "ilk açılış")
        for _ in 0..<(10 * 60) {
            time += .seconds(1)
            control.failNext = true   // her saniye kopuyor: her tur yeni bağlantı
            await keeper.tick()
            await keeper.tick()
        }
        // 10 dk'da: ilk yeniden açma, +30 sn, +60 sn, +120 sn, sonra 5 dk'da bir → en çok 6.
        XCTAssertLessThanOrEqual(control.launches.count, 1 + 6)
        XCTAssertGreaterThanOrEqual(control.launches.count, 1 + 4)
    }

    /// beta.89: kurulumdan sonra uygulama kapatıldı; sunucu kopan akışı henüz fark etmese de (bağlı görünür) bir kez açılır,
    /// sonraki bağlantılarda #1055 kuralı sürer (bağlı uygulamaya açma gitmez).
    func testReopenAfterCloseLaunchesOnceEvenIfTheAppStillLooksConnected() async throws {
        let control = FakeControl(foreground: [])
        let keeper = TVKeeper(connect: { control }, appId: "com.couchsubs.tv", params: ["server": "http://1.2.3.4:8787"],
                              tvConnected: { true })
        await keeper.tick()
        XCTAssertEqual(control.launches.count, 0)
        keeper.reopenApp()
        await keeper.tick()
        XCTAssertEqual(control.launches.count, 1)
        keeper.reconnect()
        await keeper.tick()
        XCTAssertEqual(control.launches.count, 1)
    }

    /// Çeviri başlarken uygulama zaten açık ve bağlıysa açma komutu gitmez; kapalıysa (önde HDMI) açılır.
    func testFirstOpenSkipsAConnectedAppButOpensAClosedOne() async throws {
        let open = FakeControl(foreground: [])
        let keeperOpen = TVKeeper(connect: { open }, appId: "com.couchsubs.tv", params: [:], tvConnected: { true })
        await keeperOpen.tick()
        await keeperOpen.tick()
        XCTAssertEqual(open.launches.count, 0)

        let closed = FakeControl(foreground: ["com.webos.app.hdmi2"])
        let keeperClosed = TVKeeper(connect: { closed }, appId: "com.couchsubs.tv", params: [:], tvConnected: { false })
        await keeperClosed.tick()
        XCTAssertEqual(closed.launches.count, 1)
    }

    func testReportsWhetherTheTVAppCouldBeOpened() async throws {
        // Açma sessizce başarısız oluyordu; ana ekran nedenini söylesin diye her denemenin sonucu bildirilir.
        struct Off: Error {}
        let control = FakeControl(foreground: [])
        var attempts = 0
        var results: [TVOpenProblem?] = []
        let keeper = TVKeeper(connect: {
            attempts += 1
            if attempts == 1 { throw Off() }
            return control
        }, appId: "com.couchsubs.tv", params: [:], onOpenResult: { results.append($0) })
        await keeper.tick()                     // TV kapalı
        await keeper.tick()                     // açıldı
        XCTAssertEqual(results, [.unreachable, nil])

        var samsungResults: [TVOpenProblem?] = []
        let samsung = TVKeeper(connect: { throw Off() }, appId: "x", params: [:], appConnected: { false },
                               onOpenResult: { samsungResults.append($0) })
        await samsung.tick()
        XCTAssertEqual(samsungResults, [.unreachable])
    }

    func testOpenProblemShownByKeyAndBrand() {
        // Kayıtlı anahtar yokken yanıt vermeyen LG/Samsung "izin yok" sayılır; Android TV kendi nedenini söyler.
        XCTAssertEqual(TVOpenProblem.shown(.unreachable, brand: .lg, hasKey: false), .notPaired)
        XCTAssertEqual(TVOpenProblem.shown(.unreachable, brand: .samsung, hasKey: true), .unreachable)
        XCTAssertEqual(TVOpenProblem.shown(.debugOff, brand: .androidTV, hasKey: false), .debugOff)
        XCTAssertNil(TVOpenProblem.shown(nil, brand: .lg, hasKey: false))
        XCTAssertNotEqual(TVOpenText.openOnTV(.androidTV), TVOpenText.openOnTV(.lg))
        XCTAssertEqual(TVOpenText.openOnTV(.lg), TVOpenText.openOnTV(.samsung))
        XCTAssertNil(TVOpenText.reason(nil))
        for problem in [TVOpenProblem.unreachable, .notPaired, .debugOff, .debugNotApproved, .notOpened, .notInstalled] {
            XCTAssertNotNil(TVOpenText.reason(problem))
        }
    }

    func testSamsungFirstOpenIsImmediateAndIgnoredCommandIsReported() async throws {
        // iPhone, Samsung (TestFlight build 27): TV açma komutunu alıp CouchSubs'ı açmıyordu; ekranda neden yoktu.
        let control = FakeControl(foreground: [])
        var time = ContinuousClock.now
        var results: [TVOpenProblem?] = []
        let keeper = TVKeeper(connect: { control }, appId: "x", params: [:], appConnected: { false },
                              onOpenResult: { results.append($0) }, now: { time })
        await keeper.tick()                     // çeviri başlar başlamaz (beklemeden) açar
        XCTAssertEqual(control.launches.count, 1)
        XCTAssertEqual(results, [nil])
        time += .seconds(10)
        await keeper.tick()                     // henüz bekleniyor
        XCTAssertEqual(results, [nil])
        time += TVKeeper.samsungOpenCheck
        await keeper.tick()                     // uygulama bağlanmadı → "TV açmadı"
        XCTAssertEqual(results, [nil, .notOpened])
        time += .seconds(10)
        await keeper.tick()                     // 30 sn doldu → yeniden açar; neden satırı silinmez
        XCTAssertEqual(control.launches.count, 2)
        XCTAssertEqual(results, [nil, .notOpened])
        keeper.reconnect()                      // "Otomatik açmayı dene": hemen açar
        await keeper.tick()
        XCTAssertEqual(control.launches.count, 3)
        XCTAssertEqual(results, [nil, .notOpened, nil])
        XCTAssertNotNil(TVOpenText.reason(.notOpened))
    }

    func testSamsungUnconfirmedAppIsReportedAsNotInstalled() async throws {
        // Samsung 7 Series 2018 (21 Kas): kurulu olduğu doğrulanmayan uygulamaya açma komutu gitmez; ana ekran "TV
        // uygulamasını kurun" ve AS400 ipucunu gösterir, "TV yanıt vermedi" demez.
        let control = FakeControl(foreground: [])
        control.launchError = SamsungClient.SamsungError.notInstalled
        var results: [TVOpenProblem?] = []
        let keeper = TVKeeper(connect: { control }, appId: "x", params: [:], appConnected: { false },
                              onOpenResult: { results.append($0) })
        await keeper.tick()
        XCTAssertEqual(results, [.notInstalled])
        XCTAssertTrue(TVOpenText.reason(.notInstalled)!.contains("AS400"))
        XCTAssertTrue(TVOpenText.samsungServerHint.contains("Host PC IP"))
    }

    func testSamsungConnectedAppIsNotReportedAsNotOpened() async throws {
        let control = FakeControl(foreground: [])
        let connected = Flag()
        var time = ContinuousClock.now
        var results: [TVOpenProblem?] = []
        let keeper = TVKeeper(connect: { control }, appId: "x", params: [:], appConnected: { connected.value },
                              onOpenResult: { results.append($0) }, now: { time })
        await keeper.tick()
        connected.value = true
        time += TVKeeper.samsungOpenCheck
        await keeper.tick()
        connected.value = false                 // kullanıcı sonradan çıktı: yeni açma, eski komut "açmadı" sayılmaz
        time += .seconds(20)
        await keeper.tick()
        XCTAssertEqual(results, [nil, nil])
    }

    func testSamsungLauncherTriesDeveloperConnectionFirst() async throws {
        let remote = FakeControl(foreground: [])
        var remoteConnects = 0
        let bySdb = SamsungLauncher(openWithSdb: { _ in .launched }, connectRemote: { remoteConnects += 1; return remote })
        try await bySdb.launch(appId: "x", params: [:])
        XCTAssertEqual(remoteConnects, 0)
        let byRemote = SamsungLauncher(openWithSdb: { _ in .failed }, connectRemote: { remoteConnects += 1; return remote })
        try await byRemote.launch(appId: "x", params: [:])
        XCTAssertEqual(remoteConnects, 1)
        XCTAssertEqual(remote.launches.count, 1)
        XCTAssertEqual(remote.closes, 1)
        XCTAssertTrue(SamsungLauncher.sdbLaunched("launch app CouchSubsT.CouchSubs\napp_id[CouchSubsT.CouchSubs] launched\n"))
        XCTAssertFalse(SamsungLauncher.sdbLaunched("app_id[CouchSubsT.CouchSubs] launch start\napp_id[CouchSubsT.CouchSubs] launch failed"))
        XCTAssertFalse(SamsungLauncher.sdbLaunched(""))
    }

    /// TV yeni adres aldı (Samsung 55QN70F, 30 Kas): sdb eski adreste açamadı, uzaktan kumanda yolu TV'yi yeni adreste buldu.
    /// Tizen 9.0 8002'den açmayı yok saydığı için önce sdb yeni adreste bir kez daha denenir. Adres değişmediyse sdb yeniden
    /// denenmez, açma 8002'den gider (Windows SamsungLauncherTests ile aynı).
    func testSamsungLauncherRetriesDeveloperConnectionAtMovedAddress() async throws {
        let remote = FakeControl(foreground: [])
        var host = "192.168.1.20"
        var sdbHosts: [String] = []
        let moved = SamsungLauncher(openWithSdb: { _ in
            sdbHosts.append(host)
            return host == "192.168.1.20" ? .failed : .launched
        }, log: { _ in }, currentHost: { host }, connectRemote: { host = "192.168.1.35"; return remote })
        try await moved.launch(appId: "x", params: [:])
        XCTAssertEqual(sdbHosts, ["192.168.1.20", "192.168.1.35"])
        XCTAssertEqual(remote.launches.count, 0)
        XCTAssertEqual(remote.closes, 1)

        sdbHosts = []
        let still = SamsungLauncher(openWithSdb: { _ in sdbHosts.append(host); return .failed }, log: { _ in },
                                    currentHost: { host }, connectRemote: { remote })
        try await still.launch(appId: "x", params: [:])
        XCTAssertEqual(sdbHosts, ["192.168.1.35"])
        XCTAssertEqual(remote.launches.count, 1)
    }

    /// #1248: `was_execute` "resumed" dedi (uygulama çalışıyor, yalnız öne geldi). Başarısızlık sayılıp 8002 yoluna
    /// düşülmez (TV "AS400" diyordu); "launched"dan ayrılır.
    func testSamsungSdbReplyTellsResumedFromLaunched() {
        let resumed = "launch app CouchSubsT.CouchSubs\napp_id[CouchSubsT.CouchSubs] launch start\napp_id[CouchSubsT.CouchSubs] resumed\nspend time for wascmd is [82]ms"
        XCTAssertEqual(SamsungLauncher.sdbOpen(resumed), .resumed)
        XCTAssertFalse(SamsungLauncher.sdbLaunched(resumed))
        XCTAssertEqual(SamsungLauncher.sdbOpen("app_id[CouchSubsT.CouchSubs] launch start\napp_id[CouchSubsT.CouchSubs] launched"), .launched)
        XCTAssertEqual(SamsungLauncher.sdbOpen("app_id[CouchSubsT.CouchSubs] launch failed"), .failed)
        XCTAssertEqual(SamsungLauncher.sdbOpen("error: closed"), .failed)
    }

    /// "resumed": uygulama süre içinde kendisi bağlanırsa dokunulmaz; uzaktan kumanda yolu hiç denenmez.
    func testSamsungResumedAppThatReconnectsIsLeftAlone() async throws {
        let remote = FakeControl(foreground: [])
        var remoteConnects = 0
        var restarts: [Bool] = []
        let connected = Flag()
        let launcher = SamsungLauncher(openWithSdb: { restart in
            restarts.append(restart)
            connected.value = true
            return .resumed
        }, appConnected: { connected.value }, resumeWait: .seconds(2), poll: .milliseconds(10), log: { _ in },
           connectRemote: { remoteConnects += 1; return remote })
        try await launcher.launch(appId: "x", params: [:])
        XCTAssertEqual(restarts, [false])
        XCTAssertEqual(remoteConnects, 0)
    }

    /// "resumed" ve süre içinde bağlanmadı: uygulama sdb ile kapatılıp yeniden açılır; 8002'ye düşülmez.
    func testSamsungResumedAppThatStaysAwayIsRestarted() async throws {
        let remote = FakeControl(foreground: [])
        var remoteConnects = 0
        var restarts: [Bool] = []
        let lines = Lines()
        let launcher = SamsungLauncher(openWithSdb: { restart in
            restarts.append(restart)
            return restart ? .launched : .resumed
        }, appConnected: { false }, resumeWait: .milliseconds(50), poll: .milliseconds(10), log: { lines.add($0) },
           connectRemote: { remoteConnects += 1; return remote })
        try await launcher.launch(appId: "x", params: [:])
        XCTAssertEqual(restarts, [false, true])
        XCTAssertEqual(remoteConnects, 0)
        XCTAssertTrue(lines.all.contains { $0.contains("kapatılıp yeniden açılıyor") })

        // Kapatıp açma da olmadı: yine 8002'ye geçilmez (bekçi sonra yeniden dener).
        let stuck = SamsungLauncher(openWithSdb: { _ in .resumed }, appConnected: { false }, resumeWait: .milliseconds(20),
                                    poll: .milliseconds(5), log: { _ in }, connectRemote: { remoteConnects += 1; return remote })
        try await stuck.launch(appId: "x", params: [:])
        XCTAssertEqual(remoteConnects, 0)
    }

    /// sdb ile kapatıp açma sırası: was_kill (uygulama kimliği) → was_execute; TV hâlâ "resumed" derse paket kimliğiyle bir kez daha.
    func testSamsungRestartKillsThenExecutes() throws {
        var commands: [String] = []
        var pauses = 0
        let replies = ["0 was_execute": ["app_id[A.B] resumed", "app_id[A.B] launched"]]
        var executes = 0
        let result = try SamsungLauncher.openOverSdb(restart: true, appId: "A.B", packageId: "A", shell: { command in
            commands.append(command)
            guard command.hasPrefix("0 was_execute") else { return "" }
            defer { executes += 1 }
            return replies["0 was_execute"]![executes]
        }, pause: { pauses += 1 }, log: { _ in })
        XCTAssertEqual(result, .launched)
        XCTAssertEqual(commands, ["0 was_kill A.B", "0 was_execute A.B", "0 was_kill A", "0 was_execute A.B"])
        XCTAssertEqual(pauses, 2)

        commands = []
        let plain = try SamsungLauncher.openOverSdb(restart: false, appId: "A.B", packageId: "A", shell: { commands.append($0); return "app_id[A.B] resumed" },
                                                    pause: { XCTFail("beklenmemeli") }, log: { _ in })
        XCTAssertEqual(plain, .resumed)
        XCTAssertEqual(commands, ["0 was_execute A.B"])
    }

    /// Samsung: TV uygulaması hiç bağlanmazsa açma seyrelir (30 sn, 1, 2, 5 dk) ve en çok 6 deneme olur; eskiden çeviri boyunca
    /// 30 sn'de bir yeni uzaktan kumanda bağlantısı açılıyordu, TV bir süre sonra "Otomatik açılamadı" diyordu. "TV'de aç"
    /// (`reconnect`) sayacı sıfırlar (Windows ve Android ile aynı).
    func testSamsungOpenBacksOffAndStops() async throws {
        let control = FakeControl(foreground: [])
        var connects = 0
        let start = ContinuousClock.now
        var time = start
        let keeper = TVKeeper(connect: { connects += 1; return control }, appId: "x", params: [:], appConnected: { false },
                              now: { time })
        var at: [Int] = []
        for second in stride(from: 0, through: 3600, by: 5) {
            time = start + .seconds(second)
            let before = connects
            await keeper.tick()
            if connects > before { at.append(second) }
        }
        XCTAssertEqual(at, [0, 30, 90, 210, 510, 810])
        XCTAssertEqual(control.launches.count, 6)
        keeper.reconnect()                      // "TV'de aç": hemen açar, aralık yeniden 30 sn'den
        await keeper.tick()
        time += .seconds(25)
        await keeper.tick()
        time += .seconds(5)
        await keeper.tick()
        XCTAssertEqual(control.launches.count, 8)
    }

    func testSamsungOpenRuleResetsAfterAHealthyConnection() {
        var rule = SamsungOpenRule(maxAttempts: 2)
        XCTAssertTrue(rule.shouldTry(connected: false, now: 0))
        XCTAssertTrue(rule.shouldTry(connected: false, now: 30))
        XCTAssertFalse(rule.shouldTry(connected: false, now: 600))
        XCTAssertTrue(rule.exhausted)
        XCTAssertFalse(rule.shouldTry(connected: true, now: 660))     // bağlandı: TV'ye dokunulmaz
        XCTAssertFalse(rule.shouldTry(connected: true, now: 1260))    // 10 dk kesintisiz bağlı: sayaç sıfırlandı
        XCTAssertFalse(rule.exhausted)
        XCTAssertTrue(rule.shouldTry(connected: false, now: 1320))    // sonradan kapandı: yeniden açılır
        rule.reset()
        XCTAssertEqual(rule.attempts, 0)
    }

    func testSamsungIsLeftAloneWhileTheAppIsConnected() async throws {
        let control = FakeControl(foreground: [])
        let connected = Flag()
        var connects = 0
        let keeper = TVKeeper(connect: { connects += 1; return control }, appId: "com.couchsubs.tv", params: [:],
                              appConnected: { connected.value }, relaunchInterval: .milliseconds(200))
        await keeper.tick()                     // uygulama bağlı değil → aç ve bağlantıyı kapat
        XCTAssertEqual(control.launches.count, 1)
        XCTAssertEqual(control.closes, 1)
        await keeper.tick()                     // hemen yeniden açmaya çalışmaz
        XCTAssertEqual(connects, 1)
        connected.value = true
        try await Task.sleep(for: .milliseconds(250))
        for _ in 0..<5 { await keeper.tick() }  // uygulama bağlıyken TV'ye hiç dokunulmaz
        XCTAssertEqual(connects, 1)
        connected.value = false
        await keeper.tick()                     // uygulama kapandı → bir kez daha aç
        XCTAssertEqual(control.launches.count, 2)
    }
}

private final class Flag: @unchecked Sendable {
    private let lock = NSLock()
    private var stored = false
    var value: Bool {
        get { lock.withLock { stored } }
        set { lock.withLock { stored = newValue } }
    }
}

private final class Lines: @unchecked Sendable {
    private let lock = NSLock()
    private var stored: [String] = []
    func add(_ line: String) { lock.withLock { stored.append(line) } }
    var all: [String] { lock.withLock { stored } }
}
