// SPDX-License-Identifier: AGPL-3.0-only

@testable import CouchSubsCore
import Foundation
import XCTest
#if canImport(CoreGraphics)
import CoreGraphics
#endif

/// Satır başındaki konuşma işaretinin okunuşu ("II Let's go.") atılır, aynı repliğin iki okunuşu (işaretli/işaretsiz,
/// adlı/adsız) birbirinin yerine geçip TV'de sürekli yeniden çizilmez (GitHub #1443, GTA 6). Kurallar ortak deneme
/// dosyasından (Fixtures/speaker-mark.json; Windows SpeakerMarkTests.cs ve Android SpeakerMarkTest.kt aynı dosyayı okur).
final class SpeakerMarkTests: XCTestCase {
    private struct Vectors: Decodable {
        struct Pair: Decodable { let `in`: String; let out: String }
        struct Pool: Decodable { let text: String; let accepts: Bool }
        struct Stabilizer: Decodable { let name: String; let reads: [String]; let actions: [String] }
        let clean: [Pair]
        let joined: [Pair]
        let pool: [Pool]
        let stabilizer: [Stabilizer]
        struct Speaker: Decodable { let `in`: String; let name: String?; let body: String? }
        struct Prefixed: Decodable { let source: String; let previous: String; let reread: Bool }
        let speaker: [Speaker]
        let prefixedReread: [Prefixed]
        struct Trailing: Decodable { let `in`: String; let others: String; let out: String }
        let trailing: [Trailing]
    }

    private func vectors() throws -> Vectors {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("speaker-mark.json")
        return try JSONDecoder().decode(Vectors.self, from: Data(contentsOf: url))
    }

    func testCleanDropsLeadingMark() throws {
        for vector in try vectors().clean { XCTAssertEqual(OcrNoise.clean(vector.in), vector.out, vector.in) }
    }

    func testJoinedRowDropsLeadingMark() throws {
        for vector in try vectors().joined { XCTAssertEqual(OcrNoise.withoutLeadingMark(vector.in), vector.out, vector.in) }
    }

    /// Satır sonundaki eşsiz kapanış imi ("You in?)") atılır; eşli parantez ve gülen yüz kalır (#1735 beta.124).
    func testTrailingCloserIsDropped() throws {
        for vector in try vectors().trailing {
            XCTAssertEqual(OcrNoise.withoutTrailingMark(vector.in, others: vector.others), vector.out, vector.in)
        }
    }

    /// Ayrı okunan ")" satır birleşince cümleye yapışmaz; iki satıra bölünen parantez ("(Laughs and" / "coughs)") kalır.
    func testReadingDropsTrailingCloser() {
        let split = Reading(lines: [TextLine("Lucia: Yeah. You in?", box: TextBox(left: 0.30, top: 0.80, right: 0.60, bottom: 0.85)),
                                    TextLine(")", box: TextBox(left: 0.61, top: 0.80, right: 0.62, bottom: 0.85))])
        XCTAssertEqual(split.withoutOcrNoise().joiningRows().withoutLeadingMarks().lines.map(\.text), ["Lucia: Yeah. You in?"])
        let glued = Reading(lines: [TextLine("Lucia: Yeah. You in?)", box: TextBox(left: 0.30, top: 0.80, right: 0.60, bottom: 0.85))])
        XCTAssertEqual(glued.withoutOcrNoise().lines.map(\.text), ["Lucia: Yeah. You in?"])
        let wrapped = Reading(lines: [TextLine("(Laughs and", box: TextBox(left: 0.30, top: 0.80, right: 0.60, bottom: 0.85)),
                                      TextLine("coughs)", box: TextBox(left: 0.30, top: 0.86, right: 0.50, bottom: 0.91))])
        XCTAssertEqual(wrapped.withoutOcrNoise().lines.map(\.text), ["(Laughs and", "coughs)"])
    }

    func testJoiningRowsKeepsMarkOutOfSentence() {
        let reading = Reading(lines: [TextLine("II", box: TextBox(left: 0.10, top: 0.80, right: 0.12, bottom: 0.85)),
                                      TextLine("Let's go.", box: TextBox(left: 0.13, top: 0.80, right: 0.30, bottom: 0.85))])
        XCTAssertEqual(reading.withoutOcrNoise().joiningRows().withoutLeadingMarks().lines.map(\.text), ["Let's go."])
    }

    func testPoolRejectsMarkedLine() throws {
        for vector in try vectors().pool { XCTAssertEqual(LinePool.accepts(vector.text), vector.accepts, vector.text) }
    }

    func testSpeakerColonReadAsParenthesis() throws {
        for vector in try vectors().speaker {
            let split = SpeakerPrefix.split(vector.in)
            XCTAssertEqual(split?.name, vector.name, vector.in)
            XCTAssertEqual(split?.body, vector.body, vector.in)
        }
    }

    @MainActor
    func testPrefixedRereadIsNotNewLine() throws {
        for vector in try vectors().prefixedReread {
            XCTAssertEqual(SubtitlePipeline.isPrefixedReread(vector.source, of: vector.previous), vector.reread, vector.source)
        }
    }

    #if canImport(CoreGraphics)
    /// Günlükteki dizi (#1443 beta.113): çevrilen satırın ardından başına çöp ya da bozuk ad okunmuş hali gelir; replik
    /// ikinci kez çevrilmez. Bölge temizlendikten sonra aynı replik yine çevrilir.
    @MainActor
    func testPrefixedReadingIsTranslatedOnce() async {
        let cases = [("That sounds nice.", "Jason- That sounds nice."), ("Mind your step.", "lil.-- Mind your step."),
                     ("Mind your step.", "D/ Eiit: Mind your step."), ("Stranger: Ha! Never!!", "Strat-Iger: Ha! Never!"),
                     ("Okay, that's cool. Whenever you want to go..", "1_• Okay, that's cool. Whenever you want to go.."),
                     ("Good, head upstairs.", "Rati\" Good, head upstairs.")]
        for (line, prefixed) in cases {
            for hold in [false, true] {
                let translator = MarkTranslator()
                let requested = await translate(Array(repeating: line, count: 6) + Array(repeating: prefixed, count: 10),
                                                hold: hold, translator: translator)
                XCTAssertEqual(requested.count, 1, prefixed)
            }
        }
        let translator = MarkTranslator()
        let requested = await translate(Array(repeating: "That sounds nice.", count: 6) + Array(repeating: "", count: 12)
            + Array(repeating: "Jason- That sounds nice.", count: 6), hold: true, translator: translator)
        XCTAssertEqual(requested.count, 2)
    }

    @MainActor
    private func translate(_ frames: [String], hold: Bool, translator: MarkTranslator) async -> [String] {
        var time = 0
        let image = CGContext(data: nil, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!.makeImage()!
        let pipeline = SubtitlePipeline(reader: MarkReader(frames), translator: translator, server: MarkSender(), clock: { time })
        pipeline.holdReadings = hold
        for _ in frames {
            await pipeline.process(image, region: CropRegion())
            await pipeline.waitForTranslations()
            time += 150
        }
        return translator.requested
    }
    #endif

    func testVariantsDoNotReplaceEachOther() throws {
        for vector in try vectors().stabilizer {
            var time = 0
            var stabilizer = SubtitleStabilizer(clock: { time })
            var actions: [String] = []
            for read in vector.reads {
                switch stabilizer.feed(read) {
                case .translate(let text): actions.append("translate: \(text)")
                case .restore(let text): actions.append("restore: \(text)")
                case .clear: actions.append("clear: ")
                case .none: break
                }
                time += 100
            }
            XCTAssertEqual(actions, vector.actions, vector.name)
        }
    }
}

#if canImport(CoreGraphics)
private final class MarkReader: TextReader, @unchecked Sendable {
    var texts: [String]
    init(_ texts: [String]) { self.texts = texts }
    func read(_ image: CGImage) throws -> String { texts.isEmpty ? "" : texts.removeFirst() }
}
private final class MarkSender: SubtitleSending {
    func sendSubtitle(_ text: String, durationMs: Int, box: TextBox?, replaces: Bool) {}
    func clear() {}
}
private final class MarkTranslator: TextTranslator {
    var requested: [String] = []
    func translate(_ text: String) async throws -> String {
        requested.append(text)
        return "TR: " + text
    }
}
#endif
