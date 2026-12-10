// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import CouchSubsCore

/// "Ekranı çevir" günlük satırları (CS-K8SY6V). Ortak deneme dosyası Fixtures/screen-translate-log.json (Windows
/// ScreenTranslateLogTests.cs ve Android ScreenTranslateLogTest.kt aynı dosyayı okur).
final class ScreenTranslateLogTests: XCTestCase {
    func testLinesMatchFixture() throws {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("screen-translate-log.json")
        let root = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
        XCTAssertEqual(ScreenTranslateLog.started, root["started"] as? String)
        XCTAssertEqual(ScreenTranslateLog.removed, root["removed"] as? String)
        XCTAssertEqual(ScreenTranslateLog.maxMessage, root["maxMessage"] as? Int)
        for item in root["done"] as! [[String: Any]] {
            XCTAssertEqual(ScreenTranslateLog.done(items: item["items"] as! Int, milliseconds: item["ms"] as! Int,
                                                   reader: item["reader"] as! String), item["line"] as? String)
        }
        for item in root["failed"] as! [[String: Any]] {
            XCTAssertEqual(ScreenTranslateLog.failed(item["message"] as! String, milliseconds: item["ms"] as! Int),
                           item["line"] as? String)
        }
    }

    func testLongMessageIsCut() {
        let line = ScreenTranslateLog.failed(String(repeating: "a", count: 200), milliseconds: 1)
        XCTAssertEqual(line, "ekranı çevir: hata, 1 ms: " + String(repeating: "a", count: 159) + "…")
    }

    func testReaderName() {
        let placed = Reading(lines: [TextLine("Hi", box: TextBox(left: 0, top: 0, right: 1, bottom: 1))])
        XCTAssertEqual(ScreenTranslateLog.reader(placed), ScreenTranslateLog.vision)
        let placeless = Reading(lines: [TextLine("Hi")])
        XCTAssertEqual(ScreenTranslateLog.reader(placeless), ScreenTranslateLog.liveText)
    }

    /// Durdur'a basılınca iz silinmez, "durduruluyor" olur; açılışta yine raporlanır (durdurma sırasında çökme).
    func testStoppingMarkStillReportsUnexpectedEnd() throws {
        let defaults = TestDefaults.make("ScreenTranslateLogTests")
        let start = Date(timeIntervalSince1970: 1_000_000)
        XCTAssertNil(SessionHealth.stopping(nil, at: start))
        XCTAssertFalse(SessionHealth.clearsAfterStop(nil))
        var mark = SessionHealth.Mark(startedAt: start, lastLine: "oturum 10 dk; bellek 800 MB")
        XCTAssertFalse(SessionHealth.clearsAfterStop(mark))
        mark = try XCTUnwrap(SessionHealth.stopping(mark, at: start.addingTimeInterval(60)))
        SessionHealth.saveMark(mark, defaults)
        let loaded = SessionHealth.loadMark(defaults)
        XCTAssertEqual(loaded, mark)
        XCTAssertTrue(SessionHealth.clearsAfterStop(loaded))
        XCTAssertEqual(SessionHealth.unexpectedEnd(loaded),
                       "Önceki çeviri oturumu durdurulurken ya da durdurulduktan hemen sonra bitti (ön planda); son durum: oturum 10 dk; bellek 800 MB")
        // Eski sürümün izi (stoppingAt alanı yok) okunur, "durdurulmadan bitti" olarak.
        let old = Data(#"{"startedAt":0,"background":true}"#.utf8)
        defaults.set(old, forKey: SessionHealth.markKey)
        let legacy = try XCTUnwrap(SessionHealth.loadMark(defaults))
        XCTAssertNil(legacy.stoppingAt)
        XCTAssertEqual(SessionHealth.unexpectedEnd(legacy),
                       "Önceki çeviri oturumu durdurulmadan bitti (arka planda); son durum: ilk 10 dk içinde")
    }
}
