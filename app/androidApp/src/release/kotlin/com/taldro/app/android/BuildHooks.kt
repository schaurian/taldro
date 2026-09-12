package com.taldro.app.android

import com.taldro.app.scan.NfcTagScanner
import com.taldro.app.scan.TagScanner
import io.ktor.client.engine.HttpClientEngine

/**
 * What differs between the build types (spec 9.1), in the two places it differs. The pair lives in `release/` and
 * `debug/` rather than `main/` because `main` cannot see the `debug` package and a `main` copy beside the `debug` one
 * would be a redeclaration — the precedent task 1 set for `LaunchExtras`.
 *
 * Release: the NFC scanner alone, and task 2's engine seam unchanged. Task 2's seam is called fully qualified and not
 * imported: inside this object the simple name `httpEngine` is the member below.
 */
object BuildHooks {
    fun tagScanner(nfc: NfcTagScanner): TagScanner = nfc

    fun httpEngine(): HttpClientEngine =
        com.taldro.app.platform
            .httpEngine()
}
