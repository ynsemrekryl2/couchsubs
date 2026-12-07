// SPDX-License-Identifier: AGPL-3.0-only
// Ayarlar sekmesi (Perde): en üstte hesap kartları, altında beş bölüm (Çeviri, Altyazı, Okuma, Cihazlar, Uygulama;
// sayfaları SettingsPages.swift'te) ve bölümlerin ortak karoları (çeviri motoru, OBS, deneme modu, PS5 giriş şifresi,
// Hakkında). Uygulama tamamen ücretsizdir ve hesap istemez.

import CouchSubsCore
import RemotePlay
import SwiftUI

// MARK: - Ayarlar

/// Ayarlar: hesap kartları ve beş bölüm (Çeviri, Altyazı, Okuma, Cihazlar, Uygulama; Mac, Windows ve Android ile aynı ad
/// ve sıra), her biri kendi sayfasını açar. Eski Profil satırları bölümlere taşındı (Cihazlar, PSN hesabı, konsol → Cihazlar;
/// altyazı hedefi → Altyazı; bildirimler, gizlilik, yardım, hakkında → Uygulama). Yeni düzenden sonraki ilk açılışta bir kez
/// "Ayarlar yenilendi" notu (`settingsLayoutNoticeSeen`; yeni kurulumda kurulum bitince görülmüş sayılır).
struct SettingsScreen: View {
    @EnvironmentObject private var model: PhoneModel
    @EnvironmentObject private var app: AppModel
    @Binding var path: [Route]

    var body: some View {
        MobileScreen {
            BackHeader(title: "Settings")
        } content: {
            if !model.settings.settingsLayoutNoticeSeen {
                Tile(emphasis: .warning, spacing: Mobile.Space.gap) {
                    Text("Settings have a new layout").font(Mobile.TypeScale.headline)
                    Text("Everything is now in five sections: Translation, Subtitles, Reading, Devices and App. Technical settings are under App › Advanced.")
                        .dsMuted()
                    Button("Got It") { model.settings.settingsLayoutNoticeSeen = true }
                        .buttonStyle(DSButtonStyle(kind: .secondary))
                }
            }
            PerdeAccountCards(path: $path)
            Tile(spacing: 0) {
                ForEach(Array(PhoneSettingsSection.main.enumerated()), id: \.element) { index, section in
                    if index > 0 { RowDivider() }
                    NavigationLink(value: section.route) { SettingsSectionRow(section: section) }
                }
            }
            .buttonStyle(.plain)
            HStack(spacing: Mobile.Space.gap) {
                DSLogoMark(height: 28)
                VStack(alignment: .leading, spacing: Mobile.Space.micro) {
                    Text(verbatim: "CouchSubs").font(Mobile.TypeScale.headline)
                    Text(verbatim: "CouchSubs \(AppIdentity.version) · © 2026 Enmera · AGPL-3.0")
                        .font(Mobile.TypeScale.caption).foregroundStyle(Mobile.Palette.secondary)
                    Text("Free, no account needed").font(Mobile.TypeScale.caption).foregroundStyle(Mobile.Palette.tertiary)
                }
                Spacer(minLength: 0)
            }
            DeveloperSignature()
        } bottom: {
            EmptyView()
        }
        .onAppear { app.analytics.screen("settings") }
    }
}

/// Ayarlar › Çeviri › Çeviri motoru: Ücretsiz, DeepL, Gemini, Diğer (OpenAI, Claude, DeepSeek, yerel model); anahtar, model, ek
/// talimat ve Gemini'de ücretli anahtar seçimi (Mac ile aynı).
struct EngineTile: View {
    @EnvironmentObject private var model: PhoneModel
    @Environment(\.openURL) private var openURL
    @State private var key = ""
    @State private var checking = false
    @State private var keyResult: String?

    /// Segmentteki seçim: Ücretsiz, DeepL, Gemini, Diğer (OpenAI, Claude, DeepSeek, yerel model).
    private enum Choice: Hashable { case free, deepL, gemini, other }
    private static let choices: KeyValuePairs<Choice, LocalizedStringKey> = [.free: "Free", .deepL: "DeepL", .gemini: "Gemini", .other: "Other"]

    var body: some View {
        Tile(spacing: Mobile.Space.unit) {
            SettingUnit(title: "Translation Engine", hint: "The free engine works without a key; Gemini and DeepL translate better with your own key.") {
                VStack(alignment: .leading, spacing: Mobile.Space.gap) {
                    SegmentedTabs(options: Self.choices,
                                  selection: Binding(get: { choice }, set: { setChoice($0) }))
                    if choice == .other {
                        Text("Other Engine").font(Mobile.TypeScale.headline)
                        // Yerel model: aynı ağdaki bilgisayarda çalışan Ollama, LM Studio ya da başka OpenAI uyumlu sunucu
                        // (Mac ve Windows'taki "Yerel model (Ollama, LM Studio)" motoru; Android ile aynı).
                        SegmentedTabs(options: [TranslationEngine.openAI: "OpenAI", .claude: "Claude", .deepSeek: "DeepSeek", .local: "Local model"],
                                      selection: Binding(get: { [.claude, .deepSeek, .local].contains(model.settings.translationEngine) ? model.settings.translationEngine : .openAI },
                                                         set: { keyResult = nil; key = ""; model.settings.translationEngine = $0 }))
                    }
                }
            }
            let engine = model.settings.translationEngine
            if engine == .openAI || engine == .claude || engine == .deepSeek {
                Text("OpenAI, Claude or DeepSeek with your own key.").dsMuted()
            }
            Text("In games with a ready pack this engine only translates the missing lines.").dsMuted()
            if engine != .free, model.settings.sourceLanguage != "en" {
                Text("Online engines only translate English games. Other game languages use the free translation.").dsMuted()
            }
            // Ücretsiz çeviri zayıf kalıyor; ücretsiz Gemini anahtarı en kolay iyileştirme (Mac ile aynı öneri).
            if engine == .free {
                Text("For better translation, get a free Gemini key.").font(Mobile.TypeScale.body).fixedSize(horizontal: false, vertical: true)
                Button("Get a Free Key") {
                    setChoice(.gemini)
                    openURL(AIProvider.gemini.keyPage)
                }
                .buttonStyle(DSButtonStyle(kind: .secondary))
            }
            // Model seçimi üç hizmette de var (Mac ve Windows ile aynı liste ve varsayılanlar).
            if let provider = engine.aiProvider, provider != .local { AIModelChoice(provider: provider) }
            if engine == .local { PhoneLocalAISection() }
            if engine != .free, engine != .local {
                VStack(alignment: .leading, spacing: Mobile.Space.inline) {
                    Text(String(format: String(localized: "%@ key"), engine.displayName)).font(Mobile.TypeScale.headline)
                    if model.hasKey(engine) {
                        DSFieldChrome {
                            Label(String(localized: "saved"), systemImage: "checkmark")
                                .foregroundStyle(Mobile.Palette.successText)
                                .frame(maxWidth: .infinity, alignment: .leading)
                        } trailing: {
                            DSFieldIconButton(symbol: "xmark.circle.fill", label: "Remove key") { keyResult = nil; model.removeKey(engine) }
                        }
                    } else {
                        DSFieldChrome {
                            SecureField(String(format: String(localized: "%@ key"), engine.displayName), text: $key)
                                .textInputAutocapitalization(.never)
                                .autocorrectionDisabled()
                        } trailing: {
                            Button(checking ? LocalizedStringKey("Testing…") : LocalizedStringKey("Save")) { Task { await save(engine) } }
                                .font(Mobile.TypeScale.headline)
                                .foregroundStyle(Mobile.Palette.accentText)
                                .padding(.horizontal, Mobile.Space.gap)
                                .frame(minHeight: Mobile.Control.icon)
                                .disabled(checking || key.isEmpty)
                        }
                    }
                    if checking { ProgressView().tint(Mobile.Palette.accentText) }
                    if let keyResult { InfoBox(text: keyResult) }
                    // Mac ve Windows'taki kullanım satırı (#625): kayıtlı DeepL anahtarının bu ayki karakter kullanımı.
                    if engine == .deepL, model.hasKey(.deepL) { DeepLUsageRow() }
                }
            }
            // Ek talimat ve ücretli Gemini anahtarı Uygulama › Gelişmiş'te (seçili motor yapay zekâysa).
        }
    }

    private var choice: Choice {
        switch model.settings.translationEngine {
        case .free: .free
        case .deepL: .deepL
        case .gemini: .gemini
        case .openAI, .claude, .deepSeek, .local: .other
        }
    }

    private func setChoice(_ choice: Choice) {
        keyResult = nil
        key = ""
        switch choice {
        case .free: model.settings.translationEngine = .free
        case .deepL: model.settings.translationEngine = .deepL
        case .gemini: model.settings.translationEngine = .gemini
        case .other:
            let current = model.settings.translationEngine
            model.settings.translationEngine = current == .claude || current == .deepSeek || current == .local ? current : .openAI
        }
    }

    private func save(_ engine: TranslationEngine) async {
        checking = true
        keyResult = nil
        switch await model.saveKey(key, for: engine) {
        case .saved:
            // Anahtar kaydedildi ama deneme kota, model reddi ya da dakikalık sınırla bittiyse anahtarın altında not
            // (X @rithimfall: Gemini 429 uyarısız kaydediliyordu; Mac, Windows ve Android ile aynı not).
            keyResult = model.lastAIFailure.flatMap { OnlineIssueText.keySavedNote(OnlineKeyState($0), engine: engine) }
            key = ""
        case .rejected:
            // DeepL'de neden ayrı yazılır (geçersiz anahtar, geçersiz karakter, sunucu hatası, ağ yok); Mac ile aynı metinler.
            if engine == .deepL, let check = model.lastDeepLCheck {
                keyResult = DeepLUsageText.describe(check, quotaUsedUp: String(localized: "This month's DeepL limit is used up. Until it renews, the free translation on this phone translates."))
            } else if let failure = model.lastAIFailure {
                // Yapay zekâ anahtarında da neden yazılır (geçersiz anahtar ya da hizmete ulaşılamadı); Mac ile aynı metinler.
                keyResult = OnlineIssueText.describe(OnlineKeyState(failure), engine: engine, server: model.settings.localAIServer,
                                                     keychainFailure: String(localized: "The API key could not be saved to this iPhone's keychain."))
            } else {
                keyResult = String(localized: "The key did not work. Check it and try again.")
            }
        case .notStored:
            keyResult = String(localized: "The API key could not be saved to this iPhone's keychain.")
        }
        checking = false
    }
}

/// Ayarlar › Cihazlar › Yayın (OBS): adres görünür, kutunun içinden kopyalanır; telefonda ayrıca paylaşılır. Erişim
/// anahtarını yenileme Uygulama › Gelişmiş'te.
struct OBSTile: View {
    @EnvironmentObject private var model: PhoneModel

    var body: some View {
        Tile {
            SettingUnit(title: "Stream (OBS)", hint: "Add the subtitles to your stream as a browser source.") {
                VStack(alignment: .leading, spacing: Mobile.Space.gap) {
                    DSCopyField(text: model.subtitleViewerAddress)
                    // Yan yana sığmazsa alt alta (uzun Türkçe etiket kesilmesin).
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: Mobile.Space.gap) { obsButtons }
                        ButtonStack { obsButtons }
                    }
                    if model.legacyTVWarning { InfoBox(text: String(localized: "The TV app is old. Update it.")) }
                }
            }
        }
    }

    @ViewBuilder private var obsButtons: some View {
        ShareLink(item: model.subtitleViewerAddress) { Label("Share", systemImage: "square.and.arrow.up").fixedSize() }
            .buttonStyle(DSButtonStyle(kind: .secondary))
    }
}

/// Deneme modu: konsol olmadan örnek görüntülerle (çeviri sürüyorsa önce durur).
struct DemoModeTile: View {
    @EnvironmentObject private var model: PhoneModel
    @Binding var path: [Route]

    var body: some View {
        Tile {
            Text("Demo mode").font(Mobile.TypeScale.headline)
            Text("Demo mode shows the whole app with sample pictures built into the app. No console, account or TV is needed.")
                .font(Mobile.TypeScale.caption).foregroundStyle(Mobile.Palette.secondary)
                .fixedSize(horizontal: false, vertical: true)
            if model.demoMode {
                Button("Exit demo mode") {
                    model.exitDemo()
                    path.removeAll()
                }
                .buttonStyle(.mobileSecondary)
            } else {
                Button {
                    Task {
                        await model.startDemo()
                        path.removeAll()
                    }
                } label: {
                    Label("Try demo mode (no console needed)", systemImage: "play.rectangle")
                }
                .buttonStyle(.mobileSecondary)
                .disabled(model.isStarting)
            }
        }
    }
}

/// DeepL anahtarının bu ayki kullanımı: "Bu ay: 500.000 karakterin 12.345 kadarı kullanıldı." (Mac, Windows ve Android
/// ile aynı metin). Ayarlar açılınca ve anahtar kaydedilince sorulur; sorgu karakter kotasından yemez.
private struct DeepLUsageRow: View {
    @EnvironmentObject private var model: PhoneModel
    @State private var usage: OnlineKeyCheck?

    var body: some View {
        Group {
            if let usage {
                Text(DeepLUsageText.describe(usage, quotaUsedUp: String(localized: "This month's DeepL limit is used up. Until it renews, the free translation on this phone translates.")))
                    .font(Mobile.TypeScale.caption).foregroundStyle(Mobile.Palette.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        .task { usage = await model.deepLUsage() }
    }
}

/// Yapay zekâ modeli: Gemini, OpenAI, Claude ve DeepSeek (Mac ve Windows'taki Model seçimi, Android ile aynı). Seçenekler ortak
/// `ai-models.json`'dan gelir, ilki varsayılandır. Kayıt `UserSettings.geminiModel` / `openAIModel` / `claudeModel`;
/// Gemini'de dakikalık istek hakkı seçilen modelin sınırıdır (`RequestBudget.shared`).
private struct AIModelChoice: View {
    @EnvironmentObject private var model: PhoneModel
    let provider: AIProvider

    var body: some View {
        let selected = provider.model(model.settings.model(for: provider)).id
        Text("Model").font(Mobile.TypeScale.caption).foregroundStyle(Mobile.Palette.secondary)
        SegmentedTabs(options: provider.models.map { (key: $0.id, value: Self.label($0)) },
                      selection: Binding(get: { selected }, set: { model.settings.setModel($0, for: provider) }))
        Text(verbatim: selected).font(Mobile.TypeScale.caption).foregroundStyle(Mobile.Palette.secondary)
    }

    /// Modelin kısa açıklaması; listedeki açıklama (label) tanınmazsa olduğu gibi çevrilir.
    private static func label(_ option: AIModel) -> LocalizedStringKey {
        switch option.label {
        case "Fast and cheap (recommended)": "Fast (recommended)"
        case "Better quality, a little slower": "Better quality, slower"
        default: LocalizedStringKey(option.label)
        }
    }
}

/// Ek talimat (#306; Mac, Windows ve Android ile aynı): yapay zekâ çevirmeninin talimatının sonuna eklenir, boşsa hiçbir
/// şey değişmez. Alandan çıkınca kaydedilir; her tuşta çeviri hattı yeniden kurulmaz.
struct AIInstructionField: View {
    @EnvironmentObject private var model: PhoneModel
    @State private var text = ""
    @FocusState private var focused: Bool

    var body: some View {
        Text("Extra instruction").font(Mobile.TypeScale.headline)
        TextField("Example: Translate swear words without softening them.", text: $text, axis: .vertical)
            .lineLimit(3...6)
            // Giriş kutusuyla aynı dil; çok satırlı alan tam yuvarlak olamaz, 24 köşe.
            .font(Mobile.TypeScale.body)
            .foregroundStyle(Mobile.Palette.text)
            .tint(Mobile.Palette.accentText)
            .padding(.horizontal, Mobile.Space.tile)
            .padding(.vertical, Mobile.Space.gap)
            .background(Mobile.Palette.surface2, in: RoundedRectangle(cornerRadius: Mobile.Radius.tile, style: .continuous))
            .overlay(RoundedRectangle(cornerRadius: Mobile.Radius.tile, style: .continuous)
                .strokeBorder(focused ? Mobile.Palette.accent : Mobile.Palette.border, lineWidth: focused ? 2 : 1))
            .focused($focused)
            .onAppear { text = model.settings.aiInstruction }
            .onChange(of: text) { value in
                if value.count > AIRequest.maxInstructionLength { text = String(value.prefix(AIRequest.maxInstructionLength)) }
            }
            .onChange(of: focused) { _ in commit() }
            .onDisappear(perform: commit)
        Text("Added to the end of the AI translator's instructions (up to 1000 characters). Leave it empty if you don't need it.")
            .dsMuted()
    }

    private func commit() {
        let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
        if value != model.settings.aiInstruction { model.settings.aiInstruction = value }
    }
}

/// İkinci hesabın PS5 giriş şifresi (isteğe bağlı, 4 hane, Anahtarlık'ta). PS5 isterse oturum açılırken gönderilir.
struct LoginPasscodeTile: View {
    @EnvironmentObject private var model: PhoneModel
    @State private var passcode = ""
    @State private var invalid = false

    var body: some View {
        Tile {
            Text("PS5 login passcode").font(Mobile.TypeScale.headline)
            if model.hasLoginPasscode {
                DSFieldChrome {
                    Text("Passcode saved.").frame(maxWidth: .infinity, alignment: .leading)
                } trailing: {
                    DSFieldIconButton(symbol: "xmark.circle.fill", label: "Remove passcode") { model.removeLoginPasscode() }
                }
            } else {
                DSFieldChrome {
                    SecureField("4 digits", text: $passcode)
                        .keyboardType(.numberPad)
                        .onChange(of: passcode) { value in passcode = String(value.filter(\.isNumber).prefix(LoginPasscode.length)) }
                } trailing: {
                    Button("Save") {
                        invalid = !model.setLoginPasscode(passcode)
                        if !invalid { passcode = "" }
                    }
                    .font(Mobile.TypeScale.headline)
                    .foregroundStyle(Mobile.Palette.accentText)
                    .padding(.horizontal, Mobile.Space.gap)
                    .frame(minHeight: Mobile.Control.icon)
                    .disabled(passcode.isEmpty)
                }
            }
            if invalid { MobileNote(text: String(localized: "Enter the 4-digit passcode.")) }
            Text("Only needed if the second account has a login passcode on the PS5. CouchSubs enters it when the PS5 asks. It is kept in the Keychain.")
                .dsMuted()
        }
    }
}

/// Hakkında: sürüm, telif, kaynak kodu.
struct AboutScreen: View {
    var body: some View {
        MobileScreen {
            BackHeader(title: "About")
        } content: {
            Tile {
                DSLogoMark(height: 40)
                Text(verbatim: "CouchSubs \(AppIdentity.version)").font(Mobile.TypeScale.title)
                Text(verbatim: "© 2026 Enmera").font(Mobile.TypeScale.caption).foregroundStyle(Mobile.Palette.secondary)
                Text("CouchSubs is free and open source (AGPL-3.0). Remote Play uses chiaki-ng (AGPL-3.0).")
                    .font(Mobile.TypeScale.body).foregroundStyle(Mobile.Palette.secondary)
                Link("Source code", destination: AppIdentity.sourceURL).font(Mobile.TypeScale.headline).tint(Mobile.Palette.accent)
            }
        } bottom: {
            EmptyView()
        }
    }
}

/// "Günlüğü Paylaş" (Mac'teki Günlüğü Kopyala'nın telefon karşılığı): paylaşım sayfası açılınca günlükler maskelenip tek
/// zip dosyasında paylaşılır (Dosyalar'a kaydet, Mail, Mesajlar, AirDrop…).
struct LogShareButton: View {
    var fullWidth = false
    /// Hakkında'da eski ad ("Günlükleri paylaş"; Android'deki Hakkında ile aynı), ana ekranda "Günlüğü Paylaş".
    var title: LocalizedStringKey = "Share Log"

    var body: some View {
        ShareLink(item: PhoneLogsZip(), preview: SharePreview(PhoneLogsZip.fileName)) {
            Label(title, systemImage: "square.and.arrow.up")
        }
        .buttonStyle(DSButtonStyle(kind: .secondary, fullWidth: fullWidth))
        .frame(maxWidth: .infinity, alignment: fullWidth ? .center : .leading)
    }
}

/// Günlüklerin zip hâli: maskelenmiş tek metin dosyası (PhoneLogs) bir klasöre konur, sistemin dosya koordinatörü klasörü
/// zip olarak verir (ek kitaplık gerekmez).
struct PhoneLogsZip: Transferable {
    static let fileName = "couchsubs-logs.zip"

    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .zip) { _ in SentTransferredFile(try PhoneLogsZip.file()) }
    }

    static func file() throws -> URL {
        let text = try PhoneLogs.file()
        let temporary = FileManager.default.temporaryDirectory
        let folder = temporary.appendingPathComponent("CouchSubs-Logs", isDirectory: true)
        try? FileManager.default.removeItem(at: folder)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        try FileManager.default.copyItem(at: text, to: folder.appendingPathComponent(text.lastPathComponent))
        let destination = temporary.appendingPathComponent(fileName)
        var coordinatorError: NSError?
        var copyError: Error?
        NSFileCoordinator().coordinate(readingItemAt: folder, options: .forUploading, error: &coordinatorError) { zipped in
            do {
                try? FileManager.default.removeItem(at: destination)
                try FileManager.default.copyItem(at: zipped, to: destination)
            } catch {
                copyError = error
            }
        }
        if let coordinatorError { throw coordinatorError }
        if let copyError { throw copyError }
        return destination
    }
}

/// Profil › Hakkında › "Günlüğü gönder" (Android AboutDialog'daki LogSendDialog, masaüstünde Günlüğü Gönder ile aynı akış):
/// önce ne gönderildiğini söyleyen onay, sonra maskelenmiş günlük (PhoneLogs.text) gzip'lenip CouchSubs sunucusuna gider
/// (CouchSubsCore `LogUpload`); dönen kod (CS-7F3K9Q) Kopyala düğmesiyle gösterilir. Sınır ya da hata açık yazılır.
struct LogSendButton: View {
    @State private var confirming = false
    @State private var sending = false
    @State private var outcome: LogUpload.Outcome?
    @State private var copied = false

    var body: some View {
        VStack(alignment: .leading, spacing: Mobile.Space.gap) {
            Button { confirming = true } label: {
                Label(sending ? LocalizedStringKey("Sending…") : LocalizedStringKey("Send log"), systemImage: "paperplane")
            }
            .buttonStyle(DSButtonStyle(kind: .secondary, fullWidth: true))
            .disabled(sending)
            if let outcome { result(outcome) }
        }
        .alert("Send the log?", isPresented: $confirming) {
            Button("Send") { send() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("The log is sent to the CouchSubs server and deleted after 30 days. It contains device and network details (local addresses, PS5/Xbox name), settings and game text read from the screen. Your account password, PSN/Xbox session keys and translation engine keys are not sent.")
        }
    }

    @ViewBuilder private func result(_ outcome: LogUpload.Outcome) -> some View {
        switch outcome {
        case .sent(let code):
            VStack(alignment: .leading, spacing: Mobile.Space.gap) {
                Text(verbatim: String(format: String(localized: "Sent. Your code: %@"), code))
                    .font(Mobile.TypeScale.headline)
                    .foregroundStyle(Mobile.Palette.text)
                    .textSelection(.enabled)
                Button {
                    UIPasteboard.general.string = code
                    copied = true
                } label: {
                    Label(copied ? LocalizedStringKey("Copied") : LocalizedStringKey("Copy"), systemImage: copied ? "checkmark" : "doc.on.doc")
                }
                .buttonStyle(DSButtonStyle(kind: .secondary))
                Text("Write this code to @sinanyorulmazz on X or in your GitHub issue.").dsMuted()
            }
        case .rateLimited:
            MobileNote(text: String(localized: "You've sent several logs in the last hour. Try again in an hour."))
        case .tooLarge:
            MobileNote(text: String(localized: "The log is too large to send. Attach the log file to your GitHub issue instead."))
        case .failed:
            MobileNote(text: String(localized: "The log couldn't be sent. Check your internet connection and try again."), tone: Mobile.Palette.danger)
        }
    }

    private func send() {
        sending = true
        outcome = nil
        copied = false
        Task {
            let text = await Task.detached(priority: .userInitiated) { PhoneLogs.text() }.value
            let result = await LogUpload.send(text: text, platform: "ios", version: AppIdentity.version)
            sending = false
            outcome = result
        }
    }
}

/// "Günlükleri paylaş"ın dosyası: paylaşım sayfası açılınca günlükler birleştirilip maskelenir (CouchSubsCore `LogShare`).
/// "Günlüğü gönder" aynı metni (`text()`) sunucuya gönderir.
struct PhoneLogs: Transferable {
    static var transferRepresentation: some TransferRepresentation {
        FileRepresentation(exportedContentType: .plainText) { _ in SentTransferredFile(try PhoneLogs.file()) }
    }

    private static func parts() -> (header: String, logs: [(name: String, file: URL)]) {
        RemotePlayLog.flush()
        SubtitleLog.flush()
        // Ekran yazısı ayarları (#1391): kayıtlı ayarlardan (PhoneModel'in okuduğu yer).
        let header = "CouchSubs iOS \(AppIdentity.version) · \(ProcessInfo.processInfo.operatingSystemVersionString)"
            + "\n" + SubtitleLog.savedSettingsSummary()
        return (header, [
            ("remoteplay.log", RemotePlayLog.defaultFile),
            ("altyazi.log", SubtitleLog.defaultFile),
            ("tvinstall.log", InstallLog.shared.file),
        ])
    }

    static func file() throws -> URL {
        let (header, logs) = parts()
        return try LogShare.write(header: header, logs: logs, crashes: CrashDiagnostics.summaries(),
                                  to: FileManager.default.temporaryDirectory.appendingPathComponent("logs", isDirectory: true))
    }

    /// Maskelenmiş birleşik metin ("Günlüğü gönder"); sonunda "=== çökme özetleri ===" (CrashDiagnostics).
    static func text() -> String {
        let (header, logs) = parts()
        return LogShare.combined(header: header, logs: logs, crashes: CrashDiagnostics.summaries())
    }
}
