// SPDX-License-Identifier: AGPL-3.0-only

import CoreGraphics
import XCTest
@testable import CouchSubsCore

/// Satır yeri vermeyen okuma (#1731). CS-6KD36K (iPhone 13 Pro Max, 1.0.21, Xbox, GTA 6): 02:38:29'da yazı tanıma süreç
/// genelinde kilitlendi, okumalar sistemin Canlı Metin hizmetine (`LiveTextRescuer`, yalnız metin) geçti ve uygulama
/// kapatılana dek orada kaldı (asıl okuyucuya dönüş satırı yok). Bu sürede "Ekranı çevir" her seferinde "Ekranda yazı
/// bulunamadı" dedi; haritada hazır alanların ve otomatik ekran yazısının çevirileri (görev listesi, harita kartı, tuş
/// çubuğu) alanların köşesinde üst üste çizildi. Satırlar günlükteki okumalardan.
@MainActor
final class PlacelessReadingTests: XCTestCase {
    private static let list = "STORY Take Care Of Jason Behind on Payments Earn Cash Painkiller Supplier Check on Jason OPTIONAL Pick Up a Gun"
    private static let card = "CHECK ON JASON You got a new ride and a way to make some money. Check on Jason back at the motel and get some rest."
    private static let bar = "RECENTER L 3D VIEW TR ADD MARKER SET DESTINATION CLOSE MENU"

    /// Canlı Metin yedeğinin döndürdüğü okuma: satırlar var, yerleri yok.
    private static var liveText: Reading { Reading(text: [list, card, bar].joined(separator: "\n")) }

    private static var placed: Reading {
        Reading(lines: [
            TextLine(list, box: TextBox(left: 0.13, top: 0.10, right: 0.30, bottom: 0.55)),
            TextLine(card, box: TextBox(left: 0.54, top: 0.42, right: 0.75, bottom: 0.60)),
            TextLine(bar, box: TextBox(left: 0.82, top: 0.80, right: 0.95, bottom: 0.96)),
        ])
    }

    func testLiveTextReadingLacksPlaces() {
        XCTAssertTrue(Self.liveText.lacksPlaces)
        XCTAssertFalse(Self.placed.lacksPlaces)
        XCTAssertFalse(Reading.empty.lacksPlaces, "boş okuma yersiz sayılmaz (ekranda gerçekten yazı yok)")
        // Tek satırının yeri bilinen okuma yersiz değildir.
        var mixed = Self.liveText
        mixed.lines[0].box = TextBox(left: 0.1, top: 0.1, right: 0.3, bottom: 0.2)
        XCTAssertFalse(mixed.lacksPlaces)
    }

    /// Belirtinin nedeni: ekran çevirisi yazıyı kendi yerine koyar, yersiz satırların hepsi atılır; ekranda yazı varken
    /// sonuç boştur ("Ekranda yazı bulunamadı"). Ekranı çevir artık yersiz okumada bunu değil kilidi söylüyor.
    func testWholeScreenGroupsNeedPlaces() {
        XCTAssertTrue(ScreenTranslation.groups(Self.liveText, wholeScreen: true).isEmpty)
        XCTAssertFalse(ScreenTranslation.groups(Self.placed, wholeScreen: true).isEmpty)
    }

    func testOnlyAutomaticAndPresetAreasNeedPlaces() {
        XCTAssertTrue(RegionWatcher.needsPlaces(ExtraArea(id: GameAreaPresets.helpId, name: "Help", region: Self.whole)))
        XCTAssertTrue(RegionWatcher.needsPlaces(ExtraArea(id: "auto-3", name: "Screen text", region: Self.whole, auto: true)))
        XCTAssertFalse(RegionWatcher.needsPlaces(ExtraArea(id: "mission", name: "Mission", region: Self.whole)))
    }

    private static let whole = CropRegion(top: 0, bottom: 1, left: 0, right: 1)

    private final class Reader: TextReader, @unchecked Sendable {
        var reading = Reading.empty
        func read(_ image: CGImage) throws -> String { reading.text }
        func read(_ image: CGImage, deep: Bool) throws -> String { try read(image) }
        func readLines(_ image: CGImage, deep: Bool) throws -> Reading { reading }
    }

    private final class Translator: TextTranslator {
        func translate(_ text: String) async throws -> String { "çeviri " + String(text.count) }
    }

    private final class Server: RegionSending {
        var sent: [(id: String, text: String)] = []
        func sendRegion(id: String, text: String, box: TextBox?, lineHeight: Double?) { sent.append((id, text)) }
        func clearRegions() {}
    }

    private let help = ExtraArea(id: GameAreaPresets.helpId, name: "Help", region: CropRegion(top: 0, bottom: 1, left: 0, right: 1))
    private var panel: CGImage { UiPanelTests.region({ _, _ in 28 }, text: 240, width: 320, height: 180) }

    /// Hazır alan (Help) yersiz okumada çizilmez: bütün görev listesi alanın köşesine tek yığın olarak çiziliyordu.
    func testPresetAreaIsNotDrawnFromAPlacelessReading() async {
        let reader = Reader(), server = Server()
        reader.reading = Reading(text: Self.list)
        var logs: [String] = []
        let watcher = RegionWatcher(reader: reader, translator: Translator(), server: server)
        watcher.onLog = { logs.append($0) }
        for _ in 0..<3 { await watcher.pass(panel, areas: [help]) }
        XCTAssertFalse(server.sent.contains { !$0.text.isEmpty }, "yersiz okuma hazır alana çizilmez (düzeltmeden önce \"çeviri 111\" tek kutu çiziliyordu)")
        XCTAssertEqual(logs.filter { $0.contains("satır yeri vermiyor") }.count, 1, "günlüğe alan başına bir kez")
    }

    /// Aynı alan satır yerli okumada her zamanki gibi çevrilir (gerileme yok).
    func testPresetAreaIsStillDrawnFromAPlacedReading() async {
        let reader = Reader(), server = Server()
        reader.reading = Reading(lines: [TextLine("Follow Vicki to the car.", box: TextBox(left: 0.1, top: 0.2, right: 0.9, bottom: 0.3))])
        let watcher = RegionWatcher(reader: reader, translator: Translator(), server: server)
        await watcher.pass(panel, areas: [help])
        await watcher.pass(panel, areas: [help])
        XCTAssertTrue(server.sent.contains { $0.id == GameAreaPresets.helpId && $0.text == "çeviri 24" })
    }

    /// Kilit, çeviri ekrandayken başlarsa gösterilen kutu yersiz okumayla yenilenmez; alan boş okunmuş sayılır.
    func testShownPresetTranslationIsNotReplacedByAPlacelessReading() async {
        let reader = Reader(), server = Server()
        reader.reading = Reading(lines: [TextLine("Follow Vicki to the car.", box: TextBox(left: 0.1, top: 0.2, right: 0.9, bottom: 0.3))])
        let watcher = RegionWatcher(reader: reader, translator: Translator(), server: server)
        await watcher.pass(panel, areas: [help])
        await watcher.pass(panel, areas: [help])
        let shown = server.sent.count
        reader.reading = Reading(text: Self.list)
        for _ in 0..<4 { await watcher.pass(panel, areas: [help]) }
        XCTAssertFalse(server.sent.dropFirst(shown).contains { $0.text == "çeviri \(Self.list.count)" })
    }
}
