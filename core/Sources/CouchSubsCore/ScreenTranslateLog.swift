// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// "Ekranı çevir" (tek seferlik ekran çevirisi) günlük satırları (CS-K8SY6V: "Ekranı çevir'e basınca 5-10 sn'de uygulama
/// kapanıyor" bildirimi; günlükte ekran çevirisinin başlayıp bittiği yazılmıyordu, kapanış anı ona bağlanamıyordu).
/// Düğmeye basılınca "başladı", bitince öğe sayısı, süre ve okuyucu ("vision", "canlı metin"...), hata olursa nedeni.
/// Davranış değişmez. Windows (ScreenTranslateLog.cs) ve Android (ScreenTranslateLog.kt) aynı biçim; ortak deneme dosyası
/// Fixtures/screen-translate-log.json.
public enum ScreenTranslateLog {
    public static let started = "ekranı çevir: başladı"
    /// Çeviri sürerken ya da sonuçlar ekrandayken düğmeye yeniden basıldı: çeviriler kaldırıldı.
    public static let removed = "ekranı çevir: kaldırıldı"
    public static let vision = "vision"
    public static let liveText = "canlı metin"
    /// Hata metninin en çok uzunluğu (tek satır).
    public static let maxMessage = 160

    /// "ekranı çevir: 5 öğe, 1840 ms (okuyucu: vision)"
    public static func done(items: Int, milliseconds: Int, reader: String) -> String {
        "ekranı çevir: \(max(0, items)) öğe, \(max(0, milliseconds)) ms (okuyucu: \(reader))"
    }

    /// "ekranı çevir: hata, 920 ms: TranslatorError: kota doldu"
    public static func failed(_ message: String, milliseconds: Int) -> String {
        "ekranı çevir: hata, \(max(0, milliseconds)) ms: \(oneLine(message))"
    }

    /// Satır sonları ve art arda boşluklar tek boşluk, en çok `maxMessage` karakter ("…" ile).
    public static func oneLine(_ text: String) -> String {
        let flat = text.split(whereSeparator: { $0.isWhitespace || $0.isNewline }).joined(separator: " ")
        guard flat.count > maxMessage else { return flat }
        return String(flat.prefix(maxMessage - 1)) + "…"
    }

    /// Okuma satır yeri vermiyorsa (yazı tanıma kilidinde Canlı Metin yedeği) "canlı metin", yoksa "vision".
    public static func reader(_ reading: Reading) -> String { reading.lacksPlaces ? liveText : vision }

    /// Monotonik saatle geçen süre (ms).
    public static func elapsedMs(since start: ContinuousClock.Instant) -> Int {
        let parts = (ContinuousClock.now - start).components
        return Int(parts.seconds * 1000 + parts.attoseconds / 1_000_000_000_000_000)
    }
}
