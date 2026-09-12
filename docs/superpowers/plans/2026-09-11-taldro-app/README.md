# taldro App Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Build the taldro mobile app in `app/` as specified: a Kotlin Multiplatform + Compose Multiplatform scanner with an inventory attached — an armed NFC/QR scan surface, a resolve sheet, rapid add into a box with a per-row undo Tape, item detail, browse and trash, inventories, members and settings — talking only to the taldro API through the generated client, Android first, with a debug build that Maestro drives on the emulator.

**Architecture:** Every screen and every line of business logic lives in `app/shared` `commonMain`; `androidMain` implements the platform seams (NFC, camera, haptics, token storage, HTTP engine, image compression), and `app/androidApp` is only the Activity, the manifest, signing and the debug injection hooks. Scans flow through one serial pipeline — `TagScanner` → `ScanPipeline.submit` → `ScanResolver` (local `TagIndex` guess, then server confirmation) → a pure `ScanMachine` reducer whose effects the pipeline performs — and every mutation is a `JobController` call recorded as a `Tape` row with retry and undo, so no two writes are ever in flight together and nothing writes on an unconfirmed guess. A hand-built `AppGraph` wires `ActiveInventory`, `TaldroClient`, caches, index, repositories, pipeline and finally `Session` by constructor in a fixed order with no cycle, so `commonTest` builds the same graph over `FakeTaldroServer` and runs on the JVM.

**Tech Stack:** Kotlin 2.2.20 (K2, `kotlin("multiplatform")`); Android Gradle Plugin 8.13.0; Gradle wrapper 8.14.3; Compose Multiplatform 1.9.0 (`org.jetbrains.compose`, Material 3, and `org.jetbrains.compose.ui:ui-backhandler` on the same `compose-multiplatform` version — the common `BackHandler` of spec 4.3/4.4, added to the catalog and to `commonMain` by task 8 and consumed by 9, 11 and 12); `org.jetbrains.androidx.navigation:navigation-compose` 2.9.0 with `@Serializable` routes; `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose` and `lifecycle-runtime-compose` 2.9.2; `kotlinx-coroutines-core` 1.10.2; `kotlinx-serialization-json` 1.9.0; `kotlinx-datetime` 0.7.1; Ktor client 3.3.0 (`ktor-client-core`, `ktor-client-content-negotiation`, `ktor-serialization-kotlinx-json`, `ktor-client-logging`; engine `ktor-client-okhttp` on Android, `ktor-client-darwin` on iOS later); openapi-generator-cli 7.15.0 (generator `kotlin`, `library=multiplatform`, `serializationLibrary=kotlinx_serialization`); Coil 3.3.0 (`coil-compose`, `coil-network-ktor3`, `coil-network-cache-control`); CameraX 1.5.0 (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`); ML Kit `com.google.mlkit:barcode-scanning` 17.3.0; `androidx.datastore:datastore-preferences-core` (commonMain) and `datastore-preferences` (Android) 1.1.7 plus `AndroidKeyStore` AES-256-GCM; `androidx.activity:activity-compose` 1.10.1; tests: `kotlin-test`, `kotlinx-coroutines-test`, Turbine 1.2.1, Robolectric 4.15, `androidx.compose.ui:ui-test-junit4`, Maestro 1.41; lint: ktlint Gradle plugin 13.0, detekt 1.23.8. No DI framework, no Room, no SQLDelight, no Hilt, no Koin, no `androidx.security:security-crypto`.

**Spec:** `docs/superpowers/specs/2026-09-11-taldro-app-design.md` (the app; section 13 is the task breakdown this plan follows). It assumes `docs/superpowers/specs/2026-09-10-taldro-api-design.md` (sections 7 endpoints, 8 representations, 9 item semantics, 10 limits, 11 errors — every path, field and error code named in this plan is the one there) and `docs/superpowers/specs/2026-09-10-taldro-delivery-design.md` section 7 (app test automation). The API is built by `docs/superpowers/plans/2026-09-10-taldro-api/`; the CI runner, mise, lefthook and release pipeline by `docs/superpowers/plans/2026-09-10-taldro-delivery/`, which leaves every app-side item (the `app` CI job, the signed APK release step, ktlint/detekt hooks, the client freshness check, `app/e2e`, the `app:*` mise tasks, java/node/maestro pins in `.mise.toml`, the `app/gradle/libs.versions.toml` release-please extra-file) to this plan.

## Global Constraints

Copied from the specs. Every task inherits these.

- **Application ids and manifest.** Release `applicationId com.taldro.app`; debug `applicationIdSuffix ".debug"` → `com.taldro.app.debug`, so both install side by side and Maestro drives the debug build (`appId: com.taldro.app.debug`). `minSdk 28`. One `MainActivity`, `launchMode="singleTask"`, `screenOrientation="portrait"`. Manifest: NFC `uses-feature` with `required="false"`, permissions `CAMERA` and `INTERNET`. Version name `<taldro>` (release) / `<taldro>-debug` (debug), the `taldro` version coming from `app/gradle/libs.versions.toml`, bumped by release-please. `verifyReleaseManifest` fails `assembleRelease` if the merged manifest contains `com.taldro.app.debug.SCAN` or `taldro-debug`; the debug receiver, the deep-link scheme and the extras reader do not exist in the release APK.
- **Common-only compilation.** `commonMain` must compile against the common stdlib alone, so a JVM-only API leaking into shared code fails immediately. The gate is `./gradlew :shared:compileCommonMainKotlinMetadata`, which runs on any host and is part of `app:lint`, `app:check`, every task gate and the CI `app` job. It says nothing about `iosMain`: a missing or mis-signatured `actual` passes it. The iOS targets are declared from task 1 so `iosMain` exists, and compiling them — `./gradlew :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64` — is what type-checks the actuals. That runs on Linux, on this machine and on the CI runner alike: Kotlin/Native ships Linux-hosted prebuilt platform libraries for `ios_arm64`, `ios_simulator_arm64` and `ios_x64`, so producing a klib for an Apple target needs no Mac, and a Java-only type in an `iosMain` file fails it with *Unresolved reference 'java'*. macOS is needed only to *link* a framework or an app binary and to run a simulator, which is where the port starts, not where it is type-checked. The Apple compile is a step of the CI `app` job and not of `app:lint` or `app:check`, so a task that adds an `expect` or an `actual` runs it in its own gate.
- **Generated client.** `api/openapi.json` is the only source of request and response types. The client is generated by the exact command of spec 6.1 into `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated`, package `com.taldro.app.api.generated`, committed and never edited by hand; `app:client:check` (pre-push hook and the CI `app` job) fails on any drift. Hand-written DTOs are forbidden: view models hold generated types (`ItemDto`, `ItemDetail`, `InventorySummary`, `MemberDto`, `InviteDto`, `LookupMatch`, `TrashEntry`, `ErrorBody`, `CreateItem`, `UpdateItem`, …) directly; the only hand-written data classes are those with no API counterpart (`StoredSession`, `IndexEntry`, `TapeRow`, `ScannedTag`, `ScanContext`). Where this plan and the generated client disagree on a name — a field name or a **model name** — the generated client is right and the task file is corrected. The names are already fixed by the API plan's handlers and are pinned here so no task has to guess: `ItemDto` (list, lookup and write responses), `ItemDetail` (`ItemDto` + `path`, the separate schema `GET …/items/{id}` answers), `ItemsPage`, `CreateItem` (POST body), `UpdateItem` (PATCH body), `PathEntry`, `ImageInfo`, `ImageWrite`, `InventorySummary`, `InventoryWrite`, `MemberDto`, `InviteDto`, `InvitePreview`, `LookupMatch`, `LookupResponse`, `TrashEntry`, `UserDto`, `TokenDto`, `AuthResponse` (login), `RegisterResponse`, `ErrorBody`; the apis are `AuthApi`, `AccountApi` (every `/me` route is tagged `account`, so there is no `MeApi`), `InventoriesApi`, `MembersApi`, `InvitesApi`, `ItemsApi`, `TrashApi`, `LookupApi`. Models live in `com.taldro.app.api.generated.models`, apis in `…generated.apis`, `HttpResponse` and `ApiClient` in `…generated.infrastructure`.
- **Paths.** Every path is written without the `/api/v1` prefix; `BaseUrl` holds an origin only (e.g. `https://staging.api.taldro.com`), `TaldroClient` appends `/api/v1/`, and image paths from the API (which already carry `/api/v1/…`) are prefixed with the origin only.
- **testTags.** Convention `<screen>.<element>[.<qualifier>]`, lower camel after the dot, ASCII. Qualifiers are server ids (`item.child.<itemId>`, `inventories.row.<inventoryId>`) or zero-based positions (`item.tag.0`); a testTag never contains a tag value or a name. Every interactive element has one; a node carries exactly one; no duplicate on one screen (`TestTagAuditTest`). `testTagsAsResourceId = true` is set once, in `androidApp`'s `MainActivity`, on a root semantics `Box` wrapped around `TaldroApp`; `TaldroApp` in `commonMain` sets no root semantics and no `expect` seam exists for it. Debug-only nodes render state verbatim: `scan.state` = `ScanState.name`, `resolve.variant` = the `Resolution` class name, `tape.row.status.<n>` = the `RowStatus` class name; every `*.error` node has a sibling `*.errorCode` carrying the API `code` (or `network` / `timeout`).
- **Seams.** All platform seams are declared in `commonMain` (spec section 7): `TagScanner`, `CodeScanner`, `Haptics`, `tokenStore()`, `lastBaseUrl()`, `httpEngine()`, `compressForUpload`, `KeepScreenOn`, `rememberImageSource`, `CameraPreview`, `openNfcSystemSettings`, `openAppSystemSettings`. Three more the plan adds are not in the spec's list: `deviceModel()` (3), `appVersion()` and `shareText()` (13). `androidMain` implements them now, `iosMain` later; nothing else in `shared` is platform-specific. `shared/build.gradle.kts` declares `androidTarget()`, `iosArm64()` and `iosSimulatorArm64()` from task 1, so a JVM-only API leaking into `commonMain` fails compilation now; until the port, `iosMain` holds the not-implemented `actual` of every `expect` seam bar `lastBaseUrl()`, whose `NSUserDefaults` actual is real (spec 7.5), one per task that declares a seam. Android actuals that need a `Context` read `PlatformContext`, initialised by `TaldroApplication` before `AppGraph` is built.
- **No offline sync.** No local database, no persistent on-device store of items, no write queue, no conflict resolution. Reads may be served stale from memory (`ItemCache`, `ListCache`, `TagIndex` are in-memory only and cleared on sign-out and inventory switch — except `ListCache`'s `inventories` entry, which is per account and survives a switch, spec 6.2 step 3); writes need the network and fail visibly as a `Failed(retryable)` Tape row, a `Failed` sheet or a banner with Retry. Writes are never optimistic: the UI shows `Pending` until the server answers, then applies the returned `ItemDto`.
- **One writer.** `AppGraph.stateDispatcher = Dispatchers.Default.limitedParallelism(1)`. Every `ScanMachine` reduction and every mutation of `Tape`, `ItemCache`, `ListCache` and `TagIndex` runs on it; reads are immutable `StateFlow` snapshots that never mutate anything, not even recency (write-recency eviction only). No two `PATCH`, `POST` or `DELETE` calls are ever in flight together: `Perform`, `Retry` and `Undo` share the single drain coroutine.
- **No mutating write on an unconfirmed guess.** The local `TagIndex` only makes the sheet appear instantly; every provisional sheet is confirmed by `GET /inventories/{inv}/lookup/{tag}` before any control that would `PATCH`, `POST` or `DELETE` is enabled. A stale entry costs a `CORRECTED` sheet, never a wrong write.
- **Read-modify-write for `tags` and `properties`.** `PATCH` replaces both wholesale (API section 9). `ItemRepository.addTag`, `removeTag`, `setProperty`, `removeProperty` and `setProperties` are the only functions that send either field; they take an id, `GET` the item immediately before the `PATCH` and compute the body from the fetched value. `ItemRepository.patch` rejects a body carrying either. Partial bodies use `Json { explicitNulls = false }` plus `patchBody()` for the two meaningful nulls (`parent_id`, `image`); `null` for `name`, `description`, `quantity`, `tags` or `properties` is never sent.
- **Graph shape.** `Session` is built last over `SessionParts`; everything below it (`TagIndex`, `ScanResolver`, repositories, controllers, `ScanPipeline`) reads `ActiveInventory` and never holds or calls `Session`. The three upward paths are `TaldroClient.onUnauthorized` (assigned after construction), `ActiveInventory.gone` (a `SharedFlow`), and `SessionCommand` on an unlimited channel. No `lateinit`, no lazy proxy, no constructor cycle, no DI framework.
- **Role gating.** Mutating controls are hidden, not disabled, for viewers on every screen (role from `InventorySummary.role` of `Session.active`), so `403 forbidden` is unreachable by design and a received one is logged as a bug signal.
- **Thumb rules.** `ThumbBar` owns the bottom 40 % of every screen and holds every primary and destructive action; primary targets 56 dp, secondary 48 dp, 12 dp spacing; the sheet opens at 45 % height and expands to full height only when the user drags its handle (`resolve.handle`, task 8), which also carries an accessibility action to expand. Destructive actions are `HoldToConfirm` (600 ms with a progress ring; double-tap when touch exploration is on). No confirmation dialogs anywhere; errors are banners in the thumb zone. Every haptic has a visible twin. Material 3 with dynamic colour off; state colours as `ExtendedColors`. Portrait only.
- **Navigation.** `Scan` is the start destination and is never popped. `launchSingleTop` is not used. Every item open goes through `Navigator` (`openItemFromScan`, `pushItem`, `openAncestor`); the sheet is an **in-tree** modal sheet hosted in `TaldroApp` above the `NavHost`, not a route and not a `ModalBottomSheet`: a `ModalBottomSheet` renders in a window of its own — a second Compose root — which the single `testTagsAsResourceId` semantics node in `MainActivity` cannot reach, so no `resolve.*` node would emit a `resource-id` and Maestro (which selects by `id:` only) could not address one. It is a scrim plus a bottom-aligned `Surface` at 45 % height, composed in the same tree (task 8). Every dialog-like surface tasks 9–13 add follows the same rule. `ItemScreen` re-fetches on every `ON_RESUME` of its back-stack entry; no picker hands a result back. **Back** is the system's default wherever no task installs a handler — on `Idle` it leaves the app (4.3) — and the four exceptions of 4.3–4.5 all go through `androidx.compose.ui.backhandler.BackHandler`, Compose Multiplatform's common back handler, whose artifact task 8 adds to the catalog and to `commonMain` (1.9.0 marks it `@ExperimentalComposeUiApi`, and each call site carries its own `@OptIn(ExperimentalComposeUiApi::class)`): the resolve sheet dismisses and the state returns to `Idle` (8), Stow ends through `Done` into `Idle` — or, with a scan queued, discards the rename field's text and releases it (9) — `Item` cancels a dirty edit or a `Linking` before it pops (11), and the camera panel closes to `Idle` (12). No `expect` seam: the handler is `commonMain`.
- **Maestro selects by `id:` only.** Flows assert on `scan.state`, `resolve.variant`, `tape.row.status.*`, `*.errorCode` and server ids exported by the runner — never on copy. Every flow is self-contained (`clearState: true` plus the sign-in subflow) and declares `env: FORCE_NO_INDEX: "false"`. The one system control a flow touches is the camera permission dialog's allow button. NFC cannot be emulated: every NFC-driven flow uses the injector, and every test report says the physical read path is untested.
- **Delivery design section 7, verbatim obligations.** (1) A scanner seam: `interface TagScanner` exposing a flow of scanned tag ids with an Android implementation over the NFC adapter, and `interface CodeScanner` over CameraX plus ML Kit for QR — both the seam for iOS later. (2) Debug scan injection: the debug build registers a broadcast receiver on action `com.taldro.app.debug.SCAN` with a string extra `tag`; receiving it emits the tag through `TagScanner` exactly as a physical tap would; release builds do not contain the receiver. (3) Debug configuration: the debug build reads an optional `base_url` launch extra so the runner can point it at staging or a local API; debug builds use application id `com.taldro.app.debug`. (4) Stable test ids: every interactive element has a `testTag` so Maestro selects by id, not by text. (5) Generated client: `app/shared` uses the Kotlin client generated from `api/openapi.json`; hand-written DTOs are not allowed. (6) Emulator: AVD `taldro-e2e` on the existing API 36 x86_64 system image, started headless with `-no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -camera-back virtualscene`; QR flows scan a real code from the virtual scene poster (fallback v4l2loopback + ffmpeg with `-camera-back webcam0`, isolated behind `set_scene_image` in `lib.sh`). (7) `app/e2e/run.sh`, invoked by `mise run app:e2e`, runs on the developer machine before an app PR merges, with screenshots attached to the PR; not in CI (no KVM on the runners).
- **Lints.** ktlint 13.0 and detekt 1.23.8 must pass (`pre-commit` runs ktlint on `app/` changes; the CI `app` job runs ktlint, detekt, client freshness, unit tests, the `commonMain` metadata compile, the two Apple-target compiles, `assembleDebug`, `verifyReleaseManifest` and `:androidApp:compileDebugAndroidTestKotlin`, and uploads the debug APK). That last step is task 4's: nothing else in CI reaches `androidApp/src/androidTest`, so `SmokeTest` and task 14's `TestTagAuditTest` would otherwise break on `main` unseen until someone boots the emulator, and compiling them needs no emulator, no device and no KVM. `.mise.toml`'s `app:check` gains the same Gradle task in that same commit, so `mise run check` is again what CI runs.
- **Versions** are pinned in `app/gradle/libs.versions.toml` and moved by Renovate; no task edits a version outside the catalog.

## Conventions for every task

- **Commits** use conventional commit messages with scope `app`: `feat(app): ...`, `test(app): ...`, `chore(app): ...`, `fix(app): ...`. A task that also touches repository tooling (`.mise.toml`, `lefthook.yml`, `.github/workflows/ci.yml`, `.env.e2e.example`) does so in the same PR with separate `ci: ...` / `chore: ...` commits, per the delivery plan's convention. Regenerated client output is always its own commit: `chore(app): regenerate client from api/openapi.json`.
- **One task = one pull request** against `main`, titled like the commit, from a git worktree named after the task slug (`app-01-gradle-skeleton`, …). The PR description says what the task does, how it was verified (paste every gate command and its summary line; for a task with a flow gate, attach the screenshots from `app/e2e/out/<RUN_ID>/` and name the `RUN_ID`), and what is deliberately left out. Task 2's PR additionally records the outcome of every verification item of spec 11.6 it ran.
- **TDD:** write the failing test, run it and see it fail for the expected reason, implement, run it and see it pass, commit. Do not skip the failing run. Test code in this plan is complete; copy it as written and adjust only what does not compile. Business-logic tests are `commonTest` and run on the JVM: `shared` has no `jvm()` target, so `commonTest` executes as the Android local unit test task — `./gradlew :shared:testDebugUnitTest` (one class: `--tests 'com.taldro.app.scan.ScanMachineTest'`). Robolectric tests live in `shared/src/androidUnitTest` and run under the same task. `mise run app:test` = `./gradlew :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest`; `mise run app:check` runs ktlint, detekt, those unit tests, the metadata compile, `assembleDebug` and `verifyReleaseManifest` in one Gradle build, and is what `mise run check` depends on; task 4 appends `:androidApp:compileDebugAndroidTestKotlin` to it, in the same commit as the CI step, so from task 4 on `mise run check` is again what the CI `app` job runs (CLAUDE.md). Tasks 1 and 3 land before that, and every task names its own Gradle tasks in its gate anyway, so a task that touches an instrumented test runs that compile beside the lints whichever side of task 4 it falls on. Neither Apple-target compile is in `app:check`, by the rule in Global Constraints. Instrumented tests (`SmokeTest`, `TestTagAuditTest`, `DebugInjectorTest`) run with `./gradlew :androidApp:connectedDebugAndroidTest` on the booted `taldro-e2e` AVD and need no API: `DebugGraph.engineOverride` hands them a `MockEngine` (task 7's `SmokeApi`; `FakeTaldroServer.engine` once task 14 puts the fakes on the instrumented classpath). All three classes share one process, so `TaldroApplication.graph(extras)` builds one graph per distinct launch `Extras` (task 7): a class that installs its own engine and launches with a `base_url` no other launch used gets a graph over that engine, whichever class ran first.
- **Emulator runner:** `mise run app:e2e` runs `app/e2e/run.sh`. It reads `TALDRO_E2E_BASE_URL` (an origin) and `TALDRO_E2E_SEED_TOKEN` from the environment — source `.env.e2e` (gitignored; template `.env.e2e.example`; the staging seed token is the Bitwarden item "taldro staging seed owner" in the AI Access collection) — and `RUN_ID` (default: UTC timestamp). Per-task gates run a subset: `app/e2e/run.sh --flows 04,07` runs pass 1 for those files only; `--skip-build` reuses the installed APK; the runner's pass 2 (`FORCE_NO_INDEX=true` against a freshly seeded inventory) runs when `--flows` names `07` or `08`. Output (Maestro screenshots, the flow report, `adb logcat -d`) lands in `app/e2e/out/<RUN_ID>/`. Boot the AVD by hand when developing: `emulator -avd taldro-e2e -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect -camera-back virtualscene`; `run.sh` does it when it is not running. The runner needs `curl`, `jq`, `python3`, `maestro` and — from task 12, which renders `qr/<RUN_ID>.png` for flow `09` — `qrencode` (the Debian package of that name, installed on the development machine when task 12 is dispatched); `.mise.toml` pins java, ktlint and maestro but neither `jq` nor `qrencode`, so those two are the machine's.
- **Generated client:** `mise run app:client` runs the openapi-generator command of spec 6.1 into `app/shared/build/openapi-tmp`, copies `src/commonMain/kotlin/**` over `app/shared/src/commonMain/kotlin/com/taldro/app/api/generated` and deletes everything else the generator emits. `mise run app:client:check` generates into a temp directory and diffs against the committed directory; it runs in the `pre-push` hook and in the CI `app` job. Whenever `api/openapi.json` changes on `main`, the next app task starts by running `app:client` and committing the diff. Never edit a generated file; if the generator output is wrong, fix `api/openapi.json` through the API plan.
- **Staging versus a local API.** `commonTest` needs nothing running. `connectedDebugAndroidTest` needs the AVD only. Task 2's spike (spec 11.6) runs against staging and `api/openapi.json`. Maestro gates run against **staging** (`TALDRO_E2E_BASE_URL=https://staging.api.taldro.com`), which is what every gate below means by "green". A local API is the fallback when staging is down or when a flow needs an API change not yet deployed: `docker compose -f compose.test.yml up -d` publishes the API on host port 8090, the emulator reaches it at `http://10.0.2.2:8090` (`TALDRO_E2E_BASE_URL=http://10.0.2.2:8090`), and the seed token is the one `POST /auth/register` returns for the first (bootstrap) user of that fresh database. A gate run against a local API is reported as such, never as a staging run.
- **The Android SDK, in every worktree.** `ANDROID_HOME` is exported by no shell profile on this machine and `app/local.properties` is gitignored, so a fresh `git worktree add` gives a tree where every `./gradlew` stops at AGP's *SDK location not found*. Task 1 puts `ANDROID_HOME` in `.mise.toml`'s `[env]`, which covers `mise run app:*` and `mise run check` everywhere; **step 1 of every task that runs Gradle also writes `app/local.properties`** (`printf 'sdk.dir=%s\n' "${ANDROID_HOME:-$HOME/Android/Sdk}" > app/local.properties`) so a bare `./gradlew` from `app/` works too. Scripts address `adb`, `aapt2`, `apksigner` and `emulator` through that root, never bare.
- **Lints before commit:** from `app/`, two invocations, in this order:

  ```bash
  ./gradlew --no-daemon ktlintFormat --no-build-cache
  ./gradlew --no-daemon ktlintCheck detekt
  ```

  Never name the three tasks in one build: under `org.gradle.parallel=true` nothing orders `ktlintCheck` after `ktlintFormat`, so the check can run first and fail on a line the format was about to rewrite, and with `org.gradle.caching=true` a cache hit restores `ktlintFormat` without rewriting a single file — `--no-build-cache` is what makes it format. `ktlintFormat` cannot wrap a long comment line (`app/.editorconfig` sets `max_line_length = 120`); `ktlintCheck` reports it with its file and column, and it is wrapped by hand. `./gradlew :androidApp:verifyReleaseManifest` whenever the manifest or the debug source set changed.
- **Paths.** `shared/…` means `app/shared/src/commonMain/kotlin/com/taldro/app/…`; `androidMain/…`, `commonTest/…`, `androidUnitTest/…` are the sibling source sets of `app/shared/src/`; `androidApp/…` means `app/androidApp/src/main/kotlin/com/taldro/app/android/…` (`debug/…`, `androidTest/…` its sibling source sets); `e2e/…` means `app/e2e/…`. Other paths are relative to the repository root.

## File structure

Spec section 8, with the task that creates each file. Files marked `+` are named by this plan (test fakes and tooling the spec implies but does not list).

```
app/
  settings.gradle.kts                  includes :shared, :androidApp                                   (1)
  build.gradle.kts                     plugin versions from the catalog, ktlint, detekt                 (1)
  gradle/libs.versions.toml            every version in the Tech Stack; `taldro` version, release-please extra-file  (1)
  gradle/wrapper/*                     Gradle 8.14.3 wrapper                                            (1)
  shared/
    build.gradle.kts                   androidTarget(); iosArm64(); iosSimulatorArm64(); compose; serialization  (1)
    src/commonMain/kotlin/com/taldro/app/
      api/generated/                   openapi-generator output, committed, never edited                (2)
      net/
        TaldroClient.kt                HttpClient, GeneratedApis, call {}, raw {}, onUnauthorized       (2)
        PatchBody.kt                   NullableField, patchBody()                                       (2)
        ApiResult.kt                   Ok / Err                                                         (2)
        TaldroError.kt                 sealed error + FieldError                                        (2)
        ErrorParser.kt                 envelope → TaldroError, status fallbacks, details.resource       (2)
        BaseUrl.kt                     StateFlow<String> holder (origin only), default and validation   (2)
        Requests.kt                    + only if the 11.6 fallback is needed: one Ktor request per endpoint  (2)
      auth/
        StoredSession.kt               the persisted session                                            (3)
        TokenStore.kt                  interface + expect fun tokenStore()                              (3)
        ActiveInventory.kt             read side of the active inventory + gone flow                    (3)
        SessionParts.kt                nullable parts Session resets, filled per task                   (3)
        SessionCommand.kt              SwitchInventory                                                  (3)
        Session.kt                     restore, signIn, signOut, selectInventory(summary), clearNotice (3); selectInventory(id),
                                       onInventoryGone, mustPickInventory, command handler (4)
        SignOutReason.kt  SessionNotice.kt                                                              (3)
      cache/
        ItemCache.kt                   item by id, write-recency bound, pure get                        (6)
        ListCache.kt  Cached.kt        keyed flows with TTL and stale-while-revalidate                  (4)
        Bounded.kt                     insertion-ordered map with a cap; evicts the oldest write        (4)
      index/
        TagIndex.kt  IndexEntry.kt  IndexState.kt  IndexJournal.kt                                      (6)
      repo/
        AccountRepository.kt           login, register, logout, me (3); display name, password, tokens (13)
        InventoryRepository.kt         list, create, preview, accept, leave (4); members, invites (13)
        ItemRepository.kt  LookupRepository.kt  TrashRepository.kt                                      (6)
      scan/
        ScannedTag.kt (3; companion nfc/uidHex 5)  ScanSource.kt (3)
        TagScanner.kt  ScannerState.kt  CodeScanner.kt  CodeScannerState.kt                    (5)
        CameraPreview.kt               expect composable; needs every actual, so it waits for 12          (12)
        InjectedTagScanner.kt  CompositeTagScanner.kt  TagHygiene.kt                                    (5)
        Resolution.kt  ScanResolver.kt  ResolveStep.kt                                                  (6)
        ScanContext.kt  ScanState.kt  ScanInput.kt  ScanEffect.kt  ScanMachine.kt  ScanEvent.kt  ScanPipeline.kt  (7)
      tape/
        Tape.kt  TapeRow.kt  RowStatus.kt  RowEffect.kt  JobRef.kt  TapeUndo.kt                         (7)
      job/
        JobController.kt  JobKind.kt  RowOutcome.kt  RefusalReason.kt  ControllerFactory.kt            (7)
        MoveController.kt  RestoreController.kt  LinkTagController.kt  CreateController.kt  QuantityController.kt  (8)
        StowController.kt                                                                               (9)
      platform/
        HttpEngine.kt                  expect fun httpEngine()                                          (2)
        Clock.kt                       AppClock, SystemClock                                            (3)
        Haptics.kt                     interface, Feedback, expect fun haptics()                        (5)
        DeviceModel.kt                 expect fun deviceModel() — its own file; SignIn needs it in 3      (3)
        SystemSettings.kt              expect openNfcSystemSettings(), openAppSystemSettings() (5); appVersion(), shareText() (13)
        ScannerPreferences.kt          keepAwake / haptics toggles, in memory; AppGraph.preferences       (13)
        LastBaseUrl.kt                 interface + expect fun lastBaseUrl(); the SignIn prefill of 4.1, persisted
                                       outside the session record a sign-out wipes                        (13)
        KeepScreenOn.kt                expect composable                                                (5)
        ImageCompress.kt               expect compressForUpload                                         (12)
        ImageSource.kt                 interface + expect rememberImageSource()                         (12)
      images/
        ImageLoaderFactory.kt  ImageRef.kt  ImageRefMapper.kt                                           (6)
      vm/
        SignInViewModel.kt (3)  InventoriesViewModel.kt (4)  ScanViewModel.kt (7)  BrowseViewModel.kt (10)
        ItemViewModel.kt (11)  PhotoViewModel.kt (12)  SettingsViewModel.kt  MembersViewModel.kt (13)
      ui/
        TaldroApp.kt                   theme, graph switch (3), NavHost, sheet host + ScanContext provider (7), lifecycle arming (5),
                                       the sheet host's body with its BackHandler and resolve.handle, and ScanNavigationCollector (8)  (1)
        ArmScannerWhileResumed.kt +    arms/disarms the scanner with the Main graph's lifecycle          (5)
        nav/Routes.kt  nav/Navigator.kt  nav/TaldroNavHost.kt                                           (3)
        TestTags.kt +                  object Tags: every testTag constant and builder                     (1, grown per task)
        theme/Color.kt  theme/ExtendedColors.kt  theme/Type.kt  theme/Theme.kt                          (1)
        components/ThumbBar.kt  StateBackdrop.kt  TapeStrip.kt  TapeRowView.kt  ErrorBanner.kt  ProgressHairline.kt  QueuedChip.kt  (7)
        components/QuantityStepper.kt  HoldToConfirm.kt                                                 (8)
        components/ItemRow.kt  Breadcrumb.kt                                                            (10)
        screens/ScanScreen.kt          placeholder with scan.root + scan.state (1); inventory chip and notice line (4); idle mode (7);
                                       Stow mode (9); camera mode (12); KeepScreenOn(keepAwake) in the wrapper (13)
        screens/SignInScreen.kt (3)  InventoriesScreen.kt (4)  ResolveSheet.kt (8)  StowPanel.kt (9)
        screens/BrowseScreen.kt (10)  ItemScreen.kt (11)  CameraPanel.kt  PhotoScreen.kt (12)  SettingsScreen.kt  MembersScreen.kt (13)
      di/AppGraph.kt                   constructor wiring in the order of the Shared interfaces section; grows per task, order never changes  (1)
    src/androidMain/kotlin/com/taldro/app/
      platform/PlatformContext.kt      Context holder initialised by TaldroApplication                  (1)
      platform/HttpEngine.android.kt   OkHttp engine                                                    (2)
      platform/Haptics.android.kt  SystemSettings.android.kt  KeepScreenOn.android.kt                   (5)
      platform/ImageCompress.android.kt  ImageSource.android.kt                                         (12)
      platform/LastBaseUrl.android.kt  SharedPreferences                                                (13)
      auth/TokenStore.android.kt       DataStore + AndroidKeyStore envelope                             (3)
      scan/NfcTagScanner.kt            reader mode over NfcAdapter                                      (5)
      scan/MlKitCodeScanner.kt  CameraPreview.android.kt                                                (12)
    src/iosMain/                       the not-implemented actual of every expect seam — an expect with no actual
                                       fails the Apple-target compile, so 2, 3, 5, 12 and 13 each add theirs (1)
      platform/LastBaseUrl.ios.kt      the one real actual there: NSUserDefaults needs no view controller    (13)
    src/commonTest/kotlin/com/taldro/app/
      fake/FakeTaldroServer.kt         Ktor MockEngine handler; canned bodies (2), `clock` parameter and the engine on
                                       Dispatchers.Unconfined (3), full in-memory model (6)
      fake/FakeTokenStore.kt  fake/FakeClock.kt +  fake/TestGraph.kt                                    (3)
      fake/FakeHaptics.kt  fake/FakeTagScanner.kt                                                       (5)
      fake/Fixtures.kt +               seedInventory(): the e2e fixture shelf of 9.5 in memory                (6)
      net/ErrorParserTest.kt  net/TaldroClientTest.kt  net/PatchBodyTest.kt                             (2; Coil case 6)
      net/LastBaseUrlTest.kt           BaseUrl's onSet and boot()'s last-origin arm                      (13)
      auth/SessionTest.kt              (3; extended 4, 7)
      vm/SignInViewModelTest.kt (3)  vm/InventoriesViewModelTest.kt (4)  vm/BrowseViewModelTest.kt (10)
      vm/ItemViewModelTest.kt (11)  vm/PhotoViewModelTest.kt (12)  vm/SettingsViewModelTest.kt  vm/MembersViewModelTest.kt (13)
      vm/ScanViewModelTest.kt +        (9)
      cache/ListCacheTest.kt (4)  cache/ItemCacheTest.kt (6)
      scan/TagHygieneTest.kt  scan/CompositeTagScannerTest.kt +  scan/InjectedTagScannerTest.kt +  scan/ScannedTagTest.kt +   (5)
      scan/ScanResolverTest.kt (6)  scan/ScanMachineTest.kt  scan/ScanPipelineTest.kt (7; extended 8, 9, 11)
      index/TagIndexTest.kt  index/TagIndexPropertyTest.kt  repo/ItemRepositoryTest.kt                  (6)
      tape/TapeTest.kt  tape/TapeUndoTest.kt                                                            (7)
      job/ControllerMatrixTest.kt  job/LinkTagControllerTest.kt (8)  job/StowControllerTest.kt (9)
      cache/BoundedTest.kt +           (4, inside ListCacheTest)
    src/androidUnitTest/kotlin/com/taldro/app/
      auth/TokenStoreTest.kt           Robolectric                                                      (3)
      ui/nav/NavigatorTest.kt +        Robolectric over a TestNavHostController — NavHostController is an
                                       expect class with no common constructor and no KMP navigation-testing
                                       artifact exists, so it cannot live in commonTest                   (11)
      platform/AndroidHapticsTest.kt + Robolectric                                                      (5)
      platform/ImageCompressTest.kt    Robolectric                                                      (12)
  androidApp/
    build.gradle.kts                   applicationId, debug suffix, minSdk 28, signing from env, verifyReleaseManifest  (1)
    src/main/AndroidManifest.xml       NFC (not required), CAMERA, INTERNET; MainActivity singleTask portrait  (1)
    src/main/kotlin/com/taldro/app/android/
      TaldroApplication.kt             PlatformContext, AppGraph, ImageLoader (1); one graph per distinct launch Extras (7)
      MainActivity.kt                  setContent { Box(Modifier.semantics { testTagsAsResourceId = true }) { TaldroApp(graph) } }; NFC adapter state receiver  (1; receiver 5)
    src/debug/AndroidManifest.xml      DebugScanReceiver, DebugScanLinkActivity with the taldro-debug scheme  (5)
    src/release/kotlin/com/taldro/app/android/
      LaunchExtras.kt                  returns Extras(null, false)                                      (1)
      BuildHooks.kt +                  tagScanner(nfc) = the NFC scanner alone; httpEngine() = platform httpEngine()  (5)
    src/debug/kotlin/com/taldro/app/android/
      LaunchExtras.kt                  reads base_url and force_no_index from the launch intent; same
                                       package and signature as the release one — a build type's sources are
                                       *added* to main, so neither may live in main                      (1)
      BuildHooks.kt +                  CompositeTagScanner(nfc, DebugGraph.injector); DebugGraph.engineOverride
                                       ?: httpEngine(); same package and signature as the release one     (5)
    src/debug/kotlin/com/taldro/app/android/debug/
      DebugScanInjector.kt  DebugScanReceiver.kt  DebugScanLinkActivity.kt  DebugGraph.kt              (5)
    src/androidTest/kotlin/com/taldro/app/android/
      SmokeTest.kt                     (1: Idle; 3: a cleared launch opens SignIn; 7: Resolved.Unknown; 8: resolve.sheet)
      DebugInjectorTest.kt             (5)
      TestTagAuditTest.kt              (14)
  e2e/
    run.sh                             steps 1, 2, 6, --flows, --skip-build (1); steps 3–5 and 7, and step 2's
                                       -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true, without which AGP
                                       uninstalls the app every flow then launches (3; task 4 adds that property if 3
                                       merged without it); set_scene_image before the Maestro pass when flow 09 runs
                                       (12); full pass 1 + 2 wiring, report (14 — which replaces the file whole, so
                                       step 6 diffs against 1, 3 and 12 first)
    lib.sh                             set_scene_image, emulator helpers                                (1)
    seed.sh                            pass1 / pass2 provisioning, fixtures, exports, teardown; every call waits out a 503
                                       per its Retry-After (3); qr/<RUN_ID>.png (12)
    verify-lookup-encoding.sh          QR payload round trip through GET /lookup/{tag}                  (2)
    README.md                          how to run, what is untested (NFC), attaching screenshots        (14)
    flows/subflows/sign-in.yaml        (4)
    flows/02-register-invite.yaml (3)  01-login.yaml  03-create-inventory.yaml (4)  06-link-unknown-tag.yaml (8)
    flows/08-rapid-add.yaml (9)  11a-restore.yaml (10)  04-create-item-properties.yaml  07-open-known-tag.yaml  10-move-item.yaml  11b-trash-item.yaml  13-create-and-tag.yaml (11)
    flows/05-photo.yaml  09-qr-virtual-scene.yaml (12)  12-logout.yaml (13)
    qr/  out/                          generated per run; gitignored
.mise.toml                             + java, ktlint, maestro pins; [env] ANDROID_HOME; tasks app:build, app:test, app:lint, app:check (one
                                       Gradle build, what `check` depends on), app:e2e (1); app:client, app:client:check (2);
                                       :androidApp:compileDebugAndroidTestKotlin appended to app:check, in the commit that adds the
                                       same step to the CI `app` job, so `mise run check` runs what CI runs (4)  (1, 2, 4)
lefthook.yml                           + pre-commit ktlint on app/; pre-push app:client:check            (1, 2)
.github/workflows/ci.yml               + `app` job (ktlint, detekt, client freshness — that one step from the repository
                                       root, not from app/ — unit tests incl. testReleaseUnitTest,
                                       :shared:compileCommonMainKotlinMetadata, :shared:compileKotlinIosArm64 and
                                       :shared:compileKotlinIosSimulatorArm64 (2), assembleDebug, verifyReleaseManifest,
                                       :androidApp:compileDebugAndroidTestKotlin — the only thing in CI that compiles
                                       androidApp/src/androidTest, no emulator needed (4) — APK artifact)   (1, 2, 4)
.github/workflows/release.yml          + signed release APK step (task 1 adds the Gradle side; the workflow step lands with it)
.env.e2e.example                       TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN, RUN_ID — delivery task 7 owns it but has not
                                       merged, so task 1 creates it with that task's content plus RUN_ID  (1)
```

## Task index

One row per spec section 13 task, in order. The gate is what closes the task's PR; every gate names only tests and flows whose screens and hooks that task or an earlier one delivers.

| # | File | Delivers | Gate |
|---|---|---|---|
| 1 | `01-gradle-skeleton.md` | Gradle skeleton, app shell, runner skeleton: catalog with every version, `shared` with Android + iOS targets and Compose, `androidApp` with ids, minSdk 28, signing from `ANDROID_*`, `verifyReleaseManifest`; manifest; `TaldroApplication`, `MainActivity` with the root semantics node, `LaunchExtras` (main no-op, debug reader); `TaldroApp`, theme; `ScanScreen` placeholder (`scan.root`, `scan.state` = `Idle`); ktlint + detekt; `SmokeTest` v1; `run.sh` steps 1, 2, 6 with `--flows`/`--skip-build`, `lib.sh`; mise tasks `app:e2e`, `app:build`, `app:test`, `app:lint`, `[env] ANDROID_HOME`; CI `app` job | `assembleDebug` and `assembleRelease` green; `verifyReleaseManifest` passes on release and fails on a deliberately added debug receiver; `SmokeTest` asserts `scan.state` through `run.sh` on `taldro-e2e`; CI `app` job green |
| 2 | `02-generated-client.md` | Generated client committed, `app:client` / `app:client:check` in `lefthook.yml` pre-push and CI; `TaldroClient`, `PatchBody`, `ApiResult`, `TaldroError`, `ErrorParser`, `BaseUrl`, `httpEngine()` + OkHttp actual; `FakeTaldroServer` v1 (canned bodies); the spec 11.6 spike (ApiClient over an external `HttpClient`, PATCH nullability, `verify-lookup-encoding.sh`, restore body, accept body, `GET` on a trashed item, `details.resource` for an inventory) | `ErrorParserTest` (one recorded body per code of API section 11), `PatchBodyTest`, `TaldroClientTest` (bearer, timeout, GET-only retry, `x-request-id`, 401 hook, no-token short-circuit), `app:client:check` clean, spike findings in the PR |
| 3 | `03-session-signin.md` | `StoredSession`, `TokenStore` + Android envelope, `ActiveInventory`, `SessionParts` (all null), `SessionCommand` + unlimited channel first in `AppGraph`, `Session` in its final signature (restore, signIn, signOut, mutex rules, wipe order, null parts skipped), `SignOutReason`, `SessionNotice`, `AppClock`; `Routes`, `Navigator` (all three functions), `TaldroNavHost`, graph switch; `SignInViewModel`, `SignInScreen`; `AccountRepository` (login, register, logout, me); `FakeClock`, `FakeTokenStore`, `TestGraph` (the index suppressed unless a test passes `forceNoIndex = false`), `FakeTaldroServer`'s engine on `Dispatchers.Unconfined`; `seed.sh` (every call waits out a 503 per its `Retry-After`), `run.sh` steps 3–5 and 7 plus `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true` on step 2 (AGP uninstalls both APKs after `connectedDebugAndroidTest` without it, and every flow from here on starts with `launchApp`); `02-register-invite.yaml` | `FakeTaldroServerTest` extended (`advanceUntilIdle()` returns with the answer in hand, a gate still holds its request), `TokenStoreTest` (Robolectric), `SessionTest` (restore valid / 401 / offline, sign-out wipe and idempotence, null parts skipped), `SignInViewModelTest` (`invalid_credentials`, `email_taken`, `invite_expired`, unknown code, empty code, `validation_failed` per field), `run.sh --flows 02` green against staging with teardown leaving nothing |
| 4 | `04-inventories.md` | `AppGraph.stateDispatcher` (`ListCache` needs the one writer here, not in 6); `ListCache`, `Cached`, `Bounded`; `InventoryRepository` (list, create, preview, accept → `InventorySummary`, leave; `reportGone`); `Session.selectInventory` ×2 with `indexRebuild` (the `ListCache` cleared except its `inventories` entry), `onInventoryGone` three phases, `mustPickInventory` (`MainNavHost` keeps Inventories on top while it holds), `SwitchInventory` handler; `InventoriesViewModel`, `InventoriesScreen` with reason line; inventory chip on `Scan`; `Role` helper; `subflows/sign-in.yaml`, `01-login.yaml`, `03-create-inventory.yaml`; the CI `app` job's `:androidApp:compileDebugAndroidTestKotlin` step and the same Gradle task appended to `.mise.toml`'s `app:check`, so `mise run check` runs what CI runs (one `ci:` commit), and `run.sh` step 2's `leaveApksInstalledAfterRun` property only if task 3 merged without it | `ListCacheTest` (TTL, stale, invalidate, write-recency, cross-thread, `clear(except)`), `InventoriesViewModelTest` (create, join by returned `id`, switch, empty, reason), `SessionTest` extended (`selectInventory` order, `onInventoryGone` ×3 without self-deadlock, `gone` collection, `SwitchInventory` with null pipeline, `mustPickInventory` raised and cleared), `:androidApp:compileDebugAndroidTestKotlin` green, `run.sh --flows 01,03` |
| 5 | `05-scanner-seams.md` | `ScannedTag`, `ScanSource`, `TagScanner`, `ScannerState`, `CodeScanner`, `CodeScannerState`, `InjectedTagScanner`, `CompositeTagScanner`, `TagHygiene`; `Haptics` + Android; `SystemSettings`, `KeepScreenOn` + actuals; `NfcTagScanner`; app-scoped arming in `TaldroApp`; debug source set (`DebugScanInjector`, `DebugScanReceiver`, `DebugScanLinkActivity`, `DebugGraph`, debug manifest); `SessionParts.scanner` | `TagHygieneTest`, `CompositeTagScannerTest` (state merge, `Armed` with only the injector), `DebugInjectorTest` (broadcast and deep link, `source`, `delay_ms`), instrumented case: broadcast on a non-`Scan` route reaches `InjectedTagScanner.tags`; `verifyReleaseManifest` still passing |
| 6 | `06-index-cache-repos.md` | `TagIndex`, `IndexEntry`, `IndexState`, `IndexJournal`; `ItemCache`; `ItemRepository` (read-modify-write, `move`/`removeImage` nulls, `children` key, invalidation), `LookupRepository`, `TrashRepository`; `Resolution`, `ResolveStep`, `ScanResolver` over `ActiveInventory`; Coil `ImageLoaderFactory`, `ImageRef`, `ImageRefMapper`; `SessionParts.itemCache`, `.index`, `.images`; `FakeTaldroServer` full model | `TagIndexTest` (paging, 5000 cap + `Partial`, `isDescendant`, `updated_at`, tag removal, journal replay, 2000 warning), `TagIndexPropertyTest`, `ItemCacheTest` (write-recency, concurrent pure reads), `ItemRepositoryTest` (GET-before-PATCH, `patch` refusal, explicit nulls, write-through, `children:` invalidation, 6.4, `reportGone`), `ScanResolverTest` (every row of 5.4, `corrected`, `force_no_index`, `Partial`), `TaldroClientTest` Coil case (bearer, 304) |
| 7 | `07-scan-pipeline.md` | `ScanState`, `ScanInput`, `ScanEffect`, `ScanMachine`, `ScanEvent`, `ScanContext`, `ScanPipeline` (single writer, `seq`, `reset`, hygiene + dedupe in `submit`, command send side, the gesture re-arm `Arm` performed in the pipeline); `tape/*` incl. `JobRef`, `TapeUndo`; `JobController`, `JobKind`, `RowOutcome`, `RefusalReason`, `ControllerFactory`; app-scoped `ScanViewModel`; `ScanContext` provider + sheet host slot in `TaldroApp`; `SessionParts.pipeline`, `.tape`; `ScanScreen` idle mode; `ThumbBar`, `StateBackdrop`, `TapeStrip`, `TapeRowView`, `ErrorBanner`, `ProgressHairline`, `QueuedChip`; `TaldroApplication.graph(extras)` building one graph per distinct launch `Extras` | `ScanMachineTest` (every row of 5.9, timers, context routing, `Queued` resume, `Queued × Done` ending Stow and releasing the waiting scan into `Idle`, `seq` mismatch, silent provisional rows), `ScanPipelineTest` (burst order, rejections create no event/row, `Overflow` rows in Stow and drops outside, taps wait, single write in flight, single-writer, `reset` mid-`PATCH`, rows on submit, a scan queued behind a write released by a settled field, the released scan taking the sheet path when `Done` ends Stow, haptics), `TapeTest`, `TapeUndoTest` (sessions, count, retry re-resolves, undo-failure table, resume after Retry undo), `SessionTest` with a real pipeline part, `SmokeTest` v2 (`scan.state` = `Resolved.Unknown` after a broadcast), alone and again after `DebugInjectorTest` in the same process |
| 8 | `08-resolve-sheet.md` | `ResolveSheet` (six variants, provisional rendering, paused auto-dismiss) in the host's in-tree scrim (`resolve.scrim`) and `Surface`, the `Unknown` name field writing `ScanContext.dirty` itself; the common back handler — the catalog alias `compose-ui-backhandler` (`org.jetbrains.compose.ui:ui-backhandler`, `version.ref = "compose-multiplatform"`), `implementation(libs.compose.ui.backhandler)` in `commonMain.dependencies` and the opt-in, which task 8 writes as `@OptIn(ExperimentalComposeUiApi::class)` at its own call site rather than module-wide, so each later consumer carries its own; all three owned here because this is the first task that needs them (9, 11 and 12 only consume them) — on the sheet, where Back dismisses it and the state returns to `Idle` (4.4); the drag-to-expand handle `resolve.handle` (spec 3.3: opens at 45 %, a vertical drag snaps it to full height, with an accessibility action to expand so the gesture is not the only way); `QuantityStepper`, `HoldToConfirm`; `MoveController`, `RestoreController`, `CreateController`, `QuantityController`, `LinkTagController`; `ScanNavigationCollector`, its **Open** and picker arms left as no-ops until tasks 11 and 10 declare `ItemRoute` and `BrowseRoute`; `Switch` / `Pick(n)` → `SessionCommand.SwitchInventory`; `06-link-unknown-tag.yaml` | `ControllerMatrixTest`, `LinkTagControllerTest` (read-modify-write, `TagTaken` local and server, elsewhere allowed), `ScanMachineTest` extended (sheet actions, `Switch`/`Pick(n)` → `Idle`), `ScanPipelineTest` command send, `SmokeTest` v3 (`resolve.sheet`), `run.sh --flows 06` |
| 9 | `09-stow.md` | `StowController`, `StowPanel`, Stow mode in `ScanScreen` (header, per-session count, rows, rename, Done, refusal banner with `HoldToConfirm` Switch; kept up with the queued chip while a scan waits as `Queued(resume = Stowing)`, **Done** and the banner's **Switch** shown disabled while it waits, with the chip saying why — a `SwitchInventory` reduced while `Queued` is dropped, and a `Done` ends the session and releases the waiting scan into `Idle` (task 7's `queued()` arm), which is the path a Tape row's **Open** takes and not one the button offers — and the rename field still editable, because settling it is what releases the scan), the panel's `BackHandler` (4.3: with nothing queued Back is **Done**, so the session ends through `Done` into `Idle`; with a scan queued it discards the rename field's unsaved text, which settles the field and releases the scan into `Stowing`, rather than dropping the scan and the session both), `ScanViewModel.setDirty` (the rename field writes `ScanContext.dirty` itself), `Tape.beginSession` wiring, `SwitchInventory` transition, Stow exit on `ContextChanged`, and a Tape row's **Open** settling the field and sending `Done` first — which task 7's arm answers in one transition, so the waiting scan is neither dropped nor stowed by a `StowController` behind a panel the user has left (spec 4.3), whichever side of the `Done` the field's own `FieldSettled` lands on now that it travels the events channel; `08-rapid-add.yaml` | `StowControllerTest` (all eleven rows of 5.7), matrix extended, `ScanPipelineTest` (retry/undo in Stow, `Pending` on submit rules, rows finishing after `Done`, `Overflow` under a 20-scan burst), `ScanMachineTest` (`SwitchInventory` leaving Stow, `ContextChanged` ending it), `run.sh --flows 08` in both index modes |
| 10 | `10-browse.md` | `BrowseViewModel`, `BrowseScreen` (Items/Trash tabs, search capped at 50, row body → `onOpenItem`, left at its `{}` default here and passed `navigator::pushItem` by task 11, **Enter** → level down, crumbs from the level box's `path`, crumb pop, both pick modes with selection, **Top level**, no-selection default, scan-to-pick, restore, purge, empty trash; **New item** — a `ThumbBar` name field posting `CreateItem(name, parentId)` with `tags` absent, then pushing the created `Item`; hidden for viewers, in Trash and in a pick mode); `ItemRow`, `Breadcrumb`; `scan.browse` wired (`ScanScreen`'s `onBrowse`) and the sheet's two pickers (`ScanNavigationCollector`'s `onOpenBrowse`); `11a-restore.yaml` | `BrowseViewModelTest` (debounce, levels and crumbs, open vs enter, trash refresh, descendant exclusion, `AttachTarget` with `Unknown(tag)`, `not_trashed`, scan-to-pick, tagless create at the top level and inside a level, blank name, failed create, create while searching), `run.sh --flows 11a` — the flow set does not grow, because `ItemRoute` has no destination until task 11; flow `13` proves the create end to end at task 11's gate |
| 11 | `11-item.md` | `ItemViewModel`, `ItemScreen` (inline edits, properties, tags with remove, a **Tag** field (`TagHygiene` → `ItemRepository.addTag`) and **Scan NFC tag** / **Scan QR code** beside it / `Linking`, **Browse & add inside** opening this item's own level, refresh on every return, children page, crumbs via `openAncestor`, hairline while resolving over `Item`, Move via `BrowseRoute(pickMoveOf)`, Put things in this, Trash `HoldToConfirm` → trashed variant, viewer variant, `item.gone`, `item.flash`, Back cancelling a dirty edit or a `Linking` before it pops — 4.5, through task 8's `BackHandler`, consumed here and not re-declared); every way into `Item` wired with its destination: the Tape rows' **Open** (`ScanScreen`'s `onOpenItem`), the sheet's **Open** (`ScanNavigationCollector`'s `onOpenItem`) and Browse's rows (`BrowseScreen`'s `onOpenItem`); `04`, `07`, `10`, `11b`, `13` flows | `ItemViewModelTest` (one `PATCH` per save, refresh re-fetching `path`, `removeTag`, property read-modify-write with the GET asserted, `validation_failed` → `item.fieldError.*`, 404 → gone, `Linking` refresh, dirty `Queued`, children refetch after a move, trash → trashed variant, a typed tag through the read-modify-write pair, a duplicate and a hygiene failure making no call, a 409 `tag_taken` on `item.fieldError.tags`, the dirty edge on the tag field, **Scan NFC tag** settling a typed draft, another editor discarding one), `NavigatorTest` (`androidUnitTest`, Robolectric; stack is a descending path), `ScanMachineTest` (`Linking`, same-item flash, silent provisional), `run.sh --flows 04,07,10,11b,13` and pass 2 with `07` |
| 12 | `12-camera-photo.md` | `MlKitCodeScanner`, `CameraPreview.android.kt`, `CameraPanel` (permission states, torch; opened by `scan.camera` from `ScanScreen` and by `item.tagCamera` from `ItemScreen`, where its `onCode` fills the tag draft instead of the pipeline; Back closes it — Camera → Idle, 4.3 — through task 8's `BackHandler`, consumed here and not re-declared), `ImageSource` + actual, `ImageCompress.android.kt`, `PhotoViewModel`, `PhotoScreen` (capture, view), `setImage`/`removeImage` wired, the 413 retry; `05-photo.yaml`, `09-qr-virtual-scene.yaml`, `qr/<RUN_ID>.png` in `seed.sh` | `ImageCompressTest` (Robolectric: 2048 px edge, orientation, under 2 MB), `PhotoViewModelTest` (413 retry once, 415 message, explicit `image: null`), `run.sh --flows 05,09` |
| 13 | `13-settings-members.md` | `ScannerPreferences` + `AppGraph.preferences` (the `settings.keepAwake` / haptics toggles, in memory; `ScanScreen` gains `keepAwake` for `KeepScreenOn`); `LastBaseUrl` + `expect fun lastBaseUrl()` with both actuals, `BaseUrl`'s `onSet` and `AppGraph`/`TestGraph`'s trailing `lastBaseUrl` — spec 4.1's "last used value" prefill, persisted outside the `StoredSession` record that every sign-out wipes, so it survives one; it sits here, where the server URL is on screen; `scan.settings` wired (`ScanScreen`'s `onSettings`); `SettingsViewModel`, `MembersViewModel`, `SettingsScreen` (current-token revoke as sign-out, token refetch after password change), `MembersScreen`; `InventoryRepository` members + invites + `rename` / `delete` (owner-only); `AccountRepository` display name, password, tokens, `deleteAccount`; leave with `last_owner` and the inventory-gone rule, which the inventory delete reuses; `12-logout.yaml` | `SettingsViewModelTest` (password field errors + refetch, token revoke, current-token revoke signs out, `last_owner` with ids, leave → `onInventoryGone`, best-effort logout, rename sending only `{"name"}`, inventory delete → `onInventoryGone`, account delete sending the typed password with `invalid_credentials` on that field and `last_owner` listing the orphans, both inventory writes refused for a non-owner), `MembersViewModelTest` (role change, remove, invite create with expiry and cap, revoke, editor sees no admin controls), `LastBaseUrlTest` (a refused origin is never remembered; an accepted one outlives a sign-out and the next process), `run.sh --flows 12` |
| 14 | `14-e2e-audit.md` | `TestTagAuditTest` over every route; full pass 1 + pass 2 wiring in `run.sh`; `out/<RUN_ID>/` collection and report; **asserts** the user-b teardown (task 3's `seed.sh` writes it — flow `02` is what creates user b and task 3's gate already requires the run to leave nothing behind); PR screenshot convention; `e2e/README.md` | audit passing on every route; `mise run app:e2e` green on staging twice in a row from a clean emulator; teardown leaving no `e2e-*` inventories on success and all of them on a forced failure |

Dependencies: 1 → 2 (which also needs `api/openapi.json` on `main` and a reachable API) → 3 → 4; 5 needs 3 (it consumes `AppClock`, `ScannedTag`, `ScanSource`, `ScannerPart`, `SessionParts`, `TestGraph` and the graph switch, and `httpEngine()` from 2); 6 needs 2 and 4; 7 needs 5 and 6; 8 needs 7; 9 needs 8; 10 needs 8; 11 needs 8 and 10; 12 needs 5 and 11; 13 needs 8 (`HoldToConfirm` is task 8's, and leave / remove member / revoke token are all hold-to-confirm); 14 needs everything. 5 can run beside 4, and 13 beside 9–12.

## Shared interfaces

These names are used across tasks. The task that introduces one defines it in full; later tasks use it as written here. Signatures the spec gives are copied verbatim (spec section in the comment); where the spec leaves a type unnamed, this section names it and the task files use that name. `ItemDto`, `ItemDetail`, `InventorySummary`, `MemberDto`, `InviteDto`, `InvitePreview`, `LookupMatch`, `LookupResponse`, `TrashEntry`, `ItemsPage`, `CreateItem`, `UpdateItem`, `ErrorBody`, `UserDto`, `TokenDto`, `AuthResponse`, `RegisterResponse` are the generated models in `com.taldro.app.api.generated.models` (the list pinned in Global Constraints); task 2 records the committed client's names and the task files follow the generator where it still differs. **Every model name below is the pinned one.** The POST body is `CreateItem` and the PATCH body is `UpdateItem`; no `ItemWrite` schema exists.

### net (task 2; spec 6.1, 6.7)

```kotlin
package com.taldro.app.net

class BaseUrl(initial: String = DEFAULT, onSet: (String) -> Unit = {}) {   // onSet (13): run after a successful set, with the
                                                                  // normalised origin; AppGraph hands it LastBaseUrl.write
    val value: StateFlow<String>                                  // origin only, no trailing slash, no /api/v1
    fun set(origin: String): Result<Unit>                         // validates scheme http/https and no path; stored on success
    companion object {
        const val DEFAULT = "https://api.taldro.com"
        fun normalize(origin: String): Result<String>             // trims, drops trailing slashes, lower-cases the host; the failure message is the field's copy
    }
}

class TaldroClient(
    private val baseUrl: StateFlow<String>,        // origin only, e.g. https://staging.api.taldro.com
    private val token: () -> String?,
    engine: HttpClientEngine,
    debug: Boolean,
) {
    val json: Json                             // Json { ignoreUnknownKeys = true; explicitNulls = false }; also used by patchBody
    val http: HttpClient                       // shared with Coil
    val apis: GeneratedApis                    // one property per generated *Api, bound to `http`
    var onUnauthorized: () -> Unit             // assigned by AppGraph once Session exists; breaks the Session ↔ client cycle
    /** `auth = true` short-circuits to Err(Unauthorized) with no request when token() is null;
     *  `auth = false` is the anonymous form POST /auth/login, POST /auth/register and GET /invites/{code} need. */
    suspend fun <T : Any> call(auth: Boolean = true, block: suspend GeneratedApis.() -> HttpResponse<T>): ApiResult<T>
    suspend fun <T> raw(block: suspend HttpClient.() -> io.ktor.client.statement.HttpResponse, decode: KSerializer<T>, auth: Boolean = true): ApiResult<T>
    companion object { const val API_PREFIX = "/api/v1" }
}

/** One property per OpenAPI tag; the property names are fixed by the generated class names in task 2.
 *  `baseUrl` is the origin only (`https://…`, no `/api/v1`): the OpenAPI document's path keys already carry the
 *  mounted prefix, so a prefixed base would request `…/api/v1/api/v1/…`. Only TaldroClient.http's
 *  defaultRequest (and Requests.kt) use apiRoot(). Each property builds its api on access, so a base-URL change
 *  reaches the next call. */
class GeneratedApis(http: HttpClient, baseUrl: () -> String) {
    val auth: AuthApi; val account: AccountApi          // every /me route is tagged `account`; there is no MeApi
    val inventories: InventoriesApi; val members: MembersApi
    val invites: InvitesApi; val items: ItemsApi; val trash: TrashApi
    @Deprecated("…", level = DeprecationLevel.WARNING)
    val lookup: LookupApi                               // corrupts a tag holding `/`, `?` or `#`; both lookup routes go through
                                                        // TaldroClient.raw {} with io.ktor.http.encodeURLPathPart() on the tag (task 6)
}

sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T, val requestId: String?) : ApiResult<T>
    data class Err(val error: TaldroError) : ApiResult<Nothing>
}
inline fun <T, R> ApiResult<T>.map(f: (T) -> R): ApiResult<R>
inline fun <T> ApiResult<T>.onOk(f: (T) -> Unit): ApiResult<T>
inline fun <T> ApiResult<T>.onErr(f: (TaldroError) -> Unit): ApiResult<T>

/** The fields of the item write model whose JSON null is a write, not an omission (API section 9). */
enum class NullableField(val json: String) { PARENT_ID("parent_id"), IMAGE("image") }

/** `write` encoded with unset fields omitted, plus `nulls` written as JSON null.
 *  The PATCH body schema is `UpdateItem`; the POST body schema is `CreateItem`. There is no `ItemWrite`. */
fun patchBody(json: Json, write: UpdateItem, nulls: Set<NullableField> = emptySet()): JsonObject =
    JsonObject(json.encodeToJsonElement(write).jsonObject + nulls.associate { it.json to JsonNull })

/** The UI-facing field error. The generator also emits a `models.FieldError`, which nothing uses; a file importing both qualifies. */
data class FieldError(val field: String, val message: String)

sealed interface TaldroError {
    val status: Int?; val message: String; val requestId: String?
    /** The API `code`, or `network` / `timeout` / `overflow` for client-side errors; what `*.errorCode` nodes render.
     *  `Server` answers by status, not by the envelope: `internal` (500), `unavailable` (503), else `server`. */
    val code: String
    data class Unauthorized(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError            // 401 unauthorized
    data class InvalidCredentials(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError      // 401 invalid_credentials
    data class Forbidden(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError               // 403 forbidden
    data class NotFound(val resource: String?, override val status: Int?, override val message: String, override val requestId: String?) : TaldroError   // 404; details.resource
    data class Timeout(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError                 // 408 timeout, client timeouts
    data class EmailTaken(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError              // 409 email_taken
    data class TagTaken(val tag: String, val itemId: String, override val status: Int?, override val message: String, override val requestId: String?) : TaldroError   // 409; details.tag, details.item_id
    data class Cycle(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError                   // 409 cycle
    data class LastOwner(val inventoryIds: List<String>, override val status: Int?, override val message: String, override val requestId: String?) : TaldroError   // 409; details.inventory_ids
    data class NotTrashed(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError              // 409 not_trashed
    data class InviteExpired(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError           // 410 invite_expired
    data class PayloadTooLarge(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError         // 413 payload_too_large
    data class UnsupportedMedia(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError        // 415 unsupported_media_type
    data class Validation(val fields: List<FieldError>, override val status: Int?, override val message: String, override val requestId: String?) : TaldroError   // 422; details[].field/message
    data class BadRequest(override val status: Int?, override val message: String, override val requestId: String?) : TaldroError              // 400 bad_request
    data class Server(override val status: Int, override val message: String, override val requestId: String?) : TaldroError                  // 500 internal, 503 unavailable, unknown code, unparsable body
    data class Network(val cause: Throwable) : TaldroError                                                                                    // status null, code "network"
    data object Overflow : TaldroError                                                                                                        // client only: the scan channel was full (5.6); status null, code "overflow"
}

/** Envelope → TaldroError. Unparsable body → Server(status); SocketTimeoutException / HttpRequestTimeoutException → Timeout; other IOException → Network. */
object ErrorParser {
    fun parse(status: Int, body: String?, requestId: String?): TaldroError
    fun fromThrowable(t: Throwable): TaldroError
    /** The `details.resource` value api/openapi.json enumerates for an inventory; read in task 2 and fixed here. */
    const val RESOURCE_INVENTORY: String = "inventory"
}
```

### auth (task 3; `selectInventory(id)`, `onInventoryGone`, `mustPickInventory`, the command handler and `Role` task 4; spec 6.2, 6.8)

```kotlin
package com.taldro.app.auth

data class StoredSession(
    val baseUrl: String,
    val token: String,
    val userId: String,
    val activeInventoryId: String?,
)

interface TokenStore {
    suspend fun read(): StoredSession?
    suspend fun write(session: StoredSession)
    suspend fun clear()
}

expect fun tokenStore(): TokenStore
// Android: DataStore<Preferences> file taldro_session.preferences_pb; keys base_url, user_id, active_inventory_id clear,
// token as base64(iv ‖ ciphertext), AES/GCM/NoPadding, 256-bit key in AndroidKeyStore alias "taldro_token",
// setUserAuthenticationRequired(false), fresh 12-byte IV per write; a decrypt failure reads as null.

/** Read side of "which inventory is active". Built first in AppGraph, written only by Session, read by
 *  TagIndex, ScanResolver, the repositories and the controllers, so none of them depends on Session. */
class ActiveInventory {
    val current: StateFlow<InventorySummary?>
    val id: String? get() = current.value?.id
    /** A 404 whose `details.resource` names the inventory is reported here by the repositories (6.8);
     *  Session collects it. SharedFlow(replay = 0, extraBufferCapacity = 4, DROP_OLDEST). */
    val gone: SharedFlow<String>
    fun reportGone(inventoryId: String)
    internal fun set(summary: InventorySummary?)       // Session only
}

/** Everything Session resets or clears, in the fixed order of 11.4. Each field is null until the task
 *  that builds it (section 13) and in tests that do not need it; the constructor never changes.
 *  The fields are typed with six **top-level** one-method seams declared in this same file by task 3 — not with
 *  the concrete classes, none of which exists when `auth/SessionParts.kt` is written, and not nested under a
 *  `SessionPart` namespace, which nothing declares. Tasks 5–7 make the concrete classes implement them
 *  (`interface TagScanner : ScannerPart`, `class Tape : ClearablePart`, `class ScanPipeline : PipelinePart`,
 *  `class ItemCache : ClearablePart`, `class TagIndex : IndexPart`, `class ListCache : ListCachePart`, and an
 *  `object : ImageCachePart` adapter around Coil). Only `ListCachePart` is ever widened: task 3 ships it as
 *  `fun interface ListCachePart { fun clear() }`, and task 4 gives `clear` its `except` and adds `put`, which makes it a plain
 *  `interface`. An override may not repeat a default, so both defaults live on the seam. */
interface PipelinePart { suspend fun reset(); fun submit(tag: ScannedTag) }              // task 7 implements
fun interface ClearablePart { suspend fun clear() }                                     // Tape, ItemCache
interface IndexPart : ClearablePart { suspend fun rebuild() }                            // TagIndex
interface ListCachePart {                                                               // ListCache; the shape after task 4
    fun clear(except: String? = null)            // every entry but `except`: sign-out and 6.8 clear all, a selection keeps ListKeys.INVENTORIES
    fun <T> put(key: String, value: T, ttl: Duration = ListKeys.ttlOf(key))   // how refreshInventories replaces the `inventories` entry
}
fun interface ImageCachePart { fun clearAll() }                                          // the Coil adapter
fun interface ScannerPart { suspend fun disarm() }                                       // TagScanner

class SessionParts(
    val pipeline: PipelinePart? = null,     // task 7 (ScanPipeline)
    val tape: ClearablePart? = null,        // task 7 (Tape)
    val itemCache: ClearablePart? = null,   // task 6 (ItemCache)
    val listCache: ListCachePart? = null,   // task 4 (ListCache)
    val index: IndexPart? = null,           // task 6 (TagIndex)
    val images: ImageCachePart? = null,     // task 6; Coil memory and disk caches
    val scanner: ScannerPart? = null,       // task 5 (TagScanner)
)

/** What the scan pipeline may ask the session to do. Sent by ScanPipeline effects (5.9), collected by
 *  Session on the application scope; the pipeline never holds or calls Session. */
sealed interface SessionCommand {
    /** Switch to `inventoryId`; when `resubmit` is set, feed it to `pipeline.submit` once the index is rebuilt. */
    data class SwitchInventory(val inventoryId: String, val resubmit: ScannedTag?) : SessionCommand
}

/** Thrown by selectInventory(id) when the id is not in `inventories` even after refreshInventories(); the caller hands the id
 *  to ActiveInventory.reportGone and 6.8 takes over. Declared in Session.kt. */
class InventoryGone(val inventoryId: String) : Exception()

enum class SignOutReason { Expired, UserRequested }     // Expired: 401 from any call, or restore() rejected; UserRequested: Settings › Sign out, revoke of the current token

sealed interface SessionNotice {
    data class SignedOut(val reason: SignOutReason) : SessionNotice        // "Signed out — your token was revoked" on SignIn
    data class AccessLost(val inventoryName: String) : SessionNotice       // "You no longer have access to <name>" on Inventories or Scan
    data object Offline : SessionNotice                                    // restore() network failure: "No connection" banner on Scan
}

sealed interface RestoreResult {
    data object NoSession : RestoreResult                                          // nothing stored, or GET /me answered 401 and the store was wiped
    data class Restored(val session: StoredSession, val activeSelected: Boolean) : RestoreResult   // activeSelected = false → mustPickInventory is up (4),
                                                                                                   // so the Main graph opens on Inventories
    data class Offline(val session: StoredSession) : RestoreResult                 // GET /me failed on the network; session kept; Scan with SessionNotice.Offline
}

class Session(
    private val store: TokenStore, private val client: TaldroClient,
    private val activeInventory: ActiveInventory, private val parts: SessionParts,
    private val commands: ReceiveChannel<SessionCommand>,   // Channel(UNLIMITED), built first in AppGraph; the send side goes to ScanPipeline
    private val scope: CoroutineScope,      // the application scope; outlives pipeline.reset(), so the onUnauthorized hook
                                            // and the command handler launched on it cannot cancel themselves
) {
    val current: StateFlow<StoredSession?>
    val user: StateFlow<UserDto?>
    val inventories: StateFlow<List<InventorySummary>>
    val active: StateFlow<InventorySummary?> get() = activeInventory.current   // role comes from here
    val notice: StateFlow<SessionNotice?>             // "Signed out — …", "You no longer have access to …"
    var indexRebuild: Job?; private set               // the rebuild launched by the last selectInventory; joined by the command handler
    suspend fun restore(): RestoreResult              // read → GET /me → GET /inventories → pick active
    suspend fun signIn(baseUrl: String, token: String, user: UserDto)
    /** Task 4. True while the signed-in user must choose: nothing is active and there is not exactly one inventory to select
     *  automatically — a single one is selected without asking, by restore() and by SignInViewModel.finish (3). Raised by
     *  restore(), by the refreshInventories() that follows a login and by onInventoryGone leaving zero or several; cleared by
     *  a selection and by signOut. A state, not an event: restore() raises it inside AppGraph.boot(), before the Main graph
     *  exists, and a late subscriber still reads it. MainNavHost collects it and keeps Inventories on top while it is true. */
    val mustPickInventory: StateFlow<Boolean>
    suspend fun refreshInventories(): ApiResult<List<InventorySummary>>   // task 4 returns the result: 6.8 phase one has to tell
                                                      // "still listed" from "the refetch failed". GET /inventories, never under
                                                      // sessionMutex; on 2xx replaces `inventories` and the `inventories` ListCache entry;
                                                      // then, signed in with nothing active and not exactly one listed, raises mustPickInventory
    suspend fun selectInventory(id: String)           // `id` looked up in `inventories`; absent → refreshInventories() before the mutex is taken; still absent →
                                                      // throw InventoryGone(id). Then under sessionMutex: 1 parts.pipeline?.reset(); 2 parts.tape?.clear();
                                                      // 3 parts.itemCache?.clear() and parts.listCache?.clear(except = ListKeys.INVENTORIES) — that
                                                      // entry is per account, not per inventory (6.2 step 3); 4 store + activeInventory, mustPickInventory
                                                      // down; 5 parts.index?.clear(), then indexRebuild = scope.launch { parts.index?.rebuild() }
    suspend fun selectInventory(summary: InventorySummary)   // (3) under sessionMutex: steps 1–3, then `summary` inserted into or replacing its id in
                                                      // `inventories`, then 4–5 with `summary` as the active one; no network call — Join (4.2) hands it
                                                      // the accept response
    suspend fun onInventoryGone(inventoryId: String)  // section 6.8, three phases; also run for every value collected from activeInventory.gone on `scope`
    suspend fun signOut(reason: SignOutReason)        // idempotent; see 11.4
    fun clearNotice()                                 // this plan adds: the screen that showed `notice` clears it
}
// signIn(baseUrl, token, user) is called by SignInViewModel after login/register with the response; the view model then
// calls selectInventory(summary) for a register response (it carries the joined inventory) or, for a login, refreshInventories()
// and then selectInventory(summary) of the single inventory when exactly one is listed (3); with zero or several, that refresh
// has raised mustPickInventory (4). The `Role` helper every mutating control reads (task 4):
enum class Role(val wire: String) { VIEWER("viewer"), EDITOR("editor"), OWNER("owner"); val canEdit get() = this != VIEWER; val isOwner get() = this == OWNER
                                    companion object { fun fromWire(wire: String): Role } }
fun InventorySummary.role(): Role                    // parses the generated `role` field
val InventorySummary?.canEdit: Boolean; val InventorySummary?.isOwner: Boolean   // false for null: nothing active means no mutating control
fun Role.toWire(): com.taldro.app.api.generated.models.Role; fun com.taldro.app.api.generated.models.Role.toRole(): Role   // (13) the generated enum shares the name
```

### cache (`ListCache` task 4, `ItemCache` task 6; spec 6.3)

```kotlin
package com.taldro.app.cache

class ItemCache(dispatcher: CoroutineDispatcher, val capacity: Int = 256) : ClearablePart {
    val items: StateFlow<Map<String, ItemDto>>      // insertion-ordered snapshot, newest write last
    fun get(id: String): ItemDto?                   // pure snapshot read, items.value[id]; never mutates; any thread
    suspend fun apply(item: ItemDto)                // on `dispatcher`; no-op when the stored copy has a newer updated_at; re-inserts at the newest end
    suspend fun invalidate(id: String)           // on `dispatcher`
    override suspend fun clear()                 // on `dispatcher`
}

data class Cached<T>(val value: T, val fetchedAt: Instant, val stale: Boolean)

class ListCache(dispatcher: CoroutineDispatcher, val capacity: Int = 32, clock: AppClock = SystemClock) : ListCachePart {
    fun <T> flow(key: String, ttl: Duration, fetch: suspend () -> T): Flow<Cached<T>>   // reads a snapshot; stores the fetch result on `dispatcher`
    fun invalidate(prefix: String)               // dispatched to `dispatcher`
    override fun clear(except: String?)          // dispatched; drops every entry but `except` (default null on the seam: all of them);
                                                 // a selection keeps ListKeys.INVENTORIES, which it does not store again (6.2 step 3)
    override fun <T> put(key: String, value: T, ttl: Duration)   // dispatched; ttl defaults to ListKeys.ttlOf(key) on the seam; used by
                                                 // InventoryRepository.acceptInvite and Session.refreshInventories to replace an entry
    fun <T> peek(key: String): Cached<T>?        // snapshot read of a stored entry, any thread
    fun keys(): Set<String>                      // snapshot of the stored keys, any thread
}

/** Insertion-ordered map with a cap; `put` re-inserts at the newest end; past `capacity` the oldest write goes. Not thread-safe: mutated on one dispatcher only. */
class Bounded<K, V>(val capacity: Int) { operator fun get(k: K): V?; fun put(k: K, v: V); fun remove(k: K); fun clear(); fun snapshot(): Map<K, V>; val size: Int }

// ListCache keys: "inventories" (ttl 10 min), "children:<parentId>" / "children:root" (ttl 30 s), "trash" (ttl 0 = always refetch, kept for invalidation);
// task 10 adds "children:path:<itemId>", one level's crumbs, under the `children:` prefix so 6.4's invalidate("children:") and the 30 s ttl cover it
object ListKeys {
    const val INVENTORIES = "inventories"; const val CHILDREN = "children:"; const val TRASH = "trash"
    fun children(parentId: String?) = CHILDREN + (parentId ?: "root")
    val INVENTORIES_TTL = 10.minutes; val CHILDREN_TTL = 30.seconds; val TRASH_TTL = Duration.ZERO
    fun ttlOf(key: String): Duration                          // an unknown key is Duration.INFINITE; staleness is age >= ttl
}
```

### index (task 6; spec 5.5)

```kotlin
package com.taldro.app.index

data class IndexEntry(
    val itemId: String, val name: String, val parentId: String?,
    val thumbUrl: String?, val childCount: Int, val tags: List<String>,
    val updatedAt: Instant,
)

sealed interface IndexState {
    data object Empty : IndexState
    data class Loading(val pages: Int) : IndexState
    data class Ready(val builtAt: Instant, val itemCount: Int) : IndexState
    /** The cap was reached: the first `itemCount` items are indexed, the rest take the network path. */
    data class Partial(val builtAt: Instant, val itemCount: Int) : IndexState
    data object Disabled : IndexState                                 // debug `force_no_index`
}

class TagIndex(private val api: TaldroClient, private val active: ActiveInventory,
               private val dispatcher: CoroutineDispatcher, private val debug: Boolean,
               private val forceNoIndex: Boolean = false, private val clock: AppClock = SystemClock,
               val maxItems: Int = MAX_ITEMS) : IndexPart {
    val state: StateFlow<IndexState>
    val warning: StateFlow<String?>                          // the debug size warning of 5.5; null in release and below WARN_ABOVE entries
    fun lookup(tag: String): IndexEntry?                    // snapshot read, any thread; null for every tag while forceNoIndex is
                                                            // set, so every scan takes 5.4's miss path (apply/remove still write)
    fun byId(itemId: String): IndexEntry?
    fun isDescendant(itemId: String, ofId: String): Boolean  // walks parentId; false when a link is missing
    override suspend fun rebuild()                           // full build for active.current; coalesced
    fun refresh()                                            // requests a rebuild; a request during a rebuild marks it dirty and one more run follows
    suspend fun apply(item: ItemDto)                            // write-through, guarded by updated_at
    suspend fun remove(itemId: String)
    suspend fun removeSubtree(rootId: String): Set<String>   // the ids it dropped
    override suspend fun clear()
    companion object { const val MAX_ITEMS = 5_000; const val WARN_ABOVE = 2_000; const val PAGE_LIMIT = 1_000; const val MAX_DEPTH = 64
                       val REBUILD_DEBOUNCE = 5.seconds }
}
// The three trailing defaults are this plan's; forceNoIndex = true reports Disabled. Rebuild triggers only: inventory selection;
// ON_RESUME of Main when builtAt > 5 min; a 404/409 on an item write (debounced by REBUILD_DEBOUNCE); a Partial index when Scan
// opens > 5 min after builtAt.

/** Journal of apply/remove calls recorded during a rebuild and replayed onto the new map before the swap (same updatedAt rule). */
internal class IndexJournal { fun record(op: Op); fun drain(): List<Op>; sealed interface Op { data class Apply(val item: ItemDto) : Op; data class Remove(val itemId: String) : Op } }
```

### repo (task 6; `InventoryRepository` and `AccountRepository` tasks 3, 4, 13; spec 6.6)

```kotlin
package com.taldro.app.repo

class ItemRepository(client: TaldroClient, cache: ItemCache, index: TagIndex, lists: ListCache, active: ActiveInventory) {
    suspend fun get(id: String): ApiResult<ItemDetail>                          // GET, has `path`; a trashed item is 404 not_found, as the API answers
    suspend fun children(parentId: String?, limit: Int = CHILDREN_LIMIT): ApiResult<ItemsPage>   // one page; ListCache key children:<parentId ?: "root">
    suspend fun search(q: String, limit: Int = SEARCH_LIMIT): ApiResult<ItemsPage>
                                                                          // `limit` is int64 in the API: Int here, `.toLong()` at the generated call
    suspend fun create(body: CreateItem): ApiResult<ItemDto>
    suspend fun patch(id: String, body: UpdateItem, nulls: Set<NullableField> = emptySet()): ApiResult<ItemDto>
                                                                          // throws IllegalArgumentException on a body carrying tags or properties
    suspend fun move(id: String, parentId: String?): ApiResult<ItemDto>      // nulls = {PARENT_ID} when parentId is null
    suspend fun setQuantity(id: String, quantity: Int): ApiResult<ItemDto>   // clamped 0…1 000 000
    suspend fun addTag(id: String, tag: String): ApiResult<ItemDto>          // GET then PATCH union
    suspend fun removeTag(id: String, tag: String): ApiResult<ItemDto>       // GET then PATCH difference
    suspend fun setProperty(id: String, key: String, value: String): ApiResult<ItemDto>   // GET then PATCH fresh + (key → value)
    suspend fun removeProperty(id: String, key: String): ApiResult<ItemDto>  // GET then PATCH fresh − key
    suspend fun setProperties(id: String, mutate: (Map<String, String>) -> Map<String, String>): ApiResult<ItemDto>
    suspend fun setImage(id: String, jpeg: ByteArray): ApiResult<ItemDto>
    suspend fun removeImage(id: String): ApiResult<ItemDto>                  // nulls = {IMAGE}
    suspend fun trash(id: String): ApiResult<Unit>
    suspend fun restore(id: String): ApiResult<ItemDto>
    companion object { const val CHILDREN_LIMIT = 1_000; const val SEARCH_LIMIT = 50 }
}
/** `ItemDetail` is `ItemDto`'s thirteen fields flattened into an independent class plus `path`, not a subtype. The bridge is a
 *  field-by-field copy and takes no `Json`: a caller reads `path` off the `ItemDetail`, then converts. If the generator ever adds a
 *  field to one model and not the other, the copy stops compiling. */
fun ItemDetail.toItem(): ItemDto                                             // repo/ItemRepository.kt (6)
// Every successful ItemDto is applied to ItemCache and TagIndex; create/move/trash/restore invalidate children:<previous> and children:<new>
// (root for null) and `trash`; any 404 not_found or 409 on a write runs 6.4 (cache invalidate, ListCache.invalidate("children:"), index.refresh());
// a 404 with details.resource == ErrorParser.RESOURCE_INVENTORY calls active.reportGone(inv) instead and skips 6.4.
// `create(CreateItem(name, parentId))` with `tags` absent is the tagless create of 4.7: `CreateItem` requires `name` only and the client is
// `Json { explicitNulls = false }`, so an absent `tags` is omitted rather than sent as null. It is a plain repository call — no `JobRef`, no
// controller, no Tape row — exactly like `restore`, `addTag`, `removeTag` and every other write a screen starts itself.

class TrashRepository(client: TaldroClient, cache: ItemCache, index: TagIndex, lists: ListCache, active: ActiveInventory) {
    suspend fun list(): ApiResult<List<TrashEntry>>          // GET /inventories/{inv}/trash (API cap 1000; the screen shows a footer at 1000)
    suspend fun purge(id: String): ApiResult<Unit>            // DELETE …/trash/{id}; invalidates `trash` and children:; cache.invalidate(id); index.remove(id)
    suspend fun purgeAll(): ApiResult<Unit>                   // DELETE …/trash; invalidates `trash` and children:
}

class LookupRepository(client: TaldroClient, cache: ItemCache, index: TagIndex, active: ActiveInventory) {
    suspend fun inInventory(tag: String): ApiResult<ItemDto>     // GET /inventories/{inv}/lookup/{tag}; applies the ItemDto (trashed included)
    suspend fun everywhere(tag: String): ApiResult<LookupResponse>   // GET /lookup/{tag}; `matches: []` is Ok, not a 404
}

class InventoryRepository(client: TaldroClient, lists: ListCache, active: ActiveInventory) {
    suspend fun list(): ApiResult<List<InventorySummary>>                       // GET /inventories; stores ListKeys.INVENTORIES
    suspend fun create(name: String): ApiResult<InventorySummary>               // POST /inventories; inserts into the `inventories` entry
    suspend fun previewInvite(code: String): ApiResult<InvitePreview>           // GET /invites/{code}; unauthenticated.
                                                                                // Deliberately duplicated: task 3 also puts it on AccountRepository because SignIn needs it
                                                                                // before InventoryRepository exists. SignInViewModel calls the AccountRepository one,
                                                                                // InventoriesViewModel this one. No third copy; task 13 adds none.
    suspend fun acceptInvite(code: String): ApiResult<InventorySummary>         // POST /invites/{code}/accept; inserts into or replaces its id in the
                                                                                // `inventories` entry (refreshed, not invalidated); 4.2, 11.6
    suspend fun leave(userId: String): ApiResult<Unit>                          // DELETE /inventories/{inv}/members/{userId} with the caller's own id;
                                                                                // 409 last_owner → LastOwner; on Ok the caller runs Session.onInventoryGone(inv)
    suspend fun members(): ApiResult<List<MemberDto>>                              // GET /inventories/{inv}/members            (task 13)
    suspend fun setRole(userId: String, role: Role): ApiResult<MemberDto>          // PATCH …/members/{user} {"role": …}        (task 13)
    suspend fun remove(userId: String): ApiResult<Unit>                         // DELETE …/members/{user}                   (task 13)
    suspend fun invites(): ApiResult<List<InviteDto>>                              // GET /inventories/{inv}/invites            (task 13)
    suspend fun createInvite(role: Role, expiresInHours: Int?, maxUses: Int?): ApiResult<InviteDto>   // POST …/invites {"role", "expires_in_hours", "max_uses"}  (task 13)
    suspend fun revokeInvite(id: String): ApiResult<Unit>                       // DELETE …/invites/{id}                     (task 13)
}
// Every /inventories/{inv}/… call maps a 404 with details.resource == inventory to active.reportGone(inv).

class AccountRepository(client: TaldroClient) {
    suspend fun login(email: String, password: String, tokenName: String): ApiResult<AuthResponse>          // POST /auth/login {"email","password","token_name"}
    suspend fun register(email: String, password: String, displayName: String, inviteCode: String?, tokenName: String): ApiResult<RegisterResponse>
                                                                                // POST /auth/register {"email","password","display_name","invite_code"?,"token_name"}; inviteCode null → field omitted
    suspend fun logout(): ApiResult<Unit>                                       // POST /auth/logout; best effort
    suspend fun me(): ApiResult<UserDto>                                           // GET /me
    suspend fun previewInvite(code: String): ApiResult<InvitePreview>           // GET /invites/{code}; unauthenticated; SignIn's copy (task 3)
    suspend fun setDisplayName(name: String): ApiResult<UserDto>                   // PATCH /me {"display_name"}                (task 13)
    suspend fun changePassword(current: String, new: String): ApiResult<Unit>   // POST /me/password {"current_password","new_password"}  (task 13)
    suspend fun tokens(): ApiResult<List<TokenDto>>                                // GET /me/tokens; `current: true` marks this one  (task 13)
    suspend fun revokeToken(id: String): ApiResult<Unit>                        // DELETE /me/tokens/{id}                    (task 13)
}
// The token name sent by SignIn is "<device model> (taldro)":
expect fun deviceModel(): String                                       // platform/DeviceModel.kt, its own file (task 3), not SystemSettings.kt:
                                                                       // SignIn needs it before task 5's platform/SystemSettings.kt exists
expect fun appVersion(): String                                        // platform/SystemSettings.kt (task 13); settings.version
expect fun shareText(text: String)                                     // platform/SystemSettings.kt (task 13); members.newCodeShare
```

### images and platform (tasks 2, 3, 5, 6, 12, 13; spec 6.5, 7.3, 7.4)

```kotlin
package com.taldro.app.images
data class ImageRef(val path: String)                                       // ItemDto.image.url or thumb_url, already carrying /api/v1/…?v=
class ImageRefMapper(private val baseUrl: StateFlow<String>) : Mapper<ImageRef, String>   // prefixes the origin only; the full URL is the cache key
fun absoluteImageUrl(origin: String, ref: ImageRef): String                 // origin.trimEnd('/') + ref.path; what the mapper answers
fun imageLoader(context: coil3.PlatformContext, client: TaldroClient, baseUrl: StateFlow<String>, diskCacheDir: okio.Path): ImageLoader
        // KtorNetworkFetcherFactory(client.http), CacheControlCacheStrategy(), memory 25 %, disk 128 MB at diskCacheDir;
        // TaldroApplication passes cacheDir/taldro_images through AppGraph's imageLoaderFactory
fun ItemDto.thumbRef(): ImageRef?; fun ItemDto.imageRef(): ImageRef?

package com.taldro.app.platform
enum class Feedback { RESOLVED, ADDED, CORRECTED, REFUSED, NEUTRAL, ERROR }
interface Haptics {
    var enabled: Boolean
    fun play(feedback: Feedback, intensity: Float = 1f)   // intensity scales ADDED with the session count
}
expect fun haptics(): Haptics
expect fun httpEngine(): HttpClientEngine                              // OkHttp on Android, Darwin later
expect suspend fun compressForUpload(bytes: ByteArray, maxEdge: Int, quality: Int): ByteArray
@Composable expect fun KeepScreenOn(enabled: Boolean)                  // FLAG_KEEP_SCREEN_ON on the window
@Composable expect fun rememberImageSource(): ImageSource              // TakePicture + PickVisualMedia on Android
interface ImageSource { suspend fun capture(): ByteArray?; suspend fun pick(): ByteArray? }
expect fun openNfcSystemSettings()
expect fun openAppSystemSettings()
expect fun deviceModel(): String
fun interface AppClock { fun now(): Instant }                          // platform/Clock.kt; kotlinx-datetime's Clock is not used directly so tests can inject FakeClock
object SystemClock : AppClock
/** In memory; `AppGraph.preferences`. `setHaptics` writes `Haptics.enabled`; `ScanScreen`'s `keepAwake` reads `keepAwake`. (13) */
class ScannerPreferences(haptics: Haptics) {
    val hapticsEnabled: StateFlow<Boolean>; val keepAwake: StateFlow<Boolean>
    fun setHaptics(on: Boolean); fun setKeepAwake(on: Boolean)
}

/** The last origin `BaseUrl.set` accepted — what SignIn typed and submitted, or what `boot()` applied — kept **outside**
 *  the session record: spec 4.1 prefills SignIn with "the last used value", and `TokenStore.clear()` wipes
 *  `StoredSession` whole on every sign-out (6.2 pins that record and that interface), so an origin kept only there
 *  prefills `BaseUrl.DEFAULT` again after the next cold start. One persisted preference instead: written by `BaseUrl`'s
 *  `onSet`, read by `AppGraph.boot()` when there is neither a launch extra nor a stored session. (13) */
interface LastBaseUrl {
    fun read(): String?
    fun write(origin: String)
    class InMemory(stored: String? = null) : LastBaseUrl           // the default in commonTest and in AppGraph
    companion object { const val KEY = "last_base_url" }           // the one key, shared by both actuals
}
expect fun lastBaseUrl(): LastBaseUrl                              // Android: SharedPreferences file of its own; iOS: NSUserDefaults
```

### di (task 1; grows per task; spec section 8)

```kotlin
package com.taldro.app.di

/** Everything by constructor, in this order, no lateinit, no lazy proxy. A property is added by the task in the comment; the order never changes. */
/** The constructor grows the way the property list does: task 1 ships `AppGraph(scope, debug, forceNoIndex)` and
 *  each later task inserts its parameters at the positions below, so the final shape is the one written here. Every
 *  call site passes named arguments, so an inserted parameter moves none of them.
 *  It carries `@Suppress("LongParameterList")` — detekt's constructorThreshold is 7 (reported at 7 and above) and the
 *  graph reaches it at task 3. The plan keeps detekt's defaults (constructorThreshold 7, functionThreshold 6), so every
 *  declaration that reaches one carries the same suppression with a one-line reason: on `main` already `ExtendedColors`
 *  and `FakeTaldroServer.fail`, then `TestGraph`, `TagIndex`, `ScanResolver`, `ScanPipeline`, `FakeTaldroServer.addItem`
 *  and every view model with seven or more parameters. `@Composable` functions are exempt through `detekt.yml`'s
 *  `ignoreAnnotated`. */
@Suppress("LongParameterList")
class AppGraph(
    engine: HttpClientEngine, private val tokenStore: TokenStore,
    val scanner: TagScanner, val codeScanner: CodeScanner?, val haptics: Haptics,                         // (5)
    val clock: AppClock, val scope: CoroutineScope, val debug: Boolean, val forceNoIndex: Boolean,
    imageLoaderFactory: ((TaldroClient, StateFlow<String>) -> ImageLoader)? = null,   // (6) TestGraph passes none, so `images` is null in commonTest
    private val launchBaseUrl: String? = null,                                        // (3) the `base_url` launch extra of 9.3
    val stateDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),   // (4) the one writer; TestGraph passes its test dispatcher
    private val lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory(),                    // (13) spec 4.1's prefill, outside the session record;
                                                                                      // TaldroApplication passes lastBaseUrl(), commonTest the default
) {
    val sessionCommands: Channel<SessionCommand>                       // Channel(UNLIMITED)                          (3)
    val activeInventory: ActiveInventory                               //                                             (3)
    val baseUrl: BaseUrl                                               // BaseUrl(onSet = lastBaseUrl::write) from 13   (2)
    val client: TaldroClient                                           // TaldroClient(baseUrl.value, token = { session.current.value?.token }, engine, debug): a hook invoked at request time only, after init  (2)
    val itemCache: ItemCache                                           // ItemCache(stateDispatcher)                   (6)
    val preferences: ScannerPreferences                                // keepAwake, haptics                          (13)
    val listCache: ListCache                                           //                                             (4)
    val index: TagIndex                                                //                                             (6)
    val account: AccountRepository; val inventories: InventoryRepository   //                                        (3, 4)
    val items: ItemRepository; val lookup: LookupRepository; val trash: TrashRepository   //                         (6)
    val resolver: ScanResolver                                         //                                             (6)
    val tape: Tape                                                     //                                             (7)
    val undo: TapeUndo; val machine: ScanMachine                       //                                             (7)
    val controllers: ControllerFactory                                 //                                             (7)
    val scanContext: MutableStateFlow<ScanContext>                     // host half: ScanContextProvider; `dirty`: the screen with
                                                                       // unsaved input (8, 9, 11) — "Reporting ScanContext.dirty"  (7)
    val pipeline: ScanPipeline                                         // send side of sessionCommands                (7)
    val images: ImageLoader?                                           // null in commonTest; TaldroApplication installs it as Coil's singleton  (6)
    val scanViewModel: ScanViewModel                                   // app-scoped                                  (7)
    val session: Session                                               // SessionParts(pipeline, tape, itemCache, listCache, index, images, scanner), receive side  (3)
    val navigatorFactory: (NavHostController) -> Navigator             // { nav -> Navigator(nav) }                  (3)
    var bootResult: RestoreResult?                                     // what boot() answered, and answers again on a later call; the
                                                                       // Inventories navigation reads Session.mustPickInventory (4)  (3)
    suspend fun boot(): RestoreResult                                  // applies launchBaseUrl (wiping a session whose origin differs,
                                                                       // spec 9.3), else the stored session's origin, else — from 13 —
                                                                       // lastBaseUrl.read(); calls session.restore() once per process
                                                                       // and answers the stored result after that  (3)
    fun signInViewModel(): SignInViewModel                             // (3); the per-route factories follow this style:
    fun inventoriesViewModel(): InventoriesViewModel                   // (4)
    fun itemViewModel(itemId: String): ItemViewModel                   // (11)
    fun browseViewModel(route: BrowseRoute): BrowseViewModel           // (10)
    // (12) has no factory here: the PhotoRoute destination builds PhotoViewModel inline, viewModel(key = "photo:…") { PhotoViewModel(…) }
    fun settingsViewModel(): SettingsViewModel; fun membersViewModel(): MembersViewModel   // (13)
    // last statement of init: client.onUnauthorized = { scope.launch { session.signOut(SignOutReason.Expired) } }
}
```

### scan (task 5 seams; task 6 resolver; task 7 machine and pipeline; spec 4, 5.2–5.6, 5.9, 7.1, 7.2)

```kotlin
package com.taldro.app.scan

enum class ScanSource { NFC, QR, MANUAL }

data class ScannedTag(
    val value: String,          // NFC: lower-case hex UID; QR: payload verbatim
    val source: ScanSource,
    val at: Instant,
) {
    companion object {                                                    // (5)
        fun nfc(uid: ByteArray, at: Instant): ScannedTag                  // ScannedTag(uidHex(uid), NFC, at)
        fun uidHex(uid: ByteArray): String                                // two lower-case hex digits per byte, no separator; hand-rolled,
                                                                          // because the common stdlib's HexFormat is still experimental
    }
}

sealed interface ScannerState {
    data object Unavailable : ScannerState      // no NFC hardware (and no injector)
    data object Disabled : ScannerState         // NFC switched off in system settings
    data object Disarmed : ScannerState
    data object Armed : ScannerState            // ambient reading (Android reader mode)
    data object RequiresGesture : ScannerState  // the platform needs a user gesture per session (iOS CoreNFC)
    data object Reading : ScannerState          // a gesture-started session is open
}

interface TagScanner : ScannerPart {           // ScannerPart is task 3's one-method seam, so SessionParts takes the scanner as it is
    val tags: Flow<ScannedTag>                  // hot SharedFlow(replay = 0, extraBufferCapacity = 8, DROP_OLDEST) in every implementation
    val state: StateFlow<ScannerState>
    suspend fun arm()
    override suspend fun disarm()
}

/** Debug and test source. Injected scans carry the source the caller names (`NFC` or `QR`). */
class InjectedTagScanner(scope: CoroutineScope, clock: AppClock) : TagScanner {   // spec: `class InjectedTagScanner : TagScanner`; the constructor is this plan's
    fun inject(value: String, source: ScanSource = ScanSource.NFC, delay: Duration = Duration.ZERO)
}

/** Merges delegates; `state` is `Armed` if any delegate is armed, so an emulator with no NFC radio still reports a working scanner when the injector is present.
 *  `state` is a `combine(…).stateIn(scope)` and `tags` a `merge(…)` republished through the SharedFlow above; the trailing `scope` is this plan's. */
class CompositeTagScanner(private val delegates: List<TagScanner>,
                          scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) : TagScanner {
    companion object { fun mergeStates(states: List<ScannerState>): ScannerState }
}

expect fun openNfcSystemSettings()
// androidMain: class NfcTagScanner(activityProvider: () -> ComponentActivity?, clock: AppClock = SystemClock) : TagScanner — reader mode with
// FLAG_READER_NFC_A|NFC_B|NFC_F|NFC_V|SKIP_NDEF_CHECK|NO_PLATFORM_SOUNDS, emits ScannedTag.nfc(tag.id, clock.now()); fun onAdapterStateChanged()

sealed interface CodeScannerState {
    data object NoCamera : CodeScannerState
    data object PermissionRequired : CodeScannerState
    data object PermissionDenied : CodeScannerState       // denied permanently; offer system settings
    data object Ready : CodeScannerState
    data object Active : CodeScannerState                 // a collector is bound
}

interface CodeScanner {
    /** Cold: collecting binds the camera and analysis; cancelling releases both. At most one emission per payload per 1500 ms. */
    val codes: Flow<ScannedTag>
    val state: StateFlow<CodeScannerState>
    val torchAvailable: StateFlow<Boolean>
    suspend fun requestPermission(): Boolean
    fun setTorch(on: Boolean)
}

@Composable expect fun CameraPreview(scanner: CodeScanner, modifier: Modifier = Modifier)
expect fun openAppSystemSettings()
// androidMain: class MlKitCodeScanner(context: Context, lifecycleOwnerProvider: () -> LifecycleOwner?) : CodeScanner — FORMAT_QR_CODE only,
// STRATEGY_KEEP_ONLY_LATEST, back camera; fun bindCapture(): ImageCapture for Photo (task 12)

/** Tag hygiene (5.4), run in ScanPipeline.submit before any event exists. */
object TagHygiene {
    const val MAX_LENGTH = 128
    const val EMPTY = "That code was empty"; const val TOO_LONG = "That code is too long to use as a tag"
    const val CONTROL = "That code has characters a tag cannot hold"
    sealed interface Result { data class Accepted(val value: String) : Result; data class Rejected(val message: String) : Result }
    fun check(raw: String): Result     // trim; reject empty (EMPTY); reject > 128 (TOO_LONG); reject control characters (CONTROL)
}

sealed interface Resolution {
    val tag: String
    /** One live match in the active inventory. `elsewhere` lists matches in other inventories. */
    data class Here(override val tag: String, val item: ItemDto, val inventory: InventorySummary,
                    val elsewhere: List<LookupMatch>) : Resolution
    /** The active inventory's match is trashed (`deleted_at != null`). */
    data class TrashedHere(override val tag: String, val item: ItemDto, val inventory: InventorySummary) : Resolution
    /** No match in the active inventory, exactly one elsewhere. */
    data class Elsewhere(override val tag: String, val match: LookupMatch) : Resolution
    /** No match in the active inventory, more than one elsewhere. */
    data class Several(override val tag: String, val matches: List<LookupMatch>) : Resolution
    /** No match anywhere the user is a member. */
    data class Unknown(override val tag: String) : Resolution
    /** The lookup itself failed; `guess` is the index entry if there was one. */
    data class Failed(override val tag: String, val error: TaldroError, val guess: IndexEntry?) : Resolution
}
val Resolution.variantName: String get() = this::class.simpleName!!       // what resolve.variant renders

class ScanResolver(
    private val index: TagIndex,
    private val api: TaldroClient,
    private val active: ActiveInventory,      // 6.2; never Session
    private val cache: ItemCache,
) {
    /** Emits `Provisional` at most once, then exactly one `Confirmed`. */
    fun resolve(tag: String): Flow<ResolveStep>
}
// The task-6 constructor takes the two repositories the calls go through as trailing parameters with graph-built defaults:
// ScanResolver(index, api, active, cache, lookup: LookupRepository, items: ItemRepository) — `api` stays for the verbatim shape.

sealed interface ResolveStep {
    data class Provisional(val entry: IndexEntry) : ResolveStep
    data class Confirmed(val resolution: Resolution, val corrected: Boolean) : ResolveStep
}

enum class ScanHost { Scan, Item, Browse, Inert }

data class ScanContext(
    val host: ScanHost,           // Scan, Item, Browse, Inert
    val itemOnTop: String?,       // ItemRoute.id when host == Item
    val dirty: Boolean,           // a text field on the visible screen has unsaved input
    val pickMoveOf: String?,      // Browse in MoveTarget mode
    val pickAttachTag: String?,   // Browse in AttachTarget mode
) { companion object { val INITIAL = ScanContext(ScanHost.Inert, null, false, null, null) } }

data class BoxRef(val id: String, val name: String, val path: List<String>)     // projection of the Stow box (5.2), never an ItemDto

sealed interface ScanState {
    val name: String                                                             // rendered verbatim by scan.state
    data object Idle : ScanState
    data class Resolving(val seq: Long, val tag: ScannedTag, val skeleton: Boolean = false) : ScanState   // SkeletonElapsed sets `skeleton` (7)
    data class Provisional(val seq: Long, val tag: ScannedTag, val guess: IndexEntry, val silent: Boolean) : ScanState
    /** name = "Resolved.<variant>" (Resolved.Here, Resolved.TrashedHere, Resolved.Elsewhere, Resolved.Several, Resolved.Unknown).
     *  `pendingQuantity` is the coalesced stepper value not yet sent (5.7); null when nothing is pending. `path` is the ancestors'
     *  names, root first, from the last `ItemRefreshed` that carried one; null until `FetchPath` has answered (4.4). */
    data class Resolved(val tag: ScannedTag, val resolution: Resolution, val pendingQuantity: Int? = null,
                        val path: List<String>? = null) : ScanState
    data class Failed(val tag: ScannedTag, val error: TaldroError, val guess: IndexEntry?) : ScanState
    data class Stowing(val box: BoxRef, val session: SessionId, val activeRow: RowId?) : ScanState
    data class Linking(val itemId: String, val activeRow: RowId?) : ScanState
    data class Queued(val tag: ScannedTag, val resume: ScanState) : ScanState
}
// The spec writes `tag` in these states; this plan fixes it as ScannedTag so Queued can replay it and Retry keeps the source.

/** The union of resolver steps, UI actions, timers and ContextChanged (5.9). Every one is reduced on stateDispatcher. */
sealed interface ScanInput {
    // from the drain
    data class Scanned(val seq: Long, val tag: ScannedTag, val context: ScanContext, val row: RowId?, val guess: IndexEntry?) : ScanInput
                                        // `guess` = index.lookup(tag.value) read by the drain just before reducing; null = miss / Disabled / Partial miss
    data class Confirmed(val seq: Long, val resolution: Resolution, val corrected: Boolean, val context: ScanContext) : ScanInput   // ignored when the state no longer holds `seq`;
                                        // the context is what makes the 5.9 row `Confirmed(Here)`, `host == Item`, `item.id == itemOnTop` decidable in a pure reducer (7)
    data class ItemRefreshed(val item: ItemDto, val inventory: InventorySummary?, val path: List<String>? = null) : ScanInput
                                        // GET …/items/{id} answers an ItemDetail: the pipeline reads its `path` names, root first, and converts the
                                        // rest with toItem(); a write response carries no path, so `path` is null for the item a Perform returned.
                                        // Applied when ids match. `inventory` is `active.current.value`: `Unknown × Create` becomes `Resolved.Here`,
                                        // and `Unknown` carries no inventory (7)
    data class Performed(val row: RowId, val outcome: RowOutcome) : ScanInput   // a Perform/Retry/Undo finished; the pipeline already updated the Tape
    // sheet actions
    data object Open : ScanInput; data object CheckOut : ScanInput; data object PutInBox : ScanInput; data object StowInto : ScanInput
    data class Quantity(val delta: Int) : ScanInput; data object Restore : ScanInput; data object Switch : ScanInput
    data class Pick(val n: Int) : ScanInput; data class Create(val name: String) : ScanInput; data object Attach : ScanInput
    data object Retry : ScanInput; data object Dismiss : ScanInput; data object Back : ScanInput
    // Stow and Linking
    data object Done : ScanInput; data class Rename(val row: RowId, val name: String) : ScanInput
    data class SessionStarted(val session: SessionId) : ScanInput            // (9) BeginTapeSession answered; Stowing(session = PENDING) → the real id
    data class StowIntoItem(val box: BoxRef) : ScanInput                     // (11) "Put things in this" on Item; the only entry into Stowing that is not Resolved × StowInto
    data class SwitchInventory(val inventoryId: String) : ScanInput          // the foreign banner's HoldToConfirm
    data class AddTagByScan(val itemId: String) : ScanInput; data object Cancel : ScanInput
    // screens and timers
    data object FieldSettled : ScanInput                                    // save or cancel of a dirty field
    data class ContextChanged(val context: ScanContext) : ScanInput
    data class SkeletonElapsed(val seq: Long) : ScanInput                    // 150 ms after Resolving
    data object AutoDismissElapsed : ScanInput                              // 8 s after the last interaction
    data object QuantityFlush : ScanInput                                   // 400 ms after the last Quantity step
}

/** Performed by ScanPipeline; none of them calls Session. */
sealed interface ScanEffect {
    data class Haptic(val feedback: Feedback) : ScanEffect
    data class Resolve(val seq: Long, val tag: ScannedTag) : ScanEffect                  // collect resolver.resolve(tag.value); Provisional is already known, Confirmed → input
    data class StartSkeletonTimer(val seq: Long) : ScanEffect
    data object StartAutoDismiss : ScanEffect; data object CancelAutoDismiss : ScanEffect
    data object StartQuantityTimer : ScanEffect
    data class FetchPath(val itemId: String) : ScanEffect                                 // GET …/items/{id} → ItemRefreshed
    data class Perform(val ref: JobRef, val resolution: Resolution, val row: RowId?) : ScanEffect   // controllers.from(ref); row null → tape.begin first
    data class Retry(val row: RowId) : ScanEffect; data class Undo(val row: RowId) : ScanEffect
    data class Rename(val row: RowId, val name: String) : ScanEffect                      // PATCH {"name"}; tape.rename on Ok. No `itemId`: the reducer never
                                                                                         // sees one — the pipeline reads `row.itemId` off the Tape (7)
    data class BeginTapeSession(val forState: ScanState) : ScanEffect                     // Tape.beginSession() on entering Stowing or Linking; task 9
                                                                                         // performs it inline and reduces SessionStarted(id) in the same slice
    data class BeginRow(val tag: ScannedTag, val ref: JobRef?) : ScanEffect               // re-enters a scan that already passed hygiene and dedupe (5.6): a
                                                                                         // released Queued scan or the Failed sheet's Retry; a non-null
                                                                                         // `ref` begins its Pending row first
    data class Flash(val itemId: String) : ScanEffect                                     // ItemViewModel.flash()
    data class OpenItem(val itemId: String) : ScanEffect                                  // Navigator.openItemFromScan
    data class PickMoveTarget(val itemId: String) : ScanEffect                            // navigate BrowseRoute(pickMoveOf = itemId)
    data class PickAttachTarget(val tag: String) : ScanEffect                             // navigate BrowseRoute(pickAttachTag = tag)
    data class PickedInBrowse(val itemId: String?) : ScanEffect                           // Browse pick modes: a qualifying Here selects the target (4.7).
                                                                                         // The pipeline owns the guard, the haptic and leaving the state Idle; BrowseViewModel does none of the three.
    data class SendCommand(val command: SessionCommand) : ScanEffect                      // sessionCommands.trySend
    data class Status(val message: String) : ScanEffect                                   // status line text
    data object Arm : ScanEffect                                                          // TagScanner.arm() on gesture platforms (7.1); the pipeline
                                                                                         // holds the scanner and performs it itself — never on `navigation`
}

data class Transition(val state: ScanState, val effects: List<ScanEffect> = emptyList())

/** Pure reducer. Performs nothing. Exhaustive over ScanState × ScanInput; unhandled pairs return Transition(state) unchanged. */
class ScanMachine(private val clock: AppClock) {
    fun reduce(state: ScanState, input: ScanInput): Transition
}

sealed interface ScanEvent {
    data class Scanned(val seq: Long, val tag: ScannedTag, val context: ScanContext, val row: RowId?) : ScanEvent
    data class Perform(val controller: JobController, val resolution: Resolution, val row: RowId) : ScanEvent   // the row the tap already marked
    data class Retry(val rowId: RowId) : ScanEvent
    data class Undo(val row: TapeRow) : ScanEvent                                         // the snapshot; its UndoFailed.undone says where to resume
    data class Rename(val row: RowId, val itemId: String, val name: String) : ScanEvent  // the one write that is not a controller call
    data object FieldSettled : ScanEvent                                                 // `ScanInput.FieldSettled` in the queue: the one UI action
                                                                                        // that travels the channel instead of being reduced at once, so the
                                                                                        // release is ordered behind a scan still waiting there (7)
}

class ScanPipeline(
    private val machine: ScanMachine, private val resolver: ScanResolver,
    private val tape: Tape, private val haptics: Haptics, private val controllers: ControllerFactory,
    private val scanContext: StateFlow<ScanContext>,
    private val sessionCommands: SendChannel<SessionCommand>,   // 6.2; the pipeline never holds or calls Session
    scope: CoroutineScope, dispatcher: CoroutineDispatcher,
    // the five trailing parameters the effects above need, all task 7's and none of them added twice later:
    private val index: TagIndex,            // Scanned.guess
    private val items: ItemRepository,      // FetchPath and the Rename write
    private val undo: TapeUndo,             // Undo
    private val scanner: TagScanner,        // Arm
    private val active: ActiveInventory,    // the InventorySummary an ItemRefreshed carries
) : PipelinePart {
    val state: StateFlow<ScanState>
    val status: StateFlow<String?>           // this plan adds: the status line text set by Status effects and by submit's rejections
    val navigation: SharedFlow<ScanEffect>   // OpenItem, Flash, PickMoveTarget, PickAttachTarget, PickedInBrowse; extraBufferCapacity 16, DROP_OLDEST
    val rowErrors: SharedFlow<RowError>      // (9) a rename the server refused; nested `data class RowError(val row: RowId, val error: TaldroError)`
    fun submit(tag: ScannedTag)              // on `dispatcher`: hygiene, dedupe, then — in Stowing and not dirty — tape.begin, then trySend;
                                             // a full channel fails that row as Overflow or, with no row, drops the scan; REFUSED either way
    fun retry(rowId: RowId); fun undo(rowId: RowId); fun perform(controller: JobController, r: Resolution)
                                             // user taps: mark the row on `dispatcher`, then `send` — they wait for a slot, never drop
    fun input(input: ScanInput)              // UI actions and ContextChanged; reduced on `dispatcher`, never on the caller's thread.
                                             // FieldSettled is the exception: it is sent as ScanEvent.FieldSettled so the drain reduces it
                                             // after the scans and writes already queued, never against a dirty snapshot they have outrun
    suspend fun reset()                      // cancels the drain job and any in-flight call, drains the channel, forgets the dedupe memory,
                                             // state → Idle, restarts the drain; called only by Session, never from a pipeline effect
}
// Constants (top level in scan/): CHANNEL_CAPACITY = 16; DEDUPE_MS = 1500; SKELETON_MS = 150; AUTO_DISMISS_MS = 8000; QUANTITY_COALESCE_MS = 400;
// MAX_QUANTITY = 1_000_000; TOO_FAST (the status line when a full channel drops a scan that has no row). The rebuild debounce is
// TagIndex.REBUILD_DEBOUNCE (6).
// Navigation and view-model effects (OpenItem, PickMoveTarget, PickAttachTarget, PickedInBrowse, Flash) go out on `navigation` and are
// collected by TaldroApp (ScanNavigationCollector, task 8) and the view models; the pipeline holds no Navigator. Arm is not among them:
// the pipeline performs it (`scanner.arm()`), and `navigation` is a SharedFlow no effect outside the pipeline can emit on.

package com.taldro.app.vm
/** The constructor names differ from the public properties below (`tagScanner` / `scanner`, `tapeStore` / `tape`, `tagIndex` / `index`):
 *  a private constructor property and a public property of one name do not compile. */
@Suppress("LongParameterList")
class ScanViewModel(private val pipeline: ScanPipeline, private val tagScanner: TagScanner, private val codeScanner: CodeScanner?,
                    private val tapeStore: Tape, private val tagIndex: TagIndex, private val active: ActiveInventory,
                    private val items: ItemRepository, private val clock: AppClock, private val scope: CoroutineScope,
                    private val scanContext: MutableStateFlow<ScanContext>) : ViewModel() {   // scanContext (9): AppGraph.scanContext
    val state: StateFlow<ScanState>; val status: StateFlow<String?>; val scanner: StateFlow<ScannerState>; val index: StateFlow<IndexState>
    val inventory: StateFlow<InventorySummary?>; val navigation: SharedFlow<ScanEffect>
    val tape: StateFlow<List<TapeRow>>; val stowRows: StateFlow<List<TapeRow>>; val stowCount: StateFlow<Int>; val sessionCount: StateFlow<Int>
    val banner: StateFlow<TapeRow?>                          // the newest Failed row: what the idle scan.banner and its Retry address
    val sheet: StateFlow<SheetModel?>                         // null = closed; provisional / resolved / failed rendering data incl. path
    fun input(i: ScanInput); fun submitManual(value: String); fun retryRow(id: RowId); fun undoRow(id: RowId); fun rename(id: RowId, name: String)
    // (9) val renameError: StateFlow<TaldroError?>; fun switchInventory(inventoryId: String); fun holderName(itemId: String): String?;
    //     rename trims the name and clears renameError; fun setDirty(dirty: Boolean) writes scanContext's `dirty` itself and, when
    //     clean, sends FieldSettled — what StowPanel's onDirtyChanged calls
    // (12) `codeScanner` loses its `private`; fun submitScanned(tag: ScannedTag) = pipeline.submit(tag)
}
data class SheetModel(val state: ScanState, val path: List<String>?, val writesEnabled: Boolean, val viewer: Boolean, val error: TaldroError?,
                      val queued: Boolean = false)   // queued (8): a scan is waiting behind a dirty field while this sheet is up —
                                                     // `model()` maps Queued(resume = Resolved.*) to that resume's own model with
                                                     // queued = true, so the sheet stays up and composes the QueuedChip, which
                                                     // ScanIdleContent underneath therefore does not. Defaulted, so task 7's four
                                                     // SheetModel(…) call sites are untouched
```

### tape (task 7; spec 5.6)

```kotlin
package com.taldro.app.tape

@JvmInline value class RowId(val value: Int)
@JvmInline value class SessionId(val value: Int) { companion object { val PENDING = SessionId(0) } }   // PENDING until BeginTapeSession answers

sealed interface RowStatus {
    data object Pending : RowStatus
    data object Done : RowStatus
    data class Failed(val error: TaldroError, val retryable: Boolean) : RowStatus   // Overflow (5.6) is a TaldroError
    data class Refused(val reason: RefusalReason) : RowStatus   // Self, AlreadyThere, Cycle, Foreign, Viewer, TagTaken(holderId)
    data object Undoing : RowStatus                             // an Undo is in flight; no buttons
    /** An inverse call failed. `undone` effects, counted from the end of `effects`, are already reversed. */
    data class UndoFailed(val error: TaldroError, val retryable: Boolean, val undone: Int) : RowStatus
    data object Undone : RowStatus
}
val RowStatus.className: String get() = this::class.simpleName!!          // what tape.row.status.<n> renders

sealed interface RowEffect {
    data class Moved(val itemId: String, val fromParentId: String?, val toParentId: String?) : RowEffect
    data class Created(val itemId: String) : RowEffect
    data class Restored(val itemId: String, val parentAfterRestore: String?) : RowEffect
    data class Linked(val itemId: String, val tag: String) : RowEffect
    data class Quantity(val itemId: String, val from: Int, val to: Int) : RowEffect
}

/** Enough to rebuild the controller for Retry: each variant carries exactly its controller's
 *  constructor arguments (5.7), so `ControllerFactory.from(ref)` is total. Never an ItemDto. */
sealed interface JobRef {
    val kind: JobKind
    data class Stow(val box: BoxRef) : JobRef                                   // StowController(box); BoxRef is the projection of 5.2
    data class Move(val itemId: String, val targetParentId: String?) : JobRef   // MoveController; CheckOut when target is null
    data class Restore(val itemId: String) : JobRef                             // RestoreController
    data class Link(val itemId: String) : JobRef                                // LinkTagController
    data class Create(val name: String, val parentId: String?) : JobRef         // CreateController
    data class Quantity(val itemId: String, val from: Int, val to: Int) : JobRef   // QuantityController; `from` is what Undo restores
}
// kind: Stow → JobKind.Stow; Move → JobKind.Move, or JobKind.CheckOut when targetParentId == null; Restore → Restore; Link → Link; Create → Create; Quantity → Quantity.
// `JobRef` gains no variant for a tagless create and `CreateController` keeps `tags = listOf(r.tag)`: a create with no tag has nothing to
// resolve, so it never enters the pipeline, and a synthetic `Resolution` carrying an empty tag would be re-resolved by `ScanEvent.Retry` and
// written into a Tape row as if it were real.

data class TapeRow(
    val id: RowId, val session: SessionId, val at: Instant, val tag: String,
    val inventoryId: String,
    val itemId: String?, val label: String, val thumbUrl: String?,   // projection; the ItemDto body is not retained
    val job: JobRef,
    val status: RowStatus,
    val effects: List<RowEffect>,          // in the order they were applied; undone in reverse
)

/** A row counts while the server has said Done and while an undo of it is in flight (5.6). */
val TapeRow.counts: Boolean                 // status == Done || status == Undoing
fun List<TapeRow>.countingRows(): Int

data class RowOutcome(val status: RowStatus, val effects: List<RowEffect>, val label: String, val itemId: String?, val thumbUrl: String?)

class Tape(dispatcher: CoroutineDispatcher, clock: AppClock = SystemClock, activeInventory: ActiveInventory) : ClearablePart {
    val rows: StateFlow<List<TapeRow>>      // newest first, whole session
    val currentSession: StateFlow<SessionId>
    fun rowsOf(session: SessionId): Flow<List<TapeRow>>
    suspend fun beginSession(): SessionId   // on entering Stowing or Linking
    suspend fun begin(tag: String, job: JobRef, label: String, thumbUrl: String?): RowId
    suspend fun finish(id: RowId, outcome: RowOutcome)
    suspend fun restart(id: RowId)          // Failed | UndoFailed → Pending, for Retry; effects and label kept until finish
    suspend fun beginUndo(id: RowId)        // Done | UndoFailed → Undoing
    suspend fun finishUndo(id: RowId, status: RowStatus)   // Undone | UndoFailed
    suspend fun rename(id: RowId, label: String)
    override suspend fun clear()            // on inventory switch and sign-out only
}
// The two trailing constructor parameters fill `at` and `inventoryId`. Counting: a row counts while status is Done or Undoing;
// Undone and UndoFailed count out.

/** Runs the inverse of each effect in reverse order from `effects.size - undone - 1` down; answers per the undo-failure table of 5.6. */
class TapeUndo(private val items: ItemRepository) {
    suspend fun undo(row: TapeRow): RowStatus          // Undone, or UndoFailed(error, retryable, undone); a 404 naming the item ends as Undone
}
```

### job (task 7 contracts; one-shot controllers task 8; Stow task 9; spec 5.7)

```kotlin
package com.taldro.app.job

enum class JobKind { Stow, Move, CheckOut, Restore, Link, Create, Quantity }

sealed interface RefusalReason {
    data object Self : RefusalReason
    data object AlreadyThere : RefusalReason
    data object Cycle : RefusalReason
    data class Foreign(val matches: List<LookupMatch>) : RefusalReason          // the banner names matches[0].inventory; Several lists all
    data object Viewer : RefusalReason
    data class TagTaken(val holderId: String) : RefusalReason                   // details.item_id, or the local holder's id
}

interface JobController {
    val ref: JobRef
    /** Exactly one call sequence per invocation; returns the finished row data. Never throws. */
    suspend fun onResolution(r: Resolution): RowOutcome
}

/** `open` from task 7, which ships it with one throwing arm per variant naming the task that fills it:
 *  tasks 8 (Move, Restore, Link, Create, Quantity) and 9 (Stow). A later task amends named arms inside the file;
 *  it never re-implements the class. The rule for the whole plan: the task that ships a *file* owns its shape,
 *  a later task amends named rows or arms inside it and re-runs the earlier task's suite unchanged as proof. */
open class ControllerFactory(protected val items: ItemRepository, protected val index: TagIndex, protected val active: ActiveInventory) {
    /** Used by Retry and by the drain for a row-carrying event (5.6). Total over JobRef:
     *  Stow(box) → StowController(box); Move(id, target) → MoveController(id, target);
     *  Restore(id) → RestoreController(id); Link(id) → LinkTagController(id);
     *  Create(name, parent) → CreateController(name, parent);
     *  Quantity(id, from, to) → QuantityController(id, from, to). `open` so commonTest can substitute a factory. */
    open fun from(ref: JobRef): JobController
}

/** The one retryability predicate (8): Network, Timeout, Server (so 503 `unavailable` too) and Overflow are worth a Retry; a refused
 *  body is not. Task 9's Stow rows use it; no task declares a second. */
internal fun TaldroError.isRetryable(): Boolean

class StowController(val box: BoxRef, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController                     // task 9
class MoveController(val itemId: String, val targetParentId: String?, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController
class RestoreController(val itemId: String, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController
class LinkTagController(val itemId: String, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController
class CreateController(val name: String, val parentId: String?, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController
class QuantityController(val itemId: String, val from: Int, val to: Int, items: ItemRepository, index: TagIndex, active: ActiveInventory) : JobController
// Label and thumbUrl in RowOutcome come from the ItemDto the call returned (Untitled + its id for a quick-create); a Refused/Failed outcome keeps the
// index name or the raw tag as label.
```

### ui and ui.components (task 7, except where noted; spec 3.3, 4.3, 4.4)

Every screen task composes these. Their signatures were missing here, and tasks 9, 10, 11, 12 and 13 each assumed
a different one — `HoldToConfirm` was spelled two incompatible ways before task 8 shipped both forms. This block
fixes them; a task that needs another parameter adds it here in the same PR.

```kotlin
package com.taldro.app.ui

/** Arms the scanner while the Main graph is resumed and disarms it on pause; composed once in TaldroApp. (5) */
@Composable fun ArmScannerWhileResumed(scanner: TagScanner)

/** Writes the host half of AppGraph.scanContext (`host`, `itemOnTop`, the pick modes) from the current back-stack entry
 *  and forwards every change of the context, from either writer, to the pipeline as ContextChanged; composed above the
 *  NavHost in TaldroApp.kt beside the sheet host. `dirty` is the visible screen's to write ("Reporting
 *  ScanContext.dirty" below): the provider writes `dirty = false` for every new top entry **but an ItemRoute one**,
 *  whose unsaved edit lives in a retained ItemViewModel and is re-reported on the entry's next ON_RESUME and after a
 *  refused save (11) — a false written here would race that report, and nothing else clears the flag when an Item is
 *  left. Every other surface with unsaved input (the sheet's name field, the Stow rename field) keeps its text in
 *  composition state that dies with the screen and reports clean from its own DisposableEffect, so the reset is
 *  redundant there rather than wrong. It writes through `update`, not `value =`: the flag's own writer may be running
 *  in the same frame, and only the host half is the provider's. (7) */
@Composable fun ScanContextProvider(graph: AppGraph, nav: NavHostController)

/** The sheet slot, composed above the NavHost in TaldroApp.kt: an in-tree scrim (`resolve.scrim`, the tap-outside
 *  dismiss of 4.4) plus a bottom-aligned Surface at 45 % height holding ResolveSheet — not a ModalBottomSheet, which
 *  renders in a second Compose window the single `testTagsAsResourceId` node cannot reach, so no `resolve.*` node would
 *  emit a resource-id and Maestro (id: only) could not select one. Task 7 declares it with an empty body; task 8 fills
 *  the body in that same file and adds exactly `images` and `scanContext` (AppGraph.scanContext, where the `Unknown`
 *  name field reports its unsaved input). That body also carries the sheet's `BackHandler` — Back dismisses the sheet
 *  and the state returns to `Idle` (4.4) — and the drag handle `resolve.handle`, whose vertical drag snaps the Surface
 *  from 45 % to full height (3.3) and which exposes an accessibility action to expand, so the gesture is not the only
 *  way. While a scan waits as `Queued(resume = Resolved.*)` the sheet stays up — it is the surface the scan resumes
 *  into, so it composes the queued chip and the screen underneath does not — and the `Unknown` sheet keeps the typed
 *  name; creating the item or clearing the field settles it and releases the scan. (7; body 8) */
@Composable fun ResolveSheetHost(sheet: SheetModel?, vm: ScanViewModel, images: ImageLoader?,
                                 scanContext: MutableStateFlow<ScanContext>)
/** The pipeline's navigation effects, composed beside the host in TaldroApp's Main branch. `OpenItem` goes to
 *  `onOpenItem`, `PickMoveTarget` / `PickAttachTarget` as BrowseRoute(pickMoveOf = …) / BrowseRoute(pickAttachTag = …)
 *  to `onOpenBrowse`. Both stay at their no-op defaults until the destination exists — NavHostController.navigate
 *  throws for an undeclared route, and main is what staging runs: onOpenBrowse = navigator::openBrowse (10),
 *  onOpenItem = navigator::openItemFromScan (11). (8) */
@Composable fun ScanNavigationCollector(navigation: SharedFlow<ScanEffect>, onOpenItem: (String) -> Unit = {},
                                        onOpenBrowse: (BrowseRoute) -> Unit = {})

package com.taldro.app.ui.screens
/** The wrapper that owns the root Box carrying `scan.root`, composed by MainNavHost's ScanRoute destination. `notice` and
 *  `onDismissNotice` are task 4's, kept so the `scan.notice` line of 6.2/6.8 survives task 7's rewrite. Task 7 leaves the four
 *  lambdas at their `{}` defaults, and each is passed at that ScanScreen call by the task whose destination makes it do
 *  something: onBrowse = { navigator.openBrowse(BrowseRoute()) } (10), onOpenItem = navigator::openItemFromScan (11),
 *  onSettings = { navigator.openSettings() } (13). Camera mode is task 12's and lives inside this wrapper: it hands
 *  `{ cameraOpen = true }` to ScanIdleContent's onCamera, so the wrapper's own `onCamera` stays in the signature and is not
 *  forwarded — nothing reads it from then on, which detekt's `UnusedParameter` reports on composables (`detekt.yml` exempts
 *  them from `LongParameterList` only), so task 12 puts `@Suppress("UnusedParameter")` on that one parameter and moves no
 *  other. Task 9 puts the Stow branch around the ScanIdleContent call: the Stow panel for `Stowing` and for
 *  `Queued(resume = Stowing)`, at one call site and with the QueuedChip in the second, so a scan waiting behind the rename
 *  field stays visible and the field's save or clear releases it (5.9) — while it waits, **Done** and the banner's
 *  **Switch** are composed disabled (a `SwitchInventory` reduced while `Queued` is dropped; a `Done` is not — `queued()`
 *  ends the session and releases the waiting scan into `Idle`, where it takes the ordinary sheet path, which is what a
 *  Tape row's **Open** relies on and not something the disabled button offers) and the panel's own
 *  `BackHandler` discards the field's text instead of sending `ScanInput.Back`, which would drop the scan and the session
 *  both; task 13 appends `keepAwake`, which the wrapper hands to KeepScreenOn as its first statement, so the screen stays
 *  on in every mode. (7) */
@Composable fun ScanScreen(vm: ScanViewModel, navigator: Navigator, debug: Boolean, notice: SessionNotice?,
                           onDismissNotice: () -> Unit, modifier: Modifier = Modifier, onCamera: () -> Unit = {},
                           onBrowse: () -> Unit = {}, onSettings: () -> Unit = {}, onOpenItem: (String) -> Unit = {},
                           keepAwake: Boolean = true)                                                      // keepAwake (13)
/** Idle mode: status line, inventory chip, notice line, Tape strip, banner and the thumb bar's actions; swapped out in Stow. It
 *  composes the `QueuedChip` while the state is `Queued`, but **not** when the waiting scan resumes into a `Resolved.*` state: that
 *  resume is the sheet, which is composed in the same `Box` above this screen and draws the chip itself. Drawing it here too would
 *  show the chip twice and put `scan.queuedChip` on two nodes. (7) */
@Composable fun ScanIdleContent(vm: ScanViewModel, navigator: Navigator, debug: Boolean, notice: SessionNotice?,
                                onDismissNotice: () -> Unit, onCamera: () -> Unit = {}, onBrowse: () -> Unit = {},
                                onSettings: () -> Unit = {}, onOpenItem: (String) -> Unit = {})

/** The sheet body only, composed inside ResolveSheetHost's Surface; the scrim is the host's. `onDirtyChanged` is the
 *  `Unknown` name field's unsaved input, which the host writes into AppGraph.scanContext. (8) */
@Composable fun ResolveSheet(model: SheetModel, images: ImageLoader?, onInput: (ScanInput) -> Unit,
                             onDirtyChanged: (Boolean) -> Unit, modifier: Modifier = Modifier)

/** Items/Trash tabs, search, levels and crumbs, both pick modes. `onOpenItem` is where a row's body and a trash row's
 *  body go (4.7's `Navigator.pushItem`); task 10's own `composable<BrowseRoute>` leaves it at the `{}` default, because
 *  `ItemRoute` has no destination yet and `NavHostController.navigate` throws for an undeclared route, and task 11
 *  passes `onOpenItem = navigator::pushItem` when it declares one — the same shape as `ScanScreen`'s `onOpenItem`. It
 *  draws its thumbs through Coil's singleton and takes no `ImageLoader`. (10) */
@Composable fun BrowseScreen(vm: BrowseViewModel, navigator: Navigator, modifier: Modifier = Modifier,
                             onOpenItem: (String) -> Unit = {})

package com.taldro.app.ui.components

/** Owns the bottom 40 % and every primary/destructive action: primary 56 dp, secondary 48 dp, 12 dp spacing. */
@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)

/** 600 ms hold with a progress ring; double-tap when touch exploration is on. Task 8 ships **both** forms —
 *  the slot form is primary and the label form delegates to it — because tasks 9/12 and 10/11 assumed different
 *  ones. A new call site uses the slot form. (8) */
@Composable fun HoldToConfirm(onConfirmed: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
                              holdMillis: Long = 600L, content: @Composable RowScope.() -> Unit)
@Composable fun HoldToConfirm(label: String, onConfirm: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)

/** A banner in the thumb zone; there are no dialogs. It takes the error whole, so the message and the code on screen
 *  always come from the same error: `error.message` on the node tagged `tag`, `error.code` on the sibling node tagged
 *  `codeTag` (a screen's `*.errorCode`). **Retry** is composed only when both `retryTag` and `onRetry` are given; a
 *  screen whose error can be retried declares a `*.errorRetry` tag for it. */
@Composable fun ErrorBanner(error: TaldroError, tag: String, codeTag: String, modifier: Modifier = Modifier,
                            retryTag: String? = null, onRetry: (() -> Unit)? = null)
/** A 2 dp LinearProgressIndicator, composed only while `visible`. */
@Composable fun ProgressHairline(visible: Boolean, modifier: Modifier = Modifier)
@Composable fun StateBackdrop(color: Color, dimmed: Boolean, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit)
@Composable fun TapeStrip(rows: List<TapeRow>, count: Int, expanded: Boolean, onToggle: () -> Unit, onUndo: (RowId) -> Unit,
                          onRetry: (RowId) -> Unit, onOpen: (String) -> Unit, modifier: Modifier = Modifier)
@Composable fun TapeRowView(row: TapeRow, position: Int, onUndo: (RowId) -> Unit, onRetry: (RowId) -> Unit,
                            onOpen: (String) -> Unit, modifier: Modifier = Modifier)   // draws its thumb through Coil's singleton; composes
                                                                                     // no rename field — StowPanel adds tape.row.rename.<n> (9)
@Composable fun QueuedChip(modifier: Modifier = Modifier)   // "1 scan waiting"; tags itself scan.queuedChip. The surface the scan
                                                            // resumes into is the one that draws it, and the surface underneath
                                                            // stands down: the sheet while Queued(resume = Resolved.*) (8), the
                                                            // Stow panel while Queued(resume = Stowing) (9), and ScanIdleContent (7)
                                                            // while Queued with any other resume.
                                                            // ScanIdleContent must not draw it for a Resolved.* resume:
                                                            // the sheet is a sibling in the same Box, not a popup, so both would be
                                                            // composed, the chip would be visible twice (the lower one through the
                                                            // scrim) and scan.queuedChip would be on two nodes at once
@Composable fun QuantityStepper(value: Int, onDelta: (Int) -> Unit, minusTag: String, plusTag: String, valueTag: String,
                                modifier: Modifier = Modifier, enabled: Boolean = true)          // (8)
@Composable fun ItemRow(item: ItemDto, rowTag: String, enterTag: String, onOpen: () -> Unit, onEnter: (() -> Unit)?,
                        modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean = false,
                        subtitle: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null)  // (10); Coil singleton, no loader parameter
@Composable fun Breadcrumb(root: String?, rootTag: String?, crumbs: List<PathEntry>, tagFor: (String) -> String,
                           onRoot: () -> Unit, onCrumb: (String) -> Unit, modifier: Modifier = Modifier)   // (10); Item (11) passes root = null
```

`AppGraph.images` is `ImageLoader?` (task 6: `commonTest` cannot build one, and `TaldroApplication` installs the
real one as Coil's singleton). Every composable that draws an image therefore either takes `ImageLoader?` and
falls back to the singleton, or takes no loader at all — `TapeRowView`, `ItemRow` and `BrowseScreen` take none.
No screen declares a non-null `images: ImageLoader`: `graph.images` does not type-check against it.

**Reporting `ScanContext.dirty`.** One mechanism, because `FieldSettled` and the context must not race: a screen
with unsaved text input writes the `dirty` half of `AppGraph.scanContext` itself (`copy(dirty = …)`, so the host
half `ScanContextProvider` derives from the back stack survives) and, when the input settles, sends `FieldSettled`
— so the flag is already clean when `FieldSettled` releases a queued scan. A flag forwarded through the
composition (a composition-local holder a provider folds in on its next run) reaches the pipeline a frame after
the `FieldSettled` the same tap sends, and the released scan is queued again, so no screen reports that way;
spec section 4's "the screens' edit state" is this `dirty` half. The three writers: task 11's `ItemViewModel` for
its inline edits; task 9's `ScanViewModel.setDirty`, which `StowPanel`'s `onDirtyChanged` calls for the rename
field; and task 8's `ResolveSheetHost`, which takes `ResolveSheet`'s `onDirtyChanged` for the `Unknown` sheet's
name field. `ScanContextProvider` forwards every change of the flow as `ContextChanged` and writes `dirty = false`
for every new top entry but an `ItemRoute` one: `Item`'s editor lives in a retained `ItemViewModel`, so an entry
that is covered and comes back still holds its unsaved text and re-reports it on `ON_RESUME` — as it does after a
save the server refused — and a `false` written by the provider would race that report. For the sheet and the Stow
panel the reset is redundant rather than wrong: their text dies with the composition and each reports clean from
its own `DisposableEffect`. Writing it is also what clears the flag when an `Item` is left. The writer sends no
`ContextChanged` of its own, and does not need to: `ScanContextProvider` collects `AppGraph.scanContext` and
forwards every value it takes — a direct write included — as one `ContextChanged`, while its other effect writes
only the host half, keyed on the back-stack entry. A second send from the writer would arrive as a duplicate. Screens report nothing when reporting would only hide a scan: `Browse` reports
neither its search box (it applies as you type) nor its **New item** name field (the draft lives in the retained
`BrowseViewModel`, and no surface over `Browse` composes `scan.queuedChip`, so a held scan would have nowhere to say
so — task 10 step 8 records it). `FieldSettled` is the one UI action that travels the
pipeline's events channel instead of being reduced on arrival, so it is ordered behind the scans and writes
already queued there and can never release a scan against a snapshot those have outrun (7). A released scan
resumes into the surface it interrupted: `Queued(resume = Stowing)` keeps the Stow panel up (9) and
`Queued(resume = Resolved.*)` keeps the sheet up (8), the `Unknown` one with its typed name — and the surface the
scan resumes into is the one that draws the queued chip, so the screen under a sheet draws none. Settling the
field — saving it, clearing it, or a Back that discards its text — is what lets the scan through; so is the
`Done` a Tape row's **Open** sends while a scan waits in Stow, which ends the session and releases the scan into
`Idle`, where it takes the ordinary sheet path rather than a `StowController` the user can no longer see (4.3).
The sheet's **Dismiss**, its scrim tap and its Back are the opposite — the user asking for that surface to go
away — and the waiting scan goes with it, to `Idle` (5.9).
The `Unknown` sheet's name field participating in `dirty` is also what pauses the 8 s auto-dismiss of 4.4 — one
mechanism, both behaviours, no extra `ScanInput`.

### ui.nav (task 3; spec section 4)

```kotlin
package com.taldro.app.ui.nav

@Serializable object SignInRoute
@Serializable object ScanRoute                       // start of Main, never popped
@Serializable data class ItemRoute(val id: String)
@Serializable data class PhotoRoute(val itemId: String, val capture: Boolean)
@Serializable data class BrowseRoute(
    val parentId: String? = null,
    val pickMoveOf: String? = null,                   // MoveTarget mode: the item being moved
    val pickAttachTag: String? = null,                // AttachTarget mode: the tag being linked
)
@Serializable object InventoriesRoute
@Serializable object SettingsRoute
@Serializable object MembersRoute

class Navigator(private val nav: NavHostController) {
    val itemOnTop: StateFlow<String?>                 // ItemRoute.id of the current entry, else null
    fun onEntryChanged(entry: NavBackStackEntry?)     // MainNavHost calls it on every back-stack change; the only writer of itemOnTop
    /** From the sheet or a Tape row: pops to Scan first so sheet-opened items never stack. */
    fun openItemFromScan(id: String)
    /** From a child row on Item or a row on Browse: pushes; Back returns to the screen it came from. */
    fun pushItem(id: String)
    /** From a crumb on Item: never pushes. Pops to the existing ItemRoute(id) when one is on the
     *  stack; otherwise pops every Item entry above the nearest non-Item entry and pushes the
     *  ancestor in their place. */
    fun openAncestor(id: String)
    // this plan adds, same rules as the spec's prose:
    fun openBrowse(route: BrowseRoute)                // push a level or a picker
    fun popBrowseTo(route: BrowseRoute)               // popBackStack(route, inclusive = false); task 10 replaces task 3's popBrowseTo(parentId: String?):
                                                      // type-safe Navigation matches a route by all its arguments, so a picker's
                                                      // BrowseRoute(parentId, pickMoveOf = …) level is never matched by BrowseRoute(parentId)
    fun openPhoto(itemId: String, capture: Boolean); fun openInventories(); fun openSettings(); fun openMembers()
    fun popToScan()                                   // popBackStack(ScanRoute, inclusive = false)
    fun back(): Boolean
    var onSameItem: (String) -> Unit                  // called instead of navigating when id == itemOnTop.value; ItemScreen (11) points it at
                                                      // its ItemViewModel.flash() while composed and resets it on dispose
}
val LocalNavigator: ProvidableCompositionLocal<Navigator>   // provided by MainNavHost around its NavHost
// Navigator(nav) is created per NavHostController by AppGraph.navigatorFactory; `onSameItem` is assigned afterwards.
// ui/nav/TaldroNavHost.kt holds two composables: SignInNavHost(graph) and MainNavHost(...). Tasks 3 and 4 ship
// MainNavHost(graph), which builds its own NavHostController — provisional. Task 7 hoists the controller and the
// Navigator into TaldroApp (the sheet host and the ScanContext provider sit above the NavHost and need the same
// controller), so from task 7 on the signature is MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator).
// Every later task calls that form and none changes it: 10, 11, 12 and 13 add destinations, 10, 11 and 13 add arguments
// to its ScanScreen call, and 8 composes ScanNavigationCollector beside it in TaldroApp, where 10 passes it onOpenBrowse
// and 11 onOpenItem. From task 4 on, MainNavHost collects Session.mustPickInventory and, while it is true and Inventories is
// not on top, calls navigator.popToScan() then navigator.openInventories() — the spec's popUpTo(ScanRoute), since Scan is
// never popped; the value is read live, so the pop to Scan after a selection never reopens it. Task 7's rewrite keeps it.
```

### debug injector and launch extras (task 1 extras; task 5 injector; spec 9.1–9.3)

```kotlin
// Extras.kt lives in src/main; LaunchExtras lives in src/release and src/debug — same package, same signature.
// It cannot live in main: Android *adds* a build type's sources to main, so a main object plus a same-package
// debug object is a redeclaration in the debug variant, and a debug-package object is not the symbol main compiles against.
package com.taldro.app.android
data class Extras(val baseUrl: String?, val forceNoIndex: Boolean)
object LaunchExtras { fun read(intent: Intent?): Extras }            // debug: string extras "base_url", "force_no_index" == "true"

// androidApp/src/debug/kotlin/com/taldro/app/android/debug/
package com.taldro.app.android.debug
object DebugScanInjector {
    fun inject(context: Context, tag: String, source: String?, delayMs: Long?)   // → InjectedTagScanner.inject; source "nfc" | "qr", default nfc; delay default 0
}
class DebugScanReceiver : BroadcastReceiver()          // exported; action com.taldro.app.debug.SCAN; extras: tag (String, required), source (String?), delay_ms (Long?)
class DebugScanLinkActivity : Activity()               // Theme.NoDisplay, noHistory, excludeFromRecents, exported;
                                                       // taldro-debug://scan?tag=<urlencoded>&source=…&delay_ms=…; injects and finishes
object DebugGraph {
    @Volatile var engineOverride: HttpClientEngine? = null     // read by TaldroApplication when building AppGraph in debug — a graph per distinct
                                                               // launch Extras (7); androidTest sets its MockEngine (FakeTaldroServer.engine from 14)
    val injector: InjectedTagScanner                           // the instance CompositeTagScanner(NfcTagScanner, injector) wraps in debug
}
// Contract fixed by the delivery design:  adb shell am broadcast -a com.taldro.app.debug.SCAN --es tag e2e-item-a -p com.taldro.app.debug
// Maestro (no shell step):                openLink: taldro-debug://scan?tag=${E2E_TAG_NEW}
// base_url launch extra: written into BaseUrl before the first composition; if it differs from the stored session's base URL the session is wiped.
```

### testTag catalogue (spec section 4; the task that composes a screen owns its rows)

| Screen (task) | testTags |
|---|---|
| root (1) | `scan.root`, `scan.state` (debug only; `ScanState.name`) |
| SignIn (3) | `signin.root`, `signin.baseUrl`, `signin.email`, `signin.password`, `signin.submit`, `signin.registerToggle`, `signin.inviteCode`, `signin.invitePreview`, `signin.displayName`, `signin.register`, `signin.error`, `signin.errorCode`, `signin.progress` |
| Inventories (4) | `inventories.root`, `inventories.list`, `inventories.row.<inventoryId>`, `inventories.create`, `inventories.createName`, `inventories.createConfirm`, `inventories.join`, `inventories.joinCode`, `inventories.joinPreview`, `inventories.joinConfirm`, `inventories.refresh`, `inventories.empty`, `inventories.reason`, `inventories.reasonDismiss`, `inventories.error`, `inventories.errorCode` |
| Scan idle (7, except where marked) | `scan.status`, `scan.notice` (4), `scan.noticeDismiss`, `scan.inventoryChip` (4), `scan.camera`, `scan.cameraClose` (12), `scan.torch` (12), `scan.cameraPermission` (12), `scan.cameraSettings` (12), `scan.browse`, `scan.settings`, `scan.manualEntry`, `scan.manualSubmit`, `scan.banner`, `scan.bannerCode`, `scan.bannerRetry`, `scan.tapeStrip`, `scan.queuedChip` (also composed by `ItemThumbBar`, 11) — task 4 declares `SCAN_INVENTORY_CHIP` and `SCAN_NOTICE` and task 7 only composes them; task 7 declares `scan.queuedChip` on `QueuedChip` itself, and exactly one surface composes it for a given `Queued` state: the resolve sheet (8) for a `Resolved.*` resume, the Stow panel (9) for `Stowing` — which replaces the idle content at that call site — and `ScanIdleContent` (7) for any other, which is why it skips the chip for a `Resolved.*` resume, the one case where the other surface is composed above it rather than instead of it |
| Tape rows (7) | `tape.row.<n>`, `tape.row.status.<n>` (`RowStatus` class name), `tape.row.undo.<n>` (on `Done` rows with effects and, labelled Retry undo, on `UndoFailed(retryable = true)`), `tape.row.retry.<n>` (on `Failed(retryable = true)`), `tape.row.rename.<n>` (task 9: rows that created an item, and only inside Stow — `TapeRowView` does not compose it), `tape.row.open.<n>` (absent when `itemId` is null); `<n>` indexes the visible list: the Stow session's rows inside Stow, the whole Tape in the expanded strip |
| Stow (9) | `stow.header`, `stow.boxName`, `stow.boxPath`, `stow.count`, `stow.done`, `stow.banner`, `stow.bannerCode` (the code node of the rename-error banner), `stow.bannerSwitch` |
| ResolveSheet (8) | `resolve.sheet`, `resolve.scrim` (the tap-outside dismiss), `resolve.handle` (the drag handle of 3.3: a vertical drag snaps the sheet from 45 % to full height, and it carries an accessibility action to expand), `resolve.variant` (`Resolution` class name), `resolve.name`, `resolve.path`, `resolve.thumb`, `resolve.qtyMinus`, `resolve.qtyPlus`, `resolve.qtyValue`, `resolve.primary`, `resolve.open`, `resolve.checkOut`, `resolve.putInBox`, `resolve.stowInto`, `resolve.restore`, `resolve.switch`, `resolve.match.<n>`, `resolve.elsewhereChip`, `resolve.createName`, `resolve.create`, `resolve.attach`, `resolve.retry`, `resolve.dismiss`, `resolve.viewerNote`, `resolve.progress`, `resolve.error`, `resolve.errorCode` |
| Item (11) | `item.root`, `item.image`, `item.addPhoto`, `item.name`, `item.nameField`, `item.description`, `item.descriptionField`, `item.quantity`, `item.qtyMinus`, `item.qtyPlus`, `item.save`, `item.cancel`, `item.crumb.<itemId>`, `item.prop.<n>`, `item.propKey.<n>`, `item.propValue.<n>`, `item.propRemove.<n>`, `item.propAdd`, `item.tag.<n>`, `item.tagRemove.<n>`, `item.tagField`, `item.tagAddByScan`, `item.tagCamera` (wired by 12), `item.linkingBanner`, `item.linkingCancel`, `item.child.<itemId>`, `item.browseChildren`, `item.move`, `item.stowInto`, `item.trash`, `item.trashedBanner`, `item.restore`, `item.fieldError.<field>`, `item.error`, `item.errorCode`, `item.errorRetry`, `item.gone`, `item.goneBack`, `item.flash` (exists for 600 ms after `ItemViewModel.flash()`) |
| Photo (12) | `photo.root`, `photo.preview`, `photo.shutter`, `photo.pick`, `photo.confirm`, `photo.retake`, `photo.image`, `photo.replace`, `photo.delete`, `photo.close`, `photo.progress`, `photo.error`, `photo.errorCode` |
| Browse (10) | `browse.root`, `browse.search`, `browse.tabItems`, `browse.tabTrash`, `browse.create`, `browse.createName`, `browse.createConfirm`, `browse.up`, `browse.crumbRoot`, `browse.crumb.<itemId>`, `browse.row.<itemId>`, `browse.enter.<itemId>`, `browse.restore.<itemId>`, `browse.purge.<itemId>`, `browse.emptyTrash`, `browse.empty`, `browse.pickHere`, `browse.pickRoot`, `browse.pickCancel`, `browse.error`, `browse.errorCode`, `browse.errorRetry` (no positional `browse.row.<n>`) |
| Settings (13) | `settings.root`, `settings.inventoryName`, `settings.inventoryNameField`, `settings.inventoryNameSave`, `settings.inventoryRole`, `settings.members`, `settings.leave`, `settings.deleteInventory`, `settings.switch`, `settings.displayName`, `settings.displayNameField`, `settings.displayNameSave`, `settings.passwordCurrent`, `settings.passwordNew`, `settings.passwordSave`, `settings.deleteAccountPassword`, `settings.deleteAccount`, `settings.token.<tokenId>`, `settings.tokenRevoke.<tokenId>`, `settings.haptics`, `settings.keepAwake`, `settings.baseUrl`, `settings.signOut`, `settings.version`, `settings.error`, `settings.errorCode`, `settings.fieldError.<field>` |
| Members (13) | `members.root`, `members.row.<userId>`, `members.role.<userId>`, `members.remove.<userId>`, `members.invite.<inviteId>`, `members.inviteCode.<inviteId>`, `members.inviteCopy.<inviteId>`, `members.inviteRevoke.<inviteId>`, `members.inviteCreate`, `members.inviteRole`, `members.inviteExpiry`, `members.inviteMaxUses`, `members.inviteConfirm`, `members.newCode`, `members.newCodeCopy`, `members.newCodeShare`, `members.error`, `members.errorCode` |

`resolve.primary` is the **slot that wraps** the variant's primary button (`resolve.open`, `resolve.restore`, `resolve.switch`, `resolve.create`, `resolve.retry`), not a second tag on the same node, so both selectors resolve and the one-tag-per-node rule holds; `TestTagAuditTest` expects that nesting. Client-side `*.errorCode` values (no API envelope behind them) are `network`, `timeout`, `overflow` and `capture_failed`. `TaldroError.Server` renders by status: `internal` for 500 and `unavailable` for 503 whether or not an envelope came back, and `server` for any other status whose body carries no envelope or a code the app does not know (a proxy's 502, say). A screen whose `*.error` banner can be retried carries a `*.errorRetry` node beside the code node (`scan.bannerRetry`, `browse.errorRetry`, `item.errorRetry`); `ErrorBanner` composes Retry only when it is given that tag.

`browse.create` is the toggle and stays composed while the panel is open (the Inventories pattern of task 4), so the panel adds no cancel node. There is no `item.tagAdd`: the tag field is composed whenever the item is editable and no other editor is open, so nothing opens it, and `item.save` / `item.cancel` close it. `item.tagCamera` follows `item.addPhoto` — task 11 composes it inert, task 12 gives it its `onClick` — and it is gated on `state.editable`, never on `codeScanner != null`, which is what keeps it composed in `commonTest`, where `AppGraph.codeScanner` is null. Every `item.*` constant belongs to task 11's block of `object Tags` and to `Tags.all`, so declaring it there is what keeps it inside `TagsTest` and task 14's per-surface walk.

`object Tags` in `shared/ui/TestTags.kt` (task 1, grown per task) holds every constant and the `fun` builders for qualified ones (`Tags.inventoriesRow(id)`, `Tags.tapeRow(n)`, …); screens never write a tag string inline, so the audit and the flows read the same names.

## Test harness interface

Defined in the task noted in the comment, used by every later task. All fakes live in `commonTest/fake/` and run on the JVM under `runTest` with a `StandardTestDispatcher`; `TestGraph` builds the real `AppGraph` over them in the order of section 8, which is itself the test that no constructor cycle exists.

**`advanceUntilIdle()` is a barrier for the fake API.** `FakeTaldroServer`'s `MockEngine` runs its handler on `Dispatchers.Unconfined` (task 3), in the coroutine that sent the request, and the answer resumes the caller on the test scheduler — so when `advanceUntilIdle()` returns, every request the scheduler's work sent has been answered and the answer applied, `stateDispatcher` work included. It does not wait for three things: a request a `gate` holds, until the test completes `release` (await `Gate.arrived` to know it got there); work off the test scheduler, which the test joins; and `backgroundScope` work, because `advanceUntilIdle()` returns as soon as only that is left (task 4). **And a barrier is not a freeze: it advances virtual time, so every timer the code under test has armed runs to its end before it returns** — the 8 s auto-dismiss every `Resolved.*` arms, the 400 ms quantity coalesce, the 600 ms flash. Where a timer must not fire before the assertion, pump with `runCurrent()` instead: the fake answers within the current virtual instant, so the request the current step sent is answered without the clock moving at all. Awaiting the real thing (a `suspend` call, `Job.join()`, `Gate.arrived.await()`, `state.first { … }`) stays correct everywhere. Task 6 states the rule for every later task.

```kotlin
package com.taldro.app.fake

/** The fake API: a Ktor MockEngine handler over an in-memory model of users, inventories, members, invites, items, tags and trash
 *  implementing the API semantics the app depends on (spec 12.1). The generated client runs unchanged over `engine`. Task 2 ships it with
 *  canned bodies per route (`respond`/`fail`); task 6 grows the model and keeps every contract below verbatim.
 *
 *  Paths drop the `/api/v1` prefix and keep their leading slash — `/me`, `/auth/login`, `/inventories/{id}/items` — both in
 *  `Recorded.path` and in what registrations match on, so `path.substringAfter("/inventories/$id")` is a suffix rather than the whole
 *  string. Every registration (`respond`, `fail`, `failNetwork`, `failTimeout`, `delay`, `gate`) is normalised to that form, so
 *  `respond("GET", "me", …)` and `respond("GET", "/me", …)` are one route. Request ids are `fake-req-1`, `fake-req-2`, … counted per
 *  request and nothing else, whatever a test seeded. A request is recorded before any fault, delay or gate is consulted. */
class FakeTaldroServer(val clock: FakeClock = FakeClock()) {           // task 2 ships it with no clock (canned bodies need no
                                                                       // timestamps); task 3 adds the parameter with FakeClock, task 6 starts using it
    val engine: HttpClientEngine                                       // MockEngine bound to the handler, its MockEngineConfig.dispatcher = Dispatchers.Unconfined
                                                                       // (3); hand it to TaldroClient or DebugGraph.engineOverride
    val requests: List<Recorded>                                       // every request in order, for call-order assertions
    data class Recorded(val method: String, val path: String, val query: Map<String, String>, val body: JsonElement?, val bearer: String?, val requestId: String)
    fun clearRequests()
    fun calls(): List<String>                                          // (6) "METHOD /path" per recorded request, e.g. "GET /me"

    // model (task 6; ids are "<prefix>-NNNNNN" off one counter — usr-, inv-, itm-, … — timestamps from `clock`)
    data class FakeUser(val id: String, val email: String, val password: String, val displayName: String, val token: String)
    fun addUser(email: String, password: String = "correct horse", displayName: String = email.substringBefore('@')): FakeUser
    fun addInventory(name: String, owner: FakeUser): InventorySummary
    fun addMember(inventoryId: String, user: FakeUser, role: String)
    fun addInvite(inventoryId: String, role: String = "editor", expiresAt: Instant? = null, maxUses: Int? = null): JsonObject   // the invite as the API writes it
    fun addItem(inventoryId: String, name: String, parentId: String? = null, tags: List<String> = emptyList(),
                quantity: Int = 1, properties: Map<String, String> = emptyMap(), withImage: Boolean = false): ItemDto
    fun trashItem(inventoryId: String, itemId: String)                 // stamps deleted_at and a deletion_id on the subtree
    fun item(inventoryId: String, itemId: String): ItemDto?               // current state, trashed included (a model read, not a request)
    fun items(inventoryId: String): List<ItemDto>
    fun userDto(user: FakeUser): UserDto
    // Over HTTP the model answers as the API does: GET, PATCH and DELETE …/items/{id} see live items only, so a trashed item is
    // 404 not_found naming the item; restore, purge, the image route and both lookups see trashed items too. An unmodelled route
    // is 404 not_found with details.resource = "route", which no repository mistakes for a gone inventory. The model is as strict as
    // the API about bearers: an authenticated route no canned answer or fault covers answers 401 unauthorized to a token none of
    // its users holds (a canned login's `tal_new`, say), and the client's onUnauthorized then signs the graph out (6).

    // canned behaviour (task 2) and fault injection
    fun respond(method: String, path: String, status: Int, body: JsonElement?)          // exact path (without /api/v1), no query; replaces the model for that route
    fun fail(method: String, pathPrefix: String, status: Int, code: String, message: String = code, details: JsonElement? = null, times: Int = 1)
                                                                       // the next `times` matching requests answer with the error envelope and a request_id
    fun failNetwork(method: String, pathPrefix: String, times: Int = 1)     // throws FakeNetworkFailure (an Exception, so ErrorParser maps it to Network)
    fun failTimeout(method: String, pathPrefix: String, times: Int = 1)     // throws SocketTimeoutException
    // TaldroClient retries a GET once on a transport failure, and the retry is a second matching request: `times = 2` is what
    // makes a GET fail, while `times = 1` answers normally on the retry and records the path twice. Writes are never retried.
    class FakeNetworkFailure(message: String) : Exception(message)
    fun delay(method: String, pathPrefix: String, by: Duration)             // suspends the handler before it answers. The Unconfined engine is not a
                                                                       // `Delay`, so this waits in real time, not on the test scheduler: keep it to a few
                                                                       // milliseconds and reach for `gate` to hold a request open until the test says so
    fun gate(method: String, pathPrefix: String, exact: Boolean = false): Gate   // the next matching request completes `arrived` and suspends until
                                                                       // `release` completes; one gate holds one request. `exact = true` matches that one path and nothing under it —
                                                                       // a prefix gate on `/inventories/{inv}/items` would also catch the read-modify-write `GET …/items/{id}` and deadlock
    class Gate(val method: String, val prefix: String, val exact: Boolean = false) {
        val arrived: CompletableDeferred<Unit>; val release: CompletableDeferred<Unit>   // await `arrived`, assert, then `release.complete(Unit)`
    }
    fun revokeToken(token: String)                                     // subsequent calls with it → 401 unauthorized
}

/** Test TagScanner: `emit` pushes a ScannedTag like a physical tap; `state` is settable. Distinct from InjectedTagScanner (debug build). */
class FakeTagScanner(clock: FakeClock, initial: ScannerState = ScannerState.Armed) : TagScanner {              // task 5
    override val tags: SharedFlow<ScannedTag>; override val state: MutableStateFlow<ScannerState>
    val armCalls: Int; val disarmCalls: Int
    fun emit(value: String, source: ScanSource = ScanSource.NFC)
    override suspend fun arm(); override suspend fun disarm()
}

class FakeHaptics : Haptics {                                                                                    // task 5
    override var enabled: Boolean = true
    val played: List<Pair<Feedback, Float>>                              // every play() in order, whether or not enabled
    fun playedFeedback(): List<Feedback>; fun clear()
    override fun play(feedback: Feedback, intensity: Float)
}

class FakeClock(start: Instant = Instant.parse("2026-09-11T00:00:00Z")) : AppClock {                          // task 3
    override fun now(): Instant
    fun advance(by: Duration); fun set(to: Instant)
}

class FakeTokenStore(initial: StoredSession? = null) : TokenStore {                                             // task 3
    var stored: StoredSession?
    val writes: List<StoredSession?>                                     // every write() and clear() (as null), in order
    var failReads: Boolean                                               // simulate the Keystore decrypt failure: read() returns null
    override suspend fun read(): StoredSession?; override suspend fun write(session: StoredSession); override suspend fun clear()
}

/** Builds the whole graph with plain constructors over the fakes. Every test that needs more than one part uses it. */
@Suppress("LongParameterList")                                           // eight parameters once task 5 inserts scanner and haptics, nine from 13
class TestGraph(
    val server: FakeTaldroServer = FakeTaldroServer(),
    val clock: FakeClock = server.clock,
    val scanner: FakeTagScanner = FakeTagScanner(clock),
    val haptics: FakeHaptics = FakeHaptics(),
    val tokenStore: FakeTokenStore = FakeTokenStore(),
    val scheduler: TestCoroutineScheduler,                               // from the test's TestScope
    val forceNoIndex: Boolean = true,                                    // task 3: the index is suppressed unless a test opts in with
                                                                         // false — from task 6 every selection rebuilds it with a real
                                                                         // listing, which the model refuses (401) for a canned token; the
                                                                         // tests that read the index (task 6 on) pass forceNoIndex = false
    val launchBaseUrl: String? = null,                                   // task 3: the two boot() cases
    val lastBaseUrl: LastBaseUrl = LastBaseUrl.InMemory(),               // task 13: forwarded to AppGraph; boot()'s third case
) {
    val dispatcher: TestDispatcher                                       // StandardTestDispatcher(scheduler); also the graph's stateDispatcher
    val scope: CoroutineScope                                            // CoroutineScope(SupervisorJob() + dispatcher): the graph outlives a single
                                                                         // test and a TestScope's backgroundScope belongs to a TestScope the harness does not own
    fun close()                                                          // cancels `scope`; every test that builds one closes it
    val graph: AppGraph                                                  // AppGraph(engine = server.engine, tokenStore, scanner, codeScanner = null, haptics, clock,
                                                                         // scope, debug = true, forceNoIndex, launchBaseUrl, stateDispatcher = dispatcher, and
                                                                         // lastBaseUrl from 13), named arguments; no imageLoaderFactory, so graph.images is null
                                                                         // in commonTest
    // shortcuts, by the task that adds each
    val session get() = graph.session; val active get() = graph.activeInventory; val account get() = graph.account              // (3)
    val lists get() = graph.listCache; val inventories get() = graph.inventories                                              // (4)
    val cache get() = graph.itemCache; val index get() = graph.index; val items get() = graph.items; val lookup get() = graph.lookup
    val trash get() = graph.trash; val resolver get() = graph.resolver; val images get() = graph.images                        // (6)
    val pipeline get() = graph.pipeline; val tape get() = graph.tape; val controllers get() = graph.controllers                 // (7)
    suspend fun signedIn(user: FakeTaldroServer.FakeUser, inventoryId: String): TestGraph   // (6) session.signIn + selectInventory(inventoryId) + index.rebuild
                                                                                            // joined; under the default forceNoIndex that rebuild lists nothing
    fun scanContext(ctx: ScanContext)                                    // (7) graph.scanContext.value = ctx, then pipeline.input(ContextChanged(ctx)), as ScanContextProvider does
}
```

Fixture helpers used by more than one test class (`fake/Fixtures.kt`, task 6): `fun FakeTaldroServer.seedInventory(owner: FakeUser, name: String = "Home"): Seeded` returning `Seeded(inventory, boxA, boxB, itemInB, itemA, itemC, itemD, trashed)` mirroring the e2e fixtures of spec 9.5, so a `commonTest` case and a Maestro flow describe the same shelf. **`seedInventory` collapses 9.5's three trashed items** (`e2e-item-trashed-stow`, `e2e-item-trashed`, `e2e-item-trashed-browse`) into the single root-level `trashed`; a test that needs a second one adds it itself (task 10 does). Task 6 also **replaces** `FakeTaldroServer.kt` whole rather than extending task 2's file: the canned-body handler becomes the first branch of a routing handler, and task 2's surface is carried over verbatim — the path contract and its `canon` normalisation, `fake-req-N` request ids, `Gate`, `FakeNetworkFailure` — and so is what task 3 changed: the `clock` parameter and the engine on `Dispatchers.Unconfined`. That is the only reason task 2's `FakeTaldroServerTest` (with task 3's two dispatcher cases) and `TaldroClientTest` keep passing. It does not rewrite the path computation; where the file on `main` differs from the brief, `main` wins. Task 14 is the task that puts the fakes on `androidApp`'s instrumented classpath (`kotlin.srcDir` on `androidTest`, a `*Test.kt` exclude so `FakeTaldroServerTest` stays a JVM test, the `kotlin.time.ExperimentalTime` opt-in, and `ktor-client-core`, `kotlinx-serialization-json` and `kotlinx-coroutines-test`). Before it, an instrumented test carries its own `MockEngine`: task 7 puts `ktor-client-mock` on the instrumented configuration for its `SmokeApi`, and task 14 builds on that line. Either way each class gets a graph over the engine it installed because task 7's `TaldroApplication.graph(extras)` builds one graph per distinct launch `Extras`.

### Maestro and runner variables (spec 9.4, 9.5)

Read by `run.sh` from the environment (`.env.e2e`): `TALDRO_E2E_BASE_URL` (origin), `TALDRO_E2E_SEED_TOKEN` (seed owner, Bitwarden "taldro staging seed owner"), `RUN_ID` (default UTC timestamp). Exported by `seed.sh` to `out/<RUN_ID>/env.pass1` (and `env.pass2` for the `-p2` inventory) and passed to Maestro:

| Variable | Value | Used by |
|---|---|---|
| `BASE_URL` | `TALDRO_E2E_BASE_URL` | sign-in subflow `launchApp` argument `base_url` |
| `FORCE_NO_INDEX` | `"false"` in every flow's `env:`; `-e FORCE_NO_INDEX=true` in pass 2 | `launchApp` argument `force_no_index` |
| `RUN_ID` | the run | `09` (QR payload `TALDRO/e2e?run=<RUN_ID>`), `13` (the created item's name and the typed tag), naming |
| `E2E_EMAIL`, `E2E_PASSWORD` | throwaway user a `e2e-<RUN_ID>-a@taldro.test` | sign-in subflow, `01` |
| `E2E_EMAIL_B`, `E2E_INVITE_CODE`, `E2E_INVITE_CODE_B` | user b's email; two editor invites on `e2e-<RUN_ID>` | `02` |
| `E2E_INVENTORY_ID`, `E2E_INVENTORY_NAME` | `e2e-<RUN_ID>` (pass 2: `e2e-<RUN_ID>-p2`) | sign-in subflow, `01`, `03` |
| `E2E_OTHER_INVENTORY_ID` | `e2e-<RUN_ID>-other` (pass 1 only) | `08` (foreign) |
| `E2E_TAG_BOX_A`, `E2E_BOX_A_ID` | box "e2e box A" (root), tag `e2e-box-a` | `07`, `08`, `10` |
| `E2E_TAG_BOX_B`, `E2E_BOX_B_ID` | box "e2e box B" inside A, tag `e2e-box-b` | `08` (cycle) |
| `E2E_TAG_ITEM_IN_B`, `E2E_ITEM_IN_B_ID` | item "e2e in B" inside B, tag `e2e-item-in-b` | `08` |
| `E2E_TAG_ITEM_A`, `E2E_ITEM_A_ID` | item "e2e item A" (root), tag `e2e-item-a` | `08` |
| `E2E_TAG_ITEM_C`, `E2E_ITEM_C_ID` | item "e2e item C" inside A, tag `e2e-item-c` | `07` (crumb), `11b` |
| `E2E_TAG_ITEM_D`, `E2E_ITEM_D_ID` | item "e2e item D" (root), tag `e2e-item-d` | `10` |
| `E2E_TAG_TRASHED_STOW` | item "e2e trashed for stow", trashed, tag `e2e-item-trashed-stow` | `08` |
| `E2E_TAG_TRASHED`, `E2E_TRASHED_ID` | item "e2e trashed", trashed, tag `e2e-item-trashed` | `11a` (sheet restore) |
| `E2E_TAG_TRASHED_BROWSE`, `E2E_TRASHED_BROWSE_ID` | item "e2e trashed for browse", trashed, tag `e2e-item-trashed-browse` | `11a` (trash tab restore) |
| `E2E_TAG_OTHER`, `E2E_OTHER_ITEM_ID` | item "e2e other" in the `-other` inventory, tag `e2e-item-other`; the tag in both passes (user a stays a member of `-other`), the id in pass 1 only | `08` (foreign, both passes) |
| `E2E_TAG_QR` | item "e2e qr", tag `TALDRO/e2e?run=<RUN_ID>`, a top-level shell variable in `seed.sh` that every function reads (3); poster `qr/<RUN_ID>.png`, rendered from it by task 12 | `09` |
| `E2E_TAG_NEW` | unused value `e2e-new-<RUN_ID>` | `04`, `05` |

Every flow starts with `runFlow: subflows/sign-in.yaml` (`launchApp` with `clearState: true` and `arguments: { base_url: ${BASE_URL}, force_no_index: ${FORCE_NO_INDEX} }`, types `${E2E_EMAIL}` / `${E2E_PASSWORD}`, taps `signin.submit`, taps `inventories.row.${E2E_INVENTORY_ID}` (user a belongs to two inventories, so the login leaves `Session.mustPickInventory` up and the Main graph opens on Inventories), asserts `scan.root` and `scan.state` = `Idle`), except `01` and `02`, which launch with `clearState: true` themselves. `appId: com.taldro.app.debug`; selectors `id:` only; screenshots on every assertion failure; injection mid-flow by `openLink: taldro-debug://scan?tag=…&source=…&delay_ms=…`.
