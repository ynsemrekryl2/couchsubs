// SPDX-License-Identifier: AGPL-3.0-only

import Foundation

/// Soluk görüntü (#1385, CS-XV9U5D): bazı Xbox yayınlarında görüntünün bütün parlaklığı dar bir aralığa sıkışık geliyor
/// (Android günlüğünde üç oturumda en koyu %2'si 37–48, en açık %98'i 89–134; sınırlı aralıkta beyaz 235 olmalı). Oyunun
/// beyaz yazısı ekran yazısı bulucunun açık nokta eşiğine (160) hiç ulaşmıyor, otomatik ekran yazısı duraklatma
/// menüsünde ve haritada bile hiç alan bulmuyordu; yalnız GTA 6'nın hazır alanları çiziliyordu. Konsolun HDR görüntüsünün
/// yayın için SDR'ye çevrilmesi buna yol açabiliyor (TV'de HDMI'dan gelen görüntü normal).
///
/// Kural: ardışık `run` örnekte karenin en açık binde beşi `high`'ın altında ve en koyu yüzde biri `low`'un üstündeyse
/// (siyah da beyaz da yok) görüntü soluk sayılır; bulucunun gördüğü parlaklık o örneklerde görülen en koyu → `black`, en
/// açık → `white` olacak şekilde açılır. Bir örnekte gerçek siyah ya da beyaz görülünce hemen bırakılır. Normal yayında
/// siyah gölgeler ve beyaz arayüz yazısı birkaç saniye içinde görüldüğü için kural devreye girmez. Android (DimTone.kt)
/// ve Windows (DimTone.cs) aynı kural; eşikler parlaklık ölçeğine göre (Android sınırlı aralık 16–235, burada tam
/// aralık 0–255).
public struct DimTone {
    /// Soluk sayılmak için art arda bu kadar örnek (bulucu en çok 10 Hz örnekler: en az 3 sn).
    public static let run = 30
    /// Açılan aralığın en dar hâli (gürültünün aşırı büyütülmemesi için).
    public static let minSpan = 40

    let black: Int
    let white: Int
    let high: Int
    let low: Int
    let minWhite: Int
    /// Soluk durumdan çıkmak için gerçek siyah: en koyu yüzde bir bunun altına inmeli (#1385, CS-YX3SRZ; `low` yalnız başlama eşiği).
    var deep: Int = 20

    private var count = 0
    private var lo = 255
    private var hi = 0
    /// Açılan parlaklık tablosu (0–255 → 0–255); görüntü soluk değilse nil.
    public private(set) var table: [Int]?

    /// Tam aralıklı parlaklık (RGB'den; Mac/iPhone ve Windows).
    public static func full() -> DimTone { DimTone(black: 0, white: 255, high: 191, low: 14, minWhite: 121, deep: 5) }
    /// Sınırlı aralıklı parlaklık (Android'in ölçeği; testler için).
    public static func limited() -> DimTone { DimTone(black: 16, white: 235, high: 180, low: 28, minWhite: 120, deep: 20) }

    /// Bir örneğin parlaklık histogramı (256 kutu, `total` nokta). Görüntü soluk olmaya başladıysa ya da olmaktan
    /// çıktıysa günlük satırı döner.
    public mutating func observe(_ histogram: [Int], total: Int) -> String? {
        guard total > 0 else { return nil }
        let darkest = Self.percentile(histogram, total: total, share: 0.01)
        let brightest = Self.percentile(histogram, total: total, share: 0.995)
        let was = table != nil
        // Soluk durumda karanlık sahnenin en koyusu `low`un biraz altına inince bırakılmaz (#1385, CS-YX3SRZ: 97 bırakmanın
        // hepsi en koyu 22–27, beyaz hiç görülmemişken); yalnız gerçek beyaz ya da gerçek siyah (`deep`) bırakır.
        guard brightest < high, darkest >= (was ? deep : low) else {
            count = 0
            lo = 255
            hi = 0
            table = nil
            return was ? "ekran yazısı: görüntü artık soluk değil (en koyu %1 \(darkest), en açık binde 5 \(brightest)), parlaklık açılmıyor" : nil
        }
        count += 1
        lo = min(lo, darkest)
        hi = max(hi, brightest)
        guard count >= Self.run else { return nil }
        let top = max(hi, minWhite)
        let bottom = min(lo, top - Self.minSpan)
        let (black, white) = (self.black, self.white)
        table = (0..<256).map { v in min(255, max(0, black + (v - bottom) * (white - black) / (top - bottom))) }
        return was ? nil : "ekran yazısı: görüntü soluk (en koyu %1 \(lo), en açık binde 5 \(hi); Xbox'ta konsolun HDR görüntüsü olabilir), ekran yazısı aranırken parlaklık açılıyor"
    }

    public mutating func reset() {
        count = 0
        lo = 255
        hi = 0
        table = nil
    }

    private static func percentile(_ histogram: [Int], total: Int, share: Double) -> Int {
        let target = share * Double(total)
        var sum = 0
        for v in 0..<256 {
            sum += histogram[v]
            if Double(sum) >= target { return v }
        }
        return 255
    }
}
