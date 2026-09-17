import UIKit
import shared

/// A cold launch from a universal link or from the debug scheme arrives here and not through
/// `onOpenURL`, because the SwiftUI scene is not connected yet. Both paths call the same Kotlin
/// entry point, which holds the tag in `AppGraph.launchScans` until a screen that takes scans is on
/// top -- the same gate Android's NFC dispatch Intent goes through (LaunchScanGate.kt).
class AppDelegate: NSObject, UIApplicationDelegate {
    func application(
        _ application: UIApplication,
        didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]? = nil
    ) -> Bool {
        if let url = options?[.url] as? URL {
            IosAppHost.shared.open(url: url.absoluteString)
        }
        return true
    }
}
