// `MainViewController` is the exported Objective-C symbol the Swift shell names,
// `MainViewControllerKt.MainViewController()`. The name is the API, so it is PascalCase like the
// class it answers with, and ktlint's function-naming rule (which exempts only @Composable) has to
// be told so here.
@file:Suppress("ktlint:standard:function-naming", "FunctionNaming")

package com.taldro.app.ui

import androidx.compose.ui.window.ComposeUIViewController
import com.taldro.app.di.IosAppHost
import com.taldro.app.platform.PlatformHost
import platform.UIKit.UIViewController

/**
 * The one symbol the Swift shell names. Everything above it — the theme, the boot, the nav host, the
 * resolve sheet, every screen — is `commonMain`'s and is the same code the Android APK runs.
 *
 * `PlatformHost.rootViewController` is filled here rather than in Swift so the seams that present a
 * system controller (the share sheet, the photo picker, the camera) work without the shell knowing
 * they exist — the same contract `TaldroApplication.onCreate` fills `PlatformContext` under.
 */
fun MainViewController(): UIViewController =
    ComposeUIViewController {
        TaldroApp(IosAppHost.graph)
    }.also { PlatformHost.rootViewController = it }
