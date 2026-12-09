// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import CouchSubsCore

/// Android TV'nin yeni adresini bağlanan TV uygulamasından öğrenme (#1757; Windows `AndroidTvFollowTests`, Android
/// `AndroidTvFollowTest` ile aynı vakalar).
final class AndroidTVFollowTests: XCTestCase {
    private let saved = LGTV(name: "Salon TV", host: "192.168.1.100", brand: .androidTV)
    private let uuidA = "11111111-2222-3333-4444-555555555555"
    private let uuidB = "99999999-2222-3333-4444-555555555555"

    private func find(_ saved: LGTV, reporter: String = "192.168.1.101", openAdb: Set<String>,
                      cast: [String: LGTV] = [:], network: [LGTV]? = nil) async -> (LGTV, TVIdentity.Match)? {
        let searched = network
        return await AndroidTVFollow.find(saved: saved, reporter: reporter,
                                          adbOpen: { openAdb.contains($0) },
                                          identify: { cast[$0] },
                                          search: {
                                              guard let searched else { XCTFail("ağ aranmamalıydı"); return [] }
                                              return searched
                                          })
    }

    /// CS-SZ4Q7R: eski adreste (PS5 aldı) ADB reddediliyor, TV uygulaması .101'den bağlandı, ağdaki tek Android TV orada.
    func testMovesToReporterWhenSavedAdbIsClosedAndItIsTheOnlyAndroidTV() async {
        let result = await find(saved, openAdb: ["192.168.1.101"],
                                network: [LGTV(name: "Android TV", host: "192.168.1.101", brand: .androidTV)])
        XCTAssertEqual(result?.0, LGTV(name: "Salon TV", host: "192.168.1.101", brand: .androidTV))
        XCTAssertEqual(result?.1, .onlyOne)
    }

    /// Eski adresi alan cihaz (PS5) DIAL'a yanıt verip Android TV görünse de engel değil.
    func testDeviceThatTookTheOldAddressDoesNotBlock() async {
        let result = await find(saved, openAdb: ["192.168.1.101"],
                                network: [LGTV(name: "Android TV", host: "192.168.1.100", brand: .androidTV),
                                          LGTV(name: "Android TV", host: "192.168.1.101", brand: .androidTV)])
        XCTAssertEqual(result?.0.host, "192.168.1.101")
    }

    func testStaysWhenSavedAdbStillAnswers() async {
        let result = await find(saved, openAdb: ["192.168.1.100", "192.168.1.101"])
        XCTAssertNil(result)
    }

    func testStaysWhenAnotherAndroidTVIsOnTheNetwork() async {
        let result = await find(saved, openAdb: ["192.168.1.101"],
                                network: [LGTV(name: "Android TV", host: "192.168.1.101", brand: .androidTV),
                                          LGTV(name: "Yatak Odası", host: "192.168.1.120", brand: .androidTV)])
        XCTAssertNil(result)
    }

    func testMovesByUuidWithoutSearching() async {
        let identified = LGTV(name: "Salon TV", host: "192.168.1.100", brand: .androidTV, uuid: uuidA)
        let result = await find(identified, openAdb: [],
                                cast: ["192.168.1.101": LGTV(name: "Google TV", host: "192.168.1.101", brand: .androidTV, uuid: uuidA)])
        XCTAssertEqual(result?.0, LGTV(name: "Salon TV", host: "192.168.1.101", brand: .androidTV, uuid: uuidA))
        XCTAssertEqual(result?.1, .uuid)
    }

    func testDifferentUuidIsAnotherTV() async {
        let identified = LGTV(name: "Salon TV", host: "192.168.1.100", brand: .androidTV, uuid: uuidA)
        let result = await find(identified, openAdb: [],
                                cast: ["192.168.1.101": LGTV(name: "Google TV", host: "192.168.1.101", brand: .androidTV, uuid: uuidB)])
        XCTAssertNil(result)
    }

    func testReporterThatIsNotAnAndroidTVIsIgnored() async {
        let result = await find(saved, openAdb: [])
        XCTAssertNil(result)
    }

    func testWorthCheckingOnlyForAnotherAddressOfASavedAndroidTV() {
        XCTAssertTrue(AndroidTVFollow.worthChecking(saved: saved, reporter: "192.168.1.101", recentOthers: ["192.168.1.101"]))
        XCTAssertFalse(AndroidTVFollow.worthChecking(saved: saved, reporter: "192.168.1.100", recentOthers: []))
        XCTAssertFalse(AndroidTVFollow.worthChecking(saved: saved, reporter: "", recentOthers: []))
        XCTAssertFalse(AndroidTVFollow.worthChecking(saved: LGTV(name: "LG", host: "192.168.1.100", brand: .lg),
                                                     reporter: "192.168.1.101", recentOthers: []))
        XCTAssertFalse(AndroidTVFollow.worthChecking(saved: nil, reporter: "192.168.1.101", recentOthers: []))
        // İki kayıtsız adresten TV uygulaması bağlandı: hangisi olduğu bilinemez.
        XCTAssertFalse(AndroidTVFollow.worthChecking(saved: saved, reporter: "192.168.1.101",
                                                     recentOthers: ["192.168.1.101", "192.168.1.120"]))
    }

    func testTrackerForgetsOldReportersAndLimitsChecks() {
        var tracker = AndroidTVFollow.Tracker()
        let start = Date(timeIntervalSince1970: 1_000_000)
        XCTAssertEqual(tracker.note("192.168.1.120", now: start), ["192.168.1.120"])
        XCTAssertEqual(tracker.note("192.168.1.101", now: start.addingTimeInterval(AndroidTVFollow.recentWindow + 1)), ["192.168.1.101"])
        XCTAssertTrue(tracker.due("192.168.1.101", now: start))
        XCTAssertFalse(tracker.due("192.168.1.101", now: start.addingTimeInterval(30)))
        XCTAssertTrue(tracker.due("192.168.1.101", now: start.addingTimeInterval(AndroidTVFollow.checkInterval)))
    }

    func testMovedLine() {
        XCTAssertEqual(AndroidTVFollow.movedLine(from: "192.168.1.100", to: "192.168.1.101", how: .onlyOne),
                       "Android TV yeni adreste: 192.168.1.100 → 192.168.1.101 (ağdaki tek TV)")
    }
}
