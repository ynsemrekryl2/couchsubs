// SPDX-License-Identifier: AGPL-3.0-only

import CoreGraphics
import Foundation

/// GTA 6 telefonunun otomatik okumasında önceden günlüğe hiçbir şey yazmayan yollar (#1251): telefon açıldı/kapandı, telefon
/// oynadığı için açılmadı, tur telefon karede yerinde olmadığı ya da bulunamadığı için atlandı, eğik ekranın düzeltilmiş
/// okuması boş geldi. Satırlar `DropLog` ile sınırlıdır (aynı satır 60 sn'de bir, dakikada en çok 20). Windows
/// (PhoneTrace.cs) ve Android (PhoneTrace.kt) aynı metinler.
public enum PhoneTrace {
    public static let component = "PhoneTrace"
    public static let opened = "telefon açıldı"
    public static let closed = "telefon kapandı"
    /// Telefon kapandı: kaç ms görülmedi, kaç örnekte bulunamadı (#1334: çevirinin kalkma gecikmesi günlükte görünsün).
    public static func closed(afterMs ms: Int, misses: Int) -> String { "\(closed) (\(ms) ms görülmedi, \(misses) ıska)" }
    public static let missing = "PhoneMissing: telefon bu karede bulunamadı, tur atlandı"
    public static let emptyFlat = "eğik ekran düzeltilmiş okuması boş"

    /// Açık telefon sıkı aramada ve gevşek doğrulamada bulunamadı, son yerindeki iziyle tutuldu (`PhonePrint`; benzerlik %).
    public static func held(_ similarity: Double) -> String {
        "telefon aramada görünmedi, son yerinde iziyle tutuluyor (benzerlik %\(percent(similarity)))"
    }

    /// Telefon kapandı: son yerdeki iz de tutmadı (en iyi benzerlik %).
    public static func printLost(_ similarity: Double) -> String {
        "telefonun izi son yerinde tutmadı (benzerlik %\(percent(similarity)))"
    }

    /// Açık telefon aramada ve izde bulunamadı, karanlık sahnede son yerindeki ekran ışığıyla tutuldu (`PhoneGlow`; ekranın
    /// ve çevresinin ortanca tonu, 0–255). Bu sırada telefonun alanında başka yollar bastırılır (`PhoneShield`).
    public static func glowHeld(screen: Double, ring: Double) -> String {
        "telefon karanlıkta aramada görünmedi, ekranının ışığıyla tutuluyor (ekran \(tone(screen))/255, çevresi \(tone(ring))/255)"
    }

    /// Telefon kapandı: son yerde ekran ışığı da tutmadı ya da ışıkla tutma süresi (`PhoneGlow.holdMs`) doldu.
    public static func glowLost(screen: Double, ring: Double) -> String {
        "telefonun ekran ışığı son yerinde tutmadı (ekran \(tone(screen))/255, çevresi \(tone(ring))/255)"
    }

    /// Telefon kapandı: ekran ışığıyla tutma süresi (`PhoneGlow.holdMs`, son gerçek gözlemden) doldu.
    public static let glowExpired = "telefonun ekran ışığıyla tutma süresi doldu (\(PhoneGlow.holdMs) ms)"

    private static func tone(_ value: Double) -> Int { Int(value.rounded(.toNearestOrAwayFromZero)) }

    /// Telefon bulundu ama önceki örnekten çok oynadı; iki uyumlu gözlem olmadığı için açılmadı.
    public static func moving(_ share: Double) -> String { "telefon oynuyor, açılmadı (%\(percent(share)) oynama)" }

    /// Okunacak karede telefon izlenen yerden çok uzakta: tur atlandı.
    public static func displaced(_ share: Double) -> String { "telefon karede yerinde değil, tur atlandı (%\(percent(share)) oynama)" }

    /// Sıkı aramanın ıska ölçütü (`GamePhoneGeometry.Step`) günlükte (Windows ve Android ile aynı metinler).
    static func reason(_ step: GamePhoneGeometry.Step) -> String {
        switch step {
        case .noPicture: return "16:9 görüntü yok"
        case .noTopSlot: return "hoparlör yarığı yok"
        case .topCrowded: return "üst şeritte çok aday"
        case .noCamera: return "ön kamera yok"
        case .noBottomSlot: return "alt çentik yok"
        case .bottomCrowded: return "alt şeritte çok aday"
        case .shape: return "boy/oran tutmadı"
        case .rim: return "kasa kenarı düz değil"
        case .sides: return "yan kenarlar zayıf"
        case .implausible: return "kutu akla yatkın değil"
        case .found: return "bulundu"
        }
    }

    /// Telefon açık değilken ilk açılış ıskalandı (#1251): `samples` aramada en ileri geçilen ölçüt, en sık ıska, en iyi
    /// adayın zayıf yanı (yan eşiğine oranla; aday yoksa yazılmaz), tek görülüp doğrulanmayan gözlemler ve üst şeridin
    /// ortalama parlaklığı (`level`, 0–255; -1: ölçülmedi). Karanlık sahnede (`GamePhoneGeometry.darkLevel`) en ileri
    /// ölçüte ulaşan aramanın kazancı da yazılır (`gain`, 256 = ×1,0; `GamePhoneGeometry.equalized`: ton eşitleme).
    public static func missedFirst(samples: Int, furthest: String, common: String, commonCount: Int, side: Int,
                                   unconfirmed: Int, strict: Int, level: Int = -1, gain: Int = 256) -> String {
        let candidate = side >= 0 ? ", en iyi aday yan gücü \(side)/\(GamePhoneGeometry.sideThreshold)" : ""
        var light = ""
        if level >= 0 {
            light = ", parlaklık \(level)/255"
            if level < GamePhoneGeometry.darkLevel {
                light += gain == GamePhoneGeometry.equalized ? " (karanlık, ton eşitleme)" : " (karanlık, kazanç ×\(times(gain)))"
            }
        }
        return "telefon ilk aramada bulunamadı (\(samples) arama): en ileri ölçüt \(furthest), en sık \(common) (\(commonCount))"
            + "\(candidate), doğrulanmayan gözlem \(unconfirmed) (\(strict) sıkı)\(light)"
    }

    /// Kazanç (256 = 1) bir ondalıkla, virgülle ("2,5").
    static func times(_ gain: Int) -> String {
        let tenths = (gain * 10 + 128) / 256
        return "\(tenths / 10),\(tenths % 10)"
    }

    /// Oranın yüzdesi (tam sayı).
    public static func percent(_ share: Double) -> Int { Int((share * 100).rounded(.toNearestOrAwayFromZero)) }

    /// İki bölgenin en çok oynayan kenarı (kareye oranla).
    public static func shift(_ a: CropRegion, _ b: CropRegion) -> Double {
        max(abs(a.top - b.top), abs(a.bottom - b.bottom), abs(a.left - b.left), abs(a.right - b.right))
    }
}

/// İlk açılışın ıskalanma nedenleri (#1251; `GamePhoneTracker`). Telefon açık değilken her aramanın ıska ölçütü `windowMs`
/// boyunca toplanır; pencerede telefona benzer bir şey varsa (kameralı hoparlör yarığı bulundu ya da daha ileri, şerit
/// kalabalık, tek görülüp doğrulanmayan gözlem) pencere sonunda tek satır yazılır (`PhoneTrace.missedFirst`). Karanlık
/// sahnede (pencerenin ortalama parlaklığı `GamePhoneGeometry.darkLevel`'dan az) hoparlör yarığı bulunan pencere de yazılır:
/// karanlıkta telefon kameranın ya da alt çentiğin önünde kalıyordu ve satır hiç yazılmıyordu (X, beta.104: "karanlıksa
/// olmuyor"). Telefonsuz oyunda aramaların hemen hepsi "hoparlör yarığı yok"ta kalır, satır yazılmaz. Windows (PhoneMissLog,
/// PhoneTrace.cs) ve Android (PhoneTrace.kt) ile aynı.
final class PhoneMissLog {
    /// Özet penceresi (ms): en çok bu aralıkla bir satır.
    static let windowMs = 20_000
    private var windowStart: Int?
    private var samples = 0, unconfirmed = 0, unconfirmedStrict = 0, side = -1
    private var furthest = GamePhoneGeometry.Step.noPicture
    private var counts: [GamePhoneGeometry.Step: Int] = [:]
    /// Ölçülen parlaklıkların toplamı ve sayısı; en ileri ölçüte ulaşan aramanın kazancı.
    private var levelSum = 0, levels = 0, gain = 256

    /// Doğrulanmayı bekleyen gözlem süresi dolup ya da başka yerde gözlem gelip bırakıldı.
    func unconfirmed(strict: Bool) {
        unconfirmed += 1
        if strict { unconfirmedStrict += 1 }
    }

    func note(_ probe: GamePhoneGeometry.Probe, now: Int, log: (String) -> Void) {
        let start: Int
        if let windowStart, now >= windowStart { start = windowStart } else {
            windowStart = now
            start = now
        }
        samples += 1
        counts[probe.step, default: 0] += 1
        if probe.step > furthest { gain = probe.gain }
        furthest = max(furthest, probe.step)
        side = max(side, probe.side)
        if probe.level >= 0 {
            levelSum += probe.level
            levels += 1
        }
        guard now - start >= Self.windowMs else { return }
        if suspicious, let common = counts.sorted(by: { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }).first {
            log(PhoneTrace.missedFirst(samples: samples, furthest: PhoneTrace.reason(furthest), common: PhoneTrace.reason(common.key),
                                       commonCount: common.value, side: side, unconfirmed: unconfirmed, strict: unconfirmedStrict,
                                       level: level, gain: gain))
        }
        begin(now)
    }

    /// Pencerenin ortalama parlaklığı (0–255); ölçülmediyse -1.
    private var level: Int { levels > 0 ? levelSum / levels : -1 }

    /// Pencerede telefona benzer bir şey görüldü mü; karanlık sahnede hoparlör yarığı yeter.
    private var suspicious: Bool {
        furthest >= .noBottomSlot || unconfirmed > 0 || counts[.topCrowded] != nil || counts[.bottomCrowded] != nil
            || (level >= 0 && level < GamePhoneGeometry.darkLevel && furthest >= .noCamera)
    }

    /// Telefon açıldı ya da izleyici sıfırlandı: pencere baştan.
    func reset() { begin(nil) }

    private func begin(_ now: Int?) {
        windowStart = now
        samples = 0
        unconfirmed = 0
        unconfirmedStrict = 0
        side = -1
        furthest = .noPicture
        counts = [:]
        levelSum = 0
        levels = 0
        gain = 256
    }
}

/// Okunan telefon satırlarının günlük özeti (X, 26 Kas, beta.104: en üstteki uzun mesaj çevrilmiyor, cevap seçenekleri
/// karışık görünüyordu; hangi satırın okunup hangi rolle panele girdiği günlükte yoktu). Her grubun türü (header, bubble,
/// option, note, list, card) ve ilk sözcükleri (`PhoneChat.rowSummary`); özet değişince yazılır, en çok `intervalMs`'de bir,
/// aynı özet yinelenmez. Windows (PhoneRowsLog, PhoneTrace.cs) ve Android (PhoneRowsLog, PhoneTrace.kt) aynı.
final class PhoneRowsLog {
    static let intervalMs = 5_000
    /// Özetin en uzun hâli (karakter).
    static let maxLength = 400
    private var last: String?
    private var at: Int?

    /// En alttaki grubun ve altında gruba girmeyen satırların günlüğe yazılan en çok karakteri.
    static let bottomExcerpt = 160, belowExcerpt = 40
    /// Altında gruba girmeyen satırlardan en çok bu kadarı yazılır.
    static let belowLines = 3
    /// En alttaki grubun alt kenarına bu kadar (düz ekrana oranla) binen satır da "altında" sayılır.
    static let belowSlack = 0.005

    /// Yazılacak satır; okuma boşsa, özet aynıysa ya da son satırdan bu yana `intervalMs` geçmediyse nil. `lines`: okumanın
    /// satırları (telefonun düz ekranındaki yerleriyle); en alttaki grubun altında okunup gruba girmeyen satırlar için
    /// (`bottomRead`).
    func line(_ groups: [ScreenTranslation.Group], now: Int, lines: [TextLine]? = nil) -> String? {
        guard !groups.isEmpty else { return nil }
        let summary = PhoneChat.rowSummary(groups)
        let bottom = Self.bottomRead(groups, lines: lines)
        guard summary + bottom != last else { return nil }
        if let at, now >= at, now - at < Self.intervalMs { return nil }
        last = summary + bottom
        at = now
        let shown = summary.count > Self.maxLength ? String(summary.prefix(Self.maxLength)) + "…" : summary
        return "telefon satırları: \(shown)\(bottom)"
    }

    /// En alttaki grubun tam metni, türü ve düz ekrandaki alt kenarı; telefon ekranının alt kenarına değiyorsa (kesik
    /// olabilir) belirtilir. Altında okunup hiçbir gruba girmeyen satırlar (süzgeçte atılan, kesik ya da ekranın dışında kalan)
    /// ilk `belowLines` tanesiyle (X @ErgencMehdi, CS-Q4QVHN: "en alttaki mesajı çevirmiyor"; özette yalnız ilk dört sözcük
    /// vardı). Windows ve Android aynı metin.
    static func bottomRead(_ groups: [ScreenTranslation.Group], lines: [TextLine]?) -> String {
        var last: ScreenTranslation.Group?
        for group in groups {
            guard let phone = group.phone else { continue }
            if let previous = last?.phone, phone.spot.bottom < previous.spot.bottom { continue }
            last = group
        }
        guard let last, let placed = last.phone else { return "" }
        let spot = placed.spot
        var text = " || en alttaki: \(PhoneChat.rowKind(placed.role)) "
            + PhoneCardLog.excerpt(last.paragraphs.joined(separator: " "), limit: bottomExcerpt)
            + " (alt " + String(format: "%.2f", locale: Locale(identifier: "en_US_POSIX"), spot.bottom)
        if spot.bottom >= 1 - PhoneChat.edgeCut { text += ", telefon ekranının alt kenarında" }
        text += ")"
        let grouped = groups.flatMap(\.paragraphs)
        let below = (lines ?? []).filter { line in
            guard let box = line.phoneBox, box.top >= spot.bottom - belowSlack else { return false }
            let trimmed = line.text.trimmingCharacters(in: .whitespaces)
            return line.text.filter(\.isLetter).count >= 2 && !grouped.contains { $0.contains(trimmed) }
        }
        if !below.isEmpty {
            text += "; altında gruba girmeyen \(below.count) satır: " + below.prefix(belowLines).map { line in
                PhoneCardLog.excerpt(line.text, limit: belowExcerpt)
                    + ((line.phoneBox?.bottom ?? 0) > 1 + PhoneChat.edgeCut ? " ekranın dışında" : "")
            }.joined(separator: " / ")
        }
        return text
    }
}

/// TV'ye giden telefon düzeninin günlük özeti ve liste kartı bölünmeleri (#1654, CS-X8XTQS: TV'de liste kartlarında bozuk
/// resim simgesi; günlükte kart düzeni, rolleri ve avatarın gidip gitmediği yoktu). Düzen satırı: görünüm, öğe sayısı, rol
/// sayıları, liste kartı sayısı ve avatarın gönderilip (`ButtonIcons.isPngDataURI`) atlandığı; özet değişince, en çok
/// `layoutIntervalMs`'de bir. Bölünme satırı: kişi adı, araya giren satırın rolü ve ilk `excerptLength` karakteri (oyun
/// metni); aynı bölünme `splitRepeatMs`'de bir. Windows (PhoneCardLog, PhoneTrace.cs) ve Android (PhoneCardLog,
/// PhoneTrace.kt) aynı metin.
final class PhoneCardLog: @unchecked Sendable {
    static let layoutIntervalMs = 5_000
    static let splitRepeatMs = 60_000
    /// Araya giren satırın günlüğe yazılan en çok karakteri.
    static let excerptLength = 20
    private static let memory = 64
    private let lock = NSLock()
    private var last: String?
    private var at: Int?
    private var splitsSeen: [String: Int] = [:]

    private var partialSeen = false
    /// En alttaki öğenin günlüğe yazılan en çok karakteri.
    static let bottomExcerpt = 160

    /// Düzen satırı; özet aynıysa ya da son satırdan bu yana `layoutIntervalMs` geçmediyse nil. `pending`: okunan ama çevirisi
    /// henüz gelmediği için bu gönderide olmayan balon sayısı (kısmi gönderi). Kısmi gönderiden sonraki ilk tam gönderi
    /// aralığa ve yinelenme kuralına bakılmadan yazılır ("kısmi gönderiden sonra"): önceden son düzen 5 sn sınırına takılıyor,
    /// alttaki balonun sonunda çizilip çizilmediği günlükte görünmüyordu (X @ErgencMehdi, CS-Q4QVHN). Satır en alttaki öğenin
    /// rolünü ve özgün metnini de verir (`bottomShown`). Windows ve Android ile aynı.
    func layout(_ shown: [ScreenTranslation.Item], panel: Bool, now: Int, pending: Int = 0) -> String? {
        lock.withLock { () -> String? in
            let after = pending == 0 && partialSeen
            if pending > 0 { partialSeen = true }
            let line = Self.layoutText(shown, panel: panel, pending: pending, afterPartial: after)
            if !after {
                guard line != last else { return nil }
                if let at, now >= at, now - at < Self.layoutIntervalMs { return nil }
            }
            partialSeen = pending > 0
            last = line
            at = now
            return line
        }
    }

    /// Düzen satırının tamamı: `layoutLine`, en alttaki öğe, kısmi gönderide bekleyen balon sayısı; görünümün yanında "kısmi"
    /// ya da "kısmi gönderiden sonra" (Android'in seyreltmesi satırın başına baktığı için orada).
    static func layoutText(_ shown: [ScreenTranslation.Item], panel: Bool, pending: Int, afterPartial: Bool) -> String {
        var line = layoutLine(shown, panel: panel)
        let view = panel ? "Yanda Panel" : "Balonların Üstünde"
        let tag: String? = pending > 0 ? "kısmi" : afterPartial ? "kısmi gönderiden sonra" : nil
        if let tag { line = line.replacingOccurrences(of: "(\(view))", with: "(\(view), \(tag))") }
        line += bottomShown(shown)
        if pending > 0 { line += "; çevirisi bekleyen \(pending) balon" }
        return line
    }

    /// Gönderilen düzende telefonda en altta duran sohbet öğesi (balon, seçenek, not): rolü ve özgün metni.
    static func bottomShown(_ shown: [ScreenTranslation.Item]) -> String {
        var last: ScreenTranslation.Item?
        for item in shown where !ScreenPhoneCard.isBackdrop(item) {
            guard let phone = item.phone, phone.role.isBubble || phone.role == .note else { continue }
            if let previous = last?.phone, phone.spot.bottom < previous.spot.bottom { continue }
            last = item
        }
        guard let last, let role = last.phone?.role else { return "" }
        return "; en alttaki: \(role.rawValue) \(excerpt(last.source, limit: bottomExcerpt))"
    }

    /// Yazılacak bölünme satırları (aynı bölünme `splitRepeatMs` içinde yinelenmez).
    func splits(_ splits: [ScreenPhoneCard.Split], now: Int) -> [String] {
        guard !splits.isEmpty else { return [] }
        return lock.withLock { () -> [String] in
            var lines: [String] = []
            for split in splits {
                let line = Self.splitLine(split)
                if let seen = splitsSeen[line], now >= seen, now - seen < Self.splitRepeatMs { continue }
                splitsSeen[line] = now
                lines.append(line)
            }
            if splitsSeen.count > Self.memory { splitsSeen = splitsSeen.filter { now - $0.value < Self.splitRepeatMs } }
            if splitsSeen.count > Self.memory { splitsSeen.removeAll() }
            return lines
        }
    }

    /// Oyun metninin ilk `limit` karakteri, tırnaklı (satır sonları " / ").
    static func excerpt(_ text: String, limit: Int = excerptLength) -> String {
        let flat = text.components(separatedBy: .newlines).map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty }.joined(separator: " / ")
        guard flat.count > limit else { return "\"\(flat)\"" }
        var head = String(flat.prefix(limit))
        while head.last?.isWhitespace == true { head.removeLast() }
        return "\"\(head)…\""
    }

    static func splitLine(_ split: ScreenPhoneCard.Split) -> String {
        let between = split.next.map { "araya giren: \($0.rawValue) \(excerpt(split.nextText ?? ""))" }
            ?? "araya giren yok: liste sonu"
        return "telefon liste kartı bölündü: \(excerpt(split.contact)) adının ardından önizleme gelmedi (\(between)), ayrı kart"
    }

    /// Gönderilen düzenin özeti (kartın zemini sayılmaz).
    static func layoutLine(_ shown: [ScreenTranslation.Item], panel: Bool) -> String {
        let items = shown.filter { !ScreenPhoneCard.isBackdrop($0) }
        let view = panel ? "Yanda Panel" : "Balonların Üstünde"
        guard !items.isEmpty else { return "telefon düzeni (\(view)): boş, telefonun kutusu kaldırıldı" }
        var order: [String] = []
        var roles: [String: Int] = [:]
        for item in items {
            let role = item.phone?.role.rawValue ?? "diğer"
            if roles[role] == nil { order.append(role) }
            roles[role, default: 0] += 1
        }
        let rows = items.compactMap(\.listRow)
        var text = "telefon düzeni (\(view)): \(items.count) öğe ["
            + order.map { "\($0) \(roles[$0] ?? 0)" }.joined(separator: ", ") + "]; "
        if rows.isEmpty {
            text += "liste kartı yok"
        } else {
            let sent = rows.filter { ButtonIcons.isPngDataURI($0.avatar) }.count
            let missing = rows.filter { $0.avatar == nil }.count
            text += "liste kartı \(rows.count): avatar \(sent) gönderildi, \(rows.count - sent - missing) atlandı (eksik PNG), \(missing) yok"
        }
        return text
    }
}

/// Telefon aramasının durumu, GTA 6 oynanırken `windowMs`'de bir tek satır (beta-105, X: "telefon komple çalışmıyor";
/// #1385'in beta-104 günlüğünde telefon hiç bulunamayınca tek satır yoktu: `PhoneMissLog` yalnız telefona benzer bir şey
/// görüldüğünde yazar). Satır telefonun açık mı kapalı mı olduğunu, pencerede kaç arama yapılıp kaçında bulunduğunu, en sık
/// ve en ileri ıska ölçütünü, üst şeridin ortalama parlaklığını, karenin ortanca parlaklığını, boyunu ve kare biçimini
/// (Mac/iPhone: renk uzayı; Android: çözücü biçimi ve ham Y aralığı) verir. Windows (PhoneSearchStatus, PhoneTrace.cs) ve
/// Android (PhoneSearchStatus, PhoneTrace.kt) aynı metin; ortak deneme Fixtures/phone-search-status.json.
final class PhoneSearchStatus {
    static let windowMs = 30_000
    static let columns = 64, rows = 36
    private var windowStart: Int?
    private var searches = 0, found = 0
    private var furthest: GamePhoneGeometry.Step?
    private var counts: [GamePhoneGeometry.Step: Int] = [:]
    private var levelSum = 0, levels = 0

    /// Bir arama: sıkı aramanın sonucu (`probe`; yoksa nil), telefon bu aramada bulundu mu (`seen`). Satır zamanı geldiyse true.
    func note(_ probe: GamePhoneGeometry.Probe?, seen: Bool, now: Int) -> Bool {
        let start: Int
        if let windowStart, now >= windowStart { start = windowStart } else {
            windowStart = now
            start = now
        }
        searches += 1
        if seen { found += 1 }
        if let probe {
            counts[probe.step, default: 0] += 1
            if furthest.map({ probe.step > $0 }) ?? true { furthest = probe.step }
            if probe.level >= 0 {
                levelSum += probe.level
                levels += 1
            }
        }
        return now - start >= Self.windowMs
    }

    /// Pencerenin satırı; pencere baştan başlar. `median`: karenin ortanca parlaklığı (0–255), `frame`: kare biçimi.
    func line(open: Bool, width: Int, height: Int, median: Int, frame: String?) -> String {
        let common = counts.sorted(by: { $0.value != $1.value ? $0.value > $1.value : $0.key < $1.key }).first
        let level = levels > 0 ? levelSum / levels : -1
        var text = "telefon arama durumu (\(Self.windowMs / 1000) sn): telefon \(open ? "açık" : "kapalı"), "
            + "\(searches) arama, \(found) bulundu, "
            + (common.map { "en sık ölçüt \(PhoneTrace.reason($0.key)) (\($0.value))" } ?? "en sık ölçüt yok")
            + ", en ileri ölçüt " + (furthest.map { PhoneTrace.reason($0) } ?? "yok")
            + ", üst şerit parlaklığı " + (level >= 0 ? "\(level)/255" : "ölçülmedi")
        if level >= 0, level < GamePhoneGeometry.darkLevel { text += " (karanlık)" }
        text += ", ortanca parlaklık \(median)/255, kare \(width)x\(height)"
        if let frame, !frame.isEmpty { text += ", " + frame }
        reset()
        return text
    }

    func reset() {
        windowStart = nil
        searches = 0
        found = 0
        furthest = nil
        counts = [:]
        levelSum = 0
        levels = 0
    }

    /// Kare biçimi: Xbox oturumunda önce kaynak karenin düzeni (boyut, düzlem adımları, aralık; #1385), sonra CGImage'ın
    /// renk uzayı.
    static func frame(_ image: CGImage) -> String {
        let color = FrameColor.describe(image)
        return XboxFrameFormat.current.map { "\($0), \(color)" } ?? color
    }

    /// Tonların (0–255) ortancası; boşsa 0.
    static func median(_ tones: [Int]) -> Int {
        guard !tones.isEmpty else { return 0 }
        return tones.sorted()[(tones.count - 1) / 2]
    }

    /// Karenin ortanca parlaklığı (0–255): `columns`×`rows` noktaya küçültülmüş karede 77·R + 150·G + 29·B.
    static func median(_ image: CGImage) -> Int {
        guard let small = GamePhonePixels(image, width: columns, height: rows) else { return 0 }
        var tones = [Int]()
        tones.reserveCapacity(columns * rows)
        for p in stride(from: 0, to: small.bytes.count - 3, by: 4) {
            tones.append((77 * Int(small.bytes[p]) + 150 * Int(small.bytes[p + 1]) + 29 * Int(small.bytes[p + 2])) >> 8)
        }
        return median(tones)
    }
}
