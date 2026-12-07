// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import CouchSubsCore

/// Harita kartının tanı satırı (`MissionCard.trace`, #1717): satırların karedeki kutuları, kartta ne oldukları, kartın
/// tanınıp tanınmadığı ve blokları. Ortak deneme dosyası Fixtures/card-trace.json (Windows MissionCardTraceTests.cs ve
/// Android MissionCardTraceTest.kt aynı dosyayı okur).
final class MissionCardTraceTests: XCTestCase {
    private struct Vectors: Decodable {
        struct Line: Decodable { let text: String; let box: [Double] }
        struct Case: Decodable { let name: String; let lines: [Line]; let expected: String? }
        let cases: [Case]
    }

    func testSharedVectors() throws {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("card-trace.json")
        for vector in try JSONDecoder().decode(Vectors.self, from: Data(contentsOf: url)).cases {
            let lines = vector.lines.map { TextLine($0.text, box: TextBox(left: $0.box[0], top: $0.box[1], right: $0.box[2], bottom: $0.box[3])) }
            let cards = MissionCard.find(lines)
            let groups = cards.flatMap { MissionCard.groups($0, lines) }
            XCTAssertEqual(MissionCard.trace(lines, cards: cards, groups: groups), vector.expected, vector.name)
        }
    }

    func testBoxesArePlacedInTheFrame() {
        let lines = [
            TextLine("STEAL THE CAR FOR RAUL", box: TextBox(left: 0.0, top: 0.0, right: 0.5, bottom: 0.1)),
            TextLine("Brian's contact wants a car stolen from a", box: TextBox(left: 0.0, top: 0.12, right: 0.8, bottom: 0.18)),
            TextLine("chop shop in Salton before he'll agree to meet.", box: TextBox(left: 0.0, top: 0.19, right: 0.82, bottom: 0.25)),
        ]
        let trace = MissionCard.trace(lines, cards: [], groups: [], place: TextBox(left: 0.5, top: 0.5, right: 1.0, bottom: 1.0))
        XCTAssertTrue(trace?.contains("- \"STEAL THE CAR FOR RA\" 0.500,0.500 0.250×0.050") == true, trace ?? "nil")
    }
}
