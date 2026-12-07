// SPDX-License-Identifier: AGPL-3.0-only

import Network
import XCTest
@testable import CouchSubsCore

final class TVReachTests: XCTestCase {
    private let saved = LGTV(name: "LG TV", host: "192.168.1.238")

    /// beta.89: TV 192.168.1.238'den .156'ya geçmişti; eski adres sessiz, TV ağda yeni adreste bulunur.
    func testSilentAddressFindsSameTVAtNewAddress() async {
        let moved = LGTV(name: "LG TV", host: "192.168.1.156")
        let location = await TVReach.locate(saved, responds: { _ in false }, search: {
            [moved, LGTV(name: "Salon", host: "192.168.1.40", brand: .samsung)]
        })
        XCTAssertEqual(location, .moved(moved))
    }

    func testRespondingAddressIsNotSearched() async {
        var searched = false
        let location = await TVReach.locate(saved, responds: { _ in true }, search: { searched = true; return [] })
        XCTAssertEqual(location, .here)
        XCTAssertFalse(searched)
    }

    func testSilentAndNotFoundIsSilent() async {
        let location = await TVReach.locate(saved, responds: { _ in false }, search: { [] })
        XCTAssertEqual(location, .silent)
    }

    /// Ağda iki tanınmayan LG varsa tahmin edilmez (başka odadaki TV'ye geçilmez).
    func testDoesNotGuessBetweenTwoUnknownTVs() async {
        let location = await TVReach.locate(saved, responds: { _ in false }, search: {
            [LGTV(name: "Yatak odası", host: "192.168.1.20"), LGTV(name: "Mutfak", host: "192.168.1.21")]
        })
        XCTAssertEqual(location, .silent)
    }

    func testRefusedConnectionCountsAsAnswer() {
        XCTAssertTrue(TVReach.isRefusal(.posix(.ECONNREFUSED)))
        XCTAssertFalse(TVReach.isRefusal(.posix(.ETIMEDOUT)))
        XCTAssertFalse(TVReach.isRefusal(.posix(.EHOSTUNREACH)))
        XCTAssertFalse(TVReach.isRefusal(.posix(.EHOSTDOWN)))
    }

    /// Yerel makinede kapalı kapı hemen reddeder: "yanıt veriyor" sayılır (TV açık ama o kapı kapalı).
    func testLocalRefusalIsAnAnswer() async {
        let answered = await TVReach.answers(host: "127.0.0.1", port: 9, timeout: .seconds(2))
        XCTAssertTrue(answered)
    }

    func testTexts() {
        XCTAssertEqual(TVReach.notRespondingLine, "TV bu adreste yanıt vermiyor (açık ve aynı ağda mı?)")
        XCTAssertEqual(TVReach.movedLine(from: "192.168.1.238", to: "192.168.1.156"),
                       "TV'nin adresi değişmiş: 192.168.1.238 → 192.168.1.156")
    }

    /// #1725 (LG OLED55B7V-Z, beta.123): TV yanıt veriyor ama geliştirici modu kapıları kapalı → Developer Mode süresi dolmuş.
    func testLGDevModeExpiryNeedsAnAnsweringTVWithDevModeOff() async {
        XCTAssertTrue(LGDevModeExpiry.detect(tvResponds: true, devModeOn: false))
        XCTAssertFalse(LGDevModeExpiry.detect(tvResponds: true, devModeOn: true))
        XCTAssertFalse(LGDevModeExpiry.detect(tvResponds: false, devModeOn: false))
        XCTAssertTrue(LGDevModeExpiry.logLine(host: "192.168.0.4").contains("192.168.0.4"))
        XCTAssertTrue(TVOpenText.lgDevModeExpiredReason.contains("Extend"))
        let empty = await LGDevModeExpiry.check(host: "")
        XCTAssertFalse(empty)
    }

    /// #1725: TV adımındaki arama ve eşleşme günlüğe yazılır (Windows TvReach ile aynı metin).
    func testPairingLines() {
        let lg = LGTV(name: "[LG] webOS TV OLED55B7V-Z", host: "192.168.0.4")
        XCTAssertEqual(TVReach.searchLine([]), "TV araması: ağda TV bulunamadı (TV açık ve aynı ağda mı?)")
        XCTAssertEqual(TVReach.searchLine([lg, LGTV(name: "Samsung", host: "192.168.0.7", brand: .samsung)]),
                       "TV araması: 2 TV (LG 192.168.0.4, Samsung 192.168.0.7)")
        XCTAssertEqual(TVReach.pairStartLine(lg), "--- TV eşleştirme: LG 192.168.0.4 (TV ekranında izin sorusu bekleniyor, en çok 60 sn)")
        XCTAssertEqual(TVReach.pairDoneLine(lg, launched: false), "TV eşleşti: LG 192.168.0.4; TV uygulaması açılamadı (TV'de kurulu değil)")
        XCTAssertEqual(TVReach.pairFailedLine(lg, error: SSAPClient.SSAPError.cannotConnect),
                       "TV eşleşmedi: LG 192.168.0.4: TV'nin kumanda kapıları (3001/3000) bağlantı kabul etmedi; TV'de LG Connect Apps (Ayarlar › Ağ) kapalı ya da adres yanlış")
        XCTAssertEqual(TVReach.pairFailedLine(lg, error: SSAPClient.SSAPError.rejected("timeout")),
                       "TV eşleşmedi: LG 192.168.0.4: TV'deki izin sorusu 60 sn içinde onaylanmadı (soru TV ekranında çıkar)")
        XCTAssertEqual(TVReach.pairFailedLine(lg, error: SSAPClient.SSAPError.rejected("403 User denied access")),
                       "TV eşleşmedi: LG 192.168.0.4: 403 User denied access")
    }
}
