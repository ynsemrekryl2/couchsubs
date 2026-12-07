// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import CouchSubsCore

/// Altyazı satırlarının kaynak özeti (CS-UPX35S): 30 sn'lik pencerede paket/önbellek/sözlük/aslı/motor sayıları, motor
/// adları ve motora giden ilk üç satırın başı. Ortak deneme dosyası Fixtures/translation-sources.json (Windows
/// TranslationSourcesTests.cs ve Android TranslationSourcesTest.kt aynı dosyayı okur).
final class TranslationSourcesTests: XCTestCase {
    func testSummaryLines() throws {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("translation-sources.json")
        let root = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
        let sources = TranslationSources(windowMs: root["windowMs"] as! Int)
        for item in root["records"] as! [[String: Any]] {
            let line = sources.record(origin: item["origin"] as! String, engine: item["engine"] as? String,
                                      source: item["source"] as! String, at: item["at"] as! Int)
            XCTAssertEqual(line, item["line"] as? String, "\(item)")
        }
    }

    func testProbeOrigin() {
        let probe = TranslationProbe()
        XCTAssertEqual(probe.origin().origin, TranslationSources.engine)
        XCTAssertNil(probe.origin().engine)
        probe.noteHit()
        XCTAssertEqual(probe.origin().origin, TranslationSources.cache)
        probe.noteGlossary()
        XCTAssertEqual(probe.origin().origin, TranslationSources.glossary)
        probe.noteFresh(engine: "deepl")
        probe.noteFresh(engine: "apple")
        XCTAssertEqual(probe.origin().origin, TranslationSources.engine)
        XCTAssertEqual(probe.origin().engine, "apple")
    }

    /// Ücretsiz çevirmen: motora giden cümle motor, ikinci kez önbellek, sözlükteki tam satır sözlük sayılır.
    func testFreeTranslatorNotesItsSources() async throws {
        let cache = TranslationCache(engine: "apple")
        // Uygulamayla gelen sözlükte "Reloading!" tam satır karşılığı var (#1713).
        let translator = FreeLineTranslator(cache: cache, glossary: .builtInOnly())
        func origin(_ text: String) async throws -> (origin: String, engine: String?) {
            let probe = TranslationProbe()
            _ = try await TranslationProbe.$current.withValue(probe) {
                try await translator.translate(text) { "TR " + $0 }
            }
            return probe.origin()
        }
        let first = try await origin("Where are you going?")
        XCTAssertEqual(first.origin, TranslationSources.engine)
        XCTAssertEqual(first.engine, "apple")
        let second = try await origin("Where are you going?")
        XCTAssertEqual(second.origin, TranslationSources.cache)
        let line = try await origin("Reloading!")
        XCTAssertEqual(line.origin, TranslationSources.glossary)
    }
}
