// SPDX-License-Identifier: AGPL-3.0-only

@testable import CouchSubsCore
import XCTest

/// İstekleri saklar; DeepL'e "[tr] cümle" diye yanıt verir, yapay zekâ isteklerini hatayla bitirir (yedek çevirir).
private final class RecordingService: URLProtocol {
    nonisolated(unsafe) static var bodies: [String] = []

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }

    override func startLoading() {
        var data = request.httpBody ?? Data()
        if data.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            var buffer = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable {
                let count = stream.read(&buffer, maxLength: buffer.count)
                if count <= 0 { break }
                data.append(buffer, count: count)
            }
            stream.close()
        }
        Self.bodies.append(String(decoding: data, as: UTF8.self))
        guard request.url?.host?.contains("deepl") == true else {
            client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost))
            return
        }
        let body = (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]
        let texts = body["text"] as? [String] ?? []
        let reply = try! JSONSerialization.data(withJSONObject: ["translations": texts.map { ["text": "[tr] " + $0] }])
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: nil)!,
                            cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: reply)
        client?.urlProtocolDidFinishLoading(self)
    }

    override func stopLoading() {}

    static func session() -> URLSession {
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [RecordingService.self]
        return URLSession(configuration: configuration)
    }
}

private final class LocalFallback: TextTranslator {
    func translate(_ text: String) async throws -> String { "yerel: " + text }
}

/// #1713: sözlüğün tam satır karşılıkları (`lines`: "BONFIRE LIT" → "KAMP ATEŞİ YAKILDI") ücretsiz çeviri gibi DeepL'de
/// ve yapay zekâda (Gemini, Claude, OpenAI, DeepSeek) da kullanılır; satır hizmete gitmez. Windows
/// (DeepLTranslatorTests/AiTranslatorTests.GlossaryLines…) ve Android (GlossaryLinesTest) aynı.
final class GlossaryLinesTests: XCTestCase {
    override func setUp() {
        RecordingService.bodies = []
    }

    func testWholeLineUsesTheFreeEngineFormat() {
        let glossary = Glossary.builtIn
        XCTAssertEqual(GlossaryLines.whole("BONFIRE LIT", glossary: glossary), "KAMP ATEŞİ YAKILDI")
        XCTAssertEqual(GlossaryLines.whole("ANDRE: Reloading!", glossary: glossary), "ANDRE: Şarjör değiştiriyorum!")
        XCTAssertNil(GlossaryLines.whole("Reloading! Stay close.", glossary: glossary))
        XCTAssertNil(GlossaryLines.whole("Open the door.", glossary: glossary))
        XCTAssertNil(GlossaryLines.whole("", glossary: glossary))
    }

    func testDeepLDoesNotSendGlossaryLines() async throws {
        let cache = TranslationCache()
        // Önbellekte duran eski DeepL çevirisi de kullanılmaz.
        cache.store("ŞENLİK ATEŞİ YAKILDI", for: "BONFIRE LIT")
        cache.store("ŞENLİK ATEŞİ YAKILDI", for: DeepLMarkup.cacheKey("BONFIRE LIT", glossary: GlossaryStore.builtInOnly().glossary))
        let translator = DeepLTranslator(key: "abc:fx", fallback: LocalFallback(), session: RecordingService.session(), cache: cache,
                                         glossary: .builtInOnly())
        let bonfire = try await translator.translate("BONFIRE LIT")
        XCTAssertEqual(bonfire, "KAMP ATEŞİ YAKILDI")
        let reload = try await translator.translate("ANDRE: Reloading!")
        XCTAssertEqual(reload, "ANDRE: Şarjör değiştiriyorum!")
        XCTAssertEqual(translator.spokenLines(for: "ANDRE: Reloading!").map(\.turkish), ["Şarjör değiştiriyorum!"])
        XCTAssertTrue(RecordingService.bodies.isEmpty)

        // Karışık satırda yalnız karşılığı olmayan cümle gider; satır bütünüyle önbelleğe yazılmaz.
        let mixed = try await translator.translate("Reloading! Stay close.")
        XCTAssertEqual(mixed, "Şarjör değiştiriyorum! [tr] Stay close.")
        XCTAssertEqual(RecordingService.bodies.count, 1)
        let sent = (try JSONSerialization.jsonObject(with: Data(RecordingService.bodies[0].utf8)) as? [String: Any])?["text"] as? [String]
        XCTAssertEqual(sent, ["Stay close."])
        let again = try await translator.translate("Reloading! Stay close.")
        XCTAssertEqual(again, mixed)
        XCTAssertEqual(RecordingService.bodies.count, 1)
    }

    func testAIServicesDoNotSendGlossaryLines() async throws {
        for provider in [AIProvider.gemini, .claude, .openAI, .deepSeek] {
            RecordingService.bodies = []
            let translator = AITranslator(provider: provider, key: "sk-SECRET-123", model: nil, fallback: LocalFallback(),
                                          session: RecordingService.session(), budget: RequestBudget(perMinute: 1000),
                                          glossary: .builtInOnly())
            let bonfire = try await translator.translate("BONFIRE LIT")
            XCTAssertEqual(bonfire, "KAMP ATEŞİ YAKILDI", provider.rawValue)
            let reload = try await translator.translate("ANDRE: Reloading!")
            XCTAssertEqual(reload, "ANDRE: Şarjör değiştiriyorum!", provider.rawValue)
            XCTAssertEqual(translator.cachedTranslation("BONFIRE LIT"), "KAMP ATEŞİ YAKILDI", provider.rawValue)
            XCTAssertTrue(RecordingService.bodies.isEmpty, provider.rawValue)

            // Ekran çevirisi: yalnız karşılığı olmayan yazı istenir (hizmet hata verir, yedek çevirir).
            let screen = try await translator.translateAll(["BONFIRE LIT", "Open the door."])
            XCTAssertEqual(screen, ["KAMP ATEŞİ YAKILDI", "yerel: Open the door."], provider.rawValue)
            XCTAssertFalse(RecordingService.bodies.isEmpty, provider.rawValue)
            XCTAssertTrue(RecordingService.bodies.allSatisfy { $0.contains("Open the door.") }, provider.rawValue)
            XCTAssertFalse(RecordingService.bodies.contains { $0.contains("BONFIRE") }, provider.rawValue)
        }
    }
}
