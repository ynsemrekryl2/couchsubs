// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Oturumda bilinen konuşan adlarıyla bozuk okunan konuşan etiketinin onarımı. GTA 6'da renkli ad her karede başka
/// okunuyor, `OcrNoise.garbledLabel` kısa kırıntıları atıyordu ama uzun bozuk okunuşlar ("ancic;co:" = Francisco, "Cecal:"
/// = Local, "acai:"; g1257: "Dre Quan:", "IDI VQ)uan:" = Dre'Quan) cümleyle birlikte DeepL'e ve TV'ye yanlış ad olarak
/// gidiyordu (GitHub #1735, Windows beta.125). Etiket en çok üç parçadır.
///
/// Altyazı hattı çeviriye giden satırların temiz konuşan adlarını öğrenir (`learn`; en çok üç sözcük, her sözcüğü büyük harfle başlayan,
/// yalnız harf). Okunan etiket (`repair`):
/// - bilinen adsa dokunulmaz; harfleri bilinen bir adla aynıysa ("Dre Quan" = "Dre'Quan") o ada düzeltilir;
/// - temiz büyük harfli adsa (en az 4 harf) ve en az iki satırda geçmiş bilinen bir ada benzerliği en az %60 ise o ada
///   düzeltilir; aynı etiket iki ayrı cümlede okunduysa gerçek addır, dokunulmaz ("Lucas" ilk cümlede "Lucia" sanılabilir,
///   ikinci cümlede kendi adıyla kalır). Kısa gerçek adlar ("Cal", "Jay", "Iao") bilinen ada yakın değilse dokunulmaz;
/// - harf dışı im taşıyan ya da küçük harfle başlayan etiket (en az 3 harf) bilinen bir ada ya da kenardan kesik bir
///   parçasına %60 benziyorsa o ada düzeltilir, benzemiyorsa ve im taşıyor ya da küçük harfle başlıyorsa (sık sözcük
///   değilse) atılır (yalnız tek parçalı etiket); cümle kalır.
/// Ardından büyük harfle başlayan, küçük harf taşıyan cümle gelmeyen satır dokunulmaz. Windows (SpeakerLabels.cs) ve
/// Android (SpeakerLabels.kt) aynı kuralı uygular; ortak deneme dosyası Fixtures/speaker-labels.json.
public final class SpeakerLabels {
    public static let minSimilarity = 0.6
    static let capacity = 64

    /// Ad → çeviriye giden satır sayısı.
    private var known: [String: Int] = [:]
    private var order: [String] = []
    /// Temiz ama bilinmeyen etiket → son cümlenin anahtarı ve okunduğu ayrı cümle sayısı.
    private var raw: [String: (key: String, sentences: Int)] = [:]

    public init() {}

    public func reset() {
        known = [:]
        order = []
        raw = [:]
    }

    /// Çeviriye giden satırın temiz konuşan adı öğrenilir.
    public func learn(_ source: String) {
        guard let name = SpeakerPrefix.split(source)?.name, Self.isClean(name), name.filter(\.isLetter).count >= 3,
              !OcrNoise.commonWords.contains(name.lowercased()) else { return }
        if known[name] == nil {
            order.append(name)
            if order.count > Self.capacity { known[order.removeFirst()] = nil }
        }
        known[name, default: 0] += 1
    }

    /// Etiketi onarılmış satır ve yapılan iş (günlük için: eski etiket ve yerine geçen ad; atıldıysa ad nil). Değişmediyse
    /// fix nil.
    public func repair(_ line: String) -> (text: String, fix: (label: String, name: String?)?) {
        let tokens = line.split(whereSeparator: \.isWhitespace).map(String.init)
        // Etiket en çok üç parça ("Dre Quan:", "IDI VQ)uan:"); ilk iki noktayla biten parçada biter.
        guard let end = tokens.indices.prefix(3).first(where: { tokens[$0].last == ":" || tokens[$0].last == "：" }),
              end + 1 < tokens.count else { return (line, nil) }
        let label = String(tokens[...end].joined(separator: " ").dropLast())
        guard !label.isEmpty, label.count <= OcrNoise.garbledLabelChars, label.contains(where: \.isLetter),
              known[label] == nil else { return (line, nil) }
        let body = tokens[(end + 1)...].joined(separator: " ")
        guard Self.startsSentence(body) else { return (line, nil) }
        let letters = label.filter(\.isLetter)
        // Harfleri bilinen bir adla birebir aynı ("Dre Quan" = "Dre'Quan"): yalnız boşluk/im farkı.
        if letters.count >= 3, let same = known.keys.first(where: { Self.letters($0) == letters.lowercased() }) {
            return ("\(same): \(body)", (label, same))
        }
        if Self.isClean(label) {
            guard letters.count >= 4, !OcrNoise.commonWords.contains(label.lowercased()),
                  !SubtitleSegmenter.notNames.contains(label.lowercased()) else { return (line, nil) }
            guard sentences(label, body) < 2, let name = nearest(label, cut: false, minCount: 2) else { return (line, nil) }
            return ("\(name): \(body)", (label, name))
        }
        guard letters.count >= 3 else { return (line, nil) }
        if let name = nearest(label, cut: true, minCount: 1) { return ("\(name): \(body)", (label, name)) }
        let marked = label.contains { !$0.isLetter && !"'’- ".contains($0) }
        let lower = label.first?.isLowercase == true && !OcrNoise.commonWords.contains(label.lowercased())
        // Atma yalnız tek parçalı etikette: çok parçalı olan ("you know what:", "Wait, listen:") cümlenin kendisi olabilir.
        guard end == 0, marked || lower else { return (line, nil) }
        return (body, (label, nil))
    }

    private static func letters(_ text: String) -> String { text.filter(\.isLetter).lowercased() }

    /// En çok üç sözcük, her sözcük büyük harfle başlıyor, harf ve kesme/tireden başka im yok.
    static func isClean(_ label: String) -> Bool {
        let words = label.split(separator: " ")
        return !words.isEmpty && words.allSatisfy { word in
            word.first?.isUppercase == true && word.allSatisfy { $0.isLetter || "'’-".contains($0) }
        }
    }

    private static func startsSentence(_ body: String) -> Bool {
        let start = body.drop(while: { "\"'“‘¿¡".contains($0) })
        return start.first?.isUppercase == true && body.contains(where: \.isLowercase)
    }

    /// Temiz bilinmeyen etiketin okunduğu ayrı cümle sayısı (bu okuma dahil).
    private func sentences(_ label: String, _ body: String) -> Int {
        let key = String(body.filter(\.isLetter).lowercased().prefix(12))
        if raw.count > Self.capacity { raw = [:] }
        guard var entry = raw[label] else {
            raw[label] = (key, 1)
            return 1
        }
        if entry.key != key {
            entry = (key, entry.sentences + 1)
            raw[label] = entry
        }
        return entry.sentences
    }

    /// Etikete en çok benzeyen bilinen ad (benzerlik ≥ `minSimilarity`); iki ayrı ad aynı benzerlikteyse nil. `cut`: adın
    /// kenardan kesik parçası da (en az 3 harf) karşılaştırılır.
    private func nearest(_ label: String, cut: Bool, minCount: Int) -> String? {
        let core = Array(label.filter(\.isLetter).lowercased())
        var best: (name: String, score: Double)?
        var tie = false
        for (name, count) in known where count >= minCount {
            let full = Array(name.filter(\.isLetter).lowercased())
            var candidates = [full]
            if cut {
                let shortest = max(3, core.count - 1)
                if full.count > shortest {
                    for length in shortest..<full.count {
                        candidates.append(Array(full.prefix(length)))
                        candidates.append(Array(full.suffix(length)))
                    }
                }
            }
            let score = candidates.map { Self.similarity(core, $0) }.max() ?? 0
            guard score >= Self.minSimilarity - 1e-9 else { continue }
            if let current = best {
                if score > current.score + 1e-9 {
                    best = (name, score)
                    tie = false
                } else if abs(score - current.score) <= 1e-9 {
                    tie = true
                }
            } else {
                best = (name, score)
            }
        }
        return tie ? nil : best?.name
    }

    /// 1 - düzenleme uzaklığı / uzun olanın uzunluğu.
    static func similarity(_ a: [Character], _ b: [Character]) -> Double {
        let longest = max(a.count, b.count)
        guard longest > 0 else { return 1 }
        var previous = Array(0...b.count)
        for i in 1...max(a.count, 1) where !a.isEmpty {
            var current = [i] + Array(repeating: 0, count: b.count)
            for j in stride(from: 1, through: b.count, by: 1) {
                current[j] = min(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + (a[i - 1] == b[j - 1] ? 0 : 1))
            }
            previous = current
        }
        return 1 - Double(previous[b.count]) / Double(longest)
    }
}
