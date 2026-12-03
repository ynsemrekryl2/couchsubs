// SPDX-License-Identifier: AGPL-3.0-only

import AppKit
import SwiftUI

/// Bu derleme resmi sürüm mü, deneme mi. Yalnız resmi sürüm (release.yml, scripts/release-mac.sh) Info.plist
/// `CSBuildChannel` değerini "release" yapar; Xcode'dan, elle xcodebuild'le ya da CI deneme paketiyle (mac-test.yml)
/// derlenen her uygulama deneme sürümüdür. Deneme sürümü pencerenin üstünde turuncu şerit ve Dock simgesinde "DENEME"
/// etiketi taşır: aynı anda açık resmi uygulamayla karışmasın, hangisinin denendiği hemen görülsün. İşaret oyun
/// görüntüsüne ve TV'ye çizilmez (yazı tanıma onu okuyup çevirmeye kalkmasın). App Store sürümünü App Store dağıtır;
/// orada işaret yok.
enum BuildChannel {
    static let isTest: Bool = {
        if Distribution.isAppStore { return false }
        let channel = Bundle.main.object(forInfoDictionaryKey: "CSBuildChannel") as? String
        return channel?.lowercased() != "release"
    }()

    /// Şeritte görünen tek satır: sürüm, yapı numarası ve uygulamanın derlendiği an.
    static var label: String {
        let info = Bundle.main.infoDictionary ?? [:]
        let version = info["CFBundleShortVersionString"] as? String ?? "?"
        let build = info["CFBundleVersion"] as? String ?? "?"
        var text = "DENEME SÜRÜMÜ · resmi uygulama değil · \(version) (\(build))"
        if let url = Bundle.main.executableURL,
           let date = try? url.resourceValues(forKeys: [.contentModificationDateKey]).contentModificationDate {
            let format = DateFormatter()
            format.locale = Locale(identifier: "tr_TR")
            format.dateFormat = "d MMM HH:mm"
            text += " · derlendi \(format.string(from: date))"
        }
        return text
    }

    /// Dock simgesine "DENEME" etiketi (deneme sürümünde).
    @MainActor static func markDockTile() {
        guard isTest else { return }
        NSApp.dockTile.badgeLabel = "DENEME"
    }
}

/// Deneme sürümünde pencerenin başlık çubuğu boyunca turuncu şerit. Tıklamaları geçirir: pencere yine sürüklenir.
struct TestBuildBanner: View {
    var body: some View {
        if BuildChannel.isTest {
            Text(verbatim: BuildChannel.label)
                .font(.system(size: 12, weight: .bold))
                .foregroundStyle(.white)
                .lineLimit(1)
                .padding(.horizontal, 90)
                .frame(maxWidth: .infinity)
                .frame(height: DSChrome.titlebar)
                .background(Color.orange)
                .allowsHitTesting(false)
                .accessibilityLabel(Text(verbatim: BuildChannel.label))
        }
    }
}
