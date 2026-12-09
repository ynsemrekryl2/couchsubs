// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import CouchSubsCore

/// Bozuk okunan konuşan etiketinin bilinen adla onarımı (#1735 g1209). Ortak deneme dosyası Fixtures/speaker-labels.json;
/// Windows SpeakerLabelsTests ve Android SpeakerLabelsTest aynı dosyayı okur.
final class SpeakerLabelsTests: XCTestCase {
    private struct Case: Decodable {
        struct Step: Decodable {
            let line: String
            let expect: String
        }
        let name: String
        let learn: [String]
        let steps: [Step]
    }

    func testSharedCases() throws {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("speaker-labels.json")
        let cases = try JSONDecoder().decode([Case].self, from: Data(contentsOf: url))
        XCTAssertGreaterThanOrEqual(cases.count, 8)
        for item in cases {
            let labels = SpeakerLabels()
            item.learn.forEach(labels.learn)
            for step in item.steps {
                XCTAssertEqual(labels.repair(step.line).text, step.expect, "\(item.name): \(step.line)")
            }
        }
    }

    func testSimilarity() {
        XCTAssertEqual(SpeakerLabels.similarity(Array("cecal"), Array("local")), 0.6, accuracy: 1e-9)
        XCTAssertEqual(SpeakerLabels.similarity(Array(""), Array("abc")), 0, accuracy: 1e-9)
        XCTAssertEqual(SpeakerLabels.similarity(Array("abc"), Array("abc")), 1, accuracy: 1e-9)
    }
}
