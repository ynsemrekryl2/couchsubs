// SPDX-License-Identifier: AGPL-3.0-only
import Foundation
import CouchSubsCore

/// Anahtar kaydedildikten sonra ayarlarda anahtarın altında çıkan not; Mac ve iPhone ortak (iPhone project.yml bu dosyayı
/// da derler). Windows: Contracts.cs `KeySavedNote`, Android: SettingsPages.kt `keySavedNote`.
extension OnlineIssueText {
    /// Kaydedilen yapay zekâ anahtarının denemesi hatayla bittiyse anahtarın altındaki not: anahtar yine kaydedilir (kota
    /// geçici olabilir) ama kullanıcı sorunu çeviri başlamadan görür (X @rithimfall: yeni Gemini anahtarı 429 aldı, uyarısız
    /// kaydedildi). Kota: Gemini'de proje/ücretsiz kullanım, diğerlerinde bakiye; model reddi: diğer model; dakikalık
    /// sınır: meşgul. Diğer durumlarda (geçerli, geçersiz, ulaşılamadı) nil. Windows: Contracts.cs `KeySavedNote`,
    /// Android: SettingsPages.kt `keySavedNote` ile aynı.
    static func keySavedNote(_ state: OnlineKeyState, engine: TranslationEngine) -> String? {
        guard engine != .local, engine != .deepL else { return nil }
        return switch state {
        case .quotaExceeded where engine == .gemini:
            String(localized: "Google returned a quota error for this key. The daily free limit may be used up, or free use may not be enabled for this project; check the key's project in Google AI Studio.")
        case .quotaExceeded: String(localized: "The account has no credit left or has reached its limit.")
        case .modelRejected: String(localized: "The selected model can't be used with this key; try the other model.")
        case .busy: String(localized: "The service is busy right now; it will be tried again shortly.")
        default: nil
        }
    }
}
