// SPDX-License-Identifier: AGPL-3.0-only

import CouchSubsCore
import XCTest
@testable import CouchSubs

/// #1725 (LG OLED55B7V-Z, webOS 3.5): LG Connect Apps kapalıyken TV kumanda kapılarına (3001/3000) bağlanılamıyor, izin
/// sorusu hiç çıkmıyordu. Eşleşme hatası bu ayarı söyler (Mac TVStep ve Windows TvAppMessages ile aynı).
final class LGConnectAppsTests: XCTestCase {
    func testLGPairingThatCannotConnectPointsToLGConnectApps() {
        XCTAssertTrue(TargetScreen.pairingMessage(for: SSAPClient.SSAPError.cannotConnect, brand: .lg).contains("LG Connect Apps"))
        XCTAssertFalse(TargetScreen.pairingMessage(for: SSAPClient.SSAPError.rejected("timeout"), brand: .lg).contains("LG Connect Apps"))
        XCTAssertFalse(TargetScreen.pairingMessage(for: SSAPClient.SSAPError.cannotConnect, brand: .samsung).contains("LG Connect Apps"))
    }
}
