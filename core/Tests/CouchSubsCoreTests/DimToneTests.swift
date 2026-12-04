// SPDX-License-Identifier: AGPL-3.0-only

import CoreGraphics
import Foundation
import ImageIO
import XCTest
@testable import CouchSubsCore

/// Soluk görüntü (#1385, CS-XV9U5D; `DimTone`): Xbox yayınının parlaklığı dar aralığa sıkışınca ekran yazısı bulucu hiçbir
/// alan bulmuyordu. Gerçek kareler aynı aralığa sıkıştırılır: bulucu önce yine 0 alan bulur, birkaç saniye sonra görüntüyü
/// açıp alanları bulur. Normal kareler hiç açılmaz. Android (DimToneTest.kt) ve Windows (DimToneTests.cs) aynı durumlar.
final class DimToneTests: XCTestCase {
    private static let frames = URL(fileURLWithPath: #filePath).deletingLastPathComponent()
        .appendingPathComponent("../../../testdata/frames").standardized

    /// CS-XV9U5D'deki gibi sıkışık aralık (sınırlı aralıkta siyah 40, beyaz 136; tam aralıkta 28…140).
    private static func squeezed(_ image: CGImage) -> CGImage { shrunk(image, squeeze: true) }

    /// Bulucunun örnek boyuna (768x432) bir kez küçültülmüş kare (her örnekte büyük kare yeniden çizilmesin).
    private static func shrunk(_ image: CGImage, squeeze: Bool = false) -> CGImage {
        let width = ScreenTextDetector.columns * ScreenTextDetector.samples
        let height = ScreenTextDetector.rows * ScreenTextDetector.samples
        var pixels = [UInt8](repeating: 0, count: width * height * 4)
        let info = CGBitmapInfo.byteOrder32Big.rawValue | CGImageAlphaInfo.noneSkipLast.rawValue
        pixels.withUnsafeMutableBytes { buffer in
            let context = CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8,
                                    bytesPerRow: width * 4, space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: info)!
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        }
        for i in stride(from: 0, to: squeeze ? pixels.count : 0, by: 4) {
            for c in 0..<3 { pixels[i + c] = UInt8(28 + Int(pixels[i + c]) * 112 / 255) }
        }
        return ScreenTextDetectorTests.image(pixels, width: width, height: height)
    }

    private static func load(_ name: String) throws -> CGImage {
        let url = frames.appendingPathComponent(name)
        let source = try XCTUnwrap(CGImageSourceCreateWithURL(url as CFURL, nil), name)
        return try XCTUnwrap(CGImageSourceCreateImageAtIndex(source, 0, nil), name)
    }

    func testSqueezedGta6MenusFindTheirAreasOnceTheStreamIsKnownDim() throws {
        for name in ["gta6-menu-harita.jpg", "gta6-menu-gorevler.jpg", "gta6-harita-kart.jpg", "gta6-20-gorev.jpg"] {
            let frame = Self.squeezed(try Self.load(name))
            let detector = ScreenTextDetector()
            var notes: [String] = []
            detector.onLog = { notes.append($0) }
            // Soluk sayılmadan önce (Android beta.119'daki gibi) hiçbir karo aday olmaz.
            for i in 0..<(DimTone.run - 1) { detector.sample(frame, now: i * 100, excluded: []) }
            XCTAssertFalse(detector.dim, name)
            XCTAssertTrue(detector.areas.isEmpty, name)
            for i in (DimTone.run - 1)..<(DimTone.run + 15) { detector.sample(frame, now: i * 100, excluded: []) }
            XCTAssertTrue(detector.dim, name)
            XCTAssertFalse(detector.areas.isEmpty, name)
            XCTAssertTrue(notes.contains { $0.hasPrefix("ekran yazısı: görüntü soluk") }, name)
        }
    }

    func testNormalFramesAreNeverOpenedUp() throws {
        let names = try FileManager.default.contentsOfDirectory(atPath: Self.frames.path).filter { $0.hasSuffix(".jpg") }.sorted()
        XCTAssertGreaterThan(names.count, 50)
        // Bulucunun okuduğu noktaların histogramı doğrudan verilir (aynı kare her örnekte aynı histogramı verir; bütün
        // bulucuyu 77 karede koşmak CI'de dakikalar sürüyordu).
        let width = ScreenTextDetector.columns * ScreenTextDetector.samples
        let height = ScreenTextDetector.rows * ScreenTextDetector.samples
        for name in names {
            let pixels = try XCTUnwrap(GamePhonePixels(try Self.load(name), width: width, height: height), name)
            let (lumas, histogram) = ScreenTextDetector.lumas(pixels)
            var tone = DimTone.full()
            for _ in 0...(DimTone.run + 5) { _ = tone.observe(histogram, total: lumas.count) }
            XCTAssertNil(tone.table, name)
        }
    }

    private func histogram(_ pairs: [(Int, Int)]) -> [Int] {
        var h = [Int](repeating: 0, count: 256)
        for (v, n) in pairs { h[v] += n }
        return h
    }

    func testBrightOrBlackSampleEndsTheDimStateAtOnce() throws {
        var tone = DimTone.limited()
        let dim = histogram([(42, 300), (60, 600), (130, 100)])
        var line: String?
        for _ in 0..<DimTone.run { line = tone.observe(dim, total: 1000) ?? line }
        let table = try XCTUnwrap(tone.table)
        XCTAssertTrue(line?.hasPrefix("ekran yazısı: görüntü soluk") == true)
        XCTAssertEqual(table[42], 16)
        XCTAssertEqual(table[130], 235)
        XCTAssertTrue(tone.observe(histogram([(42, 300), (60, 600), (230, 100)]), total: 1000)?.contains("artık soluk değil") == true)
        XCTAssertNil(tone.table)
        for _ in 0..<(DimTone.run - 1) { _ = tone.observe(dim, total: 1000) }
        XCTAssertNil(tone.table)
        _ = tone.observe(histogram([(16, 300), (60, 600), (130, 100)]), total: 1000)
        for _ in 0..<(DimTone.run - 1) { _ = tone.observe(dim, total: 1000) }
        XCTAssertNil(tone.table)
        _ = tone.observe(dim, total: 1000)
        XCTAssertNotNil(tone.table)
    }

    /// CS-YX3SRZ (#1385, beta.122): siyahı 22–27, beyazı ≤155 olan yayında karanlık sahne en koyuyu 27'ye indirince kural
    /// 97 kez bırakılıyordu (beyaz hiç görülmemişken). Soluk durumda yalnız gerçek siyah ya da beyaz bırakır.
    func testDarkSceneOfADimStreamKeepsItOpenUntilRealBlackOrWhite() throws {
        var tone = DimTone.limited()
        let dim = histogram([(30, 300), (60, 600), (142, 100)])
        for _ in 0..<DimTone.run { _ = tone.observe(dim, total: 1000) }
        XCTAssertNotNil(tone.table)
        XCTAssertNil(tone.observe(histogram([(27, 500), (50, 400), (120, 100)]), total: 1000))
        XCTAssertNotNil(tone.table)
        XCTAssertNil(tone.observe(histogram([(22, 900), (23, 100)]), total: 1000))
        XCTAssertNotNil(tone.table)
        XCTAssertTrue(tone.observe(histogram([(17, 300), (60, 600), (142, 100)]), total: 1000)?.contains("artık soluk değil") == true)
        XCTAssertNil(tone.table)
        for _ in 0..<(DimTone.run + 5) { _ = tone.observe(histogram([(27, 300), (60, 600), (142, 100)]), total: 1000) }
        XCTAssertNil(tone.table)
        for _ in 0..<DimTone.run { _ = tone.observe(dim, total: 1000) }
        XCTAssertTrue(tone.observe(histogram([(27, 300), (60, 600), (200, 100)]), total: 1000)?.contains("artık soluk değil") == true)
        // Tam aralıkta (Mac/iPhone RGB) gerçek siyah eşiği 5.
        var full = DimTone.full()
        for _ in 0..<DimTone.run { _ = full.observe(histogram([(16, 300), (60, 600), (140, 100)]), total: 1000) }
        XCTAssertNotNil(full.table)
        XCTAssertNil(full.observe(histogram([(8, 300), (60, 600), (140, 100)]), total: 1000))
        XCTAssertNotNil(full.observe(histogram([(2, 300), (60, 600), (140, 100)]), total: 1000))
        XCTAssertNil(full.table)
    }

    func testDarkSceneIsNotStretchedBeyondTheMinimumWhite() throws {
        var tone = DimTone.limited()
        for _ in 0..<DimTone.run { _ = tone.observe(histogram([(40, 500), (60, 400), (80, 100)]), total: 1000) }
        let table = try XCTUnwrap(tone.table)
        XCTAssertEqual(table[40], 16)
        XCTAssertEqual(table[120], 235)
        XCTAssertLessThan(table[80], 160)
    }
}
