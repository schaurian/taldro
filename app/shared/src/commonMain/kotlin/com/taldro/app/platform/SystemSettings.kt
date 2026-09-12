package com.taldro.app.platform

/**
 * The two system-settings deep links (spec 7.1, 7.2): `Scan` offers the first when the scanner is `Disabled`, the
 * camera panel the second when the permission is denied permanently.
 *
 * Both live in `com.taldro.app.platform`, beside `haptics()` and `KeepScreenOn` (spec 7.1: they open a system
 * screen rather than scan anything), so tasks 7 and 12 import `com.taldro.app.platform.openNfcSystemSettings`.
 *
 * `deviceModel()` is *not* here: task 3 put it in `platform/DeviceModel.kt` (defect 5).
 */
expect fun openNfcSystemSettings()

expect fun openAppSystemSettings()
