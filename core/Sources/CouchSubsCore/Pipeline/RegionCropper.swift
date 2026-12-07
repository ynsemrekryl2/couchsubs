// SPDX-License-Identifier: AGPL-3.0-only

import CoreGraphics

/// Görüntüde altyazının arandığı bölge, kenarlara oranla (0–1, üstten ve soldan).
public struct CropRegion: Codable, Equatable, Sendable {
    public var top = 0.62
    public var bottom = 0.97
    public var left = 0.14
    public var right = 0.86

    public init(top: Double = 0.62, bottom: Double = 0.97, left: Double = 0.14, right: Double = 0.86) {
        self.top = top
        self.bottom = bottom
        self.left = left
        self.right = right
    }
}

public enum RegionCropper {
    public static func crop(_ image: CGImage, to region: CropRegion) -> CGImage {
        let width = Double(image.width), height = Double(image.height)
        let rect = CGRect(x: width * region.left, y: height * region.top,
                          width: width * (region.right - region.left), height: height * (region.bottom - region.top))
        return image.cropping(to: rect.integral) ?? image
    }

    /// Görüntünün `box` (görüntüye oranla, 0–1, üstten ve soldan) kısmı siyaha boyanmış kopyası; kutu görüntüyle
    /// kesişmiyorsa görüntünün kendisi. Satır yeri vermeyen yedek okuyucuda (Canlı Metin, #1704) telefonun ekranındaki
    /// yazı okunmadan önce kapatılır: satırların yeri bilinmeyince telefonun satırları altyazıdan ayıklanamıyor,
    /// mesaj listesi altyazıya karışıyordu.
    public static func masking(_ image: CGImage, out box: TextBox) -> CGImage {
        let left = max(0, box.left), right = min(1, box.right), top = max(0, box.top), bottom = min(1, box.bottom)
        guard right > left, bottom > top else { return image }
        let width = image.width, height = image.height
        var result: CGImage?
        autoreleasepool {
            guard let context = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                                          space: CGColorSpaceCreateDeviceRGB(),
                                          bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue) else { return }
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
            context.setFillColor(CGColor(red: 0, green: 0, blue: 0, alpha: 1))
            // Core Graphics'in ekseni alttan yukarı.
            context.fill(CGRect(x: Double(width) * left, y: Double(height) * (1 - bottom),
                                width: Double(width) * (right - left), height: Double(height) * (bottom - top)).integral)
            result = context.makeImage()
        }
        return result ?? image
    }

    /// Bölgenin küçültülmüş gri kopyası: iki kareyi yazı tanımaya gerek kalmadan karşılaştırmaya yeter.
    public static func signature(of image: CGImage) -> [UInt8] {
        let width = ReadScheduler.signatureWidth, height = ReadScheduler.signatureHeight
        var pixels = [UInt8](repeating: 0, count: width * height)
        // Çizimin geçici nesneleri hemen bırakılır (`GamePhonePixels` gibi, #1488).
        autoreleasepool { pixels.withUnsafeMutableBytes { buffer in
            guard let context = CGContext(data: buffer.baseAddress, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
                                          space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue) else { return }
            context.interpolationQuality = .low
            context.draw(image, in: CGRect(x: 0, y: 0, width: width, height: height))
        } }
        return pixels
    }
}
