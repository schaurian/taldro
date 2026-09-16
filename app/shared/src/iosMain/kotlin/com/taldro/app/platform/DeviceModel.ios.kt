package com.taldro.app.platform

import platform.UIKit.UIDevice

/**
 * The device name SignIn puts into the token name, `"<device model> (taldro)"` (spec 4.1). `UIDevice.name`
 * is what the user called the phone ("Anna's iPhone"), which is exactly what a token list wants to show;
 * `model` answers the string "iPhone" for every iPhone ever made and would name every token the same.
 */
actual fun deviceModel(): String =
    UIDevice.currentDevice.name
        .trim()
        .ifEmpty { "iPhone" }
