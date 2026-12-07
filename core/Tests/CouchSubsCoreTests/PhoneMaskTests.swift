// SPDX-License-Identifier: AGPL-3.0-only

import CoreGraphics
import XCTest
@testable import CouchSubsCore

/// #1704 (CS-F85PQA, iPhone 1.0.21): Vision kilitlenince okumalar satır yeri vermeyen Canlı Metin yedeğinde sürüyordu;
/// telefonun satırları yerine bakılarak ayıklanamadı, mesaj listesi ("Dook, Tyrone, Jason / Will do. / Lucia / Same
/// here") altyazıya karıştı. Bu durumda telefonun yeri okumadan önce kapatılır.
final class PhoneMaskTests: XCTestCase {
    private static func image(width: Int, height: Int, gray: UInt8) -> CGImage {
        let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
        let value = CGFloat(gray) / 255
        context.setFillColor(CGColor(red: value, green: value, blue: value, alpha: 1))
        context.fill(CGRect(x: 0, y: 0, width: width, height: height))
        return context.makeImage()!
    }

    /// Görüntünün (x, y) noktasının parlaklığı; y üstten.
    private static func gray(_ image: CGImage, x: Int, y: Int) -> UInt8 {
        var pixel = [UInt8](repeating: 0, count: 4)
        pixel.withUnsafeMutableBytes { buffer in
            let context = CGContext(data: buffer.baseAddress, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 4,
                                    space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
            context.draw(image, in: CGRect(x: -x, y: -(image.height - 1 - y), width: image.width, height: image.height))
        }
        return pixel[0]
    }

    func testMaskingBlacksOutOnlyTheBox() {
        let source = Self.image(width: 200, height: 100, gray: 230)
        // Sağ üst çeyrek kapatılır (üstten oranla).
        let masked = RegionCropper.masking(source, out: TextBox(left: 0.5, top: 0, right: 1, bottom: 0.5))
        XCTAssertEqual(masked.width, 200)
        XCTAssertEqual(masked.height, 100)
        XCTAssertLessThan(Self.gray(masked, x: 150, y: 20), 10, "telefonun yeri siyah")
        XCTAssertGreaterThan(Self.gray(masked, x: 150, y: 80), 200, "telefonun altı kalır")
        XCTAssertGreaterThan(Self.gray(masked, x: 50, y: 20), 200, "telefonun solu kalır")
    }

    func testMaskOutsideTheImageLeavesItUntouched() {
        let source = Self.image(width: 40, height: 20, gray: 230)
        XCTAssertTrue(RegionCropper.masking(source, out: TextBox(left: 1.2, top: 0, right: 1.5, bottom: 1)) === source)
    }

    /// Telefonun gövdesi karede; altyazı alanına göre yeri hesaplanır ve alanla sınırlanır.
    func testPhoneMaskIsPlacedInTheSubtitleArea() throws {
        let pose = GamePhoneGeometry.Pose(topX: 0.70, topY: 0.40, bottomX: 0.70, bottomY: 1.00)
        let phone = ScreenPhoneCard.Handset(pose: pose, aspect: 16.0 / 9)
        let area = TextBox(left: 0.14, top: 0.62, right: 0.86, bottom: 0.97)
        let mask = try XCTUnwrap(SubtitlePipeline.phoneMask(phone, in: area))
        let body = phone.bounds
        XCTAssertEqual(mask.top, 0, "telefon alanın üstünden başlıyor")
        XCTAssertEqual(mask.bottom, 1, "alttan kesik telefon alanın altına dek")
        XCTAssertEqual(mask.left, (body.left - SubtitlePipeline.phoneMaskPad - area.left) / (area.right - area.left), accuracy: 1e-9)
        XCTAssertEqual(mask.right, (body.right + SubtitlePipeline.phoneMaskPad - area.left) / (area.right - area.left), accuracy: 1e-9)
        // Ortadaki altyazının yeri (alanın ortası) kapatılmaz.
        XCTAssertGreaterThan(mask.left, 0.6)
    }

    func testPhoneOutsideTheAreaGivesNoMask() {
        let pose = GamePhoneGeometry.Pose(topX: 0.5, topY: 0.05, bottomX: 0.5, bottomY: 0.5)
        let phone = ScreenPhoneCard.Handset(pose: pose, aspect: 16.0 / 9)
        XCTAssertNil(SubtitlePipeline.phoneMask(phone, in: TextBox(left: 0.14, top: 0.62, right: 0.86, bottom: 0.97)))
    }
}
