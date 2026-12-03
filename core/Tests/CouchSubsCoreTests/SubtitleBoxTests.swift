// SPDX-License-Identifier: AGPL-3.0-only
import XCTest
@testable import CouchSubsCore

#if canImport(CoreGraphics)
import CoreGraphics

/// "Üstünü örtsün" örtüsü yeni satırın çevirisini beklerken yanlardan İngilizce gösteriyordu (TCL Android TV katmanı, GTA 6:
/// iki kayıtta 420 yeni satırın 171'i eski örtünün dışında). Çeviriye giden yeni satırın kutusu çeviri beklenmeden TV'ye
/// gider (`subtitle-box`); aynı kutu yeniden gönderilmez. Windows (SubtitleBoxTests.cs) ve Android (SubtitleBoxTest.kt) aynı.
@MainActor
final class SubtitleBoxTests: XCTestCase {
    private final class Reader: TextReader, @unchecked Sendable {
        var readings: [Reading]
        init(_ readings: [Reading]) { self.readings = readings }
        func read(_ image: CGImage) throws -> String { try readLines(image, deep: false).text }
        func readLines(_ image: CGImage, deep: Bool) throws -> Reading { readings.isEmpty ? .empty : readings.removeFirst() }
    }
    private enum Event: Equatable {
        case box(TextBox)
        case subtitle(String, TextBox?)
    }
    private final class Sender: SubtitleSending {
        var events: [Event] = []
        func sendSubtitle(_ text: String, durationMs: Int, box: TextBox?, replaces: Bool) { events.append(.subtitle(text, box)) }
        func clear() {}
        func sendSubtitleBox(_ box: TextBox) { events.append(.box(box)) }
    }
    /// Çeviri başladığı anda TV'ye kaç kutu gitmiş olduğunu not eder.
    private final class Translator: TextTranslator {
        let sender: Sender
        var boxesAtStart: [String: Int] = [:]
        init(_ sender: Sender) { self.sender = sender }
        func translate(_ text: String) async throws -> String {
            boxesAtStart[text] = sender.events.filter { if case .box = $0 { true } else { false } }.count
            return Self.turkish[text] ?? "Çeviri yok"
        }
        static let turkish = [
            "We have to move now.": "Hemen gitmeliyiz.",
            "I told you this was a bad idea, but you never listen to me.": "Bunun kötü fikir olduğunu söyledim ama beni hiç dinlemiyorsun.",
            "Keep your head down.": "Başını eğik tut.",
            "We have to move now, before the cops show up.": "Polis gelmeden hemen gitmeliyiz.",
        ]
    }

    private static func line(_ text: String, width: Double, top: Double = 0.84) -> Reading {
        Reading(lines: [TextLine(text, box: TextBox(left: 0.5 - width / 2, top: top, right: 0.5 + width / 2, bottom: 0.88),
                                 confidence: 0.95)])
    }

    private func run(_ frames: [Reading]) async -> (Sender, Translator) {
        var time = 0
        let sender = Sender()
        let translator = Translator(sender)
        let pipeline = SubtitlePipeline(reader: Reader(frames), translator: translator, server: sender, clock: { time })
        pipeline.packWait = 0
        pipeline.cleanWait = 0
        let image = CGContext(data: nil, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 0,
                              space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!.makeImage()!
        for _ in frames.indices {
            await pipeline.process(image, region: CropRegion(top: 0, bottom: 1, left: 0, right: 1))
            await pipeline.waitForTranslations()
            time += 500
        }
        return (sender, translator)
    }

    func testNewLineSendsItsBoxBeforeTheTranslation() async throws {
        let short = "We have to move now."
        let wide = "I told you this was a bad idea, but you never listen to me."
        let frames = Array(repeating: Self.line(short, width: 0.3), count: 4) + Array(repeating: Self.line(wide, width: 0.7), count: 4)
        let (sender, translator) = await run(frames)
        let subtitles = sender.events.compactMap { event -> (String, TextBox?)? in
            if case .subtitle(let text, let box) = event { return (text, box) } else { return nil }
        }
        XCTAssertEqual(subtitles.map(\.0), [short, wide].map { Translator.turkish[$0] })
        guard subtitles.count == 2 else { return }
        let wideBox = try XCTUnwrap(subtitles[1].1)
        XCTAssertGreaterThan(wideBox.right - wideBox.left, 0.6)
        // Geniş satırın kutusu çevirisi başlamadan gitti, çevirisi de aynı kutuyla geldi.
        let boxAt = try XCTUnwrap(sender.events.firstIndex(of: .box(wideBox)))
        let subtitleAt = try XCTUnwrap(sender.events.firstIndex(of: .subtitle(Translator.turkish[wide]!, wideBox)))
        XCTAssertLessThan(boxAt, subtitleAt)
        XCTAssertEqual(translator.boxesAtStart[wide], 2)
    }

    func testSameBoxIsNotSentAgain() async {
        let first = "We have to move now."
        let second = "Keep your head down."
        let frames = Array(repeating: Self.line(first, width: 0.4), count: 4) + Array(repeating: Self.line(second, width: 0.4), count: 4)
        let (sender, _) = await run(frames)
        let boxes = sender.events.filter { if case .box = $0 { true } else { false } }
        // İlk satırın kutusu bir kez gitti; ikinci satır aynı yerde, örtü zaten orada.
        XCTAssertEqual(boxes.count, 1)
        XCTAssertEqual(sender.events.filter { if case .subtitle = $0 { true } else { false } }.count, 2)
    }

    /// Ekrandaki satırın uzamış okuması yeni satır değildir: kutusu önceden gitmez (TV'de aynı çeviriyle gelen yeniden
    /// okuma örtüyü büyütmez; kırıntı karışmış kocaman kutu görev satırına inmesin).
    func testRevisionOfShownLineDoesNotSendItsBox() async {
        let first = "We have to move now."
        let grown = "We have to move now, before the cops show up."
        let frames = Array(repeating: Self.line(first, width: 0.3), count: 4) + Array(repeating: Self.line(grown, width: 0.6, top: 0.76), count: 4)
        let (sender, _) = await run(frames)
        let boxes = sender.events.filter { if case .box = $0 { true } else { false } }
        XCTAssertEqual(boxes.count, 1)
        XCTAssertEqual(sender.events.filter { if case .subtitle = $0 { true } else { false } }.count, 2)
    }
}
#endif
