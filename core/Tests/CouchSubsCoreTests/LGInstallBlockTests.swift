// SPDX-License-Identifier: AGPL-3.0-only

@testable import CouchSubsCore
import XCTest

/// LG kurulum düğmesi pasifken altında nedeni yazılır (#1788). Ortak deneme dosyası Fixtures/lg-install-block.json
/// (Android LgInstallBlockTest aynı dosyayı okur).
final class LGInstallBlockTests: XCTestCase {
    func testReasonMatchesFixture() throws {
        let url = Bundle.module.url(forResource: "Fixtures", withExtension: nil)!.appendingPathComponent("lg-install-block.json")
        let root = try JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
        let cases = root["cases"] as! [[String: Any]]
        XCTAssertFalse(cases.isEmpty)
        for item in cases {
            let reason = LGInstallBlock.reason(working: item["working"] as! Bool, host: item["host"] as! String,
                                               isPhoneAddress: item["phone"] as! Bool, passphrase: item["passphrase"] as! String,
                                               hasKey: item["hasKey"] as! Bool)
            let expected: LGInstallBlock? = switch item["reason"] as? String {
            case "working": .working
            case "noAddress": .noAddress
            case "phoneAddress": .phoneAddress
            case "passphrase": .passphrase
            default: nil
            }
            XCTAssertEqual(reason, expected, item["name"] as! String)
        }
    }
}
