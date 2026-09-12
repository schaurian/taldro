# Task 4: Inventories, list cache, role gating, inventory-gone rule, sign-in subflow

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/cache/Bounded.kt`, `cache/Cached.kt`, `cache/ListCache.kt` (also holds `object ListKeys`)
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Role.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/repo/InventoryRepository.kt`
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt`, `ui/screens/InventoriesScreen.kt`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionParts.kt` (one seam only: `ListCachePart` gains the `put` and the `clear(except)` the session needs; the `SessionParts` constructor and task 3's other five seams are untouched), `auth/Session.kt` (`selectInventory` ×2, `onInventoryGone`, the command handler, `refreshInventories`, `mustPickInventory`; the file is given whole), `di/AppGraph.kt` (`stateDispatcher`, `listCache`, `inventories`, `SessionParts(listCache = …)`), `ui/TestTags.kt` (Inventories and chip tags), `ui/screens/ScanScreen.kt` (inventory chip, notice line), `ui/nav/TaldroNavHost.kt` (`InventoriesRoute`, the pick-an-inventory navigation), `app/shared/build.gradle.kts` (the `kotlinx.coroutines.ExperimentalCoroutinesApi` opt-in)
- Modify: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt` (`stateDispatcher`, `lists`, `inventories` shortcuts)
- Create: `app/e2e/flows/subflows/sign-in.yaml`, `app/e2e/flows/01-login.yaml`, `app/e2e/flows/03-create-inventory.yaml`
- Modify (repository tooling, in commits of its own, per the README's commit convention): `app/e2e/run.sh` (step 2's `leaveApksInstalledAfterRun` property — **only if task 3 merged without it**; its own first commit, step 1a), `.github/workflows/ci.yml` and `.mise.toml` (the `app` job and `app:check` both compile the instrumented tests; one commit, step 15a)
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt` (+ canned `InventorySummary` / `UserDto` / `InvitePreview` bodies for the task-2 `FakeTaldroServer`), `cache/ListCacheTest.kt`, `auth/RoleTest.kt` (+), `repo/InventoryRepositoryTest.kt` (+), `vm/InventoriesViewModelTest.kt`, `auth/SessionTest.kt` (extended)

**Interfaces:**
- Consumes (task 2, `net`): `TaldroClient` — `call { … }` over `GeneratedApis` (`inventories: InventoriesApi` with `listInventories()` / `createInventory(InventoryWrite)` — operation ids `list_inventories` / `create_inventory` on `main`; `invites: InvitesApi` with `previewInvite(code)` / `acceptInvite(code)`; `members: MembersApi` with `removeMember(inv, user)` — the generated names win where they differ), `call`'s anonymous form for `GET /invites/{code}` (written here as `client.call(auth = false) { … }`, the spelling task 2 fixed for login and register), `json`, `onUnauthorized`; `ApiResult.Ok/Err`, `map`, `onOk`, `onErr`; `TaldroError.NotFound(resource, …)`, `LastOwner`, `InviteExpired`, `Validation`, `Network`, `Timeout`, `Unauthorized`, `code`; `ErrorParser.RESOURCE_INVENTORY == "inventory"` (the literal `api/src/inventories/model.rs` emits); `BaseUrl`; generated models in `com.taldro.app.api.generated.models` (the apis are in `…generated.apis`): `InventorySummary` (fields `id`, `name`, `role`, `itemCount: Long`, `createdAt`, `updatedAt`; `role` is the generated enum with a `value` string), `InventoryWrite(name)`, `InvitePreview(inventoryName, role)`, `UserDto` (the API's struct name, pinned in the README's Global Constraints; task 3 already records and uses it in `Session.signIn` and `SessionTest`). The client's `HttpRequestRetry` retries a **GET** once on a transport failure, so a GET that must fail on the network is registered with `failNetwork(…, times = 2)`. Task-2 `FakeTaldroServer`: `engine`, `requests` (`Recorded.path` drops `/api/v1` and keeps its leading slash, `/inventories`), `clearRequests()`, `respond(method, path, status, body)`, `fail(method, pathPrefix, status, code, message, details, times)`, `failNetwork(method, pathPrefix, times)` — registrations match with or without the leading slash; task 3 runs its `MockEngine` on `Dispatchers.Unconfined`, so `advanceUntilIdle()` returns with the fake's answer in hand (task 3 step 3). `mise run app:client` (regenerates the client from `api/openapi.json`).
- Consumes (task 3, `auth`, `ui.nav`, `fake`, `platform`): `StoredSession`, `TokenStore`, `ActiveInventory` (`current`, `id`, `gone`, `reportGone`, `internal set`), `SessionCommand.SwitchInventory(inventoryId, resubmit: ScannedTag?)`, `InventoryGone`, `SignOutReason`, `SessionNotice`, `RestoreResult`, `Session`'s constructor `(store, client, activeInventory, parts, commands, scope)` and task 3's body of it (`restore`, `signIn`, `selectInventory(summary)`, `signOut` over the private `wipe(reason)` of 11.4, `clearNotice`), the seams `PipelinePart`, `ClearablePart`, `IndexPart`, `ListCachePart { clear() }`, `ImageCachePart { clearAll() }`, `ScannerPart`; `AccountRepository(client)` with `me()` and `logout()`; `Navigator` (`openInventories()`, `popToScan()`, `onEntryChanged(entry)`), `Routes` (`ScanRoute`, `InventoriesRoute`), `MainNavHost(graph)` with its `currentBackStackEntryAsState()` → `navigator.onEntryChanged(entry)` wiring; `AppClock`, `SystemClock`; `FakeClock`, `FakeTokenStore`, `TestGraph(server, clock, tokenStore, scheduler, forceNoIndex = true, launchBaseUrl)` with `dispatcher`, `scope`, `graph`, `session`, `active`, `account`, `close()`; `SessionTest`'s `Recorder`, `RecStore`, `RecLists`, `recordingParts`, `sessionOver`, `calls()`, `userJson()`, `inventoriesJson(vararg Pair)`, `summary(id, name)`, `stored`, `user`, `base`, `t` and its `selectInventoryClearsTheIndexAndLaunchesTheRebuild`; `AppGraph(engine, tokenStore, clock, scope, debug, forceNoIndex, launchBaseUrl = null)` as task 3 left it (`@Suppress("LongParameterList")`, `private val tokenStore`, `val clock`, `private val launchBaseUrl`, `boot()`, `bootResult`, `navigatorFactory`); `Tags` with `all`; `ScanScreen(debug, modifier)`; `ScannedTag` (declared by task 3 for `SessionCommand`).
- Produces:
  - `cache`: `class Bounded<K, V>(val capacity: Int)` — `get`, `put`, `remove`, `clear`, `snapshot()`, `size`; `data class Cached<T>(value, fetchedAt: Instant, stale: Boolean)`; `class ListCache(dispatcher: CoroutineDispatcher, val capacity: Int = 32, clock: AppClock = SystemClock) : ListCachePart` — `fun <T> flow(key, ttl, fetch): Flow<Cached<T>>`, `invalidate(prefix)`, `clear(except: String? = null)`, `fun <T> put(key, value, ttl = ListKeys.ttlOf(key))`, `fun <T> peek(key): Cached<T>?`, `keys(): Set<String>`; `object ListKeys { INVENTORIES; CHILDREN; TRASH; children(parentId); INVENTORIES_TTL = 10.minutes; CHILDREN_TTL = 30.seconds; TRASH_TTL = Duration.ZERO; ttlOf(key) }`.
  - `auth`: `enum class Role(val wire) { VIEWER, EDITOR, OWNER; canEdit; isOwner; companion fromWire(wire) }`, `fun InventorySummary.role(): Role`, `val InventorySummary?.canEdit: Boolean`, `val InventorySummary?.isOwner: Boolean`; `SessionParts` exactly as task 3 ships it — the same constructor `(pipeline: PipelinePart?, tape: ClearablePart?, itemCache: ClearablePart?, listCache: ListCachePart?, index: IndexPart?, images: ImageCachePart?, scanner: ScannerPart?)` and the same six seam names (spec 6.2: "the constructor never changes"). The one seam this task widens is `interface ListCachePart { fun clear(except: String? = null); fun <T> put(key: String, value: T, ttl: Duration = ListKeys.ttlOf(key)) }` — `put` is how `Session.refreshInventories` replaces the `inventories` entry, and `clear(except = ListKeys.INVENTORIES)` is a selection's step 3, which keeps that per-account entry (6.2) — with `class ListCache : ListCachePart`; task 3's `RecLists` recorder in `SessionTest` gains the matching overrides (step 5) and the five other recorders are untouched; `Session` complete: `selectInventory(id)`, `selectInventory(summary)`, `onInventoryGone(id)`, `refreshInventories(): ApiResult<List<InventorySummary>>`, `indexRebuild`, `mustPickInventory: StateFlow<Boolean>` (true while the signed-in user must choose: nothing is active and there is not exactly one inventory to select automatically; set by `restore()`, by the refresh that follows a login and by `onInventoryGone` with zero or several left, cleared by a selection and by sign-out), `clearNotice()`, the `SwitchInventory` handler.
  - `repo`: `class InventoryRepository(client, lists, active)` — `list()`, `create(name)`, `previewInvite(code)`, `acceptInvite(code)`, `leave(userId)`; `internal fun List<InventorySummary>.upsert(summary)`.
  - `vm`: `class InventoriesViewModel(session, repo, active, scope: CoroutineScope? = null) : ViewModel()` — `uiState: StateFlow<InventoriesUiState>`, `events: SharedFlow<InventoriesEvent>`, `refresh()`, `select(id)`, `toggleCreate()`, `setCreateName(s)`, `create()`, `toggleJoin()`, `setJoinCode(s)`, `join()`, `dismissReason()`; `data class InventoriesUiState`, `sealed interface InventoriesEvent { Selected }`.
  - `ui`: `@Composable fun InventoriesScreen(vm, canGoBack, onDone, modifier)`; `ScanScreen(debug, active, notice, onInventoryChip, onDismissNotice, modifier)`; `MainNavHost(graph)` in `ui/nav/TaldroNavHost.kt` composing `ScanRoute` and `InventoriesRoute` and keeping Inventories on top while `Session.mustPickInventory` is true; `Tags.SCAN_INVENTORY_CHIP`, `SCAN_NOTICE`, `INVENTORIES_*` (the reason line's Dismiss is `INVENTORIES_REASON_DISMISS`), `Tags.inventoriesRow(id)`.
  - `di`: `AppGraph(engine, tokenStore, clock, scope, debug, forceNoIndex, launchBaseUrl = null, stateDispatcher = Dispatchers.Default.limitedParallelism(1))` — task 3's parameters in task 3's order, with `stateDispatcher` added last and defaulted — plus `stateDispatcher`, `listCache`, `inventories` and `fun inventoriesViewModel()`.
  - `e2e`: `flows/subflows/sign-in.yaml` (used by every later flow), `01-login.yaml`, `03-create-inventory.yaml`.

- [ ] **Step 1: Worktree, SDK location, and the names task 2 generated**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-04-inventories -b app-04-inventories origin/main
cd .claude/worktrees/app-04-inventories
```

`app/local.properties` is per machine and gitignored (`/app/local.properties`), so this fresh worktree has none, and `ANDROID_HOME` / `ANDROID_SDK_ROOT` are exported by no shell profile on this machine (verified 2026-09-11). Without one of the two, AGP fails at configuration with *SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local.properties file*. Write it before the first `./gradlew` line, exactly as task 1 step 1 does:

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
test -x "$ANDROID_HOME/platform-tools/adb" || { echo "no Android SDK at $ANDROID_HOME"; exit 1; }
printf 'sdk.dir=%s\n' "$ANDROID_HOME" > app/local.properties
git check-ignore -v app/local.properties
```

Expected: `sdk.dir=/home/schaurian/Android/Sdk` written and `.gitignore:<n>:/app/local.properties	app/local.properties` — it is never committed. (`.mise.toml` `[env] ANDROID_HOME` from task 1 covers `mise run app:*`; this covers a bare `./gradlew` from `app/`, which every step below uses. Every SDK binary in this file is addressed through `$ANDROID_HOME`, never bare.)

Confirm tasks 1–3 are green and that the generated names this task consumes are the ones on `main`:

```bash
cd app && ./gradlew --no-daemon :shared:testDebugUnitTest && cd ..
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
grep -rhoE 'class (InventoriesApi|InvitesApi|MembersApi)\b' "$GEN" | sort -u
grep -rhoE 'suspend fun (listInventories|createInventory|previewInvite|acceptInvite|removeMember)\(' "$GEN" | sort -u
grep -rhoE '(data )?class (InventorySummary|InventoryWrite|InvitePreview|UserDto)\b' "$GEN" | sort -u
grep -rhoE 'val itemCount: kotlin\.[A-Za-z]+' "$GEN" | sort -u
grep -rn 'package com.taldro.app.api.generated' "$GEN" | head -2
```

Expected: `BUILD SUCCESSFUL` — tasks 1–3 are on `main` and green before anything here is written; the three `*Api` classes, the five operations and the four models each once; `val itemCount: kotlin.Long` (`item_count` is `i64` in the API, api plan `03-auth.md:494`), and the package line the generator emitted, `package com.taldro.app.api.generated.models`. Every generated model import in this file is written `com.taldro.app.api.generated.models.<Name>` (the apis live in `…generated.apis`, which only `TaldroClient` imports) — the generated layout wins (Global Constraints). If `api/openapi.json` changed since task 3, run `mise run app:client` first and commit the diff as `chore(app): regenerate client from api/openapi.json`.

- [ ] **Step 1a: `run.sh` step 2 keeps the app installed — only if task 3 did not land it**

AGP 8.13 runs the connected tests through UTP, which uninstalls the test APK **and the app it tested** when the run
is over unless `android.injected.androidTest.leaveApksInstalledAfterRun` is true; the option's default is false
(`BooleanOption.ANDROID_TEST_LEAVE_APKS_INSTALLED_AFTER_RUN`, whose value UTP's installer config takes as the
negation of `uninstallAfterTest`). `run.sh` step 2 installs the debug APK and runs the instrumented tests, and the
Maestro passes in steps 4 and 5 launch that installed app, so without the property `com.taldro.app.debug` is gone by
the time step 4 runs and this task's gate — `--flows 01,03` — fails on the first `launchApp` of `01-login.yaml`.
Task 3 owns the line and its brief carries it. Check what actually merged:

```bash
grep -c 'leaveApksInstalledAfterRun' app/e2e/run.sh || true
```

Expected: `1` — task 3 landed it, there is nothing to do here, go to step 2. **If it prints `0`, the rest of this
step is this task's first commit**, before anything else is written.

Replace the step 2 block in `app/e2e/run.sh` — its comment included, whichever of the two shapes is there — with:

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

```bash
bash -n app/e2e/run.sh
shellcheck app/e2e/run.sh || true
grep -c 'leaveApksInstalledAfterRun' app/e2e/run.sh
git add app/e2e/run.sh
git commit -m "fix(app): keep the debug APK installed for the Maestro passes"
```

Expected: `bash -n` prints nothing, then `1` from the grep. `shellcheck` is advisory here (the delivery plan's hooks
do not run it on `app/e2e`) and is pinned by `.mise.toml`, so `mise install` put it on `PATH`; fix anything it calls
an error. Nothing else in `run.sh` is touched: steps 3–5 and 7 are task 3's and the report is task 14's.

- [ ] **Step 2: Failing tests — canned bodies, `ListCache`, `Role`**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/fake/Bodies.kt`. Task 2's `FakeTaldroServer` answers with canned bodies (the in-memory model arrives in task 6), so every test in this task builds its `InventorySummary` / `UserDto` / `InvitePreview` bodies here and decodes generated models from JSON — no test names a generated constructor parameter. (`UserDto` is the API's struct name, recorded by task 3 and pinned in the README's Global Constraints.)

```kotlin
package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.api.generated.models.UserDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The one Json the fakes decode with: the same leniency as TaldroClient.json. */
val bodyJson: Json = Json { ignoreUnknownKeys = true; explicitNulls = false }

const val BODY_TS = "2026-09-11T00:00:00Z"

fun inventoryJson(id: String, name: String, role: String = "owner", itemCount: Int = 0): JsonObject =
    buildJsonObject {
        put("id", id)
        put("name", name)
        put("role", role)
        put("item_count", itemCount)
        put("created_at", BODY_TS)
        put("updated_at", BODY_TS)
    }

fun inventory(id: String, name: String, role: String = "owner", itemCount: Int = 0): InventorySummary =
    bodyJson.decodeFromString(InventorySummary.serializer(), inventoryJson(id, name, role, itemCount).toString())

fun inventoriesJson(vararg inventories: InventorySummary): JsonArray =
    JsonArray(inventories.map { inventoryJson(it.id, it.name, it.role.value, it.itemCount.toInt()) })

fun userJson(id: String, email: String, displayName: String = email.substringBefore('@')): JsonObject =
    buildJsonObject {
        put("id", id)
        put("email", email)
        put("display_name", displayName)
        put("created_at", BODY_TS)
    }

fun user(id: String, email: String): UserDto =
    bodyJson.decodeFromString(UserDto.serializer(), userJson(id, email).toString())

fun previewJson(inventoryName: String, role: String = "editor"): JsonObject =
    buildJsonObject {
        put("inventory_name", inventoryName)
        put("role", role)
    }

fun preview(inventoryName: String, role: String = "editor"): InvitePreview =
    bodyJson.decodeFromString(InvitePreview.serializer(), previewJson(inventoryName, role).toString())

fun resourceDetails(resource: String): JsonObject = buildJsonObject { put("resource", JsonPrimitive(resource)) }
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/cache/ListCacheTest.kt`:

```kotlin
package com.taldro.app.cache

import com.taldro.app.fake.FakeClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class ListCacheTest {
    @Test
    fun a_miss_fetches_once_and_a_hit_within_ttl_does_not_fetch_again() = runTest {
        val clock = FakeClock()
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
        var fetches = 0

        val first = cache.flow("children:root", 30.seconds) { fetches++; listOf("a", "b") }.toList()
        advanceUntilIdle()
        val second = cache.flow("children:root", 30.seconds) { fetches++; listOf("stale") }.toList()

        assertEquals(1, fetches)
        assertEquals(listOf(Cached(listOf("a", "b"), clock.now(), stale = false)), first)
        assertEquals(listOf(Cached(listOf("a", "b"), clock.now(), stale = false)), second)
    }

    @Test
    fun a_stale_entry_is_emitted_first_and_then_refetched() = runTest {
        val clock = FakeClock()
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
        cache.flow("children:root", 30.seconds) { listOf("old") }.toList()
        advanceUntilIdle()
        val fetchedAt = clock.now()

        clock.advance(31.seconds)
        val emissions = cache.flow("children:root", 30.seconds) { listOf("new") }.toList()
        advanceUntilIdle()

        assertEquals(
            listOf(
                Cached(listOf("old"), fetchedAt, stale = true),
                Cached(listOf("new"), clock.now(), stale = false),
            ),
            emissions,
        )
        assertEquals(listOf("new"), cache.peek<List<String>>("children:root")?.value)
    }

    @Test
    fun a_zero_ttl_always_refetches() = runTest {
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
        var fetches = 0
        cache.flow(ListKeys.TRASH, Duration.ZERO) { fetches++ }.toList()
        advanceUntilIdle()
        val emissions = cache.flow(ListKeys.TRASH, Duration.ZERO) { fetches++ }.toList()
        assertEquals(2, fetches)
        assertEquals(2, emissions.size)
        assertTrue(emissions[0].stale)
        assertFalse(emissions[1].stale)
    }

    @Test
    fun invalidate_removes_every_key_with_the_prefix_and_nothing_else() = runTest {
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
        cache.put(ListKeys.children("a"), 1)
        cache.put(ListKeys.children("b"), 2)
        cache.put(ListKeys.INVENTORIES, 3)
        advanceUntilIdle()

        cache.invalidate(ListKeys.CHILDREN)
        advanceUntilIdle()

        assertEquals(setOf(ListKeys.INVENTORIES), cache.keys())
        assertNull(cache.peek<Int>(ListKeys.children("a")))
        assertEquals(3, cache.peek<Int>(ListKeys.INVENTORIES)?.value)
    }

    @Test
    fun eviction_is_by_write_recency_and_a_read_never_touches_it() = runTest {
        val cache = ListCache(StandardTestDispatcher(testScheduler), capacity = 2, clock = FakeClock())
        cache.put("a", 1)
        cache.put("b", 2)
        advanceUntilIdle()
        // reads of a: pure snapshot reads, they must not make `a` young
        repeat(5) { assertNotNull(cache.peek<Int>("a")) }
        cache.flow("a", 1.minutes) { 99 }.toList()
        cache.put("c", 3)
        advanceUntilIdle()
        assertEquals(setOf("b", "c"), cache.keys(), "the oldest write (a) goes, however often it was read")

        cache.put("b", 20)
        cache.put("d", 4)
        advanceUntilIdle()
        assertEquals(setOf("b", "d"), cache.keys(), "re-writing b made it the newest, so c went")
    }

    @Test
    fun put_replaces_an_entry_and_peek_reports_staleness_from_the_key_ttl() = runTest {
        val clock = FakeClock()
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
        cache.put(ListKeys.INVENTORIES, listOf("x"))
        advanceUntilIdle()
        assertEquals(false, cache.peek<List<String>>(ListKeys.INVENTORIES)?.stale)
        clock.advance(ListKeys.INVENTORIES_TTL)
        assertEquals(true, cache.peek<List<String>>(ListKeys.INVENTORIES)?.stale)
        cache.put(ListKeys.INVENTORIES, listOf("y"))
        advanceUntilIdle()
        assertEquals(
            Cached(listOf("y"), clock.now(), stale = false),
            cache.peek<List<String>>(ListKeys.INVENTORIES),
        )
    }

    @Test
    fun clear_empties_the_cache() = runTest {
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
        cache.put("a", 1)
        cache.put("b", 2)
        advanceUntilIdle()
        cache.clear()
        advanceUntilIdle()
        assertEquals(emptySet(), cache.keys())
    }

    @Test
    fun clear_except_keeps_that_one_entry_as_it_was() = runTest {
        val clock = FakeClock()
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = clock)
        cache.put(ListKeys.INVENTORIES, listOf("x"))
        cache.put(ListKeys.children("a"), 1)
        cache.put(ListKeys.TRASH, 2)
        advanceUntilIdle()
        val fetchedAt = clock.now()
        clock.advance(1.minutes)

        cache.clear(except = ListKeys.INVENTORIES)
        advanceUntilIdle()

        assertEquals(setOf(ListKeys.INVENTORIES), cache.keys())
        assertEquals(
            Cached(listOf("x"), fetchedAt, stale = false),
            cache.peek<List<String>>(ListKeys.INVENTORIES),
            "kept, not stored again: its fetch time stands (6.2 step 3)",
        )
    }

    @Test
    fun mutations_dispatched_in_order_apply_in_order() = runTest {
        val cache = ListCache(StandardTestDispatcher(testScheduler), clock = FakeClock())
        cache.put(ListKeys.INVENTORIES, 1)
        cache.clear()
        cache.put(ListKeys.INVENTORIES, 2)
        advanceUntilIdle()
        assertEquals(2, cache.peek<Int>(ListKeys.INVENTORIES)?.value, "a put dispatched after clear survives it")
    }

    @Test
    fun flow_collected_on_other_threads_while_the_writer_mutates_never_throws_or_loses_an_entry() =
        runTest(timeout = 60.seconds) {
            val writer = Dispatchers.Default.limitedParallelism(1)
            val cache = ListCache(writer, capacity = 10_000, clock = FakeClock())
            val readers = List(4) {
                launch(Dispatchers.Default) {
                    repeat(2_000) { i ->
                        cache.flow("k${i % 50}", 1.minutes) { i }.toList()
                        cache.peek<Int>("k${i % 50}")
                        cache.keys()
                    }
                }
            }
            val writerJob = launch(writer) {
                repeat(2_000) { i ->
                    cache.put("w$i", i)
                    if (i % 10 == 0) cache.invalidate("w${i - 5}")
                }
            }
            joinAll(*readers.toTypedArray(), writerJob)
            withContext(writer) { }   // every dispatched mutation has run once this returns

            val expected = Bounded<String, Int>(10_000)
            repeat(2_000) { i ->
                expected.put("w$i", i)
                if (i % 10 == 0) {
                    expected.snapshot().keys.filter { it.startsWith("w${i - 5}") }.forEach(expected::remove)
                }
            }
            val keys = cache.keys()
            assertEquals(expected.snapshot().keys, keys.filter { it.startsWith("w") }.toSet())
            assertEquals(50, keys.count { it.startsWith("k") })
        }
}
```

Create `app/shared/src/commonTest/kotlin/com/taldro/app/auth/RoleTest.kt`:

```kotlin
package com.taldro.app.auth

import com.taldro.app.fake.inventory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoleTest {
    @Test
    fun wire_values_round_trip_and_an_unknown_role_is_a_viewer() {
        assertEquals(Role.OWNER, Role.fromWire("owner"))
        assertEquals(Role.EDITOR, Role.fromWire("editor"))
        assertEquals(Role.VIEWER, Role.fromWire("viewer"))
        assertEquals(Role.VIEWER, Role.fromWire("superuser"), "anything the app does not know hides every control")
        assertEquals("editor", Role.EDITOR.wire)
    }

    @Test
    fun edit_and_owner_gates() {
        assertTrue(Role.OWNER.canEdit)
        assertTrue(Role.EDITOR.canEdit)
        assertFalse(Role.VIEWER.canEdit)
        assertTrue(Role.OWNER.isOwner)
        assertFalse(Role.EDITOR.isOwner)
    }

    @Test
    fun a_summary_reports_its_role_and_a_missing_summary_can_do_nothing() {
        val editor = inventory("inv-1", "Home", role = "editor")
        assertEquals(Role.EDITOR, editor.role())
        assertTrue(editor.canEdit)
        assertFalse(editor.isOwner)
        val none: com.taldro.app.api.generated.models.InventorySummary? = null
        assertFalse(none.canEdit)
        assertFalse(none.isOwner)
    }
}
```

- [ ] **Step 3: Failing test — `InventoryRepository`**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/repo/InventoryRepositoryTest.kt`. Every case runs the real graph over `FakeTaldroServer`, so the repository, the `ListCache` entry and `ActiveInventory.reportGone` are asserted together (spec 6.6, 6.8):

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.cache.ListKeys
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.inventory
import com.taldro.app.fake.inventoryJson
import com.taldro.app.fake.previewJson
import com.taldro.app.fake.resourceDetails
import com.taldro.app.fake.user
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class InventoryRepositoryTest {
    private val base = "https://staging.api.taldro.com"

    private fun inventories(vararg rows: Pair<String, String>) =
        JsonArray(rows.map { (id, name) -> inventoryJson(id, name) })

    private suspend fun TestGraph.signedIn(): TestGraph {
        session.signIn(base, "tal_new", user("u1", "a@example.com"))
        return this
    }

    private fun TestGraph.lastCall() = server.requests.last().let { "${it.method} ${it.path}" }

    private fun TestGraph.cachedIds() =
        lists.peek<List<InventorySummary>>(ListKeys.INVENTORIES)?.value?.map { it.id }

    @Test
    fun listStoresTheInventoriesEntry() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))

            val result = g.graph.inventories.list()
            advanceUntilIdle()

            assertIs<ApiResult.Ok<List<InventorySummary>>>(result)
            assertEquals(listOf("inv-a"), result.value.map { it.id })
            assertEquals(listOf("inv-a"), g.cachedIds(), "the entry is stored, not invalidated (6.3)")
            g.close()
        }

    @Test
    fun createSendsTheTrimmedNameAndInsertsTheSummaryIntoTheEntry() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))
            g.graph.inventories.list()
            advanceUntilIdle()
            g.server.respond("POST", "/inventories", 201, inventoryJson("inv-n", "New"))

            val created = g.graph.inventories.create("  New  ")
            advanceUntilIdle()

            assertIs<ApiResult.Ok<InventorySummary>>(created)
            assertEquals("inv-n", created.value.id)
            assertEquals("""{"name":"New"}""", g.server.requests.last().body.toString())
            assertEquals(listOf("inv-a", "inv-n"), g.cachedIds())
            g.close()
        }

    @Test
    fun acceptInviteReplacesTheSummaryWithTheSameIdSoJoiningTwiceIsIdempotent() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))
            g.graph.inventories.list()
            advanceUntilIdle()
            g.server.respond("POST", "/invites/ABC123/accept", 200, inventoryJson("inv-a", "A", role = "editor"))

            val joined = g.graph.inventories.acceptInvite(" abc123 ")
            advanceUntilIdle()

            assertIs<ApiResult.Ok<InventorySummary>>(joined)
            assertEquals("inv-a", joined.value.id)
            assertEquals("POST /invites/ABC123/accept", g.lastCall(), "the code is trimmed and upper-cased")
            assertEquals(listOf("inv-a"), g.cachedIds(), "replaced by id, never appended twice")
            assertEquals(listOf("editor"), g.lists.peek<List<InventorySummary>>(ListKeys.INVENTORIES)
                ?.value?.map { it.role.value })
            g.close()
        }

    @Test
    fun previewInviteCarriesNoTokenAndMapsAnExpiredCode() =
        runTest {
            val g = TestGraph(scheduler = testScheduler) // never signed in: the preview is the one anonymous call
            g.server.respond("GET", "/invites/ABC123", 200, previewJson("Home"))

            val ok = g.graph.inventories.previewInvite("abc123")

            assertIs<ApiResult.Ok<InvitePreview>>(ok)
            assertEquals("Home", ok.value.inventoryName)
            assertEquals(listOf(null), g.server.requests.map { it.bearer })

            g.server.fail("GET", "/invites/GONE", 410, "invite_expired")
            val expired = g.graph.inventories.previewInvite("gone")

            assertIs<ApiResult.Err>(expired)
            assertIs<TaldroError.InviteExpired>(expired.error)
            assertEquals("invite_expired", expired.error.code)
            g.close()
        }

    @Test
    fun leaveSendsTheCallersOwnIdAndMapsLastOwner() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            g.session.selectInventory(inventory("inv-a", "A"))
            advanceUntilIdle()
            g.server.fail(
                method = "DELETE",
                pathPrefix = "/inventories/inv-a/members/u1",
                status = 409,
                code = "last_owner",
                details = buildJsonObject { put("inventory_ids", buildJsonArray { add("inv-a") }) },
            )

            val result = g.graph.inventories.leave("u1")

            assertIs<ApiResult.Err>(result)
            val error = assertIs<TaldroError.LastOwner>(result.error)
            assertEquals(listOf("inv-a"), error.inventoryIds)
            assertEquals("DELETE /inventories/inv-a/members/u1", g.lastCall())
            g.close()
        }

    @Test
    fun a404NamingTheInventoryIsReportedThroughActiveInventory() =
        runTest {
            val g = TestGraph(scheduler = testScheduler).signedIn()
            // Phase one of 6.8 refetches and still sees it, so the rule stops there and this test observes
            // only what the repository reported.
            g.server.respond("GET", "/inventories", 200, inventories("inv-a" to "A"))
            g.session.selectInventory(inventory("inv-a", "A"))
            advanceUntilIdle()
            val reported = mutableListOf<String>()
            g.scope.launch { g.active.gone.collect { reported += it } }
            advanceUntilIdle()
            g.server.fail(
                method = "DELETE",
                pathPrefix = "/inventories/inv-a/members/u1",
                status = 404,
                code = "not_found",
                details = resourceDetails("inventory"),
            )

            g.graph.inventories.leave("u1")
            advanceUntilIdle()

            assertEquals(listOf("inv-a"), reported)
            assertEquals("inv-a", g.session.active.value?.id, "still listed, so 6.8 phase one stops")
            g.close()
        }
}
```

- [ ] **Step 4: Failing test — `InventoriesViewModel`**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/InventoriesViewModelTest.kt` — the five cases the README task index names (create, join by the returned `id`, switch, empty, reason) plus the list, the refresh error and the expired code. Two rules these tests follow. **`advanceUntilIdle()` is a barrier for the fake** (task 3 step 3): its `MockEngine` runs on `Dispatchers.Unconfined`, so a call the view model or the session launched on the test dispatcher has been answered when the pump returns; the tests still name the state a call ends in (`awaitUi`, `state.first { … }`), which returns at once when the pump got there. It also advances virtual time through every timer the code armed, which is how `setJoinCode`'s 400 ms debounce fires inside `awaitUi`; no case here needs a timer *not* to fire. And **`advanceUntilIdle()` stops as soon as only `backgroundScope` work is left** (kotlinx-coroutines-test runs until no *foreground* task remains), so the view model and every collector a test pumps for run on the graph's scope, `g.scope`, which `g.close()` cancels:

```kotlin
package com.taldro.app.vm

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.SessionNotice
import com.taldro.app.cache.ListKeys
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.inventory
import com.taldro.app.fake.inventoryJson
import com.taldro.app.fake.previewJson
import com.taldro.app.fake.user
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InventoriesViewModelTest {
    private val base = "https://staging.api.taldro.com"

    private fun inventories(vararg rows: Pair<String, String>) =
        JsonArray(rows.map { (id, name) -> inventoryJson(id, name) })

    /**
     * Runs what is queued — the launched call goes to the fake and back inside the pump (task 3 step 3) — then
     * reads the ui state the case waits for, [done], and runs whatever is left: the `combine` collector and the
     * events.
     */
    private suspend fun TestScope.awaitUi(
        vm: InventoriesViewModel,
        done: (InventoriesUiState) -> Boolean,
    ) {
        advanceUntilIdle()
        vm.uiState.first(done)
        advanceUntilIdle()
    }

    /** A signed-in graph whose GET /inventories answers `rows`, plus the view model over it. */
    private suspend fun TestScope.viewModelOver(
        g: TestGraph,
        vararg rows: Pair<String, String>,
    ): InventoriesViewModel {
        g.server.respond("GET", "/inventories", 200, inventories(*rows))
        g.session.signIn(base, "tal_new", user("u1", "a@example.com"))
        val vm = InventoriesViewModel(g.session, g.graph.inventories, g.active, scope = g.scope)
        awaitUi(vm) { !it.loading } // the init refresh
        return vm
    }

    private fun events(
        g: TestGraph,
        vm: InventoriesViewModel,
    ): List<InventoriesEvent> {
        val seen = mutableListOf<InventoriesEvent>()
        g.scope.launch { vm.events.collect { seen += it } }
        return seen
    }

    @Test
    fun theListRendersEveryInventoryAndMarksTheActiveOne() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A", "inv-b" to "B")

            assertEquals(listOf("inv-a", "inv-b"), vm.uiState.value.inventories.map { it.id })
            assertNull(vm.uiState.value.activeId)

            g.session.selectInventory("inv-b")
            advanceUntilIdle()

            assertEquals("inv-b", vm.uiState.value.activeId)
            assertTrue(vm.uiState.value.canGoBack, "Back is enabled once an inventory is active (4.2)")
            g.close()
        }

    @Test
    fun anEmptyListShowsTheEmptyStateAndKeepsBackDisabled() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g)

            assertEquals(emptyList(), vm.uiState.value.inventories)
            assertTrue(vm.uiState.value.empty)
            assertTrue(!vm.uiState.value.canGoBack, "the app cannot run without one (4.2)")
            g.close()
        }

    @Test
    fun refreshSurfacesTheErrorCodeAndClearsItOnTheNextSuccess() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            // A GET is retried once on a transport failure, so both attempts have to fail.
            g.server.failNetwork("GET", "/inventories", times = 2)

            vm.refresh()
            awaitUi(vm) { !it.loading }

            assertEquals("network", vm.uiState.value.error?.code)
            assertEquals(
                listOf("inv-a"),
                vm.uiState.value.inventories.map { it.id },
                "the stale list stays on screen (6.3)",
            )

            vm.refresh()
            awaitUi(vm) { !it.loading }

            assertNull(vm.uiState.value.error)
            g.close()
        }

    @Test
    fun createSelectsTheNewInventoryAndEmitsSelected() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            val seen = events(g, vm)
            g.server.respond("POST", "/inventories", 201, inventoryJson("inv-n", "Garage"))

            vm.toggleCreate()
            vm.setCreateName("Garage")
            vm.create()
            awaitUi(vm) { !it.busy }

            assertEquals("inv-n", g.session.active.value?.id, "the created inventory becomes active (flow 03)")
            assertEquals(listOf("inv-a", "inv-n"), vm.uiState.value.inventories.map { it.id })
            assertEquals(listOf(InventoriesEvent.Selected), seen)
            assertEquals("", vm.uiState.value.createName)
            assertTrue(!vm.uiState.value.creating)
            g.close()
        }

    @Test
    fun joinPreviewsTheCodeAndSelectsTheInventoryTheServerReturned() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            val seen = events(g, vm)
            g.server.respond("GET", "/invites/ABC123", 200, previewJson("Shed", role = "editor"))
            // The accept response names an inventory the list does not have: the id is what identifies it (4.2).
            g.server.respond("POST", "/invites/ABC123/accept", 200, inventoryJson("inv-s", "Shed", role = "editor"))

            vm.toggleJoin()
            vm.setJoinCode("abc123")
            awaitUi(vm) { it.preview != null || it.error != null }

            assertEquals("Shed", vm.uiState.value.preview?.inventoryName)

            vm.join()
            awaitUi(vm) { !it.busy }

            assertEquals("inv-s", g.session.active.value?.id)
            assertEquals(listOf("inv-a", "inv-s"), g.session.inventories.value.map { it.id })
            assertEquals(
                listOf("inv-a", "inv-s"),
                g.lists.peek<List<InventorySummary>>(ListKeys.INVENTORIES)?.value?.map { it.id },
                "the accept response went into the entry, and the selection kept it (6.2 step 3)",
            )
            assertEquals(listOf(InventoriesEvent.Selected), seen)
            assertEquals(
                listOf("GET /inventories", "GET /invites/ABC123", "POST /invites/ABC123/accept"),
                g.server.requests.map { "${it.method} ${it.path}" },
                "no GET /inventories after the accept: the summary variant needs no fetch (6.2)",
            )
            g.close()
        }

    @Test
    fun anExpiredCodeRendersInlineAndJoinDoesNothing() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A")
            g.server.fail("GET", "/invites/GONE", 410, "invite_expired")

            vm.toggleJoin()
            vm.setJoinCode("gone")
            awaitUi(vm) { it.preview != null || it.error != null }

            assertNull(vm.uiState.value.preview)
            assertEquals("invite_expired", vm.uiState.value.error?.code)

            g.server.fail("POST", "/invites/GONE/accept", 410, "invite_expired")
            vm.join()
            awaitUi(vm) { !it.busy }

            assertNull(g.session.active.value)
            assertEquals("invite_expired", vm.uiState.value.error?.code)
            g.close()
        }

    @Test
    fun selectSwitchesTheActiveInventoryAndEmitsSelected() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-a" to "A", "inv-b" to "B")
            val seen = events(g, vm)

            vm.select("inv-b")
            advanceUntilIdle()

            assertEquals("inv-b", g.session.active.value?.id)
            assertEquals(listOf(InventoriesEvent.Selected), seen)
            g.close()
        }

    @Test
    fun theReasonLineRendersAccessLostUntilItIsDismissed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = viewModelOver(g, "inv-b" to "B")
            g.session.selectInventory(inventory("inv-a", "A")) // the summary variant: no fetch (6.2)
            advanceUntilIdle()

            g.active.reportGone("inv-a")
            // 6.8 refetches before it wipes, so the end state is awaited, not pumped for.
            g.session.active.first { it?.id == "inv-b" }
            advanceUntilIdle()

            assertEquals(SessionNotice.AccessLost("A"), g.session.notice.value)
            assertEquals("You no longer have access to A", vm.uiState.value.reason)

            vm.dismissReason()
            advanceUntilIdle()

            assertNull(vm.uiState.value.reason)
            assertNull(g.session.notice.value)
            assertEquals("inv-b", g.session.active.value?.id, "the one remaining inventory is picked (6.8)")
            g.close()
        }
}
```

- [ ] **Step 5: Failing tests — `SessionTest` extended**

Four edits to `app/shared/src/commonTest/kotlin/com/taldro/app/auth/SessionTest.kt` (task 3's file, unchanged otherwise: every other recorder, helper and test it already has stays as written).

**(a)** `RecLists` follows the seam this task widens — `clear` takes the one key to keep, and `put` is new — so the recorder still fits `ListCachePart`, the wiping-order assertions keep reading `listCache.clear`, and a selection reads `listCache.clear except inventories`:

```kotlin
    private class RecLists(val r: Recorder) : ListCachePart {
        override fun clear(except: String?) {
            r.calls += if (except == null) "listCache.clear" else "listCache.clear except $except"
        }

        override fun <T> put(
            key: String,
            value: T,
            ttl: Duration,
        ) {
            r.calls += "listCache.put"
        }
    }
```

**(b)** `sessionOver` takes the command channel so a test can drive the handler; the default keeps every task-3 call site working:

```kotlin
    private fun TestScope.sessionOver(
        server: FakeTaldroServer,
        store: TokenStore,
        parts: SessionParts = SessionParts(),
        commands: Channel<SessionCommand> = Channel(Channel.UNLIMITED),
    ): Session {
        var token: () -> String? = { null }
        val client = TaldroClient(BaseUrl(base).value, token = { token() }, engine = server.engine, debug = true)
        val session =
            Session(
                store = store,
                client = client,
                activeInventory = ActiveInventory(),
                parts = parts,
                commands = commands,
                scope = backgroundScope,
            )
        token = { session.current.value?.token }
        client.onUnauthorized = { backgroundScope.launch { session.signOut(SignOutReason.Expired) } }
        return session
    }
```

**(c)** In task 3's `selectInventoryClearsTheIndexAndLaunchesTheRebuild`, a selection now keeps the `inventories` entry — it is per account, not per inventory (6.2 step 3) — so the expected list reads:

```kotlin
                listOf(
                    "pipeline.reset", "tape.clear", "itemCache.clear", "listCache.clear except inventories",
                    "store.write", "index.clear", "index.rebuild",
                ),
```

**(d)** These ten tests are appended before the closing brace (added imports: `kotlin.test.assertFailsWith`, `kotlin.test.assertFalse`, `kotlin.time.Duration`, `com.taldro.app.scan.ScanSource`, `kotlinx.coroutines.flow.first`, `kotlinx.coroutines.test.advanceUntilIdle` if the task-3 file does not already import it). `sessionOver` runs the session on `backgroundScope`, which `advanceUntilIdle()` does not pump (step 4): where a rule runs on the session scope and crosses the network — the `gone` collector, the command handler — the test awaits the state it ends in instead:

```kotlin
    @Test
    fun selectInventoryByIdRefreshesForAnUnknownIdAndThenSelects() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val r = Recorder()
            val session = sessionOver(server, RecStore(FakeTokenStore(), r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            r.calls.clear()

            session.selectInventory("inv-a")
            session.indexRebuild!!.join()

            assertEquals("inv-a", session.active.value?.id)
            assertEquals(listOf("GET /inventories"), server.calls(), "refreshInventories runs before the mutex")
            assertEquals(
                listOf(
                    "listCache.put", "pipeline.reset", "tape.clear", "itemCache.clear",
                    "listCache.clear except inventories", "store.write", "index.clear", "index.rebuild",
                ),
                r.calls,
            )
        }

    @Test
    fun selectInventoryByIdThrowsInventoryGoneWhenTheRefreshStillDoesNotListIt() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val session = sessionOver(server, FakeTokenStore())
            session.signIn(base, "tal_new", user)

            val thrown = assertFailsWith<InventoryGone> { session.selectInventory("inv-x") }

            assertEquals("inv-x", thrown.inventoryId)
            assertNull(session.active.value)
        }

    @Test
    fun onInventoryGoneDoesNothingWhileTheInventoryIsStillListed() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()
            r.calls.clear()

            session.onInventoryGone("inv-a")

            assertEquals("inv-a", session.active.value?.id)
            assertNull(session.notice.value)
            assertEquals(listOf("listCache.put"), r.calls, "phase one refetched and stopped there (6.8)")
        }

    @Test
    fun onInventoryGoneWithSeveralLeftWipesTheActiveOneAndAsksForAPick() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B", "inv-c" to "C"))
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()
            r.calls.clear()

            session.onInventoryGone("inv-a")

            assertNull(session.active.value)
            assertEquals(SessionNotice.AccessLost("A"), session.notice.value)
            assertNull(store.stored?.activeInventoryId)
            assertNull(session.indexRebuild, "nothing is rebuilt without an active inventory")
            assertEquals(
                listOf(
                    "listCache.put", "pipeline.reset", "tape.clear", "itemCache.clear",
                    "listCache.clear", "index.clear", "store.write",
                ),
                r.calls,
            )
            assertTrue(session.mustPickInventory.value, "the Main graph opens Inventories (6.8 phase three)")
        }

    @Test
    fun onInventoryGoneWithOneLeftSelectsItWithoutASelfDeadlock() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            val r = Recorder()
            val store = FakeTokenStore()
            val session = sessionOver(server, RecStore(store, r), recordingParts(r))
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))
            session.indexRebuild!!.join()
            r.calls.clear()

            // A re-entrant lock would hang here and fail the runTest timeout: phase two releases before phase three.
            session.onInventoryGone("inv-a")
            session.indexRebuild!!.join()

            assertEquals("inv-b", session.active.value?.id)
            assertEquals("inv-b", store.stored?.activeInventoryId)
            assertEquals(SessionNotice.AccessLost("A"), session.notice.value, "the notice shows on Scan")
            assertEquals(1, r.calls.count { it == "index.rebuild" })
        }

    @Test
    fun aGoneValueReportedByARepositoryRunsTheRuleOnTheSessionScope() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("GET", "/inventories", 200, inventoriesJson("inv-b" to "B"))
            g.session.signIn(base, "tal_new", user)
            g.session.selectInventory(summary("inv-a", "A"))
            advanceUntilIdle()

            g.active.reportGone("inv-a")
            g.session.active.first { it?.id == "inv-b" }

            assertEquals("inv-b", g.session.active.value?.id)
            assertEquals(SessionNotice.AccessLost("A"), g.session.notice.value)
            g.close()
        }

    @Test
    fun theSwitchInventoryCommandSelectsAndSkipsTheResubmitWithANullPipelinePart() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-b" to "B"))
            val commands = Channel<SessionCommand>(Channel.UNLIMITED)
            val session = sessionOver(server, FakeTokenStore(), SessionParts(), commands)
            session.signIn(base, "tal_new", user)
            session.selectInventory(summary("inv-a", "A"))

            val tag = ScannedTag("e2e-item-a", ScanSource.NFC, Instant.parse(t))
            commands.send(SessionCommand.SwitchInventory("inv-b", resubmit = tag))
            session.active.first { it?.id == "inv-b" }

            assertEquals("inv-b", session.active.value?.id)
            assertEquals(listOf("GET /inventories"), server.calls())
            assertNull(session.indexRebuild, "no index part, so nothing to join before the resubmit")
        }

    @Test
    fun aRestoreThatSelectsNothingRaisesMustPickInventoryUntilASelection() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-c" to "C"))
            val session = sessionOver(server, FakeTokenStore(stored))

            session.restore()

            assertTrue(session.mustPickInventory.value, "held as state: the Main graph subscribes after restore()")
            session.selectInventory("inv-c")
            assertFalse(session.mustPickInventory.value, "a selection clears it")
        }

    @Test
    fun aRestoreWhoseListFailsStillRaisesMustPickInventory() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/me", 200, userJson())
            // Twice: TaldroClient retries a GET once after a transport failure.
            server.failNetwork("GET", "/inventories", times = 2)
            val store = FakeTokenStore(stored)
            val session = sessionOver(server, store)

            assertEquals(RestoreResult.Restored(stored, activeSelected = false), session.restore())
            assertTrue(session.mustPickInventory.value, "Inventories refetches on entry")
            assertEquals(emptyList(), store.writes, "the remembered id survives for the next launch")
        }

    @Test
    fun theRefreshAfterALoginRaisesMustPickInventoryUnlessExactlyOneIsListed() =
        runTest {
            val server = FakeTaldroServer()
            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A"))
            val session = sessionOver(server, FakeTokenStore())
            session.signIn(base, "tal_new", user)

            session.refreshInventories()
            assertFalse(session.mustPickInventory.value, "one listed: SignInViewModel.finish selects it (task 3)")

            server.respond("GET", "/inventories", 200, inventoriesJson("inv-a" to "A", "inv-b" to "B"))
            session.refreshInventories()
            assertTrue(session.mustPickInventory.value, "two listed and none active: the user chooses")

            session.signOut(SignOutReason.Expired)
            assertFalse(session.mustPickInventory.value, "sign-out clears it")
        }
```

- [ ] **Step 6: Run to verify failure**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.cache.*' --tests 'com.taldro.app.auth.*' \
  --tests 'com.taldro.app.repo.*' --tests 'com.taldro.app.vm.*' 2>&1 |
  grep -oE "^BUILD FAILED|Task :shared:[A-Za-z]+ FAILED|Unresolved reference '[A-Za-z]+'|'(put|clear)' overrides nothing|actual type is 'String', but 'InventorySummary' was expected" |
  sort -u
```

Expected: `BUILD FAILED`, `Task :shared:compileDebugUnitTestKotlinAndroid FAILED`, `'clear' overrides nothing` and `'put' overrides nothing` (`RecLists`: task 3's `clear()` takes no key and there is no `put` yet), `actual type is 'String', but 'InventorySummary' was expected` (`selectInventory(id)` does not exist yet, so the calls bind to task 3's summary variant), and one `Unresolved reference` line per name this task has yet to write: `'Bounded'`, `'Cached'`, `'ListCache'`, `'ListKeys'`, `'Role'`, `'canEdit'`, `'isOwner'`, `'InventoriesViewModel'`, `'InventoriesUiState'`, `'InventoriesEvent'` and the view model's members (`'uiState'`, `'events'`, `'refresh'`, `'select'`, `'toggleCreate'`, `'setCreateName'`, `'create'`, `'toggleJoin'`, `'setJoinCode'`, `'join'`, `'dismissReason'`), `'mustPickInventory'` and `'onInventoryGone'` on `Session`, `'inventories'` on `AppGraph`, `'lists'` on `TestGraph` — plus knock-on lines (`'it'`, `'stale'`, `'loading'`, `'busy'`, `'preview'`, `'error'`) from lambdas whose receiver did not resolve. Nothing from `fake/Bodies.kt` appears: step 2 created it. No test runs.

- [ ] **Step 7: `Bounded`, `Cached`, `ListCache`, `ListKeys`**

Every test in this task drives the scheduler with `advanceUntilIdle()`, which is `@ExperimentalCoroutinesApi` in kotlinx-coroutines-test 1.10.2 (`limitedParallelism`, which `AppGraph.stateDispatcher` and `ListCacheTest`'s cross-thread case call, is stable there). Add the opt-in next to the `kotlin.time.ExperimentalTime` one task 2 put in the `compilerOptions { … }` block at the top of `kotlin { … }` in `app/shared/build.gradle.kts`, so no file needs an annotation:

```kotlin
    compilerOptions {
        optIn.add("kotlin.time.ExperimentalTime")
        optIn.add("kotlinx.coroutines.ExperimentalCoroutinesApi")
    }
```

Every file below writes its imports in the layout ktlint enforces (`kotlin.**` last); `ktlintFormat` in step 14 sorts any block that drifts.

Create `app/shared/src/commonMain/kotlin/com/taldro/app/cache/Bounded.kt`:

```kotlin
package com.taldro.app.cache

/**
 * Insertion-ordered map with a cap (spec 6.3). `put` re-inserts at the newest end; past [capacity] the oldest
 * *write* goes — a read never changes the order, because a read-recency LRU would make every reader a second
 * writer off `stateDispatcher` (5.1, Global Constraints "one writer"). Not thread-safe by design: it is mutated
 * on one dispatcher only and read through the immutable snapshots its owner publishes.
 */
class Bounded<K, V>(val capacity: Int) {
    private val entries = LinkedHashMap<K, V>()

    val size: Int get() = entries.size

    operator fun get(k: K): V? = entries[k]

    fun put(
        k: K,
        v: V,
    ) {
        entries.remove(k)
        entries[k] = v
        while (entries.size > capacity) {
            entries.remove(entries.keys.first())
        }
    }

    fun remove(k: K) {
        entries.remove(k)
    }

    fun clear() = entries.clear()

    fun snapshot(): Map<K, V> = LinkedHashMap(entries)
}
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/cache/Cached.kt`:

```kotlin
package com.taldro.app.cache

import kotlin.time.Instant

/** A cached list with the moment it was fetched and whether its TTL has run out (spec 6.3). */
data class Cached<T>(
    val value: T,
    val fetchedAt: Instant,
    val stale: Boolean,
)
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/cache/ListCache.kt` (it also holds `object ListKeys`):

```kotlin
@file:Suppress("ktlint:standard:filename")

package com.taldro.app.cache

import com.taldro.app.auth.ListCachePart
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * Keyed lists with a TTL and stale-while-revalidate (spec 6.3). Every mutation is dispatched to the one writer
 * — `AppGraph.stateDispatcher` — and publishes a new immutable snapshot; `flow`, `peek` and `keys` only read
 * that snapshot, from any thread, and never touch recency. An entry remembers the TTL it was stored with, so
 * `peek` can report staleness without the caller repeating it. Staleness is `now - fetchedAt >= ttl`, which
 * makes a zero TTL ("trash") always stale and therefore always refetched, while the entry stays for
 * invalidation.
 */
class ListCache(
    dispatcher: CoroutineDispatcher,
    val capacity: Int = 32,
    private val clock: AppClock = SystemClock,
) : ListCachePart {
    private data class Entry(val value: Any?, val fetchedAt: Instant, val ttl: Duration)

    /** Never cancelled: its lifetime is the graph's, and a cancelled writer would silently drop mutations. */
    private val writer = CoroutineScope(SupervisorJob() + dispatcher)
    private val bound = Bounded<String, Entry>(capacity)
    private val snapshot = MutableStateFlow<Map<String, Entry>>(emptyMap())

    /** Dispatched in submission order: the single-threaded writer runs them one at a time, FIFO. */
    private fun mutate(block: () -> Unit) {
        writer.launch {
            block()
            snapshot.value = bound.snapshot()
        }
    }

    private fun stale(
        entry: Entry,
        ttl: Duration,
    ): Boolean = clock.now() - entry.fetchedAt >= ttl

    fun <T> flow(
        key: String,
        ttl: Duration,
        fetch: suspend () -> T,
    ): Flow<Cached<T>> =
        flow {
            val hit = snapshot.value[key]
            val fresh =
                if (hit != null) {
                    @Suppress("UNCHECKED_CAST")
                    val cached = Cached(hit.value as T, hit.fetchedAt, stale(hit, ttl))
                    emit(cached)
                    !cached.stale
                } else {
                    false
                }
            if (fresh) return@flow
            val value = fetch()
            val at = clock.now()
            mutate { bound.put(key, Entry(value, at, ttl)) }
            emit(Cached(value, at, stale = false))
        }

    override fun <T> put(
        key: String,
        value: T,
        ttl: Duration,
    ) = mutate { bound.put(key, Entry(value, clock.now(), ttl)) }

    fun invalidate(prefix: String) =
        mutate {
            bound.snapshot().keys.filter { it.startsWith(prefix) }.forEach(bound::remove)
        }

    /** Every entry, or every entry but [except]: a selection keeps the per-account `inventories` one (6.2). */
    override fun clear(except: String?) =
        mutate {
            bound.snapshot().keys.filter { it != except }.forEach(bound::remove)
        }

    @Suppress("UNCHECKED_CAST")
    fun <T> peek(key: String): Cached<T>? =
        snapshot.value[key]?.let { Cached(it.value as T, it.fetchedAt, stale(it, it.ttl)) }

    fun keys(): Set<String> = snapshot.value.keys
}

/** The four keys of 6.3 and their TTLs. An unknown key never goes stale, so `put` on one is a pure store. */
object ListKeys {
    const val INVENTORIES = "inventories"
    const val CHILDREN = "children:"
    const val TRASH = "trash"

    val INVENTORIES_TTL: Duration = 10.minutes
    val CHILDREN_TTL: Duration = 30.seconds
    val TRASH_TTL: Duration = Duration.ZERO

    fun children(parentId: String?): String = CHILDREN + (parentId ?: "root")

    fun ttlOf(key: String): Duration =
        when {
            key == INVENTORIES -> INVENTORIES_TTL
            key.startsWith(CHILDREN) -> CHILDREN_TTL
            key == TRASH -> TRASH_TTL
            else -> Duration.INFINITE
        }
}
```

- [ ] **Step 8: `Role`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Role.kt`. Every mutating control on every screen reads this (Global Constraints "role gating"); an unknown wire value hides everything, so a role the app does not know can never enable a write:

```kotlin
package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary

/**
 * The app-side role (spec 4.2, 6.6). `com.taldro.app.api.generated.models.Role` is the generated enum on
 * `InventorySummary.role`; this one is what the UI gates on, so a value the client does not know degrades to
 * VIEWER instead of throwing. Files that need both import the generated one aliased
 * (`import com.taldro.app.api.generated.models.Role as WireRole`).
 */
enum class Role(val wire: String) {
    VIEWER("viewer"),
    EDITOR("editor"),
    OWNER("owner"),
    ;

    val canEdit: Boolean get() = this != VIEWER
    val isOwner: Boolean get() = this == OWNER

    companion object {
        fun fromWire(wire: String): Role = entries.firstOrNull { it.wire == wire } ?: VIEWER
    }
}

fun InventorySummary.role(): Role = Role.fromWire(role.value)

/** No active inventory means no writes: every mutating control reads these two through `Session.active`. */
val InventorySummary?.canEdit: Boolean get() = this?.role()?.canEdit == true

val InventorySummary?.isOwner: Boolean get() = this?.role()?.isOwner == true
```

- [ ] **Step 9: `InventoryRepository`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/repo/InventoryRepository.kt`. Members and invites (`members()`, `setRole`, `remove`, `invites()`, `createInvite`, `revokeInvite`) are task 13's and are not written here:

```kotlin
package com.taldro.app.repo

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InventoryWrite
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.onErr
import com.taldro.app.net.onOk

/**
 * Inventories, invites and leaving (spec 6.6, 4.2). `list` stores the `inventories` entry; `create` and
 * `acceptInvite` insert into it or replace their id there rather than invalidating it (4.2), and only when the
 * entry exists — a cache holding one inventory because it was written by a create would be a lie. Every
 * `/inventories/{inv}/…` call maps a 404 whose `details.resource` names the inventory to
 * `ActiveInventory.reportGone`, which is where 6.8 starts.
 *
 * `Session.refreshInventories` issues the same `GET /inventories` for its own list and writes the same key;
 * `list()` is the repository read the other screens use (Settings, task 13).
 */
class InventoryRepository(
    private val client: TaldroClient,
    private val lists: ListCache,
    private val active: ActiveInventory,
) {
    suspend fun list(): ApiResult<List<InventorySummary>> =
        client.call { inventories.listInventories() }
            .onOk { lists.put(ListKeys.INVENTORIES, it) }

    suspend fun create(name: String): ApiResult<InventorySummary> =
        client.call { inventories.createInventory(InventoryWrite(name = name.trim())) }
            .onOk { upsertCached(it) }

    /** Unauthenticated (API section 7): SignIn previews a code before any token exists. */
    suspend fun previewInvite(code: String): ApiResult<InvitePreview> =
        client.call(auth = false) { invites.previewInvite(normalise(code)) }

    suspend fun acceptInvite(code: String): ApiResult<InventorySummary> =
        client.call { invites.acceptInvite(normalise(code)) }
            .onOk { upsertCached(it) }

    /** The caller's own id: leaving is `DELETE …/members/{me}`. On Ok the caller runs `Session.onInventoryGone`. */
    suspend fun leave(userId: String): ApiResult<Unit> {
        val inventoryId = active.id ?: return ApiResult.Err(noActiveInventory())
        return client.call { members.removeMember(inventoryId, userId) }.reportGone(inventoryId)
    }

    /** The server trims and upper-cases the code (API section 7); sending it normalised keeps the paths stable. */
    private fun normalise(code: String) = code.trim().uppercase()

    private fun upsertCached(summary: InventorySummary) {
        val cached = lists.peek<List<InventorySummary>>(ListKeys.INVENTORIES) ?: return
        lists.put(ListKeys.INVENTORIES, cached.value.upsert(summary))
    }

    private fun <T> ApiResult<T>.reportGone(inventoryId: String): ApiResult<T> =
        onErr { error ->
            if (error is TaldroError.NotFound && error.resource == ErrorParser.RESOURCE_INVENTORY) {
                active.reportGone(inventoryId)
            }
        }

    private fun noActiveInventory() =
        TaldroError.NotFound(
            resource = ErrorParser.RESOURCE_INVENTORY,
            status = null,
            message = "No inventory is active",
            requestId = null,
        )
}

/** Replace the summary with the same id, or append it. Used by the repository and by `Session` (6.2). */
internal fun List<InventorySummary>.upsert(summary: InventorySummary): List<InventorySummary> =
    if (any { it.id == summary.id }) map { if (it.id == summary.id) summary else it } else this + summary
```

- [ ] **Step 10: `ListCachePart`, and `Session` complete**

In `app/shared/src/commonMain/kotlin/com/taldro/app/auth/SessionParts.kt`, widen the one seam and leave the rest of the file — the `SessionParts` constructor included — exactly as task 3 wrote it:

```kotlin
/**
 * The list cache (6.2, 6.3). `clear()` drops every entry, as sign-out and 6.8 need; a selection passes
 * `except = ListKeys.INVENTORIES`, because that entry is per account, not per inventory. `put` is what
 * `Session.refreshInventories` replaces the `inventories` entry with. Task 3 shipped this as
 * `fun interface ListCachePart { fun clear() }`; the second method makes it a plain `interface`, top level in
 * `auth/SessionParts.kt` — the name and the `SessionParts` field type do not change.
 */
interface ListCachePart {
    fun clear(except: String? = null)

    fun <T> put(
        key: String,
        value: T,
        ttl: Duration = ListKeys.ttlOf(key),
    )
}
```

(imports `com.taldro.app.cache.ListKeys` and `kotlin.time.Duration`; an override may not repeat a default value, which is why both defaults live here, `ListCache.clear` and `RecLists.clear` take `except: String?`, and `ListCache.put` takes all three parameters. Every `clear()` call task 3 wrote compiles unchanged and still clears everything.)

Replace `app/shared/src/commonMain/kotlin/com/taldro/app/auth/Session.kt` with the file below — task 3's half plus this task's `refreshInventories` return, `selectInventory` ×2, `onInventoryGone`, `mustPickInventory` and the command handler. The locking rules of 6.2 are the whole point of the shape: no network call under the mutex except inside `restore`, and no public function calls another while holding it.

```kotlin
package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.UserDto
import com.taldro.app.cache.ListKeys
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.onOk
import com.taldro.app.repo.upsert
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Thrown by selectInventory(id) for an id that is not in `inventories` even after a refresh (6.2). */
class InventoryGone(val inventoryId: String) : Exception()

/** Task 3's, unchanged — it lives in this file (README `auth`), so a whole-file replacement must carry it. */
sealed interface RestoreResult {
    data object NoSession : RestoreResult

    /** `activeSelected = false` → the Main graph opens on Inventories. */
    data class Restored(val session: StoredSession, val activeSelected: Boolean) : RestoreResult

    /** GET /me failed on the network: the session is kept and Scan shows SessionNotice.Offline. */
    data class Offline(val session: StoredSession) : RestoreResult
}

class Session(
    private val store: TokenStore,
    private val client: TaldroClient,
    private val activeInventory: ActiveInventory,
    private val parts: SessionParts,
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

    /**
     * True while the signed-in user must choose: nothing is active and there is not exactly one inventory to select
     * automatically. Raised by `restore()`, by the refresh that follows a login and by 6.8 phase three; cleared by a
     * selection and by sign-out. `MainNavHost` keeps Inventories on top while it is true. A state, not an event:
     * `restore()` raises it before the Main graph is composed, and a late subscriber still reads it.
     */
    private val _mustPickInventory = MutableStateFlow(false)
    val mustPickInventory: StateFlow<Boolean> = _mustPickInventory.asStateFlow()

    var indexRebuild: Job? = null
        private set

    init {
        // Both run on the application scope for the session's whole life (6.2): they outlive pipeline.reset().
        scope.launch { for (command in commands) handle(command) }
        scope.launch { activeInventory.gone.collect { onInventoryGone(it) } }
    }

    suspend fun restore(): RestoreResult =
        sessionMutex.withLock {
            val stored = store.read() ?: return@withLock RestoreResult.NoSession
            _current.value = stored
            when (val me = client.call { account.me() }) {
                is ApiResult.Ok -> _user.value = me.value
                is ApiResult.Err -> return@withLock restoreFailed(stored, me.error)
            }
            // The same GET as refreshInventories, inline: no public Session function is called under the mutex.
            when (val list = client.call { inventories.listInventories() }) {
                is ApiResult.Ok -> {
                    _inventories.value = list.value
                    parts.listCache?.put(ListKeys.INVENTORIES, list.value)
                }
                // The token is good; only the list failed. Nothing is written, so the memory survives the launch;
                // with nothing active the user lands on Inventories, which refetches on entry.
                is ApiResult.Err -> {
                    _mustPickInventory.value = true
                    return@withLock RestoreResult.Restored(stored, activeSelected = false)
                }
            }
            val picked = pickActive(stored.activeInventoryId)
            val session = stored.copy(activeInventoryId = picked?.id)
            if (session != stored) store.write(session)
            _current.value = session
            activeInventory.set(picked)
            indexRebuild = parts.index?.let { index -> scope.launch { index.rebuild() } }
            if (picked == null) _mustPickInventory.value = true
            RestoreResult.Restored(session, activeSelected = picked != null)
        }

    /** Only a 401 wipes (11.4), once: the `onUnauthorized` hook that fires on the same 401 finds `current == null`. */
    private suspend fun restoreFailed(
        stored: StoredSession,
        error: TaldroError,
    ): RestoreResult =
        if (error is TaldroError.Unauthorized) {
            wipe(SignOutReason.Expired)
            RestoreResult.NoSession
        } else {
            // Network, timeout, 500, 503: keep the session and open at the shelf with a banner.
            _notice.value = SessionNotice.Offline
            RestoreResult.Offline(stored)
        }

    /** The active-pick rule of 6.2: the remembered id if it is still listed, else the only one, else nothing. */
    private fun pickActive(rememberedId: String?): InventorySummary? =
        _inventories.value.firstOrNull { it.id == rememberedId } ?: _inventories.value.singleOrNull()

    suspend fun signIn(
        baseUrl: String,
        token: String,
        user: UserDto,
    ) = sessionMutex.withLock {
        val session = StoredSession(baseUrl, token, user.id, activeInventoryId = null)
        store.write(session)
        _current.value = session
        _user.value = user
        _inventories.value = emptyList()
        activeInventory.set(null)
        _mustPickInventory.value = false // the refresh that follows the login decides (refreshInventories)
        _notice.value = null
    }

    /**
     * Never under the mutex (6.2). On 2xx it replaces `inventories`, the cache entry and the active summary. Then,
     * signed in with nothing active and not exactly one inventory listed, it raises [mustPickInventory]: the login
     * half of the rule, since `SignInViewModel.finish` refreshes and then selects a single inventory itself. The check
     * reads the list the session holds, so a refresh that fails right after a login, with nothing listed yet, raises
     * it too. Signed out, `client.call` answers `Unauthorized` without a request (6.1), so nothing here is touched.
     */
    suspend fun refreshInventories(): ApiResult<List<InventorySummary>> {
        val result =
            client.call { inventories.listInventories() }.onOk { list ->
                _inventories.value = list
                parts.listCache?.put(ListKeys.INVENTORIES, list)
                activeInventory.id?.let { id -> list.firstOrNull { it.id == id }?.let(activeInventory::set) }
            }
        if (_current.value != null && activeInventory.id == null && _inventories.value.size != 1) {
            _mustPickInventory.value = true
        }
        return result
    }

    suspend fun selectInventory(id: String) {
        var summary = _inventories.value.firstOrNull { it.id == id }
        if (summary == null) {
            refreshInventories() // before the mutex is taken: no network call runs under it
            summary = _inventories.value.firstOrNull { it.id == id }
        }
        val found = summary ?: throw InventoryGone(id)
        sessionMutex.withLock { applySelection(found, insert = false) }
    }

    /** Join (4.2) hands this the accept response, so no fetch is needed and the summary may be new. */
    suspend fun selectInventory(summary: InventorySummary) =
        sessionMutex.withLock { applySelection(summary, insert = true) }

    /**
     * Steps 1–5 of 6.2, under the mutex. A null part is skipped, which is how tasks 3 and 4 run this Session.
     * Signed out (a Join answering after a 401 wipe), there is nothing to select into: no store write, no active
     * summary for the next account to inherit, no rebuild.
     */
    private suspend fun applySelection(
        summary: InventorySummary,
        insert: Boolean,
    ) {
        val stored = _current.value ?: return
        parts.pipeline?.reset()
        parts.tape?.clear()
        parts.itemCache?.clear()
        parts.listCache?.clear(except = ListKeys.INVENTORIES) // per account, not per inventory (6.2 step 3)
        if (insert) _inventories.value = _inventories.value.upsert(summary)
        val session = stored.copy(activeInventoryId = summary.id)
        store.write(session)
        _current.value = session
        activeInventory.set(summary)
        _mustPickInventory.value = false
        parts.index?.clear()
        indexRebuild = parts.index?.let { index -> scope.launch { index.rebuild() } }
    }

    /** Section 6.8, three phases; the mutex is held only in the second, so phase three may take it again. */
    suspend fun onInventoryGone(inventoryId: String) {
        val refreshed = refreshInventories()
        if (refreshed !is ApiResult.Ok) return // we cannot tell: the next 404 reports again
        if (refreshed.value.any { it.id == inventoryId }) return // transient inconsistency

        sessionMutex.withLock {
            // A sign-out or a switch got there first: nothing to do, and the lock is released on the way out.
            if (_current.value == null || activeInventory.id != inventoryId) return
            val gone = activeInventory.current.value
            parts.pipeline?.reset()
            parts.tape?.clear()
            parts.itemCache?.clear()
            parts.listCache?.clear()
            parts.index?.clear()
            indexRebuild = null
            activeInventory.set(null)
            _current.value?.copy(activeInventoryId = null)?.let {
                store.write(it)
                _current.value = it
            }
            _notice.value = SessionNotice.AccessLost(gone?.name.orEmpty())
        }
        val remaining = _inventories.value
        // Unlocked: selectInventory takes the mutex itself, and a re-entrant lock would hang here. Zero or several
        // left: Inventories takes over, unless a sign-out got in between.
        when {
            remaining.size == 1 -> selectInventory(remaining.single().id)
            _current.value != null -> _mustPickInventory.value = true
        }
    }

    /** Idempotent (11.4). UserRequested logs out best effort first, off the mutex; Expired sends nothing. */
    suspend fun signOut(reason: SignOutReason) {
        if (_current.value == null) return
        if (reason == SignOutReason.UserRequested) {
            client.call { auth.logout() } // a failure is ignored (11.4)
        }
        sessionMutex.withLock {
            if (_current.value == null) return@withLock
            wipe(reason)
        }
    }

    fun clearNotice() {
        _notice.value = null
    }

    /** Task 3's wiping order of spec 11.4, verbatim. A null part is skipped. Runs under the mutex. */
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
        _mustPickInventory.value = false
        _notice.value = SessionNotice.SignedOut(reason)
    }

    /** 6.2 "Commands": one at a time, holding no lock, on the application scope. */
    private suspend fun handle(command: SessionCommand) {
        when (command) {
            is SessionCommand.SwitchInventory -> {
                try {
                    selectInventory(command.inventoryId)
                } catch (gone: InventoryGone) {
                    activeInventory.reportGone(gone.inventoryId)
                    return
                }
                indexRebuild?.join() // the resubmit takes the index path when the rebuild worked
                command.resubmit?.let { parts.pipeline?.submit(it) }
            }
        }
    }
}
```

Task 3's decisions travel with the file unchanged, and most of them no test pins, so do not simplify them away: an error on `GET /inventories` during `restore()` keeps the session and writes nothing (only a 401 wipes, 11.4); a restore that ends `Offline` opens on Scan with the banner (6.2), so it leaves `mustPickInventory` down; `signIn` forgets the previous account's active inventory and notice; `signOut` and `restore`'s 401 share `wipe`, which cancels a running rebuild before dropping it; and a selection with nobody signed in does nothing.

- [ ] **Step 11: `InventoriesViewModel`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/InventoriesViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.InvitePreview
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.InventoryGone
import com.taldro.app.auth.Session
import com.taldro.app.auth.SessionNotice
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.InventoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class InventoriesUiState(
    val inventories: List<InventorySummary> = emptyList(),
    val activeId: String? = null,
    val loading: Boolean = false,
    val busy: Boolean = false,
    val creating: Boolean = false,
    val createName: String = "",
    val joining: Boolean = false,
    val joinCode: String = "",
    val preview: InvitePreview? = null,
    val reason: String? = null,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    /** No inventories and no refresh in flight: the `inventories.empty` node (4.2). */
    val empty: Boolean get() = inventories.isEmpty() && !loading

    /** Back goes to Scan only while an inventory is active; otherwise it is disabled (4.2). */
    val canGoBack: Boolean get() = activeId != null
}

sealed interface InventoriesEvent {
    /** An inventory became active: the screen pops to Scan. */
    data object Selected : InventoriesEvent
}

/**
 * The Inventories screen (spec 4.2). The list is `Session.inventories` — the session owns it and keeps the
 * `inventories` cache entry in step (6.2) — and create, preview, join and leave go through the repository.
 * `scope` is the test seam: production passes nothing and gets `viewModelScope`.
 */
class InventoriesViewModel(
    private val session: Session,
    private val repo: InventoryRepository,
    private val active: ActiveInventory,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val scope: CoroutineScope = scope ?: viewModelScope

    private val _uiState = MutableStateFlow(InventoriesUiState())
    val uiState: StateFlow<InventoriesUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<InventoriesEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<InventoriesEvent> = _events.asSharedFlow()

    private var previewJob: Job? = null

    init {
        this.scope.launch {
            combine(session.inventories, active.current, session.notice) { list, current, notice ->
                Triple(list, current, notice)
            }.collect { (list, current, notice) ->
                _uiState.update {
                    it.copy(
                        inventories = list,
                        activeId = current?.id,
                        reason = (notice as? SessionNotice.AccessLost)?.let { n -> accessLost(n.inventoryName) },
                    )
                }
            }
        }
        refresh()
    }

    fun refresh() {
        scope.launch {
            _uiState.update { it.copy(loading = true, error = null, errorMessage = null) }
            val result = session.refreshInventories()
            _uiState.update { state ->
                when (result) {
                    is ApiResult.Ok -> state.copy(loading = false)
                    is ApiResult.Err -> state.copy(loading = false).withError(result.error)
                }
            }
        }
    }

    fun select(id: String) =
        busy {
            try {
                session.selectInventory(id)
                _events.emit(InventoriesEvent.Selected)
            } catch (gone: InventoryGone) {
                active.reportGone(gone.inventoryId) // 6.8 takes over and refreshes this screen
                _uiState.update { it.copy(errorMessage = "That inventory is no longer available") }
            }
        }

    fun toggleCreate() = _uiState.update { it.copy(creating = !it.creating, joining = false, error = null) }

    fun setCreateName(name: String) = _uiState.update { it.copy(createName = name) }

    fun create() =
        busy {
            val name = _uiState.value.createName.trim()
            if (name.isEmpty()) return@busy
            when (val result = repo.create(name)) {
                is ApiResult.Ok -> {
                    session.selectInventory(result.value)
                    _uiState.update { it.copy(creating = false, createName = "") }
                    _events.emit(InventoriesEvent.Selected)
                }
                is ApiResult.Err -> _uiState.update { it.withError(result.error) }
            }
        }

    fun toggleJoin() = _uiState.update { it.copy(joining = !it.joining, creating = false, error = null) }

    fun setJoinCode(code: String) {
        _uiState.update { it.copy(joinCode = code, preview = null, error = null, errorMessage = null) }
        previewJob?.cancel()
        if (code.isBlank()) return
        previewJob =
            scope.launch {
                delay(PREVIEW_DEBOUNCE_MS)
                when (val result = repo.previewInvite(code)) {
                    is ApiResult.Ok -> _uiState.update { it.copy(preview = result.value) }
                    is ApiResult.Err -> _uiState.update { it.copy(preview = null).withError(result.error) }
                }
            }
    }

    fun join() =
        busy {
            val code = _uiState.value.joinCode.trim()
            if (code.isEmpty()) return@busy
            when (val result = repo.acceptInvite(code)) {
                // Identified by the returned id only: the preview's name is not unique (4.2).
                is ApiResult.Ok -> {
                    session.selectInventory(result.value)
                    _uiState.update { it.copy(joining = false, joinCode = "", preview = null) }
                    _events.emit(InventoriesEvent.Selected)
                }
                is ApiResult.Err -> _uiState.update { it.withError(result.error) }
            }
        }

    fun dismissReason() = session.clearNotice()

    private fun busy(block: suspend () -> Unit): Job =
        scope.launch {
            _uiState.update { it.copy(busy = true, error = null, errorMessage = null) }
            try {
                block()
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }

    private fun InventoriesUiState.withError(error: TaldroError) =
        copy(error = error, errorMessage = error.message)

    private fun accessLost(name: String) = "You no longer have access to $name"

    companion object {
        const val PREVIEW_DEBOUNCE_MS = 400L
    }
}
```

- [ ] **Step 12: `Tags`, `InventoriesScreen`, the `Scan` chip, `MainNavHost`**

Append to `object Tags` in `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` — and add the seventeen constants to `Tags.all` (`inventoriesRow` is a builder, and builders are not listed), which `TagsTest` (task 1) and `TestTagAuditTest` (task 14) iterate:

```kotlin
    // Scan (task 4 adds the chip and the notice line; the rest of Scan is task 7's)
    const val SCAN_INVENTORY_CHIP = "scan.inventoryChip"

    /** The SessionNotice line on Scan: "You no longer have access to …" / "No connection" (6.2, 6.8). */
    const val SCAN_NOTICE = "scan.notice"

    // Inventories (spec 4.2)
    const val INVENTORIES_ROOT = "inventories.root"
    const val INVENTORIES_LIST = "inventories.list"
    const val INVENTORIES_CREATE = "inventories.create"
    const val INVENTORIES_CREATE_NAME = "inventories.createName"
    const val INVENTORIES_CREATE_CONFIRM = "inventories.createConfirm"
    const val INVENTORIES_JOIN = "inventories.join"
    const val INVENTORIES_JOIN_CODE = "inventories.joinCode"
    const val INVENTORIES_JOIN_PREVIEW = "inventories.joinPreview"
    const val INVENTORIES_JOIN_CONFIRM = "inventories.joinConfirm"
    const val INVENTORIES_REFRESH = "inventories.refresh"
    const val INVENTORIES_EMPTY = "inventories.empty"
    const val INVENTORIES_REASON = "inventories.reason"
    const val INVENTORIES_REASON_DISMISS = "inventories.reasonDismiss"
    const val INVENTORIES_ERROR = "inventories.error"
    const val INVENTORIES_ERROR_CODE = "inventories.errorCode"

    /** Qualified by the server id, never by a position or a name (Global Constraints). */
    fun inventoriesRow(inventoryId: String) = "inventories.row.$inventoryId"
```

and inside `Tags.all`'s `listOf(`, after task 3's last `SIGNIN_*` line:

```kotlin
            SCAN_INVENTORY_CHIP, SCAN_NOTICE,
            INVENTORIES_ROOT, INVENTORIES_LIST, INVENTORIES_CREATE, INVENTORIES_CREATE_NAME,
            INVENTORIES_CREATE_CONFIRM, INVENTORIES_JOIN, INVENTORIES_JOIN_CODE, INVENTORIES_JOIN_PREVIEW,
            INVENTORIES_JOIN_CONFIRM, INVENTORIES_REFRESH, INVENTORIES_EMPTY, INVENTORIES_REASON,
            INVENTORIES_REASON_DISMISS, INVENTORIES_ERROR, INVENTORIES_ERROR_CODE,
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/InventoriesScreen.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.role
import com.taldro.app.ui.Tags
import com.taldro.app.vm.InventoriesEvent
import com.taldro.app.vm.InventoriesViewModel

/**
 * Choose, create or join an inventory (spec 4.2). Every interactive node carries exactly one testTag; the rows
 * are qualified by the server id, which is what the Maestro flows select. `canGoBack` false means the app has
 * no active inventory: Back is not offered and the screen says why.
 */
@Composable
fun InventoriesScreen(
    vm: InventoriesViewModel,
    canGoBack: Boolean,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(vm) {
        vm.events.collect { if (it is InventoriesEvent.Selected) onDone() }
    }

    Column(modifier = modifier.fillMaxSize().testTag(Tags.INVENTORIES_ROOT).padding(16.dp)) {
        if (state.loading) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

        state.reason?.let { reason ->
            Text(text = reason, modifier = Modifier.testTag(Tags.INVENTORIES_REASON))
            TextButton(onClick = vm::dismissReason, modifier = Modifier.testTag(Tags.INVENTORIES_REASON_DISMISS)) {
                Text("Dismiss")
            }
        }

        if (!canGoBack) Text("Choose an inventory to continue")

        state.errorMessage?.let { message ->
            Text(text = message, modifier = Modifier.testTag(Tags.INVENTORIES_ERROR))
            state.error?.let { Text(text = it.code, modifier = Modifier.testTag(Tags.INVENTORIES_ERROR_CODE)) }
        }

        if (state.empty) {
            Text("No inventories yet", modifier = Modifier.testTag(Tags.INVENTORIES_EMPTY))
        }

        LazyColumn(modifier = Modifier.weight(1f).testTag(Tags.INVENTORIES_LIST)) {
            items(state.inventories, key = { it.id }) { inventory ->
                TextButton(
                    onClick = { vm.select(inventory.id) },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().testTag(Tags.inventoriesRow(inventory.id)),
                ) {
                    val mark = if (inventory.id == state.activeId) " ✓" else ""
                    Text(
                        text = "${inventory.name}$mark · ${inventory.role().wire} · ${inventory.itemCount}",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }

        TextButton(onClick = vm::refresh, modifier = Modifier.testTag(Tags.INVENTORIES_REFRESH)) {
            Text("Refresh")
        }

        TextButton(onClick = vm::toggleCreate, modifier = Modifier.testTag(Tags.INVENTORIES_CREATE)) {
            Text("Create")
        }
        if (state.creating) {
            OutlinedTextField(
                value = state.createName,
                onValueChange = vm::setCreateName,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.INVENTORIES_CREATE_NAME),
            )
            Button(
                onClick = vm::create,
                enabled = !state.busy && state.createName.isNotBlank(),
                modifier = Modifier.testTag(Tags.INVENTORIES_CREATE_CONFIRM),
            ) {
                Text("Create inventory")
            }
        }

        TextButton(onClick = vm::toggleJoin, modifier = Modifier.testTag(Tags.INVENTORIES_JOIN)) {
            Text("Join with a code")
        }
        if (state.joining) {
            OutlinedTextField(
                value = state.joinCode,
                onValueChange = vm::setJoinCode,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag(Tags.INVENTORIES_JOIN_CODE),
            )
            state.preview?.let { preview ->
                Text(
                    text = "${preview.inventoryName} · ${preview.role.value}",
                    modifier = Modifier.testTag(Tags.INVENTORIES_JOIN_PREVIEW),
                )
            }
            Button(
                onClick = vm::join,
                enabled = !state.busy && state.joinCode.isNotBlank(),
                modifier = Modifier.testTag(Tags.INVENTORIES_JOIN_CONFIRM),
            ) {
                Text("Join")
            }
        }
    }
}
```

Replace task 1's `ScanScreen` signature in `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ScanScreen.kt` with the one this task needs — the chip top-left and the notice line in the banner slot (4.3). Everything else of the placeholder (`scan.root`, the status line, the debug `scan.state` caption) stays:

```kotlin
@Composable
fun ScanScreen(
    debug: Boolean,
    active: InventorySummary?,
    notice: SessionNotice?,
    onInventoryChip: () -> Unit,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(/* … task 1's column, testTag(Tags.SCAN_ROOT) … */) {
        TextButton(onClick = onInventoryChip, modifier = Modifier.testTag(Tags.SCAN_INVENTORY_CHIP)) {
            Text(active?.let { "${it.name} · ${it.role().wire}" } ?: "Choose an inventory")
        }
        noticeText(notice)?.let { line ->
            Text(text = line, modifier = Modifier.testTag(Tags.SCAN_NOTICE))
            TextButton(onClick = onDismissNotice) { Text("Dismiss") }
        }
        // … task 1's status line and the debug scan.state caption, unchanged …
    }
}

private fun noticeText(notice: SessionNotice?): String? =
    when (notice) {
        is SessionNotice.AccessLost -> "You no longer have access to ${notice.inventoryName}"
        SessionNotice.Offline -> "No connection"
        else -> null // SignedOut belongs to SignIn (6.2)
    }
```

(added imports: `androidx.compose.material3.TextButton`, `com.taldro.app.api.generated.models.InventorySummary`, `com.taldro.app.auth.SessionNotice`, `com.taldro.app.auth.role`.)

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, replace task 3's `MainNavHost`, its KDoc included — it gains the `InventoriesRoute` destination, the chip wiring and the pick-an-inventory navigation (`SignInNavHost` is untouched). Task 3's `entry` / `onEntryChanged` pair stays exactly where it is: it is the only thing that keeps `Navigator.itemOnTop` current, which `openItemFromScan`, `pushItem` and `openAncestor` read:

```kotlin
/**
 * Starts on Scan and never pops it. While `Session.mustPickInventory` is true — a restore or a login that left
 * nothing selected, or 6.8 phase three with zero or several inventories left — Inventories is kept on top.
 *
 * Provisional arity: task 7 hoists the NavHostController and the Navigator into TaldroApp and this becomes
 * `MainNavHost(graph, nav, navigator)`. Keep the one-parameter form here; do not anticipate the hoist.
 */
@Composable
fun MainNavHost(graph: AppGraph) {
    val nav = rememberNavController()
    val navigator = remember(nav) { graph.navigatorFactory(nav) }
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(entry) { navigator.onEntryChanged(entry) }
    val active by graph.session.active.collectAsStateWithLifecycle()
    val notice by graph.session.notice.collectAsStateWithLifecycle()
    val mustPick by graph.session.mustPickInventory.collectAsStateWithLifecycle()

    // Inventories opens when the flag turns true, or is already true on the first composition (restore() raised it
    // before this graph existed), and again after a Back that left it: the app cannot run without an inventory
    // (4.2). The live value decides, not the composed one, so the pop to Scan that follows a selection never opens
    // it again. Scan is never popped (Global Constraints), so popping to it and pushing is exactly the spec's
    // popUpTo(ScanRoute).
    LaunchedEffect(mustPick, entry) {
        val top = entry?.destination ?: return@LaunchedEffect
        if (graph.session.mustPickInventory.value && !top.hasRoute(InventoriesRoute::class)) {
            navigator.popToScan()
            navigator.openInventories()
        }
    }

    CompositionLocalProvider(LocalNavigator provides navigator) {
        NavHost(navController = nav, startDestination = ScanRoute) {
            composable<ScanRoute> {
                ScanScreen(
                    debug = graph.debug,
                    active = active,
                    notice = notice,
                    onInventoryChip = navigator::openInventories,
                    onDismissNotice = graph.session::clearNotice,
                )
            }
            composable<InventoriesRoute> {
                val vm = viewModel { graph.inventoriesViewModel() }
                InventoriesScreen(vm = vm, canGoBack = active != null, onDone = navigator::popToScan)
            }
        }
    }
}
```

(added imports: `androidx.lifecycle.compose.collectAsStateWithLifecycle`, `androidx.navigation.NavDestination.Companion.hasRoute` — the one task 3's `Navigator` uses for `ItemRoute` — and `com.taldro.app.ui.screens.InventoriesScreen`; `InventoriesRoute` is in this package.)

- [ ] **Step 13: `AppGraph` and `TestGraph`**

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, keep task 3's parameters in their order and with their modifiers (`engine`, `private val tokenStore`, `val clock`, `val scope`, `val debug`, `val forceNoIndex`, `private val launchBaseUrl` — `boot()` reads `tokenStore` and `launchBaseUrl`, and `clock` is a property of the graph) and the `@Suppress("LongParameterList")` the README puts on `AppGraph`, and add `stateDispatcher` last, defaulted, so no existing call site changes:

```kotlin
@Suppress("LongParameterList")
class AppGraph(
    engine: HttpClientEngine,
    private val tokenStore: TokenStore,
    val clock: AppClock,
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
    private val launchBaseUrl: String? = null,
    /** The one writer (Global Constraints): every ScanMachine reduction and every cache mutation runs here. */
    val stateDispatcher: CoroutineDispatcher = Dispatchers.Default.limitedParallelism(1),
) {
    // … sessionCommands, activeInventory, baseUrl, client (tasks 2, 3) …
    val listCache: ListCache = ListCache(stateDispatcher, clock = clock)
    val account: AccountRepository = AccountRepository(client)
    val inventories: InventoryRepository = InventoryRepository(client, listCache, activeInventory)
    // … session, built last, now with the one part this task fills …
    val session: Session =
        Session(
            store = tokenStore,
            client = client,
            activeInventory = activeInventory,
            parts = SessionParts(listCache = listCache),
            commands = sessionCommands,
            scope = scope,
        )

    fun inventoriesViewModel() = InventoriesViewModel(session, inventories, activeInventory)
    // … navigatorFactory, signInViewModel(), boot(), and the last init statement:
    //     client.onUnauthorized = { scope.launch { session.signOut(SignOutReason.Expired) } }
}
```

(added imports: `com.taldro.app.cache.ListCache`, `com.taldro.app.repo.InventoryRepository`, `com.taldro.app.vm.InventoriesViewModel`, `kotlinx.coroutines.CoroutineDispatcher`, `kotlinx.coroutines.Dispatchers`.) Task 5 edits the same constructor, the same `SessionParts(…)` call and `TestGraph`'s construction; if it merged first, keep its `scanner`, `codeScanner` and `haptics` parameters where it put them and its `scanner = scanner` argument, and add this task's `stateDispatcher` and `listCache = listCache` beside them — never take one side wholesale.

In `app/shared/src/commonTest/kotlin/com/taldro/app/fake/TestGraph.kt`, hand the graph the test dispatcher as its writer and add the two shortcuts:

```kotlin
    val graph: AppGraph =
        AppGraph(
            engine = server.engine,
            tokenStore = tokenStore,
            clock = clock,
            scope = scope,
            debug = true,
            forceNoIndex = forceNoIndex,
            launchBaseUrl = launchBaseUrl,
            stateDispatcher = dispatcher,
        )

    val lists get() = graph.listCache
    val inventories get() = graph.inventories
```

- [ ] **Step 14: Run the tests, lint, commit**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.cache.*' --tests 'com.taldro.app.auth.*' \
  --tests 'com.taldro.app.repo.*' --tests 'com.taldro.app.vm.*'
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
cd ..
```

Expected: `BUILD SUCCESSFUL` three times. `ListCacheTest` 10 tests, `RoleTest` 3, `InventoryRepositoryTest` 6, `InventoriesViewModelTest` 8, `SessionTest` 27 (task 3's 17 plus this task's 10), `SignInViewModelTest` unchanged — all green, and no ktlint or detekt finding. `ktlintFormat` runs on its own and outside the build cache: named with `ktlintCheck`, Gradle can schedule the check first (`org.gradle.parallel=true`), and a cache hit restores the format task without rewriting a file (`org.gradle.caching=true`). `max_line_length = 120` (`app/.editorconfig`) is not auto-correctable, so a line that drifts past it in a copy is wrapped by hand and the check rerun.

```bash
git add app/shared/src/commonMain/kotlin/com/taldro/app/cache app/shared/src/commonTest/kotlin/com/taldro/app/cache
git commit -m "feat(app): list cache with TTL, stale-while-revalidate and write-recency eviction"
git add app/shared/src/commonMain/kotlin/com/taldro/app/auth app/shared/src/commonMain/kotlin/com/taldro/app/repo \
        app/shared/src/commonTest/kotlin/com/taldro/app/auth app/shared/src/commonTest/kotlin/com/taldro/app/repo \
        app/shared/src/commonTest/kotlin/com/taldro/app/fake
git commit -m "feat(app): inventory repository, role gating and the inventory-gone rule"
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm app/shared/src/commonMain/kotlin/com/taldro/app/ui \
        app/shared/src/commonMain/kotlin/com/taldro/app/di app/shared/src/commonTest/kotlin/com/taldro/app/vm \
        app/shared/build.gradle.kts
git commit -m "feat(app): inventories screen, inventory chip and the pick-an-inventory navigation"
```

- [ ] **Step 15: The sign-in subflow and flows `01` and `03`**

`subflows/` is a subdirectory of `flows/`, which is what keeps `maestro test app/e2e/flows` from running the subflow as a flow of its own (spec 9.4); every later task's flow starts with it.

Create `app/e2e/flows/subflows/sign-in.yaml`:

```yaml
appId: com.taldro.app.debug
---
# The sign-in every flow but 01 and 02 starts with (spec 9.4). The throwaway user is a member of two
# inventories, so Inventories is always shown after a cleared state and the flow picks the seeded one by id.
- launchApp:
    clearState: true
    arguments:
      base_url: ${BASE_URL}
      force_no_index: ${FORCE_NO_INDEX}
- extendedWaitUntil:
    visible:
      id: "signin.root"
    timeout: 15000
- tapOn:
    id: "signin.email"
- inputText: ${E2E_EMAIL}
- tapOn:
    id: "signin.password"
- inputText: ${E2E_PASSWORD}
- hideKeyboard
- tapOn:
    id: "signin.submit"
- extendedWaitUntil:
    visible:
      id: "inventories.root"
    timeout: 15000
- tapOn:
    id: "inventories.row.${E2E_INVENTORY_ID}"
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 15000
- assertVisible:
    id: "scan.state"
    text: "Idle"
```

Create `app/e2e/flows/01-login.yaml`:

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
# SignIn -> Inventories -> Scan (spec 9.4). One of the two flows that launch themselves: it is the sign-in
# screen it exercises, so it cannot start with the subflow.
- launchApp:
    clearState: true
    arguments:
      base_url: ${BASE_URL}
      force_no_index: ${FORCE_NO_INDEX}
- extendedWaitUntil:
    visible:
      id: "signin.root"
    timeout: 15000
- tapOn:
    id: "signin.email"
- inputText: ${E2E_EMAIL}
- tapOn:
    id: "signin.password"
- inputText: ${E2E_PASSWORD}
- hideKeyboard
- tapOn:
    id: "signin.submit"
- extendedWaitUntil:
    visible:
      id: "inventories.root"
    timeout: 15000
- assertVisible:
    id: "inventories.row.${E2E_INVENTORY_ID}"
- tapOn:
    id: "inventories.row.${E2E_INVENTORY_ID}"
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 15000
- assertVisible:
    id: "scan.state"
    text: "Idle"
- assertVisible:
    id: "scan.inventoryChip"
```

Create `app/e2e/flows/03-create-inventory.yaml`:

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
# Scan -> Inventories -> create -> Scan -> switch back (spec 9.4). The created inventory's id is minted by the
# server and is not exported by the runner, so the flow asserts the switch through scan.root and then switches
# back by the seeded id. The runner's teardown deletes every inventory this user owns, which is this one.
- runFlow: subflows/sign-in.yaml
- tapOn:
    id: "scan.inventoryChip"
- extendedWaitUntil:
    visible:
      id: "inventories.root"
    timeout: 15000
- tapOn:
    id: "inventories.create"
- tapOn:
    id: "inventories.createName"
- inputText: "e2e created ${RUN_ID}"
- hideKeyboard
- tapOn:
    id: "inventories.createConfirm"
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 15000
- assertVisible:
    id: "scan.state"
    text: "Idle"
- tapOn:
    id: "scan.inventoryChip"
- extendedWaitUntil:
    visible:
      id: "inventories.root"
    timeout: 15000
- tapOn:
    id: "inventories.row.${E2E_INVENTORY_ID}"
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 15000
- assertVisible:
    id: "scan.state"
    text: "Idle"
```

```bash
git add app/e2e/flows
git commit -m "test(app): sign-in subflow and the login and create-inventory flows"
```

- [ ] **Step 15a: CI and `app:check` compile the instrumented tests**

Nothing in CI compiles `app/androidApp/src/androidTest`. The `app` job runs `:shared:testDebugUnitTest`,
`:androidApp:testDebugUnitTest`, `:androidApp:testReleaseUnitTest`, the metadata and Apple compiles and
`:androidApp:assembleDebug`, and none of those reaches the androidTest variant — so `SmokeTest` (task 1), and
`TestTagAuditTest` from task 14, break unnoticed on `main` and are found only by whoever next boots the emulator.
Compiling them needs no emulator, no device and no KVM.

In `.github/workflows/ci.yml`, in the `app` job, add one step after `Debug APK and release manifest guard` and
before the `upload-artifact` step. The job's `defaults.run.working-directory` is `app`, so the command carries no
`cd`:

```yaml
      # Nothing else in this job reaches the androidTest source set, so a rename in Tags or a changed screen
      # would break SmokeTest (and task 14's TestTagAuditTest) and stay green here. Compiling it needs no emulator.
      - name: Instrumented tests compile
        run: ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin
```

The task name carries no target suffix: `androidApp` is `com.android.application` + `kotlin-android`, not a
Kotlin Multiplatform module, so the androidTest variant's Kotlin task is `compileDebugAndroidTestKotlin` (the
`:shared:` equivalents are the ones that end in `Android`).

`.mise.toml`'s `app:check` is the local stand-in for that job — CLAUDE.md calls `mise run check` "what CI runs" —
so it gains the same Gradle task, in this same commit, or the two drift apart the moment the CI step lands. In
`.mise.toml`, under `[tasks."app:check"]`, extend the description and append the task to the one invocation:

```toml
description = "One Gradle build: ktlint, detekt, unit tests, the iOS compile, the debug APK, the manifest guard and the instrumented-test compile"
dir = "app"
run = '''
./gradlew --no-daemon ktlintCheck detekt \
  :shared:testDebugUnitTest :androidApp:testDebugUnitTest :androidApp:testReleaseUnitTest \
  :shared:compileCommonMainKotlinMetadata :androidApp:assembleDebug :androidApp:verifyReleaseManifest \
  :androidApp:compileDebugAndroidTestKotlin
'''
```

The comment above the table stays as it is, and so does the one difference that is left: `app:check` runs
neither `:shared:compileKotlinIosArm64` nor `:shared:compileKotlinIosSimulatorArm64`, because the README's
Global Constraints keep the Apple compiles a step of the CI `app` job alone, so that a task adding an `expect`
or an `actual` runs them in its own gate. This commit closes the androidTest gap and nothing else.

Run the Gradle task, check that `app:check` now carries it, and run the two linters the `workflows` job runs:

```bash
cd app && ./gradlew --no-daemon :androidApp:compileDebugAndroidTestKotlin && cd ..
mise tasks info app:check
mise run --skip-tools workflows:lint
```

Expected: `BUILD SUCCESSFUL`; then a `Run:` block whose last line is `:androidApp:compileDebugAndroidTestKotlin`
(which is also proof the TOML still parses) and a `Description:` ending in `the instrumented-test compile`; then
`actionlint` and `zizmor` both silent. (`--skip-tools` for the reason the job itself gives: `mise run` would
otherwise install the whole `[tools]` table to lint one YAML file.)

```bash
git add .github/workflows/ci.yml .mise.toml
git commit -m "ci: compile the instrumented tests in the app job and in app:check"
```

- [ ] **Step 16: Gate**

The README task index row for task 4: `ListCacheTest` (TTL, stale, invalidate, write-recency, cross-thread), `InventoriesViewModelTest` (create, join by returned `id`, switch, empty, reason), `SessionTest` extended (`selectInventory` order, `onInventoryGone` ×3 without self-deadlock, `gone` collection, `SwitchInventory` with null pipeline), `run.sh --flows 01,03`.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-04-inventories/app
export ANDROID_HOME="$HOME/Android/Sdk"
./gradlew --no-daemon :shared:testDebugUnitTest \
  --tests 'com.taldro.app.cache.ListCacheTest' --tests 'com.taldro.app.auth.RoleTest' \
  --tests 'com.taldro.app.auth.SessionTest' --tests 'com.taldro.app.repo.InventoryRepositoryTest' \
  --tests 'com.taldro.app.vm.InventoriesViewModelTest'
```

Expected: `BUILD SUCCESSFUL`; under `shared/build/test-results/testDebugUnitTest/`, `TEST-com.taldro.app.cache.ListCacheTest.xml` reports `tests="10" … failures="0"`, `TEST-com.taldro.app.auth.RoleTest.xml` `tests="3"`, `TEST-com.taldro.app.auth.SessionTest.xml` `tests="27"` (task 3's 17 plus this task's 10), `TEST-com.taldro.app.repo.InventoryRepositoryTest.xml` `tests="6"` and `TEST-com.taldro.app.vm.InventoriesViewModelTest.xml` `tests="8"`, all with `failures="0"`.

```bash
./gradlew --no-daemon ktlintCheck detekt :androidApp:compileDebugAndroidTestKotlin
cd ..
set -a; . ./.env.e2e; set +a       # TALDRO_E2E_BASE_URL=https://staging.api.taldro.com, TALDRO_E2E_SEED_TOKEN
RUN_ID="$(date -u +%Y%m%dT%H%M%SZ)" app/e2e/run.sh --flows 01,03
```

Expected: `BUILD SUCCESSFUL` for the lints and the instrumented-test compile (the same task step 15a put in the `app` job and in `app:check`); then the runner boots `taldro-e2e`, installs the debug APK, runs `SmokeTest` and leaves the app installed (step 1a's property, without which the first `launchApp` below fails), seeds pass 1 and Maestro reports

```
[Passed] 01-login
[Passed] 03-create-inventory
2/2 Flows Passed
```

ending with `run <RUN_ID>: OK` and the teardown leaving no `e2e-<RUN_ID>*` inventory — including the one flow `03` created. Screenshots, the flow report and `logcat.txt` are in `app/e2e/out/<RUN_ID>/`; attach them to the PR and name the `RUN_ID` (README conventions). Report the run as a staging run; if staging was down and `TALDRO_E2E_BASE_URL=http://10.0.2.2:8090` was used instead, say so.

Open the PR: `feat(app): inventories, list cache and role gating`, describing what the task does, the instrumented-test compile the `app` job and `app:check` both gain (step 15a) and, if step 1a applied, the `run.sh` install property, every gate command with its summary line, the `RUN_ID`, the README amendments below, and what is deliberately left out — members and invite management (task 13), the `children:` and `trash` keys the `ListCache` is already shaped for (tasks 6 and 10), and the `Scan` chip's Stow and camera modes (tasks 9 and 12). Then wait for the checks and merge:

```bash
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
gh pr merge "$(gh pr view --json url -q .url)" --squash
```

The first command is CLAUDE.md's merge gate; the merge runs only after it exits 0.

## Plan defects found

1. **The README's `cache` block is task 4's old shape.** It fixes `ListCache(dispatcher, capacity = 32)` with `flow`, `invalidate`, `clear`, `put(key, value)`, `peek(key)` and `object ListKeys { INVENTORIES; CHILDREN; TRASH; children(parentId) }`. This task ships the clock seam (`clock: AppClock = SystemClock`, without which no TTL is testable), `put(key, value, ttl = ListKeys.ttlOf(key))`, `clear(except: String? = null)` (spec 6.2 step 3: a selection clears everything but the per-account `inventories` entry; sign-out and 6.8 clear it all), `keys()`, `ListKeys.INVENTORIES_TTL / CHILDREN_TTL / TRASH_TTL / ttlOf(key)` and `Bounded.size`, and states the two edges the tests pin: staleness is `age >= ttl` (so a zero TTL is always stale) and an unknown key's TTL is `Duration.INFINITE`. The README's `auth` block already defaults `ListCachePart.put`'s `ttl` to `ListKeys.ttlOf(key)`, which its own `cache` block does not declare; its `ListCachePart` line and the `cache` block's `ListCache` both need `clear`'s `except`. Amend those README sections in this PR, or tasks 6 and 10 will call the old shape.
2. **`Session.refreshInventories` returns its result, and `mustPickInventory` is new.** Spec 6.2 still writes `suspend fun refreshInventories()` and names no pick signal. `onInventoryGone` phase one has to distinguish "still listed" from "the refetch failed" (it wipes the active inventory on the strength of that answer), and `InventoriesViewModel.refresh()` renders the error code, so it returns `ApiResult<List<InventorySummary>>` here. `mustPickInventory: StateFlow<Boolean>` is this plan's name for what restore (6.2: "else `Inventories` is shown"), a login with several or no inventories, and 6.8 phase three need. It is a state, not an event, because `restore()` raises it inside `boot()`, before the Main graph exists to subscribe. The README's `auth` block and spec 6.2 should both carry it.
3. **`AppGraph.stateDispatcher` is a constructor parameter.** The README's `di` block lists it among the properties only, and its final constructor has no slot for it. `TestGraph` must hand the graph the test dispatcher so that `advanceUntilIdle()` is a barrier for cache writes, so it is the trailing, defaulted `val stateDispatcher` parameter here; the `di` block's constructor should show it.
4. **`com.taldro.app.auth.Role` collides with the generated `com.taldro.app.api.generated.models.Role`.** From task 13 the members code needs both. The discipline written into `Role.kt` here is: the app enum keeps the plain name, the generated one is imported aliased (`as WireRole`) where both are needed. Worth a line in the README's `auth` block.
5. **6.8 phase three has no named navigation mechanism.** The spec says the `Main` graph "navigates to `Inventories` with `popUpTo(ScanRoute)`", but `Navigator` (task 3) has only the plain `openInventories()` and `popToScan()`. `MainNavHost` collects `Session.mustPickInventory` and, while it is true and Inventories is not on top, calls both in order, which is the same back stack because `Scan` is never popped; a `Navigator.openInventoriesClearingStack()` would state it better.
6. **Nothing outside the emulator compiled the instrumented tests, and `mise run check` had drifted from CI.** `SmokeTest` — task 14's `TestTagAuditTest` after it — could break on `main` unnoticed until someone booted an AVD, so step 15a puts `:androidApp:compileDebugAndroidTestKotlin` into the CI `app` job and, in the same commit, into `.mise.toml`'s `app:check`, which CLAUDE.md calls "what CI runs". Unlike defects 1–5, this one owes the README nothing: its "Lints" and TDD bullets, its `.mise.toml` and `ci.yml` file-structure lines and this task's index row already record both halves. One difference survives on purpose: `app:check` runs neither `:shared:compileKotlinIosArm64` nor `:shared:compileKotlinIosSimulatorArm64`, because the README's Global Constraints make that exclusion the reason a task adding an `expect` or an `actual` runs the Apple compiles in its own gate (tasks 3, 5, 12 and 13) — closing it would rewrite those four gates, which is not this task's to do.
