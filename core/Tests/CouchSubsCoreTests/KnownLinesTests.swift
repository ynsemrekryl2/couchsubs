// SPDX-License-Identifier: AGPL-3.0-only
#if canImport(CoreGraphics)
import CoreGraphics
import XCTest
@testable import CouchSubsCore

private final class KnownReader: TextReader, @unchecked Sendable {
    var texts: [String]
    init(_ texts: [String]) { self.texts = texts }
    func read(_ image: CGImage) throws -> String { texts.isEmpty ? "" : texts.removeFirst() }
}
private final class KnownSender: SubtitleSending {
    var sent: [String] = []
    var clears = 0
    func sendSubtitle(_ text: String, durationMs: Int, box: TextBox?, replaces: Bool) { sent.append(text) }
    func clear() { clears += 1 }
}
private final class KnownTranslator: TextTranslator {
    var requested: [String] = []
    func translate(_ text: String) async throws -> String {
        requested.append(text)
        return "TR: " + GrowingLinesTests.rot13(text)
    }
}

/// Bilinen satırlar kapısı (`KnownLines`): ortak deneme dosyası Fixtures/known-lines.json (tools/packs/knownfixture.py;
/// Windows KnownLinesTests.cs ve Android KnownLinesTest.kt aynı dosyayı okur).
@MainActor
final class KnownLinesTests: XCTestCase {
    private func fixture() throws -> [String: Any] {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("known-lines.json")
        return try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
    }

    private func known() throws -> KnownLines {
        let set = try fixture()["set"] as! [String: Any]
        return try KnownLines.decode(JSONSerialization.data(withJSONObject: set), name: "gta-6-known")
    }

    func testDecode() throws {
        let lines = try known()
        XCTAssertEqual(lines.id, "gta-6-known")
        XCTAssertEqual(lines.title, "Grand Theft Auto VI (bilinen satırlar)")
        XCTAssertGreaterThan(lines.count, 10)
        XCTAssertNotNil(lines.fuzzy)
        XCTAssertThrowsError(try KnownLines.decode(Data(#"{"format":2,"entries":{"00":"x"}}"#.utf8), name: "x"))
    }

    func testCases() throws {
        let lines = try known()
        for item in try fixture()["cases"] as! [[String: Any]] {
            let read = item["read"] as! String
            let verdict = lines.check(read)
            if item["text"] is NSNull {
                XCTAssertNil(verdict, "\(read): \(item["why"] ?? "")")
                continue
            }
            XCTAssertEqual(verdict?.text, item["text"] as? String, read)
            XCTAssertEqual(verdict?.dropped, item["dropped"] as? [String] ?? [], read)
            XCTAssertEqual(verdict.map { "\($0.how)" }, (item["how"] as? String).map(Self.how), read)
        }
    }

    /// Dosyadaki adı günlükteki ada.
    private static func how(_ name: String) -> String {
        ["exact": KnownLines.How.exact, "sentences": .sentences, "corrected": .corrected, "fuzzy": .fuzzy][name]!.description
    }

    func testLibraryFindsSetByGameAndPacksSkipIt() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        let set = try fixture()["set"] as! [String: Any]
        try JSONSerialization.data(withJSONObject: set).write(to: directory.appendingPathComponent("gta-6-known.json"))
        try Data(#"{"format":1,"id":"gta-6","title":"Grand Theft Auto VI","entries":{"0123456789abcdef":"Tamam."}}"#.utf8)
            .write(to: directory.appendingPathComponent("gta-6.json"))
        let library = KnownLinesLibrary(directories: [directory])
        // İlk istek beklemez (okuma arka planda başlar); hazır olunca küme gelir.
        library.warmUp()
        XCTAssertEqual(library.lines(forGame: "Grand Theft Auto VI")?.count, try known().count)
        XCTAssertNotNil(library.lines(forGame: "GTA 6"))
        XCTAssertNotNil(library.lines(forGame: "Grand Theft Auto VI™"))
        XCTAssertNil(library.lines(forGame: "Mafia: The Old Country"))
        XCTAssertNil(library.lines(forGame: nil))
        let packs = GamePackLibrary(bundled: nil, user: directory)
        XCTAssertEqual(packs.packs.map(\.id), ["gta-6"])
    }

    func testGateLogsSetChangesAndCachesVerdicts() throws {
        let directory = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        defer { try? FileManager.default.removeItem(at: directory) }
        try JSONSerialization.data(withJSONObject: try fixture()["set"] as! [String: Any])
            .write(to: directory.appendingPathComponent("gta-6-known.json"))
        let library = KnownLinesLibrary(directories: [directory])
        library.warmUp()
        var game: String? = "Grand Theft Auto VI"
        var log: [String] = []
        let gate = library.gate(game: { game }, log: { log.append($0) })
        XCTAssertEqual(gate("OPEN"), .unknown)
        XCTAssertEqual(gate("OPEN"), .unknown)
        guard case .known(let verdict) = gate("Okay.") else { return XCTFail("Okay. bilinmeli") }
        XCTAssertEqual(verdict.text, "Okay.")
        XCTAssertEqual(log.count, 1, "\(log)")
        XCTAssertTrue(log[0].contains("kümesi etkin"), log[0])
        game = "Mafia: The Old Country"
        XCTAssertEqual(gate("OPEN"), .open)
        XCTAssertEqual(log.count, 2, "\(log)")
        XCTAssertTrue(log[1].contains("kümesi yok"), log[1])
    }

    private var image: CGImage {
        CGContext(data: nil, width: 64, height: 64, bitsPerComponent: 8, bytesPerRow: 0,
            space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!.makeImage()!
    }

    func testPipeline() async throws {
        let lines = try known()
        for item in try fixture()["pipeline"] as! [[String: Any]] {
            let name = item["name"] as! String
            let pack = item["pack"] as! [String: String]
            var reads: [String] = []
            for read in item["reads"] as! [[String: Any]] {
                reads += Array(repeating: read["text"] as! String, count: read["times"] as! Int)
            }
            let frameMs = item["frameMs"] as! Int
            var time = 0
            let translator = KnownTranslator(), sender = KnownSender()
            var log: [String] = []
            var offers: [String] = []
            let pipeline = SubtitlePipeline(reader: KnownReader(reads), translator: translator, server: sender, clock: { time },
                                            packOnly: item["packOnly"] as? Bool ?? false)
            pipeline.packLookup = { pack[$0].map { PackMatch(text: $0, spoken: []) } }
            pipeline.onPackMiss = { offers.append($0) }
            if item["gate"] as! Bool { pipeline.knownLookup = { KnownGate.check($0, in: lines) } }
            pipeline.onLog = { log.append($0) }
            for _ in reads {
                await pipeline.process(image, region: CropRegion())
                await pipeline.waitForTranslations()
                time += frameMs
            }
            await pipeline.waitForTranslations()
            let shown = sender.sent.map { $0.hasPrefix("TR: ") ? GrowingLinesTests.rot13(String($0.dropFirst(4))) : $0 }
            let trace = "\(name)\nmotor: \(translator.requested)\ngösterilen: \(shown)\nhavuz: \(offers)\n"
                + "temizleme: \(sender.clears)\n" + log.joined(separator: "\n")
            let expect = item["expect"] as! [String: Any]
            XCTAssertEqual(translator.requested, expect["engineCalls"] as! [String], trace)
            XCTAssertEqual(shown, expect["shown"] as! [String], trace)
            XCTAssertEqual(offers, expect["poolOffers"] as! [String], trace)
            XCTAssertGreaterThanOrEqual(sender.clears, expect["minClears"] as! Int, trace)
            if let most = expect["maxClears"] as? Int { XCTAssertLessThanOrEqual(sender.clears, most, trace) }
            if let text = expect["logContains"] as? String { XCTAssertTrue(log.contains { $0.contains(text) }, trace) }
            XCTAssertEqual(log.contains { $0.contains("oyun metninde yok, atlandı") }, expect["skippedLog"] as! Bool, trace)
        }
    }

    /// Gerçek kümeyle (repoda yok): `COUCHSUBS_KNOWN_FILE=…/gta-6-known.json.gz swift test --filter KnownLinesTests`.
    /// Ortam değişkeni yoksa atlanır. `COUCHSUBS_KNOWN_PROBE` dosyası verilirse her satırı "kabul/ret" diye yazar.
    func testRealSetIfAvailable() throws {
        let environment = ProcessInfo.processInfo.environment
        guard let path = environment["COUCHSUBS_KNOWN_FILE"] else { throw XCTSkip("COUCHSUBS_KNOWN_FILE yok") }
        let start = Date()
        let lines = try KnownLines.decode(Data(contentsOf: URL(fileURLWithPath: path)), name: "gta-6-known")
        print("küme: \(lines.count) anahtar, imza: \(lines.fuzzy?.count ?? 0), yükleme \(Int(Date().timeIntervalSince(start) * 1000)) ms")
        for sign in ["OPEN", "NO PARKING", "Sale", "VICE CITY", "PHARMACY", "Leonida Keys"] {
            XCTAssertNil(lines.check(sign), sign)
        }
        guard let probe = environment["COUCHSUBS_KNOWN_PROBE"] else { return }
        let text = try String(contentsOfFile: probe, encoding: .utf8)
        var slowest = 0.0
        for read in text.components(separatedBy: "\n\n").map({ $0.trimmingCharacters(in: .whitespacesAndNewlines) })
            where !read.isEmpty {
            let began = Date()
            let verdict = lines.check(read)
            slowest = max(slowest, Date().timeIntervalSince(began))
            let shown = read.replacingOccurrences(of: "\n", with: " / ")
            print(verdict.map { "KABUL (\($0.how)) \(shown)" + ($0.dropped.isEmpty ? "" : "  [atılan: \($0.dropped)]")
                + ($0.text == read || !$0.dropped.isEmpty ? "" : "  → \($0.text)") }
                ?? "RET   \(shown)")
        }
        print("en yavaş kontrol: \(Int(slowest * 1000)) ms")
    }
}
#endif
