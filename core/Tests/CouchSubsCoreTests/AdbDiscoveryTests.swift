// SPDX-License-Identifier: AGPL-3.0-only

import Foundation
import XCTest
@testable import CouchSubsCore

/// Kablosuz hata ayıklamanın bağlantı portu mDNS ile (#1433): formda yalnız IP yazılınca port TV'nin duyurusundan doldurulur.
/// Ortak deneme dosyası (Fixtures/adb-mdns.json) Windows ve Android'le aynı.
final class AdbDiscoveryTests: XCTestCase {
    private func fixture() throws -> [String: Any] {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("adb-mdns.json")
        return try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
    }

    private func bytes(_ hex: String) -> [UInt8] {
        var out: [UInt8] = []
        var index = hex.startIndex
        while index < hex.endIndex {
            let next = hex.index(index, offsetBy: 2)
            out.append(UInt8(hex[index..<next], radix: 16)!)
            index = next
        }
        return out
    }

    func testSharedMdnsCases() throws {
        let fixture = try fixture()
        XCTAssertEqual(AdbDiscovery.query().map { String(format: "%02x", $0) }.joined(), fixture["query"] as? String)
        for item in fixture["cases"] as! [[String: Any]] {
            let expected = item["port"] as? Int
            XCTAssertEqual(AdbDiscovery.connectPort(packet: bytes(item["packet"] as! String), source: item["source"] as! String,
                                                    host: item["host"] as! String), expected, item["name"] as! String)
        }
    }

    func testPortIsFilledFromAFakeResponder() async throws {
        // Sahte TV: sorguyu alınca ortak deneme dosyasındaki ilk yanıtı (port 41234) geri yollar.
        let answer = bytes(((try fixture()["cases"] as! [[String: Any]])[0]["packet"] as! String))
        let fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        XCTAssertGreaterThanOrEqual(fd, 0)
        defer { close(fd) }
        var address = sockaddr_in()
        address.sin_family = sa_family_t(AF_INET)
        address.sin_addr.s_addr = inet_addr("127.0.0.1")
        var length = socklen_t(MemoryLayout<sockaddr_in>.size)
        withUnsafeMutablePointer(to: &address) {
            $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                _ = Darwin.bind(fd, $0, length)
                _ = getsockname(fd, $0, &length)
            }
        }
        let port = UInt16(bigEndian: address.sin_port)
        let received = Responder(fd: fd, answer: answer)
        let found = await AdbDiscovery.findConnectPort(host: "127.0.0.1", timeout: .seconds(3), targets: [("127.0.0.1", port)])
        XCTAssertEqual(found, 41234)
        XCTAssertEqual(received.wait(), AdbDiscovery.query())
    }

    func testSilentNetworkGivesNoPort() async {
        // Hiçbir şey dinlemiyor: süre dolunca nil.
        let found = await AdbDiscovery.findConnectPort(host: "127.0.0.1", timeout: .milliseconds(600), targets: [("127.0.0.1", 9)])
        XCTAssertNil(found)
    }

    func testMissingPortIsFilledOrPairingIsNotWasted() async throws {
        var paired = 0
        // Port formda var: aranmaz.
        var result = await AdbDiscovery.resolvePort(port: 46873, pairs: true, discover: { XCTFail("aranmamalı"); return nil },
                                                    pair: { paired += 1 })
        XCTAssertEqual(result, .port(46873, pairs: true))
        // Ağda bulundu: eşleme kurulumda.
        result = await AdbDiscovery.resolvePort(port: 0, pairs: true, discover: { 41234 }, pair: { paired += 1 })
        XCTAssertEqual(result, .port(41234, pairs: true))
        XCTAssertEqual(paired, 0)
        // Bulunamadı, kod yok: port istenir.
        result = await AdbDiscovery.resolvePort(port: 0, pairs: false, discover: { nil }, pair: { paired += 1 })
        XCTAssertEqual(result, .needPort)
        // Bulunamadı, kod var: yalnız eşlenir, port istenir.
        result = await AdbDiscovery.resolvePort(port: 0, pairs: true, discover: { nil }, pair: { paired += 1 })
        XCTAssertEqual(result, .pairedNeedPort)
        XCTAssertEqual(paired, 1)
        // Eşlemeden sonra bulundu: kurulum kodsuz.
        var answers: [Int?] = [nil, 41234]
        result = await AdbDiscovery.resolvePort(port: 0, pairs: true, discover: { answers.removeFirst() }, pair: { paired += 1 })
        XCTAssertEqual(result, .port(41234, pairs: false))
    }

    /// #1757 (CS-JQE8YD, CS-DS23XU): TV yeniden başlayınca kablosuz hata ayıklamanın portu değişti (41153 → 38981). Ağda
    /// bulunan port yalnız yeniyse ve bağlantı kabul ediyorsa kullanılır (Windows AdbWireless, Android AdbMode ile aynı).
    func testChangedWirelessPortIsFollowedOnlyWhenItIsNewAndAnswers() async {
        var moved = await AdbDiscovery.followPort(saved: 41153, reachable: { $0 == 38981 }, discover: { 38981 })
        XCTAssertEqual(moved, 38981)
        moved = await AdbDiscovery.followPort(saved: 41153, reachable: { _ in true }, discover: { 41153 })
        XCTAssertNil(moved)
        moved = await AdbDiscovery.followPort(saved: 41153, reachable: { _ in true }, discover: { nil })
        XCTAssertNil(moved)
        moved = await AdbDiscovery.followPort(saved: 41153, reachable: { _ in false }, discover: { 38981 })
        XCTAssertNil(moved)
        XCTAssertEqual(AdbDiscovery.portChangedLine(old: 41153, new: 38981), "kablosuz hata ayıklama portu değişti: 41153 → 38981")
    }
}

/// Sahte mDNS yanıtlayıcısı: bir sorgu alır, verilen yanıtı gönderene yollar.
private final class Responder: @unchecked Sendable {
    private let done = DispatchSemaphore(value: 0)
    private var query: [UInt8] = []

    init(fd: Int32, answer: [UInt8]) {
        Thread.detachNewThread { [self] in
            var buffer = [UInt8](repeating: 0, count: 2048)
            var from = sockaddr_in()
            var length = socklen_t(MemoryLayout<sockaddr_in>.size)
            let count = withUnsafeMutablePointer(to: &from) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { recvfrom(fd, &buffer, buffer.count, 0, $0, &length) }
            }
            if count > 0 {
                query = Array(buffer[0..<count])
                _ = answer.withUnsafeBytes { bytes in
                    withUnsafePointer(to: &from) {
                        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { sendto(fd, bytes.baseAddress, bytes.count, 0, $0, length) }
                    }
                }
            }
            done.signal()
        }
    }

    func wait() -> [UInt8] {
        _ = done.wait(timeout: .now() + 5)
        return query
    }
}
