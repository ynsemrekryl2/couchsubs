// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Kamerayla kayan yazı (plaka, tabela, dükkân adı, haritadaki yer adı) altyazı değildir. Oyunun altyazısı ekranda hep
/// aynı yerde ve aynı boyda durur; oyun dünyasındaki yazı ise kamera, araç ya da harita oynadıkça yana kayar ya da
/// yaklaşıp büyür. Kullanıcı bildirimleri (GitHub #1259, #1203, GTA 6, Mac, "Ekran yazılarını otomatik çevir" kapalı):
/// "MOTOR OIL MOTOR OIL" benzin istasyonu tabelası, "Game Base" dükkân adı, haritada "Tola Bay", teknedeki "Charters"
/// yazısı altyazı alanından okunup çevriliyor, "Charters / We're doing that tomorrow." diye konuşmanın başına
/// yapışıyordu. Bunlar kısa ve tek satır olduğu için `SceneText`'in plaka (alt alta büyük harfli satırlar) ve eğik satır
/// kurallarına takılmıyordu.
///
/// Aynı yazı (birebir aynı okunan satır) `windowMs` içinde yatay ortası karenin genişliğinin `shift` kadarı kaydıysa ya
/// da boyu `scale` katı değiştiyse kayan yazıdır; son kaydığı andan `holdMs` sonrasına dek okumadan çıkarılır (yerine
/// oturan yazı yeniden aday olur). Gerçek altyazıyı düşürmemek için:
/// - konuşan adlı satır ("Jason: …") hiç çıkarılmaz;
/// - küçük harfli ve `maxWords`'ten uzun satır (konuşma cümlesi) çıkarılmaz; yalnız kısa satır ya da küçük harfsiz yazı;
/// - yalnız yatay kayma ve boy değişimi sayılır: alttan yeni satır gelince yukarı itilen altyazı satırının yatay ortası
///   ve boyu değişmez;
/// - yalnız birebir aynı okuma karşılaştırılır: yazı yazılır gibi beliren ya da farklı okunan satır eşleşmez; yalnız
///   küçük harfsiz uzun yazı (en az `fuzzyLetters` harf/rakam) yine küçük harfsiz bir okunuşa sadeleştirilmiş haliyle en az
///   `fuzzySimilarity` oranında benziyorsa aynı yazı sayılır. Kullanıcı bildirimi (#1606, Android beta.125, GTA 6,
///   CS-8ADD37): önde giden taksinin arkasındaki "THIS VEHICLE STOPS FREQUENTLY" yazısı kare kare "THS VEHBCLE STOPS
///   FREDUENTLY", "THIS VEHICE STOPS FREQUENTLY 23" diye okunduğu için kayması hiç ölçülmüyor, altyazı olarak
///   çevriliyordu (aynı taksinin her karede aynı okunan "PARADISE TAXI 305-555-0122" yazısı kayan yazı sayılıyordu).
///   Yerinde duran büyük harfli altyazı (Mortal Shell II) kaymadığı için kalır;
/// - önceki okumaların biriyle karşılaştırılır (aynı karede iki aynı tabela kayma sayılmaz).
/// - yatay kayma iki kenarın da aynı yöne en az `shift` kaymasıdır, boy değişimi de genişliğin aynı yönde değişmesiyle
///   birliktedir: kayan tabelanın kutusu bütünüyle kayar ya da bütünüyle büyür. Yerinde duran altyazının kutusu ise bir
///   kenarı yerinde kalarak değişebilir: araçta ya da at üstünde arka plan kayarken yazı tanıma satırın yanındaki zemin
///   lekesini sözcük sanıp kutuya katıyor, `OcrNoise` lekeyi metinden siliyor ama kutu lekeyle kalıyordu. Aynı metnin
///   ortası böylece kare kare %2'den çok oynuyor, altyazı "kayan yazı" sayılıp atılıyordu (Windows beta.112, Mafia: The
///   Old Country, X bildirimi: "at üstünde ve araçta geçen çoğu sahne çevrilmiyor"; "ENZO•. Come on," aynı altyazı
///   ekrandayken bir karede çevrilip bir sonrakinde atılıyordu);
/// - tek başına okunan konuşan adı ("LEO:", "CESARE:", `SpeakerPrefix.nameOnly`) çıkarılmaz: ortalanmış altyazıda adın
///   yeri her yeni cümlede cümlenin boyuna göre kayar.
/// Tek karede (ilk görüş) hiçbir şey çıkarılmaz; gerçek kare gerileme seti bu yüzden etkilenmez.
/// Windows (SceneMotion.cs) ve Android (SceneMotion.kt) aynı kuralları ve eşikleri uygular; ortak deneme dosyası
/// Tests/CouchSubsCoreTests/Fixtures/scene-motion.json.
public struct SceneMotion {
    /// Kayma bu süre içindeki ilk görüşe göre ölçülür (yavaş kayan yazı birikerek yakalanır).
    public static let windowMs = 2000
    /// Yatay ortanın en az bu kadar kayması (karenin genişliğine oranla; 1920 piksellik karede yaklaşık 38 piksel).
    /// Yazı tanımanın aynı yazıda kutu oynaması bunun çok altındadır.
    public static let shift = 0.02
    /// Satır boyu en az bu kat değişirse (yaklaşan/uzaklaşan tabela) kayan yazıdır.
    public static let scale = 1.4
    /// Boy `scale` katı değişen yazının genişliği de aynı yönde en az bu kat değişmeli (yaklaşan tabela bütünüyle büyür;
    /// zemin lekesi kutuyu yalnız yukarı ya da aşağı uzatır).
    public static let widthScale = 1.18
    /// Son kaymadan bu kadar sonra yazı yeniden aday olur.
    public static let holdMs = 1000
    /// Küçük harfli satır en çok bu kadar sözcükse kayan yazı sayılabilir ("Charters", "Game Base", "Tola Bay").
    public static let maxWords = 3
    /// Birebir eşi olmayan küçük harfsiz satırın benzerlikle eşlenmesi için en az harf/rakamı.
    public static let fuzzyLetters = 10
    /// Küçük harfsiz iki okunuşun (`TextMatch.normalize`) aynı yazı sayılması için en az Levenshtein benzerliği.
    public static let fuzzySimilarity = 0.75
    /// Günlükte atılma nedeni.
    public static let reason = "kayan yazı (kamerayla kayan tabela/plaka)"

    struct Anchor {
        var text: String
        var fuzzy: String?
        var left: Double
        var right: Double
        var height: Double
        var center: Double { (left + right) / 2 }
        var since: Int
        var lastSeen: Int
        var movedAt: Int?
    }

    private var anchors: [Anchor] = []
    /// Son `filter` çağrısında kayan yazı sayılıp okumadan çıkarılan satırlar (günlük için).
    public private(set) var removed: [TextLine] = []

    public init() {}

    /// Okumanın kayan yazıları çıkarılmış hali. Satır kutuları `area`'ya oranlıdır; `area` okunan alanın karedeki yeridir.
    /// `time`: milisaniye saati.
    public mutating func filter(_ reading: Reading, in area: TextBox, at time: Int) -> Reading {
        removed = []
        anchors.removeAll { time - $0.lastSeen > Self.windowMs }
        let previous = anchors.indices.filter { anchors[$0].since < time }
        var used = Set<Int>()
        var fresh: [Anchor] = []
        var kept: [TextLine] = []
        for line in reading.lines {
            guard let box = line.box?.placed(in: area), Self.eligible(line.text) else { kept.append(line); continue }
            let text = Self.key(line.text)
            let center = (box.left + box.right) / 2, height = box.bottom - box.top
            let fuzzy = Self.fuzzyKey(line.text)
            let current = anchors
            func nearest(_ indices: [Int]) -> Int? {
                indices.min(by: { abs(current[$0].center - center) < abs(current[$1].center - center) })
            }
            let same = previous.filter { !used.contains($0) && current[$0].text == text }
            let similar = fuzzy.map { own in previous.filter { index in
                guard !used.contains(index), let other = current[index].fuzzy else { return false }
                return TextMatch.isSimilar(own, other, threshold: Self.fuzzySimilarity)
            } } ?? []
            guard let index = nearest(same) ?? nearest(similar) else {
                fresh.append(Anchor(text: text, fuzzy: fuzzy, left: box.left, right: box.right, height: height, since: time, lastSeen: time))
                kept.append(line)
                continue
            }
            used.insert(index)
            anchors[index].lastSeen = time
            if Self.moved(from: anchors[index], to: box) {
                anchors[index].movedAt = time
                anchors[index].left = box.left
                anchors[index].right = box.right
                anchors[index].height = height
                anchors[index].since = time
            } else if time - anchors[index].since > Self.windowMs {
                // Yerinde duran yazının ölçüsü tazelenir: çok yavaş kayma (pencere başına `shift`'ten az) birikmez.
                anchors[index].left = box.left
                anchors[index].right = box.right
                anchors[index].height = height
                anchors[index].since = time
            }
            if let moved = anchors[index].movedAt, time - moved <= Self.holdMs {
                removed.append(line)
            } else {
                kept.append(line)
            }
        }
        anchors += fresh
        return removed.isEmpty ? reading : Reading(lines: kept)
    }

    public mutating func reset() {
        anchors = []
        removed = []
    }

    /// Satır kayan yazı sayılabilir mi: konuşan adı yok (tek başına ad da), en az üç harf/rakam; küçük harf taşıyorsa en
    /// çok `maxWords` sözcük (konuşma cümlesi hiç çıkarılmaz).
    static func eligible(_ text: String) -> Bool {
        guard SpeakerPrefix.split(text) == nil, SpeakerPrefix.nameOnly(text) == nil, text.filter({ $0.isLetter || $0.isNumber }).count >= 3 else { return false }
        return !text.contains(where: \.isLowercase) || SceneText.wordCount(text) <= maxWords
    }

    static func key(_ text: String) -> String { text.trimmingCharacters(in: .whitespaces).lowercased() }

    /// Benzerlikle eşlenebilen satırın sadeleştirilmiş hali (küçük harfsiz, en az `fuzzyLetters` harf/rakam); değilse nil.
    static func fuzzyKey(_ text: String) -> String? {
        guard !text.contains(where: \.isLowercase), text.contains(where: \.isUppercase) else { return nil }
        let key = TextMatch.normalize(text)
        return key.filter { $0 != " " }.count >= fuzzyLetters ? key : nil
    }

    /// Kutu kaydı mı: iki kenar da aynı yöne en az `shift` kaydıysa ya da boy en az `scale` katı değiştiyse ve genişlik de
    /// aynı yönde `widthScale` katı değiştiyse. Bir kenarı yerinde kalan kutu (yanına leke katılan altyazı) kaymaz.
    static func moved(from anchor: Anchor, to box: TextBox) -> Bool {
        let leftShift = box.left - anchor.left, rightShift = box.right - anchor.right
        if leftShift * rightShift > 0, min(abs(leftShift), abs(rightShift)) >= shift { return true }
        let height = box.bottom - box.top, width = box.right - box.left, anchorWidth = anchor.right - anchor.left
        guard anchor.height > 0, height > 0, anchorWidth > 0, width > 0 else { return false }
        guard max(height, anchor.height) >= scale * min(height, anchor.height) else { return false }
        return height > anchor.height ? width >= widthScale * anchorWidth : anchorWidth >= widthScale * width
    }
}
