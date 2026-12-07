// SPDX-License-Identifier: AGPL-3.0-only

import XCTest
@testable import CouchSubsCore

/// Satır yeri vermeyen okumada altyazı seçimi (#1737, #1731). Okumalar kullanıcı günlüklerinden: #1737 (iPhone 1.0.22,
/// PS5, GTA 6, alan tam ekran) 5 Ara 20:55'te yazı tanıma kilitlenip Canlı Metin'e geçti; silah çarkı, harita ve harita
/// kartları olduğu gibi altyazı sayılıp çevriliyordu. CS-6KD36K (iPhone 1.0.21, Xbox) kilitten sonraki okumalar.
final class PlacelessSubtitleTests: XCTestCase {
    private static func live(_ text: String) -> Reading { Reading(text: text.replacingOccurrences(of: " / ", with: "\n")) }

    /// Günlükte altyazı sayılıp çeviriye giden menü, silah çarkı ve harita okumaları: hiçbiri altyazı değil.
    func testMenusWeaponWheelAndMapAreNotSubtitles() {
        let screens = [
            "3 / WEAPONS / ITEMS / 50 250 / STICKY BOMB / EXPLOSIVES / 15 82 / 9 & / $515 / EMPTY / LONGARM",
            "OFF / 40 / 1/4 / WEAPONS / ITEMS / ON / CIGARETTES / SMOKES & DRUGS / ON / 9 & / $515 / $180",
            "WEAPONS / ITEMS / 50 250 / UNARMED IN HAND / 9 &",
            "ON / 40 / OFF / WEAPONS / ITEMS / $180 / FACE WRAP / MASKS / ON",
            "MAP BRIEF PROGRESS / RI / エ / Lucia / ADD MARKER • / EXIT O",
            "STATS / 1 / 12 / MAP / BRIEF / PROGRESS / VEHICLES / WEAPONS / ANIMALS",
            "LI JASON & LUCIA / MAP / BRIEF / PROGRESS / Atlantic / Ocean / ペ可。H。 / VICE DALE COUNTY E / $515 / $180 / >1.81 mi",
            "MAP / • / R / 1.50 mi / ٣٩ / MEET RAUL'S CREW / Visit Raul's place to hear about another opportunity. Drop by and buzz the door.",
            "6® / • / R / 1.50 mi / ٣٩ / MEET RAUL'S CREW / Visit Raul's place to hear about another opportunity.",
            "MAY COUNTY / • / 4,1 / 1.17 mi / TYRONE / Goods to sell / Tyrone will buy stolen goods at his apartment.",
            "VICE-DALE COUNTY / $180 / ROBBERY OPPORTUNITY / Boobie mentioned PTT Youngin keep stolen goods in this warehouse.",
            "H / NIDA / ◆ / YASMANI'S JEWELRY JOBS / HIT CASA DE EMPEÑO / Safe code: / Yasmani is after a buffalo skull chain that's here.",
            "LEONIDA / H / ◆ / VICE / CASA GUARDIA / The Guardia Brothers use this old Little / Cuba landmark as a staging point.",
            "KARIN VIVANITE / ACCESS / SECURITY / TRACKER / SELL VALUE / COST TO REGISTER",
            "R / KARIN / GBZ / VIVANITI",
            "ED JEANS / BUY / BU",
            "◎4 / ★★ / a.",
            // CS-6KD36K harita: görev listesi, kartın başlığı açıklamayla tek satırda, tuş çubuğu.
            "STORY Take Care Of Jason Behind on Payments Earn Cash Painkiller Supplier Check on Jason OPTIONAL Pick Up a Gun / "
                + "CHECK ON JASON You got a new ride and a way to make some money. Check on Jason back at the motel and get some rest. / "
                + "RECENTER L 3D VIEW TR ADD MARKER SET DESTINATION CLOSE MENU",
        ]
        for screen in screens {
            XCTAssertEqual(PlacelessSubtitle.pick(Self.live(screen)).lines.map(\.text), [], screen)
        }
    }

    /// Oyun içinde HUD yazılarıyla (yer adları, uzaklık, tuş ipucu) birlikte okunan altyazı kalır, HUD atılır.
    func testSubtitleAmongHudSurvives() {
        let cases: [(String, [String])] = [
            ("Vice CIty / Belsero / Rockridge / Go! Don't slow down!", ["Go! Don't slow down!"]),
            ("EASI / Balserg / This shit is smoking, Jay!", ["This shit is smoking, Jay!"]),
            ("0.28 mi / EAST 10 / Lucia: Where are we going?", ["Lucia: Where are we going?"]),
            ("Fleeca Fleld / I told you we should have taken the other car / and now look at us.",
             ["I told you we should have taken the other car", "and now look at us."]),
            ("YOU WILL NOT ESCAPE THIS PLACE.", ["YOU WILL NOT ESCAPE THIS PLACE."]),
        ]
        for (screen, expected) in cases {
            XCTAssertEqual(PlacelessSubtitle.pick(Self.live(screen)).lines.map(\.text), expected, screen)
        }
    }

    /// Satırların yeri biliniyorsa (asıl okuyucu) seçim yapılmaz; altyazı bloğu yerinden bulunur.
    func testPlacedReadingIsUntouched() {
        let placed = Reading(lines: [
            TextLine("WEAPONS", box: TextBox(left: 0.1, top: 0.1, right: 0.2, bottom: 0.15)),
            TextLine("Go! Don't slow down!", box: TextBox(left: 0.4, top: 0.85, right: 0.6, bottom: 0.9)),
        ])
        XCTAssertEqual(PlacelessSubtitle.pick(placed), placed)
    }
}
