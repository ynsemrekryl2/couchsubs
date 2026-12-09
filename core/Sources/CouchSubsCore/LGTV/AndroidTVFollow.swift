// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Android TV'nin adresi değişince altyazı akışına bağlanan TV uygulamasından yeni adresi öğrenme (#1757; Windows
/// `AndroidTvFollow`, Android `AndroidTvFollow` ile aynı kural).
///
/// CS-SZ4Q7R: modem Android TV'ye yeni adres verdi (.100 → .101), eski adresi PS5 aldı. Telefon kayıtlı .100'e ADB (5555)
/// ile bağlanmaya çalışıyor, bağlantı reddediliyordu; reddetme "adreste bir cihaz var" sayıldığı için TV ağda hiç
/// aranmıyordu (`TVReach.responds`). TV uygulaması yeni adresten altyazı akışına bağlansa da "başka TV" sayılıyor, kayıt
/// güncellenmiyordu. LG ve Samsung'da yeniden bulma vardı (#1540), Android TV'de yoktu.
///
/// Kural: kayıtlı TV Android TV iken başka adresten TV uygulaması bağlanırsa ve kayıtlı adreste ADB bağlantı kabul
/// etmiyorsa, bağlanan adresteki cihaz Android TV olarak tanınırsa (Cast cihaz tanımı ya da açık ADB) kayıt o adrese
/// taşınır. Kimlik (Cast UUID) iki tarafta da biliniyorsa eşleşmesi gerekir; bilinmiyorsa ağda (kayıtlı adres dışında)
/// başka Android TV olmamalıdır. Son dakikalarda kayıtsız iki farklı adresten TV uygulaması bağlandıysa (iki Android TV) değiştirilmez.
public enum AndroidTVFollow {
    /// ADB'nin ağ üzerinden hata ayıklama kapısı.
    public static let adbPort: UInt16 = 5555
    /// Kayıtsız adreslerden gelen bağlantıların hatırlandığı süre (iki farklı TV varsa taşınmaz).
    public static let recentWindow: TimeInterval = 600
    /// Aynı adres için en çok bu sıklıkla bakılır (TV uygulaması kopup bağlandıkça ağ yoklanmasın).
    public static let checkInterval: TimeInterval = 60

    /// "Android TV yeni adreste: eski → yeni (UUID ile)".
    public static func movedLine(from old: String, to new: String, how: TVIdentity.Match) -> String {
        "Android TV yeni adreste: \(old) → \(new) (\(how.rawValue))"
    }

    /// Ağa çıkmadan önceki ön koşul: kayıtlı TV Android TV, bağlanan adres kayıtlı adres değil ve son dakikalarda kayıtsız
    /// başka bir adresten TV uygulaması bağlanmamış.
    public static func worthChecking(saved: LGTV?, reporter: String, recentOthers: Set<String>) -> Bool {
        let reporter = reporter.trimmingCharacters(in: .whitespaces)
        guard let saved, saved.brand == .androidTV, !saved.host.isEmpty, !reporter.isEmpty,
              !SubtitleServer.isFromSavedTV(reporter: reporter, saved: saved.host) else { return false }
        return recentOthers.subtracting([reporter]).isEmpty
    }

    /// Bağlanan adresteki cihaz kayıtlı Android TV mi. `reporterTV`: o adresin tanınması (Cast cihaz tanımı ya da açık
    /// ADB; Android TV değilse nil). `found`: ağdaki Android TV'ler (kimlikle karar verilemezse gerekir; nil: aranmadı).
    /// Taşınacak kayıt (kayıttaki ad korunur, kimlik tamamlanır) ve nasıl tanındığı; emin olunamazsa nil.
    public static func verdict(saved: LGTV, reporter: String, reporterTV: LGTV?, found: [LGTV]?) -> (LGTV, TVIdentity.Match)? {
        guard let reporterTV, reporterTV.brand == .androidTV, reporterTV.host == reporter else { return nil }
        let moved = saved.withHost(reporter).identified(from: reporterTV)
        if let same = TVIdentity.sameDevice(saved, reporterTV) {
            guard same else { return nil }
            return (moved, saved.uuid != nil && reporterTV.uuid != nil ? .uuid : .mac)
        }
        // Kimlikle karar verilemiyor: ağda başka Android TV varsa hangisi olduğu bilinemez. Kayıtlı adres sayılmaz: orada ADB
        // kapalı ve adresi başka bir cihaz almış olabilir (CS-SZ4Q7R'de PS5; DIAL yanıtı veren cihaz Android TV görünür).
        guard let found else { return nil }
        guard !found.contains(where: { $0.brand == .androidTV && $0.host != reporter && $0.host != saved.host }) else { return nil }
        return (moved, .onlyOne)
    }

    /// Ağ adımları: kayıtlı adreste ADB açıksa bir şey yapılmaz; bağlanan adres tanınır, kimlik yetmezse ağ aranır.
    public static func find(saved: LGTV, reporter: String,
                            adbOpen: @Sendable (String) async -> Bool,
                            identify: @Sendable (String) async -> LGTV?,
                            search: @Sendable () async -> [LGTV]) async -> (LGTV, TVIdentity.Match)? {
        guard !(await adbOpen(saved.host)) else { return nil }
        var reporterTV = await identify(reporter)
        if reporterTV == nil, await adbOpen(reporter) { reporterTV = LGTV(name: "Android TV", host: reporter, brand: .androidTV) }
        guard let reporterTV else { return nil }
        if saved.hasIdentity, reporterTV.hasIdentity { return verdict(saved: saved, reporter: reporter, reporterTV: reporterTV, found: nil) }
        return verdict(saved: saved, reporter: reporter, reporterTV: reporterTV, found: await search())
    }

    /// Gerçek ağ adımlarıyla `find`.
    public static func find(saved: LGTV, reporter: String) async -> (LGTV, TVIdentity.Match)? {
        await find(saved: saved, reporter: reporter,
                   adbOpen: { await DevModeInstaller.isPortOpen(host: $0, port: adbPort, timeout: .milliseconds(1500)) },
                   identify: { await AndroidTVDiscovery.identify(host: $0) },
                   search: { await AndroidTVDiscovery.search() })
    }

    /// Kayıtsız adreslerden gelen bağlantıların ve son bakışların izi (Mac/iPhone modeli tutar).
    public struct Tracker: Sendable {
        private var seen: [String: Date] = [:]
        private var checked: [String: Date] = [:]

        public init() {}

        /// Kayıtsız adresten bağlantı geldi; son `recentWindow` içindeki kayıtsız adresler döner.
        public mutating func note(_ reporter: String, now: Date = Date()) -> Set<String> {
            seen[reporter] = now
            seen = seen.filter { now.timeIntervalSince($0.value) < AndroidTVFollow.recentWindow }
            return Set(seen.keys)
        }

        /// Bu adrese şimdi bakılmalı mı (en çok `checkInterval`'da bir).
        public mutating func due(_ reporter: String, now: Date = Date()) -> Bool {
            if let last = checked[reporter], now.timeIntervalSince(last) < AndroidTVFollow.checkInterval { return false }
            checked[reporter] = now
            return true
        }
    }
}
