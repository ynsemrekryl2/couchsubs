// SPDX-License-Identifier: AGPL-3.0-only
import Foundation

/// LG kurulum düğmesi ("Kur ve aç", "TV'ye kur") neden basılamıyor: düğme pasifken altında bu neden yazılır (#1788).
/// Kullanıcı düğmenin neden basılmadığını göremiyordu; en sık neden seçili adres için kayıtlı LG anahtarı olmaması
/// (anahtar adrese bağlı: TV'nin adresi değişince, geliştirici modu yenilenince ya da uygulama yeniden kurulunca parola
/// yeniden gerekir). Android'de `LgInstallBlock` aynı kuralı uygular.
public enum LGInstallBlock: Equatable, Sendable {
    /// Kurulum sürüyor: ilerleme zaten görünür, not yazılmaz.
    case working
    /// TV seçilmedi, adres yazılmadı.
    case noAddress
    /// Yazılan adres telefonun kendisi.
    case phoneAddress
    /// Passphrase yazılmadı ve bu adres için kayıtlı anahtar yok.
    case passphrase

    /// Düğme basılabiliyorsa nil. Sıra düğmenin pasif koşullarıyla aynı.
    public static func reason(working: Bool, host: String, isPhoneAddress: Bool, passphrase: String, hasKey: Bool) -> LGInstallBlock? {
        if working { return .working }
        if host.trimmingCharacters(in: .whitespaces).isEmpty { return .noAddress }
        if isPhoneAddress { return .phoneAddress }
        if passphrase.trimmingCharacters(in: .whitespaces).isEmpty && !hasKey { return .passphrase }
        return nil
    }
}
