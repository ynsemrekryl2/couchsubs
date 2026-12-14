// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Oyunun bilinen altyazı satırları: altyazı alanında okunan yazı oyunun gerçek bir konuşması mı? GTA 6'da altyazı alanına
/// düşen tabela, telefon mesajı ve HUD yazısı süzgeçlerden kaçıp altyazı diye çevriliyordu (kullanıcı isteği: "OCR ile
/// sadece altyazının okunmasını istiyorum"). Küme oyunun metin dökümünün diyalog satırlarından yapılır
/// (tools/packs/knownlines.py): satırın tamamı, altyazı kartları ve cümleleri. Paketler gibi İngilizce metin taşımaz,
/// yalnız `PackKey` anahtarları ve `PackFuzzy` imzaları vardır.
///
/// Dosya: gzip'li JSON `{"format":1,"kind":"known","id","title","count","keys","fuzzy"}`; `keys` sıralı u64 anahtarların
/// 8 baytlık little-endian dizisi (base64), `fuzzy` paketlerdeki gibi (`PackFuzzyIndex`, sıra = keys). Dosya adı
/// `<kimlik>.json.gz`, kimlik `-known` ile biter (`isKnownFile`); paket kitaplığı bu dosyaları paket saymaz.
///
/// Satır kuralları (`knows`): konuşan adı ("JASON: …") atılır. Adsız satır en çok `spokenWords` sözcükse küçük harf ve
/// kart sonu (`endsCard`: cümle noktalaması, virgül ya da kesilen konuşmanın tiresi) ister, her uzunlukta da tümü büyük harfli ve noktalamasız olamaz: tabela ve arayüz yazısı ("OPEN",
/// "NO PARKING", "Sale", "WELCOME TO VICE CITY") dökümde de birinin cümlesi olarak geçiyor; dökümdeki en çok beş sözcüklü
/// altyazı kartlarının %99,6'sı noktalamayla biter, büyük harfli noktalamasız kart 490 binde 45'tir. En çok `shortWords`
/// sözcüklü satır yalnız tam anahtarla ya da tek harf düzeltmesiyle bulunur; daha uzunu tam anahtarla, cümle cümle, tek OCR düzeltmesiyle
/// (`PackFuzzy.variants`, `editKeys`) ya da bulanık imzayla (`PackFuzzyIndex.nearest`). Bulunamazsa okuma hataları
/// için birkaç dar düzeltme denenir (`knowsBody`): sondaki "!"nin "l" okunması, yutulan boşluk, yapışan çöp.
/// Windows (KnownLines.cs) ve Android (KnownLines.kt) aynı kurallar; ortak deneme verisi Fixtures/known-lines.json.
public final class KnownLines: Sendable {
    public let id: String
    public let title: String
    /// Sıralı, tekrarsız.
    let keys: [UInt64]
    let fuzzy: PackFuzzyIndex?

    /// Bu kadar ya da daha az sözcüklü satır yalnız tam anahtarla bulunur (`knows`).
    public static let shortWords = 3
    /// Bu kadar ya da daha az sözcüklü adsız satır konuşma gibi olmalı (`looksSpoken`).
    public static let spokenWords = 5
    /// Alt alta en çok bu kadar satır tek altyazı sayılıp birlikte aranır (sarılmış uzun cümle).
    public static let maxJoinedLines = 3
    /// Küme dosyası kimliğinin soneki.
    public static let idSuffix = "-known"

    /// Satırın nasıl bulunduğu (zayıflık sırasıyla).
    public enum How: Int, Comparable, Sendable, CustomStringConvertible {
        case exact, sentences, corrected, fuzzy

        public static func < (lhs: How, rhs: How) -> Bool { lhs.rawValue < rhs.rawValue }

        public var description: String {
            switch self {
            case .exact: "tam"
            case .sentences: "cümle cümle"
            case .corrected: "düzeltmeyle"
            case .fuzzy: "bulanık"
            }
        }
    }

    /// Okumanın bilinen kısmı.
    public struct Verdict: Equatable, Sendable {
        /// Gösterilecek yazı: okumanın tamamı ya da yalnız bilinen satırları (alt alta, okuma sırasıyla).
        public let text: String
        /// Atılan satırlar (tabela, mesaj, HUD).
        public let dropped: [String]
        /// Bulunan satırların en zayıf bulunuşu.
        public let how: How
    }

    public enum LoadError: Error { case notJSON, notKnown, corrupt }

    init(id: String, title: String, keys: [UInt64], fuzzy: PackFuzzyIndex? = nil) {
        self.id = id
        self.title = title
        self.keys = keys
        self.fuzzy = fuzzy
    }

    /// Denemeler için: verilen İngilizce satırların anahtarlarıyla (bulanık imza yok).
    public convenience init(id: String, title: String, lines: [String]) {
        let keys = Set(lines.compactMap { PackKey.key($0).flatMap(PackKey.number) }).sorted()
        self.init(id: id, title: title, keys: keys)
    }

    public var count: Int { keys.count }

    /// Dosya adı küme dosyası mı ("gta-6-known.json.gz").
    public static func isKnownFile(_ file: URL) -> Bool {
        GamePackLibrary.baseName(file).hasSuffix(idSuffix)
    }

    public static func decode(_ data: Data, name: String) throws -> KnownLines {
        let json = Gzip.isCompressed(data) ? try Gzip.decompress(data) : data
        guard let object = try? JSONSerialization.jsonObject(with: json) as? [String: Any] else { throw LoadError.notJSON }
        guard object["kind"] as? String == "known", object["format"] as? Int == 1 else { throw LoadError.notKnown }
        guard let raw = (object["keys"] as? String).flatMap({ Data(base64Encoded: $0) }), raw.count % 8 == 0, !raw.isEmpty
        else { throw LoadError.corrupt }
        let count = raw.count / 8
        if let declared = object["count"] as? Int, declared != count { throw LoadError.corrupt }
        var keys = [UInt64](repeating: 0, count: count)
        raw.withUnsafeBytes { bytes in
            for index in 0..<count {
                keys[index] = UInt64(littleEndian: bytes.loadUnaligned(fromByteOffset: index * 8, as: UInt64.self))
            }
        }
        // Sıralı ve tekrarsız olmalı (bulanık imzaların sırası buna bağlı).
        for index in keys.indices.dropFirst() where keys[index - 1] >= keys[index] { throw LoadError.corrupt }
        let id = (object["id"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? name
        let title = (object["title"] as? String).flatMap { $0.isEmpty ? nil : $0 } ?? id
        let fuzzy = (object["fuzzy"] as? [String: Any]).flatMap { PackFuzzyIndex(json: $0, order: keys) }
        return KnownLines(id: id, title: title, keys: keys, fuzzy: fuzzy)
    }

    func contains(_ key: UInt64) -> Bool {
        var low = 0, high = keys.count
        while low < high {
            let middle = (low + high) / 2
            if keys[middle] < key { low = middle + 1 } else { high = middle }
        }
        return low < keys.count && keys[low] == key
    }

    private func containsText(_ text: String) -> Bool {
        PackKey.key(text).flatMap(PackKey.number).map(contains) ?? false
    }

    /// Okumanın bilinen kısmı; hiçbir satırı bilinmiyorsa nil. Önce okumanın tamamı (satırlar boşlukla birleşik), sonra
    /// satır satır: her satırdan başlayarak alt alta en çok `maxJoinedLines` satır birlikte, uzundan kısaya; bulunmayan
    /// satır atılır (altyazıyla aynı bloğa düşen tabela).
    public func check(_ text: String) -> Verdict? {
        let lines = text.components(separatedBy: .newlines)
            .map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        guard !lines.isEmpty else { return nil }
        let whole = knows(lines.joined(separator: " "))
        let all = whole.map { how in
            Verdict(text: lines.count == 1 ? shown(lines[0], how) : lines.joined(separator: "\n"),
                    dropped: [], how: how)
        }
        // Bulanık ya da düzeltmeli eşleşme fazlalığı (köşe yazısı, tabela: "From the hook spot. / PATRIOT BEER") da kabul
        // eder: çok satırlı okumada önce satır satır bakılır, bir satır bile bulunamazsa bütün okumanın eşleşmesi kalır.
        guard lines.count > 1, whole.map({ $0 >= .corrected }) ?? true else { return all }
        if let found = lineByLine(lines) { return found }
        if whole != nil, let trimmed = withoutCrumbs(lines[...]) {
            return Verdict(text: trimmed.kept.joined(separator: "\n"), dropped: trimmed.dropped, how: trimmed.how)
        }
        return all
    }

    /// Bulunan tek satırın gösterilecek hâli: düzeltmeyle bulunduysa yapışık çöp kırpılmış hâli (`shown`), cümle cümle
    /// bulunduysa her cümlesinin (`shownSentences`); tam ya da bulanık bulunduysa satırın kendisi.
    func shown(_ line: String, _ how: How) -> String {
        switch how {
        case .exact, .fuzzy: line
        case .sentences: shownSentences(line)
        case .corrected: shown(line)
        }
    }

    /// Cümle cümle bulunan satırda cümlelerden birinin yapışık çöpü kırpılarak bulunmuş olabilir (canlı GTA 6 günlüğü:
    /// "INTWS VC8 It's complicated. You know, they were Guardia Brothers." kapıdan geçti ama pakete çöpüyle gitti, TV'de
    /// "INTWS VC8 Karmaşık. …" göründü). Her cümle `shown` ile kırpılır; hiçbiri değişmediyse satırın kendisi.
    /// Windows ve Android aynı.
    func shownSentences(_ line: String) -> String {
        var changed = false
        let text = SubtitleSegmenter.split(line).map { piece -> String in
            guard piece.translate else { return piece.text }
            let cleaned = shown(piece.text)
            if cleaned != piece.text { changed = true }
            return cleaned
        }.joined()
        return changed ? text : line
    }

    /// Düzeltmeyle bulunan tek satır yapışık çöp kırpılarak bulunuyorsa kırpılmış hâli (çeviriye "BLORIANA", "866", "ạ"
    /// gitmesin; konuşan adı kalır); satırın kendisi tam bulunuyorsa ya da kırpılmış hâli bulunmuyorsa satırın kendisi.
    func shown(_ line: String) -> String {
        if let speaker = SpeakerPrefix.split(line) {
            guard knowsRead(speaker.body, named: true) != .exact,
                  let candidate = Self.junkTrimmed(speaker.body).first(where: { knowsTrimmed($0, named: true) }) else { return line }
            return speaker.name + ": " + candidate
        }
        guard knowsRead(line, named: false) != .exact else { return line }
        return Self.junkTrimmed(line).first { knowsTrimmed($0, named: false) } ?? line
    }

    /// Kırpılan uzun satırda sondaki noktalama çöple birlikte gitmiş olabilir ("The fuck is going on 260"): noktalama şartı
    /// aranmaz; kısa satır yine konuşma gibi olmalı.
    private func knowsTrimmed(_ candidate: String, named: Bool) -> Bool {
        let long = PackKey.canon(candidate).split(separator: " ").count > Self.shortWords
        return knowsRead(candidate, named: named || long) != nil
    }

    private func lineByLine(_ lines: [String]) -> Verdict? {
        var kept: [String] = []
        var dropped: [String] = []
        var weakest = How.exact
        var start = 0
        while start < lines.count {
            var found = false
            for end in stride(from: min(lines.count, start + Self.maxJoinedLines), to: start, by: -1) {
                // Okumanın tamamı yukarıda denendi.
                if start == 0 && end == lines.count { continue }
                guard let how = knows(lines[start..<end].joined(separator: " ")) else { continue }
                if end - start > 1, how >= .corrected, let trimmed = withoutCrumbs(lines[start..<end]) {
                    kept += trimmed.kept
                    dropped += trimmed.dropped
                    weakest = max(weakest, trimmed.how)
                } else {
                    kept += end - start == 1 ? [shown(lines[start], how)] : Array(lines[start..<end])
                    weakest = max(weakest, how)
                }
                start = end
                found = true
                break
            }
            if !found {
                dropped.append(lines[start])
                start += 1
            }
        }
        guard !kept.isEmpty else { return nil }
        return Verdict(text: kept.joined(separator: "\n"), dropped: dropped, how: weakest)
    }

    /// Düzeltmeyle ya da bulanık bulunan satır grubunun başındaki ve sonundaki küçük harfsiz kırıntı satırları (canlı GTA 6
    /// denemesi: "ALO 344 / Let's get some new clothes.", "BOB / next to my aunt…"): çöp kırpma grubu kırıntıyla birlikte
    /// kabul ediyordu, kırıntı çeviriye gidiyordu. Onlarsız grup da bulunuyorsa (kalan, atılan, bulunuş); değilse nil.
    private func withoutCrumbs(_ group: ArraySlice<String>) -> (kept: [String], dropped: [String], how: How)? {
        var start = group.startIndex, end = group.endIndex
        while start < end, !Self.hasLowercase(group[start]) { start += 1 }
        while end > start, !Self.hasLowercase(group[end - 1]) { end -= 1 }
        guard start < end, end - start < group.count, let how = knows(group[start..<end].joined(separator: " ")) else { return nil }
        let kept = end - start == 1 ? [shown(group[start], how)] : Array(group[start..<end])
        return (kept, Array(group[group.startIndex..<start]) + Array(group[end..<group.endIndex]), how)
    }

    /// Tek satır (ya da birleştirilmiş satırlar) bilinen bir altyazı mı. Konuşan adı varsa önce adsız gövde aranır.
    func knows(_ line: String) -> How? {
        if let speaker = SpeakerPrefix.split(line) {
            return knowsBody(speaker.body, named: true) ?? knowsBody(line, named: false)
        }
        if let found = knowsBody(line, named: false) { return found }
        guard let loose = PackLookup.looseLabel(line) else { return nil }
        return knowsBody(loose.body, named: true)
    }

    private func knowsVariant(_ body: String) -> Bool {
        PackFuzzy.variants(body).contains { PackKey.canonNumber($0).map(contains) ?? false }
    }

    /// Satır bulunamazsa sonundaki ünlem okuma hatası düzeltilip bir kez daha denenir (`bangRepaired`).
    private func knowsBody(_ body: String, named: Bool) -> How? {
        if let found = knowsRead(body, named: named) { return found }
        if let repaired = Self.bangRepaired(body), let found = knowsRead(repaired, named: named) { return max(found, .corrected) }
        if knowsRespaced(body) { return .corrected }
        return Self.junkTrimmed(body).contains { knowsTrimmed($0, named: named) } ? .corrected : nil
    }

    /// Altyazıya yapışmış çöp kırpılmış hâller (canlı GTA 6 karşılaştırması: "Appreciate you. BLORIANA",
    /// "Worthless asshole! 866", "EA - LEONIDA - E You fuckin' suck!", "You're one of the good ones. Deepe", "ạSup, bro?"):
    /// baştaki ve sondaki küçük harfsiz kırıntılar (büyük harfli sözcük, sayı, işaret; tek başına "I" ve "A" sözcüktür);
    /// cümle bittikten sonra kalan noktalamasız tek sözcük; başa yapışmış ASCII dışı harf. Kalan yazıda küçük harf
    /// olmalı. Windows ve Android aynı.
    static func junkTrimmed(_ text: String) -> [String] {
        let tokens = text.split(whereSeparator: \.isWhitespace).map(String.init)
        func isJunk(_ token: String) -> Bool {
            let letters = token.unicodeScalars.filter { $0.properties.isAlphabetic }
            if letters.contains(where: { $0.properties.isLowercase }) { return false }
            return !(token == "I" || token == "A")
        }
        var start = 0, end = tokens.count
        while start < end, isJunk(tokens[start]) { start += 1 }
        while end > start, isJunk(tokens[end - 1]) { end -= 1 }
        var output: [String] = []
        func add(_ parts: ArraySlice<String>) {
            let candidate = parts.joined(separator: " ")
            guard hasLowercase(candidate), candidate != text, !output.contains(candidate) else { return }
            output.append(candidate)
        }
        let kept = tokens[start..<end]
        add(kept)
        if kept.count >= 3, let last = kept.last, !SubtitleStabilizer.endsSentence(last),
           SubtitleStabilizer.endsSentence(kept[kept.endIndex - 2]) {
            add(kept.dropLast())
        }
        if let first = kept.first {
            let scalars = Array(first.unicodeScalars)
            var cut = 0
            while cut < scalars.count, scalars[cut].properties.isAlphabetic, !scalars[cut].isASCII { cut += 1 }
            if cut > 0, cut < scalars.count, scalars[cut].isASCII {
                var view = String.UnicodeScalarView()
                view.append(contentsOf: scalars[cut...])
                add([String(view)] + kept.dropFirst())
            }
        }
        return output
    }

    /// Yazı tanıma kısa satırda sözcük arasındaki boşluğu ve sondaki noktalamayı birlikte yutabiliyor (canlı GTA 6
    /// denemesi: "Whatup", dökümde "What up?"; "Aight, man.", dökümde "A'ight, man."). Küçük harfli, en çok `spokenWords`
    /// sözcüklü satır olduğu gibi bulunamadıysa tek bir sözcük bölme ya da iki sözcük birleştirme düzeltmesiyle (`respaced`) tam anahtar aranır.
    /// Doğru okunmuş tabela ("Sale", "Free refill") düzeltme gerektirmediği için yine reddedilir; büyük harfli satıra
    /// uygulanmaz. Windows ve Android aynı.
    private func knowsRespaced(_ body: String) -> Bool {
        guard Self.hasLowercase(body), PackKey.canon(body).split(separator: " ").count <= Self.spokenWords else { return false }
        return Self.respaced(body).contains { PackKey.canonNumber($0).map(contains) ?? false }
    }

    /// Satırın canon hâlinin tek bir boşluk düzeltmesiyle olabileceği hâller: bir sözcük ikiye bölünür ya da yan yana iki
    /// sözcük birleşir.
    static func respaced(_ text: String) -> [String] {
        let words = PackKey.canon(text).split(separator: " ").map { Array($0.unicodeScalars) }
        func joined(_ parts: [[Unicode.Scalar]]) -> String {
            var view = String.UnicodeScalarView()
            for (index, part) in parts.enumerated() {
                if index > 0 { view.append(" ") }
                view.append(contentsOf: part)
            }
            return String(view)
        }
        var output: [String] = []
        for (index, word) in words.enumerated() where word.count >= 2 {
            for cut in 1..<word.count {
                var parts = words
                parts.replaceSubrange(index...index, with: [Array(word[..<cut]), Array(word[cut...])])
                output.append(joined(parts))
            }
        }
        for index in words.indices.dropLast() {
            var parts = words
            parts[index] += parts[index + 1]
            parts.remove(at: index + 1)
            output.append(joined(parts))
        }
        return output
    }

    /// Yazı tanıma satır sonundaki "!"yi sık sık "l", "I", "1" ya da "|" okuyor (canlı GTA 6 denemesi: "Ay, my bad, brol",
    /// "A'ightl", "bitchl"); kısa satırda hem noktalama şartı hem yalnız tam anahtar kuralı takılıyordu. Küçük harften sonra
    /// satır sonunda bu harflerden biri varsa "!" konmuş hâli; yoksa nil. Tabela büyük harfli olduğu için etkilenmez.
    /// Windows ve Android aynı.
    static func bangRepaired(_ text: String) -> String? {
        var trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        var closers = ""
        while let last = trimmed.last, "\"'”’)]".contains(last) { closers = String(last) + closers; trimmed.removeLast() }
        guard trimmed.count >= 2, let last = trimmed.last, "lI1|".contains(last) else { return nil }
        let lastIndex = trimmed.index(before: trimmed.endIndex)
        guard trimmed[trimmed.index(before: lastIndex)].isLowercase else { return nil }
        return String(trimmed.dropLast()) + "!" + closers
    }

    private func knowsRead(_ body: String, named: Bool) -> How? {
        let words = PackKey.canon(body).split(separator: " ").count
        guard words > 0 else { return nil }
        if !named {
            if words <= Self.spokenWords && !Self.looksSpoken(body) { return nil }
            if !Self.hasLowercase(body) && !SubtitleStabilizer.endsSentence(body) { return nil }
        }
        if containsText(body) { return .exact }
        // Kısa satır (konuşma gibi olduğu yukarıda sınandı) yalnız tek harf düzeltmesiyle ("Cool quy." → "Cool guy.");
        // tek düzeltmenin ikinci turu, cümle ve bulanık arama kısa satırda başka satırlara çıkar.
        if words <= Self.shortWords { return knowsVariant(body) ? .corrected : nil }
        let sentences = SubtitleSegmenter.split(body).filter(\.translate).map(\.text)
        if sentences.count > 1, sentences.allSatisfy({ knowsBody($0, named: false) != nil }) { return .sentences }
        if knowsVariant(body) || PackFuzzy.editKeys(body).contains(where: contains) {
            return .corrected
        }
        if let fuzzy, fuzzy.nearest(body, translation: { _ in "" }) != nil { return .fuzzy }
        return nil
    }

    /// Kısa satır konuşma gibi mi: küçük harf var ve kart sonuyla (`endsCard`) biter ("Okay.", "Get down!") ya da ayraç
    /// içinde ses notu ("[grunts]"). Tabela ve arayüz yazısı ("OPEN", "Sale", "NO PARKING") böyle değildir.
    static func looksSpoken(_ text: String) -> Bool {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard hasLowercase(trimmed) else { return false }
        if let first = trimmed.first, let last = trimmed.last, "[(".contains(first), "])".contains(last) { return true }
        return endsCard(trimmed)
    }

    /// Altyazı kartının sonu: cümle noktalaması ya da kartı bölen virgül, noktalı virgül, iki nokta, kesilen konuşmanın
    /// tiresi ("Two years for you,", "Hey, wait a sec-"); kapanan tırnak ve parantez yok sayılır. Tabela böyle bitmez.
    static func endsCard(_ text: String) -> Bool {
        var trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        while let last = trimmed.last, "\"'”’»)]".contains(last) { trimmed.removeLast() }
        guard let last = trimmed.last else { return false }
        return ".!?…,;:-–—".contains(last)
    }

    static func hasLowercase(_ text: String) -> Bool {
        text.unicodeScalars.contains { $0.properties.isLowercase }
    }
}

/// Altyazı hattının küme kapısı (`SubtitlePipeline.knownLookup`).
public enum KnownGate: Equatable, Sendable {
    /// Oynanan oyunun kümesi yok (ya da kapı kapalı): okuma bugünkü gibi işlenir.
    case open
    /// Okumanın bilinen kısmı; yalnız `text` işlenir.
    case known(KnownLines.Verdict)
    /// Kümede yok: gösterilmez.
    case unknown

    /// Okuma oyun metninde bulundu: "Yalnızca Oyun Paketi" bu satırı pakette olmadığı için atmaz.
    public var isKnown: Bool {
        if case .known = self { return true }
        return false
    }

    /// Kümeyle karar (küme yoksa `.open`).
    public static func check(_ text: String, in lines: KnownLines?) -> KnownGate {
        guard let lines else { return .open }
        return lines.check(text).map(KnownGate.known) ?? .unknown
    }
}

/// Paket klasörlerindeki küme dosyaları (`KnownLines.isKnownFile`); oyuna göre bir küme verir. Altyazı hattı beklemez:
/// dosyalar (GTA 6 kümesi ~13 MB) arka planda okunur, okunana dek küme yokmuş gibi davranılır (kapı açık). Klasör en çok
/// `recheckInterval`'da bir yeniden taranır; paket güncellemesi yeni kümeyi indirince kendiliğinden yüklenir.
public final class KnownLinesLibrary: @unchecked Sendable {
    /// Klasörün yeniden tarandığı en kısa aralık.
    public static let recheckInterval: TimeInterval = 60

    private let directories: [URL]
    private let lock = NSLock()
    private var loaded: [KnownLines]?
    /// Yüklü kümelerin dosyaları ve değişme tarihleri (değişmediyse yeniden okunmaz).
    private var signature: [String] = []
    private var checkedAt = Date.distantPast
    private var loading = false

    public init(directories: [URL?]) {
        self.directories = directories.compactMap { $0 }
    }

    /// Oyunun kümesi (`GameName.key` ile başlığı ya da kimliğinin `-known`suz hâli aynı); yoksa ya da henüz okunmadıysa
    /// nil. Beklemez: gerekirse okumayı arka planda başlatır.
    public func lines(forGame name: String?) -> KnownLines? {
        guard let name, case let key = GameName.key(name), !key.isEmpty else { return nil }
        return Self.pick(current(), key: key)
    }

    static func pick(_ sets: [KnownLines], key: String) -> KnownLines? {
        sets.last { set in
            GameName.key(set.title) == key || GameName.key(String(set.id.dropLast(KnownLines.idSuffix.count))) == key
        }
    }

    /// Kurulu kümeler; okunmadıysa şimdi (bu iş parçacığında) okunur. Denemeler içindir.
    public var all: [KnownLines] {
        if let sets = lock.withLock({ loaded }) { return sets }
        load()
        return lock.withLock { loaded ?? [] }
    }

    /// Okumayı arka planda başlatır, beklemez (`gate` kurulurken çağrılır): kapı ilk altyazı okumasına kadar kümeyi hazır
    /// bulsun, oturumun ilk satırları küme yüklenirken süzülmeden geçmesin. Okuma sürüyorsa ikincisi başlamaz.
    public func warmUp() { _ = current() }

    /// Sonraki istekte klasör yeniden taransın.
    public func reload() {
        lock.withLock { checkedAt = .distantPast }
    }

    private func current() -> [KnownLines] {
        lock.withLock {
            let now = Date()
            if !loading, loaded == nil || now.timeIntervalSince(checkedAt) >= Self.recheckInterval {
                loading = true
                checkedAt = now
                DispatchQueue.global(qos: .utility).async { [weak self] in self?.load() }
            }
            return loaded ?? []
        }
    }

    private func files() -> [URL] {
        directories.flatMap { GamePackLibrary.packFiles(in: $0, known: true) }
    }

    private func load() {
        let files = files()
        let signature = files.map { file -> String in
            let date = (try? file.resourceValues(forKeys: [.contentModificationDateKey]))?.contentModificationDate
            return file.path + "|" + String(date?.timeIntervalSince1970 ?? 0)
        }
        if lock.withLock({ loaded != nil && signature == self.signature }) {
            lock.withLock { loading = false }
            return
        }
        // Aynı kimlikte sonraki klasördeki kazanır.
        var found: [KnownLines] = []
        for file in files {
            guard let data = try? Data(contentsOf: file),
                  let set = try? KnownLines.decode(data, name: GamePackLibrary.baseName(file)) else { continue }
            found.removeAll { $0.id == set.id }
            found.append(set)
        }
        lock.withLock {
            loaded = found
            self.signature = signature
            checkedAt = Date()
            loading = false
        }
    }
}

public extension KnownLinesLibrary {
    /// Son kararlardan bu kadarı saklanır (aynı okuma yeniden gelince hesaplanmaz: yeniden okuma, sessizlik bekçisi).
    static let cachedVerdicts = 64
    /// Bundan uzun süren kontrol günlüğe yazılır. Yayın derlemesinde Mac'te en kötü ~2 ms ölçüldü (GTA 6 kümesi, çok
    /// satırlı tabela bloğu); telefonda beklenmedik yavaşlık günlükte görünsün.
    static let slowCheckMs = 20.0

    /// Altyazı hattının kapısı (`SubtitlePipeline.knownLookup`): her okumada oynanan oyunun (`game`, ör. `GameSense.current`)
    /// kümesiyle karar verir; kümesi olmayan oyunda `.open`. Kullanılan küme değişince günlüğe bir satır yazılır, önbellek
    /// boşalır. Windows ve Android aynı.
    func gate(game: @escaping () -> String?, log: @escaping (String) -> Void) -> (String) -> KnownGate {
        warmUp()
        var last: String??
        var owner: ObjectIdentifier?
        var cache: [String: KnownGate] = [:]
        var order: [String] = []
        return { [self] text in
            let lines = lines(forGame: game())
            if last != .some(lines?.id) {
                last = .some(lines?.id)
                log(lines.map { "bilinen satırlar: \($0.title) kümesi etkin (\($0.count) satır); oyun metninde olmayan altyazı gösterilmez" }
                    ?? "bilinen satırlar: oynanan oyunun kümesi yok, altyazı süzülmüyor")
            }
            guard let lines else { return .open }
            // Küme değişti ya da yeniden okundu (aynı kimlik, yeni dosya): eski kararlar geçmez.
            if owner != ObjectIdentifier(lines) {
                owner = ObjectIdentifier(lines)
                cache.removeAll()
                order.removeAll()
            }
            if let known = cache[text] { return known }
            let start = DispatchTime.now().uptimeNanoseconds
            let result = KnownGate.check(text, in: lines)
            let ms = Double(DispatchTime.now().uptimeNanoseconds - start) / 1_000_000
            if ms >= Self.slowCheckMs {
                log("bilinen satırlar: yavaş kontrol (\(Int(ms)) ms): \(SubtitleLog.excerpt(text))")
            }
            cache[text] = result
            order.append(text)
            if order.count > Self.cachedVerdicts { cache[order.removeFirst()] = nil }
            return result
        }
    }
}
