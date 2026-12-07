// SPDX-License-Identifier: AGPL-3.0-only

import CoreGraphics
import Foundation
import ImageIO
import XCTest
@testable import CouchSubsCore

/// #1662 (Windows, TV): "Görev ve İpuçları" haritada görev kartıyla birlikte sağ alttaki tuş çubuğunu (Add Marker, Set
/// Destination, Exit) ve sekmeleri de çeviriyordu; eski "yalnız görev" ayarı ayarlar sadeleşince seçilemez olmuştu. Alt
/// anahtar "Tuş ipuçlarını da çevir" (`screenTextHelp`) kapalıyken tuş çubuğu satırları hazır alanın ve menü dışı otomatik
/// alanın okumasından atılır, yardım türü (sekmeler, tuş çubuğu) çevrilmez; görev kartı çevrilir. Gerçek kare
/// (testdata/frames/gta6-harita-kart.jpg, kayıtlı okuma ocr/screen). Windows (ButtonBarSwitchTests.cs) ve Android
/// (ButtonBarSwitchTest.kt) aynı.
@MainActor
final class ButtonBarSwitchTests: XCTestCase {
    private struct Lines: Decodable { let bar: [String]; let kept: [String] }
    private struct Fixture: Decodable {
        struct Word: Decodable { let text: String; let box: [Double] }
        struct Line: Decodable { let text: String; let box: [Double]?; let confidence: Double?; let words: [Word]? }
        struct Area: Decodable { let id: String; let region: [Double]; let lines: [Line] }
        let areas: [Area]
        let lines: [Line]
        let presets: [Area]
    }

    private static func box(_ v: [Double]) -> TextBox { TextBox(left: v[0], top: v[1], right: v[2], bottom: v[3]) }
    private static func region(_ v: [Double]) -> CropRegion { CropRegion(top: v[1], bottom: v[3], left: v[0], right: v[2]) }
    private static func line(_ line: Fixture.Line) -> TextLine {
        TextLine(line.text, box: line.box.map(box), confidence: line.confidence, words: line.words?.map { TextWord($0.text, box: box($0.box)) })
    }

    func testButtonBarLinesTable() throws {
        let url = FrameReplayTests.directory.appendingPathComponent("ocr/button-bar-lines.json")
        let lines = try JSONDecoder().decode(Lines.self, from: Data(contentsOf: url))
        for line in lines.bar { XCTAssertTrue(ScreenTextKind.isButtonBarLine(line), line) }
        for line in lines.kept { XCTAssertFalse(ScreenTextKind.isButtonBarLine(line), line) }
    }

    /// Haritanın alanları: görev kartı, sekmeler (dedektörün bulduğu), sağ alttaki tuş çubuğu ve hazır mesaj alanı.
    private func mapAreas() throws -> (image: CGImage, areas: [(area: ExtraArea, reading: Reading)]) {
        let directory = FrameReplayTests.directory
        let fixture = try JSONDecoder().decode(Fixture.self, from: Data(contentsOf: directory.appendingPathComponent("ocr/screen/gta6-harita-kart.json")))
        let source = try XCTUnwrap(CGImageSourceCreateWithURL(directory.appendingPathComponent("gta6-harita-kart.jpg") as CFURL, nil))
        let image = try XCTUnwrap(CGImageSourceCreateImageAtIndex(source, 0, nil))
        var areas: [(area: ExtraArea, reading: Reading)] = []
        // #1662 fotoğrafları: harita menü sayılmadığında (#1391) sekmeler ve kart menü dışı otomatik alandır.
        for area in fixture.areas where !area.lines.isEmpty {
            var extra = ExtraArea(id: area.id, name: "Auto", region: Self.region(area.region))
            extra.auto = true
            areas.append((extra, Reading(lines: area.lines.map(Self.line))))
        }
        // Sağ alttaki tuş çubuğu: karenin okumasından, alana oranlı kutularla.
        let bar = CropRegion(top: 0.68, bottom: 0.98, left: 0.82, right: 0.99)
        let width = bar.right - bar.left
        let height = bar.bottom - bar.top
        let barLines: [TextLine] = fixture.lines.compactMap { item in
            guard let b = item.box, b[0] >= bar.left, b[1] >= bar.top, b[3] <= bar.bottom else { return nil }
            return TextLine(item.text, box: TextBox(left: (b[0] - bar.left) / width, top: (b[1] - bar.top) / height,
                                                    right: (b[2] - bar.left) / width, bottom: (b[3] - bar.top) / height),
                            confidence: item.confidence)
        }
        XCTAssertEqual(barLines.count, 5)
        var barArea = ExtraArea(id: "auto-bar", name: "Auto", region: bar)
        barArea.auto = true
        areas.append((barArea, Reading(lines: barLines)))
        for preset in fixture.presets {
            areas.append((ExtraArea(id: preset.id, name: "Preset", region: Self.region(preset.region)), Reading(lines: preset.lines.map(Self.line))))
        }
        return (image, areas)
    }

    /// RegionWatcher'ın okuma yolu: kapalı türün alanı okunmaz, tuş çubuğu atılır, aday kurulur, türü kapalıysa çizilmez.
    /// Çizilen alanların paragrafları.
    private func drawn(buttonPrompts: Bool) throws -> [String: [String]] {
        let allows: (ScreenTextKind) -> Bool = { kind in
            switch kind {
            case .help: buttonPrompts
            case .menu, .other: false
            default: true
            }
        }
        let (image, areas) = try mapAreas()
        let screen = RegionWatcher.ScreenFrame(image)
        var drawn: [String: [String]] = [:]
        for (area, original) in areas {
            guard ScreenTextKind.reads(area, allows: allows) else { continue }
            // Harita açıkken hazır mesaj alanı tuş çubuğunu okumaz (#1717, CS-YE6CTV); RegionWatcher ile aynı.
            let source = ScreenTextKind.dropsMapBar(area, lines: original.lines.map(\.text)) ? Reading(lines: []) : original
            let reading = ScreenTextKind.dropsButtonBar(area, allows: allows) ? ScreenTextKind.withoutButtonBar(source) : source
            let crop = RegionCropper.crop(image, to: area.region)
            let made = RegionWatcher.candidate(reading, in: area.region, frame: crop, auto: area.auto, menu: area.menu,
                                               styled: true, kind: ScreenTextKind.of(area), screen: screen, beside: false)
            if made.paragraphs.isEmpty { continue }
            if area.auto, let kind = RegionWatcher.kind(area, made), !allows(kind) { continue }
            drawn[area.id] = made.paragraphs
        }
        return drawn
    }

    private static let barWords = ["RECENTER", "VIEW", "MARKER", "DESTINATION", "EXIT", "R3", "L3"]

    func testSwitchOffKeepsTheMissionCardAndDropsTheButtonBar() throws {
        let drawn = try drawn(buttonPrompts: false)
        let card = try XCTUnwrap(drawn["auto-1"], "\(drawn.keys)")
        XCTAssertTrue(card.contains { $0.contains("summer wear.") }, "\(card)")
        XCTAssertNil(drawn["auto-bar"])
        XCTAssertNil(drawn["auto-2"])
        for (id, paragraphs) in drawn {
            XCTAssertFalse(paragraphs.contains { p in Self.barWords.contains { p.contains($0) } }, "\(id): \(paragraphs)")
        }
    }

    func testSwitchOnTranslatesTheButtonBarToo() throws {
        let drawn = try drawn(buttonPrompts: true)
        XCTAssertNotNil(drawn["auto-1"])
        let bar = try XCTUnwrap(drawn["auto-bar"], "\(drawn.keys)")
        XCTAssertTrue(bar.contains { $0.contains("MARKER") }, "\(bar)")
        XCTAssertNotNil(drawn["auto-2"])
        // Gerçek karede mesaj alanı tuş çubuğunu ("RECENTER L3", "2D VIEW") ve kartın kesik satırlarını okuyor; çizilmez,
        // tuş çubuğu yalnız otomatik alandan (#1717, CS-YE6CTV).
        XCTAssertNil(drawn[GameAreaPresets.phoneId])
    }

    private struct MapBarMessages: Decodable { let dropped: [[String]]; let kept: [[String]] }

    /// #1717 (CS-YE6CTV, Windows beta.125, Xbox): harita açıkken hazır mesaj alanı tuş çubuğunu okuyunca yer adları
    /// ("STREETWEAR", "Bayside", kartın "DONKS" etiketi) satıra katılıyor, örtüler 5,6-6,3 boyda çiziliyordu. Günlükteki 5
    /// okuma mesaj alanında çizilmez; otomatik alanda ve gerçek mesaj kartında okuma sürer. Ortak veri
    /// (testdata/frames/ocr/map-bar-messages.json): Windows ve Android aynı dosyayı okur.
    func testMessagesAreaLeavesTheMapButtonBarToTheAutoArea() throws {
        let url = FrameReplayTests.directory.appendingPathComponent("ocr/map-bar-messages.json")
        let data = try JSONDecoder().decode(MapBarMessages.self, from: Data(contentsOf: url))
        let messages = try XCTUnwrap(GameAreaPresets.areas("GTA 6").first { $0.id == GameAreaPresets.phoneId })
        let auto = ExtraArea(id: "auto-2", name: ScreenTextDetector.areaName,
                             region: CropRegion(top: 0.69, bottom: 1.0, left: 0.84, right: 1.0), auto: true)
        for lines in data.dropped {
            XCTAssertTrue(ScreenTextKind.dropsMapBar(messages, lines: lines), "\(lines)")
            XCTAssertFalse(ScreenTextKind.dropsMapBar(auto, lines: lines), "\(lines)")
        }
        for lines in data.kept { XCTAssertFalse(ScreenTextKind.dropsMapBar(messages, lines: lines), "\(lines)") }
    }
}
