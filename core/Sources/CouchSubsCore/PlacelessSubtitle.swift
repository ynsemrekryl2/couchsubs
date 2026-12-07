// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Satır yeri vermeyen okumada (iPhone'da Vision kilitlenince sistemin Canlı Metin hizmeti, `LiveTextRescuer`) altyazı
/// seçimi (#1731, #1737).
///
/// Altyazı bloğu normalde satırların yerinden bulunur (alt orta, yan yana satırlar); yersiz okumada bütün yazı tek
/// yığındır. #1737 (iPhone 1.0.22, PS5, GTA 6, alan tam ekran): kilitten sonra silah çarkı ("WEAPONS / ITEMS / 50 250 /
/// UNARMED IN HAND"), harita ("MAP / BRIEF / PROGRESS / … / ADD MARKER O / EXIT O") ve harita kartları ("MEET RAUL'S
/// CREW / Visit Raul's place…") olduğu gibi altyazı sayılıp çevriliyordu. Yersiz okumada yalnız altyazıya benzeyen
/// satırlar kalır: küçük harfli cümle (noktalamayla biten, konuşan önekli ya da en az dört sözcük) ya da noktalamayla
/// biten büyük harfli cümle; en çok iki satır. Menü/harita izi taşıyan okuma (başlıklar, uzaklık, para, simge, tuş
/// ipucu, Latin dışı harf) ya da büyük harfli başlığın hemen altındaki cümle (harita kartı) bütünüyle atılır.
/// Yerleri bilinen okumaya dokunulmaz. Windows ve Android'de satır yeri vermeyen yedek okuyucu yoktur.
public enum PlacelessSubtitle {
    /// Altyazı en çok bu kadar satırdır; daha fazla cümle satırı menü/kart paragrafıdır.
    public static let maxLines = 2
    /// Bu kadar menü izi (başlık, uzaklık, para, simge, tuş ipucu) varsa ekran menü/haritadır.
    public static let menuSignals = 4

    enum Kind: Equatable {
        /// Altyazıya benzeyen cümle.
        case sentence
        /// Büyük harfli başlık ya da çok sözcüklü liste satırı; `words`: harfli sözcük sayısı.
        case heading(words: Int)
        /// Uzaklık, para, sayı, simge, tuş ipucu, Latin dışı harf.
        case hud
        /// Kısa etiket (yer adı, "Goods to sell"); menü izi sayılmaz, altyazı da sayılmaz.
        case other
    }

    /// Okumanın altyazıya benzeyen satırları; okuma yerliyse olduğu gibi döner.
    public static func pick(_ reading: Reading) -> Reading {
        guard reading.lacksPlaces else { return reading }
        let kinds = reading.lines.map { kind(of: $0.text) }
        var signals = 0
        var kept: [TextLine] = []
        for (index, kind) in kinds.enumerated() {
            switch kind {
            case .sentence:
                // Harita kartı: büyük harfli (iki+ sözcüklü) başlığın hemen altındaki açıklama ("MEET RAUL'S CREW /
                // Visit Raul's place…", "HIT CASA DE EMPEÑO / Safe code: / Yasmani is after…").
                let before = kinds[max(0, index - 2)..<index]
                if before.contains(where: { if case .heading(let words) = $0 { return words >= 2 } else { return false } }) {
                    return .empty
                }
                kept.append(reading.lines[index])
            case .heading, .hud:
                signals += 1
            case .other:
                break
            }
        }
        guard signals < menuSignals, kept.count <= maxLines else { return .empty }
        return Reading(lines: kept)
    }

    static func kind(of raw: String) -> Kind {
        let text = raw.trimmingCharacters(in: .whitespaces)
        let letters = text.filter(\.isLetter)
        if letters.unicodeScalars.contains(where: { !isLatin($0) }) { return .hud }
        if text.contains(where: { symbols.contains($0) }) || ButtonPrompts.isPrompt(text) { return .hud }
        if text.range(of: #"\d([.,]\d+)?\s?(mi|km|ft|m)\b"#, options: .regularExpression) != nil
            || text.range(of: #"\$\s?\d"#, options: .regularExpression) != nil { return .hud }
        if letters.count < 2 { return .hud }
        let words = text.split(whereSeparator: \.isWhitespace).map(String.init)
        let alpha = words.filter { $0.filter(\.isLetter).count >= 2 }
        let ends = endsSentence(text)
        let hasLower = letters.contains(where: \.isLowercase)
        if !hasLower {
            // Büyük harfli altyazı (Mortal Shell II) noktalamayla biten cümledir; gerisi başlık/menü yazısı.
            if ends, alpha.count >= 3 { return .sentence }
            return letters.count >= 3 ? .heading(words: alpha.count) : .hud
        }
        // Canlı Metin başlığı açıklamayla tek satıra katabilir ("CHECK ON JASON You got a new ride…").
        let leadingCaps = alpha.prefix { !$0.contains(where: \.isLowercase) }.count
        if leadingCaps >= 2, !hasSpeaker(text) { return .heading(words: leadingCaps) }
        // Noktalamasız, sözcüklerinin çoğu büyük harfle başlayan uzun satır menü listesidir ("STORY Take Care Of Jason
        // Behind on Payments…").
        let capitalized = alpha.filter { $0.first(where: \.isLetter)?.isUppercase == true }.count
        if !ends, alpha.count >= 4, Double(capitalized) >= Double(alpha.count) * 0.6 { return .heading(words: alpha.count) }
        if alpha.count >= 2, ends || hasSpeaker(text) || alpha.count >= 4 { return .sentence }
        if alpha.count == 1, ends { return .sentence }
        return .other
    }

    private static let symbols: Set<Character> = Set("◆◇◈•●○◎■□▪▫▶►◀◄★☆✦❖◉⬥®©™※†‡")

    private static func endsSentence(_ text: String) -> Bool {
        let trimmed = text.trimmingCharacters(in: CharacterSet(charactersIn: "\"'”’) "))
        guard let last = trimmed.last else { return false }
        return ".!?…-—–".contains(last)
    }

    /// "Lucia: Hey!" gibi konuşan önekli satır.
    private static func hasSpeaker(_ text: String) -> Bool {
        text.range(of: #"^[A-Z][A-Za-z'’. ]{0,20}:\s+\S"#, options: .regularExpression) != nil
    }

    private static func isLatin(_ scalar: Unicode.Scalar) -> Bool {
        scalar.value <= 0x024F || (0x1E00...0x1EFF).contains(scalar.value)
    }
}
