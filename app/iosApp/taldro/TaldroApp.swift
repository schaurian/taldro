import SwiftUI
import shared

/// The whole iOS shell. Everything visible is Compose Multiplatform out of `shared`; this file exists
/// to own a window and to hand the OS's two entry points -- a universal link and a URL -- to Kotlin.
@main
struct TaldroApp: App {
    @UIApplicationDelegateAdaptor(AppDelegate.self) var delegate

    var body: some Scene {
        WindowGroup {
            ComposeRoot()
                // The Compose root draws its own status-bar and safe-area handling (TaldroApp.kt's
                // statusBarsPadding / navigationBarsPadding), so SwiftUI must not inset it twice.
                .ignoresSafeArea(.all)
                .ignoresSafeArea(.keyboard)
                .onOpenURL { url in IosAppHost.shared.open(url: url.absoluteString) }
                .onContinueUserActivity(NSUserActivityTypeBrowsingWeb) { activity in
                    guard let url = activity.webpageURL else { return }
                    IosAppHost.shared.open(url: url.absoluteString)
                }
        }
    }
}

private struct ComposeRoot: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController {
        MainViewControllerKt.MainViewController()
    }

    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
