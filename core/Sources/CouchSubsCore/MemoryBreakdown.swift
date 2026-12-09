// SPDX-License-Identifier: AGPL-3.0-only

import Darwin
import Foundation

/// Uzun oturumda belleğin nereye gittiğini gösteren on dakikalık döküm satırı (CS-U6WG2E: iPhone, PS5 1080p, GTA 6;
/// bellek 1,5-2 saatte 2 GB'a birikip uygulama kapanıyor, bellek koruması önbelleği boşaltsa da düşmüyor; Mac çekirdek
/// yolunda birikim yok). `SessionHealth.line` yalnız toplamı (phys_footprint) yazıyordu; bu satır toplamı parçalarına
/// ayırır: malloc yığını, çekirdeğin grafik/medya/sinir (Neural Engine) defterleri, IOSurface eşlemeleri, en büyük bellek
/// bölgeleri ve kuyruklarda bekleyen iş (görüntü çözücü, okuma, PiP). Yalnız ölçer, davranış değişmez.
public struct MemoryBreakdown: Equatable, Sendable {
    /// Bölge etiketine (VM_MEMORY_*) göre kirli + sıkıştırılmış bellek.
    public struct Region: Equatable, Sendable {
        public var name: String
        public var mb: Int
        public var count: Int
        public init(name: String, mb: Int, count: Int) {
            self.name = name
            self.mb = mb
            self.count = count
        }
    }

    public var footprintMB: Int
    /// malloc_zone_statistics: tüm bölgelerde kullanımdaki bayt.
    public var mallocMB: Int?
    /// Çekirdek defterleri (task_vm_info rev6+): grafik (IOSurface/Metal), medya (VideoToolbox/CoreMedia), sinir (ANE).
    public var graphicsMB: Int?
    public var mediaMB: Int?
    public var neuralMB: Int?
    /// Sıkıştırılmış bellek (ayak izine sayılır).
    public var compressedMB: Int?
    /// Bu süreçte eşlenmiş IOSurface bölgeleri (CVPixelBuffer'ların çoğu IOSurface'tir).
    public var ioSurfaceCount: Int?
    public var ioSurfaceMB: Int?
    /// En büyük bölgeler (etikete göre, büyükten küçüğe).
    public var topRegions: [Region]
    /// Görüntü çözücü kuyruğunda bekleyen kare (VideoToolbox'a verilmeyi bekleyen H.264 örnekleri).
    public var decodePending: Int?
    /// Okuma (Vision) kuyruğunda bekleyen istek.
    public var readQueue: String?
    /// PiP katmanının durumu ("kapalı", "açık; hazır", "açık; dolu" …); yoksa nil.
    public var pip: String?

    public init(footprintMB: Int, mallocMB: Int? = nil, graphicsMB: Int? = nil, mediaMB: Int? = nil, neuralMB: Int? = nil,
                compressedMB: Int? = nil, ioSurfaceCount: Int? = nil, ioSurfaceMB: Int? = nil, topRegions: [Region] = [],
                decodePending: Int? = nil, readQueue: String? = nil, pip: String? = nil) {
        self.footprintMB = footprintMB
        self.mallocMB = mallocMB
        self.graphicsMB = graphicsMB
        self.mediaMB = mediaMB
        self.neuralMB = neuralMB
        self.compressedMB = compressedMB
        self.ioSurfaceCount = ioSurfaceCount
        self.ioSurfaceMB = ioSurfaceMB
        self.topRegions = topRegions
        self.decodePending = decodePending
        self.readQueue = readQueue
        self.pip = pip
    }

    /// En büyük kaç bölge yazılır.
    public static let topCount = 4

    /// "bellek dökümü: ayak izi 1250 MB; malloc 310 MB; grafik 420 MB, medya 12 MB, sinir 35 MB, sıkıştırılmış 80 MB;
    /// IOSurface 37 adet 412 MB; en büyük: IOSurface 412 MB (37), MALLOC_LARGE 290 MB (120); çözücü kuyruğu 0 kare;
    /// okuma kuyruğu 1 (süren 1, bırakılmış 0); PiP açık; hazır". Bilinmeyen parçalar yazılmaz. Android'de aynı ön ek ("bellek dökümü:").
    public var line: String {
        var parts = ["bellek dökümü: ayak izi \(footprintMB) MB"]
        if let mallocMB { parts.append("malloc \(mallocMB) MB") }
        let ledgers = [("grafik", graphicsMB), ("medya", mediaMB), ("sinir", neuralMB), ("sıkıştırılmış", compressedMB)]
            .compactMap { name, mb in mb.map { "\(name) \($0) MB" } }
        if !ledgers.isEmpty { parts.append(ledgers.joined(separator: ", ")) }
        if let ioSurfaceCount { parts.append("IOSurface \(ioSurfaceCount) adet \(ioSurfaceMB ?? 0) MB") }
        if !topRegions.isEmpty {
            parts.append("en büyük: " + topRegions.map { "\($0.name) \($0.mb) MB (\($0.count))" }.joined(separator: ", "))
        }
        if let decodePending { parts.append("çözücü kuyruğu \(decodePending) kare") }
        if let readQueue { parts.append("okuma kuyruğu \(readQueue)") }
        if let pip { parts.append("PiP \(pip)") }
        return parts.joined(separator: "; ")
    }

    /// Süreç ölçümü (kuyruklar boş; çağıran doldurur). Bölgeler gezildiği için birkaç ms sürebilir: ana iş parçacığında
    /// değil, on dakikada bir çağrılır.
    public static func measure() -> MemoryBreakdown {
        var result = MemoryBreakdown(footprintMB: SessionHealth.footprintMB())
        result.mallocMB = mallocInUseMB()
        if let ledgers = ledgers() {
            result.graphicsMB = ledgers.graphics
            result.mediaMB = ledgers.media
            result.neuralMB = ledgers.neural
            result.compressedMB = ledgers.compressed
        }
        let regions = regionsByTag()
        let surface = regions[Self.ioSurfaceTag]
        result.ioSurfaceCount = surface?.count ?? 0
        result.ioSurfaceMB = surface.map { Int($0.bytes / 1_048_576) } ?? 0
        result.topRegions = top(regions)
        return result
    }

    // MARK: - Ölçümler

    static let ioSurfaceTag = 88  // VM_MEMORY_IOSURFACE

    /// malloc'un tüm bölgelerinde kullanımdaki bellek.
    static func mallocInUseMB() -> Int? {
        var stats = malloc_statistics_t()
        malloc_zone_statistics(nil, &stats)
        return stats.size_in_use > 0 ? Int(stats.size_in_use / 1_048_576) : nil
    }

    /// Çekirdeğin etiketli bellek defterleri (iOS 15 / macOS 12'den beri task_vm_info'da). Eski çekirdek bu alanları
    /// doldurmazsa nil.
    static func ledgers() -> (graphics: Int, media: Int, neural: Int, compressed: Int)? {
        var info = task_vm_info_data_t()
        var count = mach_msg_type_number_t(MemoryLayout<task_vm_info_data_t>.size / MemoryLayout<integer_t>.size)
        let result = withUnsafeMutablePointer(to: &info) {
            $0.withMemoryRebound(to: integer_t.self, capacity: Int(count)) {
                task_info(mach_task_self_, task_flavor_t(TASK_VM_INFO), $0, &count)
            }
        }
        guard result == KERN_SUCCESS,
              let end = MemoryLayout<task_vm_info_data_t>.offset(of: \.ledger_tag_neural_footprint_compressed),
              Int(count) * MemoryLayout<integer_t>.size >= end + MemoryLayout<Int64>.size else { return nil }
        func mb(_ a: Int64, _ b: Int64) -> Int { Int(max(0, a + b) / 1_048_576) }
        return (mb(info.ledger_tag_graphics_footprint, info.ledger_tag_graphics_footprint_compressed),
                mb(info.ledger_tag_media_footprint, info.ledger_tag_media_footprint_compressed),
                mb(info.ledger_tag_neural_footprint, info.ledger_tag_neural_footprint_compressed),
                Int(info.compressed / 1_048_576))
    }

    struct TagTotal: Equatable {
        var bytes: UInt64 = 0
        var count = 0
    }

    /// Süreç adres alanındaki bölgeler etikete göre: kirli + sıkıştırılmış sayfalar (ayak izine giren kısım) ve bölge sayısı.
    static func regionsByTag() -> [Int: TagTotal] {
        var totals: [Int: TagTotal] = [:]
        var address: vm_address_t = 0
        var depth: natural_t = 0
        let page = UInt64(vm_page_size)
        // Bozuk bir adres alanında sonsuz döngüye girmemek için üst sınır.
        for _ in 0..<200_000 {
            var size: vm_size_t = 0
            var info = vm_region_submap_info_data_64_t()
            var count = mach_msg_type_number_t(MemoryLayout<vm_region_submap_info_data_64_t>.size / MemoryLayout<natural_t>.size)
            let result = withUnsafeMutablePointer(to: &info) {
                $0.withMemoryRebound(to: Int32.self, capacity: Int(count)) {
                    vm_region_recurse_64(mach_task_self_, &address, &size, &depth, $0, &count)
                }
            }
            guard result == KERN_SUCCESS else { break }
            if info.is_submap != 0 {
                depth += 1
                continue
            }
            let tag = Int(info.user_tag)
            let bytes = (UInt64(info.pages_dirtied) + UInt64(info.pages_swapped_out)) * page
            if bytes > 0 || tag == ioSurfaceTag {
                totals[tag, default: TagTotal()].bytes += bytes
                totals[tag, default: TagTotal()].count += 1
            }
            let (next, overflow) = address.addingReportingOverflow(size)
            if overflow { break }
            address = next
        }
        return totals
    }

    static func top(_ totals: [Int: TagTotal], count: Int = topCount) -> [Region] {
        totals.filter { $0.value.bytes >= 1_048_576 }
            .sorted { $0.value.bytes != $1.value.bytes ? $0.value.bytes > $1.value.bytes : $0.key < $1.key }
            .prefix(count)
            .map { Region(name: tagName($0.key), mb: Int($0.value.bytes / 1_048_576), count: $0.value.count) }
    }

    /// VM_MEMORY_* etiketlerinin vmmap'teki adları (bilinmeyen: "etiket N").
    static func tagName(_ tag: Int) -> String {
        switch tag {
        case 0: "etiketsiz"
        case 1: "MALLOC"
        case 2: "MALLOC_SMALL"
        case 3: "MALLOC_LARGE"
        case 4: "MALLOC_HUGE"
        case 7: "MALLOC_TINY"
        case 8: "MALLOC_LARGE_REUSABLE"
        case 9: "MALLOC_LARGE_REUSED"
        case 11: "MALLOC_NANO"
        case 12: "MALLOC_MEDIUM"
        case 20: "MACH_MSG"
        case 21: "IOKit"
        case 30: "STACK"
        case 31: "GUARD"
        case 33: "DYLIB"
        case 41: "Foundation"
        case 42: "CoreGraphics"
        case 51: "CoreAnimation"
        case 52: "CGImage"
        case 55: "CG_SHARED"
        case 56: "CG_FRAMEBUFFERS"
        case 57: "CG_BACKINGSTORES"
        case 60: "dyld"
        case 61: "dyld_malloc"
        case 63: "JavaScriptCore"
        case 68: "CoreImage"
        case 70: "ImageIO"
        case 74: "libdispatch"
        case 75: "Accelerate"
        case 76: "CoreUI"
        case 82: "SWIFT_RUNTIME"
        case 83: "SWIFT_METADATA"
        case ioSurfaceTag: "IOSurface"
        case 89: "libnetwork"
        case 90: "Audio"
        case 91: "VideoBitstream"
        case 92: "CM_XPC"
        case 94: "CM_MEMORYPOOL"
        case 95: "CM_READCACHE"
        case 100: "IOAccelerator"
        case 101: "CM_REGWARP"
        case 109: "Neural"
        default: "etiket \(tag)"
        }
    }
}
