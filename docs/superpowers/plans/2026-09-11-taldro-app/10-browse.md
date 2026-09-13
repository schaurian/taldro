# Task 10: Browse

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/BrowseViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/BrowseScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ItemRow.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/Breadcrumb.kt`
- Create: `app/e2e/flows/11a-restore.yaml` (this task's only flow file: `13-create-and-tag.yaml`, which proves **New item** end to end, belongs to task 11, because `ItemRoute` has no destination until then)
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (the Browse constants and builders, appended to `all`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt` (the `BrowseRoute` destination composes `BrowseScreen`; the `ScanRoute` destination passes `ScanScreen` its `onBrowse`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt` (the `ScanNavigationCollector` call in the `Main` branch passes the sheet's pickers their way into Browse), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt` (`popBrowseTo` takes the whole `BrowseRoute`), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`fun browseViewModel(route: BrowseRoute)`)
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/BrowseViewModelTest.kt`

**Interfaces:**
- Consumes (every name as the README's Shared interfaces and Test harness interface give it, corrected to what tasks 6–8 actually merged — the merged code wins, Global Constraints):
  - `ui/nav` (tasks 3, 7): `BrowseRoute(parentId, pickMoveOf, pickAttachTag)`, `ItemRoute(id)`; `Navigator.openBrowse(route: BrowseRoute)`, `popBrowseTo(parentId: String?)` (its only caller is this screen, and step 9 changes it to take the whole route — Plan defects, item 3), `back(): Boolean`, and `pushItem(id)`, which a row body reaches only from task 11 on (below); `MainNavHost(graph, nav, navigator)`, whose `composable<ScanRoute>` calls `ScanScreen(vm, navigator, debug, notice, onDismissNotice)` and leaves `onBrowse: () -> Unit = {}` at task 7's default — the wiring point this task fills, so that `scan.browse` reaches this screen. `MainNavHost` declares no `composable<ItemRoute>` until task 11, and `NavHostController.navigate` throws for a route without a destination, so nothing on `main` may navigate to one before then (Plan defects, item 6).
  - `ui` (task 8), in `TaldroApp.kt`: `@Composable fun ScanNavigationCollector(navigation: SharedFlow<ScanEffect>, onOpenItem: (String) -> Unit = {}, onOpenBrowse: (BrowseRoute) -> Unit = {})`, composed in `TaldroApp`'s `Main` branch beside `MainNavHost` as `ScanNavigationCollector(graph.pipeline.navigation)`. It turns the sheet's `ScanEffect.PickMoveTarget(itemId)` (**Put in box…**) and `ScanEffect.PickAttachTarget(tag)` (**Attach to an existing item…**) into `BrowseRoute(pickMoveOf = itemId)` / `BrowseRoute(pickAttachTag = tag)` and hands each to `onOpenBrowse`, which task 8 leaves at its `{}` default because `BrowseRoute` has no destination before this task — the wiring point this task fills in the same step as the destination. `onOpenItem` stays at its default for task 11.
  - `repo` (task 6): `ItemRepository.children(parentId: String?, limit: Int = 1000): ApiResult<ItemsPage>` (stores the page under `ListKeys.children(parentId)`), `create(body: CreateItem): ApiResult<ItemDto>` (it applies the returned `ItemDto` and invalidates `ListKeys.children(parentId)` itself), `search(q: String, limit: Int = 50): ApiResult<ItemsPage>`, `get(id): ApiResult<ItemDetail>` (the body is `ItemDto` flattened plus `path: List<PathEntry>`), `restore(id): ApiResult<ItemDto>`; `fun ItemDetail.toItem(): ItemDto` in `com.taldro.app.repo` (the field-by-field copy into `ItemDto`; it takes no argument); `TrashRepository.list(): ApiResult<List<TrashEntry>>`, `purge(id): ApiResult<Unit>`, `purgeAll(): ApiResult<Unit>`.
  - `cache` (tasks 4, 6): `ItemCache.get(id): ItemDto?`; `ListCache.peek<T>(key): Cached<T>?` (`Cached(value, fetchedAt, stale)`), `ListCache.put<T>(key, value, ttl = ListKeys.ttlOf(key))`; `ListKeys.CHILDREN`, `ListKeys.children(parentId)`.
  - `index` (task 6): `TagIndex.isDescendant(itemId, ofId): Boolean`, `byId(itemId): IndexEntry?`.
  - `auth` (tasks 3, 4): `ActiveInventory.current: StateFlow<InventorySummary?>`; `InventorySummary.role(): Role`, `Role.canEdit`.
  - `scan` (tasks 7, 8): `ScanPipeline.perform(controller: JobController, r: Resolution)`, `ScanPipeline.navigation: SharedFlow<ScanEffect>` carrying `ScanEffect.PickedInBrowse(itemId: String?)` for a **qualifying** `Here` — task 7's private pick path (`ScanPipeline.kt:324–346`, reached from `scanned()` — it is not a callable interface) runs while `ScanContext.host == Browse` with a pick mode set, applies the moved-item / descendant guard of 4.7 itself, plays `Feedback.RESOLVED` on a qualifying pick and `Feedback.NEUTRAL` on anything else, emits the effect only when it qualifies and leaves `ScanPipeline.state` at `Idle` (task 7's `a_pick_context_selects_the_target_and_leaves_the_state_idle`). This view model therefore only records the selection and plays **no** haptic of its own; `Resolution.Here(tag, item, inventory, elsewhere)`, `Resolution.Unknown(tag)`.
  - `job` / `tape` (tasks 7, 8): `ControllerFactory.from(ref: JobRef): JobController`; `JobRef.Move(itemId, targetParentId)`, `JobRef.Link(itemId)`; `Tape.rows: StateFlow<List<TapeRow>>`; `RowStatus`, `RefusalReason`.
  - `images` (task 6): `fun ItemDto.thumbRef(): ImageRef?`; Coil's singleton loader, installed by `TaldroApplication` from `AppGraph.images` (`SingletonImageLoader.setSafe`), which is what `TapeRowView` (task 7) already draws through — `AppGraph.images` is `ImageLoader?`, so no screen of this task takes a loader parameter (the README's rule under its `ui.components` block).
  - `ui` (tasks 1, 7, 8), the composables this task calls: `@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)` (sizes itself to the bottom 40 %); `@Composable fun ErrorBanner(error: TaldroError, tag: String, codeTag: String, modifier: Modifier = Modifier, retryTag: String? = null, onRetry: (() -> Unit)? = null)` (it renders the code on the `codeTag` node and composes **Retry** only when both `retryTag` and `onRetry` are given); `@Composable fun ProgressHairline(visible: Boolean, modifier: Modifier = Modifier)`; `@Composable fun HoldToConfirm(onConfirmed: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, holdMillis: Long = 600L, content: @Composable RowScope.() -> Unit)` (task 8's slot form; every call below names its arguments); `Typography.itemName`, `Typography.body`; `@Composable fun ScanContextProvider(graph, nav)` (task 7: it derives `ScanHost.Browse`, `pickMoveOf` and `pickAttachTag` from the `BrowseRoute` entry itself); the README's rule for reporting `ScanContext.dirty` — a screen with unsaved text input writes `AppGraph.scanContext` itself and sends `FieldSettled`, and a screen with none reports nothing.
  - Generated models (task 6 records the names the generator emits; the API's struct names win over the README's): `ItemDto` (`id`, `name`, `parentId`, `childCount: Long`, `tags`, `deletedAt`, `image?.thumbUrl`), `ItemDetail` (`ItemDto`'s fields flattened plus `path: List<PathEntry>`), `ItemsPage` (`items`, `nextCursor`), `TrashEntry` (`item`, `contains: Long`), `PathEntry` (`id`, `name`), `CreateItem` (the `POST` body; `name` is required and `tags` optional, so a create with `tags` absent is the tagless one of 4.7), `InventorySummary`, all in `com.taldro.app.api.generated.models`.
  - Test harness: `TestGraph(scheduler, forceNoIndex)` with `graph`, `server`, `clock`, `scanner`, `haptics`, `pipeline`, `tape`, `index`, `items`, `cache`, `lists`, `active`, `trash`, `controllers`, `signedIn`, `scanContext` (`forceNoIndex` defaults to `true`, task 3, so the tag index stays empty in tests that are not about it; the pickers here read the index — the descendant guard of 4.7, in this view model and in `ScanPipeline.pick` — so every `TestGraph` of this task passes `forceNoIndex = false`); `FakeTaldroServer` (`addUser`, `addItem`, `trashItem`, `addMember`, `item`, `requests` — each `Recorded.path` drops `/api/v1` and keeps its leading slash, `/inventories/{inv}/items` — `clearRequests`, `fail`, `failNetwork`, `gate(method, pathPrefix, exact = false): Gate` with `arrived` / `release`), `FakeTaldroServer.seedInventory(owner, name): Seeded` (`inventory`, `boxA`, `boxB`, `itemInB`, `itemA`, `itemC`, `itemD`, `trashed`), `FakeTagScanner.emit`, `FakeHaptics.playedFeedback()` / `clear()`, `FakeClock.advance`. The fake's `MockEngine` answers on `Dispatchers.Unconfined` (task 3 set it, task 6's replacement keeps it), so `advanceUntilIdle()` is a barrier for a request the fake answers; a request a `Gate` holds stays out until the test completes `release`.
  - Runner (tasks 1, 3, 4): `app/e2e/run.sh --flows 11a`, `subflows/sign-in.yaml`, the exports `E2E_TRASHED_BROWSE_ID`, `E2E_TAG_TRASHED`.
- Produces:
  - `package com.taldro.app.vm`: `enum class BrowseTab { Items, Trash }`; `sealed interface PickMode { MoveTarget(itemId); AttachTarget(tag) }`; `sealed interface PickSelection { None; Root; Target(id) }`; `data class BrowseRow(item: ItemDto, enterable: Boolean, disabled: Boolean, selected: Boolean)`; `data class BrowseUiState(tab, parentId, pickMode, inventoryName, query, crumbs: List<PathEntry>, rows: List<BrowseRow>, capped: Int?, trash: List<TrashEntry>, trashCapped, loading, selection, targetName: String?, movedItem: ItemDto?, busy, creating: Boolean, createName: String, error: TaldroError?, canEdit) { val searching; val canPickHere; val canShowCreate; val canCreate }`; `sealed interface BrowseEvent { OpenItem(id); EnterLevel(route: BrowseRoute); PopToLevel(route: BrowseRoute); PopBack }`; `class BrowseViewModel(route: BrowseRoute, items: ItemRepository, trashRepo: TrashRepository, cache: ItemCache, index: TagIndex, lists: ListCache, active: ActiveInventory, pipeline: ScanPipeline, controllers: ControllerFactory, tape: Tape) : ViewModel { val state: StateFlow<BrowseUiState>; val events: SharedFlow<BrowseEvent>; fun setQuery(q: String); fun setTab(tab: BrowseTab); fun retry(); fun open(id: String); fun enter(id: String); fun up(); fun crumb(id: String?); fun select(id: String); fun selectRoot(); fun pickHere(); fun cancelPick(); fun restore(id: String); fun purge(id: String); fun emptyTrash(); fun toggleCreate(); fun setCreateName(name: String); fun create() }`, with `companion object { SEARCH_DEBOUNCE_MS; SEARCH_LIMIT; LEVEL_LIMIT; TRASH_CAP; TOP_LEVEL; PATH }`.
  - The `ListCache` key `children:path:<itemId>` holding the crumb list of one level (this task owns it; it shares the `children:` prefix so 6.4's `ListCache.invalidate("children:")` and its 30 s TTL both apply — Plan defects, item 1).
  - `package com.taldro.app.ui.components`: `@Composable fun ItemRow(item: ItemDto, rowTag: String, enterTag: String, onOpen: () -> Unit, onEnter: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean = false, subtitle: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null)`; `@Composable fun Breadcrumb(root: String?, rootTag: String?, crumbs: List<PathEntry>, tagFor: (String) -> String, onRoot: () -> Unit, onCrumb: (String) -> Unit, modifier: Modifier = Modifier)` (task 11's `Item` reuses it with `root = null`).
  - `package com.taldro.app.ui.screens`: `@Composable fun BrowseScreen(vm: BrowseViewModel, navigator: Navigator, modifier: Modifier = Modifier, onOpenItem: (String) -> Unit = {})` — `onOpenItem` is where a row body and a trash row's body go (spec 4.7's `Navigator.pushItem(id)`). This task's destination leaves it at its `{}` default, because `ItemRoute` has no destination yet; task 11 passes `onOpenItem = navigator::pushItem` when it declares one, exactly as it passes `ScanScreen`'s `onOpenItem`.
  - `package com.taldro.app.ui.nav`: `Navigator.popBrowseTo(route: BrowseRoute)`, replacing task 3's `popBrowseTo(parentId: String?)`; the `composable<BrowseRoute>` destination, and `onBrowse = { navigator.openBrowse(BrowseRoute()) }` on the `composable<ScanRoute>` destination's `ScanScreen` call.
  - `package com.taldro.app.ui` (`TaldroApp.kt`): `onOpenBrowse = navigator::openBrowse` on the `ScanNavigationCollector` call, so the sheet's **Put in box…** and **Attach to an existing item…** open the two pickers.
  - `package com.taldro.app.di`: `AppGraph.browseViewModel(route: BrowseRoute): BrowseViewModel`.
  - `Tags`: `BROWSE_ROOT`, `BROWSE_SEARCH`, `BROWSE_TAB_ITEMS`, `BROWSE_TAB_TRASH`, `BROWSE_CREATE`, `BROWSE_CREATE_NAME`, `BROWSE_CREATE_CONFIRM`, `BROWSE_UP`, `BROWSE_CRUMB_ROOT`, `BROWSE_EMPTY_TRASH`, `BROWSE_EMPTY`, `BROWSE_PICK_HERE`, `BROWSE_PICK_ROOT`, `BROWSE_PICK_CANCEL`, `BROWSE_ERROR`, `BROWSE_ERROR_CODE`, `BROWSE_ERROR_RETRY`; builders `browseCrumb(itemId)`, `browseRow(itemId)`, `browseEnter(itemId)`, `browseRestore(itemId)`, `browsePurge(itemId)`.
  - `app/e2e/flows/11a-restore.yaml`.

- [ ] **Step 1: Worktree, SDK location, and the names this task compiles against**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-10-browse -b app-10-browse origin/main
cd .claude/worktrees/app-10-browse
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > app/local.properties
git check-ignore -v app/local.properties
test -f app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ResolveSheet.kt ||
  { echo 'task 8 is not merged; stop'; exit 1; }
grep -n 'MoveController\|LinkTagController\|unbuilt' app/shared/src/commonMain/kotlin/com/taldro/app/job/ControllerFactory.kt
```

Expected: `app/local.properties` written with `sdk.dir=/home/schaurian/Android/Sdk` and reported as ignored by `.gitignore:/app/local.properties`, then `ResolveSheet.kt` present and `ControllerFactory.from` naming `MoveController` and `LinkTagController` rather than `unbuilt(ref)` (task 8 is merged; task 9 need not be). On `main` today neither is true: app tasks 1-7 are merged and 8 is not, all six arms of `from` are still `unbuilt(ref)`, and `pickHere()` would throw at runtime — so task 8 must merge before this task starts; the `test -f` is what stops you rather than a `git log` that prints nothing and exits 0. `app/local.properties` is per machine and gitignored, so every fresh worktree needs its own: `ANDROID_HOME` and `ANDROID_SDK_ROOT` are exported by no shell profile on this machine and `.mise.toml`'s `[env] ANDROID_HOME` (task 1) reaches `mise run app:*` only, so without it every bare `./gradlew` below dies at configuration with *SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local.properties file*. Anything that reaches for `adb`, `aapt2` or `apksigner` goes through `$HOME/Android/Sdk/platform-tools/…` or `…/build-tools/…`, never a bare name.

If `api/openapi.json` changed since the last app task: `mise run app:client` and commit `chore(app): regenerate client from api/openapi.json` first.

Confirm the generated model names, the repository signatures and the task-3, task-7 and task-8 seams this task compiles against (the committed client and the merged code are the authority, Global Constraints):

```bash
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
grep -rhoE "(data )?class (ItemDto|ItemDetail|ItemsPage|TrashEntry|PathEntry)\b" "$GEN" | sort -u
grep -rh '^package ' "$GEN/models" | sort -u
REPO=app/shared/src/commonMain/kotlin/com/taldro/app/repo
grep -nE 'suspend fun (get|children|search|restore)\(' "$REPO/ItemRepository.kt"
grep -nE 'fun ItemDetail.toItem\(' "$REPO/ItemRepository.kt"
grep -nE 'suspend fun (list|purge|purgeAll)\(' "$REPO/TrashRepository.kt"
FAKE=app/shared/src/commonTest/kotlin/com/taldro/app/fake
grep -n 'fun gate(' -A 4 "$FAKE/FakeTaldroServer.kt"
grep -n 'Unconfined' "$FAKE/FakeTaldroServer.kt"
grep -n 'forceNoIndex' "$FAKE/TestGraph.kt"
UI=app/shared/src/commonMain/kotlin/com/taldro/app/ui
grep -n -A 7 'fun ErrorBanner(' "$UI/components/ErrorBanner.kt"
grep -n -A 3 'fun ProgressHairline(' "$UI/components/ProgressHairline.kt"
grep -n 'fun popBrowseTo' -A 2 "$UI/nav/Navigator.kt"
grep -n 'onBrowse' "$UI/nav/TaldroNavHost.kt" "$UI/screens/ScanScreen.kt"
grep -n 'composable<' "$UI/nav/TaldroNavHost.kt"
grep -n -A 4 'fun ScanNavigationCollector(' "$UI/TaldroApp.kt"
grep -n -A 3 '^ *ScanNavigationCollector(' "$UI/TaldroApp.kt"
```

Expected: the five model names; the one package line `package com.taldro.app.api.generated.models`; `get(id): ApiResult<ItemDetail>`, `children`, `search`, `restore(id): ApiResult<ItemDto>`; `fun ItemDetail.toItem(): ItemDto`, with no parameter; the three trash calls; `fun gate(` with `method: String`, `pathPrefix: String` and `exact: Boolean = false`, answering a `Gate`; `dispatcher = Dispatchers.Unconfined` in the engine's config, beside the KDoc line that names it (task 3 set it, task 6's replacement keeps it); `val forceNoIndex: Boolean = true,` and the `forceNoIndex = forceNoIndex,` the harness hands its `AppGraph` (task 3); `ErrorBanner(error: TaldroError, tag: String, codeTag: String, modifier: Modifier = Modifier, retryTag: String? = null, onRetry: (() -> Unit)? = null)` and `ProgressHairline(visible: Boolean, modifier: Modifier = Modifier)` (task 7); `fun popBrowseTo(parentId: String?)` with its one `nav.popBackStack(BrowseRoute(parentId = parentId), inclusive = false)` line (task 3; step 9 replaces it); `onBrowse` in `ScanScreen.kt` only — `TaldroNavHost.kt` prints nothing, because task 7 left the Scan screen's **Browse** button on its `{}` default until this task passes it (step 9); `composable<SignInRoute>`, `composable<ScanRoute>` and `composable<InventoriesRoute>` — plus `composable<SettingsRoute>` and `composable<MembersRoute>` if task 13 merged first — and neither `composable<BrowseRoute>` nor `composable<ItemRoute>`; `fun ScanNavigationCollector(` with `navigation: SharedFlow<ScanEffect>`, `onOpenItem: (String) -> Unit = {}` and `onOpenBrowse: (BrowseRoute) -> Unit = {}`, and its one call, in the `Main` branch, handing it `graph.pipeline.navigation` and neither lambda (task 8; step 9 passes `onOpenBrowse`).

Every Kotlin block below is written with those names, and the README's Shared interfaces now pin the same set: `ItemDto` for the list, lookup and write response body, `ItemsPage` for one page, `ItemDetail` (`path` non-null) for what `ItemRepository.get` answers, with `toItem()` converting the second into the first. The package is pinned too: models in `com.taldro.app.api.generated.models`, apis in `…generated.apis` (README Global Constraints, task 2). If the committed client emits a name that still differs, that spelling wins — apply it to every block of this task and to nothing else, since the property names are identical either way.

- [ ] **Step 2: Failing test**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/BrowseViewModelTest.kt`. It runs the real graph over `FakeTaldroServer`: the pipeline, the machine, the resolver, the index and the controllers of tasks 6–8 all take part in the pick and scan-to-pick cases. `Dispatchers.setMain` points `viewModelScope` at the test scheduler.

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanState
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowStatus
import com.taldro.app.ui.nav.BrowseRoute
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class BrowseViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** The e2e shelf of spec 9.5 in memory, signed in as its owner, with the index built. */
    private class Shelf(val g: TestGraph, val s: Seeded) {
        val inv: String get() = s.inventory.id

        fun browse(route: BrowseRoute = BrowseRoute()): BrowseViewModel =
            BrowseViewModel(
                route = route, items = g.items, trashRepo = g.trash, cache = g.cache, index = g.index,
                lists = g.lists, active = g.active, pipeline = g.pipeline, controllers = g.controllers,
                tape = g.tape,
            )

        /** Recorded requests as (method, path after `/inventories/{inv}`), in order. */
        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

        fun listings(): List<FakeTaldroServer.Recorded> =
            g.server.requests.filter { it.method == "GET" && it.path.endsWith("/items") }
    }

    private suspend fun TestScope.shelf(): Shelf {
        // The pickers read the index (the descendant guard), so this graph builds it: TestGraph's default is off.
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        g.server.clearRequests()
        return Shelf(g, seeded)
    }

    /** Collects the view model's events for the rest of the test. */
    private fun TestScope.record(vm: BrowseViewModel): List<BrowseEvent> {
        val events = mutableListOf<BrowseEvent>()
        backgroundScope.launch { vm.events.collect { events += it } }
        runCurrent()
        return events
    }

    /**
     * Waits until [vm] has no fetch and no write in flight and [until] holds, then runs what that landing queued
     * on the scheduler (ListCache's writer, the collector of [record]). A case names the state an answer lands
     * in rather than waiting for the scheduler to go idle, so the wait says what it is for and still holds while
     * a `Gate` keeps a request out.
     */
    private suspend fun TestScope.settle(
        vm: BrowseViewModel,
        until: (BrowseUiState) -> Boolean = { true },
    ): BrowseUiState {
        vm.state.first { !it.loading && !it.busy && until(it) }
        runCurrent()
        return vm.state.value
    }

    // --- levels, crumbs, search ---

    @Test
    fun root_level_lists_live_root_items_with_the_root_crumb_only() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        val st = settle(vm)
        assertEquals(setOf(sh.s.boxA.id, sh.s.itemA.id, sh.s.itemD.id), st.rows.map { it.item.id }.toSet())
        assertTrue(st.crumbs.isEmpty())
        assertEquals("Home", st.inventoryName)
        assertTrue(st.rows.single { it.item.id == sh.s.boxA.id }.enterable)
        assertFalse(st.rows.single { it.item.id == sh.s.itemA.id }.enterable)
        assertNull(st.capped)
        assertNull(st.error)
        assertTrue(st.canEdit)
        val listing = sh.listings().single { it.query["parent"] == "root" }
        assertEquals("1000", listing.query["limit"])
    }

    @Test
    fun a_level_builds_crumbs_from_the_box_path_and_reuses_a_cached_path() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
        val st = settle(vm) { it.crumbs.isNotEmpty() }
        assertEquals(listOf(sh.s.boxA.id, sh.s.boxB.id), st.crumbs.map { it.id })
        assertEquals(listOf("e2e box A", "e2e box B"), st.crumbs.map { it.name })
        assertEquals(listOf(sh.s.itemInB.id), st.rows.map { it.item.id })
        val gets = sh.g.server.requests.count { it.path.endsWith("/items/${sh.s.boxB.id}") }
        assertEquals(1, gets, "one GET for the level box's path")
        assertEquals(sh.s.boxB.id, sh.listings().single().query["parent"])

        sh.g.server.clearRequests()
        val again = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
        settle(again) { it.crumbs.isNotEmpty() }
        assertEquals(st.crumbs, again.state.value.crumbs)
        assertEquals(
            0,
            sh.g.server.requests.count { it.path.endsWith("/items/${sh.s.boxB.id}") },
            "the path came from the ListCache memo the first level stored",
        )
    }

    @Test
    fun a_stale_cached_level_renders_before_the_refetch_lands() = runTest(dispatcher) {
        val sh = shelf()
        val first = sh.browse()
        assertEquals(3, settle(first).rows.size)
        sh.g.clock.advance(31.seconds)
        sh.g.server.addItem(sh.inv, "late arrival")
        val gate = sh.g.server.gate("GET", "/inventories/${sh.inv}/items")
        val second = sh.browse()
        gate.arrived.await()
        runCurrent()
        assertEquals(3, second.state.value.rows.size, "the cached page renders while the fetch is gated")
        assertTrue(second.state.value.loading)
        gate.release.complete(Unit)
        val st = settle(second)
        assertEquals(4, st.rows.size)
        assertFalse(st.loading)
    }

    @Test
    fun a_failed_level_fetch_shows_the_error_and_retry_reloads() = runTest(dispatcher) {
        val sh = shelf()
        // TaldroClient retries a GET once on IOException (6.1): two failures make one visible error.
        sh.g.server.failNetwork("GET", "/inventories/${sh.inv}/items", times = 2)
        val vm = sh.browse()
        val failed = settle(vm)
        assertIs<TaldroError.Network>(failed.error)
        assertTrue(failed.rows.isEmpty())
        vm.retry()
        val st = settle(vm)
        assertNull(st.error)
        assertEquals(3, st.rows.size)
    }

    @Test
    fun search_is_debounced_250ms_and_sent_verbatim() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        settle(vm)
        sh.g.server.clearRequests()
        vm.setQuery("e2e")
        vm.setQuery("e2e%_b")
        assertEquals("e2e%_b", vm.state.value.query)
        advanceTimeBy(200)
        runCurrent()
        assertTrue(sh.g.server.requests.none { it.query.containsKey("q") }, "nothing is sent before 250 ms")
        advanceTimeBy(100)
        runCurrent()
        settle(vm)
        val searches = sh.listings().filter { it.query.containsKey("q") }
        assertEquals(1, searches.size)
        assertEquals("e2e%_b", searches.single().query["q"], "escaping is the server's job")
        assertEquals("50", searches.single().query["limit"])
        assertFalse(searches.single().query.containsKey("parent"))
    }

    @Test
    fun search_results_are_capped_at_50_and_the_cursor_is_not_followed() = runTest(dispatcher) {
        val sh = shelf()
        repeat(60) { sh.g.server.addItem(sh.inv, "many $it") }
        val vm = sh.browse()
        vm.setQuery("many")
        // While a query is set the rows are the search results only, so they are empty until the search lands.
        val st = settle(vm) { it.rows.isNotEmpty() }
        assertEquals(50, st.rows.size)
        assertEquals(50, st.capped)
        val searches = sh.listings().filter { it.query.containsKey("q") }
        assertEquals(1, searches.size)
        assertFalse(searches.single().query.containsKey("cursor"))
        vm.setQuery("")
        advanceUntilIdle()
        assertEquals(63, vm.state.value.rows.size, "clearing the query shows the level again")
        assertNull(vm.state.value.capped)
    }

    // --- navigation events ---

    @Test
    fun row_body_opens_the_item_and_enter_drills_one_level_keeping_the_pick_mode() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        settle(vm)
        val events = record(vm)
        vm.open(sh.s.itemA.id)
        vm.enter(sh.s.boxA.id)
        runCurrent()
        assertEquals(
            listOf(
                BrowseEvent.OpenItem(sh.s.itemA.id),
                BrowseEvent.EnterLevel(BrowseRoute(parentId = sh.s.boxA.id)),
            ),
            events,
        )
        val picker = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
        settle(picker) { it.movedItem != null }
        val pickerEvents = record(picker)
        picker.enter(sh.s.boxA.id)
        runCurrent()
        assertEquals(
            listOf(BrowseEvent.EnterLevel(BrowseRoute(parentId = sh.s.boxA.id, pickMoveOf = sh.s.itemD.id))),
            pickerEvents,
        )
    }

    @Test
    fun crumbs_and_up_pop_to_the_level_that_shows_them() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
        settle(vm) { it.crumbs.isNotEmpty() }
        val events = record(vm)
        vm.crumb(sh.s.boxB.id)
        runCurrent()
        assertTrue(events.isEmpty(), "the crumb of the open level is a no-op")
        vm.crumb(sh.s.boxA.id)
        vm.crumb(null)
        vm.up()
        runCurrent()
        assertEquals(
            listOf(
                BrowseEvent.PopToLevel(BrowseRoute(parentId = sh.s.boxA.id)),
                BrowseEvent.PopToLevel(BrowseRoute()),
                BrowseEvent.PopBack,
            ),
            events,
        )

        // In a picker the levels are picker entries, so the route a crumb pops to carries the pick mode.
        val picker = sh.browse(BrowseRoute(parentId = sh.s.boxB.id, pickMoveOf = sh.s.itemD.id))
        settle(picker) { it.crumbs.isNotEmpty() && it.movedItem != null }
        val pickerEvents = record(picker)
        picker.crumb(sh.s.boxA.id)
        picker.crumb(null)
        runCurrent()
        assertEquals(
            listOf(
                BrowseEvent.PopToLevel(BrowseRoute(parentId = sh.s.boxA.id, pickMoveOf = sh.s.itemD.id)),
                BrowseEvent.PopToLevel(BrowseRoute(pickMoveOf = sh.s.itemD.id)),
            ),
            pickerEvents,
        )
    }

    // --- trash ---

    @Test
    fun trash_tab_lists_entries_and_refetches_after_restore() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        vm.setTab(BrowseTab.Trash)
        assertEquals(listOf(sh.s.trashed.id), settle(vm) { it.trash.isNotEmpty() }.trash.map { it.item.id })
        sh.g.server.clearRequests()
        vm.restore(sh.s.trashed.id)
        val st = settle(vm)
        assertEquals(listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"), sh.calls())
        assertTrue(st.trash.isEmpty())
        assertNull(sh.g.server.item(sh.inv, sh.s.trashed.id)!!.deletedAt)
        assertNull(st.error)
        assertFalse(st.busy)
    }

    @Test
    fun purge_and_empty_trash_refetch_the_listing() = runTest(dispatcher) {
        val sh = shelf()
        val extra = sh.g.server.addItem(sh.inv, "e2e trashed for browse", tags = listOf("e2e-item-trashed-browse"))
        sh.g.server.trashItem(sh.inv, extra.id)
        val vm = sh.browse()
        vm.setTab(BrowseTab.Trash)
        val listed = settle(vm) { it.trash.isNotEmpty() }
        assertEquals(setOf(sh.s.trashed.id, extra.id), listed.trash.map { it.item.id }.toSet())

        sh.g.server.clearRequests()
        vm.purge(extra.id)
        val purged = settle(vm)
        assertEquals(listOf("DELETE" to "/trash/${extra.id}", "GET" to "/trash"), sh.calls())
        assertNull(sh.g.server.item(sh.inv, extra.id))
        assertEquals(listOf(sh.s.trashed.id), purged.trash.map { it.item.id })

        sh.g.server.clearRequests()
        vm.emptyTrash()
        val emptied = settle(vm)
        assertEquals(listOf("DELETE" to "/trash", "GET" to "/trash"), sh.calls())
        assertTrue(emptied.trash.isEmpty())
        assertNull(sh.g.server.item(sh.inv, sh.s.trashed.id))
    }

    @Test
    fun not_trashed_on_restore_refreshes_silently() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        vm.setTab(BrowseTab.Trash)
        settle(vm) { it.trash.isNotEmpty() }
        sh.g.server.fail("POST", "/inventories/${sh.inv}/items/${sh.s.trashed.id}/restore", 409, "not_trashed")
        sh.g.server.clearRequests()
        vm.restore(sh.s.trashed.id)
        val st = settle(vm)
        assertNull(st.error)
        val calls = sh.calls()
        assertEquals(
            listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"),
            calls.take(2),
            "the 409 is swallowed and the listing is refetched",
        )
        // 6.4 runs TagIndex.refresh() for the 409 too; its debounce and its paged listing land afterwards.
        assertTrue(calls.drop(2).all { it == "GET" to "/items" }, "only the index rebuild follows: $calls")
        assertEquals(listOf(sh.s.trashed.id), st.trash.map { it.item.id }, "nothing was restored")
    }

    @Test
    fun a_viewer_gets_no_trash_actions() = runTest(dispatcher) {
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        val viewer = g.server.addUser("viewer@example.com")
        g.server.addMember(seeded.inventory.id, viewer, "viewer")
        g.signedIn(viewer, seeded.inventory.id)
        val vm = Shelf(g, seeded).browse()
        assertFalse(settle(vm).canEdit)
        assertFalse(vm.state.value.canShowCreate)
        // Drive the panel, do not merely read the flag: `creating` is false by default, so a case that only
        // asserts `canShowCreate` passes even if `create()` forgot its guard.
        g.server.clearRequests()
        vm.toggleCreate()
        vm.setCreateName("x")
        vm.create()
        advanceUntilIdle()
        assertTrue(g.server.requests.none { it.method == "POST" }, "a viewer writes nothing")
    }

    // --- MoveTarget ---

    @Test
    fun move_target_disables_the_moved_item_and_its_descendants_and_selects_a_row() = runTest(dispatcher) {
        val sh = shelf()
        val root = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
        settle(root) { it.movedItem != null }
        assertTrue(root.state.value.rows.single { it.item.id == sh.s.boxA.id }.disabled)
        assertFalse(root.state.value.rows.single { it.item.id == sh.s.itemA.id }.disabled)
        root.select(sh.s.boxA.id)
        assertEquals(PickSelection.None, root.state.value.selection, "a disabled row cannot be selected")
        root.select(sh.s.itemA.id)
        assertEquals(PickSelection.Target(sh.s.itemA.id), root.state.value.selection)
        assertTrue(root.state.value.rows.single { it.item.id == sh.s.itemA.id }.selected)
        assertEquals("e2e item A", root.state.value.targetName)
        root.select(sh.s.itemA.id)
        assertEquals(PickSelection.None, root.state.value.selection, "tapping it again clears the selection")
        assertEquals("Top level", root.state.value.targetName)
        root.selectRoot()
        assertEquals(PickSelection.Root, root.state.value.selection)

        val inA = sh.browse(BrowseRoute(parentId = sh.s.boxA.id, pickMoveOf = sh.s.boxA.id))
        val st = settle(inA) { it.crumbs.isNotEmpty() }
        assertEquals(setOf(sh.s.boxB.id, sh.s.itemC.id), st.rows.map { it.item.id }.toSet())
        assertTrue(st.rows.all { it.disabled }, "everything inside the moved box is a descendant")
    }

    @Test
    fun move_here_performs_a_move_row_and_pops_on_done() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
        val ready = settle(vm) { it.movedItem != null }
        assertEquals(sh.s.itemD.id, ready.movedItem?.id)
        assertTrue(ready.canPickHere, "with nothing selected the target is the open level")
        val events = record(vm)
        vm.select(sh.s.boxA.id)
        vm.pickHere()
        val st = settle(vm)
        assertEquals(listOf(BrowseEvent.PopBack), events)
        assertEquals(sh.s.boxA.id, sh.g.server.item(sh.inv, sh.s.itemD.id)!!.parentId)
        val row = sh.g.tape.rows.value.first()
        assertEquals(JobRef.Move(sh.s.itemD.id, sh.s.boxA.id), row.job)
        assertEquals(RowStatus.Done, row.status)
        assertFalse(st.busy)
    }

    @Test
    fun move_here_with_nothing_selected_targets_the_open_level_or_the_root() = runTest(dispatcher) {
        val sh = shelf()
        val inB = sh.browse(BrowseRoute(parentId = sh.s.boxB.id, pickMoveOf = sh.s.itemD.id))
        settle(inB) { it.movedItem != null && it.crumbs.isNotEmpty() }
        inB.pickHere()
        settle(inB)
        assertEquals(sh.s.boxB.id, sh.g.server.item(sh.inv, sh.s.itemD.id)!!.parentId)

        val root = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemC.id))
        settle(root) { it.movedItem != null }
        sh.g.server.clearRequests()
        root.pickHere()
        settle(root)
        val patch = sh.g.server.requests.single { it.method == "PATCH" }
        assertEquals(JsonNull, patch.body!!.jsonObject["parent_id"], "a move to the root is an explicit null")
        assertNull(sh.g.server.item(sh.inv, sh.s.itemC.id)!!.parentId)
    }

    @Test
    fun move_here_refused_by_the_server_keeps_the_picker_with_the_error() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
        settle(vm) { it.movedItem != null }
        val events = record(vm)
        sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/${sh.s.boxA.id}", 409, "cycle")
        vm.select(sh.s.itemA.id)
        vm.pickHere()
        val st = settle(vm)
        assertTrue(events.isEmpty())
        assertIs<TaldroError.Cycle>(st.error)
        assertFalse(st.busy)
        assertIs<RowStatus.Refused>(sh.g.tape.rows.value.first().status)
    }

    // --- AttachTarget ---

    @Test
    fun attach_here_links_the_tag_through_read_modify_write_and_pops() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickAttachTag = "e2e-new-tag"))
        assertFalse(settle(vm).canPickHere, "the root level with nothing selected has no target")
        val events = record(vm)
        vm.select(sh.s.itemA.id)
        assertTrue(vm.state.value.canPickHere)
        sh.g.server.clearRequests()
        vm.pickHere()
        settle(vm)
        assertEquals(listOf(BrowseEvent.PopBack), events)
        val calls = sh.calls()
        val patchAt = calls.indexOf("PATCH" to "/items/${sh.s.itemA.id}")
        assertTrue(patchAt >= 1, "a PATCH carrying tags was sent: $calls")
        assertEquals("GET" to "/items/${sh.s.itemA.id}", calls[patchAt - 1], "GET right before the PATCH (5.8)")
        assertTrue(sh.g.server.item(sh.inv, sh.s.itemA.id)!!.tags.contains("e2e-new-tag"))
        assertEquals(JobRef.Link(sh.s.itemA.id), sh.g.tape.rows.value.first().job)
    }

    @Test
    fun attach_here_defaults_to_the_open_box_and_a_taken_tag_is_refused() = runTest(dispatcher) {
        val sh = shelf()
        val inA = sh.browse(BrowseRoute(parentId = sh.s.boxA.id, pickAttachTag = "e2e-another"))
        assertTrue(settle(inA) { it.crumbs.isNotEmpty() }.canPickHere)
        inA.pickHere()
        settle(inA)
        assertTrue(sh.g.server.item(sh.inv, sh.s.boxA.id)!!.tags.contains("e2e-another"))

        val taken = sh.browse(BrowseRoute(pickAttachTag = "e2e-item-a"))
        settle(taken)
        val events = record(taken)
        taken.select(sh.s.itemD.id)
        taken.pickHere()
        val st = settle(taken)
        assertTrue(events.isEmpty())
        val err = assertIs<TaldroError.TagTaken>(st.error)
        assertEquals(sh.s.itemA.id, err.itemId)
        assertFalse(st.busy)
    }

    // --- scan-to-pick (section 4: a qualifying Here on Browse in a pick mode selects the target) ---

    @Test
    fun scan_to_pick_in_move_target_selects_a_qualifying_here_and_refuses_a_descendant() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
        settle(vm) { it.movedItem != null }
        sh.g.scanContext(ScanContext(ScanHost.Browse, null, false, sh.s.boxA.id, null))
        sh.g.scanner.emit("e2e-item-a")
        settle(vm) { it.selection == PickSelection.Target(sh.s.itemA.id) }
        assertEquals(ScanState.Idle, sh.g.pipeline.state.value, "no sheet opens in a pick mode")

        // A descendant of the moved box, then a qualifying item. The pipeline drains one scan at a time, so the
        // second selection landing is the barrier for the first: had the descendant been picked, it would show.
        sh.g.haptics.clear()
        sh.g.scanner.emit("e2e-item-in-b")
        sh.g.scanner.emit("e2e-item-d")
        settle(vm) { it.selection == PickSelection.Target(sh.s.itemD.id) }
        // The pipeline plays both, not the view model: NEUTRAL for the refused scan, RESOLVED for the pick (4.7).
        assertEquals(listOf(Feedback.NEUTRAL, Feedback.RESOLVED), sh.g.haptics.playedFeedback())
    }

    @Test
    fun scan_to_pick_in_attach_target_selects_any_here() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickAttachTag = "e2e-x"))
        settle(vm)
        sh.g.scanContext(ScanContext(ScanHost.Browse, null, false, null, "e2e-x"))
        sh.g.scanner.emit("e2e-item-d")
        val st = settle(vm) { it.selection == PickSelection.Target(sh.s.itemD.id) }
        assertEquals("e2e item D", st.targetName)
    }

    // --- new item (4.7) ---

    @Test
    fun a_new_item_is_created_in_the_open_level_with_no_tags() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
        settle(vm)
        val events = record(vm)
        sh.g.server.clearRequests()
        vm.toggleCreate()
        vm.setCreateName(" lamp ")
        vm.create()
        val st = settle(vm) { !it.creating }
        val post = sh.g.server.requests.single { it.method == "POST" && it.path.endsWith("/items") }
        assertEquals(JsonPrimitive("lamp"), post.body!!.jsonObject["name"], "the name is trimmed")
        assertEquals(JsonPrimitive(sh.s.boxB.id), post.body!!.jsonObject["parent_id"])
        assertFalse("tags" in post.body!!.jsonObject, "a tagless create sends no tags key at all")
        val opened = assertIs<BrowseEvent.OpenItem>(events.single())
        // The level refetched (items.create invalidated children:<parentId>), so the new row is here to
        // compare the pushed id against.
        val created = st.rows.single { it.item.name == "lamp" }
        assertEquals(created.item.id, opened.id, "the app pushes the item it just created")
        assertEquals("", st.createName)
        assertFalse(st.busy)
    }

    @Test
    fun a_new_item_at_the_top_level_carries_a_null_parent() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        settle(vm)
        sh.g.server.clearRequests()
        vm.toggleCreate()
        vm.setCreateName("lamp")
        vm.create()
        settle(vm) { !it.creating }
        val post = sh.g.server.requests.single { it.method == "POST" && it.path.endsWith("/items") }
        assertFalse("parent_id" in post.body!!.jsonObject, "explicitNulls = false omits the root parent")
    }

    @Test
    fun a_blank_name_creates_nothing() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        settle(vm)
        sh.g.server.clearRequests()
        vm.toggleCreate()
        vm.setCreateName("  ")
        assertFalse(vm.state.value.canCreate)
        vm.create()
        advanceUntilIdle()
        assertTrue(sh.g.server.requests.none { it.method == "POST" })
        assertTrue(vm.state.value.creating, "the panel stays open")
    }

    @Test
    fun a_failed_create_keeps_the_panel_and_its_text() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        settle(vm)
        sh.g.server.fail("POST", "/inventories/${sh.inv}/items", 500, "internal")
        val events = record(vm)
        vm.toggleCreate()
        vm.setCreateName("lamp")
        vm.create()
        val st = settle(vm)
        assertTrue(st.creating, "the panel is still open")
        assertEquals("lamp", st.createName, "the typed name survives")
        assertIs<TaldroError.Server>(st.error)
        assertFalse(st.busy)
        assertTrue(events.isEmpty(), "nothing is pushed when nothing was created")
    }

    @Test
    fun a_create_while_searching_resets_the_search_so_the_same_term_searches_again() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        settle(vm)
        vm.setQuery("zzz")
        advanceTimeBy(300)
        settle(vm) { it.searching }
        sh.g.server.clearRequests()
        vm.toggleCreate()
        vm.setCreateName("lamp")
        vm.create()
        val st = settle(vm) { !it.creating }
        assertEquals("", st.query, "setQuery(\"\") reset the state, the private query flow and the results")
        assertFalse(st.searching)
        // The identical term again: a state-only reset would be swallowed by the collector's distinctUntilChanged.
        sh.g.server.clearRequests()
        vm.setQuery("zzz")
        advanceTimeBy(300)
        settle(vm) { it.searching }
        assertTrue(
            sh.listings().any { it.query["q"] == "zzz" },
            "the same term searches again after a create",
        )
    }
}
```

Four harness facts these cases rest on, all already true on `main`. The fake's `MockEngine` answers on `Dispatchers.Unconfined`, so an answer lands within the scheduler's own run; every case still waits for a fetch or a write through `settle` — the state the answer lands in, which also covers the one fetch a `Gate` holds — and pumps the scheduler directly only for the 250 ms debounce, `ListCache`'s writer and the event collector. `TestGraph` defaults `forceNoIndex` to `true`; `shelf()` and the viewer case pass `false`, because `BrowseViewModel` greys out descendants through `TagIndex.isDescendant` and `ScanPipeline.pick` refuses one through the same call — with the index off, `move_target_disables…` finds the rows inside the moved box enabled and the descendant scan is picked with `RESOLVED`. `TestGraph` builds the app-scoped `ScanViewModel`, which is what collects `TagScanner.tags` and calls `ScanPipeline.submit` (task 7) — without that collector `scanner.emit` reaches nothing and both scan-to-pick cases wait in `settle` until `runTest` times out. And `FakeHaptics.playedFeedback()` records every `play()` in order, so `clear()` before the last two scans is what makes the `[NEUTRAL, RESOLVED]` assertion exact.

The five **New item** cases use the same harness and nothing new: `shelf()`, `Shelf.browse(route)`, `Shelf.calls()`, `Shelf.listings()`, `record(vm)` and `settle(vm) { … }`. Two of them are written against a specific defect rather than the happy path. `a_create_while_searching_resets_the_search_so_the_same_term_searches_again` re-issues the **identical** term, which is what catches a reset that touched `_state.query` only: the private `query` flow would still hold `"zzz"` and the collector's `.distinctUntilChanged()` would swallow the second `setQuery`, leaving the stale pre-create page on screen. And the viewer case drives the panel — `toggleCreate()`, `setCreateName`, `create()` — instead of reading `canShowCreate`, because `creating` is false by default, so a flag-only assertion passes even when `create()` has no role guard at all. `FakeTaldroServer.fail` takes `code` with no default (06-index-cache-repos.md), which is why the failing create registers `fail("POST", "/inventories/${sh.inv}/items", 500, "internal")` and not a three-argument call.

- [ ] **Step 3: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.BrowseViewModelTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … BrowseViewModelTest.kt:… Unresolved reference 'BrowseViewModel'` (and `'BrowseEvent'`, `'BrowseUiState'`, `'BrowseTab'`, `'PickSelection'`).

- [ ] **Step 4: Browse testTags**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, inside `object Tags`, add after the last constant block (before `val all`):

```kotlin
    // Browse (task 10; spec 4.7). Rows and per-row actions are keyed by the server id only;
    // there is no positional browse.row.<n>.
    const val BROWSE_ROOT = "browse.root"
    const val BROWSE_SEARCH = "browse.search"
    const val BROWSE_TAB_ITEMS = "browse.tabItems"
    const val BROWSE_TAB_TRASH = "browse.tabTrash"
    const val BROWSE_CREATE = "browse.create"
    const val BROWSE_CREATE_NAME = "browse.createName"
    const val BROWSE_CREATE_CONFIRM = "browse.createConfirm"
    const val BROWSE_UP = "browse.up"
    const val BROWSE_CRUMB_ROOT = "browse.crumbRoot"
    const val BROWSE_EMPTY_TRASH = "browse.emptyTrash"
    const val BROWSE_EMPTY = "browse.empty"
    const val BROWSE_PICK_HERE = "browse.pickHere"
    const val BROWSE_PICK_ROOT = "browse.pickRoot"
    const val BROWSE_PICK_CANCEL = "browse.pickCancel"
    const val BROWSE_ERROR = "browse.error"
    const val BROWSE_ERROR_CODE = "browse.errorCode"
    const val BROWSE_ERROR_RETRY = "browse.errorRetry"

    fun browseCrumb(itemId: String): String = "browse.crumb.$itemId"

    fun browseRow(itemId: String): String = "browse.row.$itemId"

    fun browseEnter(itemId: String): String = "browse.enter.$itemId"

    fun browseRestore(itemId: String): String = "browse.restore.$itemId"

    fun browsePurge(itemId: String): String = "browse.purge.$itemId"
```

and append these seventeen elements to the `listOf(...)` of `val all`, after the last element it already has — one per line, as the entries already there are, because ktlint's `standard:argument-list-wrapping` requires it once the list is wrapped:

```kotlin
            BROWSE_ROOT,
            BROWSE_SEARCH,
            BROWSE_TAB_ITEMS,
            BROWSE_TAB_TRASH,
            BROWSE_CREATE,
            BROWSE_CREATE_NAME,
            BROWSE_CREATE_CONFIRM,
            BROWSE_UP,
            BROWSE_CRUMB_ROOT,
            BROWSE_EMPTY_TRASH,
            BROWSE_EMPTY,
            BROWSE_PICK_HERE,
            BROWSE_PICK_ROOT,
            BROWSE_PICK_CANCEL,
            BROWSE_ERROR,
            BROWSE_ERROR_CODE,
            BROWSE_ERROR_RETRY,
```

`browse.errorRetry` is the `retryTag` of the Browse banner: `ErrorBanner` composes **Retry** only when it gets one, so without it `BrowseViewModel.retry()` is unreachable from the screen. `browse.create` is the toggle and stays composed while the panel is open, so there is no `browse.createCancel`; the three names mirror `inventories.create` / `createName` / `createConfirm` (task 4) so the audit and the flows read one pattern.

The test source set already holds step 2's `BrowseViewModelTest`, which cannot compile before step 5, and `--tests` filters what runs, not what compiles — so compile the main source set only here:

```bash
cd app
./gradlew --no-daemon :shared:compileDebugKotlinAndroid
```

Expected: `BUILD SUCCESSFUL`. `TagsTest` — task 1's convention and duplicate checks — runs over the new constants with the whole suite in step 9, and accepts them all (`browse.tabItems`, `browse.crumbRoot`, `browse.errorCode`, `browse.errorRetry` are lower camel after the dot).

- [ ] **Step 5: `BrowseViewModel`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/BrowseViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.TrashEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.index.TagIndex
import com.taldro.app.job.ControllerFactory
import com.taldro.app.job.RefusalReason
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.TrashRepository
import com.taldro.app.repo.toItem
import com.taldro.app.scan.Resolution
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeRow
import com.taldro.app.ui.nav.BrowseRoute
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class BrowseTab { Items, Trash }

/** The two pickers of spec 4.7. At most one is set; both come from the route. */
sealed interface PickMode {
    /** `Item › Move…` or the sheet's *Put in box…*: `itemId` is the item being moved. */
    data class MoveTarget(val itemId: String) : PickMode

    /** The sheet's *Attach to an existing item…*: `tag` is the scanned tag being linked. */
    data class AttachTarget(val tag: String) : PickMode
}

sealed interface PickSelection {
    data object None : PickSelection

    /** The pinned **Top level** row (`parent_id: null`); MoveTarget only. */
    data object Root : PickSelection

    data class Target(val id: String) : PickSelection
}

data class BrowseRow(val item: ItemDto, val enterable: Boolean, val disabled: Boolean, val selected: Boolean)

data class BrowseUiState(
    val tab: BrowseTab = BrowseTab.Items,
    val parentId: String? = null,
    val pickMode: PickMode? = null,
    val inventoryName: String = "",
    val query: String = "",
    /** Ancestors of the level box, root first, then the box itself; empty at the root level. */
    val crumbs: List<PathEntry> = emptyList(),
    val rows: List<BrowseRow> = emptyList(),
    /** 50 (search) or 1000 (level) when the page hit the cap and the footer says "first N"; null otherwise. */
    val capped: Int? = null,
    val trash: List<TrashEntry> = emptyList(),
    val trashCapped: Boolean = false,
    /** A fetch is in flight while the current content renders (the hairline of 6.3). */
    val loading: Boolean = false,
    val selection: PickSelection = PickSelection.None,
    /** What **Move here** / **Attach here** would target: the selection, else the open level, else "Top level". */
    val targetName: String? = null,
    /** MoveTarget: the item being moved, from ItemCache or one GET; the bar is enabled once it is here. */
    val movedItem: ItemDto? = null,
    /** A write is in flight (restore, purge, empty trash, a pick). */
    val busy: Boolean = false,
    /** 4.7: the **New item** panel is open, holding [createName] instead of the search field. */
    val creating: Boolean = false,
    val createName: String = "",
    val error: TaldroError? = null,
    val canEdit: Boolean = false,
) {
    val searching: Boolean get() = query.isNotBlank()

    /** 4.7: the create control is an Items-mode affordance, hidden for viewers and while a pick is running. */
    val canShowCreate: Boolean get() = canEdit && pickMode == null && tab == BrowseTab.Items

    val canCreate: Boolean get() = creating && canEdit && !busy && createName.isNotBlank()

    val canPickHere: Boolean
        get() = !busy &&
            when (pickMode) {
                null -> false
                is PickMode.MoveTarget -> movedItem != null
                is PickMode.AttachTarget -> selection is PickSelection.Target || parentId != null
            }
}

/** What the screen turns into Navigator calls. The view model never holds a Navigator. */
sealed interface BrowseEvent {
    data class OpenItem(val id: String) : BrowseEvent

    data class EnterLevel(val route: BrowseRoute) : BrowseEvent

    /** The level to pop back to, pick mode included: a picker's levels are `BrowseRoute(parentId, pickMoveOf = …)`. */
    data class PopToLevel(val route: BrowseRoute) : BrowseEvent

    data object PopBack : BrowseEvent
}

/**
 * One instance per `BrowseRoute` back-stack entry (spec 4.7). Levels and search render from `ItemRepository`
 * pages; the crumbs come from the level box's `path`; the pickers perform a `MoveController` or
 * `LinkTagController` row through the pipeline and pop back when the row is `Done`; the trash tab writes
 * through the repositories directly and refetches the listing after every write.
 */
@Suppress("LongParameterList", "TooManyFunctions")
@OptIn(FlowPreview::class)
class BrowseViewModel(
    val route: BrowseRoute,
    private val items: ItemRepository,
    private val trashRepo: TrashRepository,
    private val cache: ItemCache,
    private val index: TagIndex,
    private val lists: ListCache,
    private val active: ActiveInventory,
    private val pipeline: ScanPipeline,
    private val controllers: ControllerFactory,
    private val tape: Tape,
) : ViewModel() {
    private val pickMode: PickMode? =
        when {
            route.pickMoveOf != null -> PickMode.MoveTarget(route.pickMoveOf)
            route.pickAttachTag != null -> PickMode.AttachTarget(route.pickAttachTag)
            else -> null
        }

    private val _state =
        MutableStateFlow(
            BrowseUiState(
                parentId = route.parentId,
                pickMode = pickMode,
                inventoryName = active.current.value?.name.orEmpty(),
                canEdit = active.current.value?.role()?.canEdit == true,
            ),
        )
    val state: StateFlow<BrowseUiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BrowseEvent>(extraBufferCapacity = 16)
    val events: SharedFlow<BrowseEvent> = _events.asSharedFlow()

    private val query = MutableStateFlow("")

    /** The level page: the ListCache copy first (6.3), replaced by the fetched one. */
    private var level: ItemsPage? = null

    /** Results of the last debounced search; null when no search is showing. */
    private var results: ItemsPage? = null

    private var levelLoading = false
    private var searchLoading = false
    private var trashLoading = false

    init {
        loadLevel()
        loadCrumbs()
        loadMovedItem()
        viewModelScope.launch {
            query.debounce(SEARCH_DEBOUNCE_MS).distinctUntilChanged().collectLatest { q ->
                if (q.isBlank()) render() else search(q)
            }
        }
        viewModelScope.launch {
            active.current.collect { inv ->
                _state.update {
                    it.copy(inventoryName = inv?.name.orEmpty(), canEdit = inv?.role()?.canEdit == true)
                }
            }
        }
    }

    // Started by `BrowseScreen` while its entry is RESUMED, never from `init` — Plan defects, item 9.
    suspend fun collectPicks() {
        if (pickMode == null) return
        pipeline.navigation.filterIsInstance<ScanEffect.PickedInBrowse>().collect { picked ->
            picked.itemId?.let(::pickFromScan)
        }
    }

    // --- loading ---

    // `Job`, so `create()` can join the reload it starts. The `lists.peek` prelude, `levelLoading` and `render()`
    // stay outside the launch: an expression body would move the cache peek inside the coroutine and change when
    // the cached page first renders, which `a_stale_cached_level_renders_before_the_refetch_lands` asserts.
    private fun loadLevel(): Job {
        lists.peek<ItemsPage>(ListKeys.children(route.parentId))?.let { level = it.value }
        levelLoading = true
        render()
        return viewModelScope.launch {
            when (val r = items.children(route.parentId, LEVEL_LIMIT)) {
                is ApiResult.Ok -> {
                    level = r.value
                    _state.update { it.copy(error = null) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
            levelLoading = false
            render()
        }
    }

    /**
     * The crumbs are the level box's `path` plus its own name. `ItemCache` holds `ItemDto`, which carries no
     * `path` (task 6), so the built list is memoised in `ListCache` under [pathKey] instead: the key shares the
     * `children:` prefix, so 6.4's `ListCache.invalidate("children:")` drops it and `ListKeys.ttlOf` gives it
     * the same 30 s staleness bound as the level page it belongs to.
     */
    private fun loadCrumbs() {
        val id = route.parentId ?: return
        val memo = lists.peek<List<PathEntry>>(pathKey(id))?.takeUnless { it.stale }
        if (memo != null) {
            _state.update { it.copy(crumbs = memo.value) }
            render()
            return
        }
        viewModelScope.launch {
            when (val r = items.get(id)) {
                is ApiResult.Ok -> {
                    val crumbs = r.value.path + PathEntry(id = r.value.id, name = r.value.name)
                    lists.put(pathKey(id), crumbs)
                    _state.update { it.copy(crumbs = crumbs) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = it.error ?: r.error) }
            }
            render()
        }
    }

    private fun loadMovedItem() {
        val mode = pickMode as? PickMode.MoveTarget ?: return
        val cached = cache.get(mode.itemId)
        if (cached != null) {
            _state.update { it.copy(movedItem = cached) }
            return
        }
        viewModelScope.launch {
            // `get` answers an ItemDetail (ItemDto + path); the picker only needs the ItemDto (task 6).
            when (val r = items.get(mode.itemId)) {
                is ApiResult.Ok -> _state.update { it.copy(movedItem = r.value.toItem()) }
                is ApiResult.Err -> _state.update { it.copy(error = it.error ?: r.error) }
            }
        }
    }

    private suspend fun search(q: String) {
        searchLoading = true
        render()
        try {
            when (val r = items.search(q, SEARCH_LIMIT)) {
                is ApiResult.Ok -> {
                    results = r.value
                    _state.update { it.copy(error = null) }
                }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
        } finally {
            searchLoading = false
            render()
        }
    }

    private fun loadTrash(): Job =
        viewModelScope.launch {
            trashLoading = true
            render()
            when (val r = trashRepo.list()) {
                is ApiResult.Ok ->
                    _state.update {
                        it.copy(trash = r.value, trashCapped = r.value.size >= TRASH_CAP, error = null)
                    }
                is ApiResult.Err -> _state.update { it.copy(error = r.error) }
            }
            trashLoading = false
            render()
        }

    private fun render() {
        _state.update { st ->
            val page = if (st.searching) results else level
            val rows = page?.items.orEmpty().map { row(it, st.selection) }
            val limit = if (st.searching) SEARCH_LIMIT else LEVEL_LIMIT
            st.copy(
                rows = rows,
                capped = if (page != null && page.items.size >= limit) limit else null,
                loading = levelLoading || searchLoading || trashLoading,
                targetName = targetName(st, rows),
            )
        }
    }

    private fun row(item: ItemDto, selection: PickSelection): BrowseRow {
        val mode = pickMode
        val disabled =
            mode is PickMode.MoveTarget &&
                (item.id == mode.itemId || index.isDescendant(item.id, ofId = mode.itemId))
        return BrowseRow(
            item = item,
            enterable = item.childCount > 0,
            disabled = disabled,
            selected = selection == PickSelection.Target(item.id),
        )
    }

    private fun targetName(st: BrowseUiState, rows: List<BrowseRow>): String? {
        if (pickMode == null) return null
        return when (val s = st.selection) {
            is PickSelection.Target ->
                rows.firstOrNull { it.item.id == s.id }?.item?.name
                    ?: cache.get(s.id)?.name
                    ?: index.byId(s.id)?.name
                    ?: s.id
            PickSelection.Root -> TOP_LEVEL
            PickSelection.None -> st.crumbs.lastOrNull()?.name ?: TOP_LEVEL
        }
    }

    // --- items tab ---

    fun setQuery(q: String) {
        _state.update { it.copy(query = q) }
        query.value = q
        if (q.isBlank()) results = null
        render()
    }

    fun setTab(tab: BrowseTab) {
        if (pickMode != null || _state.value.tab == tab) return
        _state.update { it.copy(tab = tab, error = null) }
        if (tab == BrowseTab.Trash) loadTrash()
    }

    fun retry() {
        _state.update { it.copy(error = null) }
        val st = _state.value
        when {
            st.tab == BrowseTab.Trash -> loadTrash()
            st.searching -> viewModelScope.launch { search(st.query) }
            else -> {
                loadLevel()
                loadCrumbs()
                loadMovedItem()
            }
        }
    }

    /** Row body outside a pick mode: push the item; Back returns to this level. */
    fun open(id: String) {
        _events.tryEmit(BrowseEvent.OpenItem(id))
    }

    /** **Enter**: one level down, keeping the pick mode so a nested box can be picked. */
    fun enter(id: String) {
        _events.tryEmit(
            BrowseEvent.EnterLevel(
                BrowseRoute(parentId = id, pickMoveOf = route.pickMoveOf, pickAttachTag = route.pickAttachTag),
            ),
        )
    }

    /** **Up** and Back: one level, the entry below this one. */
    fun up() {
        _events.tryEmit(BrowseEvent.PopBack)
    }

    /**
     * A crumb pops to the level that shows it, in this entry's pick mode; the crumb of the open level is a no-op.
     * `null` is the root.
     */
    fun crumb(id: String?) {
        if (id == route.parentId) return
        _events.tryEmit(
            BrowseEvent.PopToLevel(
                BrowseRoute(parentId = id, pickMoveOf = route.pickMoveOf, pickAttachTag = route.pickAttachTag),
            ),
        )
    }

    // --- pick modes ---

    /** Row body in a pick mode: select (or clear) the target instead of opening it. Disabled rows are inert. */
    fun select(id: String) {
        if (pickMode == null) return
        if (_state.value.rows.any { it.item.id == id && it.disabled }) return
        _state.update {
            val target = PickSelection.Target(id)
            it.copy(selection = if (it.selection == target) PickSelection.None else target)
        }
        render()
    }

    fun selectRoot() {
        if (pickMode !is PickMode.MoveTarget) return
        _state.update {
            it.copy(selection = if (it.selection == PickSelection.Root) PickSelection.None else PickSelection.Root)
        }
        render()
    }

    /**
     * A `Here` scanned while this picker is on top (section 4). `ScanPipeline.pick` has already applied the
     * moved-item / descendant guard of 4.7 and played the haptic — `RESOLVED` for the pick it emits, `NEUTRAL`
     * for everything it refuses — so this only records the selection. Playing one here would double the pulse.
     */
    private fun pickFromScan(itemId: String) {
        if (pickMode == null) return
        _state.update { it.copy(selection = PickSelection.Target(itemId)) }
        render()
    }

    fun cancelPick() {
        _events.tryEmit(BrowseEvent.PopBack)
    }

    /**
     * **Move here** / **Attach here** for the selection, or with nothing selected for the open level
     * (root → null). Performs one controller row through the pipeline and pops back once the Tape reports it
     * `Done`; a refusal or failure stays on the picker with the error in the thumb zone. Nothing is handed
     * back: `Item` refreshes on return (4.5).
     */
    @Suppress("CyclomaticComplexMethod")
    fun pickHere() {
        val mode = pickMode ?: return
        val st = _state.value
        if (!st.canPickHere) return
        val inventory = active.current.value ?: return
        val target: String? =
            when (val s = st.selection) {
                is PickSelection.Target -> s.id
                PickSelection.Root -> null
                PickSelection.None -> route.parentId
            }
        val (ref: JobRef, resolution: Resolution) =
            when (mode) {
                is PickMode.MoveTarget -> {
                    // No fresh scan: the controller reads the previous parent from a Here built from the
                    // moved item itself.
                    val moved = st.movedItem ?: return
                    val here =
                        Resolution.Here(
                            tag = moved.tags.firstOrNull().orEmpty(),
                            item = moved,
                            inventory = inventory,
                            elsewhere = emptyList(),
                        )
                    JobRef.Move(mode.itemId, target) to here
                }
                is PickMode.AttachTarget -> JobRef.Link(target ?: return) to Resolution.Unknown(mode.tag)
            }
        val before = tape.rows.value.map { it.id }.toSet()
        _state.update { it.copy(busy = true, error = null) }
        pipeline.perform(controllers.from(ref), resolution)
        viewModelScope.launch {
            // Two terminal cases, not one: the row settles, or the row is removed (Plan defects, item 8).
            val row = awaitPick(ref, before)
            _state.update { it.copy(busy = false) }
            when (val status = row?.status) {
                RowStatus.Done -> _events.tryEmit(BrowseEvent.PopBack)
                is RowStatus.Refused ->
                    when (val reason = status.reason) {
                        RefusalReason.AlreadyThere -> _events.tryEmit(BrowseEvent.PopBack)
                        else -> _state.update { it.copy(error = refusalError(reason, mode)) }
                    }
                is RowStatus.Failed -> _state.update { it.copy(error = status.error) }
                else -> Unit
            }
        }
    }

    // The row [pickHere] started, or null when `Tape.clear()` took it away before it settled (Plan defects, item 8).
    private suspend fun awaitPick(ref: JobRef, before: Set<RowId>): TapeRow? {
        var watched: RowId? = null
        return tape.rows
            .mapNotNull { rows ->
                val id = watched
                if (id == null) {
                    val started = rows.firstOrNull { it.job == ref && it.id !in before }
                    watched = started?.id
                    started?.takeUnless { it.status is RowStatus.Pending }?.let(::Settled)
                } else {
                    val row = rows.firstOrNull { it.id == id }
                    when {
                        row == null -> Settled(null)
                        row.status is RowStatus.Pending -> null
                        else -> Settled(row)
                    }
                }
            }
            .first()
            .row
    }

    private class Settled(val row: TapeRow?)

    private fun refusalError(reason: RefusalReason, mode: PickMode): TaldroError =
        when (reason) {
            RefusalReason.Self ->
                TaldroError.Cycle(409, "An item cannot be put inside itself", requestId = null)
            RefusalReason.Cycle ->
                TaldroError.Cycle(409, "That item contains this box", requestId = null)
            RefusalReason.AlreadyThere ->
                TaldroError.Cycle(409, "It is already there", requestId = null)
            is RefusalReason.TagTaken ->
                TaldroError.TagTaken(
                    tag = (mode as? PickMode.AttachTarget)?.tag.orEmpty(),
                    itemId = reason.holderId,
                    status = 409,
                    message = "That tag is already on another item",
                    requestId = null,
                )
            is RefusalReason.Foreign ->
                TaldroError.NotFound(
                    resource = "item",
                    status = 404,
                    message = "That item is in another inventory",
                    requestId = null,
                )
            RefusalReason.Viewer ->
                TaldroError.Forbidden(403, "You can only view this inventory", requestId = null)
        }

    // --- trash tab ---

    private fun trashWrite(call: suspend () -> ApiResult<*>) {
        if (_state.value.busy || !_state.value.canEdit) return
        // Before the launch, as in pickHere: a second tap in the same frame finds the bar busy.
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            // 409 not_trashed: someone restored or purged it first; the refetch below is the whole answer (6.7).
            val err = (call() as? ApiResult.Err)?.error?.takeUnless { it is TaldroError.NotTrashed }
            loadTrash().join()
            _state.update { it.copy(busy = false, error = err ?: it.error) }
        }
    }

    fun restore(id: String) = trashWrite { items.restore(id) }

    fun purge(id: String) = trashWrite { trashRepo.purge(id) }

    fun emptyTrash() = trashWrite { trashRepo.purgeAll() }

    // --- new item (4.7): the one create that needs no tag. A plain repository call, like every other write
    // this screen starts: no JobRef, no controller, no Tape row — Browse composes no Tape strip.

    fun toggleCreate() {
        _state.update { it.copy(creating = !it.creating, createName = "", error = null) }
        // Opening the panel takes the search field away, so clear the search too: the list behind the panel is
        // then the level the item will land in, and there is no second destination to name (4.7).
        if (_state.value.creating) setQuery("")
    }

    fun setCreateName(name: String) = _state.update { it.copy(createName = name) }

    fun create() {
        val st = _state.value
        // The guard trashWrite opens with: canEdit is recomputed continuously from active.current, so a role
        // downgrade with the panel open must not be able to POST.
        if (st.busy || !st.canEdit || !st.canCreate) return
        // Before the launch, as trashWrite and pickHere do: two taps in one frame must not both write.
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val r = items.create(CreateItem(name = st.createName.trim(), parentId = route.parentId))) {
                is ApiResult.Ok -> {
                    _state.update { it.copy(creating = false, createName = "") }
                    // Not copy(query = ""): the private `query` flow and `results` must be reset too, and
                    // setQuery is the only thing that does all three.
                    setQuery("")
                    // Push before the reload so the screen changes at once; the entry stays on the stack, so the
                    // refetch below still completes and Back returns to a level that holds the new row.
                    _events.tryEmit(BrowseEvent.OpenItem(r.value.id))
                    // items.create invalidated children:<parentId>, so this misses the cache and refetches.
                    loadLevel().join()
                    _state.update { it.copy(busy = false) }
                }
                is ApiResult.Err -> _state.update { it.copy(busy = false, error = r.error) }
            }
        }
    }

    /** The crumb memo of one level. Under the `children:` prefix on purpose — see [loadCrumbs]. */
    private fun pathKey(id: String): String = ListKeys.CHILDREN + PATH + id

    companion object {
        const val SEARCH_DEBOUNCE_MS = 250L
        const val SEARCH_LIMIT = 50
        const val LEVEL_LIMIT = 1000
        const val TRASH_CAP = 1000
        const val TOP_LEVEL = "Top level"
        const val PATH = "path:"
    }
}
```

- [ ] **Step 6: Run `BrowseViewModelTest` green**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.BrowseViewModelTest'
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.vm.BrowseViewModelTest.xml
```

Expected: `BUILD SUCCESSFUL` (the view model needs no screen) and `tests="25" skipped="0" failures="0" errors="0"` —
Gradle prints a test count only when something fails, so the report is where a green run shows its twenty-five cases.
If `move_target_disables_the_moved_item_and_its_descendants_and_selects_a_row` finds the rows inside the moved box
enabled, or the descendant scan comes back `RESOLVED`, a `TestGraph` of this file was built without
`forceNoIndex = false`. Two failures that mean a sibling task, not this one:

- `a_stale_cached_level_renders_before_the_refetch_lands` showing 0 rows before the gate opens → `ItemRepository.children` (task 6) is not storing its page under `ListKeys.children(parentId)`; fix it there (Plan defects, item 2).
- either scan-to-pick case waiting in `settle` until `runTest` times out → the selection never arrived: task 7's pipeline is not running `pick()` for a `Browse` context with a pick mode, or nothing collects `TagScanner.tags`; fix it there.

- [ ] **Step 7: `ItemRow` and `Breadcrumb`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ItemRow.kt`. The row of spec 4.7 has two targets — the body and the 48 dp **Enter** chevron — and one optional trailing slot the trash tab fills with **Restore** and **Purge**:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.thumbRef
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.itemName

private val THUMB_DP = 44.dp
private val ENTER_DP = 48.dp

/**
 * One item in a list (spec 4.7): 44 dp thumbnail, name, `child_count` chip, a tag glyph when `tags` is not
 * empty, and — when [onEnter] is given — the trailing **Enter** chevron. The body and the chevron are separate
 * targets with separate testTags; a disabled row ([enabled] false) is inert and dimmed, a [selected] row is
 * filled with the secondary container. Images come from Coil's singleton loader, which `TaldroApplication`
 * installs from `AppGraph.images` (task 6), exactly as `TapeRowView` draws its thumbnails.
 */
@Composable
@Suppress("LongParameterList")
fun ItemRow(
    item: ItemDto,
    rowTag: String,
    enterTag: String,
    onOpen: () -> Unit,
    onEnter: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    subtitle: String? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val background =
        if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Surface(color = background, modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = onOpen,
                enabled = enabled,
                modifier = Modifier.weight(1f).testTag(rowTag),
            ) {
                RowBody(item = item, subtitle = subtitle, dimmed = !enabled)
            }
            trailing?.invoke(this)
            if (onEnter != null) {
                TextButton(
                    onClick = onEnter,
                    enabled = enabled,
                    modifier = Modifier.size(ENTER_DP).testTag(enterTag),
                ) {
                    Text(text = "›", style = MaterialTheme.typography.itemName)
                }
            }
        }
    }
}

@Composable
private fun RowBody(item: ItemDto, subtitle: String?, dimmed: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        AsyncImage(
            model = item.thumbRef(),
            contentDescription = null,
            modifier = Modifier.size(THUMB_DP),
        )
        Column(modifier = Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.itemName,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (dimmed) LocalContentColor.current.copy(alpha = DIM) else Color.Unspecified,
            )
            if (subtitle != null) {
                Text(text = subtitle, style = MaterialTheme.typography.body, maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            if (item.childCount > 0) {
                Box(modifier = Modifier.width(28.dp)) {
                    Text(text = item.childCount.toString(), style = MaterialTheme.typography.body)
                }
            }
            if (item.tags.isNotEmpty()) {
                Text(text = "#", style = MaterialTheme.typography.body)
            }
        }
    }
}

private const val DIM = 0.38f
```

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/Breadcrumb.kt`. Task 11's `Item` composes the same function with `root = null`, so the signature is fixed here and never widened there:

```kotlin
package com.taldro.app.ui.components

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.ui.theme.body

/**
 * The ancestor chain of the open level or item (spec 4.5, 4.7), root first. [root] is the optional leading
 * crumb — Browse passes the inventory name and `Tags.BROWSE_CRUMB_ROOT`, `Item` passes null — and [tagFor]
 * builds each crumb's testTag from its item id. Every crumb is tappable, including the last one: the caller
 * decides that the crumb of the level it is already showing is a no-op.
 */
@Composable
@Suppress("LongParameterList")
fun Breadcrumb(
    root: String?,
    rootTag: String?,
    crumbs: List<PathEntry>,
    tagFor: (String) -> String,
    onRoot: () -> Unit,
    onCrumb: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (root == null && crumbs.isEmpty()) return
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (root != null) {
            TextButton(
                onClick = onRoot,
                modifier = Modifier.heightIn(min = 48.dp).testTag(rootTag.orEmpty()),
            ) {
                Text(text = root, style = MaterialTheme.typography.body, maxLines = 1)
            }
        }
        crumbs.forEach { entry ->
            Text(text = "›", style = MaterialTheme.typography.body)
            TextButton(
                onClick = { onCrumb(entry.id) },
                modifier = Modifier.heightIn(min = 48.dp).testTag(tagFor(entry.id)),
            ) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.body,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
```

- [ ] **Step 8: `BrowseScreen` and its `ScanContext` contribution**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/BrowseScreen.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.Breadcrumb
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ItemRow
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.theme.body
import com.taldro.app.vm.BrowseEvent
import com.taldro.app.vm.BrowseTab
import com.taldro.app.vm.BrowseUiState
import com.taldro.app.vm.BrowseViewModel
import com.taldro.app.vm.PickMode
import com.taldro.app.vm.PickSelection

private val PRIMARY_DP = 56.dp
private val SECONDARY_DP = 48.dp

/**
 * Browse (spec 4.7): one level or one search above the `ThumbBar`, the Items / Trash segmented control, and
 * the two pickers. The view model owns every decision; this screen turns `BrowseEvent`s into `Navigator`
 * calls and nothing else, except `OpenItem`, which goes to [onOpenItem]: `Navigator.pushItem` navigates to
 * `ItemRoute`, and the destination passes it only once `ItemRoute` has a destination (task 11). The pick
 * fields of `ScanContext` come from the route through task 7's `ScanContextProvider`, so the screen
 * contributes nothing to it — see the note under this block.
 */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    navigator: Navigator,
    modifier: Modifier = Modifier,
    onOpenItem: (String) -> Unit = {},
) {
    val state by vm.state.collectAsStateWithLifecycle()
    NavigateOnEvent(vm, navigator, onOpenItem)
    // Scan-to-pick belongs to the entry the user is looking at; see Plan defects, item 9.
    RecordPicksWhileResumed(vm)

    Box(modifier.fillMaxSize().testTag(Tags.BROWSE_ROOT)) {
        Column(Modifier.fillMaxSize()) {
            ProgressHairline(visible = state.loading || state.busy)
            if (state.pickMode == null) TabsRow(state, vm)
            CrumbRow(state, vm)
            if (state.tab == BrowseTab.Trash) {
                TrashList(state, vm, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp))
            } else {
                LevelList(state, vm, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp))
            }
            BrowseBar(state, vm)
        }
    }
}

@Composable
private fun NavigateOnEvent(vm: BrowseViewModel, navigator: Navigator, onOpenItem: (String) -> Unit) {
    // The effect outlives recompositions; it must call the lambda the destination passes now, not the first one.
    val openItem by rememberUpdatedState(onOpenItem)
    LaunchedEffect(vm, navigator) {
        vm.events.collect { event ->
            when (event) {
                is BrowseEvent.OpenItem -> openItem(event.id)
                is BrowseEvent.EnterLevel -> navigator.openBrowse(event.route)
                is BrowseEvent.PopToLevel -> navigator.popBrowseTo(event.route)
                BrowseEvent.PopBack -> navigator.back()
            }
        }
    }
}

// `pipeline.navigation` is a SharedFlow and `enter()` leaves the picker below alive, so the subscription is the
// screen's and lives only while this entry is RESUMED — exactly one picker records a pick (Plan defects, item 9).
@Composable
private fun RecordPicksWhileResumed(vm: BrowseViewModel) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(vm, lifecycle) {
        lifecycle.currentStateFlow.collectLatest { state ->
            if (state.isAtLeast(Lifecycle.State.RESUMED)) vm.collectPicks()
        }
    }
}

// Spec 4.7's segmented control. Both halves stay enabled and the current one is *marked*; see Plan defects,
// item 7, for the `enabled = state.tab != …` this replaces.
@Composable
private fun TabsRow(state: BrowseUiState, vm: BrowseViewModel) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        TabButton("Items", state.tab == BrowseTab.Items, Tags.BROWSE_TAB_ITEMS) { vm.setTab(BrowseTab.Items) }
        TabButton("Trash", state.tab == BrowseTab.Trash, Tags.BROWSE_TAB_TRASH) { vm.setTab(BrowseTab.Trash) }
    }
}

@Composable
private fun TabButton(label: String, selected: Boolean, tag: String, onClick: () -> Unit) {
    val modifier = Modifier.heightIn(min = SECONDARY_DP).semantics { this.selected = selected }.testTag(tag)
    if (selected) {
        Button(onClick = onClick, modifier = modifier) { Text(label) }
    } else {
        TextButton(onClick = onClick, modifier = modifier) { Text(label) }
    }
}

@Composable
private fun CrumbRow(state: BrowseUiState, vm: BrowseViewModel) {
    if (state.tab == BrowseTab.Trash) return
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Breadcrumb(
            root = state.inventoryName,
            rootTag = Tags.BROWSE_CRUMB_ROOT,
            crumbs = state.crumbs,
            tagFor = { id -> Tags.browseCrumb(id) },
            onRoot = { vm.crumb(null) },
            onCrumb = { id -> vm.crumb(id) },
            modifier = Modifier.weight(1f),
        )
        if (state.parentId != null) {
            TextButton(
                onClick = { vm.up() },
                modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_UP),
            ) {
                Text("Up")
            }
        }
    }
}

@Composable
private fun LevelList(state: BrowseUiState, vm: BrowseViewModel, modifier: Modifier = Modifier) {
    LazyColumn(modifier) {
        if (state.pickMode is PickMode.MoveTarget && state.parentId == null && !state.searching) {
            item { TopLevelRow(selected = state.selection == PickSelection.Root, onClick = { vm.selectRoot() }) }
        }
        items(state.rows.size) { i ->
            val row = state.rows[i]
            val enter: (() -> Unit)? = if (row.enterable) ({ vm.enter(row.item.id) }) else null
            ItemRow(
                item = row.item,
                rowTag = Tags.browseRow(row.item.id),
                enterTag = Tags.browseEnter(row.item.id),
                onOpen = { if (state.pickMode == null) vm.open(row.item.id) else vm.select(row.item.id) },
                onEnter = enter,
                enabled = !row.disabled,
                selected = row.selected,
            )
        }
        if (state.rows.isEmpty() && !state.loading) {
            item {
                Text(
                    text = if (state.searching) "No matches" else "Nothing here yet",
                    style = MaterialTheme.typography.body,
                    modifier = Modifier.testTag(Tags.BROWSE_EMPTY),
                )
            }
        }
        state.capped?.let { cap -> item { Text("First $cap matches", style = MaterialTheme.typography.body) } }
    }
}

@Composable
private fun TopLevelRow(selected: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_PICK_ROOT),
    ) {
        Text(if (selected) "✓ Top level" else "Top level")
    }
}

@Composable
private fun TrashList(state: BrowseUiState, vm: BrowseViewModel, modifier: Modifier = Modifier) {
    LazyColumn(modifier) {
        items(state.trash.size) { i ->
            val entry = state.trash[i]
            ItemRow(
                item = entry.item,
                rowTag = Tags.browseRow(entry.item.id),
                enterTag = Tags.browseEnter(entry.item.id),
                onOpen = { vm.open(entry.item.id) },
                onEnter = null,
                subtitle = if (entry.contains > 0) "${entry.contains} inside" else null,
                trailing = if (state.canEdit) ({ TrashActions(entry.item.id, state, vm) }) else null,
            )
        }
        if (state.trash.isEmpty() && !state.loading) {
            item {
                Text(
                    text = "Trash is empty",
                    style = MaterialTheme.typography.body,
                    modifier = Modifier.testTag(Tags.BROWSE_EMPTY),
                )
            }
        }
        if (state.trashCapped) {
            item { Text("First ${BrowseViewModel.TRASH_CAP} entries", style = MaterialTheme.typography.body) }
        }
    }
}

@Composable
private fun TrashActions(itemId: String, state: BrowseUiState, vm: BrowseViewModel) {
    TextButton(
        onClick = { vm.restore(itemId) },
        enabled = !state.busy,
        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.browseRestore(itemId)),
    ) {
        Text("Restore")
    }
    HoldToConfirm(
        onConfirmed = { vm.purge(itemId) },
        enabled = !state.busy,
        modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.browsePurge(itemId)),
    ) {
        Text("Purge")
    }
}

/** The bottom 40 %: the error banner, then the mode's own controls (3.3). */
@Composable
private fun BrowseBar(state: BrowseUiState, vm: BrowseViewModel) {
    ThumbBar {
        state.error?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.BROWSE_ERROR,
                codeTag = Tags.BROWSE_ERROR_CODE,
                retryTag = Tags.BROWSE_ERROR_RETRY,
                onRetry = { vm.retry() },
            )
        }
        when {
            // The pick and Trash arms keep precedence, so neither mode ever shows the create control.
            state.pickMode != null -> PickBar(state, vm)
            state.tab == BrowseTab.Trash -> EmptyTrashBar(state, vm)
            state.creating -> CreatePanel(state, vm)
            else -> {
                if (state.canShowCreate) {
                    TextButton(
                        onClick = { vm.toggleCreate() },
                        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE),
                    ) { Text("New item") }
                }
                SearchField(state, vm)
            }
        }
    }
}

/** 4.7: a name and **Add**. The search field steps aside while it is open — the ThumbBar is 40 % of one screen. */
@Composable
private fun CreatePanel(state: BrowseUiState, vm: BrowseViewModel) {
    // The same node and the same tag as the closed state: one node, one tag, so the panel adds no cancel node.
    TextButton(
        onClick = { vm.toggleCreate() },
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE),
    ) { Text("Cancel") }
    OutlinedTextField(
        value = state.createName,
        onValueChange = { vm.setCreateName(it) },
        singleLine = true,
        label = { Text("Name") },
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_CREATE_NAME),
    )
    Button(
        onClick = { vm.create() },
        enabled = state.canCreate,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_CREATE_CONFIRM),
    ) { Text("Add") }
}

@Composable
private fun PickBar(state: BrowseUiState, vm: BrowseViewModel) {
    val label = if (state.pickMode is PickMode.MoveTarget) "Move here" else "Attach here"
    Button(
        onClick = { vm.pickHere() },
        enabled = state.canPickHere,
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_PICK_HERE),
    ) {
        Text(text = state.targetName?.let { "$label — $it" } ?: label)
    }
    TextButton(
        onClick = { vm.cancelPick() },
        modifier = Modifier.fillMaxWidth().heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_PICK_CANCEL),
    ) {
        Text("Cancel")
    }
}

@Composable
private fun EmptyTrashBar(state: BrowseUiState, vm: BrowseViewModel) {
    if (!state.canEdit) return
    HoldToConfirm(
        onConfirmed = { vm.emptyTrash() },
        enabled = !state.busy && state.trash.isNotEmpty(),
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_EMPTY_TRASH),
    ) {
        Text("Empty trash")
    }
}

@Composable
private fun SearchField(state: BrowseUiState, vm: BrowseViewModel) {
    OutlinedTextField(
        value = state.query,
        onValueChange = { vm.setQuery(it) },
        singleLine = true,
        label = { Text("Search") },
        modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_DP).testTag(Tags.BROWSE_SEARCH),
    )
}
```

`items(count)` is a `LazyListScope` member, so the count form used here needs no extra import;
`androidx.compose.foundation.lazy.items` is only for the element form.

**The `ScanContext` contribution.** Task 7's `ScanContextProvider` already builds the whole context for this
screen from the back-stack entry — `ScanHost.Browse` plus `pickMoveOf` and `pickAttachTag` read off the
`BrowseRoute` itself — so the pick modes need nothing from `BrowseScreen`. Confirm it is there rather than
assuming it:

```bash
grep -n 'hasRoute<BrowseRoute>' -A 4 \
  app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt
```

Expected: the `BrowseRoute` arm of `scanContextOf`, building
`ScanContext(ScanHost.Browse, null, …, it.pickMoveOf, it.pickAttachTag)`, whose third argument is whatever the
`ScanRoute` arm beside it passes for `dirty`. If task 7 left `Browse` out of `scanContextOf`, add that arm here,
with the `ScanRoute` arm's third argument — without it every scan on Browse is `Inert` and both pick modes are
dead.

The screen deliberately reports no `ScanContext.dirty`: it neither writes `AppGraph.scanContext` nor sends
`FieldSettled`. `ScanContext.dirty` means "a text field on the visible screen has unsaved input", and the search
box has none: it applies as you type (debounced 250 ms), a sheet opening over Browse loses nothing, and reporting
it would make every scan `Queued` (section 4's routing table) exactly when the user is filtering the list to find
something to pick (the README's rule for reporting `ScanContext.dirty` names this screen as one that reports
nothing).

The **New item** name field reports nothing either, for the second of those reasons: it lives in the retained
`BrowseViewModel`, so a sheet opening over the panel covers it and Back returns to it with the text intact,
whereas reporting `dirty` would hold the scan silently — `scan.queuedChip` is composed by `ScanIdleContent`, by
the sheet, by the Stow panel and by `ItemThumbBar` (task 11), none of which is on screen over `Browse`. The
README's rule is amended to say so. If that ever changes the seam is `AppGraph.scanContext` plus
`ScanInput.FieldSettled`, exactly as `ItemViewModel.setDirty` uses them.

- [ ] **Step 9: The `BrowseRoute` destination, the ways in from Scan and from the sheet, the crumb pop and the graph factory**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, inside `MainNavHost`'s
`NavHost { … }`:

```kotlin
        composable<BrowseRoute> { entry ->
            val route: BrowseRoute = entry.toRoute()
            val key = listOfNotNull(route.parentId, route.pickMoveOf, route.pickAttachTag).joinToString("|")
            val vm: BrowseViewModel = viewModel(key = "browse:$key") { graph.browseViewModel(route) }
            BrowseScreen(vm = vm, navigator = navigator)
        }
```

with the imports `androidx.lifecycle.viewmodel.compose.viewModel`, `androidx.navigation.toRoute`,
`com.taldro.app.ui.screens.BrowseScreen` and `com.taldro.app.vm.BrowseViewModel`.

The call passes no `onOpenItem`, on purpose. A row body and a trash row's body open the item through
`Navigator.pushItem`, which navigates to `ItemRoute`, and step 1 showed `MainNavHost` has no destination for it:
`NavHostController.navigate` throws for such a route, and `main` is what staging runs. So until task 11 declares
`ItemRoute` and passes `onOpenItem = navigator::pushItem` here, those taps do nothing — the pattern task 7 set with
`ScanScreen`'s `onOpenItem`.

In the same `NavHost`, the `composable<ScanRoute>` block task 7 wrote calls `ScanScreen(...)` without `onBrowse`,
so the Scan screen's **Browse** button (`scan.browse`) still runs task 7's `{}` default and nothing reaches the
destination above. Add this one argument to that call and leave every argument already there as it is:

```kotlin
                    onBrowse = { navigator.openBrowse(BrowseRoute()) },
```

`BrowseRoute` and `Navigator` live in this file's own package, so it needs no import. Flow `11a` (step 10) and
task 14's audit both start with a tap on `scan.browse`; without this line both stop at `browse.root`.

The sheet's two pickers are the other way in. In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TaldroApp.kt`,
the `Main` branch composes task 8's `ScanNavigationCollector(graph.pipeline.navigation)` beside `MainNavHost`, and
its `onOpenBrowse` still runs the `{}` default: **Put in box…** (`resolve.putInBox`) and **Attach to an existing
item…** (`resolve.attach`) emit `PickMoveTarget` / `PickAttachTarget`, the collector builds the `BrowseRoute`, and
nothing navigates. Replace that one call with this one, and leave every other line of the branch as it is:

```kotlin
            ScanNavigationCollector(
                graph.pipeline.navigation,
                onOpenBrowse = navigator::openBrowse,
            )
```

`navigator` is the local task 7's `Main` branch already holds — the one `MainNavHost` receives — and `BrowseRoute`
is not named here, so the file needs no new import. `onOpenItem` stays at its default: the sheet's **Open** goes
to `ItemRoute`, which only task 11 declares. No flow of this task taps either sheet button; task 14's audit opens
the `AttachTarget` picker through `resolve.attach`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt`, replace task 3's
`fun popBrowseTo(parentId: String?)` — this screen is its only caller — with the form that takes the whole route:

```kotlin
    /**
     * A crumb on Browse: pops to the level that shows it. The route carries the pick mode as well as the level,
     * because type-safe Navigation matches a route by all of its arguments: a picker's levels are
     * `BrowseRoute(parentId, pickMoveOf = …)` entries, which `BrowseRoute(parentId)` alone never matches.
     */
    fun popBrowseTo(route: BrowseRoute) {
        nav.popBackStack(route, inclusive = false)
    }
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, with the imports
`com.taldro.app.ui.nav.BrowseRoute` and `com.taldro.app.vm.BrowseViewModel`, after `fun inventoriesViewModel()`:

```kotlin
    /** One per `BrowseRoute` entry; the route is the picker's whole input (4.7). */
    fun browseViewModel(route: BrowseRoute): BrowseViewModel =
        BrowseViewModel(
            route = route,
            items = items,
            trashRepo = trash,
            cache = itemCache,
            index = index,
            lists = listCache,
            active = activeInventory,
            pipeline = pipeline,
            controllers = controllers,
            tape = tape,
        )
```

Then, from `app/`:

```bash
cd app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:assembleDebug
./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata
```

Expected: four `BUILD SUCCESSFUL` lines. `ktlintFormat` runs alone and uncached so it rewrites the sources before
anything checks them: in one invocation `org.gradle.parallel` can schedule `ktlintCheck` first, and from the build
cache `ktlintFormat` is restored without touching a file. The common-metadata compile is the standing check that
nothing JVM-only leaked into `commonMain` (Global Constraints). `ktlintFormat` cannot wrap an over-long line —
`max-line-length` is not auto-correctable — so if `ktlintCheck` reports `standard:max-line-length`, or detekt
reports `MaxLineLength` (detekt counts comment lines too), wrap that line by hand. `ktlintFormat` moves every
`= runTest(dispatcher) {` body onto its own line and indents it four more columns, so a test line that fitted
before the format can be the one that does not after it. The limit is 120 for `.kt` and `.kts` alike, and no
Gradle script is edited by this task.

- [ ] **Step 10: `flows/11a-restore.yaml`**

Create `app/e2e/flows/11a-restore.yaml`. The drive and the assertions are spec 9.4's row for `11a`; the
fixtures and variables are 9.5's. The flow needs Browse and the sheet only, which is why trash / restore is
split from `11b` (task 11).

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml

# The trash tab lists the seeded trashed item and restores it from its own row
- tapOn:
    id: "scan.browse"
- extendedWaitUntil:
    visible:
      id: "browse.root"
    timeout: 10000
- tapOn:
    id: "browse.tabTrash"
- extendedWaitUntil:
    visible:
      id: "browse.restore.${E2E_TRASHED_BROWSE_ID}"
    timeout: 10000
- tapOn:
    id: "browse.restore.${E2E_TRASHED_BROWSE_ID}"
- extendedWaitUntil:
    notVisible:
      id: "browse.restore.${E2E_TRASHED_BROWSE_ID}"
    timeout: 15000
- takeScreenshot: browse-trash-restored

# Back to Scan, idle, nothing queued
- back
- extendedWaitUntil:
    visible:
      id: "scan.root"
    timeout: 10000
- assertVisible:
    id: "scan.state"
    text: "Idle"

# The sheet's own restore: a trashed tag resolves TrashedHere and flips to Here
- openLink: taldro-debug://scan?tag=${E2E_TAG_TRASHED}
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "TrashedHere"
    timeout: 10000
- tapOn:
    id: "resolve.restore"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 15000
- takeScreenshot: sheet-restored
```

Every selector is an `id:`; the only texts asserted are the debug nodes' verbatim state (`ScanState.name`, the
`Resolution` class name). The two restores are deliberately different items — `E2E_TRASHED_BROWSE_ID` for the
tab, `E2E_TAG_TRASHED` for the sheet — so neither half depends on the other's leftovers and the flow is
re-runnable against a freshly seeded inventory.

- [ ] **Step 11: Lint, the whole unit suite, commit**

```bash
cd app
./gradlew --no-daemon ktlintFormat --no-build-cache
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL` three times, with every test class already on `main` still green.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-10-browse
git add app/shared
git commit -m "feat(app): browse, trash and the two pickers"
git add app/e2e/flows/11a-restore.yaml
git commit -m "test(app): flow 11a — restore from the trash tab and from the sheet"
```

- [ ] **Step 12: Gate**

The gate of the task index, executed and pasted into the PR description. `11a` is pass 1 only — the runner
re-runs pass 2 (`FORCE_NO_INDEX=true`) for `07` and `08` alone.

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.BrowseViewModelTest'
grep -o 'tests="[0-9]*" skipped="[0-9]*" failures="[0-9]*" errors="[0-9]*"' \
  shared/build/test-results/testDebugUnitTest/TEST-com.taldro.app.vm.BrowseViewModelTest.xml
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
./gradlew --no-daemon ktlintCheck detekt :shared:compileCommonMainKotlinMetadata :androidApp:verifyReleaseManifest
cd ..
set -a && . ./.env.e2e && set +a
app/e2e/run.sh --flows 11a
```

Expected, in order: `BrowseViewModelTest` green with `tests="25" skipped="0" failures="0" errors="0"` — the
debounce, the levels and crumbs (a picker's crumbs keeping its mode), open versus enter, the trash refresh, the
descendant exclusion, `AttachTarget` with `Unknown(tag)`, `not_trashed` and both scan-to-pick cases, the tagless
create in a level and at the top, the blank name, the failed create and the create while searching; the whole
suite green; `BUILD SUCCESSFUL` with `verifyReleaseManifest: AndroidManifest.xml is clean`; and, in
`app/e2e/out/<RUN_ID>/`, `11a-restore` passing against staging with both screenshots and `[e2e] run <RUN_ID>: OK`.

```bash
git push -u origin app-10-browse
RUN_ID_DONE="$(ls app/e2e/out | tail -1)"
gh pr create --title "feat(app): browse" --body-file - <<EOF
## What
Task 10 of docs/superpowers/plans/2026-09-11-taldro-app: \`BrowseViewModel\` (levels through
\`ItemRepository.children\` and the \`children:\` cache keys, crumbs from the level box's \`path\`, search
debounced 250 ms and capped at 50, the Items / Trash tabs with restore, purge and empty trash, and both
pickers with selection, **Top level**, the no-selection default and the descendant guard, and **New item** —
a name field in the \`ThumbBar\` posting \`CreateItem(name, parentId)\` with \`tags\` absent and pushing the created
item); \`BrowseScreen\`,
\`ItemRow\` and \`Breadcrumb\`; the \`browse.*\` testTags; the \`BrowseRoute\` destination, the Scan screen's
\`onBrowse\`, the sheet's **Put in box…** and **Attach to an existing item…** reaching the pickers through
\`ScanNavigationCollector\`, and \`AppGraph.browseViewModel\`; \`Navigator.popBrowseTo\` taking the whole route, so
a crumb pops within a picker; \`app/e2e/flows/11a-restore.yaml\`.

## Verified
- \`:shared:testDebugUnitTest --tests BrowseViewModelTest\` — 25 tests, 0 failures; whole suite green
- \`ktlintCheck\`, \`detekt\`, \`:shared:compileCommonMainKotlinMetadata\`, \`:androidApp:verifyReleaseManifest\` — BUILD SUCCESSFUL
- \`app/e2e/run.sh --flows 11a\` against staging, RUN_ID ${RUN_ID_DONE}: 11a-restore passed; screenshots attached from app/e2e/out/${RUN_ID_DONE}/

## Left out
\`ItemScreen\` (task 11). Until it declares \`ItemRoute\`, a row body and a trash row's body do nothing:
\`BrowseScreen\`'s \`onOpenItem\` stays at its \`{}\` default, because navigating to a route without a destination
throws. Flows \`10\` and \`11b\` wait for it too. The \`AttachTarget\` picker is covered by
\`BrowseViewModelTest\` only — spec 9.4 gives it no flow in v1. A tag field on the create panel: **New item**
pushes the created \`Item\`, where the tag list, the **Tag** field, the hygiene check and the 409 handling all
already are (4.5), so a second tag surface here would duplicate four things and cram a third control into a bar
that is 40 % of the screen; the one-tap create with a tag already in hand stays the \`Unknown\` sheet's. This
task's e2e gate is unchanged at \`--flows 11a\`: \`ItemRoute\` gets its destination in task 11, so the create's
end-to-end proof is flow \`13-create-and-tag.yaml\` at task 11's gate, and here it is covered by
\`BrowseViewModelTest\` alone, as \`AttachTarget\` already is. The physical NFC read path is untested: every
scan here comes through the debug injector.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks "$(gh pr view --json url -q .url)" --watch --fail-fast
```

Expected: the `app` job green on the PR. That command is CLAUDE.md's merge gate — it fails on the first red
check rather than watching the rest out, and `gh pr view` on this branch supplies the URL it takes. The task is
done when it is green.

## Plan defects found

1. **Spec 4.7's "the breadcrumb is served from `ItemCache` when present" cannot be met as written.** Task 6
   caches `ItemDto`, and `path` exists only on `ItemDetail`, the separate schema `GET …/items/{id}` answers, so
   nothing in `ItemCache` ever carries a path. This task memoises the built crumb list in `ListCache` under
   `children:path:<itemId>` — inside the `children:` prefix so 6.4's invalidation and the 30 s `CHILDREN_TTL`
   both cover it, which also bounds how long a crumb chain can survive a move made elsewhere. The spec sentence
   should name the memo, or `ItemCache` should hold `ItemDetail` (a task 6 decision, not this one's).
2. **The stale-level case depends on `ItemRepository.children` storing its page.** 6.3's
   stale-while-revalidate only works if `children` writes `ListKeys.children(parentId)` on every Ok, which task
   6 does; if it ever stops, `a_stale_cached_level_renders_before_the_refetch_lands` fails here with an empty
   first frame and the fix belongs in task 6, not in this file.
3. **Spec 4.7's crumb pop and the README's `Navigator.popBrowseTo(parentId: String?)` drop the pick mode.**
   Type-safe Navigation matches a route by all of its arguments, so
   `popBackStack(BrowseRoute(parentId = crumbId))` never matches a picker's `BrowseRoute(parentId, pickMoveOf = …)`
   entry, and every crumb in `MoveTarget` and `AttachTarget` would pop nothing — silently, since `popBackStack`
   only answers false. This task gives `popBrowseTo` the whole route (this screen is its only caller) and
   `BrowseViewModel.crumb` builds it with the entry's pick fields. The spec sentence and the README's `ui.nav`
   line should say the same.
4. **"A level is only ever entered from the level above" (spec 4.7) is not true of a search result.** Enter
   on a result pushes `BrowseRoute(parentId = id)` over the level the search ran on, so the ancestors between
   that level and the box are not on the stack and their crumbs pop nothing; the root crumb, **Up** and Back
   still work. Whether such a crumb should push the ancestor instead, as `Navigator.openAncestor` does on
   `Item`, is a spec decision this task does not make.
5. **The README's `ItemRow` and `Breadcrumb` lines are the narrow drafts.** This task fixes
   `ItemRow(item, rowTag, enterTag, onOpen, onEnter, modifier, enabled, selected, subtitle, trailing)` and
   `Breadcrumb(root, rootTag, crumbs, tagFor, onRoot, onCrumb, modifier)`, which is what task 11 consumes; the
   README's `ui.components` block should carry these, and its Browse row of the testTag catalogue
   `browse.errorRetry`.
6. **Spec 4.7's row body → `Navigator.pushItem(id)` cannot run before task 11.** `pushItem` navigates to
   `ItemRoute`, which has no destination until task 11, and `NavHostController.navigate` throws for a route the
   graph does not declare — so on `main`, which staging runs, a tap on any Browse row would crash the app between
   the two merges. `BrowseScreen` therefore takes `onOpenItem: (String) -> Unit = {}`, the pattern task 7 set with
   `ScanScreen`'s `onOpenItem`, and this task's destination leaves it at its default; task 11 passes
   `onOpenItem = navigator::pushItem` when it declares `ItemRoute`. Task 8's `ScanNavigationCollector` follows the
   same rule: its `onOpenBrowse` stays a no-op until this task declares `BrowseRoute` and passes
   `navigator::openBrowse` (step 9), and its `onOpenItem` until task 11. The spec's task breakdown and the
   README's task-index row still say "row body → `pushItem`" for this task; that call arrives with task 11.
7. **Step 8's `TabsRow` disabled the tab the user is standing on.** `enabled = state.tab != BrowseTab.Items`
   and `!= BrowseTab.Trash` were this brief's own lines, and they invert the affordance: with the Trash tab
   open, **Trash** renders greyed out and **Items** renders live, so the control says the opposite of where the
   user is — visible in the passing e2e screenshot `browse-trash-restored`. Spec 4.7 asks for a *segmented
   control*, which marks the current segment rather than deadening it. Step 8 now keeps both halves enabled and
   marks the current one (a filled `Button` against the other's `TextButton`, plus `semantics { selected }`);
   `setTab` already returns early for the tab it is on, so a tap on the current half is inert either way.
8. **The pick's Tape wait had one terminal case where it needs two.** `first()` over "a matching non-`Pending`
   row" never completes if that row is *removed* rather than finished — and `Session` pairs
   `ScanPipeline.reset()` with `Tape.clear()` (11.4), which does exactly that. The coroutine parked forever with
   `busy` true, leaving **Move here**, restore / purge / empty trash and **New item** disabled for the life of
   the entry, with **Cancel** the only way off the screen. `awaitPick` follows the row by id once it has seen
   it, so "the row is gone" is an observed fact, and answers `null` for it: `busy` clears and no event fires.
9. **A pick could land on a picker the user cannot see.** `ScanPipeline.navigation` is a `SharedFlow`, so every
   live collector receives every `PickedInBrowse`, and `enter()` pushes a deeper picker while leaving the one
   below it alive. A view model that subscribed in its own `init` therefore recorded a scan-to-pick on *both*
   entries of a two-level pick; back out one level and that picker offered **Move here — &lt;item&gt;** for a target
   that was in neither its list nor its highlight, and the tap moved the item somewhere invisible. The
   subscription is now `BrowseViewModel.collectPicks()`, started by `BrowseScreen` and held only while the
   `NavBackStackEntry` is RESUMED. Gating on `ScanContext` instead **cannot** work: `ScanContextProvider` builds
   the Browse context from `pickMoveOf` / `pickAttachTag` alone and names no level, so the two entries of one
   pick are described by the identical context. The lifecycle is the only thing that separates them.
