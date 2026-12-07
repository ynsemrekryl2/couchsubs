// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import CouchSubsCore

/// Telefon düzeni ve liste kartı bölünmesi tanı satırları (#1654, CS-X8XTQS): TV'ye giden düzenin rolleri, liste kartı
/// sayısı ve avatarın gönderilip atlandığı; kişi adının ardından önizleme gelmeyince araya giren satırın rolü ve ilk 20
/// karakteri; otomatik ekran yazısının alan sayısı. Windows (PhoneCardLogTests.cs) ve Android (PhoneCardLogTest.kt) aynı metin.
final class PhoneCardLogTests: XCTestCase {
    private let png = "data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAIAAAAmkwkpAAAAEElEQVR4nGM4YaMBRwzEcQDxwxLBXOwG1wAAAABJRU5ErkJggg=="

    private func item(_ source: String, _ role: ScreenPhoneCard.Role, top: Double, unchanged: Bool = false,
                      translation: String? = nil, row: ScreenPhoneCard.ListRow? = nil) -> ScreenTranslation.Item {
        var item = ScreenTranslation.Item(source: source, translation: translation ?? source,
                                          box: TextBox(left: 0.8, top: 0.2 + top * 0.6, right: 0.9, bottom: 0.22 + top * 0.6),
                                          lineHeight: 0.018)
        item.unchanged = unchanged
        item.phone = ScreenPhoneCard.Placement(role: role, spot: TextBox(left: 0.3, top: top, right: 0.9, bottom: top + 0.03))
        item.listRow = row
        return item
    }

    func testContactFollowedByAnotherRowIsASplit() {
        let items = [
            item("Joey", .contact, top: 0.20, unchanged: true),
            item("Hey this is Joey", .preview, top: 0.24, translation: "Selam, ben Joey"),
            item("Shirley", .contact, top: 0.40, unchanged: true),
            item("Where are you right now honey?", .incoming, top: 0.44, translation: "Neredesin tatlım?"),
            item("Cal", .contact, top: 0.70, unchanged: true),
        ]
        let splits = ScreenPhoneCard.contactSplits(items)
        XCTAssertEqual(splits.count, 2)
        XCTAssertEqual(PhoneCardLog.splitLine(splits[0]),
                       "telefon liste kartı bölündü: \"Shirley\" adının ardından önizleme gelmedi (araya giren: incoming "
                        + "\"Where are you right…\"), ayrı kart")
        XCTAssertEqual(PhoneCardLog.splitLine(splits[1]),
                       "telefon liste kartı bölündü: \"Cal\" adının ardından önizleme gelmedi (araya giren yok: liste sonu), ayrı kart")
        // Aynı bölünme 60 sn içinde yinelenmez.
        let log = PhoneCardLog()
        XCTAssertEqual(log.splits(splits, now: 1_000).count, 2)
        XCTAssertTrue(log.splits(splits, now: 30_000).isEmpty)
        XCTAssertEqual(log.splits(splits, now: 61_000).count, 2)
    }

    func testNoSplitWhenEveryContactHasItsPreviewOrNothingIsTranslated() {
        let paired = [item("Joey", .contact, top: 0.20, unchanged: true), item("Hey", .preview, top: 0.24, translation: "Selam")]
        XCTAssertTrue(ScreenPhoneCard.contactSplits(paired).isEmpty)
        XCTAssertTrue(ScreenPhoneCard.contactSplits([item("Joey", .contact, top: 0.2, unchanged: true)]).isEmpty)
    }

    func testLayoutLineCountsRolesListCardsAndAvatars() {
        var good = ScreenPhoneCard.ListRow(name: "Joey", preview: "Selam")
        good.avatar = png
        var broken = ScreenPhoneCard.ListRow(name: "Shirley", preview: "Neredesin")
        broken.avatar = "data:image/png;base64,AA"
        let none = ScreenPhoneCard.ListRow(name: "Cal", preview: "Tamam")
        var backdrop = ScreenTranslation.Item(source: "", translation: "", box: TextBox(left: 0.5, top: 0.1, right: 0.7, bottom: 0.9),
                                              lineHeight: 0.02)
        backdrop.panel = .card
        let shown = [
            backdrop,
            item("Joey", .contact, top: 0.2, translation: "Joey\nSelam", row: good),
            item("Shirley", .contact, top: 0.4, translation: "Shirley\nNeredesin", row: broken),
            item("Cal", .contact, top: 0.6, translation: "Cal\nTamam", row: none),
            item("Messages", .heading, top: 0.05, translation: "Mesajlar"),
        ]
        XCTAssertEqual(PhoneCardLog.layoutLine(shown, panel: true),
                       "telefon düzeni (Yanda Panel): 4 öğe [contact 3, heading 1]; liste kartı 3: avatar 1 gönderildi, "
                        + "1 atlandı (eksik PNG), 1 yok")
        XCTAssertEqual(PhoneCardLog.layoutLine([item("Hi", .incoming, top: 0.3, translation: "Selam")], panel: false),
                       "telefon düzeni (Balonların Üstünde): 1 öğe [incoming 1]; liste kartı yok")
        XCTAssertEqual(PhoneCardLog.layoutLine([], panel: true), "telefon düzeni (Yanda Panel): boş, telefonun kutusu kaldırıldı")

        // Özet değişince, en çok 5 sn'de bir; aynı özet yinelenmez.
        let log = PhoneCardLog()
        XCTAssertEqual(log.layout(shown, panel: true, now: 0), PhoneCardLog.layoutLine(shown, panel: true))
        XCTAssertNil(log.layout(shown, panel: true, now: 10_000))
        XCTAssertNil(log.layout([], panel: true, now: 2_000))
        XCTAssertEqual(log.layout([], panel: true, now: 6_000), "telefon düzeni (Yanda Panel): boş, telefonun kutusu kaldırıldı")
    }

    func testAutoAreaCountIsWrittenWhenItChangesAtMostEveryFiveSeconds() {
        var log = AutoAreaLog()
        XCTAssertNil(log.line(count: 0, menu: false, map: false, now: 0), "açılıştaki 0 alan yazılmaz")
        XCTAssertEqual(log.line(count: 2, menu: false, map: false, now: 100), "otomatik ekran yazısı: 2 alan")
        XCTAssertNil(log.line(count: 2, menu: false, map: false, now: 200))
        XCTAssertNil(log.line(count: 3, menu: true, map: false, now: 1_000), "5 sn dolmadı")
        XCTAssertEqual(log.line(count: 3, menu: true, map: true, now: 5_200), "otomatik ekran yazısı: 3 alan, menü, harita düzeni")
        XCTAssertEqual(log.line(count: 0, menu: false, map: false, now: 11_000), "otomatik ekran yazısı: 0 alan")
    }
    private func read(_ text: String, _ role: ScreenPhoneCard.Role, top: Double, bottom: Double) -> ScreenTranslation.Group {
        var group = ScreenTranslation.Group(paragraphs: [text], box: TextBox(left: 0.6, top: 0.2 + top * 0.6, right: 0.8,
                                                                             bottom: 0.2 + bottom * 0.6), lineHeight: 0.02)
        group.phone = ScreenPhoneCard.Placement(role: role, spot: TextBox(left: 0.1, top: top, right: 0.9, bottom: bottom))
        return group
    }

    private func line(_ text: String, top: Double, bottom: Double) -> TextLine {
        var line = TextLine(text, box: TextBox(left: 0.6, top: 0.2 + top * 0.6, right: 0.8, bottom: 0.2 + bottom * 0.6))
        line.phoneBox = TextBox(left: 0.1, top: top, right: 0.9, bottom: bottom)
        return line
    }

    /// X @ErgencMehdi (CS-Q4QVHN, Windows beta.123): "en alttaki mesajı çevirmiyor"; özet satırında alttaki balonun yalnız ilk
    /// dört sözcüğü vardı. Satır artık en alttaki grubun tam metnini, türünü, alt kenarını ve altında gruba girmeyen satırları
    /// verir (Windows ve Android aynı metin).
    func testRowsLineTellsTheBottomGroupAndLinesBelowIt() {
        let groups = [
            read("Lucia", .header, top: 0.05, bottom: 0.09),
            read("You looked super calm meditating, you should get centered more often.", .incoming, top: 0.40, bottom: 0.55),
            read("Sure, I'll give them a try to look deep within myself and find out I'm an asshole.", .outgoing, top: 0.70, bottom: 0.99),
        ]
        XCTAssertEqual(PhoneRowsLog.bottomRead(groups, lines: [
            line("Lucia", top: 0.05, bottom: 0.09), line("an asshole.", top: 0.95, bottom: 0.99), line("Typing...", top: 0.99, bottom: 1.01),
            line("state of Leonida?", top: 1.0, bottom: 1.04), line("…", top: 1.0, bottom: 1.02),
        ]), " || en alttaki: bubble \"Sure, I'll give them a try to look deep within myself and find out I'm an asshole.\" "
            + "(alt 0.99, telefon ekranının alt kenarında); altında gruba girmeyen 2 satır: \"Typing...\" / \"state of Leonida?\" ekranın dışında")
        XCTAssertEqual(PhoneRowsLog.bottomRead([groups[0]], lines: nil), " || en alttaki: header \"Lucia\" (alt 0.09)")
        XCTAssertEqual(PhoneRowsLog.bottomRead([ScreenTranslation.Group(paragraphs: ["x"], box: TextBox(left: 0, top: 0, right: 1, bottom: 1),
                                                                        lineHeight: 0.02)], lines: nil), "")

        // Alttaki balonun okunuşu değişince (ilk dört sözcük aynı olsa da) yeni satır yazılır; 5 sn sınırı sürer.
        let log = PhoneRowsLog()
        XCTAssertNotNil(log.line(groups, now: 0))
        let cut = [groups[0], groups[1], read("Sure, I'll give them", .outgoing, top: 0.70, bottom: 0.75)]
        XCTAssertNil(log.line(cut, now: 2_000))
        XCTAssertEqual(log.line(cut, now: 6_000)?.hasSuffix("en alttaki: bubble \"Sure, I'll give them\" (alt 0.75)"), true)
    }

    /// Kısmi gönderi (çevirisi bekleyen balon var) "kısmi" etiketli; ondan sonraki ilk tam gönderi 5 sn sınırına ve yinelenme
    /// kuralına bakılmadan "kısmi gönderiden sonra" diye yazılır; satır en alttaki öğenin rolünü ve özgün metnini verir.
    func testLayoutAfterPartialSendIsAlwaysWrittenWithTheBottomItem() {
        let top = item("Hey! Get this, Kat and Mattia are throwing a party", .message, top: 0.30, translation: "Hey! Kat ve Mattia parti veriyor")
        let bottom = item("Sure, I'll give them a try.", .option, top: 0.80, translation: "Tabii, bir deneyeyim.")
        let log = PhoneCardLog()
        XCTAssertEqual(log.layout([top, bottom], panel: true, now: 0),
                       "telefon düzeni (Yanda Panel): 2 öğe [message 1, option 1]; liste kartı yok; en alttaki: option \"Sure, I'll give them a try.\"")
        XCTAssertEqual(log.layout([top], panel: true, now: 6_000, pending: 1),
                       "telefon düzeni (Yanda Panel, kısmi): 1 öğe [message 1]; liste kartı yok; en alttaki: message "
                       + "\"Hey! Get this, Kat and Mattia are throwing a party\"; çevirisi bekleyen 1 balon")
        XCTAssertEqual(log.layout([top, bottom], panel: true, now: 6_500),
                       "telefon düzeni (Yanda Panel, kısmi gönderiden sonra): 2 öğe [message 1, option 1]; liste kartı yok; en alttaki: option "
                       + "\"Sure, I'll give them a try.\"")
        XCTAssertNil(log.layout([top, bottom], panel: true, now: 7_000))
        XCTAssertNil(log.layout([top], panel: true, now: 8_000, pending: 1))
        XCTAssertEqual(log.layout([top, bottom], panel: true, now: 8_200)?.contains("kısmi gönderiden sonra"), true)
        XCTAssertEqual(PhoneCardLog.layoutText([], panel: true, pending: 3, afterPartial: false),
                       "telefon düzeni (Yanda Panel, kısmi): boş, telefonun kutusu kaldırıldı; çevirisi bekleyen 3 balon")
    }
}
