# iOS app

Design, 2026-09-16. Roadmap issue #145. Architectural. **Decision (owner):** Apple Developer account + TestFlight.

## Starting point
The shared module's UI is Compose Multiplatform in `commonMain` (screens, sheets, components), the network layer is
Ktor with an `HttpEngine.ios.kt` actual already present, and the iOS klibs compile on Linux. So the iOS app is not a
rewrite: it is the same Compose UI hosted in a thin Swift shell, plus iOS actuals for the platform seams.

## Scope
**Platform actuals** (`app/shared/src/iosMain/kotlin/com/taldro/app/…`), one per existing `expect`:
`TokenStore` (Keychain), `DeviceModel`, `Haptics` (`UIImpactFeedbackGenerator`), `HomePreference`,
`ThemePreference`, `LastBaseUrl` (`NSUserDefaults`), `ImageCompress`/`ImageSource` (`UIImage`, `PHPickerViewController`,
camera via `UIImagePickerController`), `KeepScreenOn` (`isIdleTimerDisabled`), `SystemSettings`
(`UIApplication.openSettingsURLString`), `CameraPreview` + code scanner (`AVCaptureSession` +
`AVCaptureMetadataOutput`, all formats per #144), NFC (`NFCTagReaderSession`/`NFCNDEFReaderSession`; UID for
plain tags, NDEF text/URL through the shared payload normalisation), `NfcTagIntents` → background NDEF URL reading
via universal links (`https://ui.taldro.com/t/<tag>` opens the app when installed).

**Host app** `app/iosApp/`: Xcode project, SwiftUI `App` with a `ComposeUIViewController` root, `Info.plist` usage
strings (camera, NFC, photo library), entitlements (NFC tag reading, associated domains for `ui.taldro.com`),
app icon and launch screen from the Android assets, bundle id `com.taldro.app`.

**Parity:** every Android screen and flow (scan, browse, item, create, move, trash, settings, people, numbering,
tokens/account from #140) — it is the same code; the work is the seams, gestures (edge swipe back, sheet drag),
safe areas, and the keyboard.

## Build and signing
- The Mac (w7) becomes a self-hosted GitHub runner with label `macos` for one job, `ios`, in `ci.yml`: `./gradlew
  :shared:linkReleaseFrameworkIosArm64`, `xcodebuild -scheme taldro archive`, export with an App Store Connect API key,
  upload with `xcrun altool` (or `fastlane pilot`) to TestFlight on tags. The API key and the signing certificate
  come from Bitwarden (AI Access) into GitHub secrets; the certificate is installed on the Mac's keychain once.
- Version and build number from the release tag, like the Android APK.
- Owner tasks: create the Apple Developer account, the app record, the API key; keep the Mac reachable for CI.

## Testing
- Shared unit tests run on `iosSimulatorArm64` in the `ios` job.
- Maestro drives the same e2e flows on an iOS simulator (ids are shared; the flows are YAML), so the existing suite
  becomes the iOS suite with an `ios` runner variant of `app/e2e/run.sh` on the Mac. NFC cannot run on a simulator;
  the NFC flows stay Android-only and NFC on iOS is verified manually on a device before the first TestFlight build.
- Screenshots per surface from the simulator (light/dark) in the PRs.

## Rollout
1. Seams + host app building locally on the Mac, running in the simulator with the staging API.
2. CI job on the Mac, TestFlight internal group (household).
3. Feature parity confirmed by the e2e suite on the simulator; NFC on a device.
4. Release alongside the next Android/web release; TestFlight build number = tag.

## Done when
Installed on a real iPhone via TestFlight; the e2e suite passes on the simulator; NFC and camera scanning verified on
the device; screenshots per surface; the `ios` job green on tags.
