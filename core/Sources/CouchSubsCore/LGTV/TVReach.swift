// SPDX-License-Identifier: AGPL-3.0-only

import Foundation
import Network

/// Kayıtlı TV adresi yanıt veriyor mu, vermiyorsa TV ağda yeni bir adreste mi (Windows `TvReach`, Android `TvReach` ile
/// aynı kural).
///
/// beta.89 (Mac): modem LG TV'ye yeni adres vermişti (192.168.1.238 → .156). Uygulama eski adrese gidip "geliştirici modu
/// kapalı" ve "Key Server kapalı" diyordu; TV'de ikisi de açıktı. Şimdi kurulumdan, "TV uygulamasını güncelle"den ve
/// eşli TV kartından önce adres yoklanır: hiçbir kapı yanıt vermiyorsa (zaman aşımı, adreste cihaz yok; "reddedildi"
/// yanıt sayılır) TV ağda yeniden aranır, aynı TV bulunursa adres güncellenir; bulunmazsa "TV bu adreste yanıt vermiyor".
public enum TVReach {
    /// TV'nin açıkken her zaman dinlediği (ya da reddettiği) kapılar. Geliştirici modu kapalıyken de en az biri yanıt verir.
    public static func ports(for brand: TVBrand) -> [UInt16] {
        switch brand {
        case .lg: [3000, 3001, 9922, 9991, 1990]
        case .samsung: [8001, 8002, 26101, 9197]
        case .androidTV: [5555, 6466, 6467, 8008, 8009]
        }
    }

    /// Günlüğe ve ekrana giden metin (Türkçe günlük satırı; ekran metni katalogdan çevrilir).
    public static let notRespondingLine = "TV bu adreste yanıt vermiyor (açık ve aynı ağda mı?)"

    public static func movedLine(from old: String, to new: String) -> String { "TV'nin adresi değişmiş: \(old) → \(new)" }

    // TV adımındaki arama ve eşleşme tvinstall.log'a yazılır (#1725: LG webOS 3.5'te "TV'yi yeniden ekliyorum, TV tepki
    // vermiyor"; eşleşme hiç günlüğe yazılmadığı için TV'nin bulunup bulunmadığı, izin sorusunun gidip gitmediği görünmüyordu).
    // Windows TvReach ile aynı satırlar.

    /// TV adımındaki arama sonucu: "TV araması: 2 TV (LG 192.168.0.4, Samsung 192.168.0.7)".
    public static func searchLine(_ found: [LGTV]) -> String {
        found.isEmpty
            ? "TV araması: ağda TV bulunamadı (TV açık ve aynı ağda mı?)"
            : "TV araması: \(found.count) TV (\(found.map { "\(brandLabel($0.brand)) \($0.host)" }.joined(separator: ", ")))"
    }

    public static func pairStartLine(_ tv: LGTV) -> String {
        switch tv.brand {
        case .lg: "--- TV eşleştirme: LG \(tv.host) (TV ekranında izin sorusu bekleniyor, en çok 60 sn)"
        case .samsung: "--- TV eşleştirme: Samsung \(tv.host) (TV ekranında izin kutusu bekleniyor, en çok 60 sn)"
        case .androidTV: "--- TV eşleştirme: Android TV \(tv.host)"
        }
    }

    public static func pairDoneLine(_ tv: LGTV, launched: Bool) -> String {
        "TV eşleşti: \(brandLabel(tv.brand)) \(tv.host); " + (launched ? "TV uygulaması açıldı" : "TV uygulaması açılamadı (TV'de kurulu değil)")
    }

    /// Eşleşme olmadı. LG'de SSAP nedeni (bağlanılamadı, zaman aşımı) anlaşılır yazılır; TV'nin hata metni aynen.
    public static func pairFailedLine(_ tv: LGTV, error: Error) -> String {
        "TV eşleşmedi: \(brandLabel(tv.brand)) \(tv.host): \(pairFailureReason(brand: tv.brand, reason: ssapReason(error)))"
    }

    /// SSAP bağlanmadığında her adresin nedeni (`SSAPClient.connectFailures`); boşsa nil.
    public static func connectFailuresLine(_ failures: [String]) -> String? {
        failures.isEmpty ? nil : "SSAP bağlantısı olmadı: \(failures.joined(separator: "; "))"
    }

    /// SSAP hatasının Windows SsapException.Reason ile aynı adı ("cannot connect", "timeout", TV'nin metni).
    static func ssapReason(_ error: Error) -> String {
        switch error {
        case SSAPClient.SSAPError.cannotConnect: "cannot connect"
        case SSAPClient.SSAPError.rejected(let reason): reason
        case SSAPClient.SSAPError.badResponse: "bad response"
        default: String(describing: error)
        }
    }

    public static func pairFailureReason(brand: TVBrand, reason: String) -> String {
        guard brand == .lg else { return reason }
        switch reason {
        case "cannot connect":
            return "TV'nin kumanda kapıları (3001/3000) bağlantı kabul etmedi; TV'de LG Connect Apps (Ayarlar › Ağ) kapalı ya da adres yanlış"
        case "timeout": return "TV'deki izin sorusu 60 sn içinde onaylanmadı (soru TV ekranında çıkar)"
        case "closed": return "TV bağlantıyı kapattı (izin reddedilmiş olabilir)"
        default: return reason
        }
    }

    private static func brandLabel(_ brand: TVBrand) -> String {
        switch brand {
        case .lg: "LG"
        case .samsung: "Samsung"
        case .androidTV: "Android TV"
        }
    }

    /// Kayıtlı TV'nin yeri.
    public enum Location: Equatable, Sendable {
        /// Kayıtlı adreste bir şey yanıt veriyor (kapı açık ya da bağlantıyı reddediyor).
        case here
        /// Kayıtlı adres sessiz; aynı TV ağda yeni adreste bulundu.
        case moved(LGTV)
        /// Kayıtlı adres sessiz ve TV ağda bulunamadı.
        case silent
    }

    /// Kayıtlı adres yanıt vermiyorsa TV'yi ağda arar. Adresi olmayan kayıtta bir şey yapılmaz (`here`).
    public static func locate(_ saved: LGTV, responds: (String) async -> Bool, search: () async -> [LGTV]) async -> Location {
        guard !saved.host.isEmpty, !(await responds(saved.host)) else { return .here }
        guard let moved = relocated(saved, among: await search()) else { return .silent }
        return .moved(moved)
    }

    /// Bulunanlar içinde kayıtlı TV'nin yeni adresi: aynı marka ve aynı ad tekse o, değilse markada tek TV varsa o. Emin
    /// olunamazsa (birden çok tanınmayan TV) nil; başka odadaki TV'ye geçilmez.
    public static func relocated(_ saved: LGTV, among found: [LGTV]) -> LGTV? {
        TVLocator.moved(saved, among: found)
    }

    /// Adreste TV yanıt veriyor mu: kapılardan biri bağlantıyı kabul eder ya da hemen reddederse evet. Hepsi zaman aşımına
    /// uğrarsa ya da adrese yol yoksa hayır.
    public static func responds(host: String, brand: TVBrand, timeout: Duration = .milliseconds(1500)) async -> Bool {
        guard !host.isEmpty else { return false }
        return await withTaskGroup(of: Bool.self) { group in
            for port in ports(for: brand) { group.addTask { await answers(host: host, port: port, timeout: timeout) } }
            for await answered in group where answered {
                group.cancelAll()
                return true
            }
            return false
        }
    }

    /// Kapı bağlantıyı kabul etti ya da reddetti mi (ikisi de adreste bir cihaz olduğunu gösterir).
    static func answers(host: String, port: UInt16, timeout: Duration) async -> Bool {
        guard let endpointPort = NWEndpoint.Port(rawValue: port) else { return false }
        return await withCheckedContinuation { continuation in
            let connection = NWConnection(host: NWEndpoint.Host(host), port: endpointPort, using: .tcp)
            let once = Once { result in
                connection.cancel()
                continuation.resume(returning: result)
            }
            connection.stateUpdateHandler = { state in
                switch state {
                case .ready: once.fire(true)
                case .waiting(let error), .failed(let error): once.fire(isRefusal(error))
                default: break
                }
            }
            connection.start(queue: .global(qos: .utility))
            Task {
                try? await Task.sleep(for: timeout)
                once.fire(false)
            }
        }
    }

    /// "Bağlantı reddedildi" ya da sıfırlandı: adreste cihaz var. Zaman aşımı, yol yok, cihaz yok: sessiz.
    static func isRefusal(_ error: NWError) -> Bool {
        if case .posix(let code) = error { return code == .ECONNREFUSED || code == .ECONNRESET }
        return false
    }
}
