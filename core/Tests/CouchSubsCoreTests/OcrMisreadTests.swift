// SPDX-License-Identifier: AGPL-3.0-only

@testable import CouchSubsCore
import Foundation
import XCTest
#if canImport(CoreGraphics)
import CoreGraphics
#endif

/// Yazı tanımanın altyazıda yaptığı iki okuma hatası (GTA 6): Latin satırda tek tük Kiril/Yunan harf ve iki kez okunan
/// konuşan adı. Kurallar ortak deneme dosyasından (Fixtures/ocr-misreads.json; Windows OcrMisreadTests.cs ve Android
/// OcrMisreadTest.kt aynı dosyayı okur).
final class OcrMisreadTests: XCTestCase {
    private struct Vectors: Decodable {
        struct Pair: Decodable { let `in`: String; let out: String }
        struct Line: Decodable { let read: String; let requested: String }
        let latin: [Pair]
        let repeatedName: [Pair]
        let pipeline: [Line]
        let letters: [Pair]
        struct Variant: Decodable { let reads: [String]; let requested: [String] }
        let variants: [Variant]
        struct Accents: Decodable { let clean: [String]; let damaged: [String] }
        let accents: Accents
    }

    private func vectors() throws -> Vectors {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("ocr-misreads.json")
        return try JSONDecoder().decode(Vectors.self, from: Data(contentsOf: url))
    }

    /// Adlardaki aksan ("César:", "But César, like…") bozuk okuma sayılmaz, satır bekletilmez; gerçek çöp ("Yasmåfii?")
    /// bozuk (#1735 g1033).
    func testAccentedNamesAreNotMisreads() throws {
        let accents = try vectors().accents
        for line in accents.clean {
            XCTAssertFalse(Rereads.looksMisread(line), line)
            XCTAssertFalse(Rereads.discards(line), line)
        }
        for line in accents.damaged { XCTAssertTrue(Rereads.looksMisread(line), line) }
    }

    func testStrayLookalikeLettersBecomeLatin() throws {
        for vector in try vectors().latin { XCTAssertEqual(LatinLookalikes.fold(vector.in), vector.out, vector.in) }
    }

    /// Yazı tanımanın harf hataları (#1576 beta.121): sondaki ünlemin kesme okunuşu, "VV", "-r HE", bölünmüş "Y o".
    func testLetterMisreadsAreRepaired() throws {
        for vector in try vectors().letters { XCTAssertEqual(OcrLetters.repair(vector.in), vector.out, vector.in) }
    }

    /// Ekran yazısında yalnız harf karışmaları düzelir (#1576 Mortal Shell II "NFW WEAPON ACQUIRED"); ünlem kuralı altyazıya özgü.
    func testScreenTextGetsOnlyLetterRepairs() {
        XCTAssertEqual(OcrLetters.repairCaps("NFW WEAPON ACQUIRED"), "NEW WEAPON ACQUIRED")
        XCTAssertEqual(OcrLetters.repairCaps("YOU RE NOT READY"), "YOU'RE NOT READY")
        XCTAssertEqual(OcrLetters.repairCaps("Smash 'n' Grabs"), "Smash 'n' Grabs")
        XCTAssertEqual(OcrLetters.repairCaps("Watch your hands'"), "Watch your hands'")
    }

    /// Eşya alma bildirimi altyazının başına yapışınca atılır (#1713 Dark Souls Remastered); tek başına bildirim, üç noktasız
    /// ya da küçük harfli sayı satırı dokunulmaz.
    func testPickupNoticeIsCutFromSpeech() {
        XCTAssertEqual(OcrNoise.withoutLeadingMark("5 Estus Flask...I would hate to harm you after death...So, go now..."),
                       "...I would hate to harm you after death...So, go now...")
        XCTAssertEqual(OcrNoise.withoutLeadingMark("1 Undead Asylum F2 East Key ...Oh, and take this, too."),
                       "...Oh, and take this, too.")
        XCTAssertEqual(OcrNoise.withoutLeadingMark("5 Estus Flask"), "5 Estus Flask")
        XCTAssertEqual(OcrNoise.withoutLeadingMark("3 men came...They took it all."), "3 men came...They took it all.")
        XCTAssertEqual(OcrNoise.withoutLeadingMark("2 Days Later. We found him."), "2 Days Later. We found him.")
        XCTAssertEqual(OcrNoise.withoutLeadingMark("5 Estus Flask...OK"), "5 Estus Flask...OK")
    }

    func testRepeatedSpeakerNameIsCollapsed() throws {
        for vector in try vectors().repeatedName {
            XCTAssertEqual(SpeakerPrefix.collapsingRepeatedName(vector.in), vector.out, vector.in)
        }
    }

    #if canImport(CoreGraphics)
    /// Altyazı hattı okumayı çevirmeden önce düzeltir: çevirmene adsız, Latin harfli cümle gider.
    @MainActor
    func testPipelineTranslatesTheCorrectedLine() async throws {
        for vector in try vectors().pipeline {
            var time = 0
            let image = CGContext(data: nil, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 0,
                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!.makeImage()!
            let translator = MisreadTranslator()
            let frames = Array(repeating: vector.read, count: 6)
            let pipeline = SubtitlePipeline(reader: MisreadReader(frames), translator: translator, server: MisreadSender(),
                                            clock: { time })
            for _ in frames {
                await pipeline.process(image, region: CropRegion())
                await pipeline.waitForTranslations()
                time += 150
            }
            XCTAssertEqual(translator.requested, [vector.requested], vector.read)
        }
    }

    /// Aynı yerde art arda gelen bozuk okunuş az önce çevrilen satırın yerine yeniden çevrilmez (GTA 5, CS-5EVH2Y).
    @MainActor
    func testMisreadVariantIsNotTranslatedAgain() async throws {
        for vector in try vectors().variants {
            var time = 0
            let image = CGContext(data: nil, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 0,
                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!.makeImage()!
            let translator = MisreadTranslator()
            let frames = vector.reads.flatMap { Array(repeating: $0, count: 4) }
            let pipeline = SubtitlePipeline(reader: MisreadReader(frames), translator: translator, server: MisreadSender(),
                                            clock: { time })
            for _ in frames {
                await pipeline.process(image, region: CropRegion())
                await pipeline.waitForTranslations()
                time += 150
            }
            XCTAssertEqual(translator.requested, vector.requested, vector.reads.joined(separator: " | "))
        }
    }
    #endif
}

#if canImport(CoreGraphics)
private final class MisreadReader: TextReader, @unchecked Sendable {
    var texts: [String]
    init(_ texts: [String]) { self.texts = texts }
    func read(_ image: CGImage) throws -> String { texts.isEmpty ? "" : texts.removeFirst() }
}
private final class MisreadSender: SubtitleSending {
    func sendSubtitle(_ text: String, durationMs: Int, box: TextBox?, replaces: Bool) {}
    func clear() {}
}
private final class MisreadTranslator: TextTranslator {
    var requested: [String] = []
    func translate(_ text: String) async throws -> String {
        requested.append(text)
        return "TR: " + text
    }
}
#endif
