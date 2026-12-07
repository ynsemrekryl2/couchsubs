// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Bozuk kodlamalı çeviri onarımı (#1551). Yapay zekâ motoru bazen Türkçe harflerin UTF-8 baytlarını Mac Roman ya da
/// Windows-1252/Latin-1 harfleri olarak yazıyor: "Sağ ol" → "Saƒü ol" (ğ = C4 9F; Mac Roman'da C4 = ƒ, 9F = ü),
/// "yapıyor" → "yapƒ±yor" (ı = C4 B1), "gördün" → "g√∂rd√ºn" (ö = C3 B6; C3 = √, B6 = ∂), Windows'ta "SaÄŸ ol".
/// Onarım baytları geri çevirir: harf tablodaki baytına döner, bayt dizisi geçerli bir UTF-8 harfi (Latin harfleri
/// U+00A0–U+017F ya da tire/tırnak/üç nokta U+2010–U+203A, €) veriyorsa yerine o yazılır; vermiyorsa harf olduğu gibi
/// kalır. Gerçek Türkçe metin bozulmaz: Türkçe harflerin hiçbiri (ç ğ ı ö ş ü …) bu tablolarda bir UTF-8 başlangıç
/// baytına (C2–C5, E2) karşılık gelip ardından devam baytı (80–BF) getiremez. Windows (MojibakeRepair.cs) ve Android
/// (MojibakeRepair.kt) aynı; ortak deneme dosyası Fixtures/mojibake-repair.json.
public enum MojibakeRepair {
    /// Mac Roman'ın 0x80–0xFF harfleri.
    static let macRomanHigh: [UInt32] = [
        0x00C4, 0x00C5, 0x00C7, 0x00C9, 0x00D1, 0x00D6, 0x00DC, 0x00E1, 0x00E0, 0x00E2, 0x00E4, 0x00E3, 0x00E5, 0x00E7, 0x00E9, 0x00E8,
        0x00EA, 0x00EB, 0x00ED, 0x00EC, 0x00EE, 0x00EF, 0x00F1, 0x00F3, 0x00F2, 0x00F4, 0x00F6, 0x00F5, 0x00FA, 0x00F9, 0x00FB, 0x00FC,
        0x2020, 0x00B0, 0x00A2, 0x00A3, 0x00A7, 0x2022, 0x00B6, 0x00DF, 0x00AE, 0x00A9, 0x2122, 0x00B4, 0x00A8, 0x2260, 0x00C6, 0x00D8,
        0x221E, 0x00B1, 0x2264, 0x2265, 0x00A5, 0x00B5, 0x2202, 0x2211, 0x220F, 0x03C0, 0x222B, 0x00AA, 0x00BA, 0x03A9, 0x00E6, 0x00F8,
        0x00BF, 0x00A1, 0x00AC, 0x221A, 0x0192, 0x2248, 0x2206, 0x00AB, 0x00BB, 0x2026, 0x00A0, 0x00C0, 0x00C3, 0x00D5, 0x0152, 0x0153,
        0x2013, 0x2014, 0x201C, 0x201D, 0x2018, 0x2019, 0x00F7, 0x25CA, 0x00FF, 0x0178, 0x2044, 0x20AC, 0x2039, 0x203A, 0xFB01, 0xFB02,
        0x2021, 0x00B7, 0x201A, 0x201E, 0x2030, 0x00C2, 0x00CA, 0x00C1, 0x00CB, 0x00C8, 0x00CD, 0x00CE, 0x00CF, 0x00CC, 0x00D3, 0x00D4,
        0xF8FF, 0x00D2, 0x00DA, 0x00DB, 0x00D9, 0x0131, 0x02C6, 0x02DC, 0x00AF, 0x02D8, 0x02D9, 0x02DA, 0x00B8, 0x02DD, 0x02DB, 0x02C7,
    ]

    /// Windows-1252'nin 0x80–0x9F harfleri; tanımsız beşi (81 8D 8F 90 9D) Latin-1 gibi denetim karakteri kalır.
    static let windows1252Low: [UInt32] = [
        0x20AC, 0x0081, 0x201A, 0x0192, 0x201E, 0x2026, 0x2020, 0x2021, 0x02C6, 0x2030, 0x0160, 0x2039, 0x0152, 0x008D, 0x017D, 0x008F,
        0x0090, 0x2018, 0x2019, 0x201C, 0x201D, 0x2022, 0x2013, 0x2014, 0x02DC, 0x2122, 0x0161, 0x203A, 0x0153, 0x009D, 0x017E, 0x0178,
    ]

    /// Harf → bayt tabloları: önce Mac Roman, sonra Windows-1252 (Latin-1'in 0x80–0x9F denetim karakterleri dahil).
    private static let tables: [[UInt32: UInt8]] = {
        var mac: [UInt32: UInt8] = [:]
        for (index, value) in macRomanHigh.enumerated() { mac[value] = UInt8(0x80 + index) }
        var windows: [UInt32: UInt8] = [:]
        for (index, value) in windows1252Low.enumerated() { windows[value] = UInt8(0x80 + index) }
        for byte in 0xA0...0xFF { windows[UInt32(byte)] = UInt8(byte) }
        for byte in 0x80...0x9F where windows[UInt32(byte)] == nil { windows[UInt32(byte)] = UInt8(byte) }
        return [mac, windows]
    }()

    /// Başlangıç baytından sonra gelmesi gereken devam baytı sayısı; yalnız onarımın aradığı harfler (C2–C5: Latin
    /// harfleri, E2: tire/tırnak/üç nokta). Başka bayt başlangıç sayılmaz.
    private static func continuations(_ lead: UInt8) -> Int {
        (0xC2...0xC5).contains(lead) ? 1 : lead == 0xE2 ? 2 : 0
    }

    private static func acceptable(_ value: UInt32) -> Bool {
        (0xA0...0x17F).contains(value) || (0x2010...0x203A).contains(value) || value == 0x20AC
    }

    /// Metnin onarılmış hali; bozuk dizi yoksa metin aynen döner. İki kez bozulmuş metin için en çok üç tur.
    public static func repair(_ text: String) -> String {
        let text = unescaped(text)
        guard text.unicodeScalars.contains(where: { $0.value >= 0x80 }) else { return text }
        var scalars = Array(text.unicodeScalars)
        for _ in 0..<3 {
            let next = repairOnce(scalars)
            if next == scalars { break }
            scalars = next
        }
        var result = String.UnicodeScalarView()
        result.append(contentsOf: scalars)
        return String(result)
    }

    /// Çözülmemiş JSON kaçışları (X @bbzzcc85, CS-ZKMCM6, Gemini ekran çevirisi): model Türkçe harfleri `\u0131`
    /// (ı), `\u00fc` (ü) diye yazıyor ya da kaçışı iki kez yapıyor (`\\u0131`); JSON çözümünden sonra metinde düz
    /// `\u0131` kalıyor, ekranda "f\u0131rsat" görünüyordu. Bir ya da iki ters bölüyle gelen `\uXXXX` harfine çevrilir;
    /// vekil çifti (`\ud83d\ude00`) birleşir. Denetim karakterleri (U+0000–U+001F, U+007F) ve tek kalan vekil
    /// çözülmez, olduğu gibi kalır. Windows (MojibakeRepair.cs) ve Android (MojibakeRepair.kt) aynı.
    public static func unescaped(_ text: String) -> String {
        guard text.contains("\\u") else { return text }
        let units = Array(text.utf16)
        var output: [UInt16] = []
        output.reserveCapacity(units.count)
        func hex(at start: Int) -> UInt16? {
            guard start + 4 <= units.count else { return nil }
            var value: UInt16 = 0
            for unit in units[start..<start + 4] {
                guard let digit = Character(Unicode.Scalar(unit) ?? " ").hexDigitValue else { return nil }
                value = value << 4 | UInt16(digit)
            }
            return value
        }
        // `\uXXXX` ya da `\\uXXXX`: kaçışın uzunluğu ve değeri.
        func escape(at index: Int) -> (length: Int, value: UInt16)? {
            var start = index
            guard start < units.count, units[start] == 0x5C else { return nil }
            if start + 1 < units.count, units[start + 1] == 0x5C { start += 1 }
            guard start + 1 < units.count, units[start + 1] == 0x75, let value = hex(at: start + 2) else { return nil }
            return (start + 6 - index, value)
        }
        var index = 0
        while index < units.count {
            if let first = escape(at: index) {
                let value = first.value
                if (0xD800...0xDBFF).contains(value), let second = escape(at: index + first.length),
                   (0xDC00...0xDFFF).contains(second.value) {
                    output += [value, second.value]
                    index += first.length + second.length
                    continue
                }
                if value >= 0x20, value != 0x7F, !(0xD800...0xDFFF).contains(value) {
                    output.append(value)
                    index += first.length
                    continue
                }
            }
            output.append(units[index])
            index += 1
        }
        return String(decoding: output, as: UTF16.self)
    }

    private static func repairOnce(_ scalars: [Unicode.Scalar]) -> [Unicode.Scalar] {
        var output: [Unicode.Scalar] = []
        output.reserveCapacity(scalars.count)
        var index = 0
        while index < scalars.count {
            var replaced = false
            for table in tables {
                guard let lead = table[scalars[index].value] else { continue }
                let extra = continuations(lead)
                guard extra > 0, index + extra < scalars.count else { continue }
                var value = UInt32(lead & (extra == 1 ? 0x1F : 0x0F))
                var valid = true
                for offset in 1...extra {
                    guard let byte = table[scalars[index + offset].value], (0x80...0xBF).contains(byte) else { valid = false; break }
                    value = value << 6 | UInt32(byte & 0x3F)
                }
                if valid, acceptable(value), let scalar = Unicode.Scalar(value) {
                    output.append(scalar)
                    index += extra + 1
                    replaced = true
                    break
                }
            }
            if !replaced {
                output.append(scalars[index])
                index += 1
            }
        }
        return output
    }

    /// Onarımdan sonra hâlâ bozuk kodlama izi var mı: yerine geçen karakter (U+FFFD), denetim karakteri (U+0080–U+009F)
    /// ya da ardından devam baytı gelen başlangıç harfi (ƒ√≈¬‚ÃÄÅ). Â ve â Türkçe harf olduğu için başlangıç sayılmaz.
    public static func isBroken(_ text: String) -> Bool {
        let scalars = Array(text.unicodeScalars)
        if scalars.contains(where: { $0.value == 0xFFFD || (0x80...0x9F).contains($0.value) }) { return true }
        for index in scalars.indices where scalars[index].value >= 0x80 && scalars[index].value != 0xC2 && scalars[index].value != 0xE2 {
            for table in tables {
                guard let lead = table[scalars[index].value] else { continue }
                let extra = continuations(lead)
                guard extra > 0, index + extra < scalars.count else { continue }
                if (1...extra).allSatisfy({ table[scalars[index + $0].value].map { (0x80...0xBF).contains($0) } ?? false }) { return true }
            }
        }
        return false
    }
}
