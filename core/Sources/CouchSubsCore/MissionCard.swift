// SPDX-License-Identifier: AGPL-3.0-only

import CoreGraphics
import Foundation

/// GTA 6 haritasında bir göreve ya da konuma basınca açılan bilgi kartı: BÜYÜK HARFLİ görev adı, altında (varsa) kısa
/// alt başlık satırları, bir iki cümlelik açıklama ve en altta kısa ayrıntı satırları (ödül, uzaklık). Kart yazıların
/// dizilişinden tanınır: başlığın hemen altında, aynı sol kenarda başlayan cümle satırları; kart ekranın bir parçası
/// kadar dardır, yardım kutularının durduğu sol üst köşede değildir ve (kare varsa) düz bir panelin üstündedir.
///
/// Tanınan kartın parçaları ayrı ayrı çevrilir ve kendi yerlerinde, özgün stilde çizilir (başlık büyük harfle): başlık
/// açıklamanın ilk cümlesine katılmaz, uzun başlık da ayrı kalır. Otomatik ekran yazısında kart "Görev ve hedef yazısı"
/// türündendir (`ScreenTextKind.mission`), menüde açılsa da. Windows (MissionCard.cs) ve Android (MissionCard.kt) aynı
/// kuralları ve eşikleri uygular; ortak deneme dosyası Fixtures/mission-card.json.
enum MissionCard {
    /// Başlık en çok bu kadar sözcük.
    static let titleWords = 7
    /// Açıklamanın ilk satırı başlığın altından en çok başlık yüksekliğinin bu katı aşağıda başlar.
    static let titleGap = 1.4
    /// Açıklama satırları arasında en çok satır yüksekliğinin bu katı boşluk; paragraf arası `paragraphGap`.
    static let lineGap = 1.0, paragraphGap = 2.2
    /// Ayrıntı satırları (ödül, uzaklık) açıklamanın altından en çok bu kat aşağıda ve en çok `detailWords` sözcük.
    static let detailGap = 1.8, detailWords = 5
    /// Sol kenarların hizası, satır yüksekliğinin bu katı (kare 16:9 sayılır; yatayda ~1 harf).
    static let alignment = 0.9
    /// Kart ekranın en çok bu kadarı genişliğindedir (tam genişlik yazı kart değildir).
    static let maxWidth = 0.55
    /// Açıklama en az bu kadar sözcük.
    static let bodyWords = 6
    /// Başlığın solundaki görev resmi en çok başlık yüksekliğinin bu katı genişliktedir; açıklama resmin altından başlar.
    static let pictureWidth = 2.5
    /// Alt başlığın başındaki simge (GTA 6 harita kartı: "? New activity", "★ Ultimate Edition exclusive") yazı tanımada
    /// okunmayınca satır başlıktan en çok başlık yüksekliğinin bu katı sağda başlar (#1717, Windows: 0,019-0,029).
    static let iconIndent = 2.0
    /// Açıklamanın ilk satırı başlıktan en çok bu kat uzun okunabilir (Vision kırpılmış alanda başlığı kısa ölçüyor, #1717).
    static let tallLine = 1.4
    /// Yarı saydam kartın arkasındaki harita yazısı ("istrict") kartın yazısından alçaktır: başlık yüksekliğinin en çok bu katı.
    static let faintHeight = 0.65

    /// Bulunan kart: satırların sırası (verilen dizide), yukarıdan aşağı.
    struct Card: Equatable {
        var title: [Int]
        var subtitles: [Int]
        var body: [Int]
        var details: [Int]
        /// Konum kartı (#1391: dükkân, garaj; başlığı yer adı, `isPlaceTitle`): başlık çevrilmez, açıklama tek paragraf.
        var place = false
        var all: [Int] { title + subtitles + body + details }
    }

    /// Satırlardaki kartlar. `lines` kareye oranla yerleşmiş (kutusu olmayan satır atlanır); `place` verilirse kutular o
    /// alana oranlıdır ve önce kareye taşınır.
    static func find(_ lines: [TextLine], place: TextBox? = nil) -> [Card] {
        let boxes: [TextBox?] = lines.map { line in line.box.map { place.map($0.placed) ?? $0 } }
        let order = lines.indices.filter { boxes[$0] != nil }.sorted { boxes[$0]!.top < boxes[$1]!.top }
        var used = Set<Int>()
        var cards: [Card] = []
        func height(_ i: Int) -> Double { boxes[i]!.bottom - boxes[i]!.top }
        func aligned(_ i: Int, _ j: Int, _ h: Double) -> Bool { abs(boxes[i]!.left - boxes[j]!.left) <= h * alignment * 9 / 16 }
        for (position, start) in order.enumerated() where !used.contains(start) && isTitle(lines[start].text) {
            var title = [start], subtitles: [Int] = [], body: [Int] = [], details: [Int] = []
            // Kartın sütunu: başlığın sol kenarının tümüyle solunda biten ya da kart genişliğinden sağda başlayan satır
            // (haritada kartın yanındaki uzaklık "124 ft", simge kırıntısı, yan menü) karta ait değildir; kartın satırları
            // arasına girip kartı bölüyordu (X: chiaki, harita kartı tanınmıyor, çevirisi sola kayıyordu).
            func inColumn(_ i: Int) -> Bool {
                boxes[i]!.right > boxes[start]!.left && boxes[i]!.left < boxes[start]!.left + maxWidth
            }
            var rest = order[(position + 1)...].filter { !used.contains($0) && inColumn($0) }[...]
            // Kartın yanındaki yazı: kartın şimdiye dek bulunan satırlarının tümüyle sağında başlayan satır (haritada kartın
            // sağındaki yer adı "Vice Beach", "Ocean") karta ait değildir; kartın satırları arasına girip kartı bölüyordu
            // (#1717, Xbox: kart tanınmıyor, başlık açıklamayla tek örtü). Böyle satır atlanır, kartı bitirmez.
            var reach = boxes[start]!.right
            func beside(_ i: Int) -> Bool { boxes[i]!.left > reach + height(start) * 9 / 16 }
            // Kart yarı saydamdır: arkasındaki haritanın yer adı kırıntısı ("istrict", 0,019 boy; başlık 0,035) başlıkla
            // alt başlık arasına girip kartı bölüyordu (#1717, CS-C95UME). Açıklama başlamadan önce, başlığın simge payından
            // da sağda başlayan alçak bir iki sözcük karta ait değildir.
            var opened = false
            func faint(_ i: Int) -> Bool {
                !opened && height(i) <= height(start) * faintHeight && words(lines[i].text) <= 2
                    && boxes[i]!.left - boxes[start]!.left > height(start) * iconIndent * 9 / 16
            }
            func front() -> Int? {
                while let next = rest.first, beside(next) || faint(next) { rest = rest.dropFirst() }
                return rest.first
            }
            func take(_ i: Int) {
                reach = max(reach, boxes[i]!.right)
                rest = rest.dropFirst()
            }
            // Açıklamanın ilk satırı: cümle satırı ya da sözcükleri cümle gibi yazılmış kısa satır ("Nautical-themed
            // souvenir") ki altında küçük harfle süren cümle satırı var; böyle satır alt başlık değildir.
            func opensBody(_ i: Int, _ after: ArraySlice<Int>) -> Bool {
                // Fiyatla başlayan kısa satır ("$150 - Collectibles to sell") alt başlıktır: açıklamaya katılıp cümleyi bozuyordu (#1391).
                if startsWithPrice(lines[i].text), words(lines[i].text) <= detailWords { return false }
                // "ⓘ Safe code: 1680" bilgi satırıdır, açıklamayı açmaz (#1717).
                if isInfoLine(lines[i].text) { return false }
                if isSentence(lines[i].text) { return true }
                guard sentenceCased(lines[i].text, words: 2), let next = after.first(where: { !beside($0) }), aligned(next, i, height(i)),
                      lines[next].text.first?.isLowercase == true, isSentence(lines[next].text),
                      abs(height(next) - height(i)) <= height(i) * 0.3,
                      boxes[next]!.top - boxes[i]!.bottom <= height(i) * lineGap else { return false }
                return true
            }
            // Başlık iki satıra sarılmış olabilir.
            if let next = front(), isTitle(lines[next].text), aligned(next, start, height(start)),
               boxes[next]!.top - boxes[start]!.bottom <= height(start) * 0.6 {
                title.append(next)
                take(next)
            }
            var last = title.last!
            let titleHeight = height(start)
            // Başlığın solunda görev resmi (portre) olabilir: açıklama resmin altından, başlıktan daha solda başlar (#856).
            func underTitle(_ i: Int) -> Bool {
                aligned(i, start, titleHeight) || (boxes[i]!.left < boxes[start]!.left
                    && boxes[start]!.left - boxes[i]!.left <= titleHeight * pictureWidth * 9 / 16)
            }
            // Simgeli alt başlık ("? New activity", "★ No vehicle to sell"): simge okunmayınca satır başlıktan simge payı kadar
            // sağda başlar ve cümle gibi yazılmış olabilir; açıklama başlıkla hizalı başladığı için alt başlıktır. Hizalı
            // sayılmadığı için kart tanınmıyor, kartın bütün yazısı tek, iri örtüde çiziliyordu (#1717, CS-C95UME: dört kart).
            func iconLed(_ i: Int) -> Bool {
                let indent = boxes[i]!.left - boxes[start]!.left
                return indent > titleHeight * alignment * 9 / 16 && indent <= titleHeight * iconIndent * 9 / 16
            }
            // Alt başlık başlıkla hizalı; portreli kartta "ⓘ Safe code: 1680" bilgi satırı portrenin altından başlar (#1717).
            while let next = front(), words(lines[next].text) <= detailWords, !isTitle(lines[next].text),
                  iconLed(next) || (!opensBody(next, rest.dropFirst())
                    && (aligned(next, start, titleHeight) || (isInfoLine(lines[next].text) && underTitle(next)))),
                  boxes[next]!.top - boxes[last]!.bottom <= titleHeight * titleGap {
                subtitles.append(next)
                last = next
                take(next)
            }
            // Yazı tanıma açıklamanın ilk satırının kutusunu bazen alttaki satıra binecek kadar uzun ölçüyor (#1717, Vision:
            // 0,054 boyunda satır, altındaki 0,023): satırın boyu o zaman kutusu binen, hizalı devam satırınınkidir. Başlıktan
            // `tallLine` katına kadar uzun okunan satır kendi boyundadır (#1717, otomatik alanda başlık 0,028, satır 0,037).
            func lineHeight(_ i: Int) -> Double? {
                if height(i) <= titleHeight * tallLine { return height(i) }
                guard let next = rest.dropFirst().first(where: { !beside($0) }), boxes[next]!.top < boxes[i]!.bottom,
                      aligned(next, i, height(next)), height(next) <= titleHeight * 1.1 else { return nil }
                return height(next)
            }
            guard let first = front(), opensBody(first, rest.dropFirst()), underTitle(first),
                  boxes[first]!.top - boxes[last]!.bottom <= titleHeight * titleGap,
                  let line = lineHeight(first) else { continue }
            body = [first]
            last = first
            opened = true
            take(first)
            // Alt satır cümlenin devamı: yazı boyu benzer; küçük harfle başlayan kısa son satır ("treasure.") harfleri
            // kısa diye daha alçak okunabilir. Sıradaki görevin BÜYÜK HARFLİ başlığı açıklamaya katılmaz (görev listesi).
            // Bitmemiş cümlenin altındaki bir iki sözcüklük kısa satır ("No", "and") harfleri kısa diye daha alçak okunsa da
            // cümlenin devamıdır: ayrıntı sanılıp tek başına çevriliyordu ("Hayır!", #1391).
            func shortTail(_ next: Int) -> Bool {
                words(lines[next].text) <= tailWords && height(next) >= line * 0.5 && height(next) <= line * 1.5
                    && !SubtitleStabilizer.endsSentence(lines[last].text.trimmingCharacters(in: .whitespaces))
            }
            // Yazı tanıma cümlenin sonraki iki üç satırını tek satır kutusunda okuyabiliyor (#1717, Xbox: "Dimez perform their
            // new track at the / Jack of Hearts." 2,9 satır boyunda): bitmemiş cümlenin altındaki, `multiRows` satıra kadar
            // uzun cümle satırı da devamdır; açıklama ilk satırında kesilip kalanı ayrı çevriliyordu.
            func multiRow(_ next: Int) -> Bool {
                height(next) <= line * multiRows && isSentence(lines[next].text)
                    && !SubtitleStabilizer.endsSentence(lines[last].text.trimmingCharacters(in: .whitespaces))
            }
            while let next = front(), aligned(next, first, line), !isTitle(lines[next].text),
                  abs(height(next) - line) <= line * 0.3 || shortTail(next) || multiRow(next)
                    || (lines[next].text.first?.isLowercase == true && height(next) <= line * 1.5
                        && !SubtitleStabilizer.endsSentence(lines[last].text.trimmingCharacters(in: .whitespaces))) {
                let gap = boxes[next]!.top - boxes[last]!.bottom
                // Satır ya cümlenin devamı (dar boşluk) ya da yeni bir açıklama paragrafı: daha geniş boşluk, önceki satır
                // cümleyi bitirmiş ve yeni satır ayrıntı satırından uzun bir cümle ("Distance 2.4 mi" ayrıntıdır).
                let paragraph = gap <= line * paragraphGap && isSentence(lines[next].text) && words(lines[next].text) > 3
                    && SubtitleStabilizer.endsSentence(lines[last].text.trimmingCharacters(in: .whitespaces))
                guard gap <= line * lineGap || paragraph else { break }
                body.append(next)
                last = next
                take(next)
            }
            let right = body.map { boxes[$0]!.right }.max()!
            // Altında cümle olan BÜYÜK HARFLİ satır ayrıntı değil, sıradaki görevin başlığıdır.
            func nextTitle(_ i: Int) -> Bool {
                guard isTitle(lines[i].text), let after = order.first(where: { boxes[$0]!.top > boxes[i]!.bottom - 1e-9 && $0 != i })
                else { return false }
                return isSentence(lines[after].text) && boxes[after]!.top - boxes[i]!.bottom <= height(i) * titleGap
            }
            while let next = front(), !nextTitle(next), words(lines[next].text) <= detailWords, height(next) <= line * 1.3,
                  boxes[next]!.top - boxes[last]!.bottom <= line * detailGap,
                  aligned(next, first, line) || abs(boxes[next]!.right - right) <= line * alignment * 9 / 16 {
                details.append(next)
                last = next
                take(next)
            }
            let card = Card(title: title, subtitles: subtitles, body: body, details: details,
                            place: isPlaceTitle(title.map { lines[$0].text }.joined(separator: " ")))
            let span = card.all.map { boxes[$0]! }
            guard body.reduce(0, { $0 + words(lines[$1].text) }) >= bodyWords,
                  span.map(\.right).max()! - span.map(\.left).min()! <= maxWidth else { continue }
            used.formUnion(card.all)
            cards.append(card)
        }
        return cards
    }

    /// Bilgi satırı (#1717, GTA 6 haritasında portreli görev kartı: "ⓘ Safe code: 1680"): başında simge kırıntısı olabilen
    /// (yazı tanıma ⓘ'yi "i", "®", "(i)" okuyor ya da hiç okumuyor) kısa "Etiket: değer" satırı. Açıklamayı açmaz, alt
    /// başlıktır: açıklamaya katılıp başlıkla birlikte tek örtüde çiziliyordu. Etiket bir üç sözcük, satır en çok
    /// `detailWords` sözcük.
    static func isInfoLine(_ text: String) -> Bool {
        var parts = IconText.plain(text).split(whereSeparator: \.isWhitespace).map(String.init)
        if let first = parts.first, parts.count > 1, infoIcons.contains(first) || !first.contains(where: \.isLetter) {
            parts.removeFirst()
        }
        let joined = parts.joined(separator: " ")
        guard parts.count <= detailWords, let colon = joined.firstIndex(of: ":") else { return false }
        let label = joined[..<colon].split(separator: " "), value = joined[joined.index(after: colon)...]
        return (1...3).contains(label.count) && label.allSatisfy { $0.allSatisfy(\.isLetter) }
            && value.contains { $0.isLetter || $0.isNumber }
    }

    /// Bilgi simgesinin (ⓘ) okunuşları.
    static let infoIcons: Set<String> = ["i", "I", "(i)", "ⓘ", "®", "©", "@", "0", "O", "o"]

    /// Başlık: en az üç harf, harflerinin çoğu büyük, en çok `titleWords` sözcük, nokta ile bitmez; noktalı kısaltmayla
    /// biten işletme adı ("HIT DONOVAN BANKS & CO.", #1717) başlıktır.
    static func isTitle(_ text: String) -> Bool {
        let plain = IconText.plain(text).trimmingCharacters(in: .whitespaces)
        return plain.filter(\.isLetter).count >= 3 && TextStyleSampler.isUpper(plain) && (1...titleWords).contains(words(plain))
            && (!plain.hasSuffix(".") || plain.split(separator: " ").last.map { titleAbbreviations.contains(String($0).uppercased()) } == true)
    }

    /// Başlığın sonundaki noktalı kısaltmalar (işletme adı).
    static let titleAbbreviations: Set<String> = ["CO.", "INC.", "LTD.", "CORP.", "BROS.", "JR.", "SR."]

    /// Cümle satırı: en az üç sözcük, harflerinin en az %40'ı küçük ve ilkinden sonra küçük harfle başlayan bir sözcüğü
    /// var (her sözcüğü büyük harfle başlayan "Lucia · Story Mission" alt başlıktır).
    static func isSentence(_ text: String) -> Bool { sentenceCased(text, words: 3) }

    /// En az `words` sözcük, harflerin en az %40'ı küçük, ilkinden sonra küçük harfle başlayan sözcük var.
    static func sentenceCased(_ text: String, words: Int) -> Bool {
        let letters = text.filter(\.isLetter)
        let parts = text.split(whereSeparator: \.isWhitespace)
        return parts.count >= words && !letters.isEmpty && Double(letters.filter(\.isLowercase).count) >= 0.4 * Double(letters.count)
            && parts.dropFirst().contains { $0.first?.isLowercase == true }
    }

    private static func words(_ text: String) -> Int { text.split(whereSeparator: \.isWhitespace).count }

    /// Açıklamanın sonuna katılan kısa satır en çok bu kadar sözcük (`shortTail`).
    static let tailWords = 2

    /// Tek kutuda okunan birkaç satırlık açıklama devamı en çok satır yüksekliğinin bu katı boydadır (`multiRow`).
    static let multiRows = 4.5

    /// Satır fiyatla başlıyor ("$150 - Collectibles to sell", "150$").
    static func startsWithPrice(_ text: String) -> Bool {
        guard let first = IconText.plain(text).trimmingCharacters(in: .whitespaces).split(separator: " ").first else { return false }
        return first.first.map { "$€£".contains($0) || $0.isNumber } == true && first.contains(where: \.isNumber)
    }

    /// Konum kartının başlığı bir yer adıdır (#1391, GTA 6 haritası: "PAY 'N' SPRAY - PORT GELLHORN", "BUCK'S JEWELRY &
    /// PAWN", "PAWN GUN - PORT GELLHORN"): çevrilmez, özgün yazı görünür kalır. Motor yer adını sözcük sözcük çeviriyor
    /// ("LİMAN GELLHORN"), başlığı açıklamayla bir tutup kartın üstüne taşan tek kutu çiziyordu. Görev başlığı ("STEAL
    /// VEHICLES FOR MOSES", fiille başlar) değildir. Yer adı: "AD - SEMT", iyelik ("BUCK'S"), "&", "'N'" ya da son sözcüğü
    /// işletme/yer türü. Windows ve Android aynı.
    static func isPlaceTitle(_ text: String) -> Bool {
        let plain = IconText.plain(text).trimmingCharacters(in: .whitespaces)
        guard TextStyleSampler.isUpper(plain) else { return false }
        let tokens = plain.split(separator: " ").map { String($0).uppercased(with: Locale(identifier: "en_US_POSIX")) }
        guard let first = tokens.first, !missionVerbs.contains(first) else { return false }
        if tokens.contains(where: { $0 == "-" || $0 == "–" || $0 == "&" || $0 == "'N'" || $0 == "’N’" }) { return true }
        if tokens.contains(where: { $0.count > 2 && ($0.hasSuffix("'S") || $0.hasSuffix("’S")) }) { return true }
        return tokens.last.map { placeNouns.contains($0) } ?? false
    }

    /// Görev başlığını açan fiiller (BÜYÜK HARFLİ başlıkta; `UiCommands.titleVerbs` ve haritadaki görev türleri).
    static let missionVerbs: Set<String> = ["HIT", "ROB", "MEET", "VISIT", "FIND", "CHECK", "GO", "HEAD", "RETURN", "CALL",
                                            "FOLLOW", "STEAL", "PROTECT", "CHASE", "RESCUE", "DEFEND", "EXPLORE",
                                            "INVESTIGATE", "PICK", "HELP", "DELIVER", "COLLECT", "ESCAPE", "KILL", "TAKE",
                                            "GET", "LOSE", "DESTROY", "DRIVE", "BUY", "SELL", "WIN", "SURVIVE"]

    /// Konum kartı başlığının son sözcüğü olan işletme ve yer türleri.
    static let placeNouns: Set<String> = ["PAWN", "GARAGE", "CABARET", "CLUB", "BAR", "DINER", "MOTEL", "HOTEL", "SHOP",
                                          "STORE", "BANK", "MARKET", "SALON", "GYM", "CLINIC", "HOSPITAL", "DEALERSHIP",
                                          "CUSTOMS", "LOUNGE", "CASINO", "MARINA", "PIER", "MALL", "PLAZA", "MOTORS",
                                          "AUTOS", "TATTOO", "BARBER", "CAFE", "RESTAURANT", "NIGHTCLUB", "THEATER",
                                          "THEATRE", "ARCADE", "AMMU-NATION", "SPRAY", "BOWLING", "LIQUOR", "PHARMACY"]

    /// `trace`: en çok bu kadar satır ve blok yazılır; satırın metni en çok `traceText` karakter.
    static let traceRows = 10, traceText = 20

    /// Harita kartının tanı satırı (#1717, Windows beta.123, Xbox): kart satırlarının karedeki kutuları (oranla x,y g×y),
    /// her satırın kartta ne olduğu (B başlık, A alt başlık, G açıklama, Y ayrıntı, - kart dışı), kartın tanınıp
    /// tanınmadığı ve çizilen blokların kutuları. Günlükte yalnız çizilen kutuların boyu vardı; açıklamanın örtüsü kartın
    /// solundan haritaya taşıyor, portreli başlık açıklamanın üstüne biniyordu, satırların yeri bilinmediği için neden
    /// bulunamıyordu. Kart bulunmadığında da başlık ve cümle satırı birlikteyse (kart adayı) yazılır; öbür okumalarda nil.
    /// Satır metninin yalnız ilk `traceText` karakteri. Kutular `place` verilirse önce kareye taşınır. Windows
    /// (MissionCard.Trace) ve Android (MissionCard.trace) aynı biçim.
    static func trace(_ lines: [TextLine], cards: [Card], groups: [ScreenTranslation.Group], place: TextBox? = nil) -> String? {
        guard !lines.isEmpty, lines.allSatisfy({ $0.box != nil }) else { return nil }
        if cards.isEmpty && !(lines.contains { isTitle($0.text) } && lines.contains { isSentence($0.text) }) { return nil }
        func n(_ value: Double) -> String { String(format: "%.3f", locale: Locale(identifier: "en_US_POSIX"), value) }
        func placed(_ box: TextBox) -> TextBox { place.map(box.placed) ?? box }
        func box(_ b: TextBox) -> String { "\(n(b.left)),\(n(b.top)) \(n(b.right - b.left))×\(n(b.bottom - b.top))" }
        func short(_ text: String) -> String {
            let plain = IconText.plain(text).replacingOccurrences(of: "\"", with: "'").trimmingCharacters(in: .whitespaces)
            guard plain.count > traceText else { return plain }
            var cut = String(plain.prefix(traceText))
            while cut.last == " " { cut.removeLast() }
            return cut
        }
        var roles = Array(repeating: "-", count: lines.count)
        for card in cards {
            for i in card.title { roles[i] = "B" }
            for i in card.subtitles { roles[i] = "A" }
            for i in card.body { roles[i] = "G" }
            for i in card.details { roles[i] = "Y" }
        }
        let order = lines.indices.sorted { lines[$0].box!.top < lines[$1].box!.top }
        let head = cards.first.map { lines[$0.title[0]].text }
            ?? order.map { lines[$0].text }.first(where: isTitle) ?? lines[order[0]].text
        let state = cards.isEmpty ? "kart tanınmadı"
            : "kart tanındı ×\(cards.count)\(cards.contains { $0.place } ? " (konum kartı)" : "")"
        let rows = order.prefix(traceRows).map { "\(roles[$0]) \"\(short(lines[$0].text))\" \(box(placed(lines[$0].box!)))" }
            .joined(separator: " | ")
        let more = order.count > traceRows ? " | +\(order.count - traceRows)" : ""
        let blocks = groups.isEmpty ? "" : ": " + groups.prefix(traceRows).map { box(placed($0.box)) }.joined(separator: " | ")
            + (groups.count > traceRows ? " | +\(groups.count - traceRows)" : "")
        return "kart izi \"\(short(head))\": \(state); satırlar \(lines.count): \(rows)\(more); bloklar \(groups.count)\(blocks)"
    }

    /// Kartın kutusu yardım kutularının durduğu sol üst köşede mi (oradaki başlıklı kutu bir ipucudur, görev kartı değil).
    static func inHelpCorner(_ box: TextBox) -> Bool { box.left < 0.25 && box.top < 0.3 }

    /// Kart paneli düz zemin sayılırken izin verilen sapma, düz zemin eşiğinin bu katı.
    static let panelSlack = 1.5

    /// Kartın yazıları düz bir panelin üstünde mi (harita ya da oyun dünyasının dokulu zemininde duran yazı kart değildir).
    /// Harita kartı yarı saydamdır: arkadaki harita zemini satırdan satıra biraz değiştirir, sıkıştırılmış görüntüde harf
    /// kenarları da zemine karışır; kart bu yüzden düz zemin eşiğinin `panelSlack` katına kadar paneldir (X: chiaki,
    /// harita kartı tanınmıyordu). Dokulu dünya zemini bu sınırın çok üstündedir.
    static func onPanel(_ frame: CGImage, _ lines: [TextLine]) -> Bool {
        let boxes = lines.compactMap(\.box)
        guard let first = boxes.first else { return false }
        let box = boxes.dropFirst().reduce(first) { $0.union($1) }
        return TextStyleSampler.sample(frame, box: box, lines: lines, source: lines.map(\.text).joined(separator: " "),
                                       flatLimit: TextStyleSampler.flatDeviation * panelSlack).look.flat
    }

    /// Kartın çeviri grupları: başlık (sarılmışsa tek parça), alt başlıklar ve ayrıntılar tek tek, açıklama paragraflarıyla.
    static func groups(_ card: Card, _ lines: [TextLine]) -> [ScreenTranslation.Group] {
        func group(_ indices: [Int], joined: Bool) -> ScreenTranslation.Group {
            let own = indices.map { lines[$0] }
            let boxes = own.map(\.box!)
            let heights = boxes.map { $0.bottom - $0.top }.sorted()
            let icons = ScreenTranslation.paragraphIcons(own)
            let paragraphs = joined ? [own.map { $0.text.trimmingCharacters(in: .whitespaces) }.joined(separator: " ")]
                : ScreenTranslation.paragraphs(own)
            let slots = joined ? [icons.flatMap { $0 }] : icons
            var made = ScreenTranslation.Group(paragraphs: paragraphs, box: boxes.dropFirst().reduce(boxes[0]) { $0.union($1) },
                                               lineHeight: heights[heights.count / 2],
                                               icons: slots.contains { !$0.isEmpty } ? slots : nil)
            made.rows = ScreenTranslation.rows(own)
            return made
        }
        // Konum kartında başlık (yer adı) çevrilmez; açıklamanın sarılmış satırları tek cümle olarak birlikte çevrilir ve
        // tek blokta çizilir (#1391: satır satır bölünüp yarısı çevriliyordu).
        return (card.place ? [] : [group(card.title, joined: true)]) + card.subtitles.map { group([$0], joined: true) }
            + [group(card.body, joined: card.place)] + card.details.map { group([$0], joined: true) }
    }
}
