// SPDX-License-Identifier: AGPL-3.0-only

import CryptoKit
import Foundation

/// Yapay zekâ hizmetinin "kota doldu" (`quotaExceeded`) beklemesi; hizmet ve anahtar başına uygulama genelinde ortak
/// olabilir (`shared`). Android: translation/QuotaHold.kt, Windows: CouchSubs.Core/QuotaHold.cs ile aynı.
///
/// CS-5KWE5M: Gemini'nin ücretsiz günlük kotası dolunca uygulama hizmeti dakikada bir yeniden deniyordu (2,5 saatte 53
/// kez 429); her denemede o satır 429 yanıtını bekleyip ancak sonra yedek motora düşüyordu. Şimdi:
/// - Hata gövdesi günlük kotayı söylüyorsa (Gemini QuotaFailure quotaId "…PerDay…") hizmet bir sonraki Pasifik gece
///   yarısına (Google'ın günlük kotayı sıfırladığı an; Türkiye'de kışın 11:00, yazın 10:00) + `resetMargin` kadar
///   denenmez.
/// - Gövde türü söylemiyorsa ("Resource has been exhausted (e.g. check quota)") bekleme her ardışık kota hatasında
///   ikiye katlanır: 1, 2, 4, 8, en çok 15 dk. Aynı günlükte arada başarılı yanıt da vardı; türü bilinmeyen 429'u bütün
///   güne yaymak gereksiz yere hizmetten vazgeçmek olurdu.
/// - Hizmet bir kez çevirince bekleme ve sayaç sıfırlanır.
/// Dakikalık sınır buraya gelmez: o `AIRateLimit` ile kısa bekler.
public final class QuotaHold: @unchecked Sendable {
    /// Türü bilinmeyen ilk kota hatasından sonraki bekleme (eski davranış: bir dakika).
    public static let firstPause: TimeInterval = 60
    /// Türü bilinmeyen kota hatasında en uzun bekleme.
    public static let maxPause: TimeInterval = 15 * 60
    /// Pasifik gece yarısından sonra saat farkı ve sıfırlama gecikmesi için pay.
    public static let resetMargin: TimeInterval = 2 * 60

    private let lock = NSLock()
    private var untilDate = Date.distantPast
    private var count = 0

    public init() {}

    /// Beklemenin bittiği an; bekleme yoksa `Date.distantPast`.
    public var until: Date { lock.withLock { untilDate } }

    /// Ardışık kota hatası sayısı (başarılı yanıtta sıfırlanır).
    public var streak: Int { lock.withLock { count } }

    /// Kota hatası: beklemenin bittiği an döner. `daily`: hata gövdesi günlük kotayı söylüyor.
    @discardableResult
    public func noteQuota(daily: Bool, now: Date) -> Date {
        lock.withLock {
            count += 1
            untilDate = daily ? Self.nextPacificMidnight(after: now).addingTimeInterval(Self.resetMargin)
                : now.addingTimeInterval(Self.pause(forStreak: count))
            return untilDate
        }
    }

    /// Hizmet çevirdi: bekleme ve sayaç sıfırlanır.
    public func noteSuccess() {
        lock.withLock {
            count = 0
            untilDate = .distantPast
        }
    }

    /// `streak`. ardışık kota hatasından sonraki bekleme: 1, 2, 4, 8, 15, 15… dk.
    public static func pause(forStreak streak: Int) -> TimeInterval {
        var pause = firstPause
        for _ in 1..<max(1, min(streak, 8)) { pause *= 2 }
        return min(pause, maxPause)
    }

    private static let pacific: TimeZone = TimeZone(identifier: "America/Los_Angeles") ?? TimeZone(secondsFromGMT: -8 * 3600)!

    /// `now`'dan sonraki ilk Pasifik gece yarısı (yaz/kış saati dahil).
    public static func nextPacificMidnight(after now: Date) -> Date {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = pacific
        let today = calendar.startOfDay(for: now)
        return calendar.date(byAdding: .day, value: 1, to: today) ?? now.addingTimeInterval(24 * 3600)
    }

    /// Günlük satırı (Android ve Windows ile aynı metin); saat cihazın saat diliminde.
    public static func logLine(name: String, daily: Bool, streak: Int, until: Date, timeZone: TimeZone = .current) -> String {
        let kind = daily ? "günlük kota doldu" : streak > 1 ? "kota doldu (\(streak). kez üst üste)" : "kota doldu"
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.timeZone = timeZone
        formatter.dateFormat = "HH:mm"
        return "çeviri: \(name) \(kind), yedek motor kullanılıyor (yeniden deneme \(formatter.string(from: until)))"
    }

    private static let registryLock = NSLock()
    nonisolated(unsafe) private static var registry: [String: QuotaHold] = [:]

    /// Hizmet ve anahtar için ortak bekleme; anahtar kayıtta açık tutulmaz.
    public static func shared(provider: AIProvider, apiKey: String) -> QuotaHold {
        let digest = SHA256.hash(data: Data(apiKey.trimmingCharacters(in: .whitespacesAndNewlines).utf8))
        let id = provider.rawValue + ":" + digest.map { String(format: "%02x", $0) }.joined()
        return registryLock.withLock {
            if let hold = registry[id] { return hold }
            let hold = QuotaHold()
            registry[id] = hold
            return hold
        }
    }
}
