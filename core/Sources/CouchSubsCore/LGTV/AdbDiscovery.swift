// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Kablosuz hata ayıklamanın bağlantı portunu ağdan bulur (#1433): Android 11+ TV, Kablosuz hata ayıklama açıkken
/// `_adb-tls-connect._tcp.local` hizmetini mDNS ile duyurur. Formda yalnız IP yazılınca port bununla doldurulur. Sorgu hem
/// mDNS grubuna hem doğrudan TV'ye (5353) bu cihazın rastgele portundan gider; RFC 6762 §6.7 gereği yanıt doğrudan bu porta
/// gelir (iPhone'da çok noktaya yayın izni olmadığından grup gönderimi düşer, doğrudan TV'ye giden sorgu yeter). Eşleme
/// penceresinin (`_adb-tls-pairing`) portu bağlantı portu sayılmaz. Windows (TvInstall AdbDiscovery) ve Android
/// (AdbDiscovery.kt) ile aynı sorgu ve okuma (ortak deneme dosyası adb-mdns.json).
public enum AdbDiscovery {
    public static let service = "_adb-tls-connect._tcp.local"
    public static let defaultTimeout: Duration = .seconds(2)

    /// PTR sorgusu (_adb-tls-connect._tcp.local, IN).
    public static func query(id: UInt16 = 0) -> [UInt8] {
        var packet: [UInt8] = [UInt8(id >> 8), UInt8(id & 0xFF), 0, 0, 0, 1, 0, 0, 0, 0, 0, 0]
        for label in service.split(separator: ".") {
            packet.append(UInt8(label.utf8.count))
            packet += Array(label.utf8)
        }
        packet += [0, 0, 12, 0, 1]
        return packet
    }

    /// Yanıttan bu TV'nin bağlantı portu: `_adb-tls-connect` hizmetinin SRV kaydı ve yanıt bu TV'den geldiyse (ya da
    /// pakette bu TV'nin A kaydı varsa) o port; yoksa nil. Bozuk paket nil döner.
    public static func connectPort(packet: [UInt8], source: String, host: String) -> Int? {
        guard packet.count >= 12 else { return nil }
        func word(_ at: Int) -> Int { Int(packet[at]) << 8 | Int(packet[at + 1]) }
        let questions = word(4)
        let records = word(6) + word(8) + word(10)
        var offset = 12
        for _ in 0..<questions {
            guard readName(packet, &offset) != nil else { return nil }
            offset += 4
        }
        var port: Int?
        var fromTV = source == host
        for _ in 0..<records {
            guard let name = readName(packet, &offset), offset + 10 <= packet.count else { return nil }
            let type = word(offset)
            let length = word(offset + 8)
            offset += 10
            guard offset + length <= packet.count else { return nil }
            if type == 33, length >= 6, name.lowercased().hasSuffix("." + service.lowercased()) {
                if port == nil { port = word(offset + 4) }
            } else if type == 1, length == 4,
                      "\(packet[offset]).\(packet[offset + 1]).\(packet[offset + 2]).\(packet[offset + 3])" == host {
                fromTV = true
            }
            offset += length
        }
        guard fromTV, let port, port > 0 else { return nil }
        return port
    }

    private static func readName(_ packet: [UInt8], _ offset: inout Int) -> String? {
        var labels: [String] = []
        var position = offset
        var jumped = false
        for _ in 0..<64 {
            guard position < packet.count else { return nil }
            let length = Int(packet[position])
            if length == 0 {
                if !jumped { offset = position + 1 }
                return labels.joined(separator: ".")
            }
            if length & 0xC0 == 0xC0 {
                guard position + 1 < packet.count else { return nil }
                if !jumped { offset = position + 2 }
                jumped = true
                position = (length & 0x3F) << 8 | Int(packet[position + 1])
                continue
            }
            guard position + 1 + length <= packet.count else { return nil }
            labels.append(String(decoding: packet[(position + 1)..<(position + 1 + length)], as: UTF8.self))
            position += 1 + length
        }
        return nil
    }

    /// TV'nin (`host`, IPv4) kablosuz hata ayıklama bağlantı portunu mDNS ile arar; bulunamazsa nil. `targets` testler
    /// içindir (sahte yanıtlayıcı: adres, port); verilmezse mDNS grubu ve TV'nin 5353'ü.
    public static func findConnectPort(host: String, timeout: Duration = defaultTimeout,
                                       targets: [(String, UInt16)]? = nil) async -> Int? {
        await Task.detached(priority: .userInitiated) {
            findConnectPortNow(host: host, timeout: timeout, targets: targets ?? [("224.0.0.251", 5353), (host, 5353)])
        }.value
    }

    private static func findConnectPortNow(host: String, timeout: Duration, targets: [(String, UInt16)]) -> Int? {
        guard inet_addr(host) != INADDR_NONE else { return nil }
        let fd = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP)
        guard fd >= 0 else { return nil }
        defer { close(fd) }
        var wait = timeval(tv_sec: 0, tv_usec: 200_000)
        setsockopt(fd, SOL_SOCKET, SO_RCVTIMEO, &wait, socklen_t(MemoryLayout<timeval>.size))
        let packet = query()
        func send() {
            for (address, port) in targets {
                var target = sockaddr_in()
                target.sin_family = sa_family_t(AF_INET)
                target.sin_port = in_port_t(port).bigEndian
                target.sin_addr.s_addr = inet_addr(address)
                _ = packet.withUnsafeBytes { bytes in
                    withUnsafePointer(to: &target) {
                        $0.withMemoryRebound(to: sockaddr.self, capacity: 1) {
                            sendto(fd, bytes.baseAddress, bytes.count, 0, $0, socklen_t(MemoryLayout<sockaddr_in>.size))
                        }
                    }
                }
            }
        }
        let end = ContinuousClock.now + timeout
        var nextSend = ContinuousClock.now
        var buffer = [UInt8](repeating: 0, count: 9000)
        while ContinuousClock.now < end {
            // UDP kaybolabilir: yarım saniyede bir yeniden sorulur.
            if ContinuousClock.now >= nextSend {
                send()
                nextSend = ContinuousClock.now + .milliseconds(500)
            }
            var from = sockaddr_in()
            var fromLength = socklen_t(MemoryLayout<sockaddr_in>.size)
            let count = withUnsafeMutablePointer(to: &from) {
                $0.withMemoryRebound(to: sockaddr.self, capacity: 1) { recvfrom(fd, &buffer, buffer.count, 0, $0, &fromLength) }
            }
            guard count > 0 else { continue }
            let source = String(cString: inet_ntoa(from.sin_addr))
            if let port = connectPort(packet: Array(buffer[0..<count]), source: source, host: host) { return port }
        }
        return nil
    }

    /// Formda bağlantı portu yoksa ne yapılacağı (#1433).
    public enum PortResolution: Equatable, Sendable {
        /// Port belli (formdan ya da ağdan); `pairs`: kurulum eşleme koduyla başlar.
        case port(Int, pairs: Bool)
        /// Port yok, kod da yok: port istenir.
        case needPort
        /// Eşleme yapıldı ama port bulunamadı: kod bir daha gerekmez, yalnız port istenir.
        case pairedNeedPort
    }

    /// Bağlantı portu formda yoksa önce ağda aranır. Bulunamazsa ve kod yazıldıysa eşleme yine yapılır (kod tek kullanımlık;
    /// boşa gitmesin), sonra bir kez daha aranır; yine yoksa yalnız port istenir. Eşleme hatası çağırana fırlar. Windows'taki
    /// AndroidWireless.ResolvePortAsync ve Android'deki AdbMode.resolvePort ile aynı sıra.
    public static func resolvePort(port: Int, pairs: Bool, discover: () async -> Int?,
                                   pair: () async throws -> Void) async rethrows -> PortResolution {
        if port > 0 { return .port(port, pairs: pairs) }
        if let found = await discover(), found > 0 { return .port(found, pairs: pairs) }
        guard pairs else { return .needPort }
        try await pair()
        if let found = await discover(), found > 0 { return .port(found, pairs: false) }
        return .pairedNeedPort
    }

    /// Port değişince ağda (mDNS) aramanın süresi: bekçi ve kurulum bunu kısa tutar (#1757).
    public static let followTimeout: Duration = .milliseconds(1500)

    /// Kayıtlı kablosuz hata ayıklama portu bağlantıyı reddetti ya da yanıt vermedi (#1757, CS-JQE8YD / CS-DS23XU): TV yeniden
    /// başlayınca Android 11+ kablosuz hata ayıklama yeni bir rastgele port açar (41153 → 38981), bekçi eski porta gidip
    /// duruyor, TV uygulaması açılmıyordu; kullanıcı yeni portu elle yazınca düzeliyordu. Aynı TV adresinde
    /// `_adb-tls-connect` hizmeti ağda aranır; bulunan port kayıtlıdan farklı ve bağlantı kabul ediyorsa o, yoksa nil (çağıran
    /// "hata ayıklama kapalı" der; eşleşme gerekiyorsa var olan eşleme akışı sürer). Windows'taki AdbWireless.FollowPortAsync
    /// ve Android'deki AdbMode.followPort ile aynı kural.
    public static func followPort(saved: Int, reachable: (Int) async -> Bool, discover: () async -> Int?) async -> Int? {
        guard let found = await discover(), (1...65535).contains(found), found != saved else { return nil }
        return await reachable(found) ? found : nil
    }

    /// Günlük satırı (dört platformda aynı).
    public static func portChangedLine(old: Int, new: Int) -> String { "kablosuz hata ayıklama portu değişti: \(old) → \(new)" }
}
