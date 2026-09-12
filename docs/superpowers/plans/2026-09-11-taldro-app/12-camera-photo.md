# Task 12: Camera and photo

**Files:**
- Create (`commonMain`, `shared/platform/`): `ImageCompress.kt`, `ImageSource.kt`
- Create (`commonMain`, `shared/scan/`): `CameraPreview.kt` (the `expect` composable; task 5 deliberately left it out because an `expect` without every `actual` does not compile)
- Create (`commonMain`, `shared/vm/`): `PhotoViewModel.kt`
- Create (`commonMain`, `shared/ui/screens/`): `CameraPanel.kt`, `PhotoScreen.kt`
- Create (`androidMain/`): `platform/ImageCompress.android.kt`, `platform/ImageSource.android.kt`, `scan/MlKitCodeScanner.kt`, `scan/CameraPreview.android.kt`
- Create (`app/shared/src/iosMain/kotlin/com/taldro/app/`): `platform/ImageCompress.ios.kt`, `platform/ImageSource.ios.kt`, `scan/CameraPreview.ios.kt` (stub actuals, so the Apple compile of the CI `app` job — `:shared:compileKotlinIosArm64`, `:shared:compileKotlinIosSimulatorArm64` — stays green, spec 7.5)
- Modify: `app/gradle/libs.versions.toml` (`androidx-exifinterface`; task 8's `compose-ui-backhandler` alias too, but only if step 1 finds it missing), `app/shared/build.gradle.kts` (`compose.components.resources` in `commonMain`, and the same repair for `libs.compose.ui.backhandler`; CameraX, ML Kit and ExifInterface in `androidMain`)
- Modify (`commonMain`): `shared/ui/TestTags.kt` (camera and photo tags), `shared/ui/screens/ScanScreen.kt` (camera mode), `shared/vm/ScanViewModel.kt` (`val codeScanner`, `submitScanned`), `shared/ui/nav/TaldroNavHost.kt` (the `PhotoRoute` destination, and `codeScanner = graph.codeScanner` on the `ItemRoute` destination task 11 added), `shared/ui/screens/ItemScreen.kt` (the `item.addPhoto` / `item.image` wiring only if task 11 left it inert — `ItemHeader` gains an `onOpenPhoto` parameter and the call site passes `navigator.openPhoto`; step 1's grep decides — and **always** `item.tagCamera`: `ItemScreen` gains a `codeScanner: CodeScanner? = null` parameter **before** `modifier`, `private fun TagsBlock` gains a trailing `onOpenCamera: () -> Unit`, and `CameraPanel` is composed as the last child of the root `Box`)
- Modify (`androidApp`): `src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (build `MlKitCodeScanner`, pass it to `AppGraph`)
- Modify: `app/e2e/seed.sh` (render `qr/<RUN_ID>.png`), `app/e2e/run.sh` (`set_scene_image` before the Maestro pass when flow 09 runs)
- Create: `app/e2e/flows/05-photo.yaml`, `app/e2e/flows/09-qr-virtual-scene.yaml`
- Test (`commonTest/`): `vm/PhotoViewModelTest.kt`, `fake/FakeImageSource.kt` +
- Test (`androidUnitTest/`): `platform/ImageCompressTest.kt` (Robolectric)

**Interfaces:**
- Consumes: from task 1 — `Tags`, `TaldroTheme`, `MaterialTheme.extended`, `PlatformContext`, `TaldroApplication.graph(extras)`, `app/e2e/lib.sh` (`log`, `die`, `set_scene_image`, `ensure_sdk`, `ADB`, `ANDROID_SERIAL`), `app/e2e/run.sh` (`FLOWS`, `RUN_ID`, `E2E_DIR`, `OUT_DIR`), the catalog aliases `libs.bundles.camerax`, `libs.mlkit.barcode.scanning`, `libs.androidx.activity.compose`, `libs.robolectric`, `libs.junit`. From task 2 — `ApiResult.Ok` / `ApiResult.Err`, `TaldroError` (`PayloadTooLarge`, `UnsupportedMedia`, `Network`, `Timeout`, `code`, `message`), `NullableField.IMAGE`. From task 3 — `AppClock`, `SystemClock`, `Navigator` (`openPhoto`, `back`), `LocalNavigator`, `PhotoRoute(itemId, capture)`, `MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator)` (task 7 hoisted the controller and the navigator into `TaldroApp`; both are parameters of the host, in scope in every `composable<…>` block), `TestGraph`, `FakeClock`. From task 4 — `Role`, `InventorySummary.role()`, `ActiveInventory.current`. From task 5 — `CodeScanner`, `CodeScannerState`, `ScannedTag`, `ScanSource.QR`, `Haptics`, `Feedback`, `openAppSystemSettings()`, `AppGraph(… codeScanner: CodeScanner? …)`, `TaldroApplication.foregroundActivity: ComponentActivity?` (the provider `NfcTagScanner` already reads). From task 6 — `ItemRepository.get(id): ApiResult<ItemDetail>` (`ItemDetail` is `ItemDto`'s fields flattened plus `path`; `fun ItemDetail.toItem(): ItemDto` in `com.taldro.app.repo` is the field-by-field copy into `ItemDto`, and it takes no argument) / `setImage` / `removeImage`, `ItemCache.get`, `ImageRef`, `ItemDto.imageRef()`, `ItemDto.thumbRef()`, `AppGraph.images: ImageLoader?` (null in `commonTest`; `TaldroApplication` installs the real one as Coil's singleton), `FakeTaldroServer` full model (it must accept `image` on `PATCH .../items/{id}` and echo the stored `ItemDto`), `fun FakeTaldroServer.seedInventory(owner, name = "Home"): Seeded` in `fake/Fixtures.kt`. From task 7 — `ScanViewModel`; `ScanScreen(vm, navigator, debug, notice, onDismissNotice, modifier, onCamera, onBrowse, onSettings, onOpenItem)`, a wrapper whose root `Box` carries `Tags.SCAN_ROOT` and whose only child is `ScanIdleContent(vm, navigator, debug, notice, onDismissNotice, onCamera, onBrowse, onSettings, onOpenItem)` — every `remember` and the `Tags.SCAN_CAMERA` button live in `ScanIdleContent`, whose `onClick = onCamera` is hoisted and left at its `{}` default until this task; `Tags.SCAN_CAMERA`. From task 8 — `HoldToConfirm(label: String, onConfirm: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`, the label form the README's `ui.components` block records beside the slot form it delegates to; the common back handler, which task 8 owns end to end for the resolve sheet: the catalog alias `compose-ui-backhandler = { module = "org.jetbrains.compose.ui:ui-backhandler", version.ref = "compose-multiplatform" }`, `implementation(libs.compose.ui.backhandler)` in `commonMain.dependencies`, and the `androidx.compose.ui.ExperimentalComposeUiApi` opt-in, which task 8 takes at its own call site with `@OptIn(ExperimentalComposeUiApi::class)` rather than module-wide. This task **consumes** the artifact and adds no build line of its own (controller ruling N3); the opt-in it needs is its own annotation, on `CameraPanel` (step 11). Step 1 checks both build lines are on main, and repairs them only if tasks 8 and 11 both merged without them. From task 11 — `ItemScreen(vm, navigator, images: ImageLoader?, modifier)`, which this task widens to `ItemScreen(vm, navigator, images, codeScanner: CodeScanner? = null, modifier: Modifier = Modifier)` and whose `private fun TagsBlock(state, vm)` it widens to `TagsBlock(state, vm, onOpenCamera)` — the `ItemRoute` destination passes every argument by name, so inserting `codeScanner` before `modifier` breaks no call site, and `AppGraph.codeScanner` is a `val` on the graph since task 5 and is null in `commonTest`, where the button stays composed and inert because it is gated on `state.editable`; and its `private fun ItemHeader(state: ItemUiState, images: ImageLoader?)`, which composes `item.image` (an `AsyncImage` of `fillMaxWidth().height(180.dp)` whose loader is `images ?: SingletonImageLoader.get(LocalPlatformContext.current)`) and `item.addPhoto` (a `TextButton` of `height(48.dp)`, `enabled = state.editable`) with an inert `onClick = { }`; `ItemViewModel.itemId`; `ItemUiState.item` / `.editable`.
- **Generated model names are pinned, not guessed.** The README's Global Constraints now fix them from the API plan's handlers: `ItemDto` (list / lookup / write responses), `ItemDetail` (`ItemDto` + `path`, the separate schema `GET …/items/{id}` answers), `ItemsPage`, `CreateItem` (POST body), `UpdateItem` (PATCH body), `ImageWrite(base64, mime)` (the PATCH body's `image`), `ImageInfo(url, thumbUrl, mime, size, width, height, updatedAt)` (`ItemDto.image`), `PathEntry`, `InventorySummary`, `MemberDto`, `InviteDto`, `InvitePreview`, `LookupMatch`, `LookupResponse`, `TrashEntry`, `UserDto`, `TokenDto`, `AuthResponse`, `RegisterResponse`, `ErrorBody`; apis `AuthApi`, `AccountApi`, `InventoriesApi`, `MembersApi`, `InvitesApi`, `ItemsApi`, `TrashApi`, `LookupApi`; models in `com.taldro.app.api.generated.models`. Every Kotlin block below is written with these names; where a value came from `ItemRepository.get` it is an `ItemDetail` (`detail.path`, `detail.toItem()` for the cache and the index — task 6). Step 1 greps the committed client and the PR records any name that still differs.

- Produces:
  - `package com.taldro.app.platform`: `expect suspend fun compressForUpload(bytes: ByteArray, maxEdge: Int, quality: Int): ByteArray` (Android actual applies EXIF orientation, scales the longest edge and re-encodes JPEG); `interface ImageSource { suspend fun capture(): ByteArray?; suspend fun pick(): ByteArray? }`; `@Composable expect fun rememberImageSource(): ImageSource`; Android: `class AndroidImageSource(context: Context, lifecycleOwnerProvider: () -> LifecycleOwner?, pickUri: suspend () -> Uri?) : ImageSource` (the provider answers the host Activity, the owner the preview binds to; `capture()` throws on a refusal and answers null only on a cancellation).
  - `package com.taldro.app.scan`: `@Composable expect fun CameraPreview(scanner: CodeScanner, modifier: Modifier = Modifier)`; Android: `class MlKitCodeScanner(context: Context, lifecycleOwnerProvider: () -> LifecycleOwner?, clock: AppClock = SystemClock) : CodeScanner` with `suspend fun bindPreview(surfaceProvider: Preview.SurfaceProvider)`, `fun unbindPreview()`, `fun refreshState()`, `fun onPermissionResult(granted: Boolean)`, `internal val permissionRequests: ReceiveChannel<Unit>`, `companion object { const val DEDUPE_MS = 1500L }`.
  - `package com.taldro.app.vm`: `data class PhotoUiState(itemId, item: ItemDto?, capturing: Boolean, pending: ByteArray?, busy: Boolean, canEdit: Boolean, error: TaldroError?, errorCode: String?, errorMessage: String?)`; `sealed interface PhotoEvent { data object Close : PhotoEvent }`; `class PhotoViewModel(itemId: String, capture: Boolean, items: ItemRepository, cache: ItemCache, active: ActiveInventory, haptics: Haptics, compress: suspend (ByteArray, Int, Int) -> ByteArray = { b, e, q -> compressForUpload(b, e, q) }) : ViewModel()` with `val state: StateFlow<PhotoUiState>`, `val events: SharedFlow<PhotoEvent>`, `fun refresh()`, `fun captured(bytes: ByteArray?)`, `fun captureFailed(failure: Throwable)`, `fun retake()`, `fun replace()`, `fun confirm()`, `fun delete()`, `fun dismissError()` and `companion object { MAX_EDGE = 2048; QUALITY = 85; RETRY_MAX_EDGE = 1536; RETRY_QUALITY = 70; MESSAGE_UNSUPPORTED; MESSAGE_TOO_LARGE_RETRY; MESSAGE_TOO_LARGE; MESSAGE_OFFLINE; MESSAGE_TIMEOUT; MESSAGE_CAPTURE_FAILED; ERROR_CODE_CAPTURE }` (the retry edge and all three of 6.7's 413/415 strings are the spec's, verbatim; the retry quality is this task's, because 6.7 names only the edge).
  - `package com.taldro.app.ui.screens`: `@Composable fun CameraPanel(scanner: CodeScanner, onCode: (ScannedTag) -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier)`; `@Composable fun PhotoScreen(viewModel: PhotoViewModel, imageSource: ImageSource, codeScanner: CodeScanner?, imageLoader: ImageLoader?, onClose: () -> Unit, modifier: Modifier = Modifier)` (the loader is nullable because `AppGraph.images` is — task 6 — and falls back to Coil's singleton, exactly as task 11's header does).
  - `package com.taldro.app.vm` (grown, task 7's class): `val codeScanner: CodeScanner?` and `fun submitScanned(tag: ScannedTag)`.
  - `package com.taldro.app.ui`: `Tags.SCAN_CAMERA_CLOSE`, `SCAN_TORCH`, `SCAN_CAMERA_PERMISSION`, `SCAN_CAMERA_SETTINGS`, `PHOTO_ROOT`, `PHOTO_PREVIEW`, `PHOTO_SHUTTER`, `PHOTO_PICK`, `PHOTO_CONFIRM`, `PHOTO_RETAKE`, `PHOTO_IMAGE`, `PHOTO_REPLACE`, `PHOTO_DELETE`, `PHOTO_CLOSE`, `PHOTO_PROGRESS`, `PHOTO_ERROR`, `PHOTO_ERROR_CODE`.
  - `package com.taldro.app.fake`: `class FakeImageSource(var captureBytes: ByteArray? = null, var pickBytes: ByteArray? = null) : ImageSource { val captures: Int; val picks: Int }`.
  - e2e: `app/e2e/flows/05-photo.yaml`, `09-qr-virtual-scene.yaml`; `seed.sh` renders `app/e2e/qr/<RUN_ID>.png` from `E2E_TAG_QR`; `run.sh` calls `set_scene_image` before pass 1 when flow 09 is selected.
  - Not produced here, on purpose: `KeepScreenOn` wiring for the camera (task 5 owns the seam, no screen in this task is spec'd to hold the screen awake), `TestTagAuditTest` coverage of `PhotoRoute` (task 14), iOS `AvFoundationCodeScanner` (spec 7.5); a `TagScanner` delegate over `CodeScanner` inside `CompositeTagScanner` — `arm()` reaches every delegate and app-scoped arming would then hold a CameraX session, and a lit privacy indicator, for the life of the app; it would also put `CompositeTagScanner` into the release build's scanner chain for the first time and force a `BuildHooks.tagScanner` signature change in both source sets. The camera is armed by composing a preview and by nothing else. `ITEM_TAG_CAMERA` is not added to this task's testTag step either: every `item.*` constant belongs to task 11's block and to `Tags.all`, so this task's element count is unchanged and the constant cannot escape `TagsTest`.

- [ ] **Step 1: Worktree, base check, SDK location**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-12-camera-photo -b app-12-camera-photo origin/main
cd .claude/worktrees/app-12-camera-photo
# ANDROID_HOME is not exported by any shell profile on this machine: make the SDK explicit for Gradle.
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > app/local.properties
export ANDROID_HOME="$HOME/Android/Sdk"
test -f app/shared/src/commonMain/kotlin/com/taldro/app/vm/ItemViewModel.kt &&
  test -f app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ItemScreen.kt &&
  test -f app/shared/src/commonMain/kotlin/com/taldro/app/scan/CodeScanner.kt &&
  test -f app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt &&
  echo "base ok: tasks 5, 6, 7, 8, 11 are on main" || echo "STOP: this task needs tasks 5 and 11 merged (Interfaces > Consumes)"
grep -n 'SCAN_CAMERA\|PHOTO_' app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt
grep -n 'openPhoto' app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ItemScreen.kt
grep -n 'PhotoRoute' app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt
grep -n 'ScanHost' app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt
grep -n 'codeScanner' app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt
grep -n 'foregroundActivity\|codeScanner' app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt
grep -n 'setImage\|removeImage' app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt
grep -n 'sdk = \[' app/shared/src/androidUnitTest/kotlin/com/taldro/app/auth/TokenStoreTest.kt
grep -n 'E2E_TAG_QR' app/e2e/seed.sh
grep -n 'optIn' app/shared/build.gradle.kts
grep -n 'backhandler' app/gradle/libs.versions.toml app/shared/build.gradle.kts
# qrencode 4.1.1 is already installed here (Debian package `qrencode`): this line is a guard, not an install.
command -v qrencode >/dev/null && echo "qrencode ok" || echo "STOP: qrencode is missing, apt install qrencode (flow 09 poster)"
```

Expected: `base ok: tasks 5, 6, 7, 8, 11 are on main`; `qrencode ok`. The greps decide nine things later steps need:
- `SCAN_CAMERA` exists (task 7's ThumbBar), `PHOTO_*` do not — step 5 adds only what is missing.
- `ItemScreen` calls `navigator.openPhoto(...)` from `item.addPhoto` and `item.image`; if it does not, step 12 gives `ItemHeader` an `onOpenPhoto` parameter and passes the call in from `ItemScreen`, where `navigator` and `vm` are in scope.
- `TaldroNavHost.kt` prints **no** `PhotoRoute` line: task 3 hosts one destination per graph and tasks 10, 11 and 13 add only their own, so `PhotoRoute` has no destination yet and step 12 **adds** the block after the `composable<ItemRoute>` task 11 added. If a `composable<PhotoRoute>` is already there, replace its body rather than adding a second one.
- `TaldroApp` maps routes to `ScanHost` with `else -> ScanHost.Inert`, so `PhotoRoute` is `Inert` (spec 11.5) and needs no change; if `PhotoRoute` is listed explicitly with another host, change that arm to `ScanHost.Inert`.
- `ScanViewModel` holds `private val codeScanner: CodeScanner?`; step 12 drops the `private`.
- `TokenStoreTest`'s `@Config(sdk = [...])` value; step 3 uses the same number so both Robolectric classes run on one emulated SDK.
- `build.gradle.kts` carries the module-wide `optIn.add("kotlin.time.ExperimentalTime")` task 2 put in the `compilerOptions { … }` block at the top of `kotlin { … }`. `MlKitCodeScanner` reads `clock.now().toEpochMilliseconds()`, which needs it; if the grep prints no `ExperimentalTime` line, put that one back into `compilerOptions { … }`. Task 4 adds `optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")` beside it, and those two are the whole block: task 8 opted the back handler in at its own call site with `@OptIn(ExperimentalComposeUiApi::class)` rather than module-wide (controller ruling N3), so no `androidx.compose.ui.ExperimentalComposeUiApi` entry is expected here. Step 11 writes the same annotation on `CameraPanel`, exactly as task 11 does on `ItemBackHandler`.
- `backhandler` must print twice: `compose-ui-backhandler = { module = "org.jetbrains.compose.ui:ui-backhandler", version.ref = "compose-multiplatform" }` in the catalog and `implementation(libs.compose.ui.backhandler)` in `commonMain.dependencies`. Task 8 adds both for the resolve sheet's own `BackHandler` and task 11 consumes them (controller ruling N3); `CameraPanel`'s Back is the third consumer, and this task adds neither line. If either is missing, task 8 and task 11 merged without it and `:shared:compileDebugKotlinAndroid` cannot compile `CameraPanel`: add exactly those two lines as this task's first commit, `build(app): ui-backhandler for the common BackHandler`, and name it in the PR body — word for word what task 11's step 1 says, so whichever task meets the gap repairs it the same way. See "Plan defects found" 9.
- `seed.sh` defines `E2E_TAG_QR` as a top-level variable beside `RUN_ID` and `OUT_DIR` (spec 9.5 fixture table, task 3), tags the `e2e qr` item with it and writes it into both env files. If the grep prints nothing, **stop**: the fixture belongs to task 3's `seed.sh`, not here — see "Plan defects found" 4.

Boot the AVD now so the gate does not wait for it:

```bash
"$ANDROID_HOME/emulator/emulator" -avd taldro-e2e -no-window -no-audio -no-boot-anim \
  -gpu swiftshader_indirect -camera-back virtualscene >/tmp/taldro-avd.log 2>&1 &
```

- [ ] **Step 2: Dependencies**

In `app/gradle/libs.versions.toml`, add to `[versions]` next to `androidx-test` (the block is grouped by subsystem, not sorted):

```toml
androidx-exifinterface = "1.4.1"
```

and to `[libraries]`, next to the other `androidx-*` entries:

```toml
androidx-exifinterface = { module = "androidx.exifinterface:exifinterface", version.ref = "androidx-exifinterface" }
```

`compressForUpload` reads EXIF orientation from in-memory bytes. `android.media.ExifInterface` is native-backed and does not run under Robolectric; the AndroidX one is pure Java and does.

`CameraPanel`'s Back goes through `androidx.compose.ui.backhandler.BackHandler`, Compose Multiplatform's common back handler. Its artifact is already here: task 8 added the catalog alias and the `commonMain` dependency for the resolve sheet (step 1's grep proved it), so this task adds no build line for it.

In `app/shared/build.gradle.kts`, add one line to `commonMain.dependencies`:

```kotlin
            // ByteArray.decodeToImageBitmap() renders the just-captured JPEG before it is uploaded.
            implementation(compose.components.resources)
```

and inside the existing `androidMain.dependencies { … }` — task 2 created it for `ktor-client-okhttp`, and tasks 3 and 5 added to it, `libs.androidx.activity.compose` among them — add:

```kotlin
            implementation(libs.bundles.camerax)
            implementation(libs.mlkit.barcode.scanning)
            implementation(libs.androidx.exifinterface)
```

Run: `cd app && ./gradlew --no-daemon :shared:dependencies --configuration debugRuntimeClasspath | grep -E 'camera|barcode|exifinterface|backhandler'`

Expected: `androidx.camera:camera-core:1.5.0`, `camera-camera2`, `camera-lifecycle`, `camera-view`, `com.google.mlkit:barcode-scanning:17.3.0`, `androidx.exifinterface:exifinterface:1.4.1`, and — from task 8's line, unchanged by this task — `org.jetbrains.compose.ui:ui-backhandler:1.9.0` with `ui-backhandler-android-debug:1.9.0` under it. That last pair is what makes `androidx.compose.ui.backhandler.BackHandler` resolve on Android; if it is absent, step 1's repair commit was skipped — make it now, before going on.

- [ ] **Step 3: Failing tests**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeImageSource.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.platform.ImageSource

/** The `ImageSource` seam without a camera: `PhotoScreen` is driven by Maestro, `PhotoViewModel` by this. */
class FakeImageSource(
    var captureBytes: ByteArray? = null,
    var pickBytes: ByteArray? = null,
) : ImageSource {
    var captures: Int = 0
        private set
    var picks: Int = 0
        private set

    override suspend fun capture(): ByteArray? {
        captures++
        return captureBytes
    }

    override suspend fun pick(): ByteArray? {
        picks++
        return pickBytes
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/PhotoViewModelTest.kt`:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoViewModelTest {

    /** Called with the edge before every compression, so a test can read the state between the two attempts. */
    private var onCompress: (Int) -> Unit = {}

    /** The compressor seam records its arguments in the bytes, so a recorded body says how it was compressed. */
    private val markerCompressor: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
        onCompress(edge)
        "$edge:$quality:${bytes.decodeToString()}".encodeToByteArray()
    }

    private fun photoTest(body: suspend TestScope.(TestGraph, String) -> Unit) = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        try {
            val graph = TestGraph(scheduler = testScheduler)
            val owner = graph.server.addUser("owner@taldro.test")
            val seeded = graph.server.seedInventory(owner)
            graph.signedIn(owner, seeded.inventory.id)
            advanceUntilIdle()
            body(graph, seeded.itemA.id)
        } finally {
            Dispatchers.resetMain()
        }
    }

    private fun viewModelFor(graph: TestGraph, itemId: String, capture: Boolean) = PhotoViewModel(
        itemId = itemId,
        capture = capture,
        items = graph.items,
        cache = graph.cache,
        active = graph.active,
        haptics = graph.haptics,
        compress = markerCompressor,
    )

    @OptIn(ExperimentalEncodingApi::class)
    private fun sentImage(recorded: FakeTaldroServer.Recorded): String {
        val image = recorded.body!!.jsonObject["image"]!!.jsonObject
        assertEquals("image/jpeg", image["mime"]!!.jsonPrimitive.content)
        return Base64.decode(image["base64"]!!.jsonPrimitive.content).decodeToString()
    }

    @Test
    fun confirmUploadsTheCompressedCaptureWithOnePatch() = photoTest { graph, itemId ->
        val vm = viewModelFor(graph, itemId, capture = true)
        advanceUntilIdle()
        graph.server.clearRequests()

        vm.captured("raw".encodeToByteArray())
        vm.confirm()
        advanceUntilIdle()

        val patches = graph.server.requests.filter { it.method == "PATCH" }
        assertEquals(1, patches.size)
        assertEquals("2048:85:raw", sentImage(patches[0]))
        assertNull(vm.state.value.error)
        assertNull(vm.state.value.pending)
        assertFalse(vm.state.value.capturing)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun aPayloadTooLargeIsRetriedOnceAtASmallerEdge() = photoTest { graph, itemId ->
        val vm = viewModelFor(graph, itemId, capture = true)
        advanceUntilIdle()
        graph.server.clearRequests()
        graph.server.fail("PATCH", "/inventories/", 413, "payload_too_large", times = 1)

        // The seam runs between the 413 and the second PATCH, so it observes the in-flight banner (6.7).
        var whileRetrying: String? = null
        onCompress = { edge ->
            if (edge == PhotoViewModel.RETRY_MAX_EDGE) whileRetrying = vm.state.value.errorMessage
        }

        vm.captured("raw".encodeToByteArray())
        vm.confirm()
        advanceUntilIdle()

        val patches = graph.server.requests.filter { it.method == "PATCH" }
        assertEquals(2, patches.size)
        assertEquals("2048:85:raw", sentImage(patches[0]))
        assertEquals("1536:70:raw", sentImage(patches[1]))
        assertEquals(PhotoViewModel.MESSAGE_TOO_LARGE_RETRY, whileRetrying)
        assertNull(vm.state.value.error)
        // The banner the retry raised is gone once the retry lands: only a failure leaves one behind.
        assertNull(vm.state.value.errorMessage)
        assertFalse(vm.state.value.capturing)
    }

    @Test
    fun aSecondPayloadTooLargeStopsAndKeepsTheCapture() = photoTest { graph, itemId ->
        val vm = viewModelFor(graph, itemId, capture = true)
        advanceUntilIdle()
        graph.server.clearRequests()
        graph.server.fail("PATCH", "/inventories/", 413, "payload_too_large", times = 2)

        vm.captured("raw".encodeToByteArray())
        vm.confirm()
        advanceUntilIdle()

        assertEquals(2, graph.server.requests.count { it.method == "PATCH" })
        assertEquals("payload_too_large", vm.state.value.error?.code)
        assertEquals(PhotoViewModel.MESSAGE_TOO_LARGE, vm.state.value.errorMessage)
        assertTrue(vm.state.value.capturing)
        assertEquals("raw", vm.state.value.pending?.decodeToString())
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun anUnsupportedMediaTypeIsNotRetriedAndNamesTheFormat() = photoTest { graph, itemId ->
        val vm = viewModelFor(graph, itemId, capture = true)
        advanceUntilIdle()
        graph.server.clearRequests()
        graph.server.fail("PATCH", "/inventories/", 415, "unsupported_media_type", times = 1)

        vm.captured("raw".encodeToByteArray())
        vm.confirm()
        advanceUntilIdle()

        assertEquals(1, graph.server.requests.count { it.method == "PATCH" })
        assertEquals("unsupported_media_type", vm.state.value.error?.code)
        assertEquals(PhotoViewModel.MESSAGE_UNSUPPORTED, vm.state.value.errorMessage)
    }

    @Test
    fun deleteSendsImageAsAnExplicitJsonNull() = photoTest { graph, itemId ->
        val vm = viewModelFor(graph, itemId, capture = false)
        advanceUntilIdle()
        graph.server.clearRequests()

        vm.delete()
        advanceUntilIdle()

        val patch = graph.server.requests.single { it.method == "PATCH" }
        val body = patch.body!!.jsonObject
        assertEquals(setOf("image"), body.keys)
        assertEquals(JsonNull, body["image"])
        assertNull(vm.state.value.error)
    }

    @Test
    fun aCancelledCaptureChangesNothing() = photoTest { graph, itemId ->
        val vm = viewModelFor(graph, itemId, capture = true)
        advanceUntilIdle()
        graph.server.clearRequests()

        vm.captured(null)
        vm.confirm()
        advanceUntilIdle()

        assertEquals(0, graph.server.requests.count { it.method == "PATCH" })
        assertTrue(vm.state.value.capturing)
        assertNull(vm.state.value.pending)
    }

    /** A refusal from the camera is not a cancellation: it names a code, and the shutter stays. */
    @Test
    fun aRefusedCaptureShowsAnErrorCodeAndSendsNothing() = photoTest { graph, itemId ->
        val vm = viewModelFor(graph, itemId, capture = true)
        advanceUntilIdle()
        graph.server.clearRequests()

        vm.captureFailed(IllegalStateException("camera is in use"))
        advanceUntilIdle()

        assertEquals(0, graph.server.requests.count { it.method == "PATCH" })
        assertEquals(PhotoViewModel.ERROR_CODE_CAPTURE, vm.state.value.errorCode)
        assertEquals(PhotoViewModel.MESSAGE_CAPTURE_FAILED, vm.state.value.errorMessage)
        assertNull(vm.state.value.error)
        assertNull(vm.state.value.pending)
        assertTrue(vm.state.value.capturing)
    }
}
```

Create `app/shared/src/androidUnitTest/kotlin/com/taldro/app/platform/ImageCompressTest.kt`:

```kotlin
package com.taldro.app.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ImageCompressTest {

    /** A gradient, not a flat colour: a flat JPEG compresses to nothing and the size case would prove nothing. */
    private fun jpeg(width: Int, height: Int, quality: Int = 95): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        for (x in 0 until width step 4) {
            for (y in 0 until height step 4) {
                bitmap.setPixel(x, y, (0xFF shl 24) or ((x * 7) and 0xFF shl 16) or ((y * 13) and 0xFF shl 8) or 0x40)
            }
        }
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    private fun withOrientation(bytes: ByteArray, orientation: Int): ByteArray {
        val file = File.createTempFile("taldro-exif", ".jpg")
        file.writeBytes(bytes)
        ExifInterface(file.absolutePath).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
            saveAttributes()
        }
        val stamped = file.readBytes()
        file.delete()
        return stamped
    }

    private fun bounds(bytes: ByteArray): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        return options.outWidth to options.outHeight
    }

    @Test
    fun scalesTheLongestEdgeTo2048() = runTest {
        val (width, height) = bounds(compressForUpload(jpeg(3000, 2000), 2048, 85))
        assertEquals(2048, max(width, height))
        assertEquals(1365, height)
        assertEquals(2048, width)
    }

    @Test
    fun leavesASmallImageAtItsOwnSize() = runTest {
        val (width, height) = bounds(compressForUpload(jpeg(800, 600), 2048, 85))
        assertEquals(800, width)
        assertEquals(600, height)
    }

    @Test
    fun appliesExifOrientationAndClearsTheTag() = runTest {
        val landscapeTaggedPortrait = withOrientation(jpeg(1200, 600), ExifInterface.ORIENTATION_ROTATE_90)
        val out = compressForUpload(landscapeTaggedPortrait, 2048, 85)

        val (width, height) = bounds(out)
        assertEquals(600, width)
        assertEquals(1200, height)
        // The rotation is in the pixels now, so nothing in the file may ask a viewer to rotate or flip again.
        // A JPEG with no orientation tag reads as ORIENTATION_UNDEFINED (0), not NORMAL: ExifInterface fills it in.
        val exif = ExifInterface(ByteArrayInputStream(out))
        assertEquals(0, exif.rotationDegrees)
        assertFalse(exif.isFlipped)
    }

    @Test
    fun staysUnderTwoMegabytes() = runTest {
        val out = compressForUpload(jpeg(4000, 3000, quality = 100), 2048, 85)
        assertTrue(out.size < 2 * 1024 * 1024, "compressed to ${out.size} bytes")
    }
}
```

- [ ] **Step 4: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.vm.PhotoViewModelTest' --tests 'com.taldro.app.platform.ImageCompressTest'
```

Expected: `:shared:compileDebugUnitTestKotlinAndroid` fails, because the seams do not exist yet. The first error of each file, in the order the compiler prints them (each file reports more after it):

```
e: .../androidUnitTest/kotlin/com/taldro/app/platform/ImageCompressTest.kt:59:38 Unresolved reference 'compressForUpload'.
e: .../commonTest/kotlin/com/taldro/app/fake/FakeImageSource.kt:3:32 Unresolved reference 'ImageSource'.
e: .../commonTest/kotlin/com/taldro/app/vm/PhotoViewModelTest.kt:49:84 Unresolved reference 'PhotoViewModel'.
```

- [ ] **Step 5: testTags**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, add to `object Tags` every constant step 1's grep did **not** find (`SCAN_CAMERA` belongs to task 7's ThumbBar and is expected to be there already), and append each new name to `Tags.all`:

```kotlin
    // Scan camera mode (spec 4.3, task 12)
    const val SCAN_CAMERA_CLOSE = "scan.cameraClose"
    const val SCAN_TORCH = "scan.torch"
    const val SCAN_CAMERA_PERMISSION = "scan.cameraPermission"
    const val SCAN_CAMERA_SETTINGS = "scan.cameraSettings"

    // Photo (spec 4.6, task 12)
    const val PHOTO_ROOT = "photo.root"
    const val PHOTO_PREVIEW = "photo.preview"
    const val PHOTO_SHUTTER = "photo.shutter"
    const val PHOTO_PICK = "photo.pick"
    const val PHOTO_CONFIRM = "photo.confirm"
    const val PHOTO_RETAKE = "photo.retake"
    const val PHOTO_IMAGE = "photo.image"
    const val PHOTO_REPLACE = "photo.replace"
    const val PHOTO_DELETE = "photo.delete"
    const val PHOTO_CLOSE = "photo.close"
    const val PHOTO_PROGRESS = "photo.progress"
    const val PHOTO_ERROR = "photo.error"
    const val PHOTO_ERROR_CODE = "photo.errorCode"
```

Run: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid`

Expected: `BUILD SUCCESSFUL`. `TagsTest` cannot run yet, and `--tests 'com.taldro.app.ui.TagsTest'` would not make it: `--tests` filters execution, not compilation, so `:shared:testDebugUnitTest` still compiles the whole `commonTest` source set, step 3's two files included, and those compile only once `ImageSource` (step 6) and `PhotoViewModel` (step 10) exist. `TagsTest` — task 1's convention, uniqueness and root/state cases plus task 8's — checks the 17 new constants with the whole suite in step 13.

- [ ] **Step 6: The commonMain seams**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ImageCompress.kt`:

```kotlin
package com.taldro.app.platform

/**
 * Applies EXIF orientation, scales the longest edge down to `maxEdge` (never up) and re-encodes JPEG at
 * `quality` (spec 6.5). The result is what `ItemRepository.setImage` base64-encodes; the API decodes it,
 * rejects anything over the configured limit with 413 and anything that is not JPEG or PNG with 415 — WebP is
 * sniffed and then refused, even though `image` can decode it (`api/src/images/decode.rs`).
 */
expect suspend fun compressForUpload(bytes: ByteArray, maxEdge: Int, quality: Int): ByteArray
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/ImageSource.kt`:

```kotlin
package com.taldro.app.platform

import androidx.compose.runtime.Composable

/** Where the bytes of a new photo come from. Both functions answer null when the user cancelled. */
interface ImageSource {
    suspend fun capture(): ByteArray?
    suspend fun pick(): ByteArray?
}

/** Android: CameraX `ImageCapture` for `capture()`, `PickVisualMedia` for `pick()` (spec 7.4). */
@Composable
expect fun rememberImageSource(): ImageSource
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/CameraPreview.kt`:

```kotlin
package com.taldro.app.scan

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The live camera surface (spec 7.2). It also owns the camera-permission request: the Android actual
 * launches `ActivityResultContracts.RequestPermission` for every `CodeScanner.requestPermission()` call,
 * so it is composed in camera mode even while the permission panel covers it.
 */
@Composable
expect fun CameraPreview(scanner: CodeScanner, modifier: Modifier = Modifier)
```

Create the three iOS stubs: without an `actual` for each new `expect`, the Apple compile the CI `app` job runs (`:shared:compileKotlinIosArm64`, `:shared:compileKotlinIosSimulatorArm64`) fails with *Expected … has no actual declaration*. Spec 7.5 replaces them with the rest of `iosMain` when the port starts.

`app/shared/src/iosMain/kotlin/com/taldro/app/platform/ImageCompress.ios.kt`:

```kotlin
package com.taldro.app.platform

actual suspend fun compressForUpload(bytes: ByteArray, maxEdge: Int, quality: Int): ByteArray =
    error("compressForUpload arrives with the iOS port over UIImage (spec 7.5); bytes=${bytes.size}")
```

`app/shared/src/iosMain/kotlin/com/taldro/app/platform/ImageSource.ios.kt`:

```kotlin
package com.taldro.app.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

private object NoImageSource : ImageSource {
    override suspend fun capture(): ByteArray? = null
    override suspend fun pick(): ByteArray? = null
}

/** v1 has no iOS camera or picker (spec 7.5); both answers are "cancelled". */
@Composable
actual fun rememberImageSource(): ImageSource = remember { NoImageSource }
```

`app/shared/src/iosMain/kotlin/com/taldro/app/scan/CameraPreview.ios.kt`:

```kotlin
package com.taldro.app.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** `AVCaptureVideoPreviewLayer` in a `UIKitView` arrives with the iOS port (spec 7.5). */
@Composable
actual fun CameraPreview(scanner: CodeScanner, modifier: Modifier) {
    Box(modifier)
}
```

- [ ] **Step 7: The Android image compressor**

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/ImageCompress.android.kt`:

```kotlin
package com.taldro.app.platform

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

actual suspend fun compressForUpload(bytes: ByteArray, maxEdge: Int, quality: Int): ByteArray =
    withContext(Dispatchers.Default) {
        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            ?: error("compressForUpload: those ${bytes.size} bytes are not a decodable image")
        val oriented = applyOrientation(decoded, orientationOf(bytes))
        val scaled = scaleToEdge(oriented, maxEdge)
        val out = ByteArrayOutputStream(bytes.size)
        scaled.compress(Bitmap.CompressFormat.JPEG, quality, out)
        // The orientation is baked into the pixels now, so the re-encoded JPEG carries no EXIF at all.
        if (scaled !== oriented) scaled.recycle()
        if (oriented !== decoded) oriented.recycle()
        decoded.recycle()
        out.toByteArray()
    }

private fun orientationOf(bytes: ByteArray): Int =
    ExifInterface(ByteArrayInputStream(bytes))
        .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)

private fun applyOrientation(source: Bitmap, orientation: Int): Bitmap {
    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.setScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.setRotate(90f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.setRotate(270f)
            matrix.postScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(270f)
        else -> return source
    }
    return Bitmap.createBitmap(source, 0, 0, source.width, source.height, matrix, true)
}

private fun scaleToEdge(source: Bitmap, maxEdge: Int): Bitmap {
    val longest = max(source.width, source.height)
    if (longest <= maxEdge) return source
    val ratio = maxEdge.toFloat() / longest
    val width = (source.width * ratio).roundToInt().coerceAtLeast(1)
    val height = (source.height * ratio).roundToInt().coerceAtLeast(1)
    return Bitmap.createScaledBitmap(source, width, height, true)
}
```

Nothing runs yet. `androidMain` compiles once all three of step 6's `expect`s have their Android `actual`, at the end of step 9, and `ImageCompressTest` runs in step 10: it shares one test compilation with `PhotoViewModelTest`, which cannot compile before `PhotoViewModel` exists.

- [ ] **Step 8: MlKitCodeScanner and CameraPreview**

Create `app/shared/src/androidMain/kotlin/com/taldro/app/scan/MlKitCodeScanner.kt`:

```kotlin
package com.taldro.app.scan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/**
 * CameraX preview + analysis bound to ML Kit, QR only (spec 7.2). One instance per process, built by
 * `TaldroApplication`; `CameraPreview` binds the preview use case through it and answers its permission
 * requests, `CameraPanel` collects `codes`, and `AndroidImageSource` binds an `ImageCapture` beside it.
 */
class MlKitCodeScanner(
    private val context: Context,
    private val lifecycleOwnerProvider: () -> LifecycleOwner?,
    private val clock: AppClock = SystemClock,
) : CodeScanner {

    private val stateFlow = MutableStateFlow<CodeScannerState>(CodeScannerState.PermissionRequired)
    override val state: StateFlow<CodeScannerState> = stateFlow.asStateFlow()

    private val torchFlow = MutableStateFlow(false)
    override val torchAvailable: StateFlow<Boolean> = torchFlow.asStateFlow()

    private val permissionChannel = Channel<Unit>(Channel.BUFFERED)

    /** Read by `CameraPreview`, which owns the `RequestPermission` launcher. */
    internal val permissionRequests: ReceiveChannel<Unit> = permissionChannel

    private var pendingPermission: CompletableDeferred<Boolean>? = null
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var camera: Camera? = null

    init {
        refreshState()
    }

    /** Re-reads the hardware and the permission; called when the camera surface resumes. */
    fun refreshState() {
        stateFlow.value = when {
            !hasCamera() -> CodeScannerState.NoCamera
            granted() -> if (stateFlow.value == CodeScannerState.Active) {
                CodeScannerState.Active
            } else {
                CodeScannerState.Ready
            }
            stateFlow.value == CodeScannerState.PermissionDenied -> CodeScannerState.PermissionDenied
            else -> CodeScannerState.PermissionRequired
        }
    }

    override suspend fun requestPermission(): Boolean {
        if (granted()) {
            refreshState()
            return true
        }
        val answer = CompletableDeferred<Boolean>()
        pendingPermission = answer
        permissionChannel.send(Unit)
        return answer.await()
    }

    /** Called by `CameraPreview`'s permission launcher. */
    fun onPermissionResult(granted: Boolean) {
        stateFlow.value = if (granted) CodeScannerState.Ready else CodeScannerState.PermissionDenied
        pendingPermission?.complete(granted)
        pendingPermission = null
    }

    override fun setTorch(on: Boolean) {
        camera?.cameraControl?.enableTorch(on)
    }

    /** Binds the preview use case to the process-singleton provider; `PreviewView` supplies the surface. */
    suspend fun bindPreview(surfaceProvider: Preview.SurfaceProvider) {
        val owner = lifecycleOwnerProvider() ?: return
        if (!granted()) return
        val cameraProvider = ProcessCameraProvider.awaitInstance(context)
        provider = cameraProvider
        withContext(Dispatchers.Main) {
            preview?.let { cameraProvider.unbind(it) }
            val useCase = Preview.Builder().build()
            useCase.surfaceProvider = surfaceProvider
            preview = useCase
            val bound = cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, useCase)
            camera = bound
            torchFlow.value = bound.cameraInfo.hasFlashUnit()
            stateFlow.value = CodeScannerState.Active
        }
    }

    fun unbindPreview() {
        val useCase = preview ?: return
        val cameraProvider = provider
        preview = null
        camera = null
        torchFlow.value = false
        ContextCompat.getMainExecutor(context).execute { cameraProvider?.unbind(useCase) }
        stateFlow.value = if (granted()) CodeScannerState.Ready else CodeScannerState.PermissionRequired
    }

    override val codes: Flow<ScannedTag> = callbackFlow {
        val owner = lifecycleOwnerProvider()
        if (owner == null || !granted()) {
            close()
            return@callbackFlow
        }
        val cameraProvider = ProcessCameraProvider.awaitInstance(context)
        provider = cameraProvider
        val analysis = ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .build()
        val barcodes = BarcodeScanning.getClient(
            BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build(),
        )
        val lastSeen = HashMap<String, Long>()
        analysis.setAnalyzer(ContextCompat.getMainExecutor(context)) { proxy ->
            analyse(proxy, barcodes, lastSeen) { trySend(it) }
        }
        withContext(Dispatchers.Main) {
            cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, analysis)
        }
        awaitClose {
            analysis.clearAnalyzer()
            barcodes.close()
            ContextCompat.getMainExecutor(context).execute { cameraProvider.unbind(analysis) }
        }
    }

    @OptIn(ExperimentalGetImage::class)
    private fun analyse(
        proxy: ImageProxy,
        barcodes: BarcodeScanner,
        lastSeen: MutableMap<String, Long>,
        emit: (ScannedTag) -> Unit,
    ) {
        val image = proxy.image
        if (image == null) {
            proxy.close()
            return
        }
        barcodes.process(InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees))
            .addOnSuccessListener { found ->
                val at = clock.now()
                val now = at.toEpochMilliseconds()
                found.forEach { code ->
                    val value = code.rawValue
                    if (value != null && now - (lastSeen[value] ?: 0L) >= DEDUPE_MS) {
                        lastSeen[value] = now
                        emit(ScannedTag(value, ScanSource.QR, at))
                    }
                }
            }
            .addOnCompleteListener { proxy.close() }
    }

    private fun hasCamera(): Boolean =
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    private fun granted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        /** Spec 7.2: at most one emission per payload per 1500 ms. */
        const val DEDUPE_MS = 1500L
    }
}
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/scan/CameraPreview.android.kt`:

```kotlin
package com.taldro.app.scan

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.receiveAsFlow

@Composable
actual fun CameraPreview(scanner: CodeScanner, modifier: Modifier) {
    val mlKit = scanner as? MlKitCodeScanner
    if (mlKit == null) {
        Box(modifier)
        return
    }
    val context = LocalContext.current
    val state by mlKit.state.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        mlKit.onPermissionResult(granted)
    }
    // Spec 7.2: the permission request lives here, so it works whatever panel is drawn over the surface.
    LaunchedEffect(mlKit) {
        mlKit.refreshState()
        mlKit.permissionRequests.receiveAsFlow().collect {
            launcher.launch(Manifest.permission.CAMERA)
        }
    }
    if (state == CodeScannerState.NoCamera || state == CodeScannerState.PermissionRequired ||
        state == CodeScannerState.PermissionDenied
    ) {
        Box(modifier)
        return
    }
    // COMPATIBLE renders under the emulator's swiftshader (spec 7.2).
    val previewView = remember(context) {
        PreviewView(context).apply {
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    LaunchedEffect(previewView, state) {
        mlKit.bindPreview(previewView.surfaceProvider)
    }
    DisposableEffect(mlKit) {
        onDispose { mlKit.unbindPreview() }
    }
    AndroidView(factory = { previewView }, modifier = modifier)
}
```

- [ ] **Step 9: The Android image source**

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/ImageSource.android.kt`:

```kotlin
package com.taldro.app.platform

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * `capture()` binds its own `ImageCapture` use case to the process-singleton `ProcessCameraProvider` and to
 * **the host Activity** — the very `LifecycleOwner` `TaldroApplication` hands `MlKitCodeScanner`, so the
 * use case joins the `LifecycleCamera` the preview is already bound to and `Photo` takes the picture
 * through the open CameraX session (spec 7.2). `LocalLifecycleOwner` must not be used here: inside a
 * `NavHost` destination it is the `NavBackStackEntry`, a second owner, and CameraX keeps at most one
 * `LifecycleCamera` active — binding to it would suspend the preview instead of sharing its session.
 *
 * Answers: bytes on success, `null` only when the user cancelled (the picker), and a throw when the camera
 * or the picker refused. `PhotoScreen` turns that throw into `photo.error` / `photo.errorCode`; a silent
 * `null` would be indistinguishable from a cancellation and would leave the screen looking idle.
 */
class AndroidImageSource(
    private val context: Context,
    private val lifecycleOwnerProvider: () -> LifecycleOwner?,
    private val pickUri: suspend () -> Uri?,
) : ImageSource {

    override suspend fun capture(): ByteArray? {
        val owner = lifecycleOwnerProvider()
            ?: error("capture(): no foreground Activity to bind the CameraX session to")
        val provider = ProcessCameraProvider.awaitInstance(context)
        val capture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
        return try {
            // Throws IllegalArgumentException (use cases the camera cannot combine) or IllegalStateException
            // (no camera, no permission, destroyed owner). Both are refusals the screen must show.
            withContext(Dispatchers.Main) {
                provider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, capture)
            }
            takePicture(capture)
        } finally {
            // Unbinding only this use case leaves the preview bound; NonCancellable so leaving the screen
            // mid-shot still releases it.
            withContext(NonCancellable + Dispatchers.Main) { provider.unbind(capture) }
        }
    }

    override suspend fun pick(): ByteArray? {
        val uri = pickUri() ?: return null
        return withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("pick(): the picked image could not be opened")
        }
    }

    private suspend fun takePicture(capture: ImageCapture): ByteArray =
        suspendCancellableCoroutine { continuation ->
            capture.takePicture(
                ContextCompat.getMainExecutor(context),
                object : ImageCapture.OnImageCapturedCallback() {
                    override fun onCaptureSuccess(image: ImageProxy) {
                        val buffer = image.planes[0].buffer
                        val bytes = ByteArray(buffer.remaining())
                        buffer.get(bytes)
                        image.close()
                        continuation.resume(bytes)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        continuation.resumeWithException(exception)
                    }
                },
            )
        }
}

/** The Activity under the composition: `MainActivity`, which is what `foregroundActivity` also returns. */
private tailrec fun Context.hostActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.hostActivity()
    else -> null
}

@Composable
actual fun rememberImageSource(): ImageSource {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<CompletableDeferred<Uri?>>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        pending[0]?.complete(uri)
        pending[0] = null
    }
    return remember(context) {
        AndroidImageSource(context, { context.hostActivity() }) {
            val answer = CompletableDeferred<Uri?>()
            pending[0] = answer
            launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            answer.await()
        }
    }
}
```

`hostActivity()` and `TaldroApplication`'s `foregroundActivity` resolve to the same `MainActivity` instance (one
Activity, `launchMode="singleTask"`), and that shared owner is what makes this one CameraX session rather than
two: `bindToLifecycle` with a second owner makes the newest `LifecycleCamera` the active one and suspends the
preview's. Sanity check on the emulator during step 16: while `photo.shutter` is tapped the preview must keep
running, and `logcat` must show no `CameraUseCaseAdapter` rebind for a second owner.

Run: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid`

Expected: `BUILD SUCCESSFUL` — the first build in which each of step 6's three `expect`s has its Android `actual` (steps 7, 8 and 9), so the first that compiles this task's `androidMain` code.

- [ ] **Step 10: PhotoViewModel**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/PhotoViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.cache.ItemCache
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.platform.compressForUpload
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * `pending` holds the bytes the user just captured or picked, before **Confirm**. Its equality is identity,
 * which is what a StateFlow of a new capture wants: two different shots are never equal.
 *
 * `errorCode` is what `photo.errorCode` renders. It is the API `code` of `error` for a failed write, and a
 * client-side code with no `error` when the camera or the picker refused — the global testTag rule wants a
 * code beside every `*.error` node, and a refusal has no envelope to take one from. The same pair carries
 * 6.7's in-flight 413 notice while the smaller re-send runs: the code `payload_too_large` with `error` still
 * null, because at that point nothing has failed.
 */
data class PhotoUiState(
    val itemId: String,
    val item: ItemDto? = null,
    val capturing: Boolean = true,
    val pending: ByteArray? = null,
    val busy: Boolean = false,
    val canEdit: Boolean = false,
    val error: TaldroError? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
)

sealed interface PhotoEvent {
    /** The write finished: `Photo` pops and `Item`'s ON_RESUME refresh renders the new image (spec 4.5). */
    data object Close : PhotoEvent
}

@Suppress("LongParameterList") // The route's two arguments, four collaborators and the compressor seam: seven.
class PhotoViewModel(
    private val itemId: String,
    capture: Boolean,
    private val items: ItemRepository,
    private val cache: ItemCache,
    private val active: ActiveInventory,
    private val haptics: Haptics,
    private val compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
        compressForUpload(bytes, edge, quality)
    },
) : ViewModel() {

    private val mutable = MutableStateFlow(
        PhotoUiState(itemId = itemId, item = cache.get(itemId), capturing = capture, canEdit = canEdit()),
    )
    val state: StateFlow<PhotoUiState> = mutable.asStateFlow()

    private val mutableEvents = MutableSharedFlow<PhotoEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<PhotoEvent> = mutableEvents.asSharedFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            // `get` answers `ItemDetail` — the item's fields flattened plus `path`, which this screen does
            // not render; `toItem()` is task 6's field-by-field copy into the `ItemDto` the state holds.
            when (val result = items.get(itemId)) {
                is ApiResult.Ok -> mutable.update {
                    it.copy(item = result.value.toItem(), canEdit = canEdit()).cleared()
                }
                is ApiResult.Err -> mutable.update { it.failed(result.error) }
            }
        }
    }

    fun captured(bytes: ByteArray?) {
        if (bytes == null) return
        mutable.update { it.copy(pending = bytes).cleared() }
    }

    /**
     * The camera or the picker refused — no bytes, and not the user cancelling either (`captured(null)`).
     * `failure` is the platform exception the seam threw; the banner shows curated copy and the machine
     * half goes to `photo.errorCode`. Nothing was sent, so nothing is retried: the shutter stays put.
     */
    @Suppress("UnusedParameter") // The seam hands the failure over; the banner never shows its text.
    fun captureFailed(failure: Throwable) {
        haptics.play(Feedback.ERROR)
        mutable.update {
            it.copy(
                busy = false,
                error = null,
                errorCode = ERROR_CODE_CAPTURE,
                errorMessage = MESSAGE_CAPTURE_FAILED,
            )
        }
    }

    fun retake() = mutable.update { it.copy(pending = null).cleared() }

    fun replace() = mutable.update { it.copy(capturing = true, pending = null).cleared() }

    fun dismissError() = mutable.update { it.cleared() }

    /**
     * 6.5: JPEG at 2048 px / q85. 6.7: one 413 raises the banner "Photo is too big — retrying smaller" and
     * is re-sent once at 1536 px / q70; a second 413 is a failure, and there is never a third attempt. The
     * API's 413 is a body-size limit rather than a pixel one — its 8-megapixel budget sits well above a
     * 2048 px upload — so the retry earns its keep by being fewer bytes, not by being fewer pixels.
     */
    fun confirm() {
        val bytes = mutable.value.pending ?: return
        if (mutable.value.busy) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true).cleared() }
            val first = items.setImage(itemId, compress(bytes, MAX_EDGE, QUALITY))
            val result = if (first is ApiResult.Err && first.error is TaldroError.PayloadTooLarge) {
                // The banner goes up before the re-encode, so the second wait is explained while it happens.
                mutable.update { it.retrying(first.error) }
                items.setImage(itemId, compress(bytes, RETRY_MAX_EDGE, RETRY_QUALITY))
            } else {
                first
            }
            finish(result, Feedback.ADDED)
        }
    }

    /** `removeImage` sends `{"image": null}` as an explicit null (6.1, 6.5). */
    fun delete() {
        if (mutable.value.busy) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true).cleared() }
            finish(items.removeImage(itemId), Feedback.NEUTRAL)
        }
    }

    private fun finish(result: ApiResult<ItemDto>, success: Feedback) {
        when (result) {
            is ApiResult.Ok -> {
                haptics.play(success)
                mutable.update {
                    // `cleared()` because a retried write leaves 6.7's in-flight banner up behind it.
                    it.copy(item = result.value, pending = null, capturing = false, busy = false).cleared()
                }
                mutableEvents.tryEmit(PhotoEvent.Close)
            }
            is ApiResult.Err -> {
                haptics.play(Feedback.ERROR)
                mutable.update { it.failed(result.error) }
            }
        }
    }

    private fun PhotoUiState.cleared() = copy(error = null, errorCode = null, errorMessage = null)

    /** 6.7: the first 413 is not a failure yet — `error` stays null and `busy` stays up while it is re-sent. */
    private fun PhotoUiState.retrying(failure: TaldroError) =
        copy(busy = true, error = null, errorCode = failure.code, errorMessage = MESSAGE_TOO_LARGE_RETRY)

    private fun PhotoUiState.failed(failure: TaldroError) =
        copy(busy = false, error = failure, errorCode = failure.code, errorMessage = messageFor(failure))

    private fun canEdit(): Boolean = active.current.value?.role()?.canEdit == true

    private fun messageFor(error: TaldroError): String = when (error) {
        is TaldroError.UnsupportedMedia -> MESSAGE_UNSUPPORTED
        is TaldroError.PayloadTooLarge -> MESSAGE_TOO_LARGE
        is TaldroError.Network -> MESSAGE_OFFLINE
        is TaldroError.Timeout -> MESSAGE_TIMEOUT
        else -> error.message
    }

    companion object {
        const val MAX_EDGE = 2048
        const val QUALITY = 85
        const val RETRY_MAX_EDGE = 1536
        const val RETRY_QUALITY = 70

        /** 6.7's 415 copy, verbatim. */
        const val MESSAGE_UNSUPPORTED = "That image format isn't supported"

        /** 6.7's 413 copy, verbatim: it is the in-flight banner, not a failure. */
        const val MESSAGE_TOO_LARGE_RETRY = "Photo is too big — retrying smaller"

        /** 6.7's second 413 copy, verbatim: the retry could not shrink it enough, and "retrying" would be a lie. */
        const val MESSAGE_TOO_LARGE = "That photo is too large, even shrunk"
        const val MESSAGE_OFFLINE = "No connection"
        const val MESSAGE_TIMEOUT = "The upload timed out"
        const val MESSAGE_CAPTURE_FAILED = "The camera could not take that photo"

        /** Client-side, like `network` and `timeout`: no envelope, so no API code (global testTag rule). */
        const val ERROR_CODE_CAPTURE = "capture_failed"
    }
}
```

Run: `./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.PhotoViewModelTest' --tests 'com.taldro.app.platform.ImageCompressTest'`

Expected: `BUILD SUCCESSFUL`, 11 tests green: `PhotoViewModelTest` 7, `ImageCompressTest` 4 (the first Robolectric run downloads the `android-all` jar for the configured SDK). This is the first point at which step 3's test files compile.

- [ ] **Step 11: CameraPanel and PhotoScreen**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/CameraPanel.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.platform.openAppSystemSettings
import com.taldro.app.scan.CameraPreview
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.CodeScannerState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import kotlinx.coroutines.launch

/**
 * Camera mode of `Scan` (spec 4.3): the preview replaces the backdrop, every decoded QR goes into
 * `ScanPipeline.submit` exactly like an NFC tag, and the permission states of 11.5 are panels over it.
 * Back goes through Compose Multiplatform's common `BackHandler`, which 1.9 marks experimental.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CameraPanel(
    scanner: CodeScanner,
    onCode: (ScannedTag) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by scanner.state.collectAsState()
    val torchAvailable by scanner.torchAvailable.collectAsState()
    var torchOn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BackHandler(true) { onClose() }

    // Collecting binds the analysis use case; leaving camera mode cancels this and releases it (7.2).
    LaunchedEffect(scanner, state) {
        if (state == CodeScannerState.Ready || state == CodeScannerState.Active) {
            scanner.codes.collect(onCode)
        }
    }

    Box(modifier.fillMaxSize().background(Color.Black)) {
        CameraPreview(scanner, Modifier.fillMaxSize())
        if (state != CodeScannerState.Ready && state != CodeScannerState.Active) {
            PermissionPanel(
                state = state,
                onAllow = { scope.launch { scanner.requestPermission() } },
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (torchAvailable) {
                Button(
                    onClick = {
                        torchOn = !torchOn
                        scanner.setTorch(torchOn)
                    },
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_TORCH),
                ) {
                    Text(if (torchOn) "Torch off" else "Torch")
                }
            }
            Button(
                onClick = onClose,
                modifier = Modifier.heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.SCAN_CAMERA_CLOSE),
            ) {
                Text("Close")
            }
        }
    }
}

@Composable
private fun PermissionPanel(state: CodeScannerState, onAllow: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            CodeScannerState.NoCamera -> Text("This phone has no camera", style = MaterialTheme.typography.bodyLarge)
            CodeScannerState.PermissionDenied -> {
                Text("taldro needs the camera to read QR codes", style = MaterialTheme.typography.bodyLarge)
                Button(
                    onClick = { openAppSystemSettings() },
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_CAMERA_SETTINGS),
                ) {
                    Text("Open settings")
                }
            }
            else -> {
                Text("taldro needs the camera to read QR codes", style = MaterialTheme.typography.bodyLarge)
                Button(
                    onClick = onAllow,
                    modifier = Modifier.heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.SCAN_CAMERA_PERMISSION),
                ) {
                    Text("Allow camera")
                }
            }
        }
        TextButton(onClick = {}, enabled = false) { Text("NFC keeps working") }
    }
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/PhotoScreen.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.imageRef
import com.taldro.app.images.thumbRef
import com.taldro.app.platform.ImageSource
import com.taldro.app.scan.CameraPreview
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.CodeScannerState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.vm.PhotoEvent
import com.taldro.app.vm.PhotoUiState
import com.taldro.app.vm.PhotoViewModel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Capture and view of the item's single image (spec 4.6). Capture runs on the CameraX session the
 * `CodeScanner` owns — `AndroidImageSource` binds its `ImageCapture` to the same host Activity the preview
 * is bound to. The permission is requested on entry, so the only system control a flow touches is the allow
 * button. A confirmed write closes the screen and `Item` re-fetches on ON_RESUME (4.5).
 */
@Composable
fun PhotoScreen(
    viewModel: PhotoViewModel,
    imageSource: ImageSource,
    codeScanner: CodeScanner?,
    imageLoader: ImageLoader?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsState()
    val cameraState = codeScanner?.state?.collectAsState()?.value
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event == PhotoEvent.Close) onClose()
        }
    }
    // The permission is asked for on entry and answered by CameraPreview's launcher. The request goes into
    // MlKitCodeScanner's BUFFERED channel, so it waits there until that collector starts on the same frame.
    LaunchedEffect(codeScanner, cameraState, state.capturing) {
        if (state.capturing && cameraState == CodeScannerState.PermissionRequired) {
            codeScanner?.requestPermission()
        }
    }

    Box(modifier.fillMaxSize().background(Color.Black).testTag(Tags.PHOTO_ROOT)) {
        when {
            state.pending != null -> PendingShot(state.pending!!, Modifier.fillMaxSize())
            // CameraPreview owns the sole RequestPermission launcher and the sole permissionRequests
            // collector, so it is composed for every camera state; it draws an empty surface until the
            // state is Ready or Active. Gating it on Ready would strand requestPermission() forever on its
            // CompletableDeferred: no dialog, no Ready, no photo.shutter, and flow 05 could never pass.
            state.capturing -> if (codeScanner != null) {
                CameraPreview(codeScanner, Modifier.fillMaxSize().testTag(Tags.PHOTO_PREVIEW))
            }
            else -> StoredImage(state.item, imageLoader, Modifier.fillMaxSize())
        }
        if (state.busy) {
            CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center).testTag(Tags.PHOTO_PROGRESS),
            )
        }
        Column(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Set together by the view model: an API code, a client-side one, or 6.7's in-flight 413 notice,
            // which shows here beside the spinner while the smaller re-send is running.
            state.errorMessage?.let { message ->
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.testTag(Tags.PHOTO_ERROR),
                )
                Text(text = state.errorCode.orEmpty(), modifier = Modifier.testTag(Tags.PHOTO_ERROR_CODE))
            }
            PhotoActions(
                state = state,
                cameraState = cameraState,
                onShutter = { scope.launch { viewModel.take { imageSource.capture() } } },
                onPick = { scope.launch { viewModel.take { imageSource.pick() } } },
                onConfirm = viewModel::confirm,
                onRetake = viewModel::retake,
                onReplace = viewModel::replace,
                onDelete = viewModel::delete,
                onClose = onClose,
            )
        }
    }
}

/**
 * `null` means the user cancelled (the gallery picker); a throw means the camera or the picker refused,
 * which `photo.error` / `photo.errorCode` must show — the two are not the same answer (spec 11.5).
 */
@Suppress("TooGenericExceptionCaught")
private suspend fun PhotoViewModel.take(source: suspend () -> ByteArray?) {
    try {
        captured(source())
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        captureFailed(failure)
    }
}

@Suppress("LongParameterList")
@Composable
private fun PhotoActions(
    state: PhotoUiState,
    cameraState: CodeScannerState?,
    onShutter: () -> Unit,
    onPick: () -> Unit,
    onConfirm: () -> Unit,
    onRetake: () -> Unit,
    onReplace: () -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            state.pending != null && state.canEdit -> {
                Button(
                    onClick = onRetake,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PHOTO_RETAKE),
                ) { Text("Retake") }
                Button(
                    onClick = onConfirm,
                    enabled = !state.busy,
                    modifier = Modifier.heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PHOTO_CONFIRM),
                ) { Text("Use photo") }
            }
            state.capturing && state.canEdit -> {
                Button(
                    onClick = onPick,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PHOTO_PICK),
                ) { Text("Gallery") }
                if (cameraState == CodeScannerState.Ready || cameraState == CodeScannerState.Active) {
                    Button(
                        onClick = onShutter,
                        modifier = Modifier.heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PHOTO_SHUTTER),
                    ) { Text("Take photo") }
                }
            }
            !state.capturing && state.canEdit && state.item?.image != null -> {
                Button(
                    onClick = onReplace,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PHOTO_REPLACE),
                ) { Text("Replace") }
                HoldToConfirm(
                    onConfirm = onDelete,
                    label = "Delete",
                    modifier = Modifier.heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.PHOTO_DELETE),
                )
            }
            else -> Unit
        }
        Button(
            onClick = onClose,
            modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.PHOTO_CLOSE),
        ) { Text("Close") }
    }
}

@OptIn(ExperimentalResourceApi::class)
@Composable
private fun PendingShot(bytes: ByteArray, modifier: Modifier = Modifier) {
    val bitmap = remember(bytes) { runCatching { bytes.decodeToImageBitmap() }.getOrNull() }
    if (bitmap == null) {
        Box(modifier.testTag(Tags.PHOTO_PREVIEW))
    } else {
        Image(
            bitmap = bitmap,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = modifier.testTag(Tags.PHOTO_PREVIEW),
        )
    }
}

/**
 * The thumb renders first and the full image over it; both go through the authenticated loader (6.5).
 * `AppGraph.images` is null in `commonTest`, so the fallback is Coil's singleton — the same one task 11's
 * header falls back to, which `TaldroApplication` installs as the authenticated loader on Android.
 */
@Composable
private fun StoredImage(item: ItemDto?, imageLoader: ImageLoader?, modifier: Modifier = Modifier) {
    val loader = imageLoader ?: SingletonImageLoader.get(LocalPlatformContext.current)
    var scale by remember { mutableFloatStateOf(1f) }
    Box(
        modifier.pointerInput(item?.id) {
            detectTransformGestures { _, _, zoom, _ -> scale = (scale * zoom).coerceIn(1f, 4f) }
        },
    ) {
        item?.thumbRef()?.let { thumb ->
            AsyncImage(
                model = thumb,
                contentDescription = null,
                imageLoader = loader,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
        item?.imageRef()?.let { full ->
            AsyncImage(
                model = full,
                contentDescription = null,
                imageLoader = loader,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
                    .graphicsLayer(scaleX = scale, scaleY = scale)
                    .testTag(Tags.PHOTO_IMAGE),
            )
        }
    }
}
```

`HoldToConfirm` here is task 8's label form, `HoldToConfirm(label, onConfirm, modifier, enabled)`, which delegates to the slot form: the `photo.delete` testTag on `modifier` lands on the node that holds the gesture, and the disabled button inside it is only the label. `CameraPanel`'s `@OptIn` is for `BackHandler`: Compose Multiplatform 1.9.0 marks `androidx.compose.ui.backhandler.BackHandler` `@ExperimentalComposeUiApi`, and with no opt-in in sight `:shared:compileCommonMainKotlinMetadata` fails with *This API is experimental and is likely to change in the future.* Task 8 opted in at its own call site rather than module-wide, so `CameraPanel` carries its own annotation, on the same terms as task 11's `ItemBackHandler`.

- [ ] **Step 12: Wiring — ScanViewModel, ScanScreen, MainNavHost, TaldroApplication**

In `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ScanViewModel.kt`, make the code scanner readable by the screen and give the camera a submit entry point next to `submitManual`:

```kotlin
    // task 12: CameraPanel needs the scanner, and a decoded QR enters the pipeline exactly like a tag.
    fun submitScanned(tag: ScannedTag) = pipeline.submit(tag)
```

and drop the `private` from the constructor parameter `private val codeScanner: CodeScanner?` so the screen can read it.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt`, add camera mode to `ScanScreen` — the wrapper, not `ScanIdleContent`: it is the one that owns the root `Box` and has `vm` in scope, and the panel covers every mode of the screen. The change is all inside `ScanScreen` — its body, and one annotation on its `onCamera` parameter (below); `ScanIdleContent` is untouched. Declare the state first:

```kotlin
    // Camera mode (spec 4.3). Back and Close return to Idle; the panel covers the backdrop, nothing else.
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    val codeScanner = vm.codeScanner
```

then hand `{ cameraOpen = true }` down as the `onCamera` of the `ScanIdleContent(...)` call — that lambda is what task 7 left defaulted to `{}` on the `Tags.SCAN_CAMERA` button — and add the panel as the last child of the root `Box`, so the body reads (whatever task 9 put around the `ScanIdleContent` call stays exactly where it is, and so does task 13's `KeepScreenOn(keepAwake)` if task 13 merged first and made it the wrapper's first statement; only the `onCamera` argument and the trailing `if` are this task's):

```kotlin
    Box(modifier = modifier.fillMaxSize().testTag(Tags.SCAN_ROOT)) {
        ScanIdleContent(
            vm = vm,
            navigator = navigator,
            debug = debug,
            notice = notice,
            onDismissNotice = onDismissNotice,
            onCamera = { cameraOpen = true },
            onBrowse = onBrowse,
            onSettings = onSettings,
            onOpenItem = onOpenItem,
        )
        if (cameraOpen && codeScanner != null) {
            CameraPanel(
                scanner = codeScanner,
                onCode = vm::submitScanned,
                onClose = { cameraOpen = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
```

`ScanScreen`'s own `onCamera` parameter stays in the signature — task 7 published it and nothing passes it — but it is no longer forwarded, because the screen now opens the panel itself. A parameter nothing reads is what detekt's `UnusedParameter` reports (active by default in 1.23.8, and `detekt.yml` exempts `@Composable` functions from `LongParameterList` only), so that one parameter carries the suppression and nothing else in the signature moves:

```kotlin
    modifier: Modifier = Modifier,
    // Task 7's published seam: camera mode opens inside this wrapper, so nothing reads it any more.
    @Suppress("UnusedParameter")
    onCamera: () -> Unit = {},
    onBrowse: () -> Unit = {},
```

The only new import is `androidx.compose.runtime.saveable.rememberSaveable`; `getValue`, `setValue` and `mutableStateOf` are already imported by task 7's file, and `CameraPanel` is in the same package.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ItemScreen.kt`, give `item.tagCamera` the `onClick` task 11 left inert (task 11, "Plan defects found" 12) — the QR fill of the **Tag** field of 4.5. Declare the state beside the existing `val state by vm.state…`:

```kotlin
    // 4.5: the QR fill of the tag field. Task 11 composed item.tagCamera with an inert onClick.
    var tagCameraOpen by rememberSaveable { mutableStateOf(false) }
```

change the screen's signature to

```kotlin
fun ItemScreen(
    vm: ItemViewModel,
    navigator: Navigator,
    images: ImageLoader?,
    codeScanner: CodeScanner? = null,
    modifier: Modifier = Modifier,
)
```

change `private fun TagsBlock(state: ItemUiState, vm: ItemViewModel)` to `private fun TagsBlock(state: ItemUiState, vm: ItemViewModel, onOpenCamera: () -> Unit)` with its `item.tagCamera` `TextButton`'s `onClick = { }` replaced by `onClick = onOpenCamera`, change its call site in the `LazyColumn` to `item { TagsBlock(state, vm, onOpenCamera = { tagCameraOpen = true }) }`, and add as the last child of `ItemScreen`'s root `Box`:

```kotlin
        if (tagCameraOpen && codeScanner != null) {
            CameraPanel(
                scanner = codeScanner,
                onCode = { tag ->
                    vm.setTagDraft(tag.value)
                    tagCameraOpen = false
                },
                onClose = { tagCameraOpen = false },
                modifier = Modifier.fillMaxSize(),
            )
        }
```

with the imports `com.taldro.app.scan.CodeScanner`, `androidx.compose.runtime.saveable.rememberSaveable`, `androidx.compose.runtime.mutableStateOf`, `androidx.compose.runtime.setValue` — task 11's file imports `getValue` but none of the other three, and has no `com.taldro.app.scan` import at all, so the `CodeScanner` type in the new signature is unresolved without it. `CameraPanel` is in the same package: no import.

This path touches no `ScanState`: `onCode` is a caller-supplied callback, so nothing reaches `ScanPipeline`, `Linking` is not entered and no reducer row is added. The payload lands in the field, where the user can read and trim it before **Save** — the deliberate difference from **Scan NFC tag**, where a tag held to the phone is already in hand while a code read at arm's length is worth seeing first. `CameraPanel` brings its own `BackHandler` and is composed in the same tree, not a `ModalBottomSheet`, so Maestro and the audit can address its nodes; NFC stays armed behind it and a read resolves through the sheet above the `NavHost`, exactly as it already does behind `ScanScreen`'s camera mode. On a camera-less phone or a denied permission the panel's own `PermissionPanel` says so, which is why the button is composed on `state.editable` rather than on `codeScanner != null`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, inside `MainNavHost`'s `NavHost { … }`, add `codeScanner = graph.codeScanner` to the `ItemScreen(...)` call of the `composable<ItemRoute>` destination task 11 added — without it the button stays inert on a real device while every test still passes, because `AppGraph.codeScanner` is null in `commonTest`. In the same block, after that destination, add the destination `PhotoRoute` has never had (`navigator` is `MainNavHost`'s own parameter, task 7):

```kotlin
        composable<PhotoRoute> { entry ->
            val route = entry.toRoute<PhotoRoute>()
            val photoViewModel = viewModel(key = "photo:${route.itemId}:${route.capture}") {
                PhotoViewModel(
                    itemId = route.itemId,
                    capture = route.capture,
                    items = graph.items,
                    cache = graph.itemCache,
                    active = graph.activeInventory,
                    haptics = graph.haptics,
                )
            }
            PhotoScreen(
                viewModel = photoViewModel,
                imageSource = rememberImageSource(),
                codeScanner = graph.codeScanner,
                imageLoader = graph.images,
                onClose = { navigator.back() },
            )
        }
```

with the imports `androidx.lifecycle.viewmodel.compose.viewModel`, `androidx.navigation.toRoute`, `com.taldro.app.platform.rememberImageSource`, `com.taldro.app.ui.screens.PhotoScreen`, `com.taldro.app.vm.PhotoViewModel` (tasks 10 and 11 already added the first two).

If step 1's grep found no `openPhoto` in `ItemScreen.kt`, wire task 11's header to the route it left inert (task 11, "Plan defects found" 8). Both nodes live in `private fun ItemHeader(state: ItemUiState, images: ImageLoader?)`, which has neither `navigator` nor `vm` and whose `item` is nullable, so the click comes in as a parameter and the header keeps every size and testTag task 11 gave it. At the call site in `ItemScreen`'s `LazyColumn`, replace

```kotlin
                item { ItemHeader(state, images) }
```

with

```kotlin
                item {
                    ItemHeader(state, images) {
                        navigator.openPhoto(vm.itemId, capture = state.item?.image == null)
                    }
                }
```

and change the header itself — the signature gains a third parameter, the `AsyncImage` gains a modifier and the `TextButton`'s inert `onClick = { }` becomes the callback; `images` keeps its `?` and its `SingletonImageLoader` fallback, and nothing else in the function moves:

```kotlin
@Composable
private fun ItemHeader(state: ItemUiState, images: ImageLoader?, onOpenPhoto: () -> Unit) {
    val item = state.item
    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
        if (item?.image != null) {
            AsyncImage(
                model = item.imageRef(),
                imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
                contentDescription = "Photo of ${item.name}",
                modifier = Modifier.fillMaxWidth().height(180.dp)
                    .testTag(Tags.ITEM_IMAGE)
                    .clickable(onClick = onOpenPhoto),
            )
        } else {
            TextButton(
                onClick = onOpenPhoto,
                enabled = state.editable,
                modifier = Modifier.height(48.dp).testTag(Tags.ITEM_ADD_PHOTO),
            ) {
                Text("Add photo")
            }
        }
        // Unchanged from task 11:
        if (state.flashing) {
            Surface(
                color = MaterialTheme.extended.liveContainer,
                modifier = Modifier.fillMaxWidth().height(8.dp).testTag(Tags.ITEM_FLASH),
            ) { Box(Modifier.fillMaxWidth()) }
        }
    }
}
```

`androidx.compose.foundation.clickable`, `coil3.SingletonImageLoader` and `coil3.compose.LocalPlatformContext` are all already imported by task 11's file, so this edit adds no import. Viewing the photo is not a mutation, so the image is clickable for viewers too; `state.editable` still gates **Add photo**, and `PhotoScreen` hides Replace and Delete when `canEdit` is false.

In `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt`, build the code scanner once and hand it to the graph. Task 5 already tracks the foreground activity for `NfcTagScanner`; reuse the same provider expression step 1's grep printed:

```kotlin
    /** One CameraX session per process: the QR scanner, the Photo preview and ImageCapture share it. */
    val code: MlKitCodeScanner by lazy { MlKitCodeScanner(this, { foregroundActivity }) }
```

with the import `com.taldro.app.scan.MlKitCodeScanner`, and in the `AppGraph(...)` call replace `codeScanner = null` with `codeScanner = code`. The scanner is a property of the Application, not something built inside `graph()`: task 7's `graph(extras)` builds a new graph for each distinct `Extras`, and every one of those graphs must share the one scanner, and so the one CameraX session.

Run: `./gradlew --no-daemon :shared:compileDebugKotlinAndroid :androidApp:compileDebugKotlin`

Expected: `BUILD SUCCESSFUL`.

- [ ] **Step 13: Run the tests green**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL`; the report at `shared/build/reports/tests/testDebugUnitTest/index.html` shows `PhotoViewModelTest` 7/7 and `ImageCompressTest` 4/4 alongside every earlier class, 0 failures.

- [ ] **Step 14: Lints, iOS, release manifest, commit**

```bash
cd app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata :shared:compileKotlinIosArm64 \
  :shared:compileKotlinIosSimulatorArm64
./gradlew --no-daemon :androidApp:assembleDebug :androidApp:assembleRelease :androidApp:verifyReleaseManifest
```

Expected: four times `BUILD SUCCESSFUL`. `ktlintFormat` runs alone and without the build cache: nothing orders it before `ktlintCheck`, and a cache hit restores its report without rewriting a file. detekt passes only with this task's suppressions: `LongParameterList` on `PhotoViewModel` (seven constructor parameters reach the `constructorThreshold` of 7; the one on `PhotoActions` is belt and braces, as `detekt.yml` already exempts `@Composable`, the way task 10's `ItemRow` carries it), `UnusedParameter` on `captureFailed` and on `ScanScreen`'s `onCamera`, and `TooGenericExceptionCaught` on the `take` helper. The metadata compile proves the three new `expect` declarations are `commonMain`-clean — no Android type leaked into their signatures — and that `BackHandler` is opted in. The two Apple compiles type-check the three iOS actuals; they run on this Linux host, as the CI `app` job's "iosMain compiles for the Apple targets" step does (README, Global Constraints: a task that adds an `expect` or an `actual` runs them in its own gate), and the first run on a machine without `~/.konan` downloads the Kotlin/Native distribution. `verifyReleaseManifest` proves the camera work added no debug receiver and no `taldro-debug` scheme.

```bash
cd ..
git add app/gradle/libs.versions.toml app/shared app/androidApp
git commit -m "feat(app): camera panel, photo capture and JPEG compression for uploads"
```

- [ ] **Step 15: The QR poster, the runner hook and the two flows**

In `app/e2e/seed.sh`, add the poster renderer next to the other helpers:

```bash
# The poster flow 09 scans. The payload is the fixture's tag verbatim (spec 9.5): TALDRO/e2e?run=<RUN_ID>.
render_qr() {
  local payload="$1" out="$2"
  command -v qrencode >/dev/null 2>&1 || die "qrencode is not installed (apt install qrencode)"
  mkdir -p "$(dirname "$out")"
  qrencode -o "$out" -s 24 -m 6 --level=H "$payload"
  log "poster $out for payload $payload"
}
```

and call it in `pass1`, after the `{ … } > "$OUT_DIR/env.pass1"` group and before that function's closing `log` line. `E2E_TAG_QR` is the top-level variable task 3 defines beside `RUN_ID` and `OUT_DIR` — the one place the payload is defined, and the tag `seed_fixtures` gives the `e2e qr` item — so `pass1` reads it directly:

```bash
  # The poster flow 09 scans (spec 9.5 step 3): the payload is the `e2e qr` fixture's tag, verbatim.
  render_qr "$E2E_TAG_QR" "$E2E_DIR/qr/$RUN_ID.png"
```

In `app/e2e/run.sh`, inside step 4's `if [ "$STATUS" -eq 0 ]` block (the `run_maestro` call for pass 1 that task 3 added), between the `[ "${#PASS1_FLOWS[@]}" -gt 0 ]` check and the `log "step 4: …"` line, add:

```bash
  # 4a. The virtual scene poster (task 12). Setting it restarts the emulator, so only do it for flow 09.
  # `select_flows` has already resolved the selection into PASS1_FLOWS, which is what step 5 greps too;
  # testing the raw `$FLOWS` string instead would miss `--flows "05, 09"`, whose space breaks a `,09,` match.
  if printf '%s\n' "${PASS1_FLOWS[@]}" | grep -q '/09-'; then
    set_scene_image "$E2E_DIR/qr/$RUN_ID.png"
  fi
```

It goes **inside** that block, not before it: `set_scene_image` dies when the poster is missing (`lib.sh`), and outside the `STATUS` guard a failed step 3 would exit the runner there — before step 6 collects logcat and before step 7 decides about teardown — reporting a missing poster instead of the seeding error that caused it.

Create `app/e2e/flows/05-photo.yaml`:

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
# Scan -> sheet -> Item -> Photo capture (spec 9.4). Self-contained: when 04 has not run in this pass the
# tag is Unknown and the flow creates the item itself, so `run.sh --flows 05,09` is a complete gate.
- runFlow: subflows/sign-in.yaml
- openLink: taldro-debug://scan?tag=${E2E_TAG_NEW}
- assertVisible:
    id: "resolve.sheet"
- runFlow:
    when:
      visible:
        id: "resolve.create"
    commands:
      - tapOn:
          id: "resolve.createName"
      - inputText: "e2e photo ${RUN_ID}"
      - tapOn:
          id: "resolve.create"
- assertVisible:
    id: "resolve.variant"
    text: "Here"
- tapOn:
    id: "resolve.open"
- assertVisible:
    id: "item.root"
- tapOn:
    id: "item.addPhoto"
- assertVisible:
    id: "photo.root"
# The one system control the flows touch (spec 9.4): the camera permission dialog's allow button.
- runFlow:
    when:
      visible:
        id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
    commands:
      - tapOn:
          id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
- runFlow:
    when:
      visible:
        id: "com.android.permissioncontroller:id/permission_allow_button"
    commands:
      - tapOn:
          id: "com.android.permissioncontroller:id/permission_allow_button"
- extendedWaitUntil:
    visible:
      id: "photo.shutter"
    timeout: 10000
- tapOn:
    id: "photo.shutter"
- extendedWaitUntil:
    visible:
      id: "photo.confirm"
    timeout: 10000
- tapOn:
    id: "photo.confirm"
- extendedWaitUntil:
    visible:
      id: "item.image"
    timeout: 15000
- tapOn:
    id: "item.image"
- assertVisible:
    id: "photo.image"
```

Create `app/e2e/flows/09-qr-virtual-scene.yaml`:

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
# Scan -> Camera -> sheet. The virtual scene shows qr/${RUN_ID}.png, whose payload is the tag of the
# fixture item "e2e qr" (spec 9.5). The only flow that drives the real camera pipeline.
- runFlow: subflows/sign-in.yaml
- tapOn:
    id: "scan.camera"
- runFlow:
    when:
      visible:
        id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
    commands:
      - tapOn:
          id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
- runFlow:
    when:
      visible:
        id: "com.android.permissioncontroller:id/permission_allow_button"
    commands:
      - tapOn:
          id: "com.android.permissioncontroller:id/permission_allow_button"
- runFlow:
    when:
      visible:
        id: "scan.cameraPermission"
    commands:
      - tapOn:
          id: "scan.cameraPermission"
      - tapOn:
          id: "com.android.permissioncontroller:id/permission_allow_foreground_only_button"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
    timeout: 10000
- assertVisible:
    id: "resolve.variant"
    text: "Here"
- assertVisible:
    id: "resolve.name"
- tapOn:
    id: "resolve.dismiss"
# Close the camera before asserting Idle: the panel is a full-screen Box over the idle content, and a
# decoded code does not close it — only Close and Back do (spec 4.3).
- tapOn:
    id: "scan.cameraClose"
- assertVisible:
    id: "scan.state"
    text: "Idle"
```

```bash
git add app/e2e
git commit -m "test(app): photo and QR virtual-scene flows with the seeded poster"
```

- [ ] **Step 16: Gate**

The README task index row for task 12: `ImageCompressTest` (Robolectric: 2048 px edge, orientation, under 2 MB), `PhotoViewModelTest` (413 retry once, 415 message, explicit `image: null`), `run.sh --flows 05,09`.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-12-camera-photo/app
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.platform.ImageCompressTest' --tests 'com.taldro.app.vm.PhotoViewModelTest'
```

Expected: `BUILD SUCCESSFUL`; `shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.platform.ImageCompressTest.xml` reports `tests="4" ... failures="0"` and `TEST-com.taldro.app.vm.PhotoViewModelTest.xml` reports `tests="7" ... failures="0"`.

```bash
cd ..
set -a; . ./.env.e2e; set +a       # TALDRO_E2E_BASE_URL=https://staging.api.taldro.com, TALDRO_E2E_SEED_TOKEN
RUN_ID="$(date -u +%Y%m%dT%H%M%SZ)" app/e2e/run.sh --flows 05,09
```

Expected: the runner boots `taldro-e2e`, installs the debug APK, seeds pass 1, renders `app/e2e/qr/<RUN_ID>.png`, restarts the emulator with the poster, and Maestro reports

```
[Passed] 05-photo
[Passed] 09-qr-virtual-scene
2/2 Flows Passed
```

ending with `run <RUN_ID>: OK`. Screenshots, the flow report and `logcat.txt` are in `app/e2e/out/<RUN_ID>/`; attach them to the PR and name the `RUN_ID` (README conventions). Report the run as a staging run; if staging was down and `TALDRO_E2E_BASE_URL=http://10.0.2.2:8090` was used instead, say so.

Open the PR: `feat(app): camera and photo`, describing what the task does — including `item.tagCamera` wired, so **Scan QR code** on `Item` fills the **Tag** field of 4.5 — the two gate commands with their summary lines, the `RUN_ID`, and what is deliberately left out: the iOS actuals (three stubs, spec 7.5), `KeepScreenOn` in camera mode, the physical NFC read path, which stays untested on every run, and a Maestro flow for `item.tagCamera` — `09-qr-virtual-scene.yaml` already drives the same `CameraPanel` against the virtual scene, and the only difference on `Item` is which callback the payload goes to; task 14's audit walks the button. Record in the verification notes that it was checked by hand that the **Tag** field still types and saves with `AppGraph.codeScanner == null` (the **Scan QR code** button is composed and does nothing, as `item.addPhoto` was before this task). Then wait for the checks, which is the merge gate CLAUDE.md names:

```bash
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: every check passes, the `app` job among them. `--fail-fast` stops at the first failure instead of watching the rest out, and `gh pr view` on this branch supplies the URL the gate takes. The task is done when that command exits 0; only then `gh pr merge --squash`.

## Plan defects found

1. **`rememberImageSource()`'s README comment names the wrong Android contract.** "TakePicture + PickVisualMedia on Android" would open the system camera app, and flow 05 may touch exactly one system control — the permission dialog's allow button (spec 9.4) — so it could never be driven. `ActivityResultContracts.TakePicture` also needs no `CAMERA` permission, while flow 05 is written around that dialog appearing. This task's Android actual therefore binds a CameraX `ImageCapture` to the process-singleton `ProcessCameraProvider` and to the host Activity — the same `LifecycleOwner` `MlKitCodeScanner.lifecycleOwnerProvider()` returns, so the use case joins the `LifecycleCamera` the preview is bound to, which is what spec 7.2 asks for ("Photo capture reuses the same CameraX session with an `ImageCapture` use case") — and keeps `PickVisualMedia` for `pick()`. **The owner must be resolved from the Activity, not from `LocalLifecycleOwner`:** inside a `composable<PhotoRoute>` block that composition local is the `NavBackStackEntry`, and CameraX keeps at most one `LifecycleCamera` active per provider, so binding there suspends the preview rather than sharing its session. The README's comment should be corrected to say both things. The related README note `MlKitCodeScanner.bindCapture(): ImageCapture` is not implemented: nothing in `commonMain` can reach an Android-only method through the fixed `ImageSource` interface, and binding the use case where the capture happens keeps the seam honest — the shared owner, not a shared object, is what makes it one session.
2. **`Photo` lays out its own action row instead of composing `ThumbBar`.** The thumb rules put every primary and destructive action in `ThumbBar`, whose `ColumnScope` content stacks them; on `Photo` they sit side by side over a full-bleed preview. This task follows the same rules by hand (56 dp primary, 48 dp secondary, 12 dp spacing) and calls `HoldToConfirm` in task 8's label form, `HoldToConfirm(label, onConfirm, modifier)`. The README's `ui.components` block should say whether a screen over a full-bleed surface may do that.
3. **`ScanViewModel`'s listed members have no way in for a camera code.** The README gives `ScanViewModel(… codeScanner: CodeScanner? …)` but exposes neither the scanner nor a submit for a `ScannedTag`, while the file structure assigns `ScanScreen`'s camera mode to this task. This task adds `val codeScanner` and `fun submitScanned(tag: ScannedTag)`; the README's `vm` block should carry both.
4. **The QR fixture's ownership is split in a way task 3 may not have honoured.** Spec 9.5 step 3 puts both the `e2e qr` item (tag `TALDRO/e2e?run=<RUN_ID>`, exported as `E2E_TAG_QR`) and the poster rendering in `seed.sh pass1`, while the README's file structure assigns only `qr/<RUN_ID>.png` to task 12. Task 3 did honour it: `seed.sh` sets `E2E_TAG_QR="TALDRO/e2e?run=$RUN_ID"` at the top, creates the fixture with `new_item "$token" "$inv" 'e2e qr' "$E2E_TAG_QR"` in `seed_fixtures`, and emits `E2E_TAG_QR=$E2E_TAG_QR` into both env files — so only the poster rendering is added here. Step 1's grep is kept as a guard, not an expected failure; if it ever stops, the fixture is added in task 3's file, not here.
5. **Setting the virtual-scene poster costs an emulator restart per run.** `-virtualscene-poster` is a command-line option only (task 1's `lib.sh` says so), and the payload contains `RUN_ID`, so every run boots twice when flow 09 is selected. The alternative — deriving the poster path from `RUN_ID` before step 1 and booting once — would move the rendering out of `seed.sh`, against spec 9.5 step 3. Worth a line in the README's runner section either way.
6. **A refused capture has no API code to render.** The global testTag rule says every `*.error` node has a sibling `*.errorCode` carrying the API `code` "or `network` / `timeout`", but a camera or picker refusal never reaches the API: `TaldroError.Overflow`'s `overflow` is the only client-side code the README names. This task adds a second one, `capture_failed`, and carries it in `PhotoUiState.errorCode` rather than deriving the node from `error.code`, so a refusal is distinguishable from a cancelled capture (which changes nothing) and from a failed write (which has an envelope). The README's testTag rule should list the client-side codes it allows.
7. **Flow 05's dependence on flow 04 contradicts "every flow is independent".** Spec 9.4 says `04` creates the item `05` opens, and also that no flow relies on another. Task 12's gate runs `--flows 05,09` without `04`, so `05-photo.yaml` creates the item itself when the sheet says `Unknown`. The spec's flow table should describe `05` that way.
8. **`PhotoUiState.item` holds `ItemDto`, and one of its three sources does not.** Two of them — `ItemCache.get` and the `setImage` / `removeImage` responses that `finish` folds in — are `ItemDto`; the third, `refresh()`'s `items.get`, answers `ItemDetail` (task 6), so that one assignment goes through `detail.toItem()`. The bridge takes no `Json`: `ItemDetail` carries `ItemDto`'s fields plus `path`, so the copy is field by field and nothing is serialised — which is why no view model needs a `Json`. Task 11's `ItemUiState.item` has the identical seam and the identical answer; task 6 owns the extension.
9. **`BackHandler` in `commonMain` needs an artifact and an opt-in; task 8 declares them.** `androidx.compose.ui.backhandler.BackHandler` reaches the common metadata through `compose.ui`, but on Android `compose.ui` resolves to Google's `androidx.compose.ui:ui`, which does not carry it, and Compose Multiplatform 1.9.0 marks it `@ExperimentalComposeUiApi`. Without `org.jetbrains.compose.ui:ui-backhandler` in `commonMain`, `:shared:compileCommonMainKotlinMetadata` passes and `:shared:compileDebugKotlinAndroid` fails with *Unresolved reference 'backhandler'*; without the opt-in, the metadata compile itself fails with *This API is experimental and is likely to change in the future.* Controller ruling N3 gives the catalog alias `compose-ui-backhandler`, the `commonMain` dependency and the opt-in to task 8 — the first task with a back handler (the resolve sheet) — and tasks 11 and 12 consume them. Step 1 greps for both build lines; if either is missing, tasks 8 and 11 are already broken on main and this task adds them back in its first commit, in the same words task 11's step 1 uses. The README's catalog notes should credit task 8.
10. **The README keeps `ScanScreen`'s `onCamera` in the signature without forwarding it, and detekt reports that.** `UnusedParameter` is active by default in detekt 1.23.8 and applies to composables — `detekt.yml` exempts them from `LongParameterList`, `LongMethod` and `FunctionNaming` only. This task suppresses it on that one parameter; the README's `ScanScreen` block should say so, or drop the parameter.
11. **A photo can be refused twice, and spec 6.7 has a row for each refusal.** The first row is the first 413: "Photo is too big — retrying smaller", then one retry at 1536 px. A second 413 is terminal, and leaving the first banner up would keep promising a retry that is not coming, so the first row's string is the in-flight `MESSAGE_TOO_LARGE_RETRY` and the second row's is `MESSAGE_TOO_LARGE = "That photo is too large, even shrunk"`, the failure; `PhotoViewModelTest` asserts both, and the spec's 415 string is used verbatim. The retry's **quality** is this task's own choice (q70): 6.5 and 6.7 name the first pass (2048 px / q85) and the retry's edge, and the controller left the quality to the implementer. Spec 6.7 now prints both 413 rows — "the first" and "on that retry" — with the copy above verbatim, so this is recorded rather than open.
