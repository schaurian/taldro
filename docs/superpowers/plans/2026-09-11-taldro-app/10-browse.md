# Task 10: Browse

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/BrowseViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/BrowseScreen.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/ItemRow.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/components/Breadcrumb.kt`
- Create: `app/e2e/flows/11a-restore.yaml`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (the Browse constants and builders, appended to `all`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt` (the `BrowseRoute` destination composes `BrowseScreen`), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`fun browseViewModel(route: BrowseRoute)`)
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/BrowseViewModelTest.kt`

**Interfaces:**
- Consumes (every name as the README's Shared interfaces and Test harness interface give it, corrected to what tasks 6–8 actually merged — the merged code wins, Global Constraints):
  - `ui/nav` (task 3): `BrowseRoute(parentId, pickMoveOf, pickAttachTag)`; `Navigator.pushItem(id)`, `openBrowse(route: BrowseRoute)`, `popBrowseTo(parentId: String?)`, `back(): Boolean`; `MainNavHost(graph, nav, navigator)`.
  - `repo` (task 6): `ItemRepository.children(parentId: String?, limit: Int = 1000): ApiResult<ItemsPage>` (stores the page under `ListKeys.children(parentId)`), `search(q: String, limit: Int = 50): ApiResult<ItemsPage>`, `get(id): ApiResult<ItemDetail>` (the body is `ItemDto` flattened plus `path: List<PathEntry>`), `restore(id): ApiResult<ItemDto>`; `fun ItemDetail.toItem(json: Json): ItemDto`; `TrashRepository.list(): ApiResult<List<TrashEntry>>`, `purge(id): ApiResult<Unit>`, `purgeAll(): ApiResult<Unit>`.
  - `cache` (tasks 4, 6): `ItemCache.get(id): ItemDto?`; `ListCache.peek<T>(key): Cached<T>?` (`Cached(value, fetchedAt, stale)`), `ListCache.put<T>(key, value, ttl = ListKeys.ttlOf(key))`; `ListKeys.CHILDREN`, `ListKeys.children(parentId)`.
  - `index` (task 6): `TagIndex.isDescendant(itemId, ofId): Boolean`, `byId(itemId): IndexEntry?`.
  - `auth` (tasks 3, 4): `ActiveInventory.current: StateFlow<InventorySummary?>`; `InventorySummary.role(): Role`, `Role.canEdit`.
  - `scan` (tasks 7, 8): `ScanPipeline.perform(controller: JobController, r: Resolution)`, `ScanPipeline.navigation: SharedFlow<ScanEffect>` carrying `ScanEffect.PickedInBrowse(itemId: String?)` for a **qualifying** `Here` — task 7's `ScanPipeline.pick(tag, context)` runs while `ScanContext.host == Browse` with a pick mode set, applies the moved-item / descendant guard of 4.7 itself, plays `Feedback.RESOLVED` on a qualifying pick and `Feedback.NEUTRAL` on anything else, emits the effect only when it qualifies and leaves `ScanPipeline.state` at `Idle` (task 7's `a_pick_context_selects_the_target_and_leaves_the_state_idle`). This view model therefore only records the selection and plays **no** haptic of its own; `Resolution.Here(tag, item, inventory, elsewhere)`, `Resolution.Unknown(tag)`.
  - `job` / `tape` (tasks 7, 8): `ControllerFactory.from(ref: JobRef): JobController`; `JobRef.Move(itemId, targetParentId)`, `JobRef.Link(itemId)`; `Tape.rows: StateFlow<List<TapeRow>>`; `RowStatus`, `RefusalReason`.
  - `images` (task 6): `fun ItemDto.thumbRef(): ImageRef?`; Coil's singleton loader, installed by `TaldroApplication` from `AppGraph.images` (`SingletonImageLoader.setSafe`), which is what `TapeRowView` (task 7) already draws through — `AppGraph.images` is `ImageLoader?`, so no screen of this task takes a loader parameter (Plan defects, item 4).
  - `ui` (tasks 1, 7, 8), the composables this task calls with the signatures it assumes — the README's Shared interfaces do not fix them (Plan defects, item 1): `@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)` (sizes itself to the bottom 40 %); `@Composable fun ErrorBanner(error: TaldroError, tag: String, codeTag: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier)`; `@Composable fun ProgressHairline(visible: Boolean, modifier: Modifier = Modifier)`; `@Composable fun HoldToConfirm(onConfirmed: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit)`; `Typography.itemName`, `Typography.body`; `class EditState`, `val LocalEditState`, `@Composable fun ScanContextProvider(graph, nav)` (task 7: it derives `ScanHost.Browse`, `pickMoveOf` and `pickAttachTag` from the `BrowseRoute` entry itself).
  - Generated models (task 6 records the names the generator emits; the API's struct names win over the README's): `ItemDto` (`id`, `name`, `parentId`, `childCount`, `tags`, `deletedAt`, `image?.thumbUrl`), `ItemDetail` (`ItemDto`'s fields flattened plus `path: List<PathEntry>`), `ItemsPage` (`items`, `nextCursor`), `TrashEntry` (`item`, `contains`), `PathEntry` (`id`, `name`), `InventorySummary`, all in `com.taldro.app.api.generated`.
  - Test harness: `TestGraph` (`graph`, `server`, `clock`, `scanner`, `haptics`, `pipeline`, `tape`, `index`, `items`, `cache`, `lists`, `active`, `signedIn`, `scanContext`), `FakeTaldroServer` (`addUser`, `addItem`, `trashItem`, `addMember`, `item`, `requests`, `clearRequests`, `fail`, `failNetwork`, `gate(method, pathPrefix): Gate` with `arrived` / `release`), `FakeTaldroServer.seedInventory(owner, name): Seeded` (`inventory`, `boxA`, `boxB`, `itemInB`, `itemA`, `itemC`, `itemD`, `trashed`), `FakeTagScanner.emit`, `FakeHaptics.playedFeedback()` / `clear()`, `FakeClock.advance`.
  - Runner (tasks 1, 3, 4): `app/e2e/run.sh --flows 11a`, `subflows/sign-in.yaml`, the exports `E2E_TRASHED_BROWSE_ID`, `E2E_TAG_TRASHED`.
- Produces:
  - `package com.taldro.app.vm`: `enum class BrowseTab { Items, Trash }`; `sealed interface PickMode { MoveTarget(itemId); AttachTarget(tag) }`; `sealed interface PickSelection { None; Root; Target(id) }`; `data class BrowseRow(item: ItemDto, enterable: Boolean, disabled: Boolean, selected: Boolean)`; `data class BrowseUiState(tab, parentId, pickMode, inventoryName, query, crumbs: List<PathEntry>, rows: List<BrowseRow>, capped: Int?, trash: List<TrashEntry>, trashCapped, loading, selection, targetName: String?, movedItem: ItemDto?, busy, error: TaldroError?, canEdit) { val searching; val canPickHere }`; `sealed interface BrowseEvent { OpenItem(id); EnterLevel(route: BrowseRoute); PopToLevel(parentId: String?); PopBack }`; `class BrowseViewModel(route: BrowseRoute, items: ItemRepository, trashRepo: TrashRepository, cache: ItemCache, index: TagIndex, lists: ListCache, active: ActiveInventory, pipeline: ScanPipeline, controllers: ControllerFactory, tape: Tape, json: Json) : ViewModel { val state: StateFlow<BrowseUiState>; val events: SharedFlow<BrowseEvent>; fun setQuery(q: String); fun setTab(tab: BrowseTab); fun retry(); fun open(id: String); fun enter(id: String); fun up(); fun crumb(id: String?); fun select(id: String); fun selectRoot(); fun pickHere(); fun cancelPick(); fun restore(id: String); fun purge(id: String); fun emptyTrash() }`, with `companion object { SEARCH_DEBOUNCE_MS; SEARCH_LIMIT; LEVEL_LIMIT; TRASH_CAP; TOP_LEVEL; PATH }`.
  - The `ListCache` key `children:path:<itemId>` holding the crumb list of one level (this task owns it; it shares the `children:` prefix so 6.4's `ListCache.invalidate("children:")` and its 30 s TTL both apply — Plan defects, item 2).
  - `package com.taldro.app.ui.components`: `@Composable fun ItemRow(item: ItemDto, rowTag: String, enterTag: String, onOpen: () -> Unit, onEnter: (() -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true, selected: Boolean = false, subtitle: String? = null, trailing: (@Composable RowScope.() -> Unit)? = null)`; `@Composable fun Breadcrumb(root: String?, rootTag: String?, crumbs: List<PathEntry>, tagFor: (String) -> String, onRoot: () -> Unit, onCrumb: (String) -> Unit, modifier: Modifier = Modifier)` (task 11's `Item` reuses it with `root = null`).
  - `package com.taldro.app.ui.screens`: `@Composable fun BrowseScreen(vm: BrowseViewModel, navigator: Navigator, modifier: Modifier = Modifier)`.
  - `package com.taldro.app.di`: `AppGraph.browseViewModel(route: BrowseRoute): BrowseViewModel`.
  - `Tags`: `BROWSE_ROOT`, `BROWSE_SEARCH`, `BROWSE_TAB_ITEMS`, `BROWSE_TAB_TRASH`, `BROWSE_UP`, `BROWSE_CRUMB_ROOT`, `BROWSE_EMPTY_TRASH`, `BROWSE_EMPTY`, `BROWSE_PICK_HERE`, `BROWSE_PICK_ROOT`, `BROWSE_PICK_CANCEL`, `BROWSE_ERROR`, `BROWSE_ERROR_CODE`; builders `browseCrumb(itemId)`, `browseRow(itemId)`, `browseEnter(itemId)`, `browseRestore(itemId)`, `browsePurge(itemId)`.
  - `app/e2e/flows/11a-restore.yaml`.

- [ ] **Step 1: Worktree, SDK location, and the names this task compiles against**

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-10-browse -b app-10-browse origin/main
cd .claude/worktrees/app-10-browse
printf 'sdk.dir=%s\n' "$HOME/Android/Sdk" > app/local.properties
git check-ignore -v app/local.properties
git log --oneline -1 -- app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ResolveSheet.kt
```

Expected: `app/local.properties` written with `sdk.dir=/home/schaurian/Android/Sdk` and reported as ignored by `.gitignore:/app/local.properties`, and one commit for `ResolveSheet.kt` (task 8 is merged; task 9 need not be). `app/local.properties` is per machine and gitignored, so every fresh worktree needs its own: `ANDROID_HOME` and `ANDROID_SDK_ROOT` are exported by no shell profile on this machine and `.mise.toml` has no `[env]` entry for them, so without it every `./gradlew` below dies at configuration with *SDK location not found. Define a valid SDK location with an ANDROID_HOME environment variable or by setting the sdk.dir path in your project's local.properties file*. Anything that reaches for `adb`, `aapt2` or `apksigner` goes through `$HOME/Android/Sdk/platform-tools/…` or `…/build-tools/…`, never a bare name.

If `api/openapi.json` changed since the last app task: `mise run app:client` and commit `chore(app): regenerate client from api/openapi.json` first.

Confirm the generated model names and the four repository signatures this task compiles against (the committed client and task 6's code are the authority, Global Constraints):

```bash
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
grep -rhoE "(data )?class (ItemDto|ItemDetail|ItemsPage|TrashEntry|PathEntry)\b" "$GEN" | sort -u
grep -rn '^package ' "$GEN" | head -2
REPO=app/shared/src/commonMain/kotlin/com/taldro/app/repo
grep -nE 'suspend fun (get|children|search|restore)\(' "$REPO/ItemRepository.kt"
grep -nE 'fun ItemDetail.toItem\(' "$REPO/ItemRepository.kt"
grep -nE 'suspend fun (list|purge|purgeAll)\(' "$REPO/TrashRepository.kt"
grep -n 'fun gate(' -A 3 app/shared/src/commonTest/kotlin/com/taldro/app/fake/FakeTaldroServer.kt
```

Expected: the five model names, the package line (`com.taldro.app.api.generated`), `get(id): ApiResult<ItemDetail>`, `children`, `search`, `restore(id): ApiResult<ItemDto>`, the `toItem` extension, the three trash calls, and `fun gate(method: String, pathPrefix: String): Gate`.

Every Kotlin block below is written with those names, and the README's Shared interfaces now pin the same set: `ItemDto` for the list, lookup and write response body, `ItemsPage` for one page, `ItemDetail` (`path` non-null) for what `ItemRepository.get` answers, with `toItem(json)` converting the second into the first. The package is pinned too: models in `com.taldro.app.api.generated.models`, apis in `…generated.apis` (README Global Constraints, task 2). If the committed client emits a name that still differs, that spelling wins — apply it to every block of this task and to nothing else, since the property names are identical either way.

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
                route = route, items = g.items, trashRepo = g.graph.trash, cache = g.cache, index = g.index,
                lists = g.lists, active = g.active, pipeline = g.pipeline, controllers = g.graph.controllers,
                tape = g.tape, json = g.graph.client.json,
            )

        /** Recorded requests as (method, path after `/inventories/{inv}`), in order. */
        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

        fun listings(): List<FakeTaldroServer.Recorded> =
            g.server.requests.filter { it.method == "GET" && it.path.endsWith("/items") }
    }

    private suspend fun TestScope.shelf(): Shelf {
        val g = TestGraph(scheduler = testScheduler)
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

    // --- levels, crumbs, search ---

    @Test
    fun root_level_lists_live_root_items_with_the_root_crumb_only() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        advanceUntilIdle()
        val st = vm.state.value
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
        advanceUntilIdle()
        val st = vm.state.value
        assertEquals(listOf(sh.s.boxA.id, sh.s.boxB.id), st.crumbs.map { it.id })
        assertEquals(listOf("e2e box A", "e2e box B"), st.crumbs.map { it.name })
        assertEquals(listOf(sh.s.itemInB.id), st.rows.map { it.item.id })
        val gets = sh.g.server.requests.count { it.path.endsWith("/items/${sh.s.boxB.id}") }
        assertEquals(1, gets, "one GET for the level box's path")
        assertEquals(sh.s.boxB.id, sh.listings().single().query["parent"])

        sh.g.server.clearRequests()
        val again = sh.browse(BrowseRoute(parentId = sh.s.boxB.id))
        advanceUntilIdle()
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
        advanceUntilIdle()
        assertEquals(3, first.state.value.rows.size)
        sh.g.clock.advance(31.seconds)
        sh.g.server.addItem(sh.inv, "late arrival")
        val gate = sh.g.server.gate("GET", "/inventories/${sh.inv}/items")
        val second = sh.browse()
        gate.arrived.await()
        runCurrent()
        assertEquals(3, second.state.value.rows.size, "the cached page renders while the fetch is gated")
        assertTrue(second.state.value.loading)
        gate.release.complete(Unit)
        advanceUntilIdle()
        assertEquals(4, second.state.value.rows.size)
        assertFalse(second.state.value.loading)
    }

    @Test
    fun a_failed_level_fetch_shows_the_error_and_retry_reloads() = runTest(dispatcher) {
        val sh = shelf()
        // TaldroClient retries a GET once on IOException (6.1): two failures make one visible error.
        sh.g.server.failNetwork("GET", "/inventories/${sh.inv}/items", times = 2)
        val vm = sh.browse()
        advanceUntilIdle()
        assertIs<TaldroError.Network>(vm.state.value.error)
        assertTrue(vm.state.value.rows.isEmpty())
        vm.retry()
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        assertEquals(3, vm.state.value.rows.size)
    }

    @Test
    fun search_is_debounced_250ms_and_sent_verbatim() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        advanceUntilIdle()
        sh.g.server.clearRequests()
        vm.setQuery("e2e")
        vm.setQuery("e2e%_b")
        assertEquals("e2e%_b", vm.state.value.query)
        advanceTimeBy(200)
        runCurrent()
        assertTrue(sh.g.server.requests.none { it.query.containsKey("q") }, "nothing is sent before 250 ms")
        advanceTimeBy(100)
        runCurrent()
        advanceUntilIdle()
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
        advanceUntilIdle()
        assertEquals(50, vm.state.value.rows.size)
        assertEquals(50, vm.state.value.capped)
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
        advanceUntilIdle()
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
        advanceUntilIdle()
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
        advanceUntilIdle()
        val events = record(vm)
        vm.crumb(sh.s.boxB.id)
        runCurrent()
        assertTrue(events.isEmpty(), "the crumb of the open level is a no-op")
        vm.crumb(sh.s.boxA.id)
        vm.crumb(null)
        vm.up()
        runCurrent()
        assertEquals(
            listOf(BrowseEvent.PopToLevel(sh.s.boxA.id), BrowseEvent.PopToLevel(null), BrowseEvent.PopBack),
            events,
        )
    }

    // --- trash ---

    @Test
    fun trash_tab_lists_entries_and_refetches_after_restore() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        vm.setTab(BrowseTab.Trash)
        advanceUntilIdle()
        assertEquals(listOf(sh.s.trashed.id), vm.state.value.trash.map { it.item.id })
        sh.g.server.clearRequests()
        vm.restore(sh.s.trashed.id)
        advanceUntilIdle()
        assertEquals(listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"), sh.calls())
        assertTrue(vm.state.value.trash.isEmpty())
        assertNull(sh.g.server.item(sh.inv, sh.s.trashed.id)!!.deletedAt)
        assertNull(vm.state.value.error)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun purge_and_empty_trash_refetch_the_listing() = runTest(dispatcher) {
        val sh = shelf()
        val extra = sh.g.server.addItem(sh.inv, "e2e trashed for browse", tags = listOf("e2e-item-trashed-browse"))
        sh.g.server.trashItem(sh.inv, extra.id)
        val vm = sh.browse()
        vm.setTab(BrowseTab.Trash)
        advanceUntilIdle()
        assertEquals(setOf(sh.s.trashed.id, extra.id), vm.state.value.trash.map { it.item.id }.toSet())

        sh.g.server.clearRequests()
        vm.purge(extra.id)
        advanceUntilIdle()
        assertEquals(listOf("DELETE" to "/trash/${extra.id}", "GET" to "/trash"), sh.calls())
        assertNull(sh.g.server.item(sh.inv, extra.id))
        assertEquals(listOf(sh.s.trashed.id), vm.state.value.trash.map { it.item.id })

        sh.g.server.clearRequests()
        vm.emptyTrash()
        advanceUntilIdle()
        assertEquals(listOf("DELETE" to "/trash", "GET" to "/trash"), sh.calls())
        assertTrue(vm.state.value.trash.isEmpty())
        assertNull(sh.g.server.item(sh.inv, sh.s.trashed.id))
    }

    @Test
    fun not_trashed_on_restore_refreshes_silently() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse()
        vm.setTab(BrowseTab.Trash)
        advanceUntilIdle()
        sh.g.server.fail("POST", "/inventories/${sh.inv}/items/${sh.s.trashed.id}/restore", 409, "not_trashed")
        sh.g.server.clearRequests()
        vm.restore(sh.s.trashed.id)
        advanceUntilIdle()
        assertNull(vm.state.value.error)
        val calls = sh.calls()
        assertEquals(
            listOf("POST" to "/items/${sh.s.trashed.id}/restore", "GET" to "/trash"),
            calls.take(2),
            "the 409 is swallowed and the listing is refetched",
        )
        // 6.4 runs TagIndex.refresh() for the 409 too; its debounce and its paged listing land afterwards.
        assertTrue(calls.drop(2).all { it == "GET" to "/items" }, "only the index rebuild follows: $calls")
        assertEquals(listOf(sh.s.trashed.id), vm.state.value.trash.map { it.item.id }, "nothing was restored")
    }

    @Test
    fun a_viewer_gets_no_trash_actions() = runTest(dispatcher) {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@example.com")
        val seeded = g.server.seedInventory(owner, "Home")
        val viewer = g.server.addUser("viewer@example.com")
        g.server.addMember(seeded.inventory.id, viewer, "viewer")
        g.signedIn(viewer, seeded.inventory.id)
        val vm = Shelf(g, seeded).browse()
        advanceUntilIdle()
        assertFalse(vm.state.value.canEdit)
    }

    // --- MoveTarget ---

    @Test
    fun move_target_disables_the_moved_item_and_its_descendants_and_selects_a_row() = runTest(dispatcher) {
        val sh = shelf()
        val root = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
        advanceUntilIdle()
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
        advanceUntilIdle()
        assertEquals(setOf(sh.s.boxB.id, sh.s.itemC.id), inA.state.value.rows.map { it.item.id }.toSet())
        assertTrue(inA.state.value.rows.all { it.disabled }, "everything inside the moved box is a descendant")
    }

    @Test
    fun move_here_performs_a_move_row_and_pops_on_done() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemD.id))
        advanceUntilIdle()
        assertEquals(sh.s.itemD.id, vm.state.value.movedItem?.id)
        assertTrue(vm.state.value.canPickHere, "with nothing selected the target is the open level")
        val events = record(vm)
        vm.select(sh.s.boxA.id)
        vm.pickHere()
        advanceUntilIdle()
        assertEquals(listOf(BrowseEvent.PopBack), events)
        assertEquals(sh.s.boxA.id, sh.g.server.item(sh.inv, sh.s.itemD.id)!!.parentId)
        val row = sh.g.tape.rows.value.first()
        assertEquals(JobRef.Move(sh.s.itemD.id, sh.s.boxA.id), row.job)
        assertEquals(RowStatus.Done, row.status)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun move_here_with_nothing_selected_targets_the_open_level_or_the_root() = runTest(dispatcher) {
        val sh = shelf()
        val inB = sh.browse(BrowseRoute(parentId = sh.s.boxB.id, pickMoveOf = sh.s.itemD.id))
        advanceUntilIdle()
        inB.pickHere()
        advanceUntilIdle()
        assertEquals(sh.s.boxB.id, sh.g.server.item(sh.inv, sh.s.itemD.id)!!.parentId)

        val root = sh.browse(BrowseRoute(pickMoveOf = sh.s.itemC.id))
        advanceUntilIdle()
        sh.g.server.clearRequests()
        root.pickHere()
        advanceUntilIdle()
        val patch = sh.g.server.requests.single { it.method == "PATCH" }
        assertEquals(JsonNull, patch.body!!.jsonObject["parent_id"], "a move to the root is an explicit null")
        assertNull(sh.g.server.item(sh.inv, sh.s.itemC.id)!!.parentId)
    }

    @Test
    fun move_here_refused_by_the_server_keeps_the_picker_with_the_error() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
        advanceUntilIdle()
        val events = record(vm)
        sh.g.server.fail("PATCH", "/inventories/${sh.inv}/items/${sh.s.boxA.id}", 409, "cycle")
        vm.select(sh.s.itemA.id)
        vm.pickHere()
        advanceUntilIdle()
        assertTrue(events.isEmpty())
        assertIs<TaldroError.Cycle>(vm.state.value.error)
        assertFalse(vm.state.value.busy)
        assertIs<RowStatus.Refused>(sh.g.tape.rows.value.first().status)
    }

    // --- AttachTarget ---

    @Test
    fun attach_here_links_the_tag_through_read_modify_write_and_pops() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickAttachTag = "e2e-new-tag"))
        advanceUntilIdle()
        assertFalse(vm.state.value.canPickHere, "the root level with nothing selected has no target")
        val events = record(vm)
        vm.select(sh.s.itemA.id)
        assertTrue(vm.state.value.canPickHere)
        sh.g.server.clearRequests()
        vm.pickHere()
        advanceUntilIdle()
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
        advanceUntilIdle()
        assertTrue(inA.state.value.canPickHere)
        inA.pickHere()
        advanceUntilIdle()
        assertTrue(sh.g.server.item(sh.inv, sh.s.boxA.id)!!.tags.contains("e2e-another"))

        val taken = sh.browse(BrowseRoute(pickAttachTag = "e2e-item-a"))
        advanceUntilIdle()
        val events = record(taken)
        taken.select(sh.s.itemD.id)
        taken.pickHere()
        advanceUntilIdle()
        assertTrue(events.isEmpty())
        val err = assertIs<TaldroError.TagTaken>(taken.state.value.error)
        assertEquals(sh.s.itemA.id, err.itemId)
        assertFalse(taken.state.value.busy)
    }

    // --- scan-to-pick (section 4: a qualifying Here on Browse in a pick mode selects the target) ---

    @Test
    fun scan_to_pick_in_move_target_selects_a_qualifying_here_and_refuses_a_descendant() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickMoveOf = sh.s.boxA.id))
        advanceUntilIdle()
        sh.g.scanContext(ScanContext(ScanHost.Browse, null, false, sh.s.boxA.id, null))
        sh.g.scanner.emit("e2e-item-a")
        advanceUntilIdle()
        assertEquals(PickSelection.Target(sh.s.itemA.id), vm.state.value.selection)
        assertEquals(ScanState.Idle, sh.g.pipeline.state.value, "no sheet opens in a pick mode")

        sh.g.haptics.clear()
        sh.g.scanner.emit("e2e-item-in-b")
        advanceUntilIdle()
        assertEquals(
            PickSelection.Target(sh.s.itemA.id),
            vm.state.value.selection,
            "a descendant of the moved box is refused",
        )
        // The pipeline plays it, not the view model: one NEUTRAL per refused scan (4.7).
        assertEquals(listOf(Feedback.NEUTRAL), sh.g.haptics.playedFeedback())
    }

    @Test
    fun scan_to_pick_in_attach_target_selects_any_here() = runTest(dispatcher) {
        val sh = shelf()
        val vm = sh.browse(BrowseRoute(pickAttachTag = "e2e-x"))
        advanceUntilIdle()
        sh.g.scanContext(ScanContext(ScanHost.Browse, null, false, null, "e2e-x"))
        sh.g.scanner.emit("e2e-item-d")
        advanceUntilIdle()
        assertEquals(PickSelection.Target(sh.s.itemD.id), vm.state.value.selection)
        assertEquals("e2e item D", vm.state.value.targetName)
    }
}
```

Two harness facts these cases rest on, both already true on `main`: `TestGraph` builds the app-scoped `ScanViewModel`, which is what collects `TagScanner.tags` and calls `ScanPipeline.submit` (task 7) — without that collector `scanner.emit` reaches nothing and both scan-to-pick cases fail on the selection assertion; and `FakeHaptics.playedFeedback()` records every `play()` in order, so `clear()` before the second emit is what makes the single-NEUTRAL assertion exact.

- [ ] **Step 3: Run to verify failure**

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.BrowseViewModelTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … BrowseViewModelTest.kt:… Unresolved reference 'BrowseViewModel'` (and `'BrowseEvent'`, `'BrowseTab'`, `'PickSelection'`).

- [ ] **Step 4: Browse testTags**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, inside `object Tags`, add after the last constant block (before `val all`):

```kotlin
    // Browse (task 10; spec 4.7). Rows and per-row actions are keyed by the server id only;
    // there is no positional browse.row.<n>.
    const val BROWSE_ROOT = "browse.root"
    const val BROWSE_SEARCH = "browse.search"
    const val BROWSE_TAB_ITEMS = "browse.tabItems"
    const val BROWSE_TAB_TRASH = "browse.tabTrash"
    const val BROWSE_UP = "browse.up"
    const val BROWSE_CRUMB_ROOT = "browse.crumbRoot"
    const val BROWSE_EMPTY_TRASH = "browse.emptyTrash"
    const val BROWSE_EMPTY = "browse.empty"
    const val BROWSE_PICK_HERE = "browse.pickHere"
    const val BROWSE_PICK_ROOT = "browse.pickRoot"
    const val BROWSE_PICK_CANCEL = "browse.pickCancel"
    const val BROWSE_ERROR = "browse.error"
    const val BROWSE_ERROR_CODE = "browse.errorCode"

    fun browseCrumb(itemId: String): String = "browse.crumb.$itemId"

    fun browseRow(itemId: String): String = "browse.row.$itemId"

    fun browseEnter(itemId: String): String = "browse.enter.$itemId"

    fun browseRestore(itemId: String): String = "browse.restore.$itemId"

    fun browsePurge(itemId: String): String = "browse.purge.$itemId"
```

and append these thirteen elements to the `listOf(...)` of `val all`, after the last element it already has:

```kotlin
        BROWSE_ROOT, BROWSE_SEARCH, BROWSE_TAB_ITEMS, BROWSE_TAB_TRASH, BROWSE_UP, BROWSE_CRUMB_ROOT,
        BROWSE_EMPTY_TRASH, BROWSE_EMPTY, BROWSE_PICK_HERE, BROWSE_PICK_ROOT, BROWSE_PICK_CANCEL,
        BROWSE_ERROR, BROWSE_ERROR_CODE,
```

```bash
cd app
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.ui.TagsTest'
```

Expected: `BUILD SUCCESSFUL` — task 1's convention test accepts every new constant (`browse.tabItems`, `browse.crumbRoot`, `browse.errorCode` are lower camel after the dot).

- [ ] **Step 5: `BrowseViewModel`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/BrowseViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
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
import kotlinx.serialization.json.Json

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
    val error: TaldroError? = null,
    val canEdit: Boolean = false,
) {
    val searching: Boolean get() = query.isNotBlank()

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

    data class PopToLevel(val parentId: String?) : BrowseEvent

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
    private val json: Json,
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
        if (pickMode != null) {
            viewModelScope.launch {
                pipeline.navigation.filterIsInstance<ScanEffect.PickedInBrowse>().collect { picked ->
                    picked.itemId?.let(::pickFromScan)
                }
            }
        }
    }

    // --- loading ---

    private fun loadLevel() {
        lists.peek<ItemsPage>(ListKeys.children(route.parentId))?.let { level = it.value }
        levelLoading = true
        render()
        viewModelScope.launch {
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
                is ApiResult.Ok -> _state.update { it.copy(movedItem = r.value.toItem(json)) }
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

    /** A crumb pops to the level that shows it; the crumb of the open level is a no-op. `null` is the root. */
    fun crumb(id: String?) {
        if (id == route.parentId) return
        _events.tryEmit(BrowseEvent.PopToLevel(id))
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
        val (ref, resolution): Pair<JobRef, Resolution> =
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
            val row =
                tape.rows
                    .mapNotNull { rows ->
                        rows.firstOrNull { it.job == ref && it.id !in before && it.status !is RowStatus.Pending }
                    }
                    .first()
            _state.update { it.copy(busy = false) }
            when (val status = row.status) {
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
        viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null) }
            // 409 not_trashed: someone restored or purged it first; the refetch below is the whole answer (6.7).
            val err = (call() as? ApiResult.Err)?.error?.takeUnless { it is TaldroError.NotTrashed }
            loadTrash().join()
            _state.update { it.copy(busy = false, error = err ?: it.error) }
        }
    }

    fun restore(id: String) = trashWrite { items.restore(id) }

    fun purge(id: String) = trashWrite { trashRepo.purge(id) }

    fun emptyTrash() = trashWrite { trashRepo.purgeAll() }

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
```

Expected: `BUILD SUCCESSFUL`, `20 tests completed, 0 failed` (the view model needs no screen). Two failures that mean a sibling task, not this one:

- `a_stale_cached_level_renders_before_the_refetch_lands` showing 0 rows before the gate opens → `ItemRepository.children` (task 6) is not storing its page under `ListKeys.children(parentId)`; fix it there (Plan defects, item 5).
- either scan-to-pick case selecting nothing → task 7's pipeline is not running `pick()` for a `Browse` context with a pick mode, or nothing collects `TagScanner.tags`; fix it there.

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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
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
 * calls and nothing else. The pick fields of `ScanContext` come from the route through task 7's
 * `ScanContextProvider`, so the screen contributes nothing to it — see the note under this block.
 */
@Composable
fun BrowseScreen(
    vm: BrowseViewModel,
    navigator: Navigator,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    NavigateOnEvent(vm, navigator)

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
private fun NavigateOnEvent(vm: BrowseViewModel, navigator: Navigator) {
    LaunchedEffect(vm, navigator) {
        vm.events.collect { event ->
            when (event) {
                is BrowseEvent.OpenItem -> navigator.pushItem(event.id)
                is BrowseEvent.EnterLevel -> navigator.openBrowse(event.route)
                is BrowseEvent.PopToLevel -> navigator.popBrowseTo(event.parentId)
                BrowseEvent.PopBack -> navigator.back()
            }
        }
    }
}

@Composable
private fun TabsRow(state: BrowseUiState, vm: BrowseViewModel) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(12.dp)) {
        TextButton(
            onClick = { vm.setTab(BrowseTab.Items) },
            enabled = state.tab != BrowseTab.Items,
            modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_TAB_ITEMS),
        ) {
            Text("Items")
        }
        TextButton(
            onClick = { vm.setTab(BrowseTab.Trash) },
            enabled = state.tab != BrowseTab.Trash,
            modifier = Modifier.heightIn(min = SECONDARY_DP).testTag(Tags.BROWSE_TAB_TRASH),
        ) {
            Text("Trash")
        }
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
                onRetry = { vm.retry() },
            )
        }
        when {
            state.pickMode != null -> PickBar(state, vm)
            state.tab == BrowseTab.Trash -> EmptyTrashBar(state, vm)
            else -> SearchField(state, vm)
        }
    }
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

Expected: the arm
`ScanContext(ScanHost.Browse, null, dirty, it.pickMoveOf, it.pickAttachTag)`. If task 7 left `Browse` out of
`scanContextOf`, add exactly that arm here — without it every scan on Browse is `Inert` and both pick modes
are dead.

The screen deliberately does **not** write `LocalEditState.dirty`. `ScanContext.dirty` means "a text field on
the visible screen has unsaved input", and the search box has none: it applies as you type (debounced 250 ms),
a sheet opening over Browse loses nothing, and reporting it would make every scan `Queued` (section 4's routing
table) exactly when the user is filtering the list to find something to pick (Plan defects, item 8).

- [ ] **Step 9: The `BrowseRoute` destination and the graph factory**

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

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after `fun inventoriesViewModel()`:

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
            json = client.json,
        )
```

Then, from `app/`:

```bash
cd app
./gradlew --no-daemon ktlintFormat
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:assembleDebug
./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata
```

Expected: four `BUILD SUCCESSFUL` lines. The iOS compile is the standing check that nothing JVM-only leaked
into `commonMain` (Global Constraints). `ktlintFormat` cannot wrap an over-long line — `max-line-length` is not
auto-correctable — so if `ktlintCheck` reports `standard:max-line-length`, wrap that line by hand; the
`.editorconfig` limit is 120 for `.kt` and `.kts` alike, and no Gradle script is edited by this task.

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
./gradlew --no-daemon ktlintFormat
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL` three times, with every class tasks 1–8 left green still green.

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
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:testDebugUnitTest
./gradlew --no-daemon ktlintCheck detekt :shared:compileCommonMainKotlinMetadata :androidApp:verifyReleaseManifest
cd ..
set -a && . ./.env.e2e && set +a
app/e2e/run.sh --flows 11a
```

Expected, in order: `BrowseViewModelTest` `20 tests completed, 0 failed` — the debounce, the levels and crumbs,
open versus enter, the trash refresh, the descendant exclusion, `AttachTarget` with `Unknown(tag)`,
`not_trashed` and both scan-to-pick cases; the whole suite green; `BUILD SUCCESSFUL` with
`verifyReleaseManifest: AndroidManifest.xml is clean`; and, in `app/e2e/out/<RUN_ID>/`, `11a-restore` passing
against staging with both screenshots and `[e2e] run <RUN_ID>: OK`.

```bash
git push -u origin app-10-browse
RUN_ID_DONE="$(ls app/e2e/out | tail -1)"
gh pr create --title "feat(app): browse" --body-file - <<EOF
## What
Task 10 of docs/superpowers/plans/2026-09-11-taldro-app: \`BrowseViewModel\` (levels through
\`ItemRepository.children\` and the \`children:\` cache keys, crumbs from the level box's \`path\`, search
debounced 250 ms and capped at 50, the Items / Trash tabs with restore, purge and empty trash, and both
pickers with selection, **Top level**, the no-selection default and the descendant guard); \`BrowseScreen\`,
\`ItemRow\` and \`Breadcrumb\`; the \`browse.*\` testTags; the \`BrowseRoute\` destination and
\`AppGraph.browseViewModel\`; \`app/e2e/flows/11a-restore.yaml\`.

## Verified
- \`:shared:testDebugUnitTest --tests BrowseViewModelTest\` — 20 tests, 0 failures; whole suite green
- \`ktlintCheck\`, \`detekt\`, \`:shared:compileCommonMainKotlinMetadata\`, \`:androidApp:verifyReleaseManifest\` — BUILD SUCCESSFUL
- \`app/e2e/run.sh --flows 11a\` against staging, RUN_ID ${RUN_ID_DONE}: 11a-restore passed; screenshots attached from app/e2e/out/${RUN_ID_DONE}/

## Left out
\`ItemScreen\` (task 11), so a row body and a trash row open a route that only becomes useful there, and flows
\`10\` and \`11b\` wait for it. The \`AttachTarget\` picker is covered by \`BrowseViewModelTest\` only — spec 9.4
gives it no flow in v1. The physical NFC read path is untested: every scan here comes through the debug
injector.

🤖 Generated with [Claude Code](https://claude.com/claude-code)
EOF
gh pr checks --watch
```

Expected: the `app` job green on the PR. The task is done when it is.

## Plan defects found

1. **The README's Shared interfaces fix no composable signature.** `ThumbBar`, `ErrorBanner`,
   `ProgressHairline`, `HoldToConfirm`, `Typography.itemName` / `.body` and the `EditState` seam all belong to
   tasks 7 and 8, and the README gives view-model members but not one composable, so this file, `09-stow.md`
   and `11-item.md` each assume a shape independently — `HoldToConfirm` is already spelled two ways across
   them (task 8 ships both forms to paper over it). Those signatures belong in the README's Shared interfaces.
2. **Spec 4.7's "the breadcrumb is served from `ItemCache` when present" cannot be met as written.** Task 6
   caches `ItemDto`, and `path` exists only on `ItemDetail`, the separate schema `GET …/items/{id}` answers, so
   nothing in `ItemCache` ever carries a path. This task memoises the built crumb list in `ListCache` under
   `children:path:<itemId>` — inside the `children:` prefix so 6.4's invalidation and the 30 s `CHILDREN_TTL`
   both cover it, which also bounds how long a crumb chain can survive a move made elsewhere. The spec sentence
   should name the memo, or `ItemCache` should hold `ItemDetail` (a task 6 decision, not this one's).
3. **`ScanEffect.PickedInBrowse` says what it carries but not who plays the haptic.** The README's comment
   ("a qualifying Here selects the target") and spec section 4's routing table ("anything else `NEUTRAL`") leave
   both sides free to guard and to buzz; task 7's `ScanPipeline.pick` does both and leaves the state `Idle`, so
   this view model must do neither, or one refused scan gives two `NEUTRAL` pulses — visible under the "every
   haptic has a visible twin" rule. The README's `ScanEffect` line should say the pipeline owns the guard, the
   haptic and the `Idle` state.
4. **`AppGraph.images` is `ImageLoader?`, and screens take it as non-null.** Task 6 made the loader nullable
   (`commonTest` cannot build one) and has `TaldroApplication` install it as Coil's singleton; `TapeRowView`
   (task 7) already draws through the singleton with no parameter, and this task does the same, so its
   `BrowseScreen` and `ItemRow` take no loader. `08-resolve-sheet.md` and `11-item.md` still declare
   `images: ImageLoader` and pass `graph.images`, which does not compile against task 6; one convention should
   be fixed in the README.
5. **The stale-level case depends on `ItemRepository.children` storing its page.** 6.3's
   stale-while-revalidate only works if `children` writes `ListKeys.children(parentId)` on every Ok, which task
   6 does; if it ever stops, `a_stale_cached_level_renders_before_the_refetch_lands` fails here with an empty
   first frame and the fix belongs in task 6, not in this file.
6. **`Seeded` has no trashed-for-browse fixture though spec 9.5 seeds one.** `seedInventory` collapses 9.5's
   three trashed items into `trashed`, so `purge_and_empty_trash_refetch_the_listing` adds
   `e2e-item-trashed-browse` itself while flow `11a` uses the runner's `E2E_TRASHED_BROWSE_ID`. The README's
   fixture sentence should say the helper collapses them.
7. **`FakeTaldroServer.gate` is not the `CompletableDeferred<Unit>` the README's harness promises.** Task 6
   ships `Gate(arrived, release)`, which is what makes a gated request deterministic; the README's Test harness
   interface still shows the bare deferred.
8. **No convention for reporting `ScanContext.dirty`.** Section 4 says `TaldroApp` builds the context "from the
   current back-stack entry and the screens' edit state", but nothing says which fields count. Task 9's
   `StowPanel` reports through a callback, task 11's `ItemViewModel` writes `AppGraph.scanContext` directly, and
   this screen reports nothing at all because a search box holds no unsaved input. One rule per screen belongs
   in the README.
