package com.taldro.app.platform

import platform.UIKit.UIViewController

/**
 * The iOS twin of `PlatformContext` (spec 7.4): one process-wide holder the app shell fills before any
 * graph exists. `MainViewController()` writes it on creation and clears it on deinit; the seams that need
 * something to present from — the share sheet, the photo picker, the camera — read it.
 *
 * Deliberately not `LocalUIViewController`: a `@Composable` local cannot serve `shareText`, which is a
 * plain function, and one holder for both is fewer moving parts.
 */
object PlatformHost {
    var rootViewController: UIViewController? = null
}
