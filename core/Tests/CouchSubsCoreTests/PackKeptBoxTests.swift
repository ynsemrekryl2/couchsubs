// SPDX-License-Identifier: AGPL-3.0-only
import XCTest
@testable import CouchSubsCore

/// Paket köşe yazısını, plakayı ya da tabelayı atlayınca TV'ye giden kutu yalnız kalan satırları kaplar (GTA 6, Android TV
/// kaydı: "MAY LEONIDA IN TEL / HB65 / D's moving up in the world, / so we get to pick up some of the slack." okununca
/// örtü iki satır yukarı uzanıyordu).
final class PackKeptBoxTests: XCTestCase {
    static let pack = [
        "D's moving up in the world,": "D yükseliyor,",
        "so we get to pick up some of the slack.": "o yüzden boşluğu biz dolduracağız.",
    ]

    func testLookupReportsTheSkippedCornerLines() throws {
        let found = try XCTUnwrap(PackLookup.match("MAY LEONIDA IN TEL\nHB65\nD's moving up in the world,\nso we get to pick up some of the slack.",
                                                   find: { Self.pack[$0] }))
        XCTAssertEqual(found.text, "D yükseliyor,\no yüzden boşluğu biz dolduracağız.")
        XCTAssertEqual(found.skipped, [0, 1])
        XCTAssertEqual(PackLookup.match("D's moving up in the world,\nso we get to pick up some of the slack.", find: { Self.pack[$0] })?.skipped, [])
    }
}

#if canImport(CoreGraphics)
import CoreGraphics

@MainActor
final class PackKeptBoxPipelineTests: XCTestCase {
    private final class Reader: TextReader, @unchecked Sendable {
        var readings: [Reading]
        init(_ readings: [Reading]) { self.readings = readings }
        func read(_ image: CGImage) throws -> String { try readLines(image, deep: false).text }
        func readLines(_ image: CGImage, deep: Bool) throws -> Reading { readings.isEmpty ? .empty : readings.removeFirst() }
    }
    private final class Sender: SubtitleSending {
        var boxes: [TextBox?] = []
        var texts: [String] = []
        func sendSubtitle(_ text: String, durationMs: Int, box: TextBox?, replaces: Bool) {
            texts.append(text)
            boxes.append(box)
        }
        func clear() {}
    }
    private final class Translator: TextTranslator {
        func translate(_ text: String) async throws -> String { "çeviri" }
    }

    private func line(_ text: String, top: Double, width: Double = 0.4) -> TextLine {
        TextLine(text, box: TextBox(left: 0.5 - width / 2, top: top, right: 0.5 + width / 2, bottom: top + 0.024), confidence: 0.95)
    }

    func testBoxLeavesOutTheSkippedPlateAndSign() async throws {
        var time = 0
        let sender = Sender()
        let block = Reading(lines: [line("MAY LEONIDA IN TEL", top: 0.80, width: 0.2), line("HB65", top: 0.83, width: 0.05),
                                    line("D's moving up in the world,", top: 0.868), line("so we get to pick up some of the slack.", top: 0.894)])
        let pipeline = SubtitlePipeline(reader: Reader([block, block]), translator: Translator(), server: sender, clock: { time })
        pipeline.packWait = 0
        pipeline.cleanWait = 0
        pipeline.packLookup = { PackLookup.match($0, find: { PackKeptBoxTests.pack[$0] }) }
        let image = CGContext(data: nil, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 0,
                              space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!.makeImage()!
        for _ in 0..<2 {
            await pipeline.process(image, region: CropRegion(top: 0, bottom: 1, left: 0, right: 1))
            await pipeline.waitForTranslations()
            time += 100
        }
        XCTAssertEqual(sender.texts, ["D yükseliyor,\no yüzden boşluğu biz dolduracağız."])
        let box = try XCTUnwrap(sender.boxes.first ?? nil)
        // Kutu yalnız iki altyazı satırını kaplar: üstteki plaka (0,83) ve tabela (0,80) dışarıda.
        XCTAssertEqual(box.top, 0.868, accuracy: 0.002)
        XCTAssertEqual(box.bottom, 0.918, accuracy: 0.002)
    }
}
#endif
