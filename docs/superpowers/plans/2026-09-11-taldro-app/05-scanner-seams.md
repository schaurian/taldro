# Task 5: Scanner seams, NFC, injector, haptics

**Files:**
- Create (`commonMain`, `shared/scan/`): `ScannerState.kt`, `TagScanner.kt`, `CodeScannerState.kt`, `CodeScanner.kt`, `InjectedTagScanner.kt`, `CompositeTagScanner.kt`, `TagHygiene.kt`
- Modify (`commonMain`, `shared/scan/`): `ScannedTag.kt` (task 3 created it; this task adds the `companion object` with `nfc` and `uidHex`). `ScanSource.kt` is task 3's and is **not** touched — re-creating either file is a redeclaration error (see "Plan defects found" 2)
- Create (`commonMain`, `shared/platform/`): `Haptics.kt`, `SystemSettings.kt` (`openNfcSystemSettings`, `openAppSystemSettings` only), `KeepScreenOn.kt`. `deviceModel()` stays in task 3's `platform/DeviceModel.kt` and is not declared here (see "Plan defects found" 5)
- Create (`androidMain/`): `platform/Haptics.android.kt`, `platform/SystemSettings.android.kt`, `platform/KeepScreenOn.android.kt`, `scan/NfcTagScanner.kt`
- Create (`app/shared/src/iosMain/kotlin/com/taldro/app/platform/`): `Haptics.ios.kt`, `SystemSettings.ios.kt`, `KeepScreenOn.ios.kt` (stub actuals; see "Plan defects found" 3)
- Create (`commonMain`): `shared/ui/ArmScannerWhileResumed.kt`
- Modify (`commonMain`): `shared/ui/TaldroApp.kt` (app-scoped arming inside the `Main` graph), `shared/di/AppGraph.kt` (`scanner`, `codeScanner`, `haptics` parameters and properties; `SessionParts(scanner = scanner)`)
- Modify: `app/shared/build.gradle.kts` (`lifecycle-runtime-compose` in `commonMain`, `activity-compose` and `kotlinx-coroutines-android` in `androidMain`), `app/gradle/libs.versions.toml` (the `kotlinx-coroutines-android` alias, at the version already pinned there)
- Create (`androidApp`): `src/release/kotlin/com/taldro/app/android/BuildHooks.kt` +, `src/debug/kotlin/com/taldro/app/android/BuildHooks.kt` +, `src/debug/AndroidManifest.xml`, `src/debug/kotlin/com/taldro/app/android/debug/DebugGraph.kt`, `DebugScanInjector.kt`, `DebugScanReceiver.kt`, `DebugScanLinkActivity.kt`
- Modify (`androidApp`): `src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (foreground-activity tracking, `nfc`, graph arguments), `MainActivity.kt` (NFC adapter-state receiver), `build.gradle.kts` (the androidTest `androidx.test:core-ktx` dependency)
- Test (`commonTest/`): `fake/FakeTagScanner.kt`, `fake/FakeHaptics.kt`, `scan/TagHygieneTest.kt`, `scan/CompositeTagScannerTest.kt`, `scan/InjectedTagScannerTest.kt` +, `scan/ScannedTagTest.kt` +; modify `fake/TestGraph.kt` (task 3) to pass the scanner and the haptics
- Test (`androidUnitTest/`): `platform/AndroidHapticsTest.kt` + (Robolectric)
- Test (`androidTest/`): `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DebugInjectorTest.kt`

**Interfaces:**
- Consumes: from task 1 — `AppGraph`, `TaldroApp`, `TaldroApplication.graph(extras)`, `MainActivity`, `Extras`/`LaunchExtras`, `PlatformContext`, `Tags`, the version catalog aliases `libs.lifecycle.runtime.compose`, `libs.androidx.activity.compose`, `libs.androidx.test.core.ktx`, `libs.kotlinx.coroutines.core`, `libs.ktor.client.core`, `app/e2e/lib.sh` (`log`, `die`, `ensure_sdk`, `ensure_avd`, `ensure_emulator`, `ANDROID_SERIAL`), `app/e2e/run.sh`; from task 2 — `expect fun httpEngine(): HttpClientEngine` (`platform/HttpEngine.kt`) and `AppGraph.engine`; from task 3 — `AppClock`, `SystemClock` (`platform/Clock.kt`), `deviceModel()` (`platform/DeviceModel.kt`), `ScanSource`, `ScannedTag` (the `data class` without a companion), `FakeClock`, `TestGraph`, `ScannerPart` (`fun interface ScannerPart { suspend fun disarm() }`, top level in `auth/SessionParts.kt` — there is no `SessionPart` namespace), `SessionParts` (with its `scanner: ScannerPart?` field), `Session.signOut` calling `parts.scanner?.disarm()`, `AppGraph(engine, tokenStore, clock, scope, debug, forceNoIndex, launchBaseUrl)` with `boot()`, the `SignIn` / `Main` graph switch in `TaldroApp`. **This task therefore starts from `main` with tasks 1, 2 and 3 merged** (defect 1 below). Task 4 may or may not be merged by then; when it is, its trailing `AppGraph` parameter `stateDispatcher`, its `SessionParts(listCache = …)` argument and its `TestGraph` lines stay exactly as they are (step 13).
- Produces (all signatures verbatim from the README's Shared interfaces unless the deviation is noted here and in "Plan defects found"):
  - `package com.taldro.app.scan`: `sealed interface ScannerState { Unavailable, Disabled, Disarmed, Armed, RequiresGesture, Reading }`; `interface TagScanner : ScannerPart { val tags: Flow<ScannedTag>; val state: StateFlow<ScannerState>; suspend fun arm(); override suspend fun disarm() }` (the supertype is this task's answer to defect 4, and it is the same shape task 7 uses for `ScanPipeline : PipelinePart`); `ScannedTag.companion object { fun nfc(uid: ByteArray, at: Instant): ScannedTag; fun uidHex(uid: ByteArray): String }`; `sealed interface CodeScannerState { NoCamera, PermissionRequired, PermissionDenied, Ready, Active }`; `interface CodeScanner { val codes: Flow<ScannedTag>; val state: StateFlow<CodeScannerState>; val torchAvailable: StateFlow<Boolean>; suspend fun requestPermission(): Boolean; fun setTorch(on: Boolean) }`; `class InjectedTagScanner(scope: CoroutineScope, clock: AppClock) : TagScanner { override val tags: SharedFlow<ScannedTag>; fun inject(value: String, source: ScanSource = ScanSource.NFC, delay: Duration = Duration.ZERO) }`; `class CompositeTagScanner(private val delegates: List<TagScanner>, scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) : TagScanner { override val tags: SharedFlow<ScannedTag>; companion object { fun mergeStates(states: List<ScannerState>): ScannerState } }` (the trailing `scope` default is this task's: `state` is a `combine(…).stateIn` and `tags` a `merge(…)` republished through the 7.1 `SharedFlow`); `object TagHygiene { const val MAX_LENGTH = 128; const val EMPTY, TOO_LONG, CONTROL: String; sealed interface Result { Accepted(value), Rejected(message) }; fun check(raw: String): Result }`.
  - `package com.taldro.app.scan` (`androidMain`): `class NfcTagScanner(activityProvider: () -> ComponentActivity?, clock: AppClock = SystemClock) : TagScanner { override val tags: SharedFlow<ScannedTag>; fun onAdapterStateChanged() }`.
  - `package com.taldro.app.platform`: `enum class Feedback { RESOLVED, ADDED, CORRECTED, REFUSED, NEUTRAL, ERROR }`; `interface Haptics { var enabled: Boolean; fun play(feedback: Feedback, intensity: Float = 1f) }`; `expect fun haptics(): Haptics`; `expect fun openNfcSystemSettings()`; `expect fun openAppSystemSettings()`; `@Composable expect fun KeepScreenOn(enabled: Boolean)`; Android: `class AndroidHaptics(context: Context) : Haptics`, plus the `internal` seam `VibratorSeam`, the `internal sealed interface HapticPattern` and `internal fun patternFor(feedback, intensity, primitives)` the Robolectric test asserts on; iOS: no-op stub actuals.
  - `package com.taldro.app.ui`: `@Composable fun ArmScannerWhileResumed(scanner: TagScanner)` (called by `TaldroApp` inside the `Main` graph).
  - `package com.taldro.app.di`: `AppGraph(engine, tokenStore, scanner: TagScanner, codeScanner: CodeScanner?, haptics: Haptics, clock, scope, debug, forceNoIndex, launchBaseUrl: String? = null)` (followed by task 4's `stateDispatcher` when task 4 is already on `main`) with `val scanner: TagScanner; val codeScanner: CodeScanner?; val haptics: Haptics`, and `SessionParts(scanner = scanner)` in the `Session` construction. Task 3's trailing `launchBaseUrl` stays — it carries the `base_url` launch extra of spec 9.3 and delivery design section 7 (see "Plan defects found" 6). The README's `di` block also lists an `imageLoaderFactory` before `launchBaseUrl`; that parameter does **not** exist yet and arrives in task 6.
  - `package com.taldro.app.android`: `object BuildHooks { fun tagScanner(nfc: NfcTagScanner): TagScanner; fun httpEngine(): HttpClientEngine }` — one copy per build type, release in `src/release/`, debug in `src/debug/` (`main` cannot see the `debug` package; task 1 set the same precedent for `LaunchExtras`). Release: the NFC scanner alone and `com.taldro.app.platform.httpEngine()`. Debug: `CompositeTagScanner(listOf(nfc, DebugGraph.injector))` and `DebugGraph.engineOverride ?: com.taldro.app.platform.httpEngine()`. `BuildHooks.httpEngine()` is a build-type wrapper around task 2's seam, never a second engine implementation. Also `TaldroApplication.nfc: NfcTagScanner` and `TaldroApplication.foregroundActivity: ComponentActivity?`.
  - `package com.taldro.app.android.debug`: `object DebugScanInjector { fun inject(context: Context, tag: String, source: String?, delayMs: Long?) }`; `class DebugScanReceiver : BroadcastReceiver()` with `ACTION = "com.taldro.app.debug.SCAN"`, `EXTRA_TAG = "tag"`, `EXTRA_SOURCE = "source"`, `EXTRA_DELAY_MS = "delay_ms"`; `class DebugScanLinkActivity : Activity()` for `taldro-debug://scan?tag=…&source=…&delay_ms=…`; `object DebugGraph { @Volatile var engineOverride: HttpClientEngine?; val injector: InjectedTagScanner }`.
  - `package com.taldro.app.fake`: `class FakeTagScanner(clock: FakeClock, initial: ScannerState = ScannerState.Armed) : TagScanner { override val tags: SharedFlow<ScannedTag>; override val state: MutableStateFlow<ScannerState>; val armCalls: Int; val disarmCalls: Int; fun emit(value: String, source: ScanSource = ScanSource.NFC) }`; `class FakeHaptics : Haptics { val played: List<Pair<Feedback, Float>>; fun playedFeedback(): List<Feedback>; fun clear() }`; `TestGraph(server, clock, scanner: FakeTagScanner = FakeTagScanner(clock), haptics: FakeHaptics = FakeHaptics(), tokenStore, scheduler, forceNoIndex, launchBaseUrl)` with the `scanner` and `haptics` shortcuts.
  - Not produced here, on purpose: `@Composable expect fun CameraPreview(scanner: CodeScanner, modifier: Modifier)` and `MlKitCodeScanner` (task 12 declares the expect together with its actual — an `expect` without an `actual` does not compile), `ScanViewModel`'s collection of `TagScanner.tags` (task 7), `Settings › Haptics` (task 13).

- [ ] **Step 1: Worktree, SDK location, base check**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-05-scanner-seams -b app-05-scanner-seams origin/main
cd .claude/worktrees/app-05-scanner-seams
```

`app/local.properties` is gitignored (`01-gradle-skeleton.md` step 1), so every fresh worktree needs its own before Gradle can configure the Android plugin — `ANDROID_HOME` and `ANDROID_SDK_ROOT` are exported by no shell profile on this machine, and without one of the two AGP fails at configuration time with `SDK location not found`:

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
test -x "$ANDROID_HOME/platform-tools/adb" || { echo "no Android SDK at $ANDROID_HOME"; exit 1; }
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > app/local.properties
cat app/local.properties
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk`. Every `./gradlew` below assumes this file exists.

This task starts from tasks 1, 2 and 3 (defect 1 below), so check the base and probe the four things step 2 and step 9 branch on:

```bash
test -f app/shared/src/commonMain/kotlin/com/taldro/app/platform/Clock.kt && \
  test -f app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt && \
  test -f app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionParts.kt && \
  test -f app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScannedTag.kt && \
  echo "base ok: task 3 is on main" || { echo "STOP: merge task 3 first (Interfaces > Consumes)"; exit 1; }
grep -n 'fun deviceModel' app/shared/src/commonMain/kotlin/com/taldro/app/platform/DeviceModel.kt
grep -n 'ExperimentalTime' app/shared/build.gradle.kts || echo "no module-wide kotlin.time opt-in yet"
grep -n 'lifecycle.runtime.compose' app/shared/build.gradle.kts || echo "lifecycle-runtime-compose: not yet a commonMain dependency"
grep -n 'interface ScannerPart' app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionParts.kt
```

Expected: `base ok: task 3 is on main`; `expect fun deviceModel(): String` in `platform/DeviceModel.kt` — this task does **not** declare it and `platform/SystemSettings.kt` holds only the two `open*SystemSettings()` seams (defect 5); `ScannerPart` present with `suspend fun disarm()`. The two remaining `grep`s tell step 2 which of its "add if absent" lines apply; the first prints task 2's `optIn.add("kotlin.time.ExperimentalTime")`, which is already on `main`.

Boot the AVD now so step 15 does not wait for it. The emulator binary is at `$ANDROID_HOME/emulator/emulator` and is **not** on `PATH`, so address it through task 1's `lib.sh`, which resolves the SDK itself and boots with the flags the delivery design fixes:

```bash
bash -c '. app/e2e/lib.sh; OUT_DIR=app/e2e/out/task05-boot; ensure_sdk; ensure_avd; ensure_emulator'
```

Expected: `[e2e] booting taldro-e2e headless …` then `[e2e] emulator emulator-5554 booted after <n>s`, or `[e2e] emulator emulator-5554 already running`.

- [ ] **Step 2: Dependencies**

In `app/shared/build.gradle.kts`:

- `commonMain.dependencies { … }`: add `implementation(libs.lifecycle.runtime.compose)` unless the line is already there (task 3 adds it for the NavHost). It provides `androidx.lifecycle.compose.LocalLifecycleOwner` and `Lifecycle.currentStateFlow` for the arming composable.
- Inside the existing `androidMain.dependencies { … }` (task 2 created it for `ktor-client-okhttp`), add:

```kotlin
            // ComponentActivity for NfcTagScanner's activity provider (spec 7.1);
            // task 12 reuses it for the camera launchers.
            implementation(libs.androidx.activity.compose)
            // Dispatchers.Main: NfcTagScanner touches the NfcAdapter on the main thread.
            implementation(libs.kotlinx.coroutines.android)
```

`libs.kotlinx.coroutines.android` is a new alias for the version already pinned in the catalog (Global Constraints:
no task moves a version outside `app/gradle/libs.versions.toml`). Add it to `[libraries]` beside the two existing
coroutines entries:

```toml
kotlinx-coroutines-android = { module = "org.jetbrains.kotlinx:kotlinx-coroutines-android", version.ref = "coroutines" }
```

`activity-compose` happens to pull the same artifact in transitively today; the explicit line is what keeps
`Dispatchers.Main` from disappearing the day a transitive edge moves.

- `ScannedTag.at` is `kotlin.time.Instant`, the type task 3's `AppClock.now()` returns. Task 2 already opts the whole module in (`compilerOptions { optIn.add("kotlin.time.ExperimentalTime") }` inside `kotlin { … }`), so on `main` nothing is added here. Only if step 1's `grep` found no `ExperimentalTime` opt-in, add inside `kotlin { … }`, after `sourceSets { … }`:

```kotlin
    sourceSets.all {
        languageSettings.optIn("kotlin.time.ExperimentalTime")
    }
```

In `app/androidApp/build.gradle.kts`, inside `dependencies { … }`, after the three existing `androidTestImplementation` lines, add the one artifact the instrumented injector test names that this module does not declare — `androidx.test:core`, for `ActivityScenario` and `ApplicationProvider` (it arrives today only transitively, through `androidx.test.ext:junit`). The coroutines and `:shared` classes the test uses need no line: the tested variant's `implementation` dependencies are on the `androidTest` compile classpath, which is how task 1's `SmokeTest` already imports `com.taldro.app.ui.Tags`, and `libs.kotlinx.coroutines.core` is an `implementation` dependency of this module.

```kotlin
    androidTestImplementation(libs.androidx.test.core.ktx)
```

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:compileDebugKotlinAndroid :androidApp:compileDebugKotlin
```

Expected: `BUILD SUCCESSFUL` (nothing new compiles yet; the dependency graph resolves). No line in either `.kts` file exceeds 120 characters — `app/.editorconfig` sets `max_line_length = 120` and ktlint checks `.kts` too.

- [ ] **Step 3: Failing tests — the shared seams**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTagScanner.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.ScannerState
import com.taldro.app.scan.TagScanner
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Test TagScanner (plan "Test harness interface"): `emit` pushes a ScannedTag like a physical tap; `state` is settable.
 * Distinct from InjectedTagScanner, which is the debug build's source. `arm()` and `disarm()` leave `Unavailable` and
 * `Disabled` alone, as the hardware scanner does, so a delegate can stand in for an emulator without a radio.
 */
class FakeTagScanner(
    private val clock: FakeClock,
    initial: ScannerState = ScannerState.Armed,
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()
    override val state: MutableStateFlow<ScannerState> = MutableStateFlow(initial)

    var armCalls: Int = 0
        private set
    var disarmCalls: Int = 0
        private set

    fun emit(
        value: String,
        source: ScanSource = ScanSource.NFC,
    ) {
        flow.tryEmit(ScannedTag(value, source, clock.now()))
    }

    override suspend fun arm() {
        armCalls += 1
        if (state.value != ScannerState.Unavailable && state.value != ScannerState.Disabled) {
            state.value = ScannerState.Armed
        }
    }

    override suspend fun disarm() {
        disarmCalls += 1
        if (state.value != ScannerState.Unavailable && state.value != ScannerState.Disabled) {
            state.value = ScannerState.Disarmed
        }
    }
}
```

`FakeHaptics` is created in step 9, beside the `Haptics` interface it implements: every file under `commonTest` is in the one test compilation every `--tests` filter below runs through, so a fake that cannot resolve would fail step 6 as well.

Create `app/shared/src/commonTest/kotlin/com/taldro/app/scan/TagHygieneTest.kt` (spec 5.4: trim; reject empty; reject over 128; reject control characters. The API counts Unicode scalars and rejects `char::is_control` — `api/src/items/tags.rs::validate_tags` counts `tag.chars().count()` and calls `Validator::no_control`, which is `value.chars().any(char::is_control)` in `api/src/validate.rs`; Kotlin's common `Char.isISOControl()` is exactly that set, U+0000–U+001F and U+007F–U+009F):

```kotlin
package com.taldro.app.scan

import kotlin.test.Test
import kotlin.test.assertEquals

class TagHygieneTest {
    @Test
    fun trimsAndAccepts() {
        assertEquals(TagHygiene.Result.Accepted("e2e-item-a"), TagHygiene.check("  e2e-item-a \n"))
    }

    @Test
    fun qrPayloadsAreAcceptedVerbatimAfterTrim() {
        val payload = "TALDRO/e2e?run=20260911T140000Z#x y"
        assertEquals(TagHygiene.Result.Accepted(payload), TagHygiene.check(" $payload "))
    }

    @Test
    fun rejectsEmptyAndBlank() {
        assertEquals(TagHygiene.Result.Rejected(TagHygiene.EMPTY), TagHygiene.check(""))
        assertEquals(TagHygiene.Result.Rejected(TagHygiene.EMPTY), TagHygiene.check("   \t\n"))
    }

    @Test
    fun acceptsExactly128CharactersAndRejects129() {
        assertEquals(128, TagHygiene.MAX_LENGTH)
        val max = "a".repeat(128)
        assertEquals(TagHygiene.Result.Accepted(max), TagHygiene.check(max))
        assertEquals(TagHygiene.Result.Rejected("That code is too long to use as a tag"), TagHygiene.check(max + "a"))
    }

    @Test
    fun lengthCountsCodePointsNotUtf16Units() {
        val emoji = "\uD83D\uDE00" // U+1F600 as its surrogate pair: two UTF-16 units, one character to the API
        assertEquals(TagHygiene.Result.Accepted(emoji.repeat(128)), TagHygiene.check(emoji.repeat(128)))
        assertEquals(TagHygiene.Result.Rejected(TagHygiene.TOO_LONG), TagHygiene.check(emoji.repeat(129)))
    }

    @Test
    fun rejectsControlCharacters() {
        // TAB, NUL, DEL, ESC and NEL, written as escapes so the case list survives review and copying.
        listOf("a\tb", "a\u0000b", "a\u007Fb", "a\u001Bb", "a\u0085b").forEach { raw ->
            val why = "for ${raw.map { it.code }}"
            assertEquals(TagHygiene.Result.Rejected(TagHygiene.CONTROL), TagHygiene.check(raw), why)
        }
    }

    @Test
    fun innerSpacesArePartOfTheTag() {
        assertEquals(TagHygiene.Result.Accepted("box a 1"), TagHygiene.check("box a 1"))
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScannedTagTest.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.fake.FakeClock
import kotlin.test.Test
import kotlin.test.assertEquals

class ScannedTagTest {
    @Test
    fun uidHexIsLowerCaseTwoDigitsPerByte() {
        assertEquals("04a1b2c3", ScannedTag.uidHex(byteArrayOf(0x04, 0xA1.toByte(), 0xB2.toByte(), 0xC3.toByte())))
        assertEquals("00ff", ScannedTag.uidHex(byteArrayOf(0, -1)))
        assertEquals("", ScannedTag.uidHex(byteArrayOf()))
    }

    @Test
    fun nfcBuildsATagWithTheNfcSource() {
        val at = FakeClock().now()
        assertEquals(ScannedTag("04a1", ScanSource.NFC, at), ScannedTag.nfc(byteArrayOf(0x04, 0xA1.toByte()), at))
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/scan/InjectedTagScannerTest.kt`:

```kotlin
package com.taldro.app.scan

import app.cash.turbine.test
import com.taldro.app.fake.FakeClock
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class InjectedTagScannerTest {
    private val clock = FakeClock()

    @Test
    fun nfcValuesAreLowerCasedAndQrPayloadsVerbatim() =
        runTest {
            val injector = InjectedTagScanner(backgroundScope, clock)
            injector.tags.test {
                injector.inject("04A1B2C3")
                assertEquals(ScannedTag("04a1b2c3", ScanSource.NFC, clock.now()), awaitItem())
                injector.inject("TALDRO/e2e?run=X", ScanSource.QR)
                assertEquals(ScannedTag("TALDRO/e2e?run=X", ScanSource.QR, clock.now()), awaitItem())
                injector.inject("Typed Value", ScanSource.MANUAL)
                assertEquals(ScannedTag("Typed Value", ScanSource.MANUAL, clock.now()), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun delayPostponesTheEmissionAndStampsTheEmissionTime() =
        runTest {
            // Two contracts this pins down, both of them the implementation's (step 5): `inject` reads `clock.now()`
            // *after* the delay elapses, so a delayed injection carries the instant the pipeline sees it; and
            // `advanceTimeBy(149)` leaves a task scheduled at exactly 150 unrun, which is why the last tick is 1 ms.
            val injector = InjectedTagScanner(backgroundScope, clock)
            val received = mutableListOf<ScannedTag>()
            backgroundScope.launch { injector.tags.collect { received += it } }
            runCurrent()
            injector.inject("e2e-item-a", delay = 150.milliseconds)
            advanceTimeBy(149)
            runCurrent()
            assertTrue(received.isEmpty(), "nothing before the delay elapsed")
            clock.advance(150.milliseconds)
            advanceTimeBy(1)
            runCurrent()
            assertEquals(listOf(ScannedTag("e2e-item-a", ScanSource.NFC, clock.now())), received)
        }

    @Test
    fun armAndDisarmOnlyMoveTheState() =
        runTest {
            val injector = InjectedTagScanner(backgroundScope, clock)
            assertEquals(ScannerState.Disarmed, injector.state.value)
            injector.arm()
            assertEquals(ScannerState.Armed, injector.state.value)
            injector.disarm()
            assertEquals(ScannerState.Disarmed, injector.state.value)
        }

    @Test
    fun injectsWhetherOrNotArmed() =
        runTest {
            // The debug hook must work from an instrumented test before any screen has armed it (spec 9.2); what a scan
            // does is decided by ScanContext routing in the pipeline (task 7), which drops scans on inert screens.
            val injector = InjectedTagScanner(backgroundScope, clock)
            injector.tags.test {
                injector.inject("e2e-box-a")
                assertEquals("e2e-box-a", awaitItem().value)
                cancelAndIgnoreRemainingEvents()
            }
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/scan/CompositeTagScannerTest.kt`:

```kotlin
package com.taldro.app.scan

import app.cash.turbine.test
import com.taldro.app.fake.FakeClock
import com.taldro.app.fake.FakeTagScanner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class CompositeTagScannerTest {
    private val clock = FakeClock()

    @Test
    fun armedWhenOnlyTheInjectorIsArmed() =
        runTest {
            // The emulator: no NFC radio (spec 9.2), the injector present.
            val nfc = FakeTagScanner(clock, initial = ScannerState.Unavailable)
            val injector = InjectedTagScanner(backgroundScope, clock)
            val composite = CompositeTagScanner(listOf(nfc, injector), backgroundScope)
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)

            composite.arm()
            runCurrent()
            assertEquals(ScannerState.Armed, composite.state.value)
            assertEquals(ScannerState.Unavailable, nfc.state.value)
            assertEquals(1, nfc.armCalls)

            composite.disarm()
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)
            assertEquals(1, nfc.disarmCalls)
        }

    @Test
    fun stateMergesByPriority() {
        val cases =
            listOf(
                emptyList<ScannerState>() to ScannerState.Unavailable,
                listOf(ScannerState.Unavailable, ScannerState.Unavailable) to ScannerState.Unavailable,
                listOf(ScannerState.Unavailable, ScannerState.Disarmed) to ScannerState.Disarmed,
                listOf(ScannerState.Disabled, ScannerState.Disarmed) to ScannerState.Disabled,
                listOf(ScannerState.Disabled, ScannerState.Armed) to ScannerState.Armed,
                listOf(ScannerState.RequiresGesture, ScannerState.Disarmed) to ScannerState.RequiresGesture,
                listOf(ScannerState.Reading, ScannerState.RequiresGesture) to ScannerState.Reading,
                listOf(ScannerState.Armed, ScannerState.Reading) to ScannerState.Armed,
            )
        cases.forEach { (states, expected) ->
            assertEquals(expected, CompositeTagScanner.mergeStates(states), "merge of $states")
        }
    }

    @Test
    fun stateFollowsEveryDelegate() =
        runTest {
            val a = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val b = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val composite = CompositeTagScanner(listOf(a, b), backgroundScope)
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)
            a.state.value = ScannerState.Disabled
            runCurrent()
            assertEquals(ScannerState.Disabled, composite.state.value)
            b.state.value = ScannerState.Armed
            runCurrent()
            assertEquals(ScannerState.Armed, composite.state.value)
            b.state.value = ScannerState.Disarmed
            runCurrent()
            assertEquals(ScannerState.Disabled, composite.state.value)
            a.state.value = ScannerState.Unavailable
            runCurrent()
            assertEquals(ScannerState.Disarmed, composite.state.value)
        }

    @Test
    fun tagsFromEveryDelegateAreMerged() =
        runTest {
            val nfc = FakeTagScanner(clock)
            val injector = InjectedTagScanner(backgroundScope, clock)
            val composite = CompositeTagScanner(listOf(nfc, injector), backgroundScope)
            composite.tags.test {
                runCurrent()
                nfc.emit("04a1b2")
                assertEquals(ScannedTag("04a1b2", ScanSource.NFC, clock.now()), awaitItem())
                injector.inject("TALDRO/e2e?run=1", ScanSource.QR)
                assertEquals(ScannedTag("TALDRO/e2e?run=1", ScanSource.QR, clock.now()), awaitItem())
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun armAndDisarmReachEveryDelegateInOrder() =
        runTest {
            val a = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val b = FakeTagScanner(clock, initial = ScannerState.Disarmed)
            val composite = CompositeTagScanner(listOf(a, b), backgroundScope)
            composite.arm()
            assertEquals(1 to 1, a.armCalls to b.armCalls)
            assertEquals(ScannerState.Armed to ScannerState.Armed, a.state.value to b.state.value)
            composite.disarm()
            assertEquals(1 to 1, a.disarmCalls to b.disarmCalls)
            assertEquals(ScannerState.Disarmed to ScannerState.Disarmed, a.state.value to b.state.value)
        }
}
```

- [ ] **Step 4: Run to verify failure**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.*' 2>&1 | grep -E '^e: |BUILD' | head -20
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … FakeTagScanner.kt:… Unresolved reference 'ScannerState'`, `… 'TagScanner'`, `… TagHygieneTest.kt:… Unresolved reference 'TagHygiene'`, `… InjectedTagScannerTest.kt:… Unresolved reference 'InjectedTagScanner'`, `… CompositeTagScannerTest.kt:… Unresolved reference 'CompositeTagScanner'`, and `… ScannedTagTest.kt:… Unresolved reference 'uidHex'`. `ScannedTag` and `ScanSource` themselves resolve — task 3 created both (defect 2), and this task only adds `ScannedTag`'s companion.

- [ ] **Step 5: The shared scan seams**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScannerState.kt`:

```kotlin
package com.taldro.app.scan

/**
 * What the hardware is doing (spec 7.1). `Armed` is ambient reading (Android reader mode); `RequiresGesture` and
 * `Reading` are the session-modal shape iOS needs (7.5) and no Android implementation ever reports them.
 */
sealed interface ScannerState {
    data object Unavailable : ScannerState

    data object Disabled : ScannerState

    data object Disarmed : ScannerState

    data object Armed : ScannerState

    data object RequiresGesture : ScannerState

    data object Reading : ScannerState
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/TagScanner.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.auth.ScannerPart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * A source of scanned tags (spec 7.1). `tags` is a hot SharedFlow(replay = 0, extraBufferCapacity = 8,
 * onBufferOverflow = DROP_OLDEST) in every implementation: a scanner that nobody collects drops tags rather than
 * suspending the radio callback.
 *
 * The supertype is how `SessionParts.scanner` (task 3) stays typed as `ScannerPart?` while `AppGraph` hands it
 * the real scanner — the same shape task 7 uses for `ScanPipeline : PipelinePart`. `Session.signOut` therefore
 * disarms the hardware without `auth` knowing what a `TagScanner` is.
 */
interface TagScanner : ScannerPart {
    val tags: Flow<ScannedTag>
    val state: StateFlow<ScannerState>

    /** Idempotent (7.1): arming an armed scanner is a no-op, and arming one that is Unavailable or Disabled cannot. */
    suspend fun arm()

    override suspend fun disarm()
}
```

Replace `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScannedTag.kt` (task 3's file, KDoc and `data class` unchanged, companion added):

```kotlin
package com.taldro.app.scan

import kotlin.time.Instant

/** One scan (spec 5.2): NFC UIDs arrive as lower-case hex, QR payloads verbatim. */
data class ScannedTag(
    val value: String,
    val source: ScanSource,
    val at: Instant,
) {
    companion object {
        private const val HEX = "0123456789abcdef"

        /** The NFC read path (7.1): a UID becomes its lower-case hex string, which is what the API stores (API 9). */
        fun nfc(
            uid: ByteArray,
            at: Instant,
        ): ScannedTag = ScannedTag(uidHex(uid), ScanSource.NFC, at)

        /**
         * Two lower-case hex digits per byte, no separator. Hand-rolled rather than `ByteArray.toHexString()`, whose
         * `HexFormat` API is still experimental in the common stdlib.
         */
        fun uidHex(uid: ByteArray): String =
            buildString(uid.size * 2) {
                uid.forEach { byte ->
                    val v = byte.toInt() and 0xFF
                    append(HEX[v shr 4])
                    append(HEX[v and 0x0F])
                }
            }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/CodeScannerState.kt`:

```kotlin
package com.taldro.app.scan

/** Camera and permission state for the QR seam (spec 7.2). Task 12 ships the Android implementation. */
sealed interface CodeScannerState {
    data object NoCamera : CodeScannerState

    data object PermissionRequired : CodeScannerState

    /** Denied permanently; the UI offers `openAppSystemSettings()`. */
    data object PermissionDenied : CodeScannerState

    data object Ready : CodeScannerState

    data object Active : CodeScannerState
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/CodeScanner.kt`:

```kotlin
package com.taldro.app.scan

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * The QR seam (spec 7.2). Only the interface lands in this task: `CameraPreview` and `MlKitCodeScanner` are task 12's,
 * and an `expect` composable without its `actual` would not compile here.
 */
interface CodeScanner {
    /** Cold: collecting binds the camera and analysis; cancelling releases both. At most one emission per payload
     *  per 1500 ms. */
    val codes: Flow<ScannedTag>
    val state: StateFlow<CodeScannerState>
    val torchAvailable: StateFlow<Boolean>

    suspend fun requestPermission(): Boolean

    fun setTorch(on: Boolean)
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/TagHygiene.kt`:

```kotlin
package com.taldro.app.scan

/**
 * Tag hygiene (spec 5.4), run by `ScanPipeline.submit` (task 7) before any event or Tape row exists: a rejected code
 * plays REFUSED, shows `message` on the status line and produces nothing else.
 *
 * The rules mirror the API's `validate_tags` (API section 9): trim, 1 to 128 characters counted as Unicode scalars,
 * no control characters. `Char.isISOControl()` is exactly Rust's `char::is_control` — U+0000…U+001F and U+007F…U+009F.
 * One deliberate divergence: Rust's `str::trim` treats U+0085 as whitespace and Kotlin's does not, so a tag that is
 * nothing but U+0085 is EMPTY to the API and CONTROL to this check. Both reject it; only the message differs.
 */
object TagHygiene {
    const val MAX_LENGTH = 128

    /** Spec 5.4 fixes only the too-long copy; the other two are this plan's (see "Plan defects found" 9). */
    const val EMPTY = "That code was empty"
    const val TOO_LONG = "That code is too long to use as a tag"
    const val CONTROL = "That code has characters a tag cannot hold"

    sealed interface Result {
        data class Accepted(val value: String) : Result

        data class Rejected(val message: String) : Result
    }

    fun check(raw: String): Result {
        val value = raw.trim()
        return when {
            value.isEmpty() -> Result.Rejected(EMPTY)
            value.codePointLength() > MAX_LENGTH -> Result.Rejected(TOO_LONG)
            value.any { it.isISOControl() } -> Result.Rejected(CONTROL)
            else -> Result.Accepted(value)
        }
    }

    /** Unicode scalars, not UTF-16 units: an emoji is one character to the API and must be one here. */
    private fun String.codePointLength(): Int {
        var count = 0
        var i = 0
        while (i < length) {
            val high = this[i].isHighSurrogate() && i + 1 < length && this[i + 1].isLowSurrogate()
            i += if (high) 2 else 1
            count += 1
        }
        return count
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/InjectedTagScanner.kt`:

```kotlin
package com.taldro.app.scan

import com.taldro.app.platform.AppClock
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The debug build's and the instrumented tests' scan source (spec 9.2). `inject` is fire-and-forget: it launches on
 * `scope`, waits out `delay`, then stamps `clock.now()` — the *emission* time, not the call time, so a delayed
 * injection carries the instant the pipeline sees it and a flow can assert the 150 ms skeleton.
 *
 * Emission does not depend on `state`: the hook must answer before any screen has armed it. What a scan then *does* is
 * `ScanContext` routing in the pipeline (task 7), which drops scans on inert screens.
 */
class InjectedTagScanner(
    private val scope: CoroutineScope,
    private val clock: AppClock,
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()

    private val mutableState = MutableStateFlow<ScannerState>(ScannerState.Disarmed)
    override val state: StateFlow<ScannerState> = mutableState.asStateFlow()

    /** NFC values are lower-cased as `NfcTagScanner` would; QR and MANUAL payloads go verbatim (9.2). */
    fun inject(
        value: String,
        source: ScanSource = ScanSource.NFC,
        delay: Duration = Duration.ZERO,
    ) {
        val payload = if (source == ScanSource.NFC) value.lowercase() else value
        scope.launch {
            if (delay > Duration.ZERO) {
                // Fully qualified: the parameter shadows the name in this scope.
                kotlinx.coroutines.delay(delay)
            }
            flow.emit(ScannedTag(payload, source, clock.now()))
        }
    }

    override suspend fun arm() {
        mutableState.value = ScannerState.Armed
    }

    override suspend fun disarm() {
        mutableState.value = ScannerState.Disarmed
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/CompositeTagScanner.kt`:

```kotlin
package com.taldro.app.scan

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Merges delegates (spec 7.1, 9.2). `tags` republishes every delegate's emissions through this class's own hot
 * SharedFlow, so the composite honours the 7.1 buffering contract rather than exposing a bare `merge()`.
 *
 * `arm()` and `disarm()` reach every delegate in list order and never skip one: the emulator's `NfcTagScanner` stays
 * `Unavailable` while the injector goes `Armed`, which is what makes the composite report `Armed` there.
 */
class CompositeTagScanner(
    private val delegates: List<TagScanner>,
    scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()

    override val state: StateFlow<ScannerState> =
        combine(delegates.map { it.state }) { states -> mergeStates(states.toList()) }
            .stateIn(
                scope = scope,
                started = SharingStarted.Eagerly,
                initialValue = mergeStates(delegates.map { it.state.value }),
            )

    init {
        scope.launch {
            delegates.map { it.tags }.merge().collect { flow.emit(it) }
        }
    }

    override suspend fun arm() {
        delegates.forEach { it.arm() }
    }

    override suspend fun disarm() {
        delegates.forEach { it.disarm() }
    }

    companion object {
        /**
         * Highest present state wins, in this order: Armed > Reading > RequiresGesture > Disabled > Disarmed >
         * Unavailable. "Armed if any delegate is armed" is the rule spec 7.1 fixes; the rest follows from what the UI
         * has to tell the user — a working scanner beats a live session, a live session beats "tap to scan", and a
         * switched-off radio is worth reporting over a merely disarmed one. No delegates at all is Unavailable.
         */
        fun mergeStates(states: List<ScannerState>): ScannerState =
            PRIORITY.firstOrNull { it in states } ?: ScannerState.Unavailable

        private val PRIORITY =
            listOf(
                ScannerState.Armed,
                ScannerState.Reading,
                ScannerState.RequiresGesture,
                ScannerState.Disabled,
                ScannerState.Disarmed,
                ScannerState.Unavailable,
            )
    }
}
```

- [ ] **Step 6: Run the shared scan tests until green**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.*'
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.scan.*.xml
```

Expected: `BUILD SUCCESSFUL`; `TagHygieneTest` 7 tests, `ScannedTagTest` 2, `InjectedTagScannerTest` 4, `CompositeTagScannerTest` 5, `failures="0"` on each. The filter narrows what runs, not what compiles: the whole test compilation builds here, which is why `FakeHaptics` waits for step 9.

- [ ] **Step 7: Failing test — `AndroidHaptics`**

Create `app/shared/src/androidUnitTest/kotlin/com/taldro/app/platform/AndroidHapticsTest.kt` (Robolectric per spec 12.2; `@Config(sdk = [35])` matches task 3's `TokenStoreTest` so both Robolectric classes run on one emulated SDK):

```kotlin
package com.taldro.app.platform

import android.content.Context
import android.os.VibrationEffect
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The haptic table of spec 3.4, asserted on the pure mapping rather than on a shadow's internals, plus the two things
 * only a real Context can show: that `enabled = false` reaches the vibrator with nothing, and that API 28 (minSdk)
 * resolves a vibrator at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidHapticsTest {
    private class RecordingVibrator(
        override val hasVibrator: Boolean = true,
        private val primitives: Boolean = true,
    ) : VibratorSeam {
        val effects = mutableListOf<VibrationEffect>()

        override fun supportsPrimitives(vararg ids: Int): Boolean = primitives

        override fun play(effect: VibrationEffect) {
            effects += effect
        }
    }

    @Test
    fun primitiveTableOfSection34() {
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 0))),
            patternFor(Feedback.RESOLVED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.4f, 0))),
            patternFor(Feedback.ADDED, 0f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.9f, 0))),
            patternFor(Feedback.ADDED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(
                listOf(
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 1f, 0),
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 60),
                ),
            ),
            patternFor(Feedback.CORRECTED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(
                listOf(
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 0),
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 80),
                ),
            ),
            patternFor(Feedback.REFUSED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.3f, 0))),
            patternFor(Feedback.NEUTRAL, 1f, primitives = true),
        )
        assertEquals(HapticPattern.OneShot(120, 200), patternFor(Feedback.ERROR, 1f, primitives = true))
    }

    @Test
    fun fallbackTableOfSection34() {
        assertEquals(HapticPattern.OneShot(20, 180), patternFor(Feedback.RESOLVED, 1f, primitives = false))
        assertEquals(HapticPattern.OneShot(12, 120), patternFor(Feedback.ADDED, 1f, primitives = false))
        assertEquals(
            HapticPattern.Waveform(listOf(0L, 10L, 60L, 20L), -1),
            patternFor(Feedback.CORRECTED, 1f, primitives = false),
        )
        assertEquals(
            HapticPattern.Waveform(listOf(0L, 25L, 80L, 25L), -1),
            patternFor(Feedback.REFUSED, 1f, primitives = false),
        )
        assertEquals(HapticPattern.OneShot(10, 80), patternFor(Feedback.NEUTRAL, 1f, primitives = false))
        assertEquals(HapticPattern.OneShot(120, 200), patternFor(Feedback.ERROR, 1f, primitives = false))
    }

    @Test
    fun addedRisesWithTheSessionCountAndIsClamped() {
        assertEquals(0.4f, addedScale(-1f), 0.001f)
        assertEquals(0.65f, addedScale(0.5f), 0.001f)
        assertEquals(0.9f, addedScale(2f), 0.001f)
    }

    @Test
    fun disabledPlaysNothingAndEnabledPlaysOnce() {
        val seam = RecordingVibrator()
        val haptics = AndroidHaptics(seam)
        haptics.enabled = false
        haptics.play(Feedback.RESOLVED)
        assertTrue(seam.effects.isEmpty())
        haptics.enabled = true
        haptics.play(Feedback.ERROR)
        assertEquals(1, seam.effects.size)
    }

    @Test
    fun aDeviceWithoutAVibratorIsSilent() {
        val seam = RecordingVibrator(hasVibrator = false)
        AndroidHaptics(seam).play(Feedback.RESOLVED)
        assertTrue(seam.effects.isEmpty())
    }

    @Test
    @Config(sdk = [28])
    fun minSdkResolvesAVibratorAndPlays() {
        // The type argument is required: the test also sees the internal VibratorSeam constructor, so without it
        // Kotlin cannot pick T for getApplicationContext<T : Context>() between the two overloads.
        val haptics = AndroidHaptics(ApplicationProvider.getApplicationContext<Context>())
        haptics.play(Feedback.ERROR)
        haptics.play(Feedback.CORRECTED)
    }
}
```

- [ ] **Step 8: Run to verify failure**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.platform.*' 2>&1 | grep -E '^e: |BUILD' | head -20
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `Unresolved reference 'VibratorSeam'`, `'HapticPattern'`, `'HapticStep'`, `'patternFor'`, `'addedScale'`, `'AndroidHaptics'` and `'Feedback'`.

- [ ] **Step 9: Haptics, system settings, keep-screen-on — common, Android, iOS stubs**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/Haptics.kt`:

```kotlin
package com.taldro.app.platform

/** The only haptic vocabulary the UI has (spec 3.4). Every one of these has a visible twin. */
enum class Feedback { RESOLVED, ADDED, CORRECTED, REFUSED, NEUTRAL, ERROR }

interface Haptics {
    /** `Settings › Haptics` (task 13) writes this; a disabled Haptics plays nothing and never makes a sound. */
    var enabled: Boolean

    /** `intensity` scales ADDED with the Stow session count (3.4); every other feedback ignores it. */
    fun play(
        feedback: Feedback,
        intensity: Float = 1f,
    )
}

expect fun haptics(): Haptics
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeHaptics.kt`, now that the interface it implements exists:

```kotlin
package com.taldro.app.fake

import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics

/** Records every play() in order, whether or not enabled, so pipeline tests (task 7) assert the haptic table. */
class FakeHaptics : Haptics {
    override var enabled: Boolean = true

    private val calls = mutableListOf<Pair<Feedback, Float>>()
    val played: List<Pair<Feedback, Float>> get() = calls.toList()

    fun playedFeedback(): List<Feedback> = calls.map { it.first }

    fun clear() = calls.clear()

    override fun play(
        feedback: Feedback,
        intensity: Float,
    ) {
        calls += feedback to intensity
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/SystemSettings.kt`:

```kotlin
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
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/KeepScreenOn.kt`:

```kotlin
package com.taldro.app.platform

import androidx.compose.runtime.Composable

/** Holds the screen awake while composed (spec 3.3, 7.4); `Scan` uses it. Idempotent and self-clearing. */
@Composable
expect fun KeepScreenOn(enabled: Boolean)
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/Haptics.android.kt`:

```kotlin
package com.taldro.app.platform

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** One step of a primitive composition: the primitive id, its scale and the delay in ms before it. */
internal data class HapticStep(
    val primitive: Int,
    val scale: Float,
    val delayMs: Int,
)

/** What section 3.4 asks the vibrator for, as data, so the table is testable without a shadow. */
internal sealed interface HapticPattern {
    data class Primitives(val steps: List<HapticStep>) : HapticPattern

    data class OneShot(val millis: Long, val amplitude: Int) : HapticPattern

    data class Waveform(val timings: List<Long>, val repeat: Int) : HapticPattern
}

/** The vibrator, behind a seam: `AndroidHaptics` is then testable over a recorder. */
internal interface VibratorSeam {
    val hasVibrator: Boolean

    fun supportsPrimitives(vararg ids: Int): Boolean

    fun play(effect: VibrationEffect)
}

/** ADDED rises with the session count: 0.4 at the first row, 0.9 from the eleventh (3.4). */
internal fun addedScale(intensity: Float): Float = 0.4f + 0.5f * intensity.coerceIn(0f, 1f)

/** The whole of spec 3.4. `primitives` is `areAllPrimitivesSupported` on API 30+, false below. */
internal fun patternFor(
    feedback: Feedback,
    intensity: Float,
    primitives: Boolean,
): HapticPattern =
    when (feedback) {
        // Same on every API level (3.4).
        Feedback.ERROR -> HapticPattern.OneShot(120, 200)
        Feedback.RESOLVED ->
            if (primitives) {
                HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 0)))
            } else {
                HapticPattern.OneShot(20, 180)
            }
        Feedback.ADDED ->
            if (primitives) {
                val step = HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, addedScale(intensity), 0)
                HapticPattern.Primitives(listOf(step))
            } else {
                HapticPattern.OneShot(12, 120)
            }
        Feedback.CORRECTED ->
            if (primitives) {
                HapticPattern.Primitives(
                    listOf(
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 1f, 0),
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 60),
                    ),
                )
            } else {
                HapticPattern.Waveform(listOf(0L, 10L, 60L, 20L), -1)
            }
        Feedback.REFUSED ->
            if (primitives) {
                HapticPattern.Primitives(
                    listOf(
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 0),
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 80),
                    ),
                )
            } else {
                HapticPattern.Waveform(listOf(0L, 25L, 80L, 25L), -1)
            }
        Feedback.NEUTRAL ->
            if (primitives) {
                HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.3f, 0)))
            } else {
                HapticPattern.OneShot(10, 80)
            }
    }

/**
 * Spec 7.3: `VibratorManager.defaultVibrator` on API 31+, `Vibrator` on 28–30; composition primitives when
 * `areAllPrimitivesSupported` says so (API 30+) and the 3.4 fallbacks otherwise.
 */
class AndroidHaptics internal constructor(
    private val vibrator: VibratorSeam,
) : Haptics {
    constructor(context: Context) : this(systemVibrator(context))

    override var enabled: Boolean = true

    override fun play(
        feedback: Feedback,
        intensity: Float,
    ) {
        if (!enabled || !vibrator.hasVibrator) return
        when (val pattern = patternFor(feedback, intensity, supportsPrimitives(feedback))) {
            is HapticPattern.OneShot ->
                vibrator.play(VibrationEffect.createOneShot(pattern.millis, pattern.amplitude))
            is HapticPattern.Waveform ->
                vibrator.play(VibrationEffect.createWaveform(pattern.timings.toLongArray(), pattern.repeat))
            is HapticPattern.Primitives -> {
                val composition = VibrationEffect.startComposition()
                pattern.steps.forEach { composition.addPrimitive(it.primitive, it.scale, it.delayMs) }
                vibrator.play(composition.compose())
            }
        }
    }

    /** The ids go to the seam as varargs, not as a spread array: detekt's SpreadOperator is active on main code. */
    private fun supportsPrimitives(feedback: Feedback): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return when (feedback) {
            Feedback.RESOLVED -> vibrator.supportsPrimitives(VibrationEffect.Composition.PRIMITIVE_CLICK)
            Feedback.ADDED, Feedback.NEUTRAL -> vibrator.supportsPrimitives(VibrationEffect.Composition.PRIMITIVE_TICK)
            Feedback.CORRECTED ->
                vibrator.supportsPrimitives(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    VibrationEffect.Composition.PRIMITIVE_CLICK,
                )
            Feedback.REFUSED -> vibrator.supportsPrimitives(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
            Feedback.ERROR -> false
        }
    }
}

private fun systemVibrator(context: Context): VibratorSeam {
    val vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    return object : VibratorSeam {
        override val hasVibrator: Boolean = vibrator?.hasVibrator() == true

        override fun supportsPrimitives(vararg ids: Int): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator?.areAllPrimitivesSupported(*ids) == true

        override fun play(effect: VibrationEffect) {
            vibrator?.vibrate(effect)
        }
    }
}

/** The Context comes from PlatformContext, which TaldroApplication fills before any graph exists (spec 7.4). */
actual fun haptics(): Haptics = AndroidHaptics(PlatformContext.context)
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/SystemSettings.android.kt`:

```kotlin
package com.taldro.app.platform

import android.content.Intent
import android.net.Uri
import android.provider.Settings

actual fun openNfcSystemSettings() {
    start(Intent(Settings.ACTION_NFC_SETTINGS))
}

actual fun openAppSystemSettings() {
    val context = PlatformContext.context
    start(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ),
    )
}

/** Started from a non-Activity Context, so NEW_TASK is required. */
private fun start(intent: Intent) {
    PlatformContext.context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/KeepScreenOn.android.kt`:

```kotlin
package com.taldro.app.platform

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun KeepScreenOn(enabled: Boolean) {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(activity, enabled) {
        val window = activity?.window
        if (enabled) window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
}

private fun Context.findActivity(): Activity? {
    var context = this
    while (context is ContextWrapper) {
        if (context is Activity) return context
        context = context.baseContext
    }
    return null
}
```

Create the three iOS stubs. They exist only so the `expect` declarations have an `actual` in every declared target
(`iosArm64`, `iosSimulatorArm64` from task 1); spec 7.5 replaces all three when the port happens.

`app/shared/src/iosMain/kotlin/com/taldro/app/platform/Haptics.ios.kt`:

```kotlin
package com.taldro.app.platform

/** Stub until 7.5's IosHaptics over UIImpactFeedbackGenerator / UINotificationFeedbackGenerator. */
private object NoHaptics : Haptics {
    override var enabled: Boolean = false

    override fun play(
        feedback: Feedback,
        intensity: Float,
    ) = Unit
}

actual fun haptics(): Haptics = NoHaptics
```

`app/shared/src/iosMain/kotlin/com/taldro/app/platform/SystemSettings.ios.kt`:

```kotlin
package com.taldro.app.platform

/** Stub: 7.5 opens UIApplicationOpenSettingsURLString; iOS has no NFC settings page at all. */
actual fun openNfcSystemSettings() = Unit

actual fun openAppSystemSettings() = Unit
```

`app/shared/src/iosMain/kotlin/com/taldro/app/platform/KeepScreenOn.ios.kt`:

```kotlin
package com.taldro.app.platform

import androidx.compose.runtime.Composable

/** Stub: 7.5 drives UIApplication.idleTimerDisabled. */
@Composable
actual fun KeepScreenOn(enabled: Boolean) = Unit
```

- [ ] **Step 10: Run the platform tests until green**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.platform.*' --tests 'com.taldro.app.scan.*'
grep -ho 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.platform.AndroidHapticsTest.xml
```

Expected: `BUILD SUCCESSFUL`; `AndroidHapticsTest` `tests="6" skipped="0" failures="0"`, every `scan` class still green.

- [ ] **Step 11: `NfcTagScanner`**

Create `app/shared/src/androidMain/kotlin/com/taldro/app/scan/NfcTagScanner.kt`:

```kotlin
package com.taldro.app.scan

import android.nfc.NfcAdapter
import androidx.activity.ComponentActivity
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.PlatformContext
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/**
 * Ambient NFC reading (spec 7.1). Reader mode is bound to whichever Activity is in the foreground, which
 * `TaldroApplication` tracks and hands over as `activityProvider`; with no foreground Activity there is nothing to
 * arm and the state only records the radio.
 *
 * Reading a UID needs no `connect()`, so there is no mid-read failure to report and no `Reading` state on Android.
 * `clock` is this task's addition to the spec's one-parameter constructor (defect 10): the emission timestamp has to
 * come from the same seam the rest of the app reads, so a test can build one over `FakeClock`.
 */
class NfcTagScanner(
    private val activityProvider: () -> ComponentActivity?,
    private val clock: AppClock = SystemClock,
) : TagScanner {
    private val flow =
        MutableSharedFlow<ScannedTag>(
            replay = 0,
            extraBufferCapacity = 8,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    override val tags: SharedFlow<ScannedTag> = flow.asSharedFlow()

    private val mutableState = MutableStateFlow(readState(armed = false))
    override val state: StateFlow<ScannerState> = mutableState.asStateFlow()

    @Volatile
    private var armed = false

    private val callback =
        NfcAdapter.ReaderCallback { tag ->
            val uid = tag.id ?: ByteArray(0)
            flow.tryEmit(ScannedTag.nfc(uid, clock.now()))
        }

    override suspend fun arm() {
        armed = true
        withContext(Dispatchers.Main.immediate) {
            bindReaderMode()
            mutableState.value = readState(armed)
        }
    }

    override suspend fun disarm() {
        armed = false
        withContext(Dispatchers.Main.immediate) {
            val activity = activityProvider()
            if (activity != null) adapter()?.disableReaderMode(activity)
            mutableState.value = readState(armed)
        }
    }

    /** Called by MainActivity on ACTION_ADAPTER_STATE_CHANGED and on resume (7.1). */
    fun onAdapterStateChanged() {
        if (armed) bindReaderMode()
        mutableState.value = readState(armed)
    }

    /** Binds reader mode to the foreground Activity, when there is one and the radio is on. */
    private fun bindReaderMode() {
        val activity = activityProvider()
        val adapter = adapter()
        if (activity != null && adapter != null && adapter.isEnabled) {
            adapter.enableReaderMode(activity, callback, FLAGS, null)
        }
    }

    private fun adapter(): NfcAdapter? = NfcAdapter.getDefaultAdapter(PlatformContext.context)

    private fun readState(armed: Boolean): ScannerState {
        val adapter = adapter() ?: return ScannerState.Unavailable
        return when {
            !adapter.isEnabled -> ScannerState.Disabled
            armed -> ScannerState.Armed
            else -> ScannerState.Disarmed
        }
    }

    private companion object {
        const val FLAGS =
            NfcAdapter.FLAG_READER_NFC_A or
                NfcAdapter.FLAG_READER_NFC_B or
                NfcAdapter.FLAG_READER_NFC_F or
                NfcAdapter.FLAG_READER_NFC_V or
                NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK or
                NfcAdapter.FLAG_READER_NO_PLATFORM_SOUNDS
    }
}
```

There is no unit test for this class: it is the one seam that needs a radio. `CompositeTagScannerTest` covers the
composite it sits in through `FakeTagScanner(initial = Unavailable)`, which is exactly what the emulator reports, and
every PR that touches it says the physical read path is untested (Global Constraints).

- [ ] **Step 12: App-scoped arming**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/ArmScannerWhileResumed.kt`:

```kotlin
package com.taldro.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.taldro.app.scan.TagScanner
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Arming is app-scoped (spec 7.1): ON_RESUME arms, ON_PAUSE disarms, and the hardware stays armed on Scan, Item,
 * Browse and the inert screens alike — it is the pipeline's ScanContext routing (task 7) that decides what a scan
 * does, never the hardware.
 *
 * Leaving the `Main` graph is sign-out, and `Session.signOut` already disarms through `SessionParts.scanner` (task 3),
 * so this composable owns only the resume/pause half; the `finally` covers the ordinary case of the effect leaving the
 * composition. Both calls are idempotent.
 */
@Composable
fun ArmScannerWhileResumed(scanner: TagScanner) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(scanner, lifecycle) {
        try {
            lifecycle.currentStateFlow.collect { state ->
                if (state.isAtLeast(Lifecycle.State.RESUMED)) scanner.arm() else scanner.disarm()
            }
        } finally {
            withContext(NonCancellable) { scanner.disarm() }
        }
    }
}
```

Modify `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt`: task 3 wrote the `Main` branch of its graph
switch as the single expression `else -> MainNavHost(graph)`. Turn it into a block that arms above the NavHost:

```kotlin
            else -> {
                ArmScannerWhileResumed(graph.scanner)
                MainNavHost(graph)
            }
```

The import `com.taldro.app.ui.ArmScannerWhileResumed` is not needed (same package). Nothing else in `TaldroApp`
changes: the `!booted` and `SignIn` branches deliberately do not arm, so a signed-out app never reads a tag.

- [ ] **Step 13: `AppGraph`, `SessionParts`, `TestGraph`**

Modify `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`. The constructor keeps the order the README's
`di` section fixes and this task inserts three parameters after `tokenStore`; everything else in task 3's header stays
as written. `tokenStore` and `launchBaseUrl` remain `private val`, because `boot()` reads both after construction, and
the trailing `launchBaseUrl` is the `base_url` launch extra of spec 9.3 (defect 6). Task 3's KDoc stays above the class,
which carries exactly one `@Suppress("LongParameterList")` — keep task 3's if its header already has it:

```kotlin
@Suppress("LongParameterList") // The graph is a constructor-wiring class by design (Global Constraints, "Graph shape").
class AppGraph(
    engine: HttpClientEngine,
    private val tokenStore: TokenStore,
    val scanner: TagScanner,
    val codeScanner: CodeScanner?,
    val haptics: Haptics,
    val clock: AppClock,
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
    private val launchBaseUrl: String? = null,
) {
```

Add the imports `com.taldro.app.platform.Haptics`, `com.taldro.app.scan.CodeScanner` and
`com.taldro.app.scan.TagScanner`. If task 4 is already on `main`, its `stateDispatcher` parameter follows
`launchBaseUrl` unchanged: only the three `scanner`, `codeScanner` and `haptics` lines are inserted.

In the `Session` construction, fill the scanner part:

```kotlin
            parts =
                SessionParts(
                    scanner = scanner,
                ),
```

(keeping whichever other named arguments are already there — task 4, when it is on `main`, passes
`listCache = listCache`). `codeScanner` is `null` until task 12 builds `MlKitCodeScanner`; nothing in this task
reads it.

Modify `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt` — insert the two fakes in the README's
order (after `clock`) and pass them, and change nothing else in task 3's header. Every existing call site uses named
arguments, so no task-3 test changes. **`forceNoIndex` keeps task 3's `true` default**: from task 6 on, every
inventory selection rebuilds the tag index with a real listing that a test which is not about the index neither cans
nor wants, and the index's own tests pass `false`. The two fakes take the constructor from six parameters to eight,
over detekt's `constructorThreshold` of 7 (reported at 7 and above; `app/config/detekt/detekt.yml` does not change it,
and detekt reads `src/commonTest` too), so the class carries the same suppression task 2 put on
`FakeTaldroServer.fail` in this package. Task 3's KDoc, which records that default, stays above it:

```kotlin
@Suppress("LongParameterList") // The harness mirrors AppGraph's constructor; every call site names its arguments.
class TestGraph(
    val server: FakeTaldroServer = FakeTaldroServer(),
    val clock: FakeClock = server.clock,
    val scanner: FakeTagScanner = FakeTagScanner(clock),
    val haptics: FakeHaptics = FakeHaptics(),
    val tokenStore: FakeTokenStore = FakeTokenStore(),
    val scheduler: TestCoroutineScheduler,
    val forceNoIndex: Boolean = true,
    val launchBaseUrl: String? = null,
) {
    val dispatcher: TestDispatcher = StandardTestDispatcher(scheduler)
    val scope: CoroutineScope = CoroutineScope(SupervisorJob() + dispatcher)
    val graph: AppGraph =
        AppGraph(
            engine = server.engine,
            tokenStore = tokenStore,
            scanner = scanner,
            codeScanner = null,
            haptics = haptics,
            clock = clock,
            scope = scope,
            debug = true,
            forceNoIndex = forceNoIndex,
            launchBaseUrl = launchBaseUrl,
        )
```

Task 3's shortcuts (`session`, `active`, `account`) and `close()` below the graph stay. If task 4 is already on `main`,
keep its `stateDispatcher = dispatcher` as the last argument of that `AppGraph(…)` call and its `lists` and
`inventories` shortcuts: without the first, `ListCache` writes on a real thread instead of the test scheduler.

Run the whole shared suite, which is the proof that the graph still builds in one pass with no cycle:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL`, every class of tasks 2–4 still green (`SessionTest` in particular: its `TestGraph`
cases now run with a real `FakeTagScanner` in the scanner slot, and `signOut` disarms it; its recorder cases keep
their own `RecScanner`).

- [ ] **Step 14: The debug source set, `BuildHooks` and the Android shell**

Create `app/androidApp/src/debug/kotlin/com/taldro/app/android/debug/DebugGraph.kt`:

```kotlin
package com.taldro.app.android.debug

import com.taldro.app.platform.SystemClock
import com.taldro.app.scan.InjectedTagScanner
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-wide debug statics (spec 9.2, 9.3). Both are read before `AppGraph` exists, which is why they are here and
 * not on the graph: `engineOverride` is how `SmokeTest`, `TestTagAuditTest` and `DebugInjectorTest` point the debug
 * build at `FakeTaldroServer` with no network, and `injector` is the one instance the receiver, the deep link and the
 * composite all share.
 */
object DebugGraph {
    @Volatile
    var engineOverride: HttpClientEngine? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val injector: InjectedTagScanner = InjectedTagScanner(scope, SystemClock)
}
```

Create `app/androidApp/src/debug/kotlin/com/taldro/app/android/debug/DebugScanInjector.kt`:

```kotlin
package com.taldro.app.android.debug

import android.content.Context
import android.util.Log
import com.taldro.app.scan.ScanSource
import kotlin.time.Duration.Companion.milliseconds

/**
 * The one implementation behind both debug entry points (spec 9.2). `source` is `nfc` (default) or `qr`; anything else
 * is logged and read as `nfc`. `delay_ms` defaults to 0 and is never negative. An empty tag is dropped here rather
 * than in the pipeline, so a mistyped `adb` line is visible in logcat instead of silently becoming a REFUSED scan.
 */
object DebugScanInjector {
    private const val TAG = "TaldroDebugScan"

    fun inject(
        context: Context,
        tag: String,
        source: String?,
        delayMs: Long?,
    ) {
        val value = tag.trim()
        if (value.isEmpty()) {
            Log.w(TAG, "ignored an empty tag for ${context.packageName}")
            return
        }
        val scanSource =
            when (source?.trim()?.lowercase()) {
                null, "", "nfc" -> ScanSource.NFC
                "qr" -> ScanSource.QR
                else -> {
                    Log.w(TAG, "unknown source '$source', using nfc")
                    ScanSource.NFC
                }
            }
        val delay = (delayMs ?: 0L).coerceAtLeast(0L).milliseconds
        Log.i(TAG, "inject tag=$value source=$scanSource delay=$delay")
        DebugGraph.injector.inject(value, scanSource, delay)
    }
}
```

Create `app/androidApp/src/debug/kotlin/com/taldro/app/android/debug/DebugScanReceiver.kt`:

```kotlin
package com.taldro.app.android.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * The contract the delivery design fixes (section 7, spec 9.2):
 *   adb shell am broadcast -a com.taldro.app.debug.SCAN --es tag e2e-item-a -p com.taldro.app.debug
 * `delay_ms` is read as a long extra (`--el`) or as a string one (`--es`), because `am` gives no way to pass a long
 * through some shells and a flow author should not have to know which.
 */
class DebugScanReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION) return
        val tag = intent.getStringExtra(EXTRA_TAG) ?: return
        DebugScanInjector.inject(context, tag, intent.getStringExtra(EXTRA_SOURCE), intent.delayMs())
    }

    private fun Intent.delayMs(): Long? {
        if (!hasExtra(EXTRA_DELAY_MS)) return null
        val asString = runCatching { getStringExtra(EXTRA_DELAY_MS) }.getOrNull()
        return asString?.toLongOrNull() ?: getLongExtra(EXTRA_DELAY_MS, 0L)
    }

    companion object {
        const val ACTION = "com.taldro.app.debug.SCAN"
        const val EXTRA_TAG = "tag"
        const val EXTRA_SOURCE = "source"
        const val EXTRA_DELAY_MS = "delay_ms"
    }
}
```

Create `app/androidApp/src/debug/kotlin/com/taldro/app/android/debug/DebugScanLinkActivity.kt`:

```kotlin
package com.taldro.app.android.debug

import android.app.Activity
import android.os.Bundle

/**
 * `taldro-debug://scan?tag=<urlencoded>&source=…&delay_ms=…` (spec 9.2). Maestro has no shell step, so `openLink` is
 * the only way a flow injects mid-flow. Theme.NoDisplay, noHistory and excludeFromRecents keep it off the screen and
 * off the back stack: MainActivity stays resumed and the scan lands exactly as a tap would.
 * `Uri.getQueryParameter` percent-decodes, which is what makes a QR payload with `?`, `#` or a space survive.
 */
class DebugScanLinkActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val data = intent?.data
        val tag = data?.getQueryParameter("tag")
        if (tag != null) {
            DebugScanInjector.inject(
                context = this,
                tag = tag,
                source = data.getQueryParameter("source"),
                delayMs = data.getQueryParameter("delay_ms")?.toLongOrNull(),
            )
        }
        finish()
    }
}
```

Create `app/androidApp/src/debug/AndroidManifest.xml` — the two components exist only in the debug variant, which is
what `verifyReleaseManifest` proves in step 16:

```xml
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">

    <application>

        <receiver
            android:name=".debug.DebugScanReceiver"
            android:exported="true">
            <intent-filter>
                <action android:name="com.taldro.app.debug.SCAN" />
            </intent-filter>
        </receiver>

        <activity
            android:name=".debug.DebugScanLinkActivity"
            android:excludeFromRecents="true"
            android:exported="true"
            android:noHistory="true"
            android:theme="@android:style/Theme.NoDisplay">
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <category android:name="android.intent.category.DEFAULT" />
                <category android:name="android.intent.category.BROWSABLE" />
                <data
                    android:host="scan"
                    android:scheme="taldro-debug" />
            </intent-filter>
        </activity>

    </application>

</manifest>
```

Create `app/androidApp/src/release/kotlin/com/taldro/app/android/BuildHooks.kt`:

```kotlin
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
```

Create `app/androidApp/src/debug/kotlin/com/taldro/app/android/BuildHooks.kt`:

```kotlin
package com.taldro.app.android

import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.scan.CompositeTagScanner
import com.taldro.app.scan.NfcTagScanner
import com.taldro.app.scan.TagScanner
import io.ktor.client.engine.HttpClientEngine

/**
 * Debug: the injector beside the radio (9.1, 9.2), so the emulator — where `NfcAdapter.getDefaultAdapter()` is null
 * and the NFC delegate reports `Unavailable` — still reports `Armed`; and `DebugGraph.engineOverride` first, which is
 * how the instrumented tests run the whole app over `FakeTaldroServer` (9.3).
 */
object BuildHooks {
    fun tagScanner(nfc: NfcTagScanner): TagScanner = CompositeTagScanner(listOf(nfc, DebugGraph.injector))

    fun httpEngine(): HttpClientEngine =
        DebugGraph.engineOverride ?: com.taldro.app.platform
            .httpEngine()
}
```

Both `httpEngine()` bodies are written the way ktlint's `chain-method-continuation` rule wants them: it counts
the package segments of a fully qualified call as chain operators, and at four it requires the break before the last
`.` — which `ktlintFormat` would otherwise have to add.

Modify `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` — foreground-activity tracking
(the provider `NfcTagScanner` needs, and the one task 12 reuses for CameraX), the `nfc` instance, and the three new
graph arguments. Task 3's `tokenStore`, `clock` and `launchBaseUrl` arguments stay exactly as they are:

```kotlin
class TaldroApplication : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var built: AppGraph? = null

    /** The Activity reader mode and, later, CameraX bind to. Written on the main thread, read from arm()/disarm(). */
    @Volatile
    var foregroundActivity: ComponentActivity? = null
        private set

    val nfc: NfcTagScanner by lazy { NfcTagScanner(activityProvider = { foregroundActivity }) }

    override fun onCreate() {
        super.onCreate()
        PlatformContext.init(this)
        registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    foregroundActivity = activity as? ComponentActivity
                    nfc.onAdapterStateChanged()
                }

                override fun onActivityPaused(activity: Activity) {
                    if (foregroundActivity === activity) foregroundActivity = null
                }

                override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit

                override fun onActivityStarted(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) = Unit

                override fun onActivitySaveInstanceState(activity: Activity, out: Bundle) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built ?: AppGraph(
                engine = BuildHooks.httpEngine(),
                tokenStore = tokenStore(),
                scanner = BuildHooks.tagScanner(nfc),
                codeScanner = null,
                haptics = haptics(),
                clock = SystemClock,
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
                launchBaseUrl = extras.baseUrl,
            ).also { built = it }
        }
}
```

The KDoc already on `scope` and `graph()` stays. Add the imports `android.app.Activity`, `android.os.Bundle`,
`androidx.activity.ComponentActivity`, `com.taldro.app.platform.haptics` and `com.taldro.app.scan.NfcTagScanner`, and
drop `com.taldro.app.platform.httpEngine`: `BuildHooks` (same package, no import) calls it now.

Modify `app/androidApp/src/main/kotlin/com/taldro/app/android/MainActivity.kt` — the adapter-state receiver of spec
7.1, so switching NFC off in the system settings moves the scanner to `Disabled` while the app is in front. Add these
members above `onCreate`, with the imports `android.content.BroadcastReceiver`, `android.content.Context`,
`android.content.Intent`, `android.content.IntentFilter`, `android.nfc.NfcAdapter` and
`androidx.core.content.ContextCompat`. `androidx.core` needs no dependency line: `MainActivity`'s superclass
`androidx.activity.ComponentActivity` extends `androidx.core.app.ComponentActivity`, and `activity` publishes
`androidx.core:core-ktx` as an `api` dependency, so it is part of the compile classpath `activity-compose` already
defines rather than a transitive accident:

```kotlin
    private val nfcStateReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                (application as TaldroApplication).nfc.onAdapterStateChanged()
            }
        }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            nfcStateReceiver,
            IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStop() {
        unregisterReceiver(nfcStateReceiver)
        super.onStop()
    }
```

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :androidApp:assembleDebug :androidApp:assembleRelease
```

Expected: `BUILD SUCCESSFUL` and the line `verifyReleaseManifest: AndroidManifest.xml is clean` — the receiver, the
deep-link scheme and `DebugGraph` are in the debug variant only, and the release `BuildHooks` never names them.

- [ ] **Step 15: `DebugInjectorTest` on the emulator**

Create `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/DebugInjectorTest.kt`. It is the task's only
instrumented class and covers the whole gate row: broadcast, deep link, `source`, `delay_ms`, and the case that a
broadcast arriving while a non-`Scan` route is on top still reaches `InjectedTagScanner.tags`. After task 3 a cleared
launch opens **SignIn**, which is that non-`Scan` route (defect 16):

```kotlin
package com.taldro.app.android

import android.content.Intent
import android.net.Uri
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.android.debug.DebugScanReceiver
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScannedTag
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.system.measureTimeMillis

@RunWith(AndroidJUnit4::class)
class DebugInjectorTest {
    private val context = ApplicationProvider.getApplicationContext<TaldroApplication>()

    /** Subscribes first, then acts, so nothing races the replay-less SharedFlow. */
    private fun nextTag(act: () -> Unit): ScannedTag =
        runBlocking {
            val received = async { withTimeout(TIMEOUT_MS) { DebugGraph.injector.tags.first() } }
            yield()
            act()
            received.await()
        }

    private fun broadcast(
        tag: String,
        source: String? = null,
        delayMs: Long? = null,
    ) {
        val intent =
            Intent(DebugScanReceiver.ACTION)
                .setPackage(context.packageName)
                .putExtra(DebugScanReceiver.EXTRA_TAG, tag)
        if (source != null) intent.putExtra(DebugScanReceiver.EXTRA_SOURCE, source)
        if (delayMs != null) intent.putExtra(DebugScanReceiver.EXTRA_DELAY_MS, delayMs)
        context.sendBroadcast(intent)
    }

    private fun openLink(uri: String) {
        context.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    @Test
    fun broadcastEmitsThroughTheInjector() {
        val tag = nextTag { broadcast("e2e-item-a") }
        assertEquals("e2e-item-a", tag.value)
        assertEquals(ScanSource.NFC, tag.source)
    }

    @Test
    fun broadcastLowerCasesAnNfcUidAndKeepsAQrPayload() {
        assertEquals("04a1b2c3", nextTag { broadcast("04A1B2C3") }.value)
        val qr = nextTag { broadcast("TALDRO/e2e?run=X", source = "qr") }
        assertEquals("TALDRO/e2e?run=X", qr.value)
        assertEquals(ScanSource.QR, qr.source)
    }

    @Test
    fun delayMsPostponesTheEmission() {
        val elapsed = measureTimeMillis { nextTag { broadcast("e2e-item-a", delayMs = 400L) } }
        assertTrue("emitted after ${elapsed}ms, expected the 400ms delay", elapsed >= 350)
    }

    @Test
    fun deepLinkEmitsThroughTheInjector() {
        val tag = nextTag { openLink("taldro-debug://scan?tag=e2e-box-a") }
        assertEquals("e2e-box-a", tag.value)
        assertEquals(ScanSource.NFC, tag.source)
    }

    @Test
    fun deepLinkCarriesSourceAndPercentEncodedPayloads() {
        val tag = nextTag { openLink("taldro-debug://scan?tag=TALDRO%2Fe2e%3Frun%3D1&source=qr&delay_ms=0") }
        assertEquals("TALDRO/e2e?run=1", tag.value)
        assertEquals(ScanSource.QR, tag.source)
    }

    @Test
    fun broadcastReachesTheInjectorWhileANonScanRouteIsOnTop() {
        // A cleared launch opens SignIn (task 3), the only non-Scan route this task's base has. Arming is app-scoped
        // (7.1) and the injector emits whether or not anything armed it, so the tag must still arrive.
        ActivityScenario.launch(MainActivity::class.java).use {
            val tag = nextTag { broadcast("e2e-box-b") }
            assertEquals("e2e-box-b", tag.value)
        }
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
```

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.taldro.app.android.DebugInjectorTest
grep -ho 'tests="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  androidApp/build/outputs/androidTest-results/connected/**/*.xml
```

Expected: `BUILD SUCCESSFUL`, `tests="6" failures="0" errors="0"` on the `taldro-e2e` AVD booted in step 1.
`SmokeTest` (task 3's second form: a cleared launch opens SignIn) must still pass in step 18's unfiltered run.

- [ ] **Step 16: Full verification**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt :androidApp:verifyReleaseManifest
git -C .. status --short
```

Expected: `BUILD SUCCESSFUL` three times; `verifyReleaseManifest: AndroidManifest.xml is clean`; `git status --short`
lists only this task's files (`ktlintFormat` may rewrap some of them, `app/local.properties` is gitignored). No
`MaxLineLength` finding — `.editorconfig` caps `.kt` **and** `.kts` at 120. `ktlintFormat` runs in its own invocation
and outside the build cache: named beside `ktlintCheck`, Gradle can schedule the check first
(`org.gradle.parallel=true`), and a cache hit restores the format task without rewriting a single file
(`org.gradle.caching=true`).

Prove the debug entry points are absent from the release APK, which is the gate's "`verifyReleaseManifest` still
passing" plus the stronger check that the classes themselves did not leak:

```bash
ANDROID_HOME="$(sed -n 's/^sdk\.dir=//p' local.properties)"
AAPT2="$ANDROID_HOME/build-tools/36.0.0/aapt2"
"$AAPT2" dump xmltree --file AndroidManifest.xml \
  androidApp/build/outputs/apk/release/androidApp-release-unsigned.apk | grep -ci 'taldro-debug\|debug.SCAN'
"$AAPT2" dump xmltree --file AndroidManifest.xml \
  androidApp/build/outputs/apk/debug/androidApp-debug.apk | grep -ci 'taldro-debug\|debug.SCAN'
```

Expected: `0` for the release APK, a non-zero count for the debug one.

The iOS stubs (spec 7.5; "Plan defects found" 3). `:shared:compileCommonMainKotlinMetadata` is the common-only gate
of the Global Constraints; the two Apple compile tasks are what type-check the `iosMain` actuals, and they run on this
Linux host — Kotlin/Native ships Linux-hosted `ios_arm64` and `ios_simulator_arm64` platform libraries — exactly as
the CI `app` job's "iosMain compiles for the Apple targets" step runs them:

```bash
./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata :shared:compileKotlinIosArm64 \
  :shared:compileKotlinIosSimulatorArm64
```

Expected: `BUILD SUCCESSFUL`. The first run on a machine without `~/.konan` downloads the Kotlin/Native distribution.

- [ ] **Step 17: Commit**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams
git add app/shared
git commit -m "feat(app): scanner seams, tag hygiene, haptics and the platform actuals"
git add app/androidApp
git commit -m "feat(app): NFC reader mode, app-scoped arming and the debug scan injector"
```

- [ ] **Step 18: Gate**

The gate of the task index, executed and pasted into the PR description:

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-05-scanner-seams/app
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
./gradlew --no-daemon ktlintCheck detekt :androidApp:verifyReleaseManifest
./gradlew --no-daemon :androidApp:connectedDebugAndroidTest
```

Expected, in order: `BUILD SUCCESSFUL` with `failures="0"` across `TagHygieneTest` (7), `ScannedTagTest` (2),
`InjectedTagScannerTest` (4), `CompositeTagScannerTest` (5), `AndroidHapticsTest` (6) and every class tasks 1–4 left
green; `BUILD SUCCESSFUL` with `verifyReleaseManifest: AndroidManifest.xml is clean`; `DebugInjectorTest` 6 tests and
`SmokeTest` 1 test, 0 failures, on `taldro-e2e`. No Maestro flow runs in this gate — task 5 composes no screen.

```bash
cd ..
git push -u origin app-05-scanner-seams
gh pr create --title "feat(app): scanner seams, NFC, injector and haptics" --body-file - <<'EOF'
## What
Task 5 of docs/superpowers/plans/2026-09-11-taldro-app: the platform seams the scan pipeline sits on.
`ScannerState`, `TagScanner` (a `ScannerPart`, so `Session.signOut` disarms the hardware),
`ScannedTag.nfc` / `uidHex`, `CodeScanner` and `CodeScannerState` (interfaces only — task 12 implements them),
`InjectedTagScanner`, `CompositeTagScanner` with `mergeStates`, and `TagHygiene` mirroring the API's
`validate_tags`. `Haptics` with the whole table of spec 3.4 (`AndroidHaptics` over composition primitives with the
API 28–29 fallbacks), `openNfcSystemSettings` / `openAppSystemSettings`, `KeepScreenOn`, and no-op iOS stubs for all
four. `NfcTagScanner` over reader mode with the adapter-state receiver in `MainActivity`. App-scoped arming
(`ArmScannerWhileResumed`, ON_RESUME / ON_PAUSE on the `Main` graph). `AppGraph` gains `scanner`, `codeScanner` and
`haptics` and fills `SessionParts.scanner`. The debug source set: `DebugGraph`, `DebugScanInjector`,
`DebugScanReceiver` (`com.taldro.app.debug.SCAN`), `DebugScanLinkActivity` (`taldro-debug://scan`), the debug
manifest, and a `BuildHooks` pair that keeps all of it out of the release variant.

## Verified
- `:shared:testDebugUnitTest` — TagHygieneTest 7, ScannedTagTest 2, InjectedTagScannerTest 4,
  CompositeTagScannerTest 5, AndroidHapticsTest 6, 0 failures; tasks 2–4 still green
- `ktlintCheck`, `detekt`, `:androidApp:verifyReleaseManifest` — BUILD SUCCESSFUL,
  `verifyReleaseManifest: AndroidManifest.xml is clean`
- `aapt2 dump xmltree` on the release APK: 0 hits for `taldro-debug` / `debug.SCAN`; non-zero on the debug APK
- `:shared:compileCommonMainKotlinMetadata`, `:shared:compileKotlinIosArm64`, `:shared:compileKotlinIosSimulatorArm64`
  — BUILD SUCCESSFUL (the iOS stubs type-check)
- `:androidApp:connectedDebugAndroidTest` on `taldro-e2e`: DebugInjectorTest 6 (broadcast, deep link, `source`,
  `delay_ms`, percent-encoded QR payload, and a broadcast while SignIn is on top), SmokeTest 1, 0 failures

## Left out
`MlKitCodeScanner` and `CameraPreview` (task 12 declares the `expect` together with its `actual`), so
`AppGraph.codeScanner` is null for now. `ScanViewModel`'s collection of `TagScanner.tags` and everything hygiene
feeds (task 7). `Settings › Haptics` (task 13). The iOS actuals are no-op stubs: they compile for both Apple targets,
and nothing on iOS runs them until the port. **The physical NFC read path is untested** — there is no phone in the
loop; every scan in this PR came from the injector, and `CompositeTagScannerTest` stands in for the emulator's
missing radio with `FakeTagScanner(initial = Unavailable)`.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: the `app` job green on the PR. That command is CLAUDE.md's merge gate — it fails on the first red check
rather than watching the rest out, and `gh pr view` on this branch supplies the URL the gate takes. The task is done
when it is green.

## Plan defects found

1. **Task 5 needs 1, 2 and 3 — and "5 can run beside 4" leaves `AppGraph` to whichever of the two lands second.**
   This task consumes `AppClock` / `SystemClock`, `ScannedTag`, `ScanSource`, `ScannerPart`, `SessionParts`,
   `FakeClock`, `TestGraph`, the `SignIn` / `Main` graph switch and `AppGraph(engine, tokenStore, clock, …,
   launchBaseUrl)` from task 3, and `httpEngine()` from task 2, which is what the README's "Dependencies" line and spec
   13 say ("5 needs 3"). Both also say "5 can run beside 4", but tasks 4 and 5 edit the same `AppGraph` constructor,
   the same `SessionParts(…)` call and the same `TestGraph`: task 4 appends `stateDispatcher`, this task inserts
   three parameters after `tokenStore`. The merged constructor is `(engine, tokenStore, scanner, codeScanner, haptics,
   clock, scope, debug, forceNoIndex, launchBaseUrl = null, stateDispatcher = …)`, and step 13 says what to keep when
   task 4 lands first. The README should either order the two (4 → 5) or state that merged signature once.
2. **`ScannedTag.kt` and `ScanSource.kt` are task 3's, not task 5's.** `03-session-signin.md` creates them because
   `SessionCommand.SwitchInventory(resubmit: ScannedTag?)` needs them, and the README's file-structure rows carry
   `(3; companion nfc/uidHex 5)` and `(3)`. Task 5 therefore *modifies* `ScannedTag.kt` (adding the companion) and does
   not touch `ScanSource.kt`. Spec 13's task-5 entry (and its section 8 layout, which carries no task numbers) still
   lists both files among this task's; the entry should say what the README says.
3. **The iOS stub actuals.** `haptics()`, `openNfcSystemSettings()`, `openAppSystemSettings()` and `KeepScreenOn` are
   `expect` declarations, and the iOS targets are declared from task 1 (Global Constraints), so every one of them
   needs an `actual` in `iosMain` — even though spec 7.5 defers the real implementations. This task ships four no-op
   actuals in three files, the pattern task 2 set with `HttpEngine.ios.kt`. They are type-checked by
   `:shared:compileKotlinIosArm64` and `:shared:compileKotlinIosSimulatorArm64`, which run on a Linux host and in the
   CI `app` job (step 16); `:shared:compileCommonMainKotlinMetadata` proves only that `commonMain` uses the common
   stdlib, and a missing `actual` passes it.
4. **`SessionParts.scanner` is typed `ScannerPart?`, not `TagScanner?`.** Task 3 ships the narrow seam `ScannerPart`
   so `SessionParts` compiles before task 5 exists, and the README's `auth` block says so. This task declares
   `interface TagScanner : ScannerPart` — the field type never changes, `AppGraph` can write
   `SessionParts(scanner = scanner)`, and it is the same shape task 7 uses for `ScanPipeline : PipelinePart` and
   `Tape : ClearablePart`. The README's `scan` block still writes `interface TagScanner` without the supertype.
5. **`deviceModel()` lives in `platform/DeviceModel.kt`.** Task 3 declared it in its own file with an Android actual,
   and the README's `platform/` rows give `DeviceModel.kt` its own row, marked (3). Task 5 does not declare it, and
   `SystemSettings.kt` holds only the two `open*SystemSettings()` seams.
6. **`launchBaseUrl` stays; `imageLoaderFactory` does not exist yet.** Task 3 shipped
   `AppGraph(…, forceNoIndex, launchBaseUrl: String? = null)` and `boot()` applies it — it is the `base_url` launch
   extra of spec 9.3 and a delivery-design section 7 obligation, and `TestGraph`, `TaldroApplication.graph(extras)`
   and two `SessionTest` cases pass it; removing it would break all three. The README's `di` block lists it, marked
   (3), after task 6's `imageLoaderFactory`, which is not a parameter at the end of task 5.
7. **`CompositeTagScanner` deviates from the README in three ways.** It gains a `scope` parameter (its `state` is a
   `combine(…).stateIn` and its `tags` a collected `merge`), a `companion object { fun mergeStates(…) }`, and an
   explicit `SharedFlow` for `tags` — spec 7.1 requires the 8-slot DROP_OLDEST buffer in *every* implementation and the
   README's Produces list was silent for the composite, where a bare `merge()` would have changed `ScanViewModel`'s
   subscription semantics in task 7. The state-merge priority (`Armed > Reading > RequiresGesture > Disabled >
   Disarmed > Unavailable`) is also only implied by the spec's "Armed if any delegate is armed"; it is written out
   beside `mergeStates` and asserted row by row in `CompositeTagScannerTest`. Amend the README's `scan` block.
8. **`ScannedTag.nfc` and `ScannedTag.uidHex` are not in the README's `data class ScannedTag`.** They are this plan's:
   the NFC read path needs one place that turns a UID into the lower-case hex the API stores, and `NfcTagScanner` has
   no unit test, so the conversion is tested through the companion. The README's file-structure row names the
   companion; its `scan` block still shows the bare `data class`. Add them there.
9. **Two of `TagHygiene`'s three message constants have no copy in any spec.** Spec 5.4 fixes only "That code is too
   long to use as a tag"; `EMPTY` and `CONTROL` render on `scan.status` just like it. This task fixes them as "That
   code was empty" and "That code has characters a tag cannot hold". Also worth recording: Rust's `str::trim` treats
   U+0085 as whitespace and Kotlin's does not, so a tag that is nothing but U+0085 is `EMPTY` to the API and `CONTROL`
   to the app. Both reject it; only the message differs.
10. **`NfcTagScanner` gains a `clock` parameter.** Spec 7.1 and the README write
    `NfcTagScanner(activityProvider: () -> ComponentActivity?)`. The emission timestamp has to come from the same
    `AppClock` seam as everything else, so the constructor is
    `(activityProvider, clock: AppClock = SystemClock)`. Additive; record it in the README.
11. **`ArmScannerWhileResumed(scanner: TagScanner)` is a cross-task public name** in `com.taldro.app.ui`. Task 7
    composes over it (its Consumes list names it), and the README's `ui` Shared interfaces and its file structure both
    declare it, marked (5); it is called inside the `Main` branch, which step 12 turns from an expression into a block.
12. **`main` reaches the debug-only pieces through `BuildHooks`.** `main` cannot see the `debug` package, so
    `TaldroApplication` can neither read `DebugGraph.engineOverride` nor name `DebugGraph.injector` itself — yet the
    README's "debug injector and launch extras" block describes `engineOverride` as "read by TaldroApplication when
    building AppGraph in debug". The per-build-type `BuildHooks` pair, in `src/release/` and `src/debug/` like
    `LaunchExtras`, is how it does both. Its `httpEngine()` is a *wrapper* around task 2's
    `com.taldro.app.platform.httpEngine()`, never a second engine: release delegates, debug prefers the override. Task
    14 consumes `BuildHooks.httpEngine()` by name, so the README's file structure and that block should both name it.
13. **The task index names three of this task's six test classes.** Its gate row lists `TagHygieneTest`,
    `CompositeTagScannerTest` and `DebugInjectorTest`; `ScannedTagTest`, `InjectedTagScannerTest` and
    `AndroidHapticsTest` appear only in the README's file structure, marked (5). Step 18 runs all six.
14. **`openNfcSystemSettings()` and `openAppSystemSettings()` have two packages in the README.** Spec 7.1 places
    `openNfcSystemSettings()` in `com.taldro.app.platform` beside `haptics()` and `KeepScreenOn`, and the README's file
    structure and `platform` block agree — but the README's `scan` block also declares `expect fun
    openNfcSystemSettings()` and `expect fun openAppSystemSettings()` under `package com.taldro.app.scan`, which,
    followed literally, is a second declaration in a second package. This task declares both in
    `com.taldro.app.platform` only, which is what tasks 7 and 12 import. The two lines should leave the `scan` block.
15. **`AppGraph` and `TestGraph` both outgrow detekt's `LongParameterList`.** The default `constructorThreshold` is 7,
    reported at 7 and above, and `app/config/detekt/detekt.yml` (task 1) overrides only `ignoreAnnotated:
    ['Composable']` for it; detekt reads `src/commonTest` as well as `src/commonMain`. Task 3's graph already sits at 7
    parameters and this task takes it to 10, and takes `TestGraph` from 6 to 8, so both carry
    `@Suppress("LongParameterList")` with the reason. The README calls the suppression "this plan's convention for
    `AppGraph` and for nothing else", which `main` already contradicts — task 1's `ExtendedColors` and task 2's
    `FakeTaldroServer.fail` carry it — and `TestGraph` contradicts it again here. The README should state the
    per-declaration suppression as the convention (or raise `complexity.LongParameterList.constructorThreshold` in
    `detekt.yml`) once, because later tasks add constructors over the threshold too.
16. **The gate's "non-`Scan` route" needed a name.** The README and spec 13 ask for an instrumented case where a
    broadcast arrives "while a non-`Scan` route is on top". After task 3 the only other destination is `SignIn`
    (task 4's `Inventories` is not a dependency of this task), so `DebugInjectorTest` launches `MainActivity` on a
    cleared state and asserts from there. Name the route in the README gate.
17. **Step 3's control-character case was unreviewable.** The earlier draft embedded raw NUL, DEL, ESC and NEL bytes in
    the markdown instead of `\u` escapes — invisible in review and destroyed by any copy path that normalises text.
    Every test literal in this plan that is not printable ASCII must be written as an escape; the emoji case in
    `lengthCountsCodePointsNotUtf16Units` is written as a surrogate pair for the same reason.
