package com.taldro.app.platform

import androidx.compose.runtime.Composable

/**
 * A documented no-op.
 *
 * UIKit has no per-window equivalent of Android's `FLAG_SECURE`. `UIScreen.isCaptured` OBSERVES a recording
 * or a mirroring session; it does not prevent one, and it says nothing about a screenshot. The workarounds
 * that exist (a secure `UITextField`'s layer borrowed as a container) are undocumented behaviour of a private
 * layer class, which is not a thing to put between a person and the token they just asked for.
 *
 * Refusing to compose the panel would be worse than showing it: the secret exists exactly once, and a client
 * that hid it would have destroyed it. So the panel renders, and the warning it carries -- "Copy it now. This
 * is the only time it is shown." -- is the whole of the protection here.
 *
 * iOS is parked at the owner's request; this file exists so the shared code compiles for the Apple targets.
 */
@Composable
actual fun SecureSurface() {
    // Intentionally empty. See the KDoc: there is nothing correct to do here on this platform.
}
