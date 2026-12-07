// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Çeviri başlayınca TV uygulamasını kendiliğinden açma neden olmadı (bekçinin son denemesi). Ana ekranda TV uygulaması
/// bağlı değilken tek satırla söylenir. Windows (TvOpenProblem) ve Android telefondaki (TvOpenProblem) ile aynı.
///
/// Eskiden açma sessizce başarısız oluyordu: kullanıcı TV'de CouchSubs'ı kendisinin açması gerektiğini bilmiyordu ("ilk
/// başta olmadı, sonra oldu; TV'den de uygulamayı açmak lazımmış", mobil sürüm, 21 Kas).
public enum TVOpenProblem: String, Sendable, Equatable {
    /// LG/Samsung: TV yanıt vermedi (kapalı, başka ağda ya da açmayı reddetti).
    case unreachable
    /// LG/Samsung: bu cihazın TV'den aldığı izin (anahtar) yok; TV'ye yeniden bağlanılmalı.
    case notPaired
    /// Android TV: ADB portuna ulaşılamadı (TV kapalı ya da ağ üzerinden hata ayıklama kapalı).
    case debugOff
    /// Android TV: TV bu cihazın hata ayıklama iznini onaylamamış (ADB eşleşmesi yok).
    case debugNotApproved
    /// Samsung: açma komutu gitti ama TV uygulaması `TVKeeper.samsungOpenCheck` içinde bağlanmadı (TV komutu yok saydı).
    case notOpened
    /// Samsung: TV, CouchSubs'ın kurulu olduğunu doğrulamadı (listede yok ya da liste 3 sn'de gelmedi); açma komutu
    /// gönderilmedi. Kurulu olmayan uygulamaya DEEP_LINK Smart Hub'ı mağazaya yollar, TV "Samsung sunucusuna
    /// bağlanılamıyor (AS400)" der (Samsung 7 Series 2018, 21 Kas).
    case notInstalled

    /// Bekçinin bildirdiği sorun, ekranda gösterilecek olana çevrilir: LG/Samsung'da kayıtlı anahtar yokken yanıt vermeyen
    /// TV "izin yok" sayılır (TV'nin izin sorusu yanıtlanmamış).
    public static func shown(_ reported: TVOpenProblem?, brand: TVBrand, hasKey: Bool) -> TVOpenProblem? {
        guard let reported else { return nil }
        if reported == .unreachable, brand != .androidTV, !hasKey { return .notPaired }
        return reported
    }
}

/// TV uygulaması bağlı değilken ana ekranda görünen yönlendirme metinleri (İngilizce anahtar; Localizable.xcstrings TR/EN,
/// Windows da aynı anahtarları okur, Android strings.xml'de aynı metinler).
public enum TVOpenText {
    /// TV markasına göre tek cümle: CouchSubs TV'de nerede bulunur.
    public static func openOnTV(_ brand: TVBrand) -> String {
        brand == .androidTV
            ? "If CouchSubs didn't open on the TV by itself, open it on the TV: on Android TV it's under Apps."
            : "If CouchSubs didn't open on the TV by itself, open it on the TV: it's in the TV's app list."
    }

    /// Otomatik açmanın neden olmadığı (bilinmiyorsa nil).
    public static func reason(_ problem: TVOpenProblem?) -> String? {
        switch problem {
        case nil: nil
        case .unreachable: "Couldn't open it automatically: the TV didn't answer. Is the TV on and on the same Wi-Fi as this device?"
        case .notPaired: "Couldn't open it automatically: this device has no permission from the TV yet. Connect the TV again and allow it on the TV."
        case .debugOff: "Couldn't open it automatically: the TV can't be reached for debugging. Is the TV on, with network debugging on in Developer options?"
        case .debugNotApproved: "Couldn't open it automatically: the TV hasn't allowed debugging from this device. Reinstall the TV app and allow it on the TV."
        case .notOpened: "Couldn't open it automatically: the TV got the open command but didn't open CouchSubs. Open it on the TV with the remote."
        case .notInstalled: notInstalledReason
        }
    }

    public static let notInstalledReason = "Couldn't open it automatically: the TV didn't confirm that the CouchSubs TV app is installed, so no open command was sent. Install the TV app, then try again. If the TV shows “Unable to connect to Samsung server” (AS400), the TV can't reach Samsung's servers: check its internet connection and unplug it for 30 seconds."

    /// Samsung kurulumu başarısız olunca: TV'nin kendi "Samsung sunucusuna bağlanılamıyor (AS400)" uyarısı ne demek.
    public static let samsungServerHint = "If the TV shows “Unable to connect to Samsung server” (AS400): this warning comes from the TV itself; the TV can't reach Samsung's servers. Check the TV's internet connection, unplug the TV and plug it back in after 30 seconds. To install CouchSubs, enter this device's address as Host PC IP."

    public static let tryButton = "Try opening automatically"

    /// Kurulum sihirbazının son adımı (TV seçildiyse).
    public static let wizardNote = "Every time you start translating, CouchSubs tries to open the TV app by itself. If it doesn't open, open CouchSubs on the TV."

    /// Samsung: TV uygulaması kendiliğinden açılmadı ve TV'deki Host PC IP bu cihazın şimdiki adresi değil (bkz.
    /// `SamsungHostPcDrift`). %1$@ bu cihazın adresi, %2$@ TV'deki Host PC IP.
    public static let hostPcChangedReason = "Couldn't open it automatically: this device's address is now %1$@, but the TV's Host PC IP is still %2$@, so the TV refuses it. Set Host PC IP on the TV to %1$@ and restart the TV, or give this device a fixed IP in the modem so the address doesn't change. Until then, open CouchSubs on the TV with the remote."

    /// Host PC IP her seferinde değiştirilmek zorunda kalınmasın diye (Samsung kurulum hatalarında): adres modemin DHCP'sinden
    /// geliyor; telefonun rastgele (özel) Wi-Fi adresi de modemin her seferinde başka IP vermesine yol açıyor.
    public static let fixedAddressHint = "If this device's address keeps changing, give it a fixed IP in the modem (DHCP reservation); on a phone, also turn off the private (random) Wi-Fi address for this network. Then Host PC IP doesn't need changing again."

    /// Altyazı sunucusu 8787'yi alamadı (başka bir uygulama tutuyor, #1709); TV uygulaması adres verilmeden ararken bu
    /// cihazı bulamayabilir. Ana ekranda TV bağlı değilken gösterilir.
    public static let serverPortBusyReason = "Port 8787 is being used by another app (the TV may not find you); close that app and reopen CouchSubs."

    /// LG: TV uygulaması kendiliğinden açılmadı, TV yanıt veriyor ama geliştirici modu kapalı (bkz. `LGDevModeExpiry`).
    public static let lgDevModeExpiredReason = "Couldn't open it automatically: the TV answers, but its Developer Mode is off. LG Developer Mode may have expired; when it expires, the TV removes the CouchSubs TV app. On the TV, open the Developer Mode app and sign in (turn Dev Mode Status on if it's off), press Extend to extend the session, then reinstall the TV app."
}

/// LG'de TV uygulaması kendiliğinden açılmadığında TV yanıt verdiği hâlde geliştirici modu kapıları (9922/9991) kapalı mı.
///
/// LG Developer Mode oturumu uzatılmazsa (yaklaşık 50 saat) kapanır ve geliştirici moduyla kurulan uygulamalar TV'den silinir.
/// #1725 (LG OLED55B7V-Z, Windows beta.123): TV ağda yanıt veriyordu ama 9922 kapalıydı; ana ekran yalnız genel "TV yanıt
/// vermedi"yi söylüyor, kullanıcı sorunu yeni sürümde sanıyordu. Artık ana ekran nedeni ve yapılacağı söyler, günlüğe satır
/// düşer. Windows ve Android telefondaki LgDevModeExpiry ile aynı.
public enum LGDevModeExpiry {
    /// TV adreste yanıt veriyor (kapı açık ya da reddediyor) ve geliştirici modu kapıları kapalıysa evet.
    public static func detect(tvResponds: Bool, devModeOn: Bool) -> Bool { tvResponds && !devModeOn }

    /// Yoklama: önce geliştirici modu; kapalıysa TV'nin yanıt verip vermediği.
    public static func check(host: String) async -> Bool {
        guard !host.isEmpty else { return false }
        let devModeOn = await DevModeInstaller.isDevModeOn(host: host)
        if devModeOn { return false }
        return detect(tvResponds: await TVReach.responds(host: host, brand: .lg), devModeOn: false)
    }

    /// subtitles.log satırı.
    public static func logLine(host: String) -> String {
        "LG: TV uygulaması kendiliğinden açılmadı; TV \(host) adresinde yanıt veriyor ama geliştirici modu kapalı (9922/9991 kapalı): Developer Mode süresi dolmuş, TV uygulaması TV'den silinmiş olabilir"
    }
}

/// Samsung'da TV uygulaması kendiliğinden açılmadığında TV'deki Host PC IP ile bu cihazın TV'ye giden adresi farklı mı.
///
/// Tizen 9.0'da (2025 TV'ler) uygulamayı açmanın çalışan yolu geliştirici bağlantısı (sdb `was_execute`): uzaktan kumanda
/// bağlantısındaki (8002) açma komutunu TV sessizce yok sayıyor (#412). sdb'yi TV yalnız geliştirici modundaki Host PC
/// IP'den kabul ediyor (#343). Telefonun ya da bilgisayarın adresi modemde değişince (DHCP, telefonun rastgele Wi-Fi adresi)
/// her açılışta sdb reddediliyor, ana ekranda yalnız "TV açma komutunu aldı ama açmadı" görünüyordu; kullanıcılar her
/// seferinde TV'de Host PC IP'yi elle değiştiriyordu (X, Samsung QN70F ve beta.122; 3 kişi). Artık ana ekran nedeni iki
/// adresle söyler ve kalıcı çözümü (modemde sabit IP) önerir. Windows ve Android telefondaki SamsungHostPcDrift ile aynı.
public struct SamsungHostPcDrift: Equatable, Sendable {
    /// Bu cihazın TV'ye giden yoldaki şimdiki adresi.
    public let device: String
    /// TV'nin geliştirici modundaki Host PC IP.
    public let hostPcIp: String

    public init(device: String, hostPcIp: String) {
        self.device = device
        self.hostPcIp = hostPcIp
    }

    /// TV'nin 8001 yanıtına göre: geliştirici modu kapalı değilse ve Host PC IP bu cihazınkinden farklıysa sonuç döner.
    /// Adreslerden biri bilinmiyorsa nil (yanlış uyarı yerine eski satır kalır).
    public static func detect(info: SamsungDeveloperInfo?, device: String?) -> SamsungHostPcDrift? {
        guard let info, info.developerMode != false,
              SamsungDeveloperInfo.hostPcIpMismatch(developerIp: info.developerIp, computer: device),
              let ip = info.developerIp?.trimmingCharacters(in: .whitespaces),
              let mine = device?.trimmingCharacters(in: .whitespaces) else { return nil }
        return SamsungHostPcDrift(device: mine, hostPcIp: ip)
    }

    /// subtitles.log satırı.
    public var logLine: String {
        "Samsung: TV uygulaması kendiliğinden açılmadı; TV'deki Host PC IP \(hostPcIp), bu cihazın TV'ye giden adresi \(device) (sdb reddediliyor, adres değişmiş)"
    }
}

/// Android TV bekçisinin "şimdi açmayı dene" kararı (Mac ve iPhone; Windows'taki AndroidTvOpenRule ve Android telefondaki
/// AndroidTvOpenRule ile aynı kural).
///
/// X'te bildirildi (Android TV 8, çeviri MacBook'tan, beta.74): "TV'den uygulamayı açtığımda çevirili ekran gelip hemen başka
/// bir ekrana geçiyor, HDMI seçemiyorum". Bekçi TV uygulaması bağlı görünmediği her an, 30 sn'de bir ve sınırsız `am start`
/// gönderiyordu; kullanıcı CouchSubs'ı kumandadan açınca katmanın bağlantısı kapanıp sayfanınki kurulana kadar geçen birkaç
/// saniye de buna yetiyordu. TV uygulaması (0.9.54 ve öncesi) parametreli açılışta kayıtlı katman tercihine dönüp ekranı
/// kapatıyordu; kullanıcı TV'nin kendi girişindeyken de CouchSubs öne çekiliyordu. Artık:
/// - TV uygulaması bu çeviride bir kez bağlandıysa bekçi onu bir daha açmaz (kullanıcı çıktı ya da başka girişe geçti);
/// - hiç bağlanmadıysa en çok `maxOpens` kez, aralarında en az `interval` saniye açılır;
/// - "Otomatik açmayı dene" ve uykudan dönüş (`reset`) sayacı sıfırlar.
/// Uygulama TV'de zaten çalışıyorsa (ekranı ya da katmanı) `am start` hiç gönderilmez (ADB tarafı `AndroidTVApp.isRunning`
/// ile bakar).
///
/// X'te bildirildi (Android TV, beta.77): "izni sürekli yeniden istiyor". Kanıtlı (kod): sınır yalnız gerçekten gönderilen
/// `am start`'ları sayıyordu. TV bu cihazı "Her zaman izin ver" işaretlenmeden onayladıysa ya da hiç onaylamadıysa her deneme
/// "açılamadı" oluyor, uygulama TV'de çalışıp bağlı değilse "zaten açık" oluyor, ikisi de sayılmıyordu: bekçi çeviri boyunca
/// 30 sn'de bir yeni ADB bağlantısı açıyor, TV her seferinde "Hata ayıklamaya izin verilsin mi?" diye soruyordu. (ADB
/// anahtarı dört platformda kalıcıdır; soru anahtar değiştiği için değil, onay kalıcı verilmediği için yineleniyordu.)
/// Artık her ADB bağlantısı, sonucu ne olursa olsun bir deneme sayılır: çeviri başına en çok `maxOpens` bağlantı.
public struct AndroidTVOpenRule: Sendable {
    public static let defaultMaxOpens = 3
    public static let defaultInterval: TimeInterval = 30

    public let maxOpens: Int
    public let interval: TimeInterval
    /// Açılan ADB bağlantıları (açıldı, zaten açık ya da açılamadı); sınır bunu sayar.
    public private(set) var attempts = 0
    /// Gerçekten gönderilen `am start`'lar.
    public private(set) var opens = 0
    public private(set) var everConnected = false
    private var lastAttempt: TimeInterval?

    public init(maxOpens: Int = AndroidTVOpenRule.defaultMaxOpens, interval: TimeInterval = AndroidTVOpenRule.defaultInterval) {
        self.maxOpens = maxOpens
        self.interval = interval
    }

    /// Bu kontrolde ADB bağlantısı açılıp açma denensin mi (`now`: saniye, tekdüze saat). true dönerse deneme sayılır.
    /// Uygulama bağlıyken hiç bağlantı açılmaz.
    public mutating func shouldTry(connected: Bool, now: TimeInterval) -> Bool {
        if connected { everConnected = true; return false }
        if everConnected || attempts >= maxOpens { return false }
        if let lastAttempt, now - lastAttempt < interval { return false }
        lastAttempt = now
        attempts += 1
        return true
    }

    /// `am start` gerçekten gönderildi (uygulama kapalıydı).
    public mutating func opened() { opens += 1 }

    /// "Otomatik açmayı dene" ya da uykudan dönüş: yeniden en çok `maxOpens` deneme, beklemeden.
    public mutating func reset() {
        attempts = 0
        opens = 0
        everConnected = false
        lastAttempt = nil
    }
}

/// Samsung bekçisinin "şimdi açmayı dene" kararı (Windows'taki ve Android telefondaki SamsungOpenRule ile aynı kural).
///
/// TV uygulaması bağlı değilken bekçi her denemede TV'ye yeni bir uzaktan kumanda bağlantısı açıp açma komutu gönderir.
/// Eskiden bu 30 sn'de bir ve çeviri boyunca sınırsızdı; kullanıcılar bir süre sonra "Otomatik açılamadı" uyarısı alıyor,
/// TV fişten çekilince düzeliyordu (döngü TV'nin uzaktan kumanda servisini tıkıyor olabilir). Artık:
/// - denemeler arası LG'deki gibi seyrelir: `interval`'ın 1, 2, 4 ve 10 katı (30 sn, 1, 2, 5 dk; sonra 5 dk'da bir);
/// - çeviri başına en çok `maxAttempts` deneme (sonucu ne olursa olsun her bağlantı sayılır);
/// - uygulama `healthyReset` boyunca kesintisiz bağlı kalırsa sayaç sıfırlanır (sonradan kapanırsa yeniden açılır);
/// - "Otomatik açmayı dene", uykudan dönüş ve çevirinin yeniden başlaması (`reset`) sayacı sıfırlar.
public struct SamsungOpenRule: Sendable {
    public static let defaultMaxAttempts = 6
    public static let defaultInterval: TimeInterval = 30
    /// Ardışık denemeler arası bekleme, `interval`'ın katı olarak (30 sn, 1, 2, 5 dk).
    public static let backoffSteps: [Double] = [1, 2, 4, 10]
    /// Uygulama bu kadar saniye kesintisiz bağlı kalınca sayaç sıfırlanır.
    public static let healthyReset: TimeInterval = 600

    public let maxAttempts: Int
    public let interval: TimeInterval
    /// Bu sayaçtaki denemeler (açma komutu gitti, TV yanıt vermedi ya da kurulu değil); sınır bunu sayar.
    public private(set) var attempts = 0
    private var lastAttempt: TimeInterval?
    private var connectedSince: TimeInterval?

    public init(maxAttempts: Int = SamsungOpenRule.defaultMaxAttempts, interval: TimeInterval = SamsungOpenRule.defaultInterval) {
        self.maxAttempts = maxAttempts
        self.interval = interval
    }

    /// Sınır doldu: bekçi `reset`e kadar TV'ye dokunmaz.
    public var exhausted: Bool { attempts >= maxAttempts }

    /// Son denemeden sonra en az bu kadar saniye beklenir.
    public var wait: TimeInterval {
        attempts == 0 ? 0 : interval * Self.backoffSteps[min(attempts - 1, Self.backoffSteps.count - 1)]
    }

    /// Bu kontrolde TV'ye bağlanıp açma denensin mi (`now`: saniye, tekdüze saat). true dönerse deneme sayılır. Uygulama
    /// bağlıyken TV'ye hiç dokunulmaz.
    public mutating func shouldTry(connected: Bool, now: TimeInterval) -> Bool {
        if connected {
            let since = connectedSince ?? now
            connectedSince = since
            if now - since >= Self.healthyReset {
                attempts = 0
                lastAttempt = nil
            }
            return false
        }
        connectedSince = nil
        if exhausted { return false }
        if let lastAttempt, now - lastAttempt < wait { return false }
        lastAttempt = now
        attempts += 1
        return true
    }

    /// "Otomatik açmayı dene", uykudan dönüş ya da çevirinin yeniden başlaması: yeniden en çok `maxAttempts`, beklemeden.
    public mutating func reset() {
        attempts = 0
        lastAttempt = nil
        connectedSince = nil
    }
}

/// CouchSubs TV Android TV'de çalışıyor mu (ADB kabuğundan; Windows ve Android telefondaki AndroidTvApp ile aynı).
public enum AndroidTVApp {
    public static let packageName = "com.couchsubs.tv"

    /// Etkinlik yığınlarındaki kayıtlar (ekran arka planda olsa da yığındadır) ve paketin servisleri (katman).
    public static let runningCommand = "shell:dumpsys activity activities | grep Hist; dumpsys activity services \(packageName) | grep ServiceRecord"

    /// `runningCommand` çıktısında CouchSubs TV'nin ekranı ya da katman servisi var mı. Çıktı boşsa ya da tanınmıyorsa
    /// (çok eski TV'de `grep` yok) çalışmıyor sayılır: eski yol, açma sınırı yine geçerli.
    public static func isRunning(_ output: String) -> Bool {
        output.split(whereSeparator: \.isNewline).contains { line in
            ((line.contains("Hist") && line.contains("ActivityRecord{")) || line.contains("ServiceRecord{"))
                && line.contains("\(packageName)/")
        }
    }

    /// Uygulama zaten açıkken açma denemesinin sonucu (günlükte "açıldı: zaten açık").
    public static let alreadyRunning = "zaten açık"

    /// Uygulamadan kendisinin kapanmasını isteyen komut (#1221; TV 0.9.114+: MainActivity EXTRA_EXIT → HDMI bırakılır, ekran
    /// ve katman kapanır). Eski TV uygulaması bunu sıradan açılış sayar; o zaman `am force-stop` gönderilir. Windows/Mac
    /// ExitCommand ve Android telefondaki EXIT_COMMAND ile aynı.
    public static let exitCommand = "shell:am start -n \(packageName)/.MainActivity --ez exit true"

    /// Kapanma isteğinden sonraki `runningCommand` çıktısına göre `am force-stop` gerekiyor mu: uygulama hâlâ görünüyorsa ya
    /// da çıktı okunamıyorsa (boş, `grep` yok: yığın satırı hiç yok) evet.
    public static func needsForceStop(_ runningOutput: String) -> Bool {
        isRunning(runningOutput) || !runningOutput.contains("Hist")
    }
}
