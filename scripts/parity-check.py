#!/usr/bin/env python3
# SPDX-License-Identifier: AGPL-3.0-only
# Platform eşitliği denetimi (KALICI KURAL: Windows = Mac, Android = iPhone). Üç karşılaştırma yapar (üçüncüsü:
# CAPABILITIES, ortak çekirdek yeteneklerinin ve ortak deneme dosyalarının her platformda bulunması):
#  1. Masaüstü ayarları: Windows UserSettings kaydının (windows/src/CouchSubs.Shell/Contracts.cs) alanları ile Mac'in
#     kullandığı ortak UserSettings'in (core/.../AppSettings.swift) alanları. Ad büyük/küçük harf gözetmeden eşlenir.
#  2. Telefon ayar ekranları: iPhone Profil/Ayarlar ekranlarının (couchsubs-ios/CouchSubs/UI/Profile.swift, DubbingTile.swift) kullandığı
#     Localizable.xcstrings anahtarları ile Android Profil/Ayarlar ekranlarının (ui/ProfileScreens.kt, DubbingTile.kt) kullandığı
#     strings.xml metinleri. Eşleme İngilizce metinle yapılır (Android values-en metni = xcstrings anahtarı).
#  4. Altyazı biçimi alanları (TV'ye giden `style`): core SubtitleStyle (Mac, iPhone), Windows SubtitleStyle kaydı ve Android
#     SubtitleStyle veri sınıfı aynı alanları taşımalı.
#  5. Ayar ekranı metinleri Mac ↔ iPhone: Mac yeni arayüzünün Ayarlar sayfasındaki (mac/CouchSubs/UI/Yeni/SettingsPage.swift) her
#     katalog anahtarı iPhone uygulamasında da kullanılmalı (Android = iPhone kuralı 2. karşılaştırmayla Android'e taşır).
#  6. Telefon ayar modeli: Android AppSettings'in kalıcı ayarları ile ortak UserSettings + SubtitleStyle alanları (iPhone).
# Yeni bir ayar tek platformda birleşemez: bu altı karşılaştırmadan biri kırmızı olur.
# Bir tarafta olup öbüründe olmayan her şey ya eşlenmeli ya da scripts/parity-allowlist.json'da gerekçesiyle yazılmalı.
# İzin listesindeki bir kayıt artık fark değilse o da hatadır (liste eskimesin).
# Kullanım: python3 scripts/parity-check.py   (fark varsa çıkış kodu 1)
import json, pathlib, re, sys
import xml.etree.ElementTree as ET

ROOT = pathlib.Path(__file__).resolve().parent.parent
ALLOWLIST = ROOT / "scripts" / "parity-allowlist.json"
CATALOG = ROOT / "mac" / "CouchSubs" / "Resources" / "Localizable.xcstrings"
WIN_SETTINGS = ROOT / "windows" / "src" / "CouchSubs.Shell" / "Contracts.cs"
CORE_SETTINGS = ROOT / "core" / "Sources" / "CouchSubsCore" / "Pipeline" / "AppSettings.swift"
IOS_SCREENS = [ROOT / "couchsubs-ios" / "CouchSubs" / "UI" / name for name in ("Profile.swift", "SettingsPages.swift", "DubbingTile.swift", "LocalAISection.swift")] + [
    ROOT / "mac" / "CouchSubs" / "UI" / name for name in ("DubbingVoiceText.swift", "LocalAIText.swift", "KeySavedNoteText.swift", "Yeni/SubtitlePalette.swift")]
ANDROID_SCREENS = [ROOT / "couchsubs-android" / "app" / "src" / "main" / "java" / "com" / "couchsubs" / "mobile" / "ui" / name
                   for name in ("ProfileScreens.kt", "SettingsPages.kt", "DubbingTile.kt", "LocalAiSection.kt", "PairedTvCard.kt")]
CORE_STYLE = ROOT / "core" / "Sources" / "CouchSubsCore" / "SubtitleServer.swift"
WIN_STYLE = ROOT / "windows" / "src" / "CouchSubs.Core" / "SubtitleServer.cs"
ANDROID_STYLE = ROOT / "couchsubs-android" / "app" / "src" / "main" / "java" / "com" / "couchsubs" / "mobile" / "core" / "SubtitleServer.kt"
ANDROID_SETTINGS = ROOT / "couchsubs-android" / "app" / "src" / "main" / "java" / "com" / "couchsubs" / "mobile" / "settings" / "AppSettings.kt"
MAC_SETTINGS_PAGE = ROOT / "mac" / "CouchSubs" / "UI" / "Yeni" / "SettingsPage.swift"
IOS_APP = ROOT / "couchsubs-ios" / "CouchSubs"
ANDROID_EN = ROOT / "couchsubs-android" / "app" / "src" / "main" / "res" / "values-en" / "strings.xml"
CORE_FIXTURES = ROOT / "core" / "Tests" / "CouchSubsCoreTests" / "Fixtures"
ANDROID_FIXTURES = ROOT / "couchsubs-android" / "app" / "src" / "test" / "resources" / "fixtures"

_CORE = "core/Sources/CouchSubsCore/"
_WIN = "windows/src/CouchSubs.Core/"
_DROID = "couchsubs-android/app/src/main/java/com/couchsubs/mobile/core/"
_CORE_TESTS = "core/Tests/CouchSubsCoreTests/"
_WIN_TESTS = "windows/tests/CouchSubs.Core.Tests/"
_DROID_TESTS = "couchsubs-android/app/src/test/java/com/couchsubs/mobile/core/"

# 3. Ortak çekirdek yetenekleri: her yetenek her platformda (Mac/iPhone ortak çekirdeği, Windows, Android) kodda bulunmalı
# ve ortak deneme dosyasını okuyan testi olmalı. (platform, dosya, düzenli ifade) üçlüleri; biri eksikse denetim kırmızı.
# Android'de "RECENTER 13" gibi yanlış okunmuş tuş simgesi kutuda kalıyordu: markFree yalnız Mac ve Windows'taydı (#860).
CAPABILITIES = {
    "Ekranı Karart (#1584): yalnız çeviri sürerken kararır, parlaklık saklanıp açılınca geri yüklenir; dokununca, çeviri durunca, arka plana geçince açılır; otomatik karartma oturumda bir kez (ScreenDimmer)": [
        ("mac", _CORE + "ScreenDimmer.swift", r"public mutating func dim\(brightness: Double\?, translating: Bool\) -> Bool"),
        ("windows", _WIN + "ScreenDimmer.cs", r"public bool Dim\(double\? brightness, bool translating\)"),
        ("android", _DROID + "ScreenDimmer.kt", r"fun dim\(brightness: Float\?, translating: Boolean\): Boolean"),
        ("mac", _CORE_TESTS + "ScreenDimmerTests.swift", r"func testAutoDimOncePerSession"),
        ("windows", _WIN_TESTS + "ScreenDimmerTests.cs", r"void AutoDimOncePerSession"),
        ("android", _DROID_TESTS + "ScreenDimmerTest.kt", r"fun autoDimOncePerSession"),
        ("mac", _CORE_TESTS + "ScreenDimmerTests.swift", r"func testBackgroundWakes"),
        ("windows", _WIN_TESTS + "ScreenDimmerTests.cs", r"void BackgroundWakes"),
        ("android", _DROID_TESTS + "ScreenDimmerTest.kt", r"fun backgroundWakes"),
        ("mac", "mac/CouchSubs/UI/ScreenDimWindow.swift", r"final class ScreenDimWindowController"),
        ("mac", "couchsubs-ios/CouchSubs/UI/ScreenDim.swift", r"struct ScreenDimLayer: View"),
        ("windows", "windows/src/CouchSubs.App/Views/ScreenDimWindow.cs", r"internal sealed partial class ScreenDimWindow : Window"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/ScreenDim.kt", r"fun ScreenDimLayer\(\)"),
    ],
    "Kısa satırlara sarılmış cümle (GTA 6 haritasının dar kartı, başlığı okunmamış) otomatik ekran yazısında satır satır bölünmez, tek paragraf çevrilir (wrappedRun, #1555; wrapped-card.json)": [
        ("mac", _CORE + "RegionWatcher.swift", r"static func wrappedRun\(_ lines: \[TextLine\]\) -> \[Int\]\?"),
        ("windows", _WIN + "RegionWatcher.cs", r"internal static List<int>\? WrappedRun\(IReadOnlyList<TextLine> lines\)"),
        ("android", _DROID + "Areas.kt", r"internal fun wrappedRun\(lines: List<TextLine>\): List<TextLine>\?"),
        ("mac", _CORE_TESTS + "WrappedCardTests.swift", r"func testWrappedCardLinesStayOneParagraph"),
        ("windows", _WIN_TESTS + "WrappedCardTests.cs", r"void WrappedCardLinesStayOneParagraph"),
        ("android", _DROID_TESTS + "WrappedCardTest.kt", r"fun wrappedCardLinesStayOneParagraph"),
    ],
    "PS4 desteği: arama PS5 ve PS4'ü birlikte bulur, PS4'ün hedefi sistem yazılımından seçilir (ConsoleTarget), kayıt ve oturum konsolun türüyle yapılır, kayıtlı konsol yalnız kendi türüyle aranır": [
        ("mac", "remoteplay/Sources/RemotePlay/ConsoleKind.swift", r"public static func from\(kind: ConsoleKind, systemVersion: String\?\) -> Int"),
        ("windows", "windows/src/CouchSubs.RemotePlay/ConsoleKind.cs", r"public static int From\(ConsoleKind kind, string\? systemVersion\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/remoteplay/ConsoleKind.kt", r"fun from\(kind: ConsoleKind, systemVersion: String\?\): Int"),
        ("mac", "remoteplay/Sources/RemotePlay/StreamSession.swift", r"info\.ps5 = console\.kind == \.ps5"),
        ("windows", "windows/native/couchsubs_native.c", r"info\.ps5 = ps5 != 0"),
        ("android", "couchsubs-android/app/src/main/cpp/couchsubs-jni.c", r"info\.ps5 = ps5 == JNI_TRUE"),
        ("mac", "remoteplay/Sources/RemotePlay/Registration.swift", r"info\.target = ChiakiTarget\(rawValue: numericCast\(target\)\)"),
        ("windows", "windows/native/couchsubs_native.c", r"info\.target = \(ChiakiTarget\)target"),
        ("android", "couchsubs-android/app/src/main/cpp/couchsubs-jni.c", r"info\.target = \(ChiakiTarget\)target"),
        ("mac", "remoteplay/Tests/RemotePlayTests/ConsoleKindTests.swift", r"func testPs4TargetFollowsSystemVersion"),
        ("windows", "windows/tests/CouchSubs.RemotePlay.Tests/ConsoleKindTests.cs", r"void Ps4TargetFollowsSystemVersion"),
        ("android", "couchsubs-android/app/src/test/java/com/couchsubs/mobile/remoteplay/ConsoleKindTest.kt", r"fun ps4TargetFollowsSystemVersion"),
        ("mac", "remoteplay/Tests/RemotePlayTests/ConsoleKindTests.swift", r"func testOtherKindIsNotTheRegisteredConsole"),
        ("windows", "windows/tests/CouchSubs.RemotePlay.Tests/ConsoleKindTests.cs", r"void OtherKindIsNotTheRegisteredConsole"),
        ("android", "couchsubs-android/app/src/test/java/com/couchsubs/mobile/remoteplay/ConsoleKindTest.kt", r"fun otherKindIsNotTheRegisteredConsole"),
    ],
    "Yapay zekânın bozuk kodlamalı yanıtı (Mac Roman/Windows-1252 mojibake) onarılır, onarılamazsa bir kez yeniden istenir, sonra ücretsiz motora düşer (MojibakeRepair, #1551; mojibake-repair.json)": [
        ("mac", _CORE + "MojibakeRepair.swift", r"public static func repair\(_ text: String\) -> String"),
        ("windows", _WIN + "MojibakeRepair.cs", r"public static string Repair\(string text\)"),
        ("android", _DROID + "MojibakeRepair.kt", r"fun repair\(text: String\): String"),
        ("mac", _CORE + "AITranslation.swift", r"private func repairedEncoding\("),
        ("windows", "windows/src/CouchSubs.Translation/AiTranslator.cs", r"private async Task<string\[\]> RepairedEncodingAsync\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/translation/OnlineTranslators.kt", r"private fun repairedEncoding\("),
        ("mac", _CORE_TESTS + "AITranslationTests.swift", r"func testSharedMojibakeCases"),
        ("windows", _WIN_TESTS + "MojibakeRepairTests.cs", r"void SharedMojibakeCases"),
        ("android", _DROID_TESTS + "MojibakeRepairTest.kt", r"fun sharedMojibakeCases"),
        ("mac", _CORE_TESTS + "AITranslationTests.swift", r"func testUnrepairableEncodingIsAskedAgainThenFallsBack"),
        ("windows", "windows/tests/CouchSubs.Translation.Tests/AiTranslatorTests.cs", r"Task UnrepairableEncodingIsAskedAgainThenFallsBack"),
        ("android", "couchsubs-android/app/src/test/java/com/couchsubs/mobile/translation/BrokenEncodingTest.kt", r"fun unrepairableEncodingIsAskedAgainThenFallsBack"),
    ],
    "Yalnız ünlemden oluşan altyazı satırı (\"Hey!\", \"Oh.\", \"Lucia: Uh...\") çeviri motoruna ve pakete gitmez, aslı gösterilir; ünlem + anlamlı söz normal çevrilir (Interjection.isOnly, #1576; interjections.json)": [
        ("mac", _CORE + "Interjection.swift", r"public static func isOnly\(_ text: String\) -> Bool"),
        ("windows", _WIN + "Interjection.cs", r"public static bool IsOnly\(string text\)"),
        ("android", _DROID + "Interjection.kt", r"fun isOnly\(text: String\): Boolean"),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"if Interjection\.isOnly\(source\)"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"if \(Interjection\.IsOnly\(source\)\) return ShowOriginal\(request\)"),
        ("android", _DROID + "SubtitlePipeline.kt", r"if \(Interjection\.isOnly\(source\)\) return showOriginal\(request\)"),
        ("mac", _CORE_TESTS + "InterjectionTests.swift", r"func testSharedInterjectionCases"),
        ("windows", _WIN_TESTS + "InterjectionTests.cs", r"void SharedInterjectionCases"),
        ("android", _DROID_TESTS + "InterjectionTest.kt", r"fun sharedInterjectionCases"),
        ("mac", _CORE_TESTS + "InterjectionTests.swift", r"func testPackTranslationDoesNotOverrideInterjection"),
        ("windows", _WIN_TESTS + "InterjectionTests.cs", r"Task PackTranslationDoesNotOverrideInterjection"),
        ("android", _DROID_TESTS + "InterjectionTest.kt", r"fun packTranslationDoesNotOverrideInterjection"),
    ],
    "Tuş ipucu sayılmış yazının simgesiz okunuşu da altyazı gibi çevrilmez (LearnedPrompts, Lies of P #1576; learned-prompts.json)": [
        ("mac", _CORE + "LearnedPrompts.swift", r"public mutating func filter\(_ reading: Reading\) -> Reading"),
        ("windows", _WIN + "LearnedPrompts.cs", r"public Reading Filter\(Reading reading\)"),
        ("android", _DROID + "LearnedPrompts.kt", r"fun filter\(reading: Reading\): Reading"),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"learnedPrompts\.filter\(seen\)"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"learnedPrompts\.Filter\(seen\)"),
        ("android", _DROID + "SubtitlePipeline.kt", r"learnedPrompts\.filter\(seen\)"),
        ("mac", _CORE_TESTS + "LearnedPromptsTests.swift", r"learned-prompts\.json"),
        ("windows", _WIN_TESTS + "LearnedPromptsTests.cs", r"learned-prompts\.json"),
        ("android", _DROID_TESTS + "LearnedPromptsTest.kt", r"learned-prompts\.json"),
    ],
    "Simge harfi iki noktaya ya da eyleme yapışık tuş ipucu ve 'simge :Eylem' tuş çubuğu çevrilmez (Elden Ring #1677; learned-prompts.json)": [
        ("mac", _CORE + "Reading.swift", r"static func isColonActionPrompt\(_ line: String\) -> Bool"),
        ("windows", _WIN + "Reading.cs", r"internal static bool IsColonActionPrompt\(string line\)"),
        ("android", _DROID + "Reading.kt", r"internal fun isColonActionPrompt\(line: String\): Boolean"),
        ("mac", _CORE + "LearnedPrompts.swift", r"ButtonPrompts\.withoutColonGlyphs\(line\)"),
        ("windows", _WIN + "LearnedPrompts.cs", r"ButtonPrompts\.WithoutColonGlyphs\(line\)"),
        ("android", _DROID + "LearnedPrompts.kt", r"ButtonPrompts\.withoutColonGlyphs\(line\)"),
    ],
    "PS5'in harfleri düzleşmiş Türkçe menüsü ek alanda çevrilmez, çeviri Türkçe harfler düzleştirilerek aslıyla karşılaştırılır, tek başına okunmuş 1-4 harflik kırıntı çizilmez (TurkishText.isFolded/isUnchanged, StrayWord, #1443; turkish-menu.json)": [
        ("mac", _CORE + "TurkishText.swift", r"public static func isUnchanged\(_ source: String, _ translation: String\) -> Bool"),
        ("windows", _WIN + "TurkishText.cs", r"public static bool IsUnchanged\(string source, string translation\)"),
        ("android", _DROID + "TurkishText.kt", r"fun isUnchanged\(source: String, translation: String\): Boolean"),
        ("mac", _CORE + "StrayWord.swift", r"public static func isStray\(_ text: String\) -> Bool"),
        ("windows", _WIN + "StrayWord.cs", r"public static bool IsStray\(string text\)"),
        ("android", _DROID + "StrayWord.kt", r"fun isStray\(text: String\): Boolean"),
        ("mac", _CORE + "RegionWatcher.swift", r"TurkishText\.isUnchanged\(IconText\.plain"),
        ("windows", _WIN + "RegionWatcher.cs", r"TurkishText\.IsUnchanged\(IconText\.Plain"),
        ("android", _DROID + "Areas.kt", r"TurkishText\.isUnchanged\(IconText\.plain"),
        ("mac", _CORE_TESTS + "TurkishTextTests.swift", r"func testSharedTurkishMenuCases"),
        ("windows", _WIN_TESTS + "TurkishTextTests.cs", r"void SharedTurkishMenuCases"),
        ("android", _DROID_TESTS + "TurkishTextTest.kt", r"fun sharedTurkishMenuCases"),
    ],
    "Konsolun Türkçe arayüzünde (PS5'in Türkçe ana ekranı, oyun kartı, ayarlar) ekran yazısı çevrilmez, çizilmez; oyun kartlarının İngilizce logoları da; PS5'in oyun sırasındaki bildirimleri sayılmaz (TurkishText.consoleLines, #1576; console-screen.json)": [
        ("mac", _CORE + "TurkishText.swift", r"public static func consoleLines\(_ paragraphs: \[String\]\) -> Int"),
        ("windows", _WIN + "TurkishText.cs", r"public static int ConsoleLines\(IEnumerable<string> paragraphs\)"),
        ("android", _DROID + "TurkishText.kt", r"fun consoleLines\(paragraphs: List<String>\): Int"),
        ("mac", _CORE + "RegionWatcher.swift", r"TurkishText\.consoleLines\(candidate\.paragraphs\)"),
        ("windows", _WIN + "RegionWatcher.cs", r"TurkishText\.ConsoleLines\(candidate\.Paragraphs\)"),
        ("android", _DROID + "Areas.kt", r"TurkishText\.consoleLines\(candidate\.paragraphs\)"),
        ("mac", _CORE_TESTS + "TurkishTextTests.swift", r"func testSharedConsoleScreenCases"),
        ("windows", _WIN_TESTS + "TurkishTextTests.cs", r"void SharedConsoleScreenCases"),
        ("android", _DROID_TESTS + "TurkishTextTest.kt", r"fun sharedConsoleScreenCases"),
        ("mac", _CORE_TESTS + "RegionWatcherTests.swift", r"func testTurkishConsoleScreenIsNotTranslatedAndClearsDrawnBoxes"),
        ("windows", _WIN_TESTS + "RegionWatcherTests.cs", r"Task TurkishConsoleScreenIsNotTranslatedAndClearsDrawnBoxes"),
        ("android", _DROID_TESTS + "TurkishTextTest.kt", r"fun turkishConsoleScreenIsNotTranslatedAndClearsDrawnBoxes"),
    ],
    "GTA 6 sağ alt bildirim kartı: altyazı alanından bağımsız, koyu yazı kuralından önce ayrılır, kartın tamamı kendi yerinde (NoticeCard, #1443)": [
        ("mac", _CORE + "NoticeCard.swift", r"public static func split\("),
        ("windows", _WIN + "NoticeCard.cs", r"public static \(Reading Kept, List<\(Reading Block, TextBox Card\)> Cards\) Split\("),
        ("android", _DROID + "NoticeCard.kt", r"fun split\("),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"NoticeCard\.split\("),
        ("windows", _WIN + "SubtitlePipeline.cs", r"NoticeCard\.Split\("),
        ("android", _DROID + "SubtitlePipeline.kt", r"NoticeCard\.split\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"NoticeCard\.enabled\("),
        ("iphone", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"NoticeCard\.enabled\("),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"NoticeCard\.Enabled\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"NoticeCard\.enabled\("),
        ("mac", _CORE_TESTS + "NoticeCardTests.swift", r"func testRealNotificationCardIsFoundWhole"),
        ("windows", _WIN_TESTS + "NoticeCardTests.cs", r"void RealNotificationCardIsFoundWhole"),
        ("android", _DROID_TESTS + "NoticeCardTest.kt", r"fun realNotificationCardIsFoundWhole"),
    ],
    "GTA 6 kartı bulunamayan sağ kenar bloğu altyazı değildir; bildirim alanıyla çakışan ekran yazısı çizilmez (NoticeCard.withoutSide, ScreenLock.blocks, #1443)": [
        ("mac", _CORE + "NoticeCard.swift", r"public static func withoutSide\("),
        ("windows", _WIN + "NoticeCard.cs", r"public static \(Reading Kept, List<Reading> Side\) WithoutSide\("),
        ("android", _DROID + "NoticeCard.kt", r"fun withoutSide\("),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"NoticeCard\.withoutSide\("),
        ("windows", _WIN + "SubtitlePipeline.cs", r"NoticeCard\.WithoutSide\("),
        ("android", _DROID + "SubtitlePipeline.kt", r"NoticeCard\.withoutSide\("),
        ("mac", _CORE + "ScreenLock.swift", r"static func blocks\(_ id: String\) -> Bool \{ id == MissionLine\.areaId \|\| ScreenNotices\.isNotice"),
        ("windows", _WIN + "ScreenLock.cs", r"internal static bool Blocks\(string id\) => id == MissionLine\.AreaId \|\| ScreenNotices\.IsNotice"),
        ("android", _DROID + "ScreenLock.kt", r"fun blocks\(id: String\): Boolean = id == MissionLine\.AREA_ID \|\| ScreenNotices\.isNotice"),
        ("mac", _CORE_TESTS + "NoticeCardTests.swift", r"func testSideBlocksWithoutACardAreNotSubtitles"),
        ("windows", _WIN_TESTS + "NoticeCardTests.cs", r"void SideBlocksWithoutACardAreNotSubtitles"),
        ("android", _DROID_TESTS + "NoticeCardTest.kt", r"fun sideBlocksWithoutACardAreNotSubtitles"),
        ("mac", _CORE_TESTS + "ScreenLockTests.swift", r"func testNoticeCardHidesTheScreenTextReadingOfTheSameCard"),
        ("windows", _WIN_TESTS + "ScreenLockTests.cs", r"void NoticeCardHidesTheScreenTextReadingOfTheSameCard"),
        ("android", _DROID_TESTS + "ScreenLockTest.kt", r"fun noticeCardHidesTheScreenTextReadingOfTheSameCard"),
    ],
    "GTA 6 telefonu karanlıkta ekran ışığıyla tutulur, telefon açıkken başka yolların telefonun alanındaki satırları bastırılır (PhoneGlow, PhoneShield, #1443; phone-glow.json)": [
        ("mac", _CORE + "PhoneGlow.swift", r"static func holds\(_ recorded: Glow, _ current: Glow\)"),
        ("windows", _WIN + "PhoneGlow.cs", r"internal static bool Holds\(Glow recorded, Glow current\)"),
        ("android", _DROID + "PhoneGlow.kt", r"fun holds\(recorded: Glow, current: Glow\)"),
        ("mac", _CORE + "GamePhoneTracker.swift", r"PhoneGlow\.holds\("),
        ("windows", _WIN + "GamePhoneTracker.cs", r"PhoneGlow\.Holds\("),
        ("android", _DROID + "GamePhoneTracker.kt", r"PhoneGlow\.holds\("),
        ("mac", _CORE + "PhoneRegionSession.swift", r"PhoneGlow\.holds\("),
        ("windows", _WIN + "RegionWatcher.Phone.cs", r"PhoneGlow\.Holds\("),
        ("mac", _CORE + "PhoneShield.swift", r"public static func filter\("),
        ("windows", _WIN + "PhoneShield.cs", r"public static \(Reading Kept, int Dropped\) Filter\("),
        ("android", _DROID + "PhoneShield.kt", r"fun filter\("),
        ("mac", _CORE + "RegionWatcher.swift", r"PhoneShield\.filter\("),
        ("windows", _WIN + "RegionWatcher.cs", r"PhoneShield\.Filter\("),
        ("android", _DROID + "Areas.kt", r"PhoneShield\.filter\("),
        ("mac", _CORE_TESTS + "PhoneGlowTests.swift", r"func testDarkPhoneIsHeldByItsScreenAndClosesWhenLowered"),
        ("windows", _WIN_TESTS + "PhoneGlowTests.cs", r"void DarkPhoneIsHeldByItsScreenAndClosesWhenLowered"),
        ("android", _DROID_TESTS + "PhoneGlowTest.kt", r"fun darkPhoneIsHeldByItsScreenAndClosesWhenLowered"),
    ],
    # beta.113 (#1443, Windows): oyuncu telefonda uygulama değiştirince ekranın tonu kayıtlıdan çok sapıyor, iz de 0,8'in
    # hemen altında (%73–77) kalıyordu; telefon karanlıkta ~1 sn'de kapanıyordu.
    "Karanlıkta ışıklı ekran ve kısmen tutan iz birlikte açık telefonu tutar (PhoneGlow.partialPrint, #1443; phone-glow.json holdsWithPrint)": [
        ("mac", _CORE + "PhoneGlow.swift", r"static func holds\(_ recorded: Glow, _ current: Glow, print similarity: Double\)"),
        ("windows", _WIN + "PhoneGlow.cs", r"internal static bool Holds\(Glow recorded, Glow current, double similarity\)"),
        ("android", _DROID + "PhoneGlow.kt", r"fun holds\(recorded: Glow, current: Glow, similarity: Double\)"),
        ("mac", _CORE + "GamePhoneTracker.swift", r"PhoneGlow\.holds\(glow, \$0, print: lastSimilarity\)"),
        ("windows", _WIN + "GamePhoneTracker.cs", r"PhoneGlow\.Holds\(recorded, current, lastSimilarity\)"),
        ("android", _DROID + "GamePhoneTracker.kt", r"PhoneGlow\.holds\(recorded, measured, lastSimilarity\)"),
        ("mac", _CORE_TESTS + "PhoneGlowTests.swift", r"func testLitScreenWithPartialPrintHoldsThePhone"),
        ("windows", _WIN_TESTS + "PhoneGlowTests.cs", r"void LitScreenWithPartialPrintHoldsThePhone"),
        ("android", _DROID_TESTS + "PhoneGlowTest.kt", r"fun litScreenWithPartialPrintHoldsThePhone"),
    ],
    "Altyazı hattının telefon takibi de karanlıkta ekran ışığıyla tutulur, telefonun yazıları altyazı sayılmaz (PhoneGlowKeeper, #1443; phone-glow.json subtitle)": [
        ("mac", _CORE + "PhoneGlow.swift", r"struct PhoneGlowKeeper"),
        ("windows", _WIN + "PhoneGlowKeeper.cs", r"internal sealed class PhoneGlowKeeper"),
        ("android", _DROID + "PhoneGlowKeeper.kt", r"class PhoneGlowKeeper"),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"glowing: glowing\.holds"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"HeldPhone\(found, phone, ref phoneMisses, glowing\.Holds\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"subtitlePhoneGlow\.observe\("),
        ("mac", _CORE_TESTS + "PhoneGlowTests.swift", r"func testSubtitlePipelineHoldsTheDarkPhoneByItsScreen"),
        ("windows", _WIN_TESTS + "PhoneGlowTests.cs", r"void SubtitlePipelineHoldsTheDarkPhoneByItsScreen"),
        ("android", _DROID_TESTS + "PhoneGlowTest.kt", r"fun subtitlePipelineHoldsTheDarkPhoneByItsScreen"),
    ],
    "Altyazı kutusunun opaklığı ve ayarlardaki Koyuluk notu: Örtsün'de en yeni satır tam opak, önizleme TV gibi (box-opacity.json)": [
        ("mac", _CORE + "OverlayCover.swift", r"func darknessFixedByCover\(placement: SubtitlePlacement, background: Int\)"),
        ("windows", "windows/src/CouchSubs.Shell/OverlayPlacement.cs", r"bool DarknessFixedByCover\("),
        ("android", _DROID + "OverlayCover.kt", r"fun darknessFixedByCover\(placement: SubtitlePlacement, background: Int\)"),
        ("mac", "mac/CouchSubs/UI/Yeni/SettingsPage.swift", r"OverlayCover\.darknessFixedByCover\("),
        ("iphone", "couchsubs-ios/CouchSubs/UI/SettingsPages.swift", r"OverlayCover\.darknessFixedByCover\("),
        ("windows", "windows/src/CouchSubs.App/Views/AppearanceEditor.cs", r"OverlayPlacement\.DarknessFixedByCover\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/SettingsPages.kt", r"OverlayCover\.darknessFixedByCover\("),
        ("mac", _CORE_TESTS + "OverlayCoverTests.swift", r"func testSharedBoxOpacityCases"),
        ("windows", "windows/tests/CouchSubs.Shell.Tests/OverlayPlacementTests.cs", r"void SharedBoxOpacityCases"),
        ("android", _DROID_TESTS + "OverlayCoverTest.kt", r"fun sharedBoxOpacityCases"),
    ],
    "Ekran kilidi: kararlı ekran yazısı kilitlenir, küçük değişiklikte kutu taşınmaz/eklenmez/kalkmaz, ekran önbelleği (ScreenLock)": [
        ("mac", _CORE + "ScreenLock.swift", r"func observe\(_ blocks: \[Block\], at now: Int"),
        ("windows", _WIN + "ScreenLock.cs", r"internal List<Send> Observe\(IReadOnlyList<Block> blocks, long now"),
        ("android", _DROID + "ScreenLock.kt", r"fun observe\(blocks: List<Block>, now: Long"),
        ("mac", _CORE + "RegionWatcher.swift", r"screenLock\.observe\("),
        ("windows", _WIN + "RegionWatcher.cs", r"screenLock\.Observe\("),
        ("android", _DROID + "Areas.kt", r"screenLock\.observe\("),
        ("mac", _CORE_TESTS + "ScreenLockTests.swift", r"func testReplayOfMenusAndCardsKeepsLockedBoxesStill"),
        ("windows", _WIN_TESTS + "ScreenLockTests.cs", r"Task ReplayOfMenusAndCardsKeepsLockedBoxesStill"),
        ("android", _DROID_TESTS + "ScreenLockTest.kt", r"fun replayOfMenusAndCardsKeepsLockedBoxesStill"),
    ],
    "Ekran kilidi hazır alanları da kapsar, yollar (görev kutusu > otomatik ekran yazısı > hazır alan) üst üste binmez (#1391)": [
        ("mac", _CORE + "ScreenLock.swift", r"func merge\("),
        ("windows", _WIN + "ScreenLock.cs", r"internal List<Block> Merge\("),
        ("android", _DROID + "ScreenLock.kt", r"fun merge\("),
        ("mac", _CORE + "ScreenLock.swift", r"static let unreadMs = 1500"),
        ("windows", _WIN + "ScreenLock.cs", r"internal const long UnreadMs = 1500"),
        ("android", _DROID + "ScreenLock.kt", r"const val UNREAD_MS = 1500L"),
        ("mac", _CORE + "RegionWatcher.swift", r"screenLock\.block\(id:"),
        ("windows", _WIN + "RegionWatcher.cs", r"screenLock\.Blocker\("),
        ("android", _DROID + "Areas.kt", r"screenLock\.block\("),
        ("mac", _CORE_TESTS + "ScreenLockTests.swift", r"func testMapAndQuestListKeepBoxesStillAcrossPresetAndAutoRoutes"),
        ("windows", _WIN_TESTS + "ScreenLockTests.cs", r"Task MapAndQuestListKeepBoxesStillAcrossPresetAndAutoRoutes"),
        ("android", _DROID_TESTS + "ScreenLockTest.kt", r"fun mapAndQuestListKeepBoxesStillAcrossPresetAndAutoRoutes"),
    ],
    "GTA 6 telefon paneli saydam altyazı penceresinde kartsız balonlar (stacked)": [
        ("mac", _CORE + "ScreenPhoneCard.swift", r"public static func stacked\("),
        ("mac", "mac/CouchSubs/UI/StreamWindow.swift", r"ScreenPhoneCard\.stacked\("),
        ("windows", _WIN + "ScreenPhoneCard.cs", r"public static ChatPanel Stacked\("),
        ("windows", "windows/src/CouchSubs.App/Views/PhoneBlocksCanvas.cs", r"ScreenPhoneCard\.Stacked\("),
        ("android", _DROID + "ScreenPhoneCard.kt", r"fun stacked\("),
        ("mac", _CORE_TESTS + "ScreenPhoneCardTests.swift", r"func testStackedPanelInTheOverlayWindowKeepsTheAlignedLook"),
        ("windows", _WIN_TESTS + "ScreenPhoneCardTests.cs", r"void StackedPanelInTheOverlayWindowKeepsTheAlignedLook"),
        ("android", _DROID_TESTS + "ScreenPhoneCardTest.kt", r"fun stackedPanelInTheOverlayWindowKeepsTheAlignedLook"),
    ],
    "Menüde seçim/liste kaydında satır farkı, değişmeyen satır kalkmaz (carriedRows, #1359, #1362)": [
        ("mac", _CORE + "RegionWatcher.swift", r"static func carriedRows\("),
        ("windows", _WIN + "RegionWatcher.cs", r"CarriedRows\("),
        ("android", _DROID + "Areas.kt", r"fun carriedRows\("),
        ("mac", _CORE_TESTS + "MenuRowsTests.swift", r"func testSharedCarriedRows"),
        ("windows", _WIN_TESTS + "MenuRowsTests.cs", r"void SharedCarriedRows"),
        ("android", _DROID_TESTS + "MenuRowsTest.kt", r"fun sharedCarriedRows"),
    ],
    "Menü sekme şeridi: uçta simge olsa da sekmelere bölünür, gruplar satır satır soldan sağa dizilir (#1372)": [
        ("mac", _CORE + "ScreenTranslation.swift", r"static func textHeight\("),
        ("windows", _WIN + "ScreenTranslation.cs", r"static double TextHeight\("),
        ("android", _DROID + "ScreenTranslation.kt", r"fun textHeight\("),
        ("mac", _CORE + "RegionWatcher.swift", r"static func readingOrder\("),
        ("windows", _WIN + "RegionWatcher.cs", r"ReadingOrder\("),
        ("android", _DROID + "Areas.kt", r"fun readingOrder\("),
        ("mac", _CORE + "ScreenTranslation.swift", r"static func isNamePair\("),
        ("windows", _WIN + "ScreenTranslation.cs", r"static bool IsNamePair\("),
        ("android", _DROID + "ScreenTranslation.kt", r"fun isNamePair\("),
        ("mac", _CORE_TESTS + "TabStripTests.swift", r"func testTabsKeepTheirOrderEveryFrame"),
        ("windows", _WIN_TESTS + "TabStripTests.cs", r"void TabsKeepTheirOrderEveryFrame"),
        ("android", _DROID_TESTS + "TabStripTest.kt", r"fun tabsKeepTheirOrderEveryFrame"),
    ],
    "Görüntüden tuş simgesi bulma (markFree)": [
        ("mac", _CORE + "ButtonIcons.swift", r"static func markFree\("),
        ("windows", _WIN + "ButtonIcons.cs", r"public static TextLine MarkFree\("),
        ("android", _DROID + "ButtonIcons.kt", r"fun markFree\("),
    ],
    "Renksiz simge denetimi (portre/harita simge sayılmaz)": [
        ("mac", _CORE + "ButtonIcons.swift", r"static func isColourless\("),
        ("windows", _WIN + "ButtonIcons.cs", r"static bool IsColourless\("),
        ("android", _DROID + "ButtonIcons.kt", r"fun isColourless\("),
    ],
    "\"Ekranı çevir\"de satır ucundaki kısa parçayı görüntüden doğrulama (hasShortEdge)": [
        ("mac", _CORE + "ScreenTranslation.swift", r"hasShortEdge\(line\) \? ButtonIcons\.markFree"),
        ("windows", _WIN + "ScreenTranslation.cs", r"HasShortEdge\(line\) \? ButtonIcons\.MarkFree"),
        ("android", _DROID + "ScreenTranslation.kt", r"hasShortEdge\(line\) -> ButtonIcons\.markFree"),
    ],
    "Ek alanda görüntüden tuş simgesi (otomatik alanda yalnız renksiz)": [
        ("mac", _CORE + "RegionWatcher.swift", r"withButtonIcons\(frame: frame, monochrome: auto\)"),
        ("windows", _WIN + "RegionWatcher.cs", r"WithButtonIcons\(frame, monochrome: auto\)"),
        ("android", _DROID + "Areas.kt", r"withButtonIcons\(frame, color, monochrome = auto\)"),
    ],
    "Otomatik/hazır alanda kısa etiketler ayrı blok (autoGroups)": [
        ("mac", _CORE + "RegionWatcher.swift", r"static func autoGroups\("),
        ("windows", _WIN + "RegionWatcher.cs", r"AutoGroups\("),
        ("android", _DROID + "Areas.kt", r"fun autoGroups\("),
    ],
    "Ortak deneme dosyası free-button-icons.json": [
        ("mac", _CORE_TESTS + "FreeButtonIconsTests.swift", r"free-button-icons\.json"),
        ("windows", _WIN_TESTS + "FreeButtonIconsTests.cs", r"free-button-icons\.json"),
        ("android", _DROID_TESTS + "FreeButtonIconsTest.kt", r"free-button-icons\.json"),
    ],
    "Arayüz sözlüğü: tuş çubuğu sözlük biçimiyle, menü etiketi özgün biçimiyle (translate / translateLabel / translateLabelLoosely)": [
        ("mac", _CORE + "UiCommands.swift", r"static func translateLabelLoosely\("),
        ("windows", _WIN + "UiCommands.cs", r"public static string\? TranslateLabelLoosely\("),
        ("android", _DROID + "UiCommands.kt", r"fun translateLabelLoosely\("),
    ],
    "Ortak deneme dosyası ui-commands.json": [
        ("mac", _CORE_TESTS + "UiCommandsTests.swift", r"ui-commands\.json"),
        ("windows", _WIN_TESTS + "UiCommandsTests.cs", r"ui-commands\.json"),
        ("android", _DROID_TESTS + "UiCommandsTest.kt", r"ui-commands\.json"),
    ],
    # Sinan Bey beta.100 (3380-3383): menünün geçmiş listesi altyazı sanılmaz, satır parçaları birleşir, kesik satır
    # çevrilmez, liste kayınca eski kutular kalkar; her platformun altyazı hattında ve ekran yazısında olmalı.
    "Menü geçmiş listesi (IsHistoryList, JoinedPieces, CutAtAreaEdge, ListMoved, NoteList)": [
        ("mac", _CORE + "Reading.swift", r"public var isHistoryList"),
        ("mac", _CORE + "RegionWatcher.swift", r"static func listMoved\("),
        ("mac", _CORE + "ScreenTextDetector.swift", r"public func noteList\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"pipeline\.onList"),
        ("mac", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"pipeline\.onList"),
        ("windows", _WIN + "Reading.cs", r"public bool IsHistoryList"),
        ("windows", _WIN + "RegionWatcher.cs", r"static bool ListMoved\("),
        ("windows", _WIN + "ScreenTextDetector.cs", r"public void NoteList\("),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"ListRead ="),
        ("android", _DROID + "Reading.kt", r"val isHistoryList"),
        ("android", _DROID + "Areas.kt", r"fun listMoved\("),
        ("android", _DROID + "ScreenTextDetector.kt", r"fun noteList\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"onList ="),
        ("mac", _CORE_TESTS + "MenuListTests.swift", r"menu-list\.json"),
        ("windows", _WIN_TESTS + "MenuListTests.cs", r"menu-list\.json"),
        ("android", _DROID_TESTS + "MenuListTest.kt", r"menu-list\.json"),
    ],
    "Ortak deneme dosyası screen-menu.json": [
        ("mac", _CORE_TESTS + "ScreenMenuBarTests.swift", r"screen-menu\.json"),
        ("windows", _WIN_TESTS + "ScreenMenuBarTests.cs", r"screen-menu\.json"),
        ("android", _DROID_TESTS + "ScreenMenuBarTest.kt", r"screen-menu\.json"),
    ],
    "Ortak deneme dosyası mission-card.json": [
        ("mac", _CORE_TESTS + "MissionCardTests.swift", r"mission-card\.json"),
        ("windows", _WIN_TESTS + "MissionCardTests.cs", r"mission-card\.json"),
        ("android", _DROID_TESTS + "MissionCardTest.kt", r"mission-card\.json"),
    ],
    # GitHub #1124: altyazı alanındaki duvar ilanı (açık zeminde koyu yazı) altyazı sayılıyordu; kural ve oturumda kendini
    # kapatması (koyu altyazılı oyun) her platformun altyazı hattında olmalı.
    "Açık zeminde koyu yazı altyazı değil (InkTone, DarkInkStyle)": [
        ("mac", _CORE + "InkTone.swift", r"static func isDarkOnLight\("),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"InkTone\.sampler\("),
        ("windows", _WIN + "InkTone.cs", r"public static bool IsDarkOnLight\("),
        ("windows", _WIN + "SubtitlePipeline.cs", r"InkTone\.Sampler\("),
        ("android", _DROID + "InkTone.kt", r"fun isDarkOnLight\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"InkTone\.sampler\("),
    ],
    "Ortak deneme dosyası dark-ink.json": [
        ("mac", _CORE_TESTS + "InkToneTests.swift", r"dark-ink\.json"),
        ("windows", _WIN_TESTS + "InkToneTests.cs", r"dark-ink\.json"),
        ("android", _DROID_TESTS + "InkToneTest.kt", r"dark-ink\.json"),
    ],
    # Dublajda adından cinsiyeti anlaşılmayan karakter kadın sesine düşüyordu (GTA 6 Jason): "Tanınmayan karakterlerin
    # sesi" dört platformda aynı seçim, eski kayıt bir kez düzeltilir.
    "Dublajda tanınmayan karakterin sesi (setUnknownGender) ve eski kaydın düzeltilmesi": [
        ("mac", _CORE + "Dubbing/VoiceCast.swift", r"func setUnknownGender\("),
        ("mac", _CORE + "Dubbing/VoiceCast.swift", r"func upgradingRules\("),
        ("mac", "mac/CouchSubs/UI/DubbingCard.swift", r"setUnknownGender\("),
        ("mac", "couchsubs-ios/CouchSubs/UI/DubbingTile.swift", r"setUnknownGender\("),
        ("windows", _WIN + "Dubbing/VoiceCast.cs", r"public void SetUnknownGender\("),
        ("windows", _WIN + "Dubbing/VoiceCast.cs", r"private void UpgradeRules\("),
        ("windows", "windows/src/CouchSubs.App/Views/DubbingCard.xaml.cs", r"SetUnknownGender\("),
        ("android", _DROID + "Dubbing.kt", r"fun setUnknownGender\("),
        ("android", _DROID + "Dubbing.kt", r"fun upgradeRules\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/DubbingTile.kt", r"setUnknownGender\("),
    ],
    "Ortak deneme dosyası voice-cast.json": [
        ("mac", _CORE_TESTS + "DubbingTests.swift", r"voice-cast\.json"),
        ("windows", _WIN_TESTS + "DubbingTests.cs", r"voice-cast\.json"),
        ("android", _DROID_TESTS + "DubbingTest.kt", r"voice-cast\.json"),
    ],
    # Yalnız masaüstü (#853): Xbox seçiliyken görüntü Xbox uygulaması / play.xbox.com / capture card ile OBS penceresinden
    # okunur, CouchSubs Xbox'a bağlanmaz. iPhone ve Android'de okunacak bilgisayar penceresi yoktur; telefonlarda bu seçim
    # bilinçli olarak yoktur (Android = iPhone eşitliği bozulmaz). Windows = Mac eşitliği burada denetlenir.
    "Xbox'ta seçilen pencereden okuma, Xbox'a bağlanmadan (yalnız masaüstü)": [
        ("mac", "mac/CouchSubs/AppModel+CaptureWindow.swift", r"var readsXboxWindow: Bool"),
        ("mac", "mac/CouchSubs/UI/XboxViews.swift", r"model\.useXboxWindow\(\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public bool XboxReadsWindow =>"),
        ("windows", "windows/src/CouchSubs.App/Views/Steps/XboxLoginStep.xaml.cs", r"Controller\.UseXboxWindow\(\)"),
    ],
    # GitHub #854/#882: HUD kırıntısı görev sayılmaz, kırıntı konuşmayı attırmaz, ilk karede bozuk sözcük düzeltilir.
    "Okuma kırıntısı (isCrumb) ve bozuk sözcük düzeltmesi (repairsWords)": [
        ("mac", _CORE + "OcrNoise.swift", r"static func isCrumb\("),
        ("windows", _WIN + "OcrNoise.cs", r"public static bool IsCrumb\("),
        ("android", _DROID + "OcrNoise.kt", r"fun isCrumb\("),
        ("mac", _CORE + "SubtitleStabilizer.swift", r"static func repairsWords\("),
        ("windows", _WIN + "SubtitleStabilizer.cs", r"static bool RepairsWords\("),
        ("android", _DROID + "SubtitleStabilizer.kt", r"fun repairsWords\("),
        ("mac", _CORE + "MissionLine.swift", r"static func isCandidate\("),
        ("windows", _WIN + "MissionLine.cs", r"static bool IsCandidate\("),
        ("android", _DROID + "MissionLine.kt", r"fun isCandidate\("),
    ],
    "Ortak deneme dosyası ocr-crumbs.json": [
        ("mac", _CORE_TESTS + "OcrCrumbsTests.swift", r"ocr-crumbs\.json"),
        ("windows", _WIN_TESTS + "OcrCrumbsTests.cs", r"ocr-crumbs\.json"),
        ("android", _DROID_TESTS + "OcrCrumbsTest.kt", r"ocr-crumbs\.json"),
    ],
    # GitHub #1443 (GTA 6): konuşma işareti "II Let's go." okunuyor, aynı replik işaretli/işaretsiz ya da adlı/adsız iki
    # okunuşu arasında her karede gidip gelip TV'de yeniden çiziliyordu.
    "Satır başındaki konuşma işareti atılır, kısa okunuş ekrandaki uzun okunuşun yerine geri konmaz (#1443)": [
        ("mac", _CORE + "OcrNoise.swift", r"static func withoutLeadingMark\("),
        ("windows", _WIN + "OcrNoise.cs", r"public static string WithoutLeadingMark\("),
        ("android", _DROID + "OcrNoise.kt", r"fun withoutLeadingMark\("),
        ("mac", _CORE + "OcrNoise.swift", r"static func isMisreadIll\("),
        ("windows", _WIN + "OcrNoise.cs", r"static bool IsMisreadIll\("),
        ("android", _DROID + "OcrNoise.kt", r"fun isMisreadIll\("),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"joiningRows\(\)\.withoutLeadingMarks\(\)"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"JoiningRows\(\)\.WithoutLeadingMarks\(\)"),
        ("android", _DROID + "SubtitlePipeline.kt", r"joiningRows\(\)\.withoutLeadingMarks\(\)"),
        ("mac", _CORE + "SubtitleStabilizer.swift", r"static func isPart\("),
        ("windows", _WIN + "SubtitleStabilizer.cs", r"static bool IsPartOf\("),
        ("android", _DROID + "SubtitleStabilizer.kt", r"fun isPart\("),
        ("mac", _CORE_TESTS + "SpeakerMarkTests.swift", r"speaker-mark\.json"),
        ("windows", _WIN_TESTS + "SpeakerMarkTests.cs", r"speaker-mark\.json"),
        ("android", _DROID_TESTS + "SpeakerMarkTest.kt", r"speaker-mark\.json"),
    ],
    # beta.113 (#1443, Windows, GTA 6): konuşma işareti (".1-", "1_•") ve renkli ad ("Kat fill:", "Strat-Iger:", "Karin):")
    # her karede başka okunuyor, aynı replik ikinci, üçüncü kez çevrilip TV'de yeniden çiziliyor, ")" TV'ye çıkıyordu.
    # beta.116 (#1443, Windows, GTA 6): telefon/para göstergesi altyazının yerinde kesik adla okunuyor ("Tyr or. / $118*"),
    # satır başında simgenin okunuşu tek küçük harf kalıyordu ("e Please text me...").
    "Harfsiz sayılı kısa gösterge altyazı değildir; satır başındaki tek küçük harf simgedir (#1443; scene-text.json, speaker-mark.json)": [
        ("mac", _CORE + "SceneText.swift", r"static func isCounter\("),
        ("windows", _WIN + "SceneText.cs", r"internal static bool IsCounter\("),
        ("android", _DROID + "SceneText.kt", r"internal fun isCounter\("),
        ("mac", _CORE + "OcrNoise.swift", r"glyphLetters: Set<Character> = Set\(\"bcdefghjkmnpqrstvwxz\"\)"),
        ("windows", _WIN + "OcrNoise.cs", r"GlyphLetters = \"bcdefghjkmnpqrstvwxz\""),
        ("android", _DROID + "OcrNoise.kt", r"GLYPH_LETTERS = \"bcdefghjkmnpqrstvwxz\""),
    ],
    # beta.120 (#1576, Windows, GTA 6): renkli konuşan adı "I", "I.", "I:", "I -", "I, Ili.", "I h:" okunuyor, satır TV'ye
    # başında bu işaretle gidiyordu ("I. How you know what I was thinking?").
    "Renkli adın \"I.\"/\"I:\"/\"I -\" okunuşu satır başında işarettir (#1576; speaker-mark.json clean)": [
        ("mac", _CORE + "OcrNoise.swift", r"static func nameMark\("),
        ("windows", _WIN + "OcrNoise.cs", r"static bool\? NameMark\("),
        ("android", _DROID + "OcrNoise.kt", r"fun nameMark\("),
        ("mac", _CORE + "OcrNoise.swift", r"leadingMark\(tokens\[marks\]\) \?\? nameMark\(tokens, at: marks\)"),
        ("windows", _WIN + "OcrNoise.cs", r"LeadingMark\(tokens\[marks\]\) \?\? NameMark\(tokens, marks\)"),
        ("android", _DROID + "OcrNoise.kt", r"leadingMark\(tokens\[marks\]\) \?: nameMark\(tokens, marks\)"),
    ],
    # beta.121 (#1576, Windows, GTA 6): renkli ad "Y", "(Y.", "yr", "h' y" de okunuyordu ("Y Stupid-ass nigga."); üstteki
    # adı ilk karede okunmayan blokta ikinci konuşanın cevabı tek satıra birleşip ad sonradan eklenince öyle kalıyordu.
    "Renkli adın \"Y\"/\"(Y.\"/\"yr\" okunuşu işarettir; cevap satırı adsız blokta da kendi satırındadır (#1576)": [
        ("mac", _CORE + "OcrNoise.swift", r"static func isNameRemnant\("),
        ("windows", _WIN + "OcrNoise.cs", r"static bool IsNameRemnant\("),
        ("android", _DROID + "OcrNoise.kt", r"fun isNameRemnant\("),
        ("mac", _CORE + "SubtitleSegmenter.swift", r"static func startsReply\(_ line: String, after block: String\) -> Bool"),
        ("windows", "windows/src/CouchSubs.Translation/SubtitleSegmenter.cs", r"static bool StartsReply\(string line, string block\)"),
        ("android", _DROID + "SubtitleSegmenter.kt", r"fun startsReply\(line: String, block: String\): Boolean"),
    ],
    # beta.121 (#1576, Windows, GTA 6 ve Mortal Shell II): ünlem kesme ("Fuck you'"), "W" "VV", "T" "-r " okunuyor, çeviride
    # anlamsız karakter kalıyordu; "◯ : SPEAK WITH DAISY" tuş ipucu "e: SPEAK WITH DAISY" okunup çevriliyordu; sözü kesilen
    # konuşmanın ("…we can-") altındaki cevap tek satıra birleşiyordu.
    "Yazı tanımanın harf hataları onarılır; tek simgeli iki noktalı ipucu çevrilmez; sözü kesilen satırın cevabı ayrı (#1576; ocr-misreads.json letters, learned-prompts.json)": [
        ("mac", _CORE + "OcrLetters.swift", r"public static func repair\("),
        ("windows", _WIN + "OcrLetters.cs", r"public static string Repair\("),
        ("android", _DROID + "OcrLetters.kt", r"fun repair\("),
        ("mac", _CORE + "Reading.swift", r"OcrLetters\.repair\(LatinLookalikes\.fold\("),
        ("windows", _WIN + "Reading.cs", r"OcrLetters\.Repair\(LatinLookalikes\.Fold\("),
        ("android", _DROID + "Reading.kt", r"OcrLetters\.repair\(LatinLookalikes\.fold\("),
        ("mac", _CORE + "Reading.swift", r"static func isColonGlyphPrompt\("),
        ("windows", _WIN + "Reading.cs", r"static bool IsColonGlyphPrompt\("),
        ("android", _DROID + "Reading.kt", r"fun isColonGlyphPrompt\("),
        ("mac", _CORE + "SubtitleSegmenter.swift", r"let interrupted = "),
        ("windows", "windows/src/CouchSubs.Translation/SubtitleSegmenter.cs", r"var interrupted = "),
        ("android", _DROID + "SubtitleSegmenter.kt", r"val interrupted = "),
        ("mac", _CORE_TESTS + "OcrMisreadTests.swift", r"func testLetterMisreadsAreRepaired"),
        ("windows", _WIN_TESTS + "OcrMisreadTests.cs", r"void LetterMisreadsAreRepaired"),
        ("android", _DROID_TESTS + "OcrMisreadTest.kt", r"fun letterMisreadsAreRepaired"),
    ],
    "Bozuk okunmuş konuşan adı etiketi (\"I .utia:\", \"Aru t-es:\", \"res:\", \"At Adréq•\") atılır; iki noktası okunmamış ad (\"Andre, Hey easy…\") az önceki replikse yeniden çevrilmez (#1735; speaker-mark.json clean, prefixedReread)": [
        ("mac", _CORE + "OcrNoise.swift", r"static func garbledLabel\("),
        ("windows", _WIN + "OcrNoise.cs", r"internal static int GarbledLabel\("),
        ("android", _DROID + "OcrNoise.kt", r"internal fun garbledLabel\("),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"private static func isBareName\("),
        ("windows", _WIN + "SubtitlePipeline.cs", r"private static bool IsBareName\("),
        ("android", _DROID + "SubtitlePipeline.kt", r"private fun isBareName\("),
    ],
    "Başına çöp ya da bozuk ad okunmuş aynı replik yeniden çevrilmez; \"):\" ad ayracıdır (#1443; speaker-mark.json prefixedReread, speaker)": [
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"static func isPrefixedReread\("),
        ("windows", _WIN + "SubtitlePipeline.cs", r"internal static bool IsPrefixedReread\("),
        ("android", _DROID + "SubtitlePipeline.kt", r"internal fun isPrefixedReread\("),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"Self\.isPrefixedReread\(source, of: sent\.source\)"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"IsPrefixedReread\(source, sent\.Source\)"),
        ("android", _DROID + "SubtitlePipeline.kt", r"isPrefixedReread\(source, sent\.source\)"),
        ("mac", _CORE + "SpeakerPrefix.swift", r"\?\\\)\?\[:："),
        ("windows", _WIN + "SpeakerPrefix.cs", r"\?\\\)\?\[:："),
        ("android", _DROID + "SpeakerPrefix.kt", r"\?\\\\\)\?\[:："),
        ("mac", _CORE_TESTS + "SpeakerMarkTests.swift", r"func testPrefixedReadingIsTranslatedOnce"),
        ("windows", _WIN_TESTS + "SpeakerMarkTests.cs", r"Task PrefixedReadingIsTranslatedOnce"),
        ("android", _DROID_TESTS + "SpeakerMarkTest.kt", r"fun prefixedReadingIsTranslatedOnce"),
    ],
    "Satır sonundaki eşsiz kapanış imi (\"You in?)\", \"Yen!)\", \" |\") atılır; eşli parantez ve gülen yüz kalır (#1735; speaker-mark.json trailing)": [
        ("mac", _CORE + "OcrNoise.swift", r"static func withoutTrailingMark\("),
        ("windows", _WIN + "OcrNoise.cs", r"public static string WithoutTrailingMark\("),
        ("android", _DROID + "OcrNoise.kt", r"fun withoutTrailingMark\("),
        ("mac", _CORE + "Reading.swift", r"cleaned\.withoutTrailingMarks\(\)"),
        ("windows", _WIN + "Reading.cs", r"cleaned\.WithoutTrailingMarks\(\)"),
        ("android", _DROID + "Reading.kt", r"cleaned\.withoutTrailingMarks\(\)"),
        ("mac", _CORE_TESTS + "SpeakerMarkTests.swift", r"func testReadingDropsTrailingCloser"),
        ("windows", _WIN_TESTS + "SpeakerMarkTests.cs", r"void ReadingDropsTrailingCloser"),
        ("android", _DROID_TESTS + "SpeakerMarkTest.kt", r"fun readingDropsTrailingCloser"),
    ],
    # beta.89 (Mac, PS5 Türkçe ana ekranı): harfleri düz okunan Türkçe menü satırı paketle eşleşip çevriliyor, bozuk
    # parçası ("One [Ikan Ipufl") TV'de altyazı oluyor, döngü değişmeyen ekranda her 2,5 sn'de bir yineleniyordu.
    "Türkçe menü satırı, parçası ve çöp okuma altyazı sayılmaz; karara bağlanan satır ekranda durdukça sessiz (SettledText)": [
        ("mac", _CORE + "Pipeline/SettledText.swift", r"func isTargetFragment\("),
        ("windows", _WIN + "SettledText.cs", r"public bool IsTargetFragment\("),
        ("android", _DROID + "SettledText.kt", r"fun isTargetFragment\("),
        ("mac", _CORE + "TurkishText.swift", r"static func isFolded\("),
        ("windows", _WIN + "TurkishText.cs", r"public static bool IsFolded\("),
        ("android", _DROID + "TurkishText.kt", r"fun isFolded\("),
        ("mac", _CORE + "OcrNoise.swift", r"static func looksBracketGarbled\("),
        ("windows", _WIN + "OcrNoise.cs", r"public static bool LooksBracketGarbled\("),
        ("android", _DROID + "OcrNoise.kt", r"fun looksBracketGarbled\("),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"if quietDrop\(source, box: box\) \{ return \}"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"if \(QuietDrop\(source, box\)\) return null;"),
        ("android", _DROID + "SubtitlePipeline.kt", r"if \(quietDrop\(source, box\)\) return null"),
        ("mac", _CORE + "GamePacks.swift", r"if TurkishText\.looksTurkish\(text\) \{ return nil \}"),
        ("windows", "windows/src/CouchSubs.Translation/PackLookup.cs", r"if \(TurkishText\.LooksTurkish\(text\)\) return null;"),
        ("android", _DROID + "SubtitleSegmenter.kt", r"if \(TurkishText\.looksTurkish\(text\)\) return null"),
    ],
    # GTA 6 çeviri kalitesi (28 Kas): yarım okumaya uzun satırın tam çevirisi gelmez (kapsama en az üçte iki), büyük harfli
    # tabelanın bulunmayan satırları köşe yazısı sayılıp atlanmaz; Windows'a özel kısa satır bulanık araması ve kısmi
    # eşleşme kaldırıldı. Ortak deneme dosyası pack-quality-cases.json.
    "Paket eşleşme kalitesi (pack-quality-cases.json)": [
        ("mac", _CORE + "PackFuzzy.swift", r"containment = \(minLength: 22, inner: 90\.0, partial: 65\.0, extra: 55\.0, penalty: 10\.0\)"),
        ("windows", _WIN + "PackFuzzy.cs", r"Containment = \(22, 90, 65, 55, 10\);"),
        ("android", _DROID + "PackFuzzy.kt", r"const val partial = 65\.0"),
        ("mac", _CORE + "GamePacks.swift", r"if all, !pieces\.isEmpty, !skipped \|\| subtitle \{"),
        ("windows", "windows/src/CouchSubs.Translation/PackLookup.cs", r"if \(all && pieces\.Count > 0 && \(!skipped \|\| subtitle\)\)"),
        ("android", _DROID + "SubtitleSegmenter.kt", r"if \(all && pieces\.isNotEmpty\(\) && \(!skipped \|\| subtitle\)\)"),
        ("mac", _CORE_TESTS + "GamePacksTests.swift", r"pack-quality-cases\.json"),
        ("windows", "windows/tests/CouchSubs.Translation.Tests/PackLookupTests.cs", r"pack-quality-cases\.json"),
        ("android", _DROID_TESTS + "PackFuzzyTest.kt", r"pack-quality-cases\.json"),
    ],
    # GitHub #1259: kamerayla kayan plaka/tabela altyazı alanına girse de altyazı sayılmaz; dört platformun hattında da.
    "Kamerayla kayan yazıyı altyazıdan çıkarma (SceneMotion)": [
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"sceneMotion\.filter\("),
        ("windows", _WIN + "SubtitlePipeline.cs", r"sceneMotion\.Filter\("),
        ("android", _DROID + "SubtitlePipeline.kt", r"sceneMotion\.filter\("),
    ],
    # Sinan Bey beta.101: hareketsiz ürün/ambalaj yazısı (bira kutusu, süt kartonu) altyazı ve ekran yazısı sayılmaz.
    "Ürün/ambalaj yazısını altyazıdan çıkarma (PackageText)": [
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"PackageText\.filter\("),
        ("windows", _WIN + "SubtitlePipeline.cs", r"PackageText\.Filter\("),
        ("android", _DROID + "SubtitlePipeline.kt", r"PackageText\.filter\("),
    ],
    "Ürün/ambalaj yazısını otomatik ekran yazısından çıkarma (PackageText)": [
        ("mac", _CORE + "RegionWatcher.swift", r"PackageText\.filter\("),
        ("windows", _WIN + "RegionWatcher.cs", r"PackageText\.Filter\("),
        ("android", _DROID + "Areas.kt", r"PackageText\.filter\("),
    ],
    "Ürün/marka adı çevrilmez (isProductName)": [
        ("mac", _CORE + "ScreenTranslation.swift", r"isProductName\(plain\)"),
        ("windows", _WIN + "ScreenTranslation.cs", r"IsProductName\(plain\)"),
        ("android", _DROID + "ScreenTranslation.kt", r"isProductName\(plain\)"),
    ],
    "Ortak deneme dosyası package-text.json": [
        ("mac", _CORE_TESTS + "PackageTextTests.swift", r"package-text\.json"),
        ("windows", _WIN_TESTS + "PackageTextTests.cs", r"package-text\.json"),
        ("android", _DROID_TESTS + "PackageTextTest.kt", r"package-text\.json"),
    ],
    "Ortak deneme dosyası scene-motion.json": [
        ("mac", _CORE_TESTS + "SceneMotionTests.swift", r"scene-motion\.json"),
        ("windows", _WIN_TESTS + "SceneMotionTests.cs", r"scene-motion\.json"),
        ("android", _DROID_TESTS + "SceneMotionTest.kt", r"scene-motion\.json"),
    ],
    "Ortak deneme dosyası settled-text.json": [
        ("mac", _CORE_TESTS + "SettledTextTests.swift", r"settled-text\.json"),
        ("windows", _WIN_TESTS + "SettledTextTests.cs", r"settled-text\.json"),
        ("android", _DROID_TESTS + "SettledTextTest.kt", r"settled-text\.json"),
    ],
    # beta-104 (Mafia: The Old Country): aşama aşama beliren uzun satır tek altyazı (gevşek uzama), yazı tanıma farkıyla
    # okunan uzun satır motora bir kez gider, altyazının gecikme dökümü 30 sn'de bir günlükte.
    # #1431: "Yalnızca Oyun Paketi" anahtarı açıkken pakette eşleşmeyen altyazı okuması canlı çeviriye gitmez.
    "Yalnızca Oyun Paketi: eşleşmeyen okuma motora gitmez, ayar ve hat her platformda (pack-only.json)": [
        ("mac", _CORE + "Pipeline/AppSettings.swift", r"enum PackOnlyMode"),
        ("windows", _WIN + "GamePacks.cs", r"public static class PackOnlyMode"),
        ("android", _DROID + "GamePacks.kt", r"object PackOnlyMode"),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"pakette yok, atlandı"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"pakette yok, atlandı"),
        ("android", _DROID + "SubtitlePipeline.kt", r"pakette yok, atlandı"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"packOnly: !demoMode && settings\.usesPackOnlySubtitles"),
        ("iphone", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"packOnly: !demoMode && settings\.usesPackOnlySubtitles"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"PackOnly = !demoMode && settings\.UsesPackOnlySubtitles\(\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"settings\.usesPackOnlySubtitles"),
        ("mac", _CORE_TESTS + "PackOnlyTests.swift", r"pack-only\.json"),
        ("windows", _WIN_TESTS + "PackOnlyTests.cs", r"pack-only\.json"),
        ("android", _DROID_TESTS + "PackOnlyTest.kt", r"pack-only\.json"),
    ],
    # GTA 6: altyazı alanına düşen tabela, telefon mesajı ve HUD yazısı oyun metninin bilinen satırlarında yoksa gösterilmez.
    "Bilinen satırlar kapısı: küme, hat, ayar ve bağlantı her platformda (known-lines.json)": [
        ("mac", _CORE + "KnownLines.swift", r"public final class KnownLines"),
        ("windows", "windows/src/CouchSubs.Translation/KnownLines.cs", r"public sealed class KnownLines"),
        ("android", _DROID + "KnownLines.kt", r"class KnownLines private constructor"),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"oyun metninde yok, atlandı"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"oyun metninde yok, atlandı"),
        ("android", _DROID + "SubtitlePipeline.kt", r"oyun metninde yok, atlandı"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"settings\.usesKnownLines"),
        ("iphone", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"settings\.usesKnownLines"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"settings\.UsesKnownLines\(\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"settings\.usesKnownLines"),
        ("mac", _CORE_TESTS + "KnownLinesTests.swift", r"known-lines\.json"),
        ("windows", "windows/tests/CouchSubs.Translation.Tests/KnownLinesTests.cs", r"known-lines\.json"),
        ("android", _DROID_TESTS + "KnownLinesTest.kt", r"known-lines\.json"),
    ],
    "Ortak deneme dosyası growing-lines.json": [
        ("mac", _CORE_TESTS + "GrowingLinesTests.swift", r"growing-lines\.json"),
        ("windows", _WIN_TESTS + "GrowingLinesTests.cs", r"growing-lines\.json"),
        ("android", _DROID_TESTS + "GrowingLinesTest.kt", r"growing-lines\.json"),
    ],
    # Ayarlar sadeleştirme (1. adım): yeni seçimler eski kayıt alanlarından okunur ve onlara yazılır; kayıt anahtarı değişmez.
    "Ayar seçimleri: ekran yazıları, GTA 6 telefonu, oyun paketleri, hız, karakter adı, bölüm eşlemesi, Gelişmiş varsayılanları (settings-choices.json)": [
        ("mac", _CORE + "Pipeline/SettingsChoices.swift", r"public var screenTextChoice: ScreenTextChoice"),
        ("windows", "windows/src/CouchSubs.Shell/SettingsChoices.cs", r"public static UserSettings WithScreenTextChoice\("),
        ("android", _DROID + "SettingsChoices.kt", r"fun withScreenText\("),
        ("mac", _CORE + "Pipeline/SettingsChoices.swift", r"func restoringAdvancedDefaults\(\)"),
        ("windows", "windows/src/CouchSubs.Shell/SettingsChoices.cs", r"RestoringAdvancedDefaults\(this UserSettings"),
        ("android", _DROID + "SettingsChoices.kt", r"fun restoringAdvancedDefaults\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/settings/AppSettings.kt", r"fun applyChoiceFields\("),
        ("mac", _CORE_TESTS + "SettingsChoicesTests.swift", r"settings-choices\.json"),
        ("windows", "windows/tests/CouchSubs.Shell.Tests/SettingsChoicesTests.cs", r"settings-choices\.json"),
        ("android", _DROID_TESTS + "SettingsChoicesTest.kt", r"settings-choices\.json"),
    ],
    "Uzun satırda gevşek uzama, yazı tanıma farkı ve altyazı gecikme dökümü": [
        ("mac", _CORE + "TextMatch.swift", r"static func isLooseGrowth\("),
        ("windows", _WIN + "TextMatch.cs", r"public static bool IsLooseGrowth\("),
        ("android", _DROID + "TextMatch.kt", r"fun isLooseGrowth\("),
        ("mac", _CORE + "TextMatch.swift", r"static func isJitter\("),
        ("windows", _WIN + "TextMatch.cs", r"public static bool IsJitterOf\("),
        ("android", _DROID + "TextMatch.kt", r"fun isJitterOf\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"pipeline\.onTiming = "),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"pipeline\.onTiming = "),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"built\.TimingLog = "),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"onTiming = \{ Log\.i\(TAG, it\) \}"),
    ],
    # GitHub #884/#891: TV uygulaması sürümünü altyazı akışıyla bildirir (/events?v=); eskiyse dört platformda da ana
    # ekranda "TV uygulamasını güncelle" çıkar (LG geliştirici modu kapalı / anahtar başka cihazdayken de).
    "Eski TV uygulamasını akıştaki sürümden tanıma ve ana ekranda güncelleme önerisi": [
        ("mac", _CORE + "SubtitleServer.swift", r"static func isTVAppOutdated\("),
        ("windows", _WIN + "SubtitleServer.cs", r"public static bool IsTvAppOutdated\("),
        ("android", _DROID + "SubtitleServer.kt", r"fun isTvAppOutdated\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"func tvAppReported\("),
        ("mac", "mac/CouchSubs/UI/Yeni/HomeStatus.swift", r"model\.updateTVApp\(\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public void TvAppReported\("),
        ("windows", "windows/src/CouchSubs.App/Views/MainView.xaml.cs", r"controller\.UpdateTvAppAsync\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"func tvAppReported\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvAppUpdate.kt", r"fun reported\("),
    ],
    # beta.89 (LG): kurulumdan sonra webOS eski süreci tutuyordu (paket 0.9.84, açık uygulama 0.9.81). Dört platform da kurulumdan
    # sonra açık uygulamayı kapatır (closeByAppId), çalışan sürümü denetler, eskiyse bir kez daha kapatıp açar, yine eskiyse
    # "TV'de CouchSubs'ı kapatıp yeniden açın" der. TV sayfası (tv-webos/platform.js) da diskteki sürüm yeniyse yeniden yüklenir.
    "LG kurulumdan sonra açık uygulamayı kapatıp açma ve çalışan sürüm denetimi": [
        ("mac", _CORE + "LGTV/DevModeInstaller.swift", r"public func closeApp\("),
        ("mac", _CORE + "LGTV/TVAppRunningCheck.swift", r"public mutating func report\("),
        ("mac", _CORE + "LGTV/SSAPClient.swift", r"public func reopenApp\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"private func lgRunningReported\("),
        ("windows", _WIN + "LgTv/DevModeInstaller.cs", r"public async Task<string> CloseAppAsync\("),
        ("windows", _WIN + "LgTv/TvAppRunningCheck.cs", r"public TvAppRunningVerdict Report\("),
        ("windows", _WIN + "LgTv/TvKeeper.cs", r"public void ReopenApp\("),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"private bool LgRunningReported\("),
        ("ios", "couchsubs-ios/CouchSubs/TVInstall/LGPhoneInstall.swift", r"static let closeCommand"),
        ("ios", "couchsubs-ios/CouchSubs/TVInstall/LGPhoneInstall.swift", r"runningVersion: String\? = nil"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"private func lgRunningReported\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/lg/LgInstaller.kt", r"const val CLOSE_COMMAND"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/lg/LgInstaller.kt", r"runningVersion: String\? = null"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/lg/TvAppRunningCheck.kt", r"fun report\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvAppUpdate.kt", r"internal fun lgRunningReported\("),
    ],
    # "Ekranı çevir" özgün yazının birebir yerinde ve boyunda: kutunun genişleyebileceği alan simgelere kadar (room), kutu
    # yalnız yazıyı kapsar, sütun/şerit hizası, eş öğeler aynı boyda. TV (tv-webos fitStyled) bu alanlarla çizer.
    "Ekran yazısı yerleşimi (ScreenFit: room, rows, hiza, eş boy)": [
        ("mac", _CORE + "ScreenFit.swift", r"static func fitted\("),
        ("windows", _WIN + "ScreenFit.cs", r"public static IReadOnlyList<ScreenTranslation.Item> Fitted\("),
        ("android", _DROID + "ScreenFit.kt", r"fun fitted\("),
        ("mac", _CORE_TESTS + "ScreenFitTests.swift", r"screen-fit\.json"),
        ("windows", _WIN_TESTS + "ScreenFitTests.cs", r"screen-fit\.json"),
        ("android", _DROID_TESTS + "ScreenFitTest.kt", r"screen-fit\.json"),
    ],
    # Ekran yazısı takibi: özgün yazı kalkınca çevirisi aynı karede kalkar (kutunun gri izinin ilintisi), her uygulama her
    # karede sunucuya verir.
    "Ekran yazısı takibi (ScreenPresence)": [
        ("mac", _CORE + "ScreenPresence.swift", r"mutating func visible\("),
        ("windows", _WIN + "ScreenPresence.cs", r"public IReadOnlyList<bool> Visible\("),
        ("android", _DROID + "ScreenPresence.kt", r"fun visible\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"server\.observe\(frame\)"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"server\.observe\(frame\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"server\.Observe\(frame\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"live\.observe"),
        ("mac", _CORE_TESTS + "ScreenPresenceTests.swift", r"screen-presence\.json"),
        ("windows", _WIN_TESTS + "ScreenPresenceTests.cs", r"screen-presence\.json"),
        ("android", _DROID_TESTS + "ScreenPresenceTest.kt", r"screen-presence\.json"),
    ],
    # Ekran yazısının görünüşü oturum boyunca kilitli: öğe türü başına boy, kalınlık, renk ilk ölçümde; yalnız belirgin
    # (%25+) ve kalıcı (1 sn+) değişimde yenilenir. "Ekranı çevir" ve otomatik ekran yazısı sunucuda aynı kilitten geçer.
    "Ekran yazısı kararlı stil kilidi (ScreenStyleLock)": [
        ("mac", _CORE + "ScreenStyleLock.swift", r"mutating func steady\("),
        ("windows", _WIN + "ScreenStyleLock.cs", r"public IReadOnlyList<ScreenTranslation.Item> Steady\("),
        ("android", _DROID + "ScreenStyleLock.kt", r"fun steady\("),
        ("mac", _CORE + "SubtitleServer.swift", r"steadied\(items"),
        ("windows", _WIN + "SubtitleServer.cs", r"Steadied\(\["),
        ("android", _DROID + "SubtitleServer.kt", r"steadied\(items"),
        ("mac", _CORE_TESTS + "ScreenStyleLockTests.swift", r"screen-style-lock\.json"),
        ("windows", _WIN_TESTS + "ScreenStyleLockTests.cs", r"screen-style-lock\.json"),
        ("android", _DROID_TESTS + "ScreenStyleLockTest.kt", r"screen-style-lock\.json"),
    ],
    # Çapa takibi: telefonun/kartın dörtgeni her karede OCR'sız, alt piksel izlenir (izdüşümsel Lucas-Kanade); çeviri
    # katmanı bu dönüşümle taşınır (docs/ekran-capasi.md).
    "Ekran çapası takibi (ScreenAnchor)": [
        ("mac", _CORE + "ScreenAnchor.swift", r"public func track\("),
        ("windows", _WIN + "ScreenAnchor.cs", r"public Fix\? Track\("),
        ("android", _DROID + "ScreenAnchor.kt", r"fun track\("),
        ("mac", _CORE_TESTS + "ScreenAnchorTests.swift", r"screen-anchor\.json"),
        ("windows", _WIN_TESTS + "ScreenAnchorTests.cs", r"screen-anchor\.json"),
        ("android", _DROID_TESTS + "ScreenAnchorTest.kt", r"screen-anchor\.json"),
    ],
    # Bilgisayar/telefon ekranında özgün stilli ekran yazısı oyun karesindeki kendi yerinde (hizalı liste değil), ortak
    # satır yerleşimiyle.
    "Ekran yazısı masaüstünde/telefonda yerinde çizim": [
        ("mac", "mac/CouchSubs/UI/StreamWindow.swift", r"struct ScreenTextBlocks"),
        ("windows", "windows/src/CouchSubs.App/Views/ScreenTextCanvas.cs", r"ScreenFit\.Layout\("),
        ("windows", "windows/src/CouchSubs.App/Views/StreamWindow.cs", r"screenTextLayer\.Show\("),
        ("ios", "couchsubs-ios/CouchSubs/UI/Home.swift", r"ScreenFit\.lines\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/PhoneSubtitleActivity.kt", r"ScreenFit\.lines\("),
    ],
    # Çizicilerin ortak satır yerleşimi: yazı boyu sabit, önce yatay sıkıştırma, sonra room içinde genişleme (TV fitStyled).
    "Ekran yazısı çizici yerleşimi (ScreenFit.lines)": [
        ("mac", _CORE + "ScreenFit.swift", r"public static func lines\("),
        ("windows", _WIN + "ScreenFit.cs", r"public static Lines Layout\("),
        ("android", _DROID + "ScreenFit.kt", r"fun lines\("),
        ("mac", _CORE_TESTS + "ScreenFitTests.swift", r"func testSharedLineVectors\("),
        ("windows", _WIN_TESTS + "ScreenFitTests.cs", r"public void SharedLineVectors\("),
        ("android", _DROID_TESTS + "ScreenFitTest.kt", r"fun sharedLineVectors\("),
    ],
    # Yerinde birebir çizim: gönderici kareden örtü kutusu, zemin/degrade, satır aralığı, boş alan ve grubu ölçer
    # (TextPainter); çiziciler ortak yerleşimle çizer (ScreenFit.exact; TV placeExact). Ortak vakalar text-paint.json.
    "Ekran yazısı yerinde birebir çizim (TextPainter, ScreenFit.exact)": [
        ("mac", _CORE + "TextPaint.swift", r"public static func paints\("),
        ("windows", _WIN + "TextPaint.cs", r"public static IReadOnlyList<TextPaint> Paints\("),
        ("android", _DROID + "TextPaint.kt", r"fun paints\("),
        ("mac", _CORE + "ScreenFit.swift", r"public static func exact\("),
        ("windows", _WIN + "ScreenFit.cs", r"public static IReadOnlyList<ExactPlacement> Exact\("),
        ("android", _DROID + "ScreenFit.kt", r"fun exact\("),
        ("mac", _CORE_TESTS + "TextPaintTests.swift", r"text-paint\.json"),
        ("windows", _WIN_TESTS + "TextPaintTests.cs", r"text-paint\.json"),
        ("android", _DROID_TESTS + "TextPaintTest.kt", r"text-paint\.json"),
        ("mac", "mac/CouchSubs/UI/StreamWindow.swift", r"ExactScreenText\("),
        ("ios", "couchsubs-ios/CouchSubs/UI/Home.swift", r"ExactScreenText\("),
        ("windows", "windows/src/CouchSubs.App/Views/ScreenTextCanvas.cs", r"ScreenFit\.Exact\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/PhoneSubtitleActivity.kt", r"ScreenFit\.exact\("),
    ],
    "Gerçek kare ekran yazısı ölçütü (menü, görev listesi)": [
        ("mac", "tools/frame-regression/Sources/frame-regression/ScreenCheck.swift", r"func checkScreen\("),
        ("android", _DROID_TESTS + "ScreenFramesTest.kt", r"ocr/screen/"),
    ],
    # Telefonda günlükler (iPhone: remoteplay.log + altyazi.log + tvinstall.log; Android: uygulamanın logcat'i +
    # tvinstall.log) tek dosyada, kişisel veri maskelenmiş paylaşılır (Profil › Hakkında). Masaüstünde (Mac, Windows) aynı
    # iş "Günlük dosyasını göster" düğmesidir (dosya kullanıcının kendi diskinde, Finder/Dosya Gezgini'nde seçili açılır).
    "Günlük paylaşma (telefonda maskelenmiş dosya, masaüstünde \"Günlük dosyasını göster\")": [
        ("mac", "mac/CouchSubs/UI/Onboarding/ConsoleStep.swift", r"private func showLogFile\(\)"),
        ("windows", "windows/src/CouchSubs.App/Views/Steps/LogFile.cs", r"public static void Show\(\)"),
        ("ios", _CORE + "LogShare.swift", r"public static func redact\("),
        ("ios", "couchsubs-ios/CouchSubs/UI/Profile.swift", r"ShareLink\(item: PhoneLogsZip\(\)"),
        ("android", _DROID + "LogShare.kt", r"fun redact\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/ProfileScreens.kt", r"shareLogs\(context\)"),
    ],
    "Ortak deneme dosyası log-redaction.json": [
        ("ios", _CORE_TESTS + "LogShareTests.swift", r"log-redaction\.json"),
        ("windows", _WIN_TESTS + "LogShareTests.cs", r"log-redaction\.json"),
        ("android", _DROID_TESTS + "LogShareTest.kt", r"log-redaction\.json"),
    ],
    # GitHub hesabı olmayan kullanıcı günlüğünü tek dokunuşla gönderir, kısa kod (CS-7F3K9Q) alır; günlük 30 gün sonra silinir
    # (server/logs). Masaüstünde Günlüğü Kopyala'nın yanında, telefonda Profil › Hakkında › Günlükleri paylaş'ın altında.
    "\"Günlüğü gönder\": maskelenmiş günlük gzip'lenip sunucuya, kod geri (LogUpload; log-upload.json)": [
        ("mac", _CORE + "LogUpload.swift", r"public static func outcome\(status: Int, body: Data\)"),
        ("windows", _WIN + "LogUpload.cs", r"public static LogUploadOutcome Outcome\(int status, string body\)"),
        ("android", _DROID + "LogUpload.kt", r"fun outcome\(status: Int, body: String\)"),
        ("mac", "mac/CouchSubs/UI/Yeni/AppShell.swift", r"LogUpload\.send\("),
        ("windows", "windows/src/CouchSubs.App/ShellWindow.xaml.cs", r"LogUpload\.SendAsync\("),
        ("iphone", "couchsubs-ios/CouchSubs/UI/Profile.swift", r"LogUpload\.send\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/ProfileScreens.kt", r"LogUpload\.send\("),
        ("mac", _CORE_TESTS + "LogUploadTests.swift", r"log-upload\.json"),
        ("windows", _WIN_TESTS + "LogUploadTests.cs", r"log-upload\.json"),
        ("android", _DROID_TESTS + "LogUploadTest.kt", r"log-upload\.json"),
    ],
    # CS-QQ865H / CS-AES9GC: Windows uygulaması görüntü başladıktan sonra kapanıyordu, nedeni günlükte yoktu. Gönderilen
    # günlüğün sonunda son 7 günün çökme özetleri (Windows cokme\*.txt, Mac DiagnosticReports, iPhone MetricKit, Android
    # ApplicationExitInfo; dökümler hariç) ve açılışta "önceki oturum beklenmedik bitti" satırı.
    "\"Günlüğü gönder\"in çökme özetleri ve \"önceki oturum beklenmedik bitti\" satırı (crash-section.json, unexpected-end.json)": [
        ("mac", _CORE + "CrashSummaries.swift", r"public static func section\("),
        ("windows", _WIN + "CrashSummaries.cs", r"public static string Section\("),
        ("android", _DROID + "CrashSummaries.kt", r"fun section\("),
        ("mac", _CORE + "CrashSummaries.swift", r"public static func unexpectedEndLine\("),
        ("windows", _WIN + "CrashSummaries.cs", r"public static string UnexpectedEndLine\("),
        ("android", _DROID + "CrashSummaries.kt", r"fun unexpectedEndLine\("),
        ("mac", "mac/CouchSubs/LogArchive.swift", r"crashes: crashSummaries\("),
        ("windows", "windows/src/CouchSubs.App/ShellWindow.xaml.cs", r"CrashRecords\.DefaultDirectory\)"),
        ("iphone", "couchsubs-ios/CouchSubs/UI/Profile.swift", r"crashes: CrashDiagnostics\.summaries\(\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/LogShareIntent.kt", r"crashes = runCatching \{ collectCrashSummaries"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"CrashSummaries\.RunMarker\.begin\("),
        ("windows", "windows/src/CouchSubs.App/Services/CrashWatch.cs", r"CrashSummaries\.UnexpectedEndLine\("),
        ("iphone", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"CrashSummaries\.unexpectedEndLine\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/CouchSubsApp.kt", r"CrashSummaries\.unexpectedEndLine\("),
        ("mac", _CORE_TESTS + "CrashSummariesTests.swift", r"crash-section\.json"),
        ("windows", _WIN_TESTS + "CrashSummariesTests.cs", r"crash-section\.json"),
        ("android", _DROID_TESTS + "CrashSummariesTest.kt", r"crash-section\.json"),
        ("mac", _CORE_TESTS + "CrashSummariesTests.swift", r"unexpected-end\.json"),
        ("windows", _WIN_TESTS + "CrashSummariesTests.cs", r"unexpected-end\.json"),
        ("android", _DROID_TESTS + "CrashSummariesTest.kt", r"unexpected-end\.json"),
    ],
    # Sinan Bey'in iPhone'u (1.0.4) PS5'te 1 dk "Bağlanıyor…"da kaldı, neden görünmüyordu: 30 sn'den sonra durum satırının
    # altında PS5 uyandırılıyor / yanıt vermiyor (aynı ağda mı) / yanıt verdi ama açılmıyor yazar.
    "\"Bağlanıyor…\" 30 sn'yi geçince nedeni (ConnectingHint)": [
        ("mac", _CORE + "ConnectingHint.swift", r"public static func text\(seconds:"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"ConnectingHint\.text\("),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"ConnectingHint\.text\("),
        ("windows", _WIN + "ConnectingHint.cs", r"public static string\? Text\("),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"ConnectingHint\.Text\("),
        ("android", _DROID + "ConnectingHint.kt", r"fun reason\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"ConnectingHint\.reason\("),
    ],
    # Mac (beta.80, PS5, GTA 6): ekranda diyalog varken altyazı günlüğü dakikalarca boştu; altyazının okunmadığı (menü), boş
    # okunduğu, süzgeçte kaldığı ya da okumanın hata verdiği günlükte görünmüyordu.
    "Altyazı alanında yazı çıkmayınca nedeni günlükte (QuietReads)": [
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"struct QuietReads"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"pipeline\?\.skipForMenu\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"\.skipForMenu\(\)"),
        ("mac", _CORE_TESTS + "QuietReadsTests.swift", r"class QuietReadsTests"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"class QuietReads"),
        ("windows", _WIN_TESTS + "QuietReadsTests.cs", r"class QuietReadsTests"),
        ("android", _DROID + "SubtitlePipeline.kt", r"class QuietReads"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"skipForMenu\(\)"),
        ("android", _DROID_TESTS + "QuietReadsTest.kt", r"class QuietReadsTest"),
    ],
    # Xbox çalışan oyunu bildirmez: oyun seçilmezse GTA 6 telefonu hiç açılmıyordu (X'te iki kullanıcı). Xbox için son seçilen
    # oyun kendiliğinden kullanılır, hiç seçim yoksa Oyun karosu vurgulanır ve not görünür; günlükte tek satır.
    "Xbox'ta son seçilen oyun ve oyun bilinmiyorsa Oyun karosu notu (xboxNeedsGame)": [
        ("mac", _CORE + "GameSense.swift", r"public func startXbox\(lastChosen:"),
        ("mac", _CORE + "GameChoice.swift", r"sense\.startXbox\(lastChosen: lastPlayed\)"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"gameChoice\.start\(console: consoleName, xbox: isXbox[,)]"),
        ("mac", "mac/CouchSubs/UI/Yeni/HomeStatus.swift", r"choice\.xboxNeedsGame"),
        ("mac", _CORE_TESTS + "GameSenseTests.swift", r"func testXboxStartUsesTheLastChosenGameOrLogsThatTheGameIsUnknown\("),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"gameChoice\.start\(console: consoleName, xbox: xbox != nil[,)]"),
        ("ios", "couchsubs-ios/CouchSubs/UI/GameAsk.swift", r"choice\.xboxNeedsGame"),
        ("windows", _WIN + "GameSense.cs", r"public string StartXbox\("),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"gameSense\.StartXbox\(LastPlayedGame\)"),
        ("windows", "windows/src/CouchSubs.App/Views/MainView.xaml.cs", r"controller\.XboxNeedsGame"),
        ("windows", _WIN_TESTS + "GameSenseTests.cs", r"void XboxStartUsesTheLastChosenGameOrLogsThatTheGameIsUnknown\("),
        ("android", _DROID + "GameSense.kt", r"fun startXbox\(lastChosen:"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/PlayedGame.kt", r"sense\.startXbox\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/GameAskCard.kt", r"status\.xboxNeedsGame"),
        ("android", _DROID_TESTS + "GameSenseTest.kt", r"fun xboxStartUsesTheLastChosenGameOrLogsThatTheGameIsUnknown\("),
    ],
    # #1443: PS5 oyunu bildirmeyince ve paketler kapalıyken oyun hiç tanınmıyor, GTA 6 telefonu hiç aranmıyordu. Motorla
    # çevrilen satır pakette yalnız oyunu tanımak için aranır; oyun tanınmazsa günlüğe bir kez "telefon aranmıyor".
    "Paketler kapalıyken oyunu okunan satırlardan tanıma ve telefon aranmıyor günlüğü (#1443)": [
        ("mac", _CORE + "GameChoice.swift", r"public func noteLine\(fromPack: Bool, packs: GamePackLibrary, identify:"),
        ("mac", _CORE + "GameSense.swift", r"public func shouldLogPhoneIdle\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"identify: packsOff \? source : nil"),
        ("mac", _CORE_TESTS + "GamePacksTests.swift", r"func testEngineLinesStillRecognizeTheGameWhenPacksAreOff\("),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"identify: !self\.demoMode && !self\.packsActive \? source : nil"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"hit = IdentifyFromPacks\(source\)"),
        ("windows", _WIN + "GameSense.cs", r"public bool ShouldLogPhoneIdle\("),
        ("windows", _WIN_TESTS + "GameSenseTests.cs", r"void PhoneIdleIsLoggedOncePerSessionWhileTheGameIsUnknown\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/PlayedGame.kt", r"fun noteLine\(fromPack: Boolean, library: GamePackLibrary, identify:"),
        ("android", _DROID + "GameSense.kt", r"fun shouldLogPhoneIdle\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"PlayedGame\.noteLine\(pair\.origin == \"paket\", library, identify\)"),
        ("android", _DROID_TESTS + "GameSenseTest.kt", r"fun phoneIdleIsLoggedOncePerSessionWhileTheGameIsUnknown\("),
    ],
    # #1576 (Windows beta.116): GTA 6'dan PS5 ana ekranına dönüp Lies of P'ye geçilince paketten tanınan GTA 6 kalıyordu.
    # Ana ekran görülünce, ya da 60 sn kendi satırı yokken başka oyunun paketine 3 satır düşünce oyun bırakılır; elle seçim değişmez.
    "Paketten tanınan oyunun ana ekranda ve başka oyunun satırlarıyla bırakılması (#1576; game-change.json)": [
        ("mac", _CORE + "GameSense.swift", r"public func noteScreenText\("),
        ("mac", _CORE + "GameSense.swift", r"public static func isConsoleHome\("),
        ("mac", _CORE + "RegionWatcher.swift", r"onTextRead\?\(reading\.text\)"),
        ("mac", _CORE + "GameChoice.swift", r"public func noteScreenText\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"self\.gameChoice\.noteScreenText\(text\)"),
        ("mac", _CORE_TESTS + "GameSenseTests.swift", r"func testGameChangesFollowTheConsoleHomeAndOtherGamesLines\("),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"self\.gameChoice\.noteScreenText\(text\)"),
        ("windows", _WIN + "GameSense.cs", r"public bool NoteScreenText\("),
        ("windows", _WIN + "GameSense.cs", r"public static bool IsConsoleHome\("),
        ("windows", _WIN + "RegionWatcher.cs", r"textRead\(reading\.Text\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"gameSense\.NoteScreenText\(text\)"),
        ("windows", _WIN_TESTS + "GameSenseTests.cs", r"void GameChangesFollowTheConsoleHomeAndOtherGamesLines\("),
        ("android", _DROID + "GameSense.kt", r"fun noteScreenText\("),
        ("android", _DROID + "GameSense.kt", r"fun isConsoleHome\("),
        ("android", _DROID + "Areas.kt", r"onTextRead\?\.invoke\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"PlayedGame\.noteScreenText\(text\)"),
        ("android", _DROID_TESTS + "GameSenseTest.kt", r"fun gameChangesFollowTheConsoleHomeAndOtherGamesLines\("),
    ],
    # #1443 beta-109 günlüğü: "telefon aranmıyor" satırı okunan satırların bir pakete hiç uymadığını söylüyordu; oysa üç
    # satır GTA 6 paketindeydi, tanımaya beş gerekir. Satır artık bakılan satır sayısını ve en çok oy alan paketi yazıyor.
    "Telefon aranmıyor günlüğünde okunan satır ve paket oyu sayısı (#1443)": [
        ("mac", _CORE + "GameSense.swift", r"public var phoneIdleLine: String"),
        ("mac", _CORE + "GameChoice.swift", r"self\.onLog\(self\.sense\.phoneIdleLine\)"),
        ("mac", _CORE_TESTS + "GameSenseTests.swift", r"func testPhoneIdleLineCountsVotesAndRecognitionKeepsTryingAfterwards\("),
        ("windows", _WIN + "GameSense.cs", r"public string PhoneIdleLine"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"SubtitleLog\.Write\(gameSense\.PhoneIdleLine\)"),
        ("windows", _WIN_TESTS + "GameSenseTests.cs", r"void PhoneIdleLineCountsVotesAndRecognitionKeepsTryingAfterwards\("),
        ("android", _DROID + "GameSense.kt", r"val phoneIdleLine: String"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/PlayedGame.kt", r"log\(sense\.phoneIdleLine\)"),
        ("android", _DROID_TESTS + "GameSenseTest.kt", r"fun phoneIdleLineCountsVotesAndRecognitionKeepsTryingAfterwards\("),
    ],
    # beta.89: TV'nin adresi değişince kayıtlı adres sessiz kalıyor, kurulum "Key Server kapalı" diyordu; eşli TV kaldırılamıyordu.
    "Kayıtlı TV adresi sessizse TV'yi ağda yeniden bulma (TVReach; reddedilen bağlantı yanıt sayılır)": [
        ("mac", _CORE + "LGTV/TVReach.swift", r"public static func responds\(host: String, brand: TVBrand"),
        ("mac", _CORE + "LGTV/TVReach.swift", r"public static func locate\("),
        ("mac", _CORE_TESTS + "TVReachTests.swift", r"func testSilentAddressFindsSameTVAtNewAddress\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"func locateTV\(force: Bool"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"func relocateForInstall\("),
        ("windows", _WIN + "LgTv/TvReach.cs", r"public static async Task<bool> RespondsAsync\("),
        ("windows", _WIN + "LgTv/TvReach.cs", r"LocateAsync\("),
        ("windows", _WIN_TESTS + "TvReachTests.cs", r"TvReach"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvReach.kt", r"fun responds\(host: String, brand: TvBrand"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvReach.kt", r"fun locate\("),
        ("android", "couchsubs-android/app/src/test/java/com/couchsubs/mobile/tv/TvReachTest.kt", r"TvReach"),
    ],
    # #1433: Android 11+ TV'lerde 5555 kapalı; "Kablosuz hata ayıklama"nın eşleme koduyla (SPAKE2 + TLS 1.3, adb pair ile
    # aynı) eşlenip TLS'li ADB'yle kurulur. Masaüstünde (Windows, Mac yardımcısı) eksikti; dört platformda aynı SPAKE2 sonucu.
    "Android TV kablosuz hata ayıklama: eşleme kodu (SPAKE2, TLS), STLS'li bağlantı, form (#1433)": [
        ("windows", "windows/src/CouchSubs.TvInstall/Android/AdbPairing.cs", r"public static async Task PairAsync\("),
        ("windows", "windows/src/CouchSubs.TvInstall/Android/AdbConnection.cs", r"case Stls when !Secure"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public async Task<string\?> InstallAndroidTvWirelessAsync\("),
        ("windows", "windows/src/CouchSubs.App/Views/Steps/TvAppCard.xaml", r"x:Name=\"WirelessSteps\""),
        ("windows", "windows/tests/CouchSubs.TvInstall.Tests/AdbPairingTests.cs", r"void Spake2KnownAnswerIsTheSameOnEveryPlatform"),
        ("mac", "windows/src/CouchSubs.TvHelper/Program.cs", r"COUCHSUBS_ADB_PAIR_CODE"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"func installAndroidTVWireless\(address: String, pairAddress: String, code: String\)"),
        ("mac", "mac/CouchSubs/UI/Yeni/TVSetupView.swift", r"AndroidWirelessForm\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/TVInstall/AndroidTvInstall.swift", r"static func pair\(host: String, port: UInt16, code: String"),
        ("ios", "couchsubs-ios/CouchSubsTests/AdbPairingTests.swift", r"func testSpake2KnownAnswerIsTheSameOnEveryPlatform"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/android/AdbPairing.kt", r"fun pair\(host: String, port: Int, code: String"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/android/AdbConnection.kt", r"AdbPacket\.STLS"),
        ("android", "couchsubs-android/app/src/test/java/com/couchsubs/mobile/tv/android/AndroidTvTest.kt", r"fun spake2KnownAnswerIsTheSameOnEveryPlatform"),
    ],
    # #1433 ilk gerçek kullanıcı (TCL, Android 14) "IP:port" kutusuna yalnız IP yazdı, eşleşme olmadı. Port yoksa mDNS
    # (_adb-tls-connect._tcp) ile bulunur; bulunamazsa kod varsa yalnız eşlenir ve port istenir (kod boşa gitmez).
    "Android TV kablosuz hata ayıklama: port yazılmazsa mDNS ile bulunur, bulunamazsa eşleme yapılıp port istenir (#1433; adb-mdns.json)": [
        ("windows", "windows/src/CouchSubs.TvInstall/Android/AdbDiscovery.cs", r"public static async Task<int\?> FindConnectPortAsync\("),
        ("windows", "windows/src/CouchSubs.TvInstall/Android/AdbWireless.cs", r"public static async Task PairOnlyAsync\("),
        ("windows", "windows/src/CouchSubs.Shell/AndroidWireless.cs", r"ResolvePortAsync\("),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"AndroidWireless\.ResolvePortAsync\("),
        ("windows", "windows/tests/CouchSubs.TvInstall.Tests/AdbDiscoveryTests.cs", r"void SharedMdnsCases"),
        ("windows", "windows/tests/CouchSubs.Shell.Tests/AndroidWirelessTests.cs", r"Task PairingIsNotWastedWhenThePortIsMissing"),
        ("mac", _CORE + "LGTV/AdbDiscovery.swift", r"public static func findConnectPort\("),
        ("mac", _CORE + "LGTV/AdbDiscovery.swift", r"public static func resolvePort\("),
        ("mac", "windows/src/CouchSubs.TvHelper/Program.cs", r'case "android-pair":'),
        ("mac", "mac/CouchSubs/AppModel.swift", r"AdbDiscovery\.resolvePort\("),
        ("mac", _CORE_TESTS + "AdbDiscoveryTests.swift", r"func testSharedMdnsCases"),
        ("mac", "mac/CouchSubsTests/AndroidWirelessTests.swift", r"func testWirelessFormFindsThePortOrPairsAndAsksForIt"),
        ("ios", "couchsubs-ios/CouchSubs/TVInstall/AndroidTvInstall.swift", r"func pairOnly\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/UI/TVInstallScreen.swift", r"AdbDiscovery\.resolvePort\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/android/AdbDiscovery.kt", r"fun findConnectPort\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/android/AdbMode.kt", r"fun resolvePort\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/android/AndroidTvInstaller.kt", r"fun pairOnly\(\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/AndroidTvInstallScreen.kt", r"AdbMode\.resolvePort\("),
        ("android", "couchsubs-android/app/src/test/java/com/couchsubs/mobile/tv/android/AdbDiscoveryTest.kt", r"fun sharedMdnsCases"),
    ],
    # #1757 (CS-JQE8YD, CS-DS23XU): TV yeniden başlayınca kablosuz hata ayıklamanın portu değişiyor; kayıtlı port
    # reddedince bekçi ve kurulum aynı adreste mDNS ile yeni portu bulup kullanıyor, kaydı güncelliyor.
    "Android TV kablosuz hata ayıklama: kayıtlı port reddedince yeni port ağda (mDNS) bulunur, kayıt güncellenir (#1757)": [
        ("windows", "windows/src/CouchSubs.TvInstall/Android/AdbWireless.cs", r"public static async Task<int\?> FollowPortAsync\("),
        ("windows", "windows/src/CouchSubs.TvInstall/Android/AndroidTvInstaller.cs", r"AdbWireless\.PortForAsync\(host, keyDirectory, TimeSpan\.FromSeconds\(2\), log\)"),
        ("windows", "windows/tests/CouchSubs.TvInstall.Tests/AdbPairingTests.cs", r"Task ChangedWirelessPortIsFoundOnTheNetworkAndRemembered"),
        ("mac", "windows/src/CouchSubs.TvHelper/Program.cs", r"AdbWireless\.PortForAsync\(host, keyDirectory, log: log\.Write\)"),
        ("mac", "mac/CouchSubs/TVInstall/AndroidTVKeeper.swift", r'"--log", TVInstallLog\.file\.path\]'),
        ("mac", _CORE + "LGTV/AdbDiscovery.swift", r"public static func followPort\("),
        ("mac", _CORE_TESTS + "AdbDiscoveryTests.swift", r"func testChangedWirelessPortIsFollowedOnlyWhenItIsNewAndAnswers"),
        ("ios", "couchsubs-ios/CouchSubs/TVInstall/AndroidTvInstall.swift", r"static let followPortOnNetwork"),
        ("ios", "couchsubs-ios/CouchSubs/UI/TVInstallScreen.swift", r"AndroidTVKeeper\.followPortOnNetwork\("),
        ("ios", "couchsubs-ios/CouchSubsTests/AndroidTVKeeperTests.swift", r"func testFollowsTheChangedWirelessDebuggingPort"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/android/AdbMode.kt", r"fun followPort\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvSessionLauncher.kt", r"internal fun followAdbPort\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/AndroidTvInstallScreen.kt", r"AdbMode\.followPort\("),
        ("android", "couchsubs-android/app/src/test/java/com/couchsubs/mobile/tv/TvSessionLauncherTest.kt", r"fun androidTvKeeperFollowsTheChangedWirelessDebuggingPort"),
    ],
    "Eşli TV kartı: kendiliğinden yeniden bulma, Yeniden Ara, IP Adresi Gir, Eşleşmeyi Kaldır": [
        ("mac", "mac/CouchSubs/AppModel.swift", r"func checkTVReachable\(\)"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"func searchTVAgain\(\)"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"func useTVAddress\("),
        ("mac", "mac/CouchSubs/AppModel.swift", r"func removeTVPairing\(\)"),
        ("mac", "mac/CouchSubs/UI/Yeni/SettingsPage.swift", r"model\.removeTVPairing\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"func checkTVReachable\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"func searchTVAgain\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"func useTVAddress\("),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"func removeTVPairing\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/UI/SettingsPages.swift", r"model\.removeTVPairing\(\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public async Task CheckTvReachableAsync\(\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public async Task<bool> SearchTvAgainAsync\(\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public async Task<bool> UseTvAddressAsync\("),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public void RemoveTvPairing\(\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvRelocation.kt", r"fun checkTvReachable\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvRelocation.kt", r"fun searchTvAgain\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvRelocation.kt", r"fun useTvAddress\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvRelocation.kt", r"fun removeTvPairing\("),
    ],
    # #1158: Samsung'da TV'den silinen uygulama "kurulu" görünüyordu; liste/vd_applist "yok" deyince kayıt silinir ve
    # kurulum bağlantısı reddedilince metin menüyü, iki ayarı ve bu cihazın adresini söyler.
    "Samsung: TV'den silinen uygulamanın \"kurulu\" kaydı silinir, Host PC IP adımı adresle yazılır": [
        ("mac", _CORE + "LGTV/SamsungTV.swift", r"public func appMissing\(host: String\?\) -> Bool"),
        ("mac", _CORE + "LGTV/SamsungTV.swift", r"SamsungAppKnowledge\.forgetsOnList\(presence\)"),
        ("mac", "mac/CouchSubs/AppModel.swift", r"func samsungAppMissing\(host: String\)"),
        ("mac", "mac/CouchSubs/UI/Onboarding/TVAppCard.swift", r"static func hostPcSteps\("),
        ("ios", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"func samsungAppMissing\(host: String\)"),
        ("ios", "couchsubs-ios/CouchSubs/TVInstall/SamsungInstall.swift", r"func installedPresence\(\)"),
        ("ios", "couchsubs-ios/CouchSubs/UI/TVInstallScreen.swift", r"TVText\.hostPcSteps\("),
        ("windows", _WIN + "LgTv/SamsungTv.cs", r"public static bool AppMissing\(string\? host\)"),
        ("windows", _WIN + "LgTv/SamsungTv.cs", r"SamsungAppKnowledge\.ForgetsOnList\(presence\)"),
        ("windows", "windows/src/CouchSubs.Shell/AppController.cs", r"public void SamsungAppMissing\(string host\)"),
        ("windows", "windows/src/CouchSubs.Shell/TvAppMessages.cs", r"HostPcStepsLine"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvAppUpdate.kt", r"fun samsungAppMissing\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/TvSessionLauncher.kt", r"samsungForgetsOnList\(knownStale, presence\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/tv/samsung/SamsungInstaller.kt", r"fun installedPresence\(\)"),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/ui/TvInstallScreen.kt", r"R\.string\.tvinstall_host_pc_steps"),
    ],
    # Telefon ısınması (X, iPhone 15 Pro): iPhone'da okuma sınırsızdı, iki telefonda da ısıya bakılmıyordu. Masaüstünde
    # FrameCadence işlemci yüküne göre zaten seyrekleşir; Windows'ta güvenilir ısı bilgisi olmadığından yalnız telefonlarda.
    "Telefonda altyazı okuması saniyede en çok 5, ısı yüksekken 2, kritikken 1; ısı değişimi arka plan süresiyle günlüğe (ReadPace)": [
        ("mac", _CORE + "Pipeline/ReadPace.swift", r"public static func waitMs\("),
        ("android", _DROID + "ReadPace.kt", r"fun waitMs\("),
        ("iphone", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"ReadPace\.waitMs\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"ReadPace\.waitMs\("),
        ("iphone", "couchsubs-ios/CouchSubs/PhoneModel.swift", r"ReadPace\.thermalLine\("),
        ("android", "couchsubs-android/app/src/main/java/com/couchsubs/mobile/service/TranslationService.kt", r"ReadPace\.thermalLine\("),
        ("mac", _CORE_TESTS + "ReadPaceTests.swift", r"func testIntervalSlowsDownWithHeat"),
        ("android", _DROID_TESTS + "ReadPaceTest.kt", r"fun intervalSlowsDownWithHeat"),
    ],
    "Altyazıda yazı tanıma hataları: Latin satırdaki Kiril/Yunan harf Latin karşılığıyla, iki kez okunan konuşan adı teke iner (LatinLookalikes, SpeakerPrefix)": [
        ("mac", _CORE + "LatinLookalikes.swift", r"public static func fold\(_ text: String\) -> String"),
        ("windows", _WIN + "LatinLookalikes.cs", r"public static string Fold\(string text\)"),
        ("android", _DROID + "LatinLookalikes.kt", r"fun fold\(text: String\): String"),
        ("mac", _CORE + "SpeakerPrefix.swift", r"public static func collapsingRepeatedName\(_ text: String\) -> String"),
        ("windows", _WIN + "SpeakerPrefix.cs", r"public static string CollapsingRepeatedName\(string text\)"),
        ("android", _DROID + "SpeakerPrefix.kt", r"fun collapsingRepeatedName\(text: String\): String"),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"learnedPrompts\.filter\(seen\)\.withLatinLetters\(\)"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"learnedPrompts\.Filter\(seen\)\.WithLatinLetters\(\)"),
        ("android", _DROID + "SubtitlePipeline.kt", r"learnedPrompts\.filter\(seen\)\.withLatinLetters\(\)"),
        ("mac", _CORE + "Pipeline/SubtitlePipeline.swift", r"\.withoutRepeatedNames\(\)"),
        ("windows", _WIN + "SubtitlePipeline.cs", r"\.WithoutRepeatedNames\(\)"),
        ("android", _DROID + "SubtitlePipeline.kt", r"\.withoutRepeatedNames\(\)"),
        ("mac", _CORE_TESTS + "OcrMisreadTests.swift", r"func testPipelineTranslatesTheCorrectedLine"),
        ("windows", _WIN_TESTS + "OcrMisreadTests.cs", r"PipelineTranslatesTheCorrectedLine"),
        ("android", _DROID_TESTS + "OcrMisreadTest.kt", r"fun pipelineTranslatesTheCorrectedLine"),
    ],
    "Ekran yazısında ayar değerinin sayacı (\"On 3 / 3\") saat sayılmaz, tireli sözcük ve Mc/Mac adı bozuk okuma sayılmaz, \"&\" ile bağlı menü başlığı ad sayılmaz": [
        ("mac", _CORE + "ScreenTextDetector.swift", r"static func withoutCounter\(_ text: String\) -> String"),
        ("windows", _WIN + "ScreenTextDetector.cs", r"internal static string WithoutCounter\(string text\)"),
        ("android", _DROID + "ScreenTextDetector.kt", r"internal fun withoutCounter\(text: String\): String"),
        ("mac", _CORE + "ScreenTextDetector.swift", r"static func isMixedCase\(_ part: String\) -> Bool"),
        ("windows", _WIN + "ScreenTextDetector.cs", r"internal static bool IsMixedCase\(string part\)"),
        ("android", _DROID + "ScreenTextDetector.kt", r"internal fun isMixedCase\(part: String\): Boolean"),
        ("mac", _CORE + "ScreenTranslation.swift", r"static let menuWords: Set<String>"),
        ("windows", _WIN + "ScreenTranslation.cs", r"internal static readonly HashSet<string> MenuWords"),
        ("android", _DROID + "ScreenTranslation.kt", r"internal val menuWords = setOf\("),
        ("mac", _CORE_TESTS + "GarbledReadTests.swift", r"func testGarbledReadings"),
        ("windows", _WIN_TESTS + "GarbledReadTests.cs", r"void GarbledReadings"),
        ("android", _DROID_TESTS + "GarbledReadTest.kt", r"fun garbledReadings"),
    ],
    # Masaüstüne özgü (Windows = Mac; telefonlarda görüntü uygulamanın içinde, öğeler zaten kendi yerinde çizilir).
    "Görüntü bir pencereden okunurken yerinde çevrilen öğeler (telefon, harita kartı, ek alanlar) o pencerenin üstünde kendi yerinde; pencere izlenir, küçültülünce/oran uymayınca altyazı penceresine döner (GameWindowPlacement, #1479)": [
        ("mac", _CORE + "GameWindowPlacement.swift", r"public static func area\(window bounds: CGRect\?, onScreen: Bool, captured: CGSize\?"),
        ("windows", "windows/src/CouchSubs.Shell/GameWindowPlacement.cs", r"public static PixelRect\? Area\(GameWindowProbe probe\)"),
        ("mac", "mac/CouchSubs/UI/GameWindowOverlay.swift", r"panel\.order\(\.above, relativeTo: Int\(id\)\)"),
        ("windows", "windows/src/CouchSubs.App/Views/GameWindowOverlay.cs", r"private void KeepAbove\(\)"),
        ("mac", _CORE_TESTS + "GameWindowPlacementTests.swift", r"func testResizedWindowWaitsForTheNewCapture"),
        ("windows", "windows/tests/CouchSubs.Shell.Tests/GameWindowPlacementTests.cs", r"void ResizedWindowWaitsForTheFrameOfTheNewSize"),
    ],
}


def capabilities(problems):
    for name, places in CAPABILITIES.items():
        for platform, path, pattern in places:
            file = ROOT / path
            if not file.is_file() or not re.search(pattern, file.read_text()):
                problems.append(f"Ortak yetenek '{name}': {platform} tarafında yok ({path}).")
    # Android'in deneme dosyaları çekirdeğinkilerin kopyasıdır; ayrışırsa üç platform aynı vakaları koşmuyor demektir.
    for copy in sorted(ANDROID_FIXTURES.iterdir()):
        original = CORE_FIXTURES / copy.name
        if original.is_file() and original.read_bytes() != copy.read_bytes():
            problems.append(f"Ortak deneme dosyası {copy.name}: Android kopyası çekirdektekinden farklı; yeniden kopyalayın.")


def body(text, start):
    """`start` ile başlayan bildirimin { … } gövdesi."""
    i = text.index(start)
    j = text.index("{", i)
    depth = 0
    for k in range(j, len(text)):
        if text[k] == "{":
            depth += 1
        elif text[k] == "}":
            depth -= 1
            if depth == 0:
                return text[j + 1:k]
    raise ValueError(start)


def windows_fields():
    record = body(WIN_SETTINGS.read_text(), "public sealed record UserSettings")
    return set(re.findall(r"^\s*public\s+[\w<>\[\]?, .]+?\s+(\w+)\s*\{\s*get;\s*init\b", record, re.M))


def core_fields():
    struct = body(CORE_SETTINGS.read_text(), "public struct UserSettings")
    return set(re.findall(r"^    public var (\w+)", struct, re.M))


def core_style_fields():
    struct = body(CORE_STYLE.read_text(), "public struct SubtitleStyle")
    return set(re.findall(r"^    public var (\w+)", struct, re.M))


def windows_style_fields():
    text = WIN_STYLE.read_text()
    start = text.index("public sealed record SubtitleStyle(")
    params = text[start:text.index(")\n{", start)]
    return set(re.findall(r"^\s*[\w<>\[\]?, .]+?\s+(\w+)\s*=", params, re.M))


def android_style_fields():
    text = ANDROID_STYLE.read_text()
    start = text.index("data class SubtitleStyle(")
    params = text[start:text.index("\n)", start)]
    return set(re.findall(r"^\s*val (\w+)\s*:", params, re.M))


def android_settings_fields():
    cls = body(ANDROID_SETTINGS.read_text(), "class AppSettings(")
    return set(re.findall(r"^    (?:override )?var (\w+)\s*:", cls, re.M))


def catalog_keys(paths, catalog):
    found = set()
    for path in paths:
        for match in re.findall(r'"((?:[^"\\]|\\.)*)"', path.read_text()):
            key = match.replace('\\"', '"')
            if key in catalog:
                found.add(key)
    return found


def lowered(rules, left, right):
    return {"pairs": {a.lower(): b.lower() for a, b in rules.get("pairs", {}).items()},
            f"{left}_only": {k.lower(): v for k, v in rules.get(f"{left}_only", {}).items()},
            f"{right}_only": {k.lower(): v for k, v in rules.get(f"{right}_only", {}).items()}}


def normalized(text):
    """Biçim yer tutucuları platforma göre değişir (%@, %lld, %1$s, %d): hepsi %@ sayılır."""
    return re.sub(r"%(\d+\$)?(@|lld|ld|d|s)", "%@", text)


def ios_texts(catalog):
    found = set()
    for path in IOS_SCREENS:
        for match in re.findall(r'"((?:[^"\\]|\\.)*)"', path.read_text()):
            key = match.replace('\\"', '"')
            if key in catalog:
                found.add(normalized(key))
    return found


def android_texts():
    english = {}
    for node in ET.parse(ANDROID_EN).getroot().iter("string"):
        english[node.get("name")] = "".join(node.itertext()).replace("\\'", "'").replace('\\"', '"')
    used = set()
    for path in ANDROID_SCREENS:
        used |= set(re.findall(r"R\.string\.([a-z0-9_]+)", path.read_text()))
    return {normalized(english[name]): name for name in used if name in english}


def compare(title, left_name, left, right_name, right, rules, problems):
    """`left` ve `right` kümeleri; `rules`: pairs (sol → sağ), <sol>_only ve <sağ>_only (gerekçeli)."""
    pairs = rules.get("pairs", {})
    left_only_allowed = rules.get(f"{left_name}_only", {})
    right_only_allowed = rules.get(f"{right_name}_only", {})
    for key, value in list(left_only_allowed.items()) + list(right_only_allowed.items()):
        if not isinstance(value, str) or not value.strip():
            problems.append(f"{title}: '{key}' için gerekçe yok.")
    matched_right = set()
    for a, b in pairs.items():
        if a not in left or b not in right:
            problems.append(f"{title}: eşleme '{a}' → '{b}' artık geçerli değil (biri yok); listeden çıkarın.")
        matched_right.add(b)
    left_rest = {k for k in left - right if k not in pairs}
    right_rest = {k for k in right - left if k not in matched_right}
    for key in sorted(left_rest - set(left_only_allowed)):
        problems.append(f"{title}: '{key}' yalnız {left_name} tarafında. Öbür platforma ekleyin ya da izin listesine gerekçesiyle yazın.")
    for key in sorted(right_rest - set(right_only_allowed)):
        problems.append(f"{title}: '{key}' yalnız {right_name} tarafında. Öbür platforma ekleyin ya da izin listesine gerekçesiyle yazın.")
    for key in sorted(set(left_only_allowed) - left_rest):
        problems.append(f"{title}: izin listesindeki '{key}' ({left_name}_only) artık fark değil; listeden çıkarın.")
    for key in sorted(set(right_only_allowed) - right_rest):
        problems.append(f"{title}: izin listesindeki '{key}' ({right_name}_only) artık fark değil; listeden çıkarın.")


def main():
    rules = json.loads(ALLOWLIST.read_text())
    problems = []

    win = {name.lower(): name for name in windows_fields()}
    core = {name.lower(): name for name in core_fields()}
    desktop = rules["desktop_settings"]
    desktop_rules = {
        "pairs": {a.lower(): b.lower() for a, b in desktop.get("pairs", {}).items()},
        "windows_only": {k.lower(): v for k, v in desktop.get("windows_only", {}).items()},
        "mac_only": {k.lower(): v for k, v in desktop.get("mac_only", {}).items()},
    }
    compare("Masaüstü ayarları (Windows UserSettings ↔ core UserSettings)", "windows", set(win), "mac", set(core),
            desktop_rules, problems)

    catalog = json.loads(CATALOG.read_text())["strings"]
    ios = ios_texts(catalog)
    android = android_texts()
    mobile = rules["mobile_settings"]
    mobile_rules = {
        "pairs": {normalized(a): normalized(b) for a, b in mobile.get("pairs", {}).items()},
        "iphone_only": {normalized(k): v for k, v in mobile.get("iphone_only", {}).items()},
        "android_only": {normalized(k): v for k, v in mobile.get("android_only", {}).items()},
    }
    compare("Telefon ayar ekranları (iPhone Profile.swift ↔ Android ProfileScreens.kt)", "iphone", ios, "android",
            set(android), mobile_rules, problems)

    core_style = {name.lower() for name in core_style_fields()}
    win_style = {name.lower() for name in windows_style_fields()}
    android_style = {name.lower() for name in android_style_fields()}
    style = rules["style_fields"]
    compare("Altyazı biçimi (Windows SubtitleStyle ↔ core SubtitleStyle)", "windows", win_style, "mac", core_style,
            lowered(style.get("windows_mac", {}), "windows", "mac"), problems)
    compare("Altyazı biçimi (Android SubtitleStyle ↔ core SubtitleStyle)", "android", android_style, "iphone", core_style,
            lowered(style.get("android_iphone", {}), "android", "iphone"), problems)

    mac_page = catalog_keys([MAC_SETTINGS_PAGE], catalog)
    iphone_all = catalog_keys(sorted(IOS_APP.rglob("*.swift")), catalog)
    allowed = rules["mac_settings_on_iphone"]
    for key in sorted(mac_page - iphone_all - set(allowed)):
        problems.append(f"Mac Ayarlar ↔ iPhone: '{key}' Mac'in Ayarlar sayfasında var, iPhone'da yok. iPhone'a (ve Android'e) ekleyin "
                        "ya da scripts/parity-allowlist.json › mac_settings_on_iphone'a gerekçesiyle yazın.")
    for key, reason in allowed.items():
        if not isinstance(reason, str) or not reason.strip():
            problems.append(f"Mac Ayarlar ↔ iPhone: '{key}' için gerekçe yok.")
        elif key not in mac_page or key in iphone_all:
            problems.append(f"Mac Ayarlar ↔ iPhone: izin listesindeki '{key}' artık fark değil; listeden çıkarın.")

    phone_core = {name.lower() for name in core_fields() | core_style_fields()}
    android_settings = {name.lower() for name in android_settings_fields()}
    compare("Telefon ayar modeli (Android AppSettings ↔ core UserSettings + SubtitleStyle)", "android", android_settings,
            "iphone", phone_core, lowered(rules["phone_settings"], "android", "iphone"), problems)

    capabilities(problems)

    if problems:
        print("Platform eşitliği denetimi başarısız (KALICI KURAL: Windows = Mac, Android = iPhone):")
        print("\n".join("  - " + p for p in problems))
        sys.exit(1)
    print(f"Tamam: {len(win)} Windows / {len(core)} ortak ayar alanı, {len(ios)} iPhone / {len(android)} Android ayar metni eşit; "
          f"{len(core_style)} altyazı biçimi alanı dört platformda, Mac Ayarlar'ın {len(mac_page)} metni iPhone'da, "
          f"{len(android_settings)} Android ayarı eşli; {len(CAPABILITIES)} ortak yetenek her platformda.")


main()
