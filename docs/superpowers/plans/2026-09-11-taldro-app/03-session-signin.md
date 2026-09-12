# Task 3: Token storage, session, SignIn, navigation host, seeding, first flow

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/StoredSession.kt`, `auth/TokenStore.kt`, `auth/ActiveInventory.kt`, `auth/SessionParts.kt`, `auth/SessionCommand.kt`, `auth/Session.kt` (also `RestoreResult` and `InventoryGone`), `auth/SignOutReason.kt`, `auth/SessionNotice.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/platform/Clock.kt`, `platform/DeviceModel.kt`; `scan/ScannedTag.kt`, `scan/ScanSource.kt` (pulled forward from task 5 because `SessionCommand` and `PipelinePart` need them; task 5 **modifies** the two files instead of creating them — see "Plan defects found" 2)
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`, `vm/SignInViewModel.kt`, `ui/nav/Routes.kt`, `ui/nav/Navigator.kt`, `ui/nav/TaldroNavHost.kt`, `ui/screens/SignInScreen.kt`
- Create: `app/shared/src/androidMain/kotlin/com/taldro/app/auth/TokenStore.android.kt`, `androidMain/.../platform/DeviceModel.android.kt`
- Create: `app/shared/src/iosMain/kotlin/com/taldro/app/auth/TokenStore.ios.kt`, `iosMain/.../platform/DeviceModel.ios.kt` (not-implemented actuals: an `expect` with no `actual` does not compile for the Apple targets, and the CI `app` job compiles them)
- Create: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeClock.kt`, `fake/FakeTokenStore.kt`, `fake/TestGraph.kt`
- Modify: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt` (task 2's; the engine's dispatcher, and the `clock` constructor parameter the README assigns to this task), `commonTest/.../fake/FakeTaldroServerTest.kt` (task 2's; two cases for that dispatcher)
- Create: `app/e2e/seed.sh`, `app/e2e/flows/02-register-invite.yaml`
- Modify: `app/shared/build.gradle.kts` (navigation, lifecycle, DataStore dependencies), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (SignIn tags), `ui/TaldroApp.kt` (boot, graph switch), `di/AppGraph.kt` (task 3 wiring), `app/androidApp/src/main/kotlin/com/taldro/app/android/TaldroApplication.kt` (token store, clock, `base_url`), `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeTest.kt` (a cleared launch now opens SignIn), `app/e2e/run.sh` (step 2's `leaveApksInstalledAfterRun` property, steps 3–5 and 7)
- Test: `app/shared/src/androidUnitTest/kotlin/com/taldro/app/auth/TokenStoreTest.kt` (Robolectric), `app/shared/src/commonTest/kotlin/com/taldro/app/auth/SessionTest.kt`, `commonTest/.../vm/SignInViewModelTest.kt`

**Interfaces:**
- Consumes (task 1): `Tags` (`SCAN_ROOT`, `SCAN_STATE`, `all`), `TaldroTheme`, `ScanScreen(debug)`, `PlatformContext.context`, `TaldroApplication.graph(extras)`, `Extras`, `LaunchExtras.read`, `MainActivity`, `app/e2e/lib.sh` (`log`, `die`, `ensure_sdk`, `ANDROID_SERIAL`), `app/e2e/run.sh` (steps 1, 2, 6, `--flows`, `--skip-build`, `.env.e2e` sourcing, `RUN_ID`, `OUT_DIR`), the catalog aliases `libs.navigation.compose`, `libs.lifecycle.viewmodel.compose`, `libs.lifecycle.runtime.compose`, `libs.datastore.preferences.core`, `libs.datastore.preferences`, `libs.androidx.test.core.ktx`, `libs.kotlinx.coroutines.test`.
- Consumes (task 2): `TaldroClient(baseUrl: StateFlow<String>, token: () -> String?, engine, debug)` with `call {}`, **`call(auth = false) {}`** (`suspend fun <T : Any> call(auth: Boolean = true, block: suspend GeneratedApis.() -> HttpResponse<T>): ApiResult<T>`) — the anonymous form for the three unauthenticated endpoints of API section 7 (`POST /auth/login`, `POST /auth/register`, `GET /invites/{code}`), which is the only way past the no-token short-circuit of spec 6.1/11.4 (`call {}` with `token() == null` returns `Err(Unauthorized)` with no request); `04-inventories.md` records the same spelling, and step 1 verifies it in `net/TaldroClient.kt` before anything is written — and `onUnauthorized`; a transport failure on a GET is retried once (`HttpRequestRetry`, `maxRetries = 1`, never on a status), so a test that wants a GET to fail on the network injects the fault twice; `GeneratedApis` with the properties named after the generated classes — the API's utoipa tags are `auth`, `account`, `inventories`, `members`, `invites`, `items`, `trash`, `lookup`, so the classes are `AuthApi`, `AccountApi`, `InventoriesApi`, `InvitesApi`, … and the properties `auth`, `account`, `inventories`, `invites`, … (the README writes `me: MeApi`; the generated name wins, Global Constraints); operations `AuthApi.register(RegisterRequest)`, `AuthApi.login(LoginRequest)`, `AuthApi.logout()`, `AccountApi.me()`, `InventoriesApi.listInventories()`, `InvitesApi.previewInvite(code)` (operationIds are the API's handler names); generated models `UserDto`, `AuthResponse`, `RegisterResponse`, `LoginRequest`, `RegisterRequest`, `InventorySummary`, `Role`, `InvitePreview` (the API's struct names, pinned in the README's Global Constraints); `ApiResult.Ok/Err`, `TaldroError` (+ `code`, `Validation.fields`, `NotFound.resource`), `ErrorParser.RESOURCE_INVENTORY`, `BaseUrl(initial)` with `value: StateFlow<String>`, `set(origin): Result<Unit>`, `DEFAULT`; `httpEngine()`; `AppGraph(engine, scope, debug, forceNoIndex)` with `baseUrl` and `client`; `FakeTaldroServer` v1 (`engine`, `requests: List<Recorded>` whose `path` drops `/api/v1` and keeps its leading slash — `/me`, `/auth/login`, `/invites/abc` — `respond`, `fail`, `failNetwork(method, pathPrefix, times = 1)`, `gate(method, pathPrefix, exact = false): Gate` with `arrived` and `release`, `clearRequests`), shipped with no constructor parameter and with `engine` built as `MockEngine { request -> reply(this, request) }`, Ktor's default engine config, whose handler runs on Ktor's IO dispatcher; `FakeTaldroServerTest` (four cases) with its `OK` body and its private helpers `client(server)` and `TaldroClient.fetch(path)`.
- Produces (`commonMain`, verbatim from the README's auth block unless noted):
  - `data class StoredSession(baseUrl, token, userId, activeInventoryId: String?)`; `interface TokenStore { read(); write(session); clear() }`; `expect fun tokenStore(): TokenStore`.
  - `class ActiveInventory { current: StateFlow<InventorySummary?>; id; gone: SharedFlow<String>; reportGone(id); internal set(summary) }`.
  - `SessionParts.kt` holding the one-method seams whose names `04-inventories.md` fixes: `interface PipelinePart { suspend fun reset(); fun submit(tag: ScannedTag) }`, `fun interface ClearablePart { suspend fun clear() }`, `interface IndexPart : ClearablePart { suspend fun rebuild() }`, `fun interface ListCachePart { fun clear() }`, `fun interface ImageCachePart { fun clearAll() }`, `fun interface ScannerPart { suspend fun disarm() }` — the seams `Session` needs from parts tasks 4–7 build, so `SessionParts` compiles now (see "Plan defects found" 1); `class SessionParts(pipeline: PipelinePart? = null, tape: ClearablePart? = null, itemCache: ClearablePart? = null, listCache: ListCachePart? = null, index: IndexPart? = null, images: ImageCachePart? = null, scanner: ScannerPart? = null)`. Task 4 widens `ListCachePart` with `put` and makes `ListCache` implement it, leaving the constructor, the other five seams and the parameter order alone; tasks 5–7 make `ScanPipeline`, `Tape`, `ItemCache`, `TagIndex`, the Coil `ImageLoader` holder and `TagScanner` implement the matching seam.
  - `sealed interface SessionCommand { data class SwitchInventory(inventoryId: String, resubmit: ScannedTag?) }`; `enum class SignOutReason { Expired, UserRequested }`; `sealed interface SessionNotice { SignedOut(reason), AccessLost(inventoryName), Offline }`; `sealed interface RestoreResult { NoSession, Restored(session, activeSelected), Offline(session) }`; `class InventoryGone(inventoryId) : Exception()`.
  - `class Session(store, client, activeInventory, parts, commands: ReceiveChannel<SessionCommand>, scope)` — the final constructor — with `current`, `user: StateFlow<UserDto?>`, `inventories`, `active`, `notice`, `indexRebuild: Job?`, `suspend fun restore(): RestoreResult`, `suspend fun signIn(baseUrl, token, user: UserDto)`, `suspend fun refreshInventories()`, `suspend fun selectInventory(summary: InventorySummary)` (needed by SignIn's register path, see "Plan defects found" 3), `suspend fun signOut(reason)`, `fun clearNotice()`. `selectInventory(id)`, `onInventoryGone` and the command handler are task 4's.
  - `fun interface AppClock { fun now(): Instant }` (`kotlin.time.Instant`), `object SystemClock : AppClock`; `expect fun deviceModel(): String` (`platform/DeviceModel.kt`, not task 5's `SystemSettings.kt`; see "Plan defects found" 5); `enum class ScanSource { NFC, QR, MANUAL }`; `data class ScannedTag(value, source, at: Instant)`.
  - `class AccountRepository(client) { login(email, password, tokenName): ApiResult<AuthResponse>; register(email, password, displayName, inviteCode: String?, tokenName): ApiResult<RegisterResponse>; logout(): ApiResult<Unit>; me(): ApiResult<UserDto>; previewInvite(code): ApiResult<InvitePreview> }` (`previewInvite` added here because SignIn needs it and `InventoryRepository` is task 4's).
  - `class SignInViewModel(account, session, baseUrl: BaseUrl, tokenName) : ViewModel()` with `state: StateFlow<SignInUiState>`, `notice`, `setBaseUrl/setEmail/setPassword/setInviteCode/setDisplayName`, `toggleRegister()`, `submit()`, `register()`, `clearNotice()`; `data class SignInUiState(baseUrl, email, password, registering, inviteCode, displayName, invitePreview: InvitePreview?, inviteMessage, busy, error: TaldroError?, errorMessage, fieldErrors: Map<String, String>)`; `const val PREVIEW_DEBOUNCE_MS = 400L`.
  - `ui/nav/Routes.kt`: the eight `@Serializable` routes verbatim. `class Navigator(nav: NavHostController)` with `itemOnTop`, `openItemFromScan`, `pushItem`, `openAncestor`, `openBrowse`, `popBrowseTo`, `openPhoto`, `openInventories`, `openSettings`, `openMembers`, `popToScan`, `back()`, `var onSameItem`; `val LocalNavigator: ProvidableCompositionLocal<Navigator>`. `@Composable fun SignInNavHost(graph)`, `@Composable fun MainNavHost(graph)` (start `ScanRoute`; later tasks add destinations). `@Composable fun SignInScreen(viewModel, modifier)`.
  - `AppGraph(engine, tokenStore, clock, scope, debug, forceNoIndex, launchBaseUrl: String? = null)`, carrying the README's `@Suppress("LongParameterList")` from this task on (seven parameters reach detekt's `constructorThreshold`), with `sessionCommands`, `activeInventory`, `baseUrl`, `client`, `account`, `session`, `navigatorFactory`, `clock`, `fun signInViewModel()`, `suspend fun boot(): RestoreResult` (applies the launch extra or the stored base URL, wipes on a mismatch, then `session.restore()`; runs once per process) and `var bootResult: RestoreResult?` with a private setter (what `boot()` returned, answered again by every later call; task 4's Inventories navigation reads the `Session.mustPickInventory` its `restore()` sets).
  - `Tags.SIGNIN_ROOT … SIGNIN_PROGRESS` (13 constants) appended to `Tags.all`.
  - `commonTest/fake`: `FakeClock`, `FakeTokenStore`, `TestGraph(server, clock, tokenStore, scheduler, forceNoIndex = true, launchBaseUrl)` with `dispatcher`, `scope`, `graph`, `session`, `active`, `account`, `close()` (task 5 inserts `scanner` and `haptics`) — `forceNoIndex` defaults to `true`, so once task 6 wires in the tag index, the rebuild every inventory selection launches sends no request in a test that is not about the index, and the index's own tests pass `forceNoIndex = false`; `FakeTaldroServer(val clock: FakeClock = FakeClock())` — the parameter task 2 left to this task, which nothing reads until task 6 stamps its timestamps with it — with its `engine` on `Dispatchers.Unconfined`, so `advanceUntilIdle()` returns with the fake's answer in hand while a `Gate` still holds its request until `release` completes. This task's tests and every later task's rely on that; task 6's replacement fake keeps the config, and two new `FakeTaldroServerTest` cases pin both halves.
  - `androidMain`: `AndroidTokenStore(dataStore: DataStore<Preferences>, cipher: TokenCipher)`, `interface TokenCipher`, `class AesGcmTokenCipher(key: () -> SecretKey)`, `internal fun keystoreKey(): SecretKey` (alias `taldro_token`), the process-wide `Context.sessionDataStore` (`taldro_session.preferences_pb`).
  - `iosMain`: `actual fun tokenStore()` and `actual fun deviceModel()`, both throwing `NotImplementedError` until the port (spec 7.5), the way task 2's `httpEngine()` does.
  - `app/e2e/seed.sh pass1 | pass2 | teardown` writing `out/<RUN_ID>/env.pass1` / `env.pass2` with every variable of the README's "Maestro and runner variables" table, every API call of it waiting out a 503 `unavailable` for as long as its `Retry-After` says, five attempts at most; `run.sh` step 2 passing `-Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true` (without it AGP uninstalls the app the flows launch), and steps 3–5 and 7 with `run_maestro` and `select_flows`; `flows/02-register-invite.yaml`.

- [ ] **Step 1: Worktree, SDK location, and confirm the names task 2 generated**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-03-session-signin -b app-03-session-signin origin/main
cd .claude/worktrees/app-03-session-signin
```

`ANDROID_HOME` is exported by no shell profile on this machine and `app/local.properties` is gitignored, so a fresh worktree points AGP at no SDK and **every** Gradle command below (steps 2, 4, 7, 9, 11, 14) would die during configuration with *SDK location not found* — which would also make step 4's "fail for the expected reason" check a false negative. Write the SDK location into the new tree first (the file is machine-local and never committed; task 1 added `/app/local.properties` to `.gitignore`) and export the variable for the shell that runs `adb`, `aapt2` and `maestro`:

```bash
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > app/local.properties
export ANDROID_HOME="$HOME/Android/Sdk"
cat app/local.properties
git status --porcelain app/local.properties
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk` and `git status` printing nothing. `mise run app:test|app:lint|app:build` carry `ANDROID_HOME` from `.mise.toml` `[env]` (task 1) on their own; the bare `./gradlew` lines below rely on this file. See "Plan defects found" 7.

This task compiles against the committed client. Confirm the class, operation and model names it uses (the API's tags and handler names on `main` fix them), and the spelling of the anonymous call form:

```bash
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
grep -rhoE 'class (AuthApi|AccountApi|InventoriesApi|InvitesApi)\b' "$GEN" | sort -u
grep -rhoE 'suspend fun (register|login|logout|me|listInventories|previewInvite)\(' "$GEN" | sort -u
grep -rhoE 'data class (UserDto|AuthResponse|RegisterResponse|LoginRequest|RegisterRequest|InventorySummary|InvitePreview)\b' "$GEN" | sort -u
grep -rhoE 'enum class Role\b' "$GEN" | sort -u
grep -nE 'val (auth|account|inventories|invites): ' app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt
grep -nE -A2 'suspend fun <T : Any> call\(' app/shared/src/commonMain/kotlin/com/taldro/app/net/TaldroClient.kt
grep -n 'class FakeTaldroServer\|val engine' app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt
ls app/shared/src/commonMain/kotlin/com/taldro/app/platform/Clock.kt app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeClock.kt 2>&1
```

Expected: the four `*Api` classes, the six operations, the seven models and `enum class Role`, each once; the four `GeneratedApis` properties `auth`, `account`, `inventories`, `invites`; the `call` signature carrying the anonymous flag over three lines, `suspend fun <T : Any> call(`, `auth: Boolean = true,`, `block: suspend GeneratedApis.() -> HttpResponse<T>,`; `class FakeTaldroServer {` with no constructor parameter and `val engine: HttpClientEngine = MockEngine { request -> reply(this, request) }`; and `No such file or directory` for both clock files (the README assigns them to this task).

Four things the output settles, here and nowhere else:

- **The anonymous form.** `POST /auth/login`, `POST /auth/register` and `GET /invites/{code}` are `Auth: none` (API section 7) and run before any token exists, while `call {}` short-circuits to `Err(Unauthorized)` with no request when `token()` is null (spec 6.1, 11.4). Task 2 ships the anonymous form as `call(auth = false) { … }`: it runs the operation on a second Ktor client over the same engine whose token is always null, so no `Authorization` header goes out and a stale token cannot trip the 401 hook in the middle of signing in. Every `client.call(auth = false) { … }` in steps 7 and 9 uses that spelling. If the grep prints anything else, `TaldroClient` changed after this brief was written: stop and report it rather than adapting the calls.
- **The clock files.** Task 2 shipped `FakeTaldroServer()` with no clock, because its canned bodies need no timestamps, and created neither clock file; the README gives both files and the constructor parameter to this task. Steps 3 and 5 create `FakeClock.kt` and `Clock.kt` as written, and step 3 adds `clock` to `FakeTaldroServer`, which `TestGraph` reads.
- **The engine's dispatcher.** `MockEngine { … }` takes Ktor's default engine config, which runs the handler on Ktor's IO dispatcher: a request launched on the test dispatcher is answered on another thread, and `advanceUntilIdle()` returns before the answer arrives. Step 3 moves the handler to `Dispatchers.Unconfined` before it writes anything else, so the pump carries a request to the fake and back; the tests of this task and of every later one rely on it. If the `val engine` line reads differently, the fake changed after this brief was written: stop and report it.
- **`Role`'s entries.** `enumPropertyNaming=UPPERCASE` (spec 6.1) makes them `Role.VIEWER/EDITOR/OWNER`; `grep -A8 'enum class Role' "$GEN"/models/Role.kt` confirms it. If the generator emitted another casing, `SessionTest.summary()` and nothing else changes.

- [ ] **Step 2: Dependencies**

In `app/shared/build.gradle.kts`, inside `commonMain.dependencies { … }` add after the task-2 ktor lines:

```kotlin
            implementation(libs.navigation.compose)
            implementation(libs.lifecycle.viewmodel.compose)
            implementation(libs.lifecycle.runtime.compose)
            implementation(libs.datastore.preferences.core)
```

Inside `androidMain.dependencies { … }` (task 2 created the block for `ktor-client-okhttp`) add:

```kotlin
            implementation(libs.datastore.preferences)
```

Inside `androidUnitTest.dependencies { … }` add:

```kotlin
            implementation(libs.androidx.test.core.ktx)
            implementation(libs.kotlinx.coroutines.test)
```

The opt-in `kotlin.time.Instant` needs on Kotlin 2.2 is already there: task 2 put `compilerOptions { optIn.add("kotlin.time.ExperimentalTime") }` at the top of `kotlin { … }` for the generated client, and it covers every source set this task adds to. Do not add a second one.

Run from `app/` (the first-level entries only, so transitive repeats and `datastore-preferences-core` stay out):

```bash
./gradlew --no-daemon -q :shared:dependencies --configuration debugRuntimeClasspath |
  grep -E '^[+\\]--- .*(navigation-compose|lifecycle-(viewmodel|runtime)-compose|datastore-preferences):'
```

Expected: four lines, `androidx.datastore:datastore-preferences:1.1.7`, `org.jetbrains.androidx.navigation:navigation-compose:2.9.0`, `org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.9.2 -> 2.9.4 (*)` and `org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.9.2 -> 2.9.4 (*)`. The two `-> 2.9.4` are Gradle taking the lifecycle version navigation-compose 2.9.0 depends on over the catalog's 2.9.2; that is expected, and the catalog stays as it is.

- [ ] **Step 3: The fake answers inside the pump; failing tests for the auth layer (fakes, TokenStoreTest, SessionTest)**

The fake's dispatcher first, while `commonTest` still compiles: everything after it in this step names types that arrive in step 5. Append two cases to task 2's `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServerTest.kt`, before the class's closing brace. They use the file's own `OK`, `client(server)` and `fetch(path)`; add the imports `kotlinx.coroutines.launch`, `kotlinx.coroutines.test.advanceUntilIdle`, `kotlin.test.assertNull` and `kotlin.test.assertTrue` to the ones there:

```kotlin
    @Test
    fun advance_until_idle_returns_with_the_answer_in_hand() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, OK)
            val subject = client(server)
            var answer: ApiResult<JsonObject>? = null
            launch { answer = subject.fetch("me") }

            advanceUntilIdle()

            // The engine runs on Dispatchers.Unconfined, so the round trip happens inside the pump: every later
            // task asserts on a fake's answer straight after advanceUntilIdle() because of this.
            assertIs<ApiResult.Ok<*>>(answer)
        }

    @Test
    fun a_gate_still_holds_its_request_across_advance_until_idle() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, OK)
            val subject = client(server)
            val gate = server.gate("GET", "/me")
            var answer: ApiResult<JsonObject>? = null
            launch { answer = subject.fetch("me") }

            advanceUntilIdle()
            assertTrue(gate.arrived.isCompleted, "the request reached the handler inside the pump")
            assertNull(answer, "the handler holds it until release completes")

            gate.release.complete(Unit)
            advanceUntilIdle()
            assertIs<ApiResult.Ok<*>>(answer)
        }
```

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.fake.FakeTaldroServerTest'
```

Expected: `BUILD FAILED` with `6 tests completed, 1 failed` or `2 failed`. `advance_until_idle_returns_with_the_answer_in_hand` is the reliable failure — `Expected value to be of type <com.taldro.app.net.ApiResult$Ok<*> (Kotlin reflection is not available)>, actual <null>.` — because the round trip resumes its caller on the test scheduler after the pump has already returned. `a_gate_still_holds_its_request_across_advance_until_idle` fails on `the request reached the handler inside the pump` when the IO thread has not got that far yet, and passes when it happened to: on Ktor's IO dispatcher the timing is not decided by the pump either way, so one failure here is enough to go on. (The messages are in `shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.fake.FakeTaldroServerTest.xml`.) Task 2's engine answers on Ktor's IO dispatcher, so the pump returns while the request is still on its way.

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`, replace the line `val engine: HttpClientEngine = MockEngine { request -> reply(this, request) }` with the block below and add the imports `io.ktor.client.engine.mock.MockEngineConfig` and `kotlinx.coroutines.Dispatchers`:

```kotlin
    /**
     * The handler runs on [Dispatchers.Unconfined]: a request made from the test dispatcher is answered on the test
     * thread before its caller resumes, so `advanceUntilIdle()` returns with the answer in hand, while a [Gate]
     * still holds its request until the test completes [Gate.release]. Ktor's default is its IO dispatcher, on which
     * the pump returns first.
     */
    val engine: HttpClientEngine =
        MockEngine(
            MockEngineConfig().apply {
                dispatcher = Dispatchers.Unconfined
                addHandler { request -> reply(this, request) }
            },
        )
```

Run the same command. Expected: `BUILD SUCCESSFUL`, 6 tests, 0 failures. Then the whole shared suite, which must not notice the change:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL`, 42 tests (the 40 tasks 1 and 2 left, and these two), 0 failures.

What the two cases pin is the rule this task's tests and every later task's rely on: **`advanceUntilIdle()` is a barrier for the fake.** A call launched on the test dispatcher goes through the handler on the test thread and resumes its caller on the test scheduler, all inside the pump, so the assertions after it see the answer and whatever the answer queued; a `Gate` still holds its request until the test completes `release`, so a concurrency test can look at a request in flight. The pump has one other effect, which later tasks with timers must remember: `advanceUntilIdle()` also runs every armed timer to its end, so a test that must observe a state before a timer fires pumps with `runCurrent()` instead. This task's only timer is the 400 ms invite-preview debounce, which its tests want fired. Task 6 replaces `FakeTaldroServer.kt` whole and keeps this config; these two cases, in a file task 6 does not edit, fail if it does not. Commit the two files on their own (the `pre-commit` hook's `ktlint` passes both as written):

```bash
git add app/shared/src/commonTest/kotlin/com/taldro/app/fake
git commit -m "test(app): run the fake API's handler on Dispatchers.Unconfined"
```

Then the fakes this task adds. Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeClock.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.platform.AppClock
import kotlin.time.Duration
import kotlin.time.Instant

/** A clock the test moves by hand (README test harness, task 3). */
class FakeClock(start: Instant = Instant.parse("2026-09-11T00:00:00Z")) : AppClock {
    private var current: Instant = start

    override fun now(): Instant = current

    fun advance(by: Duration) {
        current += by
    }

    fun set(to: Instant) {
        current = to
    }
}
```

Give task 2's `FakeTaldroServer` the clock. In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt`, replace the class header `class FakeTaldroServer {` with the one below and change nothing else in the file: the canned-body handler needs no timestamps, so nothing reads `clock` until task 6's model stamps them, and `TestGraph` below takes its default from it.

```kotlin
class FakeTaldroServer(
    val clock: FakeClock = FakeClock(),
) {
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTokenStore.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.auth.StoredSession
import com.taldro.app.auth.TokenStore

/**
 * In-memory TokenStore recording every write() and clear() (as null) in order;
 * `failReads` simulates a lost Keystore key (spec 6.2).
 */
class FakeTokenStore(initial: StoredSession? = null) : TokenStore {
    var stored: StoredSession? = initial
    private val log = mutableListOf<StoredSession?>()
    val writes: List<StoredSession?> get() = log
    var failReads: Boolean = false

    override suspend fun read(): StoredSession? = if (failReads) null else stored

    override suspend fun write(session: StoredSession) {
        stored = session
        log += session
    }

    override suspend fun clear() {
        stored = null
        log += null
    }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`:

```kotlin
package com.taldro.app.fake

import com.taldro.app.di.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestDispatcher

/**
 * The real AppGraph over the fakes, built with plain constructors in the order of spec section 8 — the proof that
 * no constructor cycle exists. Task 5 inserts `scanner` and `haptics`; task 6 the image loader factory.
 *
 * [forceNoIndex] defaults to true. From task 6 on, every inventory selection rebuilds the tag index with
 * `GET /inventories/{id}/items`, which a test that is not about the index neither cans nor wants, and task 6's
 * model answers a bearer it does not know with 401, which signs the session out. The index's tests pass false.
 */
class TestGraph(
    val server: FakeTaldroServer = FakeTaldroServer(),
    val clock: FakeClock = server.clock,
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
            clock = clock,
            scope = scope,
            debug = true,
            forceNoIndex = forceNoIndex,
            launchBaseUrl = launchBaseUrl,
        )

    val session get() = graph.session
    val active get() = graph.activeInventory
    val account get() = graph.account

    fun close() = scope.cancel()
}
```

Create `app/shared/src/androidUnitTest/kotlin/com/taldro/app/auth/TokenStoreTest.kt` (Robolectric per spec 12.2; the Keystore itself has no Robolectric provider, so the AES-GCM envelope is tested over a JCE key and the Keystore key function runs only on the device, where `SmokeTest` exercises it through `boot()`):

```kotlin
package com.taldro.app.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TokenStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun aesKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun dataStore(): DataStore<Preferences> =
        PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "taldro_session.preferences_pb") }

    private val session =
        StoredSession(
            baseUrl = "https://staging.api.taldro.com",
            token = "tal_0123456789abcdefghijklmnopqrstuvwxyzABCDEFG",
            userId = "0191e6c0-0000-7000-8000-000000000001",
            activeInventoryId = "0191e6c0-0000-7000-8000-000000000002",
        )

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun roundTripKeepsEveryField() =
        runBlocking {
            val store = AndroidTokenStore(dataStore(), AesGcmTokenCipher(::aesKey.let { val k = it(); { k } }))
            store.write(session)
            assertEquals(session, store.read())
            store.write(session.copy(activeInventoryId = null))
            assertEquals(session.copy(activeInventoryId = null), store.read())
        }

    @Test
    fun theTokenIsNotStoredInTheClearAndEveryWriteUsesAFreshIv() =
        runBlocking {
            val ds = dataStore()
            val key = aesKey()
            val store = AndroidTokenStore(ds, AesGcmTokenCipher { key })
            store.write(session)
            val first = ds.data.first()[stringPreferencesKey("token")]!!
            store.write(session)
            val second = ds.data.first()[stringPreferencesKey("token")]!!
            assertNotEquals(session.token, first)
            assertNotEquals(first, second)
            assertEquals(session.baseUrl, ds.data.first()[stringPreferencesKey("base_url")])
            assertEquals(session.userId, ds.data.first()[stringPreferencesKey("user_id")])
        }

    @Test
    fun clearLeavesNoSession() =
        runBlocking {
            val key = aesKey()
            val store = AndroidTokenStore(dataStore(), AesGcmTokenCipher { key })
            store.write(session)
            store.clear()
            assertNull(store.read())
        }

    @Test
    fun aDecryptFailureReadsAsNoSessionAndClearsTheRecord() =
        runBlocking {
            val ds = dataStore()
            val original = aesKey()
            AndroidTokenStore(ds, AesGcmTokenCipher { original }).write(session)
            // The key was lost (device restore): a different key cannot open the blob.
            val restored = AndroidTokenStore(ds, AesGcmTokenCipher { aesKey() })
            assertNull(restored.read())
            assertNull(AndroidTokenStore(ds, AesGcmTokenCipher { original }).read())
        }

    @Test
    fun aRecordWithoutATokenReadsAsNoSession() =
        runBlocking {
            val ds = dataStore()
            ds.edit { it[stringPreferencesKey("base_url")] = session.baseUrl }
            assertNull(AndroidTokenStore(ds, AesGcmTokenCipher { aesKey() }).read())
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/auth/SessionTest.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.Role
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.FakeTokenStore
import com.taldro.app.fake.TestGraph
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroClient
import com.taldro.app.scan.ScannedTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

class SessionTest {
    private val base = "https://staging.api.taldro.com"
    private val t = "2026-09-11T00:00:00Z"
    private val stored = StoredSession(base, "tal_stored", "u1", activeInventoryId = "inv-b")

    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun userJson(id: String = "u1") =
        json("""{"id":"$id","email":"a@example.com","display_name":"A","created_at":"$t"}""")

    private fun inventoriesJson(vararg inv: Pair<String, String>) =
        json(
            inv.joinToString(prefix = "[", postfix = "]") { (id, name) ->
                """{"id":"$id","name":"$name","role":"editor","item_count":0,"created_at":"$t","updated_at":"$t"}"""
            },
        )

    private fun summary(id: String, name: String) =
        InventorySummary(
            id = id,
            name = name,
            role = Role.EDITOR,
            itemCount = 0,
            createdAt = Instant.parse(t),
            updatedAt = Instant.parse(t),
        )

    private val user = UserDto(id = "u1", email = "a@example.com", displayName = "A", createdAt = Instant.parse(t))

    /** The recorded order of every part call and store call, for the wiping-order assertions. */
    private class Recorder {
        val calls = mutableListOf<String>()
    }

    private class RecPipeline(val r: Recorder) : PipelinePart {
        override suspend fun reset() {
            r.calls += "pipeline.reset"
        }

        override fun submit(tag: ScannedTag) {
            r.calls += "pipeline.submit"
        }
    }

    private class RecClearable(val name: String, val r: Recorder) : ClearablePart {
        override suspend fun clear() {
            r.calls += "$name.clear"
        }
    }

    private class RecIndex(val r: Recorder) : IndexPart {
        override suspend fun clear() {
            r.calls += "index.clear"
        }

        override suspend fun rebuild() {
            r.calls += "index.rebuild"
        }
    }

    private class RecLists(val r: Recorder) : ListCachePart {
        override fun clear() {
            r.calls += "listCache.clear"
        }
    }

    private class RecImages(val r: Recorder) : ImageCachePart {
        override fun clearAll() {
            r.calls += "images.clearAll"
        }
    }

    private class RecScanner(val r: Recorder) : ScannerPart {
        override suspend fun disarm() {
            r.calls += "scanner.disarm"
        }
    }

    private class RecStore(val inner: FakeTokenStore, val r: Recorder) : TokenStore {
        override suspend fun read() = inner.read()

        override suspend fun write(session: StoredSession) {
            r.calls += "store.write"
            inner.write(session)
        }

        override suspend fun clear() {
            r.calls += "store.clear"
            inner.clear()
        }
    }

    private fun recordingParts(r: Recorder) =
        SessionParts(
            pipeline = RecPipeline(r),
            tape = RecClearable("tape", r),
            itemCache = RecClearable("itemCache", r),
            listCache = RecLists(r),
            index = RecIndex(r),
            images = RecImages(r),
            scanner = RecScanner(r),
        )

    /** A Session over a client with the 401 hook wired the way AppGraph wires it. */
    private fun TestScope.sessionOver(
        server: FakeTaldroServer,
        store: TokenStore,
        parts: SessionParts = SessionParts(),
    ): Session {
        var token: () -> String? = { null }
        val client = TaldroClient(BaseUrl(base).value, token = { token() }, engine = server.engine, debug = true)
        val session =
            Session(
                store = store,
                client = client,
                activeInventory = ActiveInventory(),
                parts = parts,
                commands = Channel<SessionCommand>(Channel.UNLIMITED),
                scope = backgroundScope,
            )
        token = { session.current.value?.token }
        client.onUnauthorized = { backgroundScope.launch { session.signOut(SignOutReason.Expired) } }
        return session
    }

    private fun FakeTaldroServer.calls() = requests.map { "${it.method} ${it.path}" }

    @Test
    fun restoreWithNothingStoredIsNoSession() =
        runTest {
            val server = FakeTaldroServer()
            val session = sessionOver(server, FakeTokenStore())
            assertEquals(RestoreResult.NoSession, session.restore())
            assertNull(session.current.value)
            assertEquals(emptyList(), server.calls())
        }

    @Test
    fun restoreValidatesTheTokenAndPicksTheRememberedInventory() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-b" to "B"))
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(RestoreResult.Restored(stored, activeSelected = true), result)
            assertEquals(listOf("GET /me", "GET /inventories"), server.calls())
            assertTrue(server.requests.all { it.bearer == "tal_stored" }, "every call carries the stored token")
            assertEquals("u1", session.user.value?.id)
            assertEquals("inv-b", session.active.value?.id)
            assertEquals(listOf("inv-a", "inv-b"), session.inventories.value.map { it.id })
            assertEquals(stored, store.stored)
            assertNull(session.notice.value)
        }

    @Test
    fun restoreFallsBackToTheOnlyInventoryAndPersistsIt() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val store = FakeTokenStore(stored.copy(activeInventoryId = "gone"))
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(
                RestoreResult.Restored(stored.copy(activeInventoryId = "inv-a"), activeSelected = true),
                result,
            )
            assertEquals("inv-a", session.active.value?.id)
            assertEquals("inv-a", store.stored?.activeInventoryId)
        }

    @Test
    fun restoreWithSeveralInventoriesAndNoUsableMemorySelectsNothing() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-c" to "C"))
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(RestoreResult.Restored(stored.copy(activeInventoryId = null), activeSelected = false), result)
            assertNull(session.active.value)
            assertNull(store.stored?.activeInventoryId)
        }

    @Test
    fun restoreOn401WipesTheSessionOnce() =
        runTest {
            val server = FakeTaldroServer()
            server.fail("GET", "/me", 401, "unauthorized")
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()
            advanceUntilIdle() // the client's 401 hook launched signOut(Expired); it must find nothing to do

            assertEquals(RestoreResult.NoSession, result)
            assertNull(session.current.value)
            assertNull(store.stored)
            assertEquals(listOf<StoredSession?>(null), store.writes)
            assertEquals(SessionNotice.SignedOut(SignOutReason.Expired), session.notice.value)
            assertEquals(listOf("GET /me"), server.calls())
        }

    @Test
    fun restoreOfflineKeepsTheSession() =
        runTest {
            val server = FakeTaldroServer()
            // Twice: TaldroClient retries a GET once after a transport failure, so one fault is absorbed.
            server.failNetwork("GET", "/me", times = 2)
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            val result = session.restore()

            assertEquals(RestoreResult.Offline(stored), result)
            assertEquals(stored, session.current.value)
            assertEquals(SessionNotice.Offline, session.notice.value)
            assertEquals(emptyList(), store.writes)
            assertEquals(listOf("GET /me", "GET /me"), server.calls())
        }

    @Test
    fun signInStoresTheSessionAndSelectInventoryPersistsTheChoiceWithoutANetworkCall() =
        runTest {
            val server = FakeTaldroServer()
            val store = FakeTokenStore()
            val session = sessionOver(server, store)

            session.signIn(base, "tal_new", user)
            assertEquals(StoredSession(base, "tal_new", "u1", null), session.current.value)
            assertEquals(user, session.user.value)
            assertEquals(StoredSession(base, "tal_new", "u1", null), store.stored)

            session.selectInventory(summary("inv-j", "Joined"))
            assertEquals("inv-j", session.active.value?.id)
            assertEquals(listOf("inv-j"), session.inventories.value.map { it.id })
            assertEquals("inv-j", store.stored?.activeInventoryId)

            session.selectInventory(summary("inv-j", "Joined, renamed"))
            assertEquals(listOf("Joined, renamed"), session.inventories.value.map { it.name })
            assertEquals(emptyList(), server.calls())
        }

    @Test
    fun refreshInventoriesReplacesTheList() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val session = sessionOver(server, FakeTokenStore())
            session.signIn(base, "tal_new", user)

            session.refreshInventories()

            assertEquals(listOf("inv-a"), session.inventories.value.map { it.id })
            assertEquals(listOf("GET /inventories"), server.calls())
        }

    @Test
    fun userSignOutLogsOutBestEffortThenWipesInTheOrderOf114() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("POST", "/auth/logout", 204, null)
            val r = Recorder()
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            // Let the rebuild selectInventory launched finish: it would otherwise run while logout is in flight.
            session.indexRebuild!!.join()
            r.calls.clear()

            session.signOut(SignOutReason.UserRequested)

            assertEquals(listOf("POST /auth/logout"), server.calls())
            assertEquals(
                listOf(
                    "pipeline.reset", "store.clear", "itemCache.clear", "listCache.clear",
                    "index.clear", "tape.clear", "images.clearAll", "scanner.disarm",
                ),
                r.calls,
            )
            assertNull(session.current.value)
            assertNull(session.user.value)
            assertNull(session.active.value)
            assertEquals(emptyList(), session.inventories.value)
            assertNull(session.indexRebuild)
            assertEquals(SessionNotice.SignedOut(SignOutReason.UserRequested), session.notice.value)
        }

    @Test
    fun aFailedLogoutStillWipes() =
        runTest {
            val server = FakeTaldroServer()
            server.failNetwork("POST", "/auth/logout")
            val store = FakeTokenStore()
            val session = sessionOver(server, store)
            session.signIn(base, "tal_new", user)

            session.signOut(SignOutReason.UserRequested)

            assertNull(session.current.value)
            assertNull(store.stored)
        }

    @Test
    fun expiredSignOutSendsNoLogoutAndIsIdempotent() =
        runTest {
            val server = FakeTaldroServer()
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            r.calls.clear()

            session.signOut(SignOutReason.Expired)
            session.signOut(SignOutReason.Expired)

            assertEquals(emptyList(), server.calls())
            assertEquals(1, r.calls.count { it == "store.clear" })
            assertEquals(1, r.calls.count { it == "pipeline.reset" })
            assertEquals(listOf<StoredSession?>(StoredSession(base, "tal_new", "u1", null), null), store.writes)
        }

    @Test
    fun nullPartsAreSkipped() =
        runTest {
            val server = FakeTaldroServer()
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), SessionParts())
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            r.calls.clear()

            session.signOut(SignOutReason.Expired)

            assertEquals(listOf("store.clear"), r.calls)
            assertNull(session.indexRebuild)
        }

    @Test
    fun selectInventoryClearsTheIndexAndLaunchesTheRebuild() =
        runTest {
            val server = FakeTaldroServer()
            val r = Recorder()
            val session = sessionOver(server, RecStore(FakeTokenStore(), r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            r.calls.clear()

            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()

            assertEquals(
                listOf(
                    "pipeline.reset", "tape.clear", "itemCache.clear", "listCache.clear",
                    "store.write", "index.clear", "index.rebuild",
                ),
                r.calls,
            )
        }

    @Test
    fun clearNoticeForgetsIt() =
        runTest {
            val server = FakeTaldroServer()
            server.fail("GET", "/me", 401, "unauthorized")
            val session = sessionOver(server, FakeTokenStore(stored))
            session.restore()
            advanceUntilIdle()
            assertIs<SessionNotice.SignedOut>(session.notice.value)
            session.clearNotice()
            assertNull(session.notice.value)
        }

    @Test
    fun a401FromAnyCallSignsOutThroughTheGraphHook() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.session.signIn(base, "tal_new", user)
            g.server.fail("GET", "/me", 401, "unauthorized")

            g.account.me()
            advanceUntilIdle()

            assertNull(g.session.current.value)
            assertNull(g.tokenStore.stored)
            assertEquals(SessionNotice.SignedOut(SignOutReason.Expired), g.session.notice.value)
            g.close()
        }

    @Test
    fun bootAppliesTheLaunchExtraAndWipesAMismatchedSession() =
        runTest {
            val g =
                TestGraph(
                    tokenStore = FakeTokenStore(stored),
                    scheduler = testScheduler,
                    launchBaseUrl = "http://10.0.2.2:8090",
                )
            assertEquals(RestoreResult.NoSession, g.graph.boot())
            assertEquals("http://10.0.2.2:8090", g.graph.baseUrl.value.value)
            assertNull(g.tokenStore.stored)
            assertEquals(emptyList(), g.server.calls())
            g.close()
        }

    @Test
    fun bootAppliesTheStoredBaseUrlWhenThereIsNoExtra() =
        runTest {
            val g = TestGraph(tokenStore = FakeTokenStore(stored), scheduler = testScheduler)
            g.server.respond("GET", "/me", 200, userJson())
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            val first = g.graph.boot()
            val second = g.graph.boot()
            assertEquals(RestoreResult.Restored(stored, activeSelected = true), first)
            assertEquals(first, second)
            assertEquals(base, g.graph.baseUrl.value.value)
            assertEquals(listOf("GET /me", "GET /inventories"), g.server.calls())
            g.close()
        }
}
```

- [ ] **Step 4: Run to verify failure**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.auth.*' 2>&1 |
  grep -oE "^BUILD FAILED|Task :shared:[A-Za-z]+ FAILED|Unresolved reference '[A-Za-z]+'|No parameter with name '[A-Za-z]+'" |
  sort -u
```

Expected: `BUILD FAILED`, `Task :shared:compileDebugUnitTestKotlinAndroid FAILED`, and one line per name this task has yet to write — among them `Unresolved reference 'StoredSession'`, `'TokenStore'`, `'SessionParts'`, `'PipelinePart'`, `'ClearablePart'`, `'IndexPart'`, `'Session'`, `'ScannedTag'`, `'AppClock'` (from `FakeClock.kt`: `platform/Clock.kt` arrives in step 5), `'AndroidTokenStore'` and `'AesGcmTokenCipher'` (`TokenStoreTest.kt` in `androidUnitTest` is in the same compilation), and `No parameter with name 'tokenStore'` (likewise `'clock'`, `'launchBaseUrl'`) for `AppGraph`'s new named arguments — nothing this task builds exists yet. The compiler's other lines (`'read' overrides nothing`, `Cannot infer type for type parameter 'T'`) follow from the same missing names. `FakeTaldroServer`'s new `clock` parameter compiles: `FakeClock` is in the same source set. Any other failure — above all *SDK location not found* — means step 1 was skipped; fix that before reading the list.

- [ ] **Step 5: The auth layer in `commonMain`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/Clock.kt`:

```kotlin
package com.taldro.app.platform

import kotlin.time.Clock
import kotlin.time.Instant

/** The only clock the app reads, so tests inject [com.taldro.app.fake.FakeClock] instead of the system clock. */
fun interface AppClock {
    fun now(): Instant
}

/** The real clock. kotlinx-datetime 0.7 aliases its `Instant`/`Clock` to `kotlin.time`, so this is the same type. */
object SystemClock : AppClock {
    override fun now(): Instant = Clock.System.now()
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/platform/DeviceModel.kt`:

```kotlin
package com.taldro.app.platform

/** The device name SignIn puts into the token name, `"<device model> (taldro)"` (spec 4.1). */
expect fun deviceModel(): String
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanSource.kt` and `scan/ScannedTag.kt`. Both are task 5's files, pulled forward because `SessionCommand.SwitchInventory` and `PipelinePart.submit` name `ScannedTag` (see "Plan defects found" 2); task 5 adds the companion and the scanners around them and must not recreate the files:

```kotlin
package com.taldro.app.scan

/** Where a scan came from (spec 5.2). */
enum class ScanSource { NFC, QR, MANUAL }
```

```kotlin
package com.taldro.app.scan

import kotlin.time.Instant

/** One scan (spec 5.2): NFC UIDs arrive as lower-case hex, QR payloads verbatim. */
data class ScannedTag(
    val value: String,
    val source: ScanSource,
    val at: Instant,
)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/auth/StoredSession.kt`:

```kotlin
package com.taldro.app.auth

/** The persisted session (spec 6.2). `activeInventoryId` is the remembered inventory, null when none is selected. */
data class StoredSession(
    val baseUrl: String,
    val token: String,
    val userId: String,
    val activeInventoryId: String?,
)
```

Create `auth/TokenStore.kt`:

```kotlin
package com.taldro.app.auth

/** Persistent storage for the session (spec 6.2). Android encrypts `token`; iOS gets a Keychain item later. */
interface TokenStore {
    suspend fun read(): StoredSession?

    suspend fun write(session: StoredSession)

    suspend fun clear()
}

expect fun tokenStore(): TokenStore
```

Create `auth/ActiveInventory.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Read side of "which inventory is active" (spec 6.2). Built first in AppGraph, written only by [Session], read by
 * TagIndex, ScanResolver, the repositories and the controllers, so none of them depends on Session.
 */
class ActiveInventory {
    private val _current = MutableStateFlow<InventorySummary?>(null)
    val current: StateFlow<InventorySummary?> = _current.asStateFlow()

    val id: String? get() = current.value?.id

    private val _gone =
        MutableSharedFlow<String>(replay = 0, extraBufferCapacity = 4, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** A 404 whose `details.resource` names the inventory is reported here by the repositories (6.8). */
    val gone: SharedFlow<String> = _gone.asSharedFlow()

    fun reportGone(inventoryId: String) {
        _gone.tryEmit(inventoryId)
    }

    /** Session only. */
    internal fun set(summary: InventorySummary?) {
        _current.value = summary
    }
}
```

Create `auth/SessionParts.kt`. The spec types these fields with `ScanPipeline`, `Tape`, `ItemCache`, `ListCache`, `TagIndex`, `ImageLoader` and `TagScanner`, none of which exists before task 4 ("Plan defects found" 1), so each is a one-method seam here; the names are the ones `04-inventories.md` and the README's `auth` block use, and only `ListCachePart` is widened later (task 4 adds `put`). Seven constructor parameters reach detekt's `constructorThreshold` of 7, and spec 6.2 fixes all seven, so the class carries the same `@Suppress("LongParameterList")` as `AppGraph` ("Plan defects found" 11):

```kotlin
package com.taldro.app.auth

import com.taldro.app.scan.ScannedTag

/** The scan pipeline (task 7). */
interface PipelinePart {
    suspend fun reset()

    fun submit(tag: ScannedTag)
}

/** Anything Session empties: the Tape (task 7) and the ItemCache (task 6). */
fun interface ClearablePart {
    suspend fun clear()
}

/** The tag index (task 6): cleared on every switch, then rebuilt off the session mutex. */
interface IndexPart : ClearablePart {
    suspend fun rebuild()
}

/** The list cache (task 4, which adds `put` and makes `ListCache` implement it); its clear() is not suspending. */
fun interface ListCachePart {
    fun clear()
}

/** Coil's memory and disk caches (task 6). */
fun interface ImageCachePart {
    fun clearAll()
}

/** The tag scanner (task 5). */
fun interface ScannerPart {
    suspend fun disarm()
}

/**
 * Everything [Session] resets or clears, in the fixed order of spec 11.4. Each field is null until the task that
 * builds it (spec section 13) and in tests that do not need it; the constructor never changes.
 */
@Suppress("LongParameterList") // One field per part the wipe of spec 11.4 touches; seven reach the threshold of 7.
class SessionParts(
    val pipeline: PipelinePart? = null,
    val tape: ClearablePart? = null,
    val itemCache: ClearablePart? = null,
    val listCache: ListCachePart? = null,
    val index: IndexPart? = null,
    val images: ImageCachePart? = null,
    val scanner: ScannerPart? = null,
)
```

Create `auth/SessionCommand.kt`, `auth/SignOutReason.kt` and `auth/SessionNotice.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.scan.ScannedTag

/**
 * What the scan pipeline may ask the session to do (spec 5.9, 6.2). Sent by ScanPipeline effects, collected by
 * Session on the application scope; the pipeline never holds or calls Session. The handler is task 4's.
 */
sealed interface SessionCommand {
    /** Switch to [inventoryId]; when [resubmit] is set, feed it to `pipeline.submit` once the index is rebuilt. */
    data class SwitchInventory(val inventoryId: String, val resubmit: ScannedTag?) : SessionCommand
}
```

```kotlin
package com.taldro.app.auth

/** Expired: a 401 from any call, or restore() rejected. UserRequested: Settings › Sign out, or revoking this token. */
enum class SignOutReason { Expired, UserRequested }
```

```kotlin
package com.taldro.app.auth

/** The one-line message the next screen shows once (spec 6.2, 6.8); the screen calls `Session.clearNotice()`. */
sealed interface SessionNotice {
    /** "Signed out — your token was revoked", on SignIn. */
    data class SignedOut(val reason: SignOutReason) : SessionNotice

    /** "You no longer have access to <name>", on Inventories or Scan (task 4 raises it). */
    data class AccessLost(val inventoryName: String) : SessionNotice

    /** restore() could not reach the server: the "No connection" banner on Scan. */
    data object Offline : SessionNotice
}
```

Create `auth/Session.kt`. `selectInventory(id)`, `onInventoryGone` and the command handler are task 4's; `selectInventory(summary)` is here because SignIn's register path needs it ("Plan defects found" 3):

```kotlin
package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What `restore()` found (spec 6.2). */
sealed interface RestoreResult {
    /** Nothing stored, or `GET /me` answered 401 and the store was wiped. */
    data object NoSession : RestoreResult

    /** `activeSelected = false` → the Main graph opens on Inventories (task 4). */
    data class Restored(val session: StoredSession, val activeSelected: Boolean) : RestoreResult

    /** `GET /me` failed on the network: the session is kept and Scan shows [SessionNotice.Offline]. */
    data class Offline(val session: StoredSession) : RestoreResult
}

/** Thrown by task 4's `selectInventory(id)` when the id is not listed even after a refresh; 6.8 takes over. */
class InventoryGone(val inventoryId: String) : Exception("inventory $inventoryId is no longer visible")

/**
 * The session (spec 6.2). Built last by AppGraph over [SessionParts]; everything below it reads [ActiveInventory].
 * One non-reentrant [Mutex] serialises every mutation, no public function calls another one while holding it, and
 * no network call runs under it except inside [restore].
 */
class Session(
    private val store: TokenStore,
    private val client: TaldroClient,
    private val activeInventory: ActiveInventory,
    private val parts: SessionParts,
    @Suppress("UnusedPrivateProperty", "unused")
    private val commands: ReceiveChannel<SessionCommand>,
    private val scope: CoroutineScope,
) {
    private val sessionMutex = Mutex()

    private val _current = MutableStateFlow<StoredSession?>(null)
    val current: StateFlow<StoredSession?> = _current.asStateFlow()

    private val _user = MutableStateFlow<UserDto?>(null)
    val user: StateFlow<UserDto?> = _user.asStateFlow()

    private val _inventories = MutableStateFlow<List<InventorySummary>>(emptyList())
    val inventories: StateFlow<List<InventorySummary>> = _inventories.asStateFlow()

    val active: StateFlow<InventorySummary?> get() = activeInventory.current

    private val _notice = MutableStateFlow<SessionNotice?>(null)
    val notice: StateFlow<SessionNotice?> = _notice.asStateFlow()

    /** The rebuild the last `selectInventory` launched; task 4's command handler joins it. */
    var indexRebuild: Job? = null
        private set

    /**
     * Launch: the stored token is validated with `GET /me`, then `GET /inventories` picks the active inventory —
     * the remembered id if it is still listed, else the only inventory, else none. Holds the mutex throughout
     * (nothing else runs at launch); a 401 wipes once, so the `onUnauthorized` hook that fires on the same 401 finds
     * `current == null` and returns.
     */
    suspend fun restore(): RestoreResult =
        sessionMutex.withLock {
            val stored = store.read() ?: return@withLock RestoreResult.NoSession
            // Published before the first call so client.token() carries the stored bearer.
            _current.value = stored
            when (val me = client.call { account.me() }) {
                is ApiResult.Ok -> _user.value = me.value
                is ApiResult.Err ->
                    return@withLock if (me.error is TaldroError.Unauthorized) {
                        wipe(SignOutReason.Expired)
                        RestoreResult.NoSession
                    } else {
                        // Network, timeout, 500, 503: keep the session and open at the shelf with a banner.
                        _notice.value = SessionNotice.Offline
                        RestoreResult.Offline(stored)
                    }
            }
            val listed =
                when (val list = client.call { inventories.listInventories() }) {
                    is ApiResult.Ok -> list.value
                    // The token is good; only the list failed. Nothing is written, so the memory survives the launch.
                    is ApiResult.Err -> return@withLock RestoreResult.Restored(stored, activeSelected = false)
                }
            _inventories.value = listed
            val picked = listed.firstOrNull { it.id == stored.activeInventoryId } ?: listed.singleOrNull()
            val session = stored.copy(activeInventoryId = picked?.id)
            activeInventory.set(picked)
            if (session != stored) store.write(session)
            _current.value = session
            RestoreResult.Restored(session, activeSelected = picked != null)
        }

    /** After login or register: the token is stored and becomes visible to `client.token()`. No inventory yet. */
    suspend fun signIn(
        baseUrl: String,
        token: String,
        user: UserDto,
    ) = sessionMutex.withLock {
        val session = StoredSession(baseUrl = baseUrl, token = token, userId = user.id, activeInventoryId = null)
        store.write(session)
        _current.value = session
        _user.value = user
        _inventories.value = emptyList()
        activeInventory.set(null)
        _notice.value = null
    }

    /** `GET /inventories`, never under the mutex (6.2). Task 4 returns the ApiResult and refreshes the ListCache. */
    suspend fun refreshInventories() {
        if (_current.value == null) return
        when (val list = client.call { inventories.listInventories() }) {
            is ApiResult.Ok -> _inventories.value = list.value
            is ApiResult.Err -> Unit
        }
    }

    /**
     * The summary variant of 6.2: Join (4.2) and the register response already carry the inventory, so there is no
     * fetch. Order: pipeline, Tape, the two caches, the store and `active`, then the index and its rebuild.
     */
    suspend fun selectInventory(summary: InventorySummary) =
        sessionMutex.withLock {
            val stored = _current.value ?: return@withLock
            parts.pipeline?.reset()
            parts.tape?.clear()
            parts.itemCache?.clear()
            parts.listCache?.clear()
            _inventories.value = _inventories.value.upsert(summary)
            val next = stored.copy(activeInventoryId = summary.id)
            store.write(next)
            _current.value = next
            activeInventory.set(summary)
            parts.index?.clear()
            indexRebuild = parts.index?.let { index -> scope.launch { index.rebuild() } }
        }

    /** Idempotent (11.4). UserRequested logs out best effort first, off the mutex; Expired sends nothing. */
    suspend fun signOut(reason: SignOutReason) {
        if (_current.value == null) return
        if (reason == SignOutReason.UserRequested) {
            client.call { auth.logout() }
        }
        sessionMutex.withLock {
            if (_current.value == null) return@withLock
            wipe(reason)
        }
    }

    fun clearNotice() {
        _notice.value = null
    }

    /** The wiping order of spec 11.4, verbatim. A null part is skipped. Runs under the mutex. */
    private suspend fun wipe(reason: SignOutReason) {
        parts.pipeline?.reset()
        store.clear()
        parts.itemCache?.clear()
        parts.listCache?.clear()
        parts.index?.clear()
        parts.tape?.clear()
        parts.images?.clearAll()
        parts.scanner?.disarm()
        indexRebuild?.cancel()
        indexRebuild = null
        _current.value = null
        _user.value = null
        _inventories.value = emptyList()
        activeInventory.set(null)
        _notice.value = SessionNotice.SignedOut(reason)
    }

    private fun List<InventorySummary>.upsert(summary: InventorySummary): List<InventorySummary> =
        if (any { it.id == summary.id }) {
            map { if (it.id == summary.id) summary else it }
        } else {
            this + summary
        }
}
```

Two things this file decides that no test pins down, and that later tasks must not undo: an error on `GET /inventories` during `restore()` keeps the session (only a 401 wipes, spec 11.4), and `signOut` re-reads `current` under the lock so the second of two concurrent calls does nothing.

- [ ] **Step 6: The Android token store and device model**

Create `app/shared/src/androidMain/kotlin/com/taldro/app/auth/TokenStore.android.kt`. The Keystore key and the AES-GCM envelope are separated so Robolectric can drive the envelope over a JCE key (the Keystore has no Robolectric provider):

```kotlin
package com.taldro.app.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.taldro.app.platform.PlatformContext
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.flow.first

private const val KEY_ALIAS = "taldro_token"
private const val KEYSTORE = "AndroidKeyStore"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val IV_BYTES = 12
private const val TAG_BITS = 128

private val BASE_URL = stringPreferencesKey("base_url")
private val TOKEN = stringPreferencesKey("token")
private val USER_ID = stringPreferencesKey("user_id")
private val ACTIVE_INVENTORY_ID = stringPreferencesKey("active_inventory_id")

/** The one process-wide DataStore, file `taldro_session.preferences_pb` (spec 6.2). */
val Context.sessionDataStore: DataStore<Preferences> by preferencesDataStore(name = "taldro_session")

/** The token envelope. Separated from the Keystore so `TokenStoreTest` can run it over a plain JCE key (12.2). */
interface TokenCipher {
    fun encrypt(plain: String): String

    /** null when the blob cannot be opened (the key was lost in a device restore). */
    fun decrypt(envelope: String): String?
}

/** `base64(iv ‖ ciphertext)`, AES/GCM/NoPadding, a fresh 12-byte IV per write (the provider draws it on init). */
class AesGcmTokenCipher(private val key: () -> SecretKey) : TokenCipher {
    override fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val body = cipher.doFinal(plain.encodeToByteArray())
        return Base64.encodeToString(cipher.iv + body, Base64.NO_WRAP)
    }

    override fun decrypt(envelope: String): String? =
        runCatching {
            val bytes = Base64.decode(envelope, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, bytes, 0, IV_BYTES))
            cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        }.getOrNull()
}

/** The 256-bit AES key in AndroidKeyStore under alias `taldro_token`, created on first use. */
internal fun keystoreKey(): SecretKey {
    val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    generator.init(
        KeyGenParameterSpec
            .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
            .build(),
    )
    return generator.generateKey()
}

class AndroidTokenStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
) : TokenStore {
    override suspend fun read(): StoredSession? {
        val prefs = dataStore.data.first()
        val baseUrl = prefs[BASE_URL] ?: return null
        val envelope = prefs[TOKEN] ?: return null
        val userId = prefs[USER_ID] ?: return null
        val token =
            cipher.decrypt(envelope) ?: run {
                // The key is gone: the record can never be opened again, so it goes with it.
                clear()
                return null
            }
        return StoredSession(baseUrl, token, userId, prefs[ACTIVE_INVENTORY_ID])
    }

    override suspend fun write(session: StoredSession) {
        val envelope = cipher.encrypt(session.token)
        dataStore.edit { prefs ->
            prefs[BASE_URL] = session.baseUrl
            prefs[TOKEN] = envelope
            prefs[USER_ID] = session.userId
            val active = session.activeInventoryId
            if (active == null) prefs.remove(ACTIVE_INVENTORY_ID) else prefs[ACTIVE_INVENTORY_ID] = active
        }
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }
}

actual fun tokenStore(): TokenStore =
    AndroidTokenStore(PlatformContext.context.sessionDataStore, AesGcmTokenCipher(::keystoreKey))
```

Create `app/shared/src/androidMain/kotlin/com/taldro/app/platform/DeviceModel.android.kt`:

```kotlin
package com.taldro.app.platform

import android.os.Build

actual fun deviceModel(): String {
    val manufacturer = Build.MANUFACTURER.orEmpty().trim()
    val model = Build.MODEL.orEmpty().trim()
    val name = if (model.startsWith(manufacturer, ignoreCase = true)) model else "$manufacturer $model".trim()
    return name.ifEmpty { "Android" }
}
```

Both `expect`s need an `actual` in the two Apple targets too, or `:shared:compileKotlinIosArm64` — which the CI `app` job runs — fails with *Expected tokenStore has no actual declaration in module <commonMain> for Native*. They follow task 2's `HttpEngine.ios.kt`: v1 ships no iOS binary, so nothing calls them, and spec 7.5 replaces them when the port starts.

Create `app/shared/src/iosMain/kotlin/com/taldro/app/auth/TokenStore.ios.kt`:

```kotlin
package com.taldro.app.auth

/** `KeychainTokenStore` arrives with the iOS port (spec 7.5); the actual exists so the Apple targets compile. */
actual fun tokenStore(): TokenStore =
    throw NotImplementedError("KeychainTokenStore arrives with the iOS port (spec 7.5)")
```

Create `app/shared/src/iosMain/kotlin/com/taldro/app/platform/DeviceModel.ios.kt`:

```kotlin
package com.taldro.app.platform

/** The iOS device name arrives with the port (spec 7.5); the actual exists so the Apple targets compile. */
actual fun deviceModel(): String =
    throw NotImplementedError("deviceModel() arrives with the iOS port (spec 7.5)")
```

Clearing the record when the blob cannot be decrypted is this plan's addition to spec 6.2's "a decrypt failure reads as no session": the blob is unopenable forever, and `aDecryptFailureReadsAsNoSessionAndClearsTheRecord` asserts it. `FakeTokenStore.failReads` only returns null, which is the weaker README behaviour and stays as it is.

- [ ] **Step 7: `AccountRepository`, the graph and `boot()`; the auth tests green**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/repo/AccountRepository.kt`. `login`, `register` and `previewInvite` are the three `Auth: none` endpoints of API section 7 and run before any token exists, so all three take the anonymous form step 1 confirmed; `logout` and `me` are authenticated:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.AuthResponse
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.LoginRequest
import com.taldro.app.api.generated.models.RegisterRequest
import com.taldro.app.api.generated.models.RegisterResponse
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient

/**
 * The account half of spec 6.6. `previewInvite` lives here because SignIn needs it before an InventoryRepository
 * exists (task 4); display name, password and tokens arrive in task 13.
 */
class AccountRepository(private val client: TaldroClient) {
    suspend fun login(
        email: String,
        password: String,
        tokenName: String,
    ): ApiResult<AuthResponse> =
        client.call(auth = false) {
            auth.login(LoginRequest(email = email, password = password, tokenName = tokenName))
        }

    /** `inviteCode == null` omits the field: the API ignores it when bootstrapping the first user (API section 5). */
    suspend fun register(
        email: String,
        password: String,
        displayName: String,
        inviteCode: String?,
        tokenName: String,
    ): ApiResult<RegisterResponse> =
        client.call(auth = false) {
            auth.register(
                RegisterRequest(
                    email = email,
                    password = password,
                    displayName = displayName,
                    inviteCode = inviteCode,
                    tokenName = tokenName,
                ),
            )
        }

    /** Best effort: the caller wipes whatever this answers (11.4). */
    suspend fun logout(): ApiResult<Unit> = client.call { auth.logout() }

    suspend fun me(): ApiResult<UserDto> = client.call { account.me() }

    suspend fun previewInvite(code: String): ApiResult<InvitePreview> =
        client.call(auth = false) { invites.previewInvite(code) }
}
```

`navigatorFactory` and `signInViewModel()` are the last two properties; they arrive in step 10, once `Navigator` and `SignInViewModel` exist, because nothing before then compiles against them and `SessionTest` does not need them.

If the generated `logout()` returns something other than `HttpResponse<Unit>` (a 204 with an empty schema sometimes generates `HttpResponse<Any>`), keep the generated type and map it — the generator wins (Global Constraints).

Rewrite `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` — the constructor grows the parameters the "Shared interfaces > di" order fixes for this task (`tokenStore`, `clock`) plus the trailing `launchBaseUrl`, and the properties are built in that order with no lateinit. Seven parameters reach detekt's `constructorThreshold` of 7, so the class takes the `@Suppress("LongParameterList")` the README's `di` block gives it; task 5 keeps the annotation when it adds three more:

```kotlin
package com.taldro.app.di

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.RestoreResult
import com.taldro.app.auth.Session
import com.taldro.app.auth.SessionCommand
import com.taldro.app.auth.SessionParts
import com.taldro.app.auth.SignOutReason
import com.taldro.app.auth.TokenStore
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroClient
import com.taldro.app.platform.AppClock
import com.taldro.app.repo.AccountRepository
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Everything by constructor, in the order of the plan's "Shared interfaces > di" section, with no lateinit, no lazy
 * proxy and no cycle: the command channel and ActiveInventory first, Session last, and `onUnauthorized` assigned
 * after construction. Tasks 4-7 insert their parameters and properties at the positions that section fixes.
 */
@Suppress("LongParameterList") // The graph is a constructor-wiring class by design (Global Constraints, "Graph shape").
class AppGraph(
    engine: HttpClientEngine,
    private val tokenStore: TokenStore,
    val clock: AppClock,
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
    private val launchBaseUrl: String? = null,
) {
    /** Built first: the send side goes to ScanPipeline (task 7), the receive side into Session. */
    val sessionCommands: Channel<SessionCommand> = Channel(Channel.UNLIMITED)

    val activeInventory: ActiveInventory = ActiveInventory()

    val baseUrl: BaseUrl = BaseUrl()

    /** `token` is a hook read at request time, after init, so Session may be built below it. */
    val client: TaldroClient =
        TaldroClient(
            baseUrl = baseUrl.value,
            token = { session.current.value?.token },
            engine = engine,
            debug = debug,
        )

    val account: AccountRepository = AccountRepository(client)

    val session: Session =
        Session(
            store = tokenStore,
            client = client,
            activeInventory = activeInventory,
            parts = SessionParts(),
            commands = sessionCommands,
            scope = scope,
        )

    private val bootMutex = Mutex()

    /** What [boot] returned, answered again by every later call: the restore runs once per process. */
    var bootResult: RestoreResult? = null
        private set

    /**
     * Runs once per process (spec 9.3): the `base_url` launch extra wins over the stored origin and wipes the stored
     * session when the two differ, then [Session.restore] decides which graph opens.
     */
    suspend fun boot(): RestoreResult =
        bootMutex.withLock {
            bootResult ?: run {
                val stored = tokenStore.read()
                val launch = launchBaseUrl?.trim()?.takeIf { it.isNotEmpty() }
                when {
                    launch != null -> {
                        baseUrl.set(launch)
                        if (stored != null && stored.baseUrl != launch) tokenStore.clear()
                    }
                    stored != null -> baseUrl.set(stored.baseUrl)
                }
                session.restore().also { bootResult = it }
            }
        }

    init {
        client.onUnauthorized = { scope.launch { session.signOut(SignOutReason.Expired) } }
    }
}
```

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.auth.*'
```

Expected: `BUILD SUCCESSFUL`, 22 tests, 0 failures (17 in `SessionTest`, 5 in `TokenStoreTest` — the Robolectric class is in the same package and runs under the same task). If `restoreOn401WipesTheSessionOnce` hangs instead of failing, `wipe` is calling `signOut` (a re-entrant `lock()` under `runTest` never returns); if `selectInventoryClearsTheIndexAndLaunchesTheRebuild` reports `index.rebuild` before `index.clear`, the rebuild was launched before the clear.

The `pre-commit` hook runs `ktlint` in check mode on the staged files, and the blocks above are not all in `ktlint_official` layout (one-line class signatures, import order); `ktlintFormat` rewrites every one of those, so run it before staging. Run it with `--no-build-cache`: the ktlint plugin's format tasks are cacheable, and a cache hit — the same unformatted files formatted once before on this machine, by an earlier attempt at this task for instance — restores the task's report without rewriting a single source file, so the hook still fails:

```bash
./gradlew --no-daemon ktlintFormat --no-build-cache
git add app/shared/src app/shared/build.gradle.kts
git commit -m "feat(app): token storage, session, account repository and the app graph"
```

- [ ] **Step 8: Failing test for `SignInViewModel`**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/SignInViewModelTest.kt` — the six gate cases of spec section 13 plus the debounce of 4.1. The view model is built by hand rather than through `graph.signInViewModel()`: that one calls `deviceModel()`, whose Android actual reads `android.os.Build`, which is an unmocked stub in a local unit test. The tests lean on step 3's rule, as every later view-model test does: **`advanceUntilIdle()` is a barrier for the fake.** `viewModelScope` runs on `Dispatchers.Main`, which `setUp` points at the test dispatcher, and the fake's handler runs on `Dispatchers.Unconfined`, so when the pump returns, a call the view model launched has been answered and everything the answer queued has run. `awaitState` pumps, then names the state the case is waiting for:

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SignInViewModelTest {
    private val base = "https://staging.api.taldro.com"
    private val t = "2026-09-11T00:00:00Z"
    private val tokenName = "Pixel 6 (taldro)"

    /** viewModelScope runs on Dispatchers.Main; the test scheduler drives it. */
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun json(s: String): JsonElement = Json.parseToJsonElement(s)

    private fun userJson(id: String = "u1") =
        """{"id":"$id","email":"a@example.com","display_name":"A","created_at":"$t"}"""

    private fun authJson() = json("""{"token":"tal_new","user":${userJson()}}""")

    private fun inventoryJson(id: String, name: String) =
        """{"id":"$id","name":"$name","role":"editor","item_count":0,"created_at":"$t","updated_at":"$t"}"""

    private fun inventoriesJson(vararg inv: Pair<String, String>) =
        json(inv.joinToString(prefix = "[", postfix = "]") { (id, name) -> inventoryJson(id, name) })

    private fun viewModel(g: TestGraph) =
        SignInViewModel(account = g.account, session = g.session, baseUrl = g.graph.baseUrl, tokenName = tokenName)

    /**
     * Runs what is queued — the launched call goes to the fake and back inside the pump (step 3) — then reads the
     * state the case waits for: `first` returns at once when the pump got there.
     */
    private suspend fun TestScope.awaitState(
        vm: SignInViewModel,
        done: (SignInUiState) -> Boolean,
    ) {
        advanceUntilIdle()
        vm.state.first(done)
    }

    private fun TestGraph.bodyOf(path: String) = server.requests.first { it.path == path }.body?.jsonObject

    private fun fillLogin(vm: SignInViewModel) {
        vm.setBaseUrl(base)
        vm.setEmail("a@example.com")
        vm.setPassword("correct horse")
    }

    private suspend fun TestScope.fillRegister(
        vm: SignInViewModel,
        code: String,
    ) {
        vm.setBaseUrl(base)
        vm.toggleRegister()
        vm.setEmail("b@example.com")
        vm.setPassword("correct horse")
        vm.setDisplayName("B")
        vm.setInviteCode(code)
        // A code starts the debounced preview, which on a device answers long before Register is tapped. Let it answer
        // here too (the fake has no route for it: "Unknown code"), or it races the register answer for inviteMessage.
        if (code.isNotBlank()) awaitState(vm) { it.inviteMessage != null }
    }

    @Test
    fun aSuccessfulLoginSignsInAndSelectsTheOnlyInventory() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", "/auth/login", 200, authJson())
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val vm = viewModel(g)
            fillLogin(vm)

            vm.submit()
            awaitState(vm) { !it.busy }

            assertEquals("tal_new", g.session.current.value?.token)
            assertEquals(base, g.session.current.value?.baseUrl)
            assertEquals("inv-a", g.session.active.value?.id)
            assertEquals(tokenName, g.bodyOf("/auth/login")?.get("token_name")?.jsonPrimitive?.content)
            assertEquals("", vm.state.value.password)
            assertNull(vm.state.value.error)
            g.close()
        }

    @Test
    fun invalidCredentialsRendersInlineAndKeepsTheEmail() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/login", 401, "invalid_credentials")
            val vm = viewModel(g)
            fillLogin(vm)

            vm.submit()
            awaitState(vm) { !it.busy }

            assertEquals("Email or password is wrong", vm.state.value.errorMessage)
            assertEquals("invalid_credentials", vm.state.value.error?.code)
            assertEquals("a@example.com", vm.state.value.email)
            assertEquals(false, vm.state.value.busy)
            assertNull(g.session.current.value)
            g.close()
        }

    @Test
    fun emailTakenRendersOnTheEmailField() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/register", 409, "email_taken")
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals("email_taken", vm.state.value.error?.code)
            assertEquals("That email is already registered", vm.state.value.fieldErrors["email"])
            g.close()
        }

    @Test
    fun anExpiredInviteRendersOnTheCodeField() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/register", 410, "invite_expired")
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals("invite_expired", vm.state.value.error?.code)
            assertEquals("That invite is used up", vm.state.value.errorMessage)
            assertEquals("That invite is used up", vm.state.value.inviteMessage)
            g.close()
        }

    @Test
    fun anUnknownCodeSaysUnknownCode() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail("POST", "/auth/register", 404, "not_found")
            val vm = viewModel(g)
            fillRegister(vm, code = "nope")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals("not_found", vm.state.value.error?.code)
            assertEquals("Unknown code", vm.state.value.errorMessage)
            g.close()
        }

    @Test
    fun anEmptyCodeSendsNoInviteCodeAndSaysInviteCodeNeeded() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            // What the API answers when no code is sent to an instance that already has users.
            g.server.fail(
                "POST",
                "/auth/register",
                422,
                "validation_failed",
                details = json("""[{"field":"invite_code","message":"is required"}]"""),
            )
            val vm = viewModel(g)
            fillRegister(vm, code = "   ")

            vm.register()
            awaitState(vm) { !it.busy }

            // API section 5: the field is omitted, so the first user of an empty instance can bootstrap.
            assertTrue("invite_code" !in (g.bodyOf("/auth/register") ?: error("no request")))
            assertEquals("validation_failed", vm.state.value.error?.code)
            assertEquals("Invite code needed", vm.state.value.errorMessage)
            assertEquals("Invite code needed", vm.state.value.inviteMessage)
            g.close()
        }

    @Test
    fun validationFailedFillsOneMessagePerField() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail(
                "POST",
                "/auth/register",
                422,
                "validation_failed",
                details =
                    json(
                        """[{"field":"email","message":"must contain @"},
                           {"field":"password","message":"must be 8 to 128 characters"}]""",
                    ),
            )
            val vm = viewModel(g)
            fillRegister(vm, code = "invite-1")

            vm.register()
            awaitState(vm) { !it.busy }

            assertEquals("validation_failed", vm.state.value.error?.code)
            assertEquals(
                mapOf("email" to "must contain @", "password" to "must be 8 to 128 characters"),
                vm.state.value.fieldErrors,
            )
            g.close()
        }

    @Test
    fun theInvitePreviewIsDebouncedAndReadsInventoryAsRole() =
        runTest(dispatcher) {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("GET", "/invites/abc", 200, json("""{"inventory_name":"Home","role":"editor"}"""))
            val vm = viewModel(g)
            vm.setBaseUrl(base)
            vm.toggleRegister()

            vm.setInviteCode("ab")
            advanceTimeBy(PREVIEW_DEBOUNCE_MS - 1)
            vm.setInviteCode("abc")
            advanceTimeBy(PREVIEW_DEBOUNCE_MS - 1)
            assertEquals(emptyList(), g.server.requests.map { it.path })
            awaitState(vm) { it.inviteMessage != null }

            assertEquals(listOf("/invites/abc"), g.server.requests.map { it.path })
            assertEquals("Home as editor", vm.state.value.inviteMessage)
            g.close()
        }
}
```

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.*' 2>&1 |
  grep -oE "^BUILD FAILED|Task :shared:[A-Za-z]+ FAILED|Unresolved reference '[A-Za-z_]+'" | sort -u
```

Expected: `BUILD FAILED`, `Task :shared:compileDebugUnitTestKotlinAndroid FAILED`, `Unresolved reference 'SignInViewModel'`, `'SignInUiState'` and `'PREVIEW_DEBOUNCE_MS'`, and the members the tests touch (`'setBaseUrl'`, `'setEmail'`, `'setPassword'`, `'setDisplayName'`, `'setInviteCode'`, `'toggleRegister'`, `'state'`, `'busy'`, `'inviteMessage'`) — the view model does not exist yet.

- [ ] **Step 9: `SignInViewModel`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/SignInViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.auth.Session
import com.taldro.app.auth.SessionNotice
import com.taldro.app.net.ApiResult
import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.AccountRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Spec 4.1: the invite preview is fetched this long after the last keystroke. */
const val PREVIEW_DEBOUNCE_MS = 400L

data class SignInUiState(
    val baseUrl: String = "",
    val email: String = "",
    val password: String = "",
    val registering: Boolean = false,
    val inviteCode: String = "",
    val displayName: String = "",
    val invitePreview: InvitePreview? = null,
    /** The line under the code field: the preview, or why the code was refused. */
    val inviteMessage: String? = null,
    val busy: Boolean = false,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
    /** API field name → message, from `validation_failed` details and from `email_taken`. */
    val fieldErrors: Map<String, String> = emptyMap(),
)

/**
 * SignIn (spec 4.1): login, register with an optional invite code, the debounced invite preview and the base URL.
 * Login and register are the only screens that write the base URL, and the only calls made without a token.
 */
class SignInViewModel(
    private val account: AccountRepository,
    private val session: Session,
    private val baseUrl: BaseUrl,
    private val tokenName: String,
) : ViewModel() {
    private val _state = MutableStateFlow(SignInUiState(baseUrl = baseUrl.value.value))
    val state: StateFlow<SignInUiState> = _state.asStateFlow()

    /** "Signed out — your token was revoked" (11.4) and the other session notices. */
    val notice: StateFlow<SessionNotice?> = session.notice

    private var previewJob: Job? = null

    fun setBaseUrl(value: String) {
        _state.update { it.copy(baseUrl = value, error = null, errorMessage = null) }
    }

    fun setEmail(value: String) {
        _state.update { it.copy(email = value, fieldErrors = it.fieldErrors - "email") }
    }

    fun setPassword(value: String) {
        _state.update { it.copy(password = value, fieldErrors = it.fieldErrors - "password") }
    }

    fun setDisplayName(value: String) {
        _state.update { it.copy(displayName = value, fieldErrors = it.fieldErrors - "display_name") }
    }

    fun setInviteCode(value: String) {
        _state.update { it.copy(inviteCode = value, invitePreview = null, inviteMessage = null) }
        previewJob?.cancel()
        val code = value.trim()
        if (code.isEmpty()) return
        previewJob =
            viewModelScope.launch {
                delay(PREVIEW_DEBOUNCE_MS)
                if (!applyBaseUrl()) return@launch
                when (val preview = account.previewInvite(code)) {
                    is ApiResult.Ok ->
                        updatePreview(code) {
                            it.copy(invitePreview = preview.value, inviteMessage = preview.value.line())
                        }
                    is ApiResult.Err ->
                        updatePreview(code) {
                            val message = inviteMessage(preview.error, code) ?: "Could not check that code"
                            it.copy(inviteMessage = message)
                        }
                }
            }
    }

    fun toggleRegister() {
        _state.update {
            it.copy(registering = !it.registering, error = null, errorMessage = null, fieldErrors = emptyMap())
        }
    }

    /** Login. */
    fun submit() {
        val entered = _state.value
        if (entered.busy) return
        viewModelScope.launch {
            if (!applyBaseUrl()) return@launch
            begin()
            when (val result = account.login(entered.email.trim(), entered.password, tokenName)) {
                is ApiResult.Ok -> finish(result.value.token, result.value.user, inventory = null)
                is ApiResult.Err -> fail(result.error)
            }
        }
    }

    /** Register. An empty code is sent as no code at all: the API bootstraps the first user of an empty instance. */
    fun register() {
        val entered = _state.value
        if (entered.busy) return
        viewModelScope.launch {
            if (!applyBaseUrl()) return@launch
            begin()
            val result =
                account.register(
                    email = entered.email.trim(),
                    password = entered.password,
                    displayName = entered.displayName.trim(),
                    inviteCode = entered.inviteCode.trim().ifEmpty { null },
                    tokenName = tokenName,
                )
            when (result) {
                is ApiResult.Ok -> finish(result.value.token, result.value.user, result.value.inventory)
                is ApiResult.Err -> fail(result.error)
            }
        }
    }

    fun clearNotice() = session.clearNotice()

    /**
     * The register response carries the joined inventory, so it is selected without a fetch (4.2); a login applies
     * restore()'s active-pick rule over `GET /inventories`. When that leaves nothing selected, task 4's
     * `Session.mustPickInventory` turns true and the Main graph opens Inventories.
     */
    private suspend fun finish(
        token: String,
        user: UserDto,
        inventory: InventorySummary?,
    ) {
        session.signIn(baseUrl.value.value, token, user)
        if (inventory != null) {
            session.selectInventory(inventory)
        } else {
            session.refreshInventories()
            session.inventories.value.singleOrNull()?.let { session.selectInventory(it) }
        }
        _state.update { it.copy(busy = false, password = "", error = null, errorMessage = null) }
    }

    private fun begin() {
        _state.update { it.copy(busy = true, error = null, errorMessage = null, fieldErrors = emptyMap()) }
    }

    private fun fail(error: TaldroError) {
        val code = _state.value.inviteCode.trim()
        _state.update {
            it.copy(
                busy = false,
                error = error,
                errorMessage = message(error, code),
                fieldErrors = fieldErrors(error),
                inviteMessage = inviteMessage(error, code) ?: it.inviteMessage,
            )
        }
    }

    /** Writes the origin into [BaseUrl] before any call; an unusable origin renders as `bad_request` (6.7). */
    private fun applyBaseUrl(): Boolean {
        val origin = _state.value.baseUrl.trim()
        if (baseUrl.set(origin).isSuccess) return true
        val error = TaldroError.BadRequest(status = null, message = "invalid base url", requestId = null)
        _state.update { it.copy(busy = false, error = error, errorMessage = "That server address isn't valid") }
        return false
    }

    private fun updatePreview(
        code: String,
        change: (SignInUiState) -> SignInUiState,
    ) {
        // A keystroke during the request wins: the answer to an older code is dropped.
        _state.update { if (it.inviteCode.trim() == code) change(it) else it }
    }

    private fun InvitePreview.line(): String = "$inventoryName as ${role.value}"

    /** The SignIn rows of the error table in 6.7. */
    private fun message(
        error: TaldroError,
        code: String,
    ): String =
        inviteMessage(error, code) ?: when (error) {
            is TaldroError.InvalidCredentials -> "Email or password is wrong"
            is TaldroError.EmailTaken -> "That email is already registered"
            is TaldroError.Validation -> error.message
            is TaldroError.Network -> "No connection"
            is TaldroError.Timeout -> "The server took too long"
            else -> "Something went wrong"
        }

    private fun inviteMessage(
        error: TaldroError,
        code: String,
    ): String? =
        when (error) {
            is TaldroError.InviteExpired -> "That invite is used up"
            is TaldroError.NotFound -> "Unknown code"
            // No code sent, and the instance already has users: 422 with an `invite_code` field error, not a 404.
            is TaldroError.Validation ->
                if (code.isEmpty() && error.fields.any { it.field == "invite_code" }) "Invite code needed" else null
            else -> null
        }

    private fun fieldErrors(error: TaldroError): Map<String, String> =
        when (error) {
            is TaldroError.Validation -> error.fields.associate { it.field to it.message }
            is TaldroError.EmailTaken -> mapOf("email" to "That email is already registered")
            else -> emptyMap()
        }
}
```

Run from `app/`: `./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.*'`

Expected: `BUILD SUCCESSFUL`, 8 tests, 0 failures. If `anEmptyCodeSendsNoInviteCodeAndSaysInviteCodeNeeded` fails on the body assertion, the generated `RegisterRequest` is serialised with `explicitNulls = true` somewhere other than `TaldroClient.json` — fix it there, not by hand-writing a body (Global Constraints).

```bash
./gradlew --no-daemon ktlintFormat --no-build-cache
git add app/shared/src
git commit -m "feat(app): SignInViewModel with register, invite preview and the 6.7 error lines"
```

- [ ] **Step 10: testTags, routes, navigation host, SignIn screen, the graph switch and the Android wiring**

Append the thirteen SignIn constants to `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` and add every one of them to `all` (the catalogue's SignIn row, verbatim):

```kotlin
    const val SIGNIN_ROOT = "signin.root"
    const val SIGNIN_BASE_URL = "signin.baseUrl"
    const val SIGNIN_EMAIL = "signin.email"
    const val SIGNIN_PASSWORD = "signin.password"
    const val SIGNIN_SUBMIT = "signin.submit"
    const val SIGNIN_REGISTER_TOGGLE = "signin.registerToggle"
    const val SIGNIN_INVITE_CODE = "signin.inviteCode"
    const val SIGNIN_INVITE_PREVIEW = "signin.invitePreview"
    const val SIGNIN_DISPLAY_NAME = "signin.displayName"
    const val SIGNIN_REGISTER = "signin.register"
    const val SIGNIN_ERROR = "signin.error"

    /** Sibling of [SIGNIN_ERROR]: the API `code`, so flows assert on codes and not on copy (9.3). */
    const val SIGNIN_ERROR_CODE = "signin.errorCode"
    const val SIGNIN_PROGRESS = "signin.progress"
```

```kotlin
    val all: List<String> =
        listOf(
            SCAN_ROOT, SCAN_STATE,
            SIGNIN_ROOT, SIGNIN_BASE_URL, SIGNIN_EMAIL, SIGNIN_PASSWORD, SIGNIN_SUBMIT, SIGNIN_REGISTER_TOGGLE,
            SIGNIN_INVITE_CODE, SIGNIN_INVITE_PREVIEW, SIGNIN_DISPLAY_NAME, SIGNIN_REGISTER, SIGNIN_ERROR,
            SIGNIN_ERROR_CODE, SIGNIN_PROGRESS,
        )
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Routes.kt` — all eight routes now, so no later task changes the file's shape:

```kotlin
package com.taldro.app.ui.nav

import kotlinx.serialization.Serializable

@Serializable
object SignInRoute

/** The start of Main; never popped (spec section 4). */
@Serializable
object ScanRoute

@Serializable
data class ItemRoute(val id: String)

@Serializable
data class PhotoRoute(val itemId: String, val capture: Boolean)

@Serializable
data class BrowseRoute(
    val parentId: String? = null,
    /** MoveTarget mode: the item being moved. */
    val pickMoveOf: String? = null,
    /** AttachTarget mode: the tag being linked. */
    val pickAttachTag: String? = null,
)

@Serializable
object InventoriesRoute

@Serializable
object SettingsRoute

@Serializable
object MembersRoute
```

Create `ui/nav/Navigator.kt`:

```kotlin
package com.taldro.app.ui.nav

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.toRoute
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Every navigation in the app goes through here (spec section 4). `launchSingleTop` is never used; Scan is never
 * popped. Created per NavHostController by `AppGraph.navigatorFactory`.
 */
class Navigator(private val nav: NavHostController) {
    private val _itemOnTop = MutableStateFlow<String?>(null)

    /** `ItemRoute.id` of the current entry, else null. */
    val itemOnTop: StateFlow<String?> = _itemOnTop.asStateFlow()

    /** Called instead of navigating when the target is already on top; TaldroApp wires ItemViewModel.flash(). */
    var onSameItem: (String) -> Unit = {}

    /** The host calls this on every back-stack change, so `itemOnTop` needs no coroutine of its own. */
    fun onEntryChanged(entry: NavBackStackEntry?) {
        _itemOnTop.value = entry?.itemId()
    }

    /** From the sheet or a Tape row: pops to Scan first, so sheet-opened items never stack. */
    fun openItemFromScan(id: String) {
        if (sameItem(id)) return
        nav.popBackStack(ScanRoute, inclusive = false)
        nav.navigate(ItemRoute(id))
    }

    /** From a child row on Item or a row on Browse: Back returns to the screen it came from. */
    fun pushItem(id: String) {
        if (sameItem(id)) return
        nav.navigate(ItemRoute(id))
    }

    /**
     * From a crumb on Item: never pushes onto an Item. Pops to the existing entry when the ancestor is on the stack;
     * otherwise pops every Item entry above the nearest non-Item entry and pushes the ancestor in their place.
     */
    fun openAncestor(id: String) {
        if (sameItem(id)) return
        if (nav.currentBackStack.value.any { it.itemId() == id }) {
            nav.popBackStack(ItemRoute(id), inclusive = false)
            return
        }
        while (nav.currentBackStackEntry?.itemId() != null) {
            nav.popBackStack()
        }
        nav.navigate(ItemRoute(id))
    }

    fun openBrowse(route: BrowseRoute) {
        nav.navigate(route)
    }

    fun popBrowseTo(parentId: String?) {
        nav.popBackStack(BrowseRoute(parentId = parentId), inclusive = false)
    }

    fun openPhoto(
        itemId: String,
        capture: Boolean,
    ) {
        nav.navigate(PhotoRoute(itemId = itemId, capture = capture))
    }

    fun openInventories() {
        nav.navigate(InventoriesRoute)
    }

    fun openSettings() {
        nav.navigate(SettingsRoute)
    }

    fun openMembers() {
        nav.navigate(MembersRoute)
    }

    fun popToScan() {
        nav.popBackStack(ScanRoute, inclusive = false)
    }

    fun back(): Boolean = nav.popBackStack()

    private fun sameItem(id: String): Boolean {
        val same = id == _itemOnTop.value
        if (same) onSameItem(id)
        return same
    }

    private fun NavBackStackEntry.itemId(): String? =
        if (destination.hasRoute(ItemRoute::class)) toRoute<ItemRoute>().id else null
}

val LocalNavigator: ProvidableCompositionLocal<Navigator> =
    staticCompositionLocalOf { error("No Navigator in this composition") }
```

`NavController.currentBackStack` is the only navigation API here that is not on every 2.x release; if it does not resolve, record the ids in `onEntryChanged` instead (a `MutableList<String>` mirroring the Item entries) and say so in the PR — task 11's `NavigatorTest` is what pins this behaviour down.

Add the last two `AppGraph` properties, the ones step 7 left out, after `session` and before `bootMutex` (the "Shared interfaces > di" order puts `navigatorFactory` last):

```kotlin
    val navigatorFactory: (NavHostController) -> Navigator = { nav -> Navigator(nav) }

    fun signInViewModel(): SignInViewModel =
        SignInViewModel(
            account = account,
            session = session,
            baseUrl = baseUrl,
            tokenName = "${deviceModel()} (taldro)",
        )
```

with the imports `androidx.navigation.NavHostController`, `com.taldro.app.platform.deviceModel`,
`com.taldro.app.ui.nav.Navigator` and `com.taldro.app.vm.SignInViewModel`.

Create `ui/nav/TaldroNavHost.kt`. Task 3 hosts one destination per graph; later tasks add theirs:

```kotlin
package com.taldro.app.ui.nav

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.taldro.app.di.AppGraph
import com.taldro.app.ui.screens.ScanScreen
import com.taldro.app.ui.screens.SignInScreen

@Composable
fun SignInNavHost(graph: AppGraph) {
    val nav = rememberNavController()
    val navigator = remember(nav) { graph.navigatorFactory(nav) }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        NavHost(navController = nav, startDestination = SignInRoute) {
            composable<SignInRoute> {
                SignInScreen(viewModel = viewModel { graph.signInViewModel() })
            }
        }
    }
}

/**
 * Starts on Scan and never pops it. `RestoreResult.Restored(activeSelected = false)` is meant to open Inventories
 * (6.2) — task 4 adds that destination and the navigation; until then Main always opens on Scan, where the
 * inventory chip (also task 4) will lead out.
 *
 * Provisional arity: this composable builds its own NavHostController and publishes the Navigator only through
 * LocalNavigator. Task 7 hoists both, because the sheet host and the ScanContext provider are composed *above*
 * the NavHost and need the same controller, and the signature becomes
 * `MainNavHost(graph: AppGraph, nav: NavHostController, navigator: Navigator)`, the form every later task calls.
 */
@Composable
fun MainNavHost(graph: AppGraph) {
    val nav = rememberNavController()
    val navigator = remember(nav) { graph.navigatorFactory(nav) }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }
    CompositionLocalProvider(LocalNavigator provides navigator) {
        NavHost(navController = nav, startDestination = ScanRoute) {
            composable<ScanRoute> {
                ScanScreen(debug = graph.debug)
            }
        }
    }
}
```

Create `ui/screens/SignInScreen.kt`. Every interactive node carries its tag; the field errors render as plain text under their field (the audit only walks interactive nodes):

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.SessionNotice
import com.taldro.app.ui.Tags
import com.taldro.app.vm.SignInViewModel

/** Spec 4.1. The only screen that shows the server URL, and the only one reachable without a token. */
@Composable
fun SignInScreen(
    viewModel: SignInViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    Column(
        modifier =
            modifier
                .fillMaxSize()
                .testTag(Tags.SIGNIN_ROOT)
                .verticalScroll(rememberScrollState())
                .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (notice is SessionNotice.SignedOut) {
            Text(text = "Signed out — your token was revoked", style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedTextField(
            value = state.baseUrl,
            onValueChange = viewModel::setBaseUrl,
            label = { Text("Server") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_BASE_URL),
        )
        OutlinedTextField(
            value = state.email,
            onValueChange = viewModel::setEmail,
            label = { Text("Email") },
            isError = "email" in state.fieldErrors,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_EMAIL),
        )
        state.fieldErrors["email"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
        OutlinedTextField(
            value = state.password,
            onValueChange = viewModel::setPassword,
            label = { Text("Password") },
            isError = "password" in state.fieldErrors,
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PASSWORD),
        )
        state.fieldErrors["password"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
        Button(
            onClick = viewModel::submit,
            enabled = !state.busy,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_SUBMIT),
        ) {
            Text("Sign in")
        }
        TextButton(
            onClick = viewModel::toggleRegister,
            modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER_TOGGLE),
        ) {
            Text(if (state.registering) "I already have an account" else "Have an invite?")
        }
        if (state.registering) {
            OutlinedTextField(
                value = state.inviteCode,
                onValueChange = viewModel::setInviteCode,
                label = { Text("Invite code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_INVITE_CODE),
            )
            state.inviteMessage?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag(Tags.SIGNIN_INVITE_PREVIEW),
                )
            }
            OutlinedTextField(
                value = state.displayName,
                onValueChange = viewModel::setDisplayName,
                label = { Text("Your name") },
                isError = "display_name" in state.fieldErrors,
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_DISPLAY_NAME),
            )
            state.fieldErrors["display_name"]?.let { Text(text = it, style = MaterialTheme.typography.labelSmall) }
            Button(
                onClick = viewModel::register,
                enabled = !state.busy,
                modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_REGISTER),
            ) {
                Text("Register")
            }
        }
        state.errorMessage?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag(Tags.SIGNIN_ERROR),
            )
            Text(
                text = state.error?.code.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.testTag(Tags.SIGNIN_ERROR_CODE),
            )
        }
        if (state.busy) {
            LinearProgressIndicator(modifier = Modifier.fillMaxWidth().testTag(Tags.SIGNIN_PROGRESS))
        }
    }
}
```

Replace the body of `ui/TaldroApp.kt` with the boot and the graph switch:

```kotlin
package com.taldro.app.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.di.AppGraph
import com.taldro.app.ui.nav.MainNavHost
import com.taldro.app.ui.nav.SignInNavHost
import com.taldro.app.ui.theme.TaldroTheme

/**
 * The app's root composable. It sets no root semantics (spec 9.3): `MainActivity` wraps it in the one node that
 * turns testTags into resource ids. `boot()` runs once per process; which graph is shown then follows
 * `Session.current`, so a sign-out from anywhere lands on SignIn. Task 7 adds the sheet host above the NavHost.
 */
@Composable
fun TaldroApp(graph: AppGraph) {
    TaldroTheme {
        val booted by produceState(initialValue = false, graph) {
            graph.boot()
            value = true
        }
        val session by graph.session.current.collectAsStateWithLifecycle()
        when {
            !booted -> Box(Modifier.fillMaxSize())
            session == null -> SignInNavHost(graph)
            else -> MainNavHost(graph)
        }
    }
}
```

Give `TaldroApplication.graph(extras)` the three new constructor arguments:

```kotlin
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built ?: AppGraph(
                engine = httpEngine(),
                tokenStore = tokenStore(),
                clock = SystemClock,
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
                launchBaseUrl = extras.baseUrl,
            ).also { built = it }
        }
```

(imports `com.taldro.app.auth.tokenStore`, `com.taldro.app.platform.SystemClock`, `com.taldro.app.platform.httpEngine`. Task 5 replaces `httpEngine()` with `DebugGraph.engineOverride ?: httpEngine()`.)

Rewrite `app/androidApp/src/androidTest/kotlin/com/taldro/app/android/SmokeTest.kt` for its second form: with no stored session the app now opens SignIn, not Scan. The store is cleared in `@BeforeClass`, which runs before the Compose rule launches the Activity — the emulator keeps app data between runs, and a previous Maestro flow may have left a session behind:

```kotlin
package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.auth.tokenStore
import com.taldro.app.ui.Tags
import kotlinx.coroutines.runBlocking
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Second form (spec 9.3): a cleared launch opens SignIn. Task 7 signs in against FakeTaldroServer through
 * `DebugGraph.engineOverride` and asserts `scan.state`; task 8 adds `resolve.sheet`.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun aClearedLaunchOpensSignIn() {
        compose.onNodeWithTag(Tags.SIGNIN_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).assertIsDisplayed()
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun clearStoredSession() =
            runBlocking {
                tokenStore().clear()
            }
    }
}
```

- [ ] **Step 11: Lints, the whole unit suite, the iOS compile, commit**

Run from `app/`:

```bash
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest
./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata \
  :shared:compileKotlinIosArm64 :shared:compileKotlinIosSimulatorArm64 \
  :androidApp:verifyReleaseManifest :androidApp:assembleDebug
```

Expected: `BUILD SUCCESSFUL` from each, with 72 shared tests (the 40 tasks 1 and 2 left, the 2 of step 3, the 22 of step 7, the 8 of step 9) and 0 failures; `verifyReleaseManifest: AndroidManifest.xml is clean`. `ktlintFormat` gets an invocation of its own because nothing orders the plugin's check tasks after its format tasks: named together, Gradle can run `ktlintCheck` first and fail on the step 10 files the format is about to rewrite. The two Apple compile tasks are the CI `app` job's "iosMain compiles for the Apple targets" step and the only check that step 6's iOS actuals exist; they run on this Linux host (spec 7.5). `ktlintFormat` cannot fix a long comment line, so if `ktlintCheck` reports `max-line-length` on a KDoc, wrap it by hand.

```bash
git add app/shared/src app/androidApp/src
git commit -m "feat(app): SignIn screen, routes, navigation host and the graph switch"
```

- [ ] **Step 12: `seed.sh`**

Create `app/e2e/seed.sh` (`chmod +x`). It is the only place that talks to the API directly, through the seed owner's token and the throwaway user's token; every path is one of API section 7's and every body one of section 8's. Every call goes through `request`, which waits out a 503: while it is at capacity, API 0.2.0 answers any call with 503 `unavailable` and a `Retry-After` in whole seconds, and a call answered that way has changed nothing, so asking again is safe for a `POST` too. `request` sleeps as long as the header says and asks again, five attempts in all — the loop task 14's `run.sh` uses for its own teardown calls — and after the fifth the status stands: `api` dies naming it, `api_try` returns 1. `login` goes through `api`, so it waits the same way:

```bash
#!/usr/bin/env bash
# Provisioning for the Maestro flows (spec 9.5), driven by run.sh:
#   seed.sh pass1      e2e-<RUN_ID> and e2e-<RUN_ID>-other, two invites, throwaway user a, the fixtures, env.pass1
#   seed.sh pass2      e2e-<RUN_ID>-p2 with the same fixtures for the FORCE_NO_INDEX pass, env.pass2
#   seed.sh teardown   deletes what the run created, including user b from flow 02
# Environment: TALDRO_E2E_BASE_URL, TALDRO_E2E_SEED_TOKEN, RUN_ID, OUT_DIR (run.sh exports all four).
set -euo pipefail

E2E_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# shellcheck source=lib.sh
. "$E2E_DIR/lib.sh"

API="${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL}/api/v1"
SEED_TOKEN="${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN}"
RUN_ID="${RUN_ID:?RUN_ID is set by run.sh}"
OUT_DIR="${OUT_DIR:-$E2E_DIR/out/$RUN_ID}"
E2E_PASSWORD="${E2E_PASSWORD:-e2e-correct-horse}"
# The `e2e qr` fixture's tag, and the payload of the poster flow 09 scans (task 12 renders it from this variable).
E2E_TAG_QR="TALDRO/e2e?run=$RUN_ID"
command -v jq >/dev/null || die "jq is required (sudo apt install jq)"
mkdir -p "$OUT_DIR"

# request <method> <path> <token|-> [json] -> the response body, then its HTTP status on a line of its own;
# returns 1 when curl itself fails. A 503 `unavailable` is the API at capacity (0.2.0): the call changed nothing,
# and Retry-After (whole seconds) says when to come back. That is a wait, not a refusal, so the call is asked
# again after that long, five attempts in all; the fifth answer stands, whatever it is.
request() {
  local method="$1" path="$2" token="$3" body="${4:-}" headers response status delay attempt
  local args=(-sS -X "$method" -H 'Accept: application/json' -w $'\n%{http_code}')
  [ "$token" = "-" ] || args+=(-H "Authorization: Bearer $token")
  [ -z "$body" ] || args+=(-H 'Content-Type: application/json' -d "$body")
  headers="$(mktemp)"
  for attempt in 1 2 3 4 5; do
    response="$(curl "${args[@]}" -D "$headers" "$API$path")" || { rm -f "$headers"; return 1; }
    status="$(printf '%s' "$response" | tail -n1)"
    if [ "$status" != "503" ] || [ "$attempt" -eq 5 ]; then break; fi
    delay="$(tr -d '\r' <"$headers" | awk 'tolower($1) == "retry-after:" { print $2 }' | tail -n1)"
    case "$delay" in '' | *[!0-9]*) delay=1 ;; esac
    log "$method $path: 503 unavailable (attempt $attempt of 5); asking again in ${delay}s"
    sleep "$delay"
  done
  rm -f "$headers"
  printf '%s' "$response"
}

# api <method> <path> <token|-> [json] -> response body; dies on a non-2xx (a 503 once request has asked five
# times included), naming the status and the API error code.
api() {
  local method="$1" path="$2" response status
  response="$(request "$@")" || die "$method $path: curl failed"
  status="$(printf '%s' "$response" | tail -n1)"
  response="$(printf '%s' "$response" | sed '$d')"
  case "$status" in
    2*) printf '%s' "$response" ;;
    *) die "$method $path -> $status $(printf '%s' "$response" | jq -r '.error.code // "?"')" ;;
  esac
}

# api_try: like api, but prints nothing and returns 1 on a non-2xx (teardown uses it).
api_try() {
  local response
  response="$(request "$@")" || return 1
  case "$(printf '%s' "$response" | tail -n1)" in
    2*) printf '%s' "$response" | sed '$d' ;;
    *) return 1 ;;
  esac
}

login() { # <email> <password> -> token; through api, so it waits out a 503 like every other call
  api POST /auth/login - "$(jq -nc --arg e "$1" --arg p "$2" '{email:$e,password:$p,token_name:"e2e runner"}')" |
    jq -r .token
}

new_inventory() { # <name> -> id (as the seed owner)
  api POST /inventories "$SEED_TOKEN" "$(jq -nc --arg n "$1" '{name:$n}')" | jq -r .id
}

new_invite() { # <inventory id> -> code
  api POST "/inventories/$1/invites" "$SEED_TOKEN" '{"role":"editor","expires_in_hours":24,"max_uses":10}' |
    jq -r .code
}

new_item() { # <token> <inventory id> <name> <tag> [parent id] -> id
  local body
  body="$(jq -nc --arg n "$3" --arg t "$4" --arg p "${5:-}" \
    '{name:$n,tags:[$t]} + (if $p == "" then {} else {parent_id:$p} end)')"
  api POST "/inventories/$2/items" "$1" "$body" | jq -r .id
}

trash_item() { api DELETE "/inventories/$2/items/$3" "$1" >/dev/null; } # <token> <inv> <item>

# The fixture shelf of spec 9.5, created in one inventory; prints the KEY=VALUE lines for it.
seed_fixtures() { # <token> <inventory id>
  local token="$1" inv="$2" box_a box_b in_b item_a item_c item_d stow trashed browse id
  box_a="$(new_item "$token" "$inv" 'e2e box A' 'e2e-box-a')"
  box_b="$(new_item "$token" "$inv" 'e2e box B' 'e2e-box-b' "$box_a")"
  in_b="$(new_item "$token" "$inv" 'e2e in B' 'e2e-item-in-b' "$box_b")"
  item_a="$(new_item "$token" "$inv" 'e2e item A' 'e2e-item-a')"
  item_c="$(new_item "$token" "$inv" 'e2e item C' 'e2e-item-c' "$box_a")"
  item_d="$(new_item "$token" "$inv" 'e2e item D' 'e2e-item-d')"
  stow="$(new_item "$token" "$inv" 'e2e trashed for stow' 'e2e-item-trashed-stow')"
  trashed="$(new_item "$token" "$inv" 'e2e trashed' 'e2e-item-trashed')"
  browse="$(new_item "$token" "$inv" 'e2e trashed for browse' 'e2e-item-trashed-browse')"
  new_item "$token" "$inv" 'e2e qr' "$E2E_TAG_QR" >/dev/null
  for id in "$stow" "$trashed" "$browse"; do trash_item "$token" "$inv" "$id"; done
  cat <<EOF
E2E_TAG_BOX_A=e2e-box-a
E2E_BOX_A_ID=$box_a
E2E_TAG_BOX_B=e2e-box-b
E2E_BOX_B_ID=$box_b
E2E_TAG_ITEM_IN_B=e2e-item-in-b
E2E_ITEM_IN_B_ID=$in_b
E2E_TAG_ITEM_A=e2e-item-a
E2E_ITEM_A_ID=$item_a
E2E_TAG_ITEM_C=e2e-item-c
E2E_ITEM_C_ID=$item_c
E2E_TAG_ITEM_D=e2e-item-d
E2E_ITEM_D_ID=$item_d
E2E_TAG_TRASHED_STOW=e2e-item-trashed-stow
E2E_TAG_TRASHED=e2e-item-trashed
E2E_TRASHED_ID=$trashed
E2E_TAG_TRASHED_BROWSE=e2e-item-trashed-browse
E2E_TRASHED_BROWSE_ID=$browse
E2E_TAG_QR=$E2E_TAG_QR
E2E_TAG_NEW=e2e-new-$RUN_ID
EOF
}

# Inventories named e2e-* older than a day, from a run that failed and left its fixtures behind.
prune_old() {
  local cutoff id
  cutoff="$(date -u -d '1 day ago' +%Y-%m-%dT%H:%M:%SZ)"
  api GET /inventories "$SEED_TOKEN" |
    jq -r --arg cutoff "$cutoff" \
      '.[] | select(.role == "owner") | select(.name | startswith("e2e-")) | select(.created_at < $cutoff) | .id' |
    while read -r id; do
      log "pruning stale inventory $id"
      api DELETE "/inventories/$id" "$SEED_TOKEN" >/dev/null
    done
}

pass1() {
  prune_old
  local name="e2e-$RUN_ID" inv other invite_a invite_b invite_other email registered token other_tag
  inv="$(new_inventory "$name")"
  other="$(new_inventory "$name-other")"
  invite_a="$(new_invite "$inv")"          # user a registers with this one
  invite_b="$(new_invite "$inv")"          # flow 02 registers user b with this one
  invite_other="$(new_invite "$other")"
  email="e2e-$RUN_ID-a@taldro.test"
  registered="$(api POST /auth/register - "$(jq -nc --arg e "$email" --arg p "$E2E_PASSWORD" --arg c "$invite_a" \
    '{email:$e,password:$p,display_name:"e2e user a",invite_code:$c,token_name:"e2e runner"}')")"
  token="$(printf '%s' "$registered" | jq -r .token)"
  api POST "/invites/$invite_other/accept" "$token" >/dev/null
  other_tag="$(new_item "$token" "$other" 'e2e other' 'e2e-item-other')"
  log "pass 1: inventory $inv, other $other, user $email"
  {
    echo "BASE_URL=$TALDRO_E2E_BASE_URL"
    echo "RUN_ID=$RUN_ID"
    echo "E2E_EMAIL=$email"
    echo "E2E_PASSWORD=$E2E_PASSWORD"
    echo "E2E_EMAIL_B=e2e-$RUN_ID-b@taldro.test"
    echo "E2E_INVITE_CODE=$invite_a"
    echo "E2E_INVITE_CODE_B=$invite_b"
    echo "E2E_INVENTORY_ID=$inv"
    echo "E2E_INVENTORY_NAME=$name"
    echo "E2E_OTHER_INVENTORY_ID=$other"
    echo "E2E_TAG_OTHER=e2e-item-other"
    echo "E2E_OTHER_ITEM_ID=$other_tag"
    seed_fixtures "$token" "$inv"
  } >"$OUT_DIR/env.pass1"
  log "pass 1: wrote $OUT_DIR/env.pass1"
}

pass2() {
  [ -f "$OUT_DIR/env.pass1" ] || die "pass2 needs pass1 (no $OUT_DIR/env.pass1)"
  # shellcheck disable=SC1091
  set -a && . "$OUT_DIR/env.pass1" && set +a
  local name="e2e-$RUN_ID-p2" inv invite token
  inv="$(new_inventory "$name")"
  invite="$(new_invite "$inv")"
  token="$(login "$E2E_EMAIL" "$E2E_PASSWORD")"
  api POST "/invites/$invite/accept" "$token" >/dev/null
  log "pass 2: inventory $inv"
  {
    echo "BASE_URL=$TALDRO_E2E_BASE_URL"
    echo "RUN_ID=$RUN_ID"
    echo "E2E_EMAIL=$E2E_EMAIL"
    echo "E2E_PASSWORD=$E2E_PASSWORD"
    echo "E2E_INVENTORY_ID=$inv"
    echo "E2E_INVENTORY_NAME=$name"
    # Flow 08 scans the foreign tag in both passes; user a is still a member of the -other inventory.
    echo "E2E_TAG_OTHER=$E2E_TAG_OTHER"
    seed_fixtures "$token" "$inv"
  } >"$OUT_DIR/env.pass2"
  log "pass 2: wrote $OUT_DIR/env.pass2"
}

teardown() {
  [ -f "$OUT_DIR/env.pass1" ] || { log "teardown: no env.pass1, nothing to do"; return 0; }
  # shellcheck disable=SC1091
  set -a && . "$OUT_DIR/env.pass1" && set +a
  local token id
  # 1. user a: the inventories it owns (flow 03 creates one), then the account itself.
  if token="$(login "$E2E_EMAIL" "$E2E_PASSWORD" 2>/dev/null)"; then
    api GET /inventories "$token" | jq -r '.[] | select(.role == "owner") | .id' | while read -r id; do
      api_try DELETE "/inventories/$id" "$token" >/dev/null || log "teardown: could not delete inventory $id"
    done
    api_try DELETE /me "$token" "$(jq -nc --arg p "$E2E_PASSWORD" '{password:$p}')" >/dev/null ||
      log "teardown: could not delete $E2E_EMAIL"
  fi
  # 2. user b, when flow 02 ran; a failed login just means it did not.
  if token="$(login "$E2E_EMAIL_B" "$E2E_PASSWORD" 2>/dev/null)"; then
    api_try DELETE /me "$token" "$(jq -nc --arg p "$E2E_PASSWORD" '{password:$p}')" >/dev/null ||
      log "teardown: could not delete $E2E_EMAIL_B"
  fi
  # 3. the seed owner: every inventory of this run, pass 2 included.
  api GET /inventories "$SEED_TOKEN" |
    jq -r --arg run "e2e-$RUN_ID" '.[] | select(.role == "owner") | select(.name | startswith($run)) | .id' |
    while read -r id; do
      api_try DELETE "/inventories/$id" "$SEED_TOKEN" >/dev/null || log "teardown: could not delete inventory $id"
    done
  log "teardown: done"
}

case "${1:-}" in
  pass1) pass1 ;;
  pass2) pass2 ;;
  teardown) teardown ;;
  *) die "usage: seed.sh pass1|pass2|teardown" ;;
esac
```

`seed.sh` creates the `e2e qr` item from the top-level `E2E_TAG_QR`, which every function can read, and writes it into both env files, but renders no poster: `qr/<RUN_ID>.png` and `qrencode` belong to task 12, which reads this variable in `pass1`.

- [ ] **Step 13: `run.sh` (step 2's install property, steps 3–5 and 7) and flow `02`**

Edit `app/e2e/run.sh`, step 2 first. AGP 8.13 runs connected tests through UTP, which uninstalls the test APK **and
the app it tested** when the run is over unless `android.injected.androidTest.leaveApksInstalledAfterRun` is true, and
the option's default is false (`BooleanOption.ANDROID_TEST_LEAVE_APKS_INSTALLED_AFTER_RUN`; UTP's installer config
takes `uninstallAfterTest` as its negation). Task 1 wrote step 2 before any flow existed, so it does not pass the
property, and `com.taldro.app.debug` is gone by the time step 4 runs: `02-register-invite.yaml` would fail on its very
first `launchApp`, and so would every flow tasks 4–13 add. This task is the first that runs a flow, so it adds the
property. Replace task 1's step 2 block — comment included — with:

```bash
# 2. Build, install, instrumented tests (SmokeTest; TestTagAuditTest from task 14). AGP uninstalls the app a
# connected run tested once the run is over unless leaveApksInstalledAfterRun is set, and the Maestro passes
# below launch that installed app.
if [ "$SKIP_BUILD" -eq 0 ]; then
  log "step 2: installDebug + connectedDebugAndroidTest on $ANDROID_SERIAL"
  (cd "$ROOT/app" && ./gradlew --no-daemon :androidApp:installDebug :androidApp:connectedDebugAndroidTest \
    -Pandroid.injected.androidTest.leaveApksInstalledAfterRun=true) || STATUS=$?
else
  log "step 2 skipped (--skip-build)"
fi
```

Then, after `mkdir -p "$OUT_DIR"` — the `.env.e2e` sourcing block and the `OUT_DIR` assignment are both above it — require the two variables the seeding needs and export what `seed.sh` reads:

```bash
: "${TALDRO_E2E_BASE_URL:?set TALDRO_E2E_BASE_URL (an origin) in .env.e2e}"
: "${TALDRO_E2E_SEED_TOKEN:?set TALDRO_E2E_SEED_TOKEN in .env.e2e (Bitwarden: taldro staging seed owner)}"
export TALDRO_E2E_BASE_URL TALDRO_E2E_SEED_TOKEN OUT_DIR
```

Then, above the step blocks, the two helpers this task's `Produces` names:

```bash
# select_flows <csv|""> -> the pass 1 flow files, in file-name order
select_flows() {
  local csv="$1" number matches
  if [ -z "$csv" ]; then
    printf '%s\n' "$E2E_DIR"/flows/[0-9]*.yaml
    return 0
  fi
  local IFS=,
  for number in $csv; do
    number="$(printf '%s' "$number" | tr -d '[:space:]')"
    matches=("$E2E_DIR"/flows/"$number"-*.yaml)
    [ -e "${matches[0]}" ] || die "no flow file matches '$number' in $E2E_DIR/flows"
    printf '%s\n' "${matches[@]}"
  done
}

# run_maestro <label> <env file> <flow files...>: Maestro reads no shell environment, so every variable
# of the env file becomes a -e flag; MAESTRO_EXTRA_ENV adds the pass 2 override.
run_maestro() {
  local label="$1" env_file="$2" line
  shift 2
  [ $# -gt 0 ] || { log "$label: no flows selected"; return 0; }
  local flags=()
  while IFS= read -r line; do
    case "$line" in '' | \#*) continue ;; esac
    flags+=(-e "$line")
  done <"$env_file"
  [ -z "${MAESTRO_EXTRA_ENV:-}" ] || flags+=(-e "$MAESTRO_EXTRA_ENV")
  log "$label: maestro test on $ANDROID_SERIAL ($# flow file(s))"
  maestro --device "$ANDROID_SERIAL" test "${flags[@]}" \
    --format junit --output "$OUT_DIR/maestro-$label.xml" \
    --debug-output "$OUT_DIR/maestro-$label" "$@"
}
```

Insert steps 3, 4 and 5 between step 2 and the `# 6. Collect` block, and step 7 after it:

```bash
# 3. Seed pass 1 (spec 9.5)
PASS1_FLOWS=()
if [ "$STATUS" -eq 0 ]; then
  log "step 3: seed.sh pass1"
  "$E2E_DIR/seed.sh" pass1 || STATUS=$?
fi

# 4. Maestro pass 1
if [ "$STATUS" -eq 0 ]; then
  # select_flows runs in a subshell, so its die() cannot stop the run: check the result here.
  mapfile -t PASS1_FLOWS < <(select_flows "$FLOWS")
  [ "${#PASS1_FLOWS[@]}" -gt 0 ] || die "no flow file matches --flows '$FLOWS'"
  log "step 4: pass 1 (${#PASS1_FLOWS[@]} flow file(s))"
  run_maestro pass1 "$OUT_DIR/env.pass1" "${PASS1_FLOWS[@]}" || STATUS=$?
fi

# 5. Seed pass 2 and run the index-sensitive flows again with FORCE_NO_INDEX=true
if [ "$STATUS" -eq 0 ] && printf '%s\n' "${PASS1_FLOWS[@]}" | grep -qE '/(07|08)-'; then
  log "step 5: seed.sh pass2 and the force_no_index pass"
  if "$E2E_DIR/seed.sh" pass2; then
    mapfile -t PASS2_FLOWS < <(printf '%s\n' "${PASS1_FLOWS[@]}" | grep -E '/(07|08)-')
    MAESTRO_EXTRA_ENV="FORCE_NO_INDEX=true" \
      run_maestro pass2 "$OUT_DIR/env.pass2" "${PASS2_FLOWS[@]}" || STATUS=$?
  else
    STATUS=1
  fi
else
  log "step 5 skipped (no index-sensitive flow in this selection)"
fi
```

```bash
# 7. Teardown, unless a flow failed (spec 9.5: on failure everything stays for inspection)
if [ "$STATUS" -eq 0 ]; then
  log "step 7: seed.sh teardown"
  "$E2E_DIR/seed.sh" teardown || log "teardown reported a problem; check $OUT_DIR and the API by hand"
else
  log "step 7 skipped: the run failed, so every inventory and user is left in place (see $OUT_DIR)"
fi
```

Finally replace task 1's closing message, which promised the Maestro passes for this task:

```bash
if [ "$STATUS" -eq 0 ]; then
  log "run $RUN_ID: OK"
else
  log "run $RUN_ID: FAILED (exit $STATUS); everything left in place, see $OUT_DIR"
fi
```

Create `app/e2e/flows/02-register-invite.yaml` — the one flow whose screens all exist after this task (user b joins one inventory, so registration lands on Scan without Inventories):

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
name: 02 register with an invite
---
- launchApp:
    clearState: true
    arguments:
      base_url: ${BASE_URL}
      force_no_index: ${FORCE_NO_INDEX}
- assertVisible:
    id: "signin.root"
- tapOn:
    id: "signin.registerToggle"
- tapOn:
    id: "signin.inviteCode"
- inputText: ${E2E_INVITE_CODE_B}
- hideKeyboard
- assertVisible:
    id: "signin.invitePreview"
- tapOn:
    id: "signin.email"
- inputText: ${E2E_EMAIL_B}
- tapOn:
    id: "signin.password"
- inputText: ${E2E_PASSWORD}
- tapOn:
    id: "signin.displayName"
- inputText: "e2e user b"
- hideKeyboard
- tapOn:
    id: "signin.register"
- assertVisible:
    id: "scan.root"
- assertVisible:
    id: "scan.state"
    text: "Idle"
```

```bash
chmod +x app/e2e/seed.sh
grep -c 'leaveApksInstalledAfterRun=true' app/e2e/run.sh
shellcheck app/e2e/seed.sh app/e2e/run.sh || true
git add app/e2e
git commit -m "chore(app): e2e seeding, runner steps 2-5 and 7, and the register flow"
```

Expected: `1` from the `grep` — without it step 4 has no app to launch. `shellcheck` is advisory here (the delivery plan's hooks do not run it on `app/e2e`), but fix anything it calls an error.

- [ ] **Step 14: Gate**

The gate of the task index, executed and pasted into the PR description. First the unit half:

```bash
cd app
./gradlew --no-daemon ktlintCheck detekt :shared:testDebugUnitTest :androidApp:testDebugUnitTest
grep -ho 'testsuite name="[^"]*" tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/*.xml | sort
cd ..
```

Expected: `BUILD SUCCESSFUL`; one line per suite, among them `FakeTaldroServerTest` 6, `TokenStoreTest` 5, `SessionTest` 17 and `SignInViewModelTest` 8, and `failures="0"` on every line.

Then the flow, against staging, from a clean emulator:

```bash
set -a; . .env.e2e; set +a
app/e2e/run.sh --flows 02
```

Expected, in order: `step 2` installing the debug APK and `SmokeTest` green (1 test, 0 failures — a cleared launch opens SignIn); `step 3` writing `app/e2e/out/<RUN_ID>/env.pass1`; `step 4` `1/1 Flow Passed` for `02-register-invite.yaml`; `step 5 skipped`; `step 6` collecting; `step 7: seed.sh teardown` then `run <RUN_ID>: OK`. If step 4 fails on `launchApp` with the app not installed, step 2 lost the `leaveApksInstalledAfterRun` property. Confirm the teardown left nothing (spec 9.5 step 7):

```bash
RUN_ID_DONE="$(ls app/e2e/out | tail -1)"
curl -sS -H "Authorization: Bearer $TALDRO_E2E_SEED_TOKEN" "$TALDRO_E2E_BASE_URL/api/v1/inventories" |
  jq -r '.[].name' | grep -c "^e2e-" || echo "no e2e-* inventories left"
curl -sS -X POST -H 'Content-Type: application/json' \
  -d "{\"email\":\"e2e-$RUN_ID_DONE-b@taldro.test\",\"password\":\"e2e-correct-horse\",\"token_name\":\"check\"}" \
  -o /dev/null -w '%{http_code}\n' "$TALDRO_E2E_BASE_URL/api/v1/auth/login"
```

Expected: `no e2e-* inventories left` (or only inventories from another developer's run in progress — never one named `e2e-$RUN_ID_DONE*`), and `401` for user b, whose account the teardown deleted.

Open the PR:

```bash
git push -u origin app-03-session-signin
gh pr create --title "feat(app): session, token storage, SignIn and the first Maestro flow" --body-file - <<EOF
## What
Task 3 of docs/superpowers/plans/2026-09-11-taldro-app: \`StoredSession\`, \`TokenStore\` with the AndroidKeyStore
AES-GCM envelope over DataStore, \`ActiveInventory\`, \`SessionParts\` (every part null), \`SessionCommand\` on the
unlimited channel built first in \`AppGraph\`, \`Session\` in its final signature (restore, signIn,
selectInventory(summary), refreshInventories, signOut, the 11.4 wipe order, null parts skipped), \`SignOutReason\`,
\`SessionNotice\`, \`AppClock\`; \`Routes\`, \`Navigator\`, \`TaldroNavHost\` and the SignIn/Main graph switch with
\`AppGraph.boot()\`; \`SignInViewModel\` and \`SignInScreen\` (login, register with an optional code, debounced invite
preview, base URL); \`AccountRepository\`; \`FakeTaldroServer\`'s handler on \`Dispatchers.Unconfined\`, so
\`advanceUntilIdle()\` waits for the fake's answers, and \`TestGraph\` with \`forceNoIndex = true\` by default;
\`app/e2e/seed.sh\` (every call waits out a 503 per its Retry-After), \`run.sh\` step 2 keeping the APKs installed
after the connected run plus steps 3-5 and 7, \`02-register-invite.yaml\`.

## Verified
- \`:shared:testDebugUnitTest\` — FakeTaldroServerTest 6 (two new: \`advanceUntilIdle()\` returns with the answer,
  a gate still holds), TokenStoreTest 5 (Robolectric round trip, fresh IV, clear, decrypt failure, tokenless
  record), SessionTest 17, SignInViewModelTest 8; 0 failures
- \`ktlintCheck detekt :shared:compileCommonMainKotlinMetadata :shared:compileKotlinIosArm64
  :shared:compileKotlinIosSimulatorArm64 :androidApp:verifyReleaseManifest\` — BUILD SUCCESSFUL
- \`app/e2e/run.sh --flows 02\` RUN_ID ${RUN_ID_DONE} against staging: SmokeTest 1/0, \`02-register-invite\`
  1/1 Flow Passed, teardown left no \`e2e-*\` inventory and user b's login now answers 401
  (screenshots: app/e2e/out/${RUN_ID_DONE}/maestro-pass1/)

## Left out
\`selectInventory(id)\`, \`onInventoryGone\` and the \`SwitchInventory\` handler (task 4, which also widens
\`ListCachePart\`); the Inventories destination, so \`Restored(activeSelected = false)\` opens Scan for now;
the QR poster \`qr/<RUN_ID>.png\` (task 12 renders it from \`E2E_TAG_QR\`, which \`seed.sh\` already exports); the
physical NFC read path stays untested.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: the `app` job green on the PR. That command is CLAUDE.md's merge gate. The task is done when it is.

## Plan defects found

1. **`SessionParts` cannot be typed as spec 6.2 types it.** Spec 6.2 declares
   `SessionParts(pipeline: ScanPipeline?, tape: Tape?, itemCache: ItemCache?, listCache: ListCache?, index: TagIndex?,
   images: ImageLoader?, scanner: TagScanner?)`, and not one of those seven types exists before task 4. This task
   declares the one-method seams `PipelinePart`, `ClearablePart`, `IndexPart`, `ListCachePart`, `ImageCachePart` and
   `ScannerPart` — the names `04-inventories.md` and the README's `auth` block use, so tasks 3 and 4 agree — keeps the
   field names and order, and lets task 4 widen `ListCachePart` with `put`, the only seam that ever grows. Spec 6.2
   should carry the seams too; tasks 5, 6 and 7 implement the matching seam on `TagScanner`,
   `ItemCache`/`TagIndex`/the Coil holder, and `ScanPipeline`/`Tape` respectively.
2. **`scan/ScannedTag.kt` and `scan/ScanSource.kt` move from task 5 to task 3.** `SessionCommand.SwitchInventory`
   carries a `ScannedTag?` and `PipelinePart.submit` takes one, so both files must exist before `SessionParts`
   compiles. They are created here in exactly the shape task 5 needs: `05-scanner-seams.md` lists `ScannedTag.kt`
   under `Modify` (it adds `ScannedTag.companion { nfc(uid, at); uidHex(uid) }`) and both under its `Consumes … from
   task 3`, and the README's File structure row reads `(3)` for the two files.
3. **`Session.selectInventory(summary)` and `clearNotice()` are pulled forward from task 4.** Spec section 13 leaves
   every `selectInventory` to task 4, but SignIn's register path needs the summary variant now: the register response
   carries the joined inventory and 4.2 forbids a fetch for it. `04-inventories.md` lists both under `Produces`; it
   should be reduced to `selectInventory(id)`, `onInventoryGone`, `mustPickInventory` and the `SwitchInventory`
   handler, and the README's `auth` block should mark the summary variant and `clearNotice()` as task 3's.
4. **`AppGraph` grows `launchBaseUrl` and `boot()`, which the README's `di` block does not list.** Spec 9.3 gives the
   `base_url` extra a rule ("if it differs from the stored session's base URL the session is wiped") and no home; this
   task puts it in `AppGraph.boot()`, which also applies the stored origin, calls `Session.restore()` once per process
   and keeps the result in `bootResult`, which every later call answers again. Both are additive and `launchBaseUrl`
   is trailing with a default, so later tasks using named arguments still compile, and the README's `di` block lists
   `launchBaseUrl`, `boot()` and `bootResult`.
5. **`deviceModel()` lives in `platform/DeviceModel.kt`, not in task 5's `SystemSettings.kt`.** `SystemSettings.kt` is
   a file task 5 creates for `openNfcSystemSettings()` / `openAppSystemSettings()`; SignIn needs the device name in
   task 3. Splitting it into its own file keeps task 5 from having to exist first and keeps the file-per-seam shape of
   `platform/`; the README's File structure and platform block name `platform/DeviceModel.kt` (3), and task 5
   declares nothing for it.
6. **Signing in depends on the anonymous form of `TaldroClient.call`.** Spec 6.1 and 11.4 make `call {}` return
   `Err(Unauthorized)` with no request when `token()` is null, and API section 7 marks `POST /auth/login`,
   `POST /auth/register` and `GET /invites/{code}` `Auth: none` — so without an anonymous form nobody can ever sign
   in. Task 2 ships it as `client.call(auth = false) { … }`, which runs the operation on a second Ktor client over the
   same engine whose token is always null; `04-inventories.md` uses the same spelling and the README's `net` block
   carries the signature. Step 1 verifies the spelling before anything is written.
7. **No Gradle command in a fresh worktree can find the Android SDK.** `ANDROID_HOME` and `ANDROID_SDK_ROOT` are
   exported by no shell profile on this machine, and `app/local.properties` is gitignored, so every `git worktree add`
   produces a tree in which AGP fails with *SDK location not found* — which would silently turn step 4's TDD check
   into a false negative. Step 1 writes the file, as the plan's "Conventions for every task" requires of every task
   that runs Gradle.
8. **`TestGraph` owns its scope.** This task builds `CoroutineScope(SupervisorJob() + dispatcher)` with a `close()`
   rather than borrowing a `TestScope`'s `backgroundScope` (that scope belongs to a `TestScope` the harness does not
   own, and the graph outlives single tests), and adds the `launchBaseUrl` parameter for `boot()`'s two cases. The
   README's harness block declares the same object, so tasks 4-14 build it.
9. **`AccountRepository.previewInvite` and task 4's `InventoryRepository.previewInvite` are the same call.** Both are
   `GET /invites/{code}`, unauthenticated. SignIn needs it in task 3 and `InventoryRepository` does not exist yet, so
   it lands here; the README's `repo` block records the duplication as deliberate, so no third copy appears in
   task 13.
10. **A decrypt failure clears the stored record.** Spec 6.2 says only "a decrypt failure … reads as no session", and
    the README's `FakeTokenStore.failReads` does exactly that. `AndroidTokenStore.read()` goes one step further and
    deletes the unopenable blob, which `aDecryptFailureReadsAsNoSessionAndClearsTheRecord` asserts; spec 6.2 and the
    README should say "reads as no session and clears the record", or that assertion should go.
11. **`SessionParts` reaches detekt's `constructorThreshold` as well as `AppGraph`.** Spec 6.2 fixes seven constructor
    parameters for `SessionParts` — exactly the threshold of 7, which detekt reports at 7 and above — and it is not a
    data class, so step 11's `detekt` fails without `@Suppress("LongParameterList")`. This task gives it the same
    one-line-reason suppression as `AppGraph`; the README's `auth` block and its list of the constructors that carry
    the suppression should name `SessionParts` too.
12. **`connectedDebugAndroidTest` uninstalls the app it tested, and `run.sh` runs Maestro right after it.** AGP 8.13
    runs connected tests through UTP, which uninstalls the test APK and the tested APK once the run is over unless
    `android.injected.androidTest.leaveApksInstalledAfterRun` is true, and it is false by default
    (`BooleanOption.ANDROID_TEST_LEAVE_APKS_INSTALLED_AFTER_RUN`; UTP's installer config takes `uninstallAfterTest` as
    its negation). Task 1 wrote step 2 before any flow existed, so it leaves the emulator without
    `com.taldro.app.debug` and the first `launchApp` of pass 1 fails. Step 13 puts the property on step 2: it belongs
    in the first task that runs a flow, which is this one, and every flow tasks 4–13 add would hit the same failure
    otherwise. `14-e2e-audit.md`'s final `run.sh` carries the same line (its plan defect 9), so nothing between here
    and task 14 has to add it again.
