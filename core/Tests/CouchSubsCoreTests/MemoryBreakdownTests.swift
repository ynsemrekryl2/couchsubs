// SPDX-License-Identifier: AGPL-3.0-only

import CoreVideo
import XCTest
@testable import CouchSubsCore

/// Bellek dökümü satırı (CS-U6WG2E): biçim, bilinmeyen parçaların atlanması ve süreç ölçümünün gerçek değer vermesi.
final class MemoryBreakdownTests: XCTestCase {
    func testFullLine() {
        let dump = MemoryBreakdown(footprintMB: 1250, mallocMB: 310, graphicsMB: 420, mediaMB: 12, neuralMB: 35, compressedMB: 80,
                                   ioSurfaceCount: 37, ioSurfaceMB: 412,
                                   topRegions: [.init(name: "IOSurface", mb: 412, count: 37), .init(name: "MALLOC_LARGE", mb: 290, count: 120)],
                                   decodePending: 0, readQueue: "1 (süren 1, bırakılmış 0)", pip: "açık, katman ekranda, 12 kare verildi, yeni kareye hazır")
        XCTAssertEqual(dump.line,
                       "bellek dökümü: ayak izi 1250 MB; malloc 310 MB; grafik 420 MB, medya 12 MB, sinir 35 MB, sıkıştırılmış 80 MB; "
                       + "IOSurface 37 adet 412 MB; en büyük: IOSurface 412 MB (37), MALLOC_LARGE 290 MB (120); çözücü kuyruğu 0 kare; "
                       + "okuma kuyruğu 1 (süren 1, bırakılmış 0); PiP açık, katman ekranda, 12 kare verildi, yeni kareye hazır")
    }

    func testUnknownPartsAreLeftOut() {
        XCTAssertEqual(MemoryBreakdown(footprintMB: 300).line, "bellek dökümü: ayak izi 300 MB")
        XCTAssertEqual(MemoryBreakdown(footprintMB: 300, mediaMB: 5, ioSurfaceCount: 0).line,
                       "bellek dökümü: ayak izi 300 MB; medya 5 MB; IOSurface 0 adet 0 MB")
    }

    func testTopRegionsAreLargestFirstAndSmallOnesDropped() {
        let totals: [Int: MemoryBreakdown.TagTotal] = [
            1: .init(bytes: 50 << 20, count: 3),
            3: .init(bytes: 300 << 20, count: 10),
            88: .init(bytes: 400 << 20, count: 40),
            200: .init(bytes: 2 << 20, count: 1),
            7: .init(bytes: 100 << 10, count: 2),
        ]
        XCTAssertEqual(MemoryBreakdown.top(totals, count: 3), [
            .init(name: "IOSurface", mb: 400, count: 40),
            .init(name: "MALLOC_LARGE", mb: 300, count: 10),
            .init(name: "MALLOC", mb: 50, count: 3),
        ])
        XCTAssertEqual(MemoryBreakdown.tagName(200), "etiket 200")
    }

    /// Gerçek ölçüm: ayak izi ve malloc dolu, yeni ayrılan IOSurface'ler sayılıyor.
    func testMeasureSeesThisProcess() throws {
        let before = MemoryBreakdown.measure()
        XCTAssertGreaterThan(before.footprintMB, 0)
        XCTAssertNotNil(before.mallocMB)
        XCTAssertNotNil(before.ioSurfaceCount)
        XCTAssertTrue(before.line.hasPrefix("bellek dökümü: ayak izi "))

        // 8 adet 1920x1080 BGRA IOSurface (her biri ~8 MB) ayrılıp yazılır: IOSurface sayısı ve boyu artmalı.
        var buffers: [CVPixelBuffer] = []
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary
        for _ in 0..<8 {
            var buffer: CVPixelBuffer?
            XCTAssertEqual(CVPixelBufferCreate(nil, 1920, 1080, kCVPixelFormatType_32BGRA, attributes, &buffer), kCVReturnSuccess)
            let pixel = try XCTUnwrap(buffer)
            CVPixelBufferLockBaseAddress(pixel, [])
            memset(CVPixelBufferGetBaseAddress(pixel), 0x7F, CVPixelBufferGetDataSize(pixel))
            CVPixelBufferUnlockBaseAddress(pixel, [])
            buffers.append(pixel)
        }
        let after = MemoryBreakdown.measure()
        XCTAssertGreaterThanOrEqual(after.ioSurfaceCount ?? 0, (before.ioSurfaceCount ?? 0) + 8)
        XCTAssertGreaterThanOrEqual(after.ioSurfaceMB ?? 0, (before.ioSurfaceMB ?? 0) + 50)
        withExtendedLifetime(buffers) {}
    }

    func testReadQueueBacklogText() {
        XCTAssertEqual(ReadQueue().backlogText, "0 (süren 0, bırakılmış 0)")
    }
}
