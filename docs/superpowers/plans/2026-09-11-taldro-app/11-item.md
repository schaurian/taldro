# Task 11: Item

**Files:**
- Create: `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ItemViewModel.kt`, `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ItemScreen.kt`
- Create: `app/e2e/flows/04-create-item-properties.yaml`, `app/e2e/flows/07-open-known-tag.yaml`, `app/e2e/flows/10-move-item.yaml`, `app/e2e/flows/11b-trash-item.yaml`
- Modify: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt` (the 26 `item.*` constants and the 9 builders, appended to `all`), `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt` (the `ItemRoute` destination composes `ItemScreen`), `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt` (`fun itemViewModel(itemId: String)`), `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanInput.kt` (`StowIntoItem`), `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt` (the `StowIntoItem` arm)
- Modify only if step 11 fails: `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt`
- Test: `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ItemViewModelTest.kt` (new), `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt` (append `class ScanMachineItemTest`), `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/nav/NavigatorTest.kt` (new; the README's file structure puts it in `commonTest`, where it cannot compile — see "Plan defects found" 2)

**Interfaces:**
- Consumes (every name as the README's Shared interfaces and Test harness interface give it):
  - `ui/nav` (task 3): `ItemRoute(id)`, `BrowseRoute(parentId, pickMoveOf, pickAttachTag)`, `ScanRoute`, `PhotoRoute(itemId, capture)`; `class Navigator(nav: NavHostController)` with `itemOnTop: StateFlow<String?>`, `openItemFromScan(id)`, `pushItem(id)`, `openAncestor(id)`, `openBrowse(route)`, `openPhoto(itemId, capture)`, `popToScan()`, `back(): Boolean`, `var onSameItem: (String) -> Unit`; `val LocalNavigator`; `@Composable fun MainNavHost(graph)`.
  - `repo` (task 6): `ItemRepository.get(id): ApiResult<ItemDetail>` (the body carries `path`), `children(parentId: String?, limit: Int = 1000): ApiResult<ItemsPage>`, `patch(id, body: UpdateItem, nulls: Set<NullableField> = emptySet()): ApiResult<ItemDto>` (refuses a body carrying `tags` or `properties`), `setQuantity(id, quantity): ApiResult<ItemDto>`, `removeTag(id, tag): ApiResult<ItemDto>`, `setProperty(id, key, value): ApiResult<ItemDto>`, `removeProperty(id, key): ApiResult<ItemDto>`, `setProperties(id) { map -> map }: ApiResult<ItemDto>`, `trash(id): ApiResult<Unit>`, `restore(id): ApiResult<ItemDto>`.
  - `cache` (tasks 4, 6): `ItemCache.get(id): ItemDto?`; `ListCache.peek<T>(key): Cached<T>?`; `ListKeys.children(parentId)`.
  - `auth` (tasks 3, 4): `ActiveInventory.current: StateFlow<InventorySummary?>`; `fun InventorySummary.role(): Role`, `Role.canEdit`.
  - `net` (task 2): `ApiResult.Ok/Err`, `TaldroError` (`NotFound.resource`, `Validation.fields`, `FieldError(field, message)`, `code`), `ErrorParser.RESOURCE_INVENTORY`.
  - `scan` (tasks 5–8): `ScannedTag(value, source, at)`, `ScanSource`; `ScanState.Idle / Resolving / Provisional / Resolved / Failed / Stowing / Linking / Queued`, `BoxRef(id, name, path)`, `ScanContext(host, itemOnTop, dirty, pickMoveOf, pickAttachTag)`, `ScanHost`; `ScanInput.AddTagByScan(itemId)`, `.Cancel`, `.FieldSettled`, `.Scanned`, `.Confirmed`, `.Performed`, `.ContextChanged`, `.StowInto`, `.Back`; `ScanEffect.Flash(itemId)`, `.Resolve`, `.Perform(ref, resolution, row)`, `.BeginTapeSession(forState)`, `.CancelAutoDismiss`, `.StartSkeletonTimer(seq)`, `.Haptic(feedback)`; `Transition(state, effects)`; `ScanMachine(clock).reduce(state, input)`; `ScanPipeline.state`, `.navigation: SharedFlow<ScanEffect>`, `.submit(tag)`, `.input(input)`; `Resolution.Here / TrashedHere / Unknown / Failed`; `IndexEntry`.
  - `tape` / `job` (tasks 7, 8): `Tape.rows: StateFlow<List<TapeRow>>`, `TapeRow.job / .status`, `RowId`, `SessionId.PENDING`, `RowStatus.Pending / Done`, `RowOutcome`, `JobRef.Link(itemId)`, `JobRef.Stow(box)`, `LinkTagController` (through `ControllerFactory.from`).
  - `platform` (tasks 3, 5): `AppClock`, `Haptics.play(Feedback, intensity)`, `Feedback.ERROR`.
  - `images` (task 6): `ImageLoader` from `AppGraph.images`; `fun ItemDto.imageRef(): ImageRef?`, `fun ItemDto.thumbRef(): ImageRef?`.
  - `ui` (tasks 1, 7, 8, 10), with the composable signatures those tasks own (the README's Shared interfaces do not fix them — see "Plan defects found" 4): `@Composable fun ThumbBar(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit)`; `@Composable fun ErrorBanner(error: TaldroError, tag: String, codeTag: String, onRetry: (() -> Unit)?, modifier: Modifier = Modifier)`; `@Composable fun ProgressHairline(visible: Boolean, modifier: Modifier = Modifier)`; `@Composable fun HoldToConfirm(onConfirmed: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit)`; `@Composable fun Breadcrumb(root: String?, rootTag: String?, crumbs: List<PathEntry>, tagFor: (String) -> String, onRoot: () -> Unit, onCrumb: (String) -> Unit, modifier: Modifier = Modifier)`; `TaldroTheme`, `MaterialTheme.extended` (`trashed`, `trashedContainer`, `onTrashedContainer`, `unknown`, `unknownContainer`, `onUnknownContainer`), `Typography.itemName`, `.body`, `.tagMono`; `object Tags` with `val all`.
  - `di` (tasks 1–7): `AppGraph.items`, `.itemCache`, `.listCache`, `.activeInventory`, `.pipeline`, `.tape`, `.haptics`, `.images`, `.scanContext: MutableStateFlow<ScanContext>`, `.navigatorFactory`, `.debug`.
  - Generated models (task 2): `ItemDto` (`id`, `name`, `description`, `quantity`, `parentId`, `tags`, `properties`, `image`, `childCount`, `deletedAt`, `updatedAt`), `ItemDetail` (`ItemDto`'s fields flattened plus `path`, what `ItemRepository.get` answers), `UpdateItem` (every field nullable, default `null`), `ItemsPage` (`items`, `nextCursor`), `PathEntry` (`id`, `name`), `InventorySummary`, in package `com.taldro.app.api.generated.models`. Step 1 confirms these names against the committed client.
  - Test harness (tasks 2–7): `TestGraph` (`dispatcher`, `scope`, `graph`, `server`, `clock`, `scanner`, `haptics`, `pipeline`, `tape`, `index`, `items`, `cache`, `lists`, `active`, `signedIn`, `scanContext`, `close`), `FakeTaldroServer` (`addUser`, `addMember`, `addItem`, `item`, `requests`, `clearRequests`, `fail`), `FakeTaldroServer.seedInventory(owner, name): Seeded` (`inventory`, `boxA`, `boxB`, `itemInB`, `itemA`, `itemC`, `itemD`, `trashed`), `FakeClock`, `FakeHaptics`.
  - Runner and flows (tasks 1, 3, 4, 8, 10): `app/e2e/run.sh [--flows LIST] [--skip-build]` (pass 2 runs automatically when `--flows` names `07`), `app/e2e/flows/subflows/sign-in.yaml`, the exports `E2E_TAG_NEW`, `E2E_TAG_ITEM_C`, `E2E_ITEM_C_ID`, `E2E_TAG_ITEM_D`, `E2E_BOX_A_ID`, `RUN_ID`; the sheet nodes `resolve.sheet`, `resolve.variant`, `resolve.createName`, `resolve.create`, `resolve.open`, `resolve.name` (task 8); the browse nodes `browse.row.<itemId>`, `browse.pickHere`, `browse.tabTrash`, `browse.restore.<itemId>` (task 10); `scan.root`, `scan.state`, `scan.browse`, `scan.tapeStrip` (tasks 1, 7).
- Produces:
  - `package com.taldro.app.vm`: `enum class ItemField { Name, Description, Quantity }`; `data class PropertyDraft(val index: Int, val originalKey: String?, val key: String, val value: String)`; `data class ItemUiState(id, item: ItemDto?, crumbs: List<PathEntry>, children: List<ItemDto>, childrenCapped, loading, resolving, busy, editing: ItemField?, draft: String, property: PropertyDraft?, linking, queued, flashing, gone, canEdit, inventoryName: String?, error: TaldroError?, fieldErrors: Map<String, String>) { val trashed; val dirty; val editable; val properties: List<Pair<String, String>>; val tags: List<String> }`; `class ItemViewModel(itemId, items, cache, lists, active, pipeline, tape, haptics, scanContext) : ViewModel` with `state: StateFlow<ItemUiState>`, `refresh()`, `retry()`, `startEdit(field)`, `setDraft(text)`, `stepQuantity(delta)`, `save()`, `cancel()`, `addProperty()`, `editProperty(index)`, `setPropertyKey(key)`, `setPropertyValue(value)`, `removeProperty(key)`, `removeTag(tag)`, `addTagByScan()`, `cancelLinking()`, `stowInto()`, `trash()`, `restore()`, `flash()`, `clearError()`, and `companion object { FLASH_MS = 600L; LEVEL_LIMIT = 1000 }`.
  - `package com.taldro.app.ui.screens`: `@Composable fun ItemScreen(vm: ItemViewModel, navigator: Navigator, images: ImageLoader?, modifier: Modifier = Modifier)`.
  - `package com.taldro.app.scan`: `ScanInput.StowIntoItem(val box: BoxRef)` and the reducer row `Idle | Resolved.* | Failed × StowIntoItem(box) → Stowing(box, SessionId.PENDING, null) + [CancelAutoDismiss, BeginTapeSession]`.
  - `package com.taldro.app.di`: `AppGraph.itemViewModel(itemId: String): ItemViewModel`.
  - `Tags`: `ITEM_ROOT`, `ITEM_IMAGE`, `ITEM_ADD_PHOTO`, `ITEM_NAME`, `ITEM_NAME_FIELD`, `ITEM_DESCRIPTION`, `ITEM_DESCRIPTION_FIELD`, `ITEM_QUANTITY`, `ITEM_QTY_MINUS`, `ITEM_QTY_PLUS`, `ITEM_SAVE`, `ITEM_CANCEL`, `ITEM_PROP_ADD`, `ITEM_TAG_ADD_BY_SCAN`, `ITEM_LINKING_BANNER`, `ITEM_LINKING_CANCEL`, `ITEM_MOVE`, `ITEM_STOW_INTO`, `ITEM_TRASH`, `ITEM_TRASHED_BANNER`, `ITEM_RESTORE`, `ITEM_ERROR`, `ITEM_ERROR_CODE`, `ITEM_GONE`, `ITEM_GONE_BACK`, `ITEM_FLASH`; builders `itemCrumb(itemId)`, `itemChild(itemId)`, `itemProp(n)`, `itemPropKey(n)`, `itemPropValue(n)`, `itemPropRemove(n)`, `itemTag(n)`, `itemTagRemove(n)`, `itemFieldError(field)`.
  - `app/e2e/flows/04-create-item-properties.yaml`, `07-open-known-tag.yaml`, `10-move-item.yaml`, `11b-trash-item.yaml`.

- [ ] **Step 1: Worktree, SDK location, and the names this task compiles against**

Tasks 8 and 10 must be on `main` (the sheet, the one-shot controllers, `HoldToConfirm`, `Breadcrumb` and the `MoveTarget` picker are all consumed here).

```bash
cd ~/Sync/code/taldro
git fetch origin
git worktree add .claude/worktrees/app-11-item -b app-11-item origin/main
cd .claude/worktrees/app-11-item
printf 'sdk.dir=%s/Android/Sdk\n' "$HOME" > app/local.properties
ls app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/
ls app/e2e/flows/ app/e2e/flows/subflows/
```

Expected: `app/local.properties` written (it is gitignored, so every worktree needs its own — without it every `./gradlew` below dies with *SDK location not found*); `ScanScreen.kt SignInScreen.kt InventoriesScreen.kt ResolveSheet.kt StowPanel.kt BrowseScreen.kt` and no `ItemScreen.kt`; `01-login.yaml 02-register-invite.yaml 03-create-inventory.yaml 06-link-unknown-tag.yaml 08-rapid-add.yaml 11a-restore.yaml` plus `subflows/sign-in.yaml`.

If `api/openapi.json` changed on `main` since the last app task: `mise run app:client`, then commit `chore(app): regenerate client from api/openapi.json` before anything else.

Confirm the four generated model names this task writes (the committed client is the authority, Global Constraints):

```bash
GEN=app/shared/src/commonMain/kotlin/com/taldro/app/api/generated
NAMES='ItemDto|ItemDetail|ItemsPage|CreateItem|UpdateItem|PathEntry'
grep -rhoE "(data )?class ($NAMES)\b" "$GEN" | sort -u
grep -rn '^package ' "$GEN" | head -2
REPO=app/shared/src/commonMain/kotlin/com/taldro/app/repo/ItemRepository.kt
grep -nE 'suspend fun (get|children|patch|setQuantity|removeTag|setProperty)\(' "$REPO"
grep -nE 'suspend fun (removeProperty|setProperties|trash|restore)\(' "$REPO"
```

Expected: the package line of the models directory, and `ItemRepository`'s ten signatures. Every Kotlin block below is written with `ItemDto`, `UpdateItem`, `ItemsPage` and `PathEntry`, imported from `com.taldro.app.api.generated.models` — the set the README's Shared interfaces pin, and the set task 6 used. `ItemRepository.get` is the one call that answers something else: `ItemDetail`, `ItemDto`'s fields flattened plus a non-null `path`, which `fetch()` splits into `crumbs` (`.orEmpty()` is then redundant but legal) and `state.item`. `UpdateItem` is the PATCH body and `CreateItem` the POST body; there is no `ItemWrite`. Models are in `com.taldro.app.api.generated.models`, apis in `…generated.apis` (README Global Constraints, task 2). If the committed client emits a name that still differs, that spelling wins — apply it to every block of this task and to nothing else, since the property names are identical either way.

- [ ] **Step 2: Failing test — `ItemViewModelTest`**

Create `app/shared/src/commonTest/kotlin/com/taldro/app/vm/ItemViewModelTest.kt`. Every case runs the real graph over `FakeTaldroServer`: the repositories, the cache, the index, the pipeline and the controllers of tasks 6–8 all take part, so the read-modify-write rule and the `Linking` round trip are asserted against recorded requests, not against mocks. `Dispatchers.setMain` points `viewModelScope` at the test scheduler.

```kotlin
package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ItemViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** The e2e shelf of spec 9.5 in memory, signed in as its owner, with the index built. */
    private class Shelf(val g: TestGraph, val s: Seeded) {
        val inv: String get() = s.inventory.id

        fun item(id: String): ItemViewModel =
            ItemViewModel(
                itemId = id, items = g.items, cache = g.cache, lists = g.lists, active = g.active,
                pipeline = g.pipeline, tape = g.tape, haptics = g.haptics, scanContext = g.graph.scanContext,
            )

        /** Recorded requests as (method, path after `/inventories/{inv}`), in order. */
        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

        fun onItem(id: String) = g.scanContext(ScanContext(ScanHost.Item, id, false, null, null))

        fun scan(tag: String) = g.pipeline.submit(ScannedTag(tag, ScanSource.NFC, g.clock.now()))
    }

    private suspend fun TestScope.shelf(): Shelf {
        val g = TestGraph(scheduler = testScheduler)
        val owner = g.server.addUser("owner@taldro.test")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        advanceUntilIdle()
        return Shelf(g, seeded)
    }

    private fun List<FakeTaldroServer.Recorded>.patches() = filter { it.method == "PATCH" }

    @Test
    fun a_save_sends_one_patch_carrying_only_the_changed_field() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.g.server.clearRequests()

        vm.startEdit(ItemField.Name)
        vm.setDraft("renamed C")
        vm.save()
        advanceUntilIdle()

        val patch = sh.g.server.requests.patches().single()
        assertEquals(setOf("name"), patch.body!!.jsonObject.keys)
        assertEquals("renamed C", patch.body.jsonObject["name"]!!.jsonPrimitiveContent())
        assertEquals("renamed C", sh.g.server.item(sh.inv, sh.s.itemC.id)!!.name)
        assertNull(vm.state.value.editing)
        assertFalse(vm.state.value.busy)
    }

    @Test
    fun a_quantity_save_sends_only_quantity() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemA.id)
        advanceUntilIdle()
        sh.g.server.clearRequests()

        vm.startEdit(ItemField.Quantity)
        vm.stepQuantity(+1)
        vm.stepQuantity(+1)
        vm.save()
        advanceUntilIdle()

        val patch = sh.g.server.requests.patches().single()
        assertEquals(setOf("quantity"), patch.body!!.jsonObject.keys)
        assertEquals(3, sh.g.server.item(sh.inv, sh.s.itemA.id)!!.quantity)
    }

    @Test
    fun the_refresh_on_return_refetches_the_path_after_a_move() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemD.id)
        advanceUntilIdle()
        assertEquals(emptyList(), vm.state.value.crumbs.map { it.id })

        // The MoveTarget picker moved it while this entry was not on top; nothing was handed back (4.5).
        sh.g.items.move(sh.s.itemD.id, sh.s.boxA.id)
        advanceUntilIdle()
        sh.g.server.clearRequests()

        vm.refresh()
        advanceUntilIdle()

        assertEquals(listOf(sh.s.boxA.id), vm.state.value.crumbs.map { it.id })
        assertTrue(sh.calls().contains("GET" to "/items/${sh.s.itemD.id}"))
    }

    @Test
    fun the_children_page_refetches_after_a_move_into_this_box() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.boxA.id)
        advanceUntilIdle()
        val before = vm.state.value.children.map { it.id }.toSet()
        assertTrue(before.contains(sh.s.itemC.id))
        assertFalse(before.contains(sh.s.itemD.id))

        sh.g.items.move(sh.s.itemD.id, sh.s.boxA.id)
        advanceUntilIdle()
        vm.refresh()
        advanceUntilIdle()

        assertTrue(vm.state.value.children.map { it.id }.contains(sh.s.itemD.id))
        assertFalse(vm.state.value.childrenCapped)
    }

    @Test
    fun removing_a_tag_reads_the_item_immediately_before_the_patch() = runTest {
        val sh = shelf()
        val tagged = sh.g.server.addItem(sh.inv, "e2e two tags", tags = listOf("t-one", "t-two"))
        val vm = sh.item(tagged.id)
        advanceUntilIdle()
        sh.g.server.clearRequests()

        vm.removeTag("t-one")
        advanceUntilIdle()

        // The write is the GET-before-PATCH pair of 5.8; the two GETs behind it are `finishWrite`'s refresh
        // of the item and of its children on Ok (4.5), and asserting the tail keeps them from hiding a write.
        val calls = sh.calls()
        assertEquals(listOf("GET" to "/items/${tagged.id}", "PATCH" to "/items/${tagged.id}"), calls.take(2))
        assertEquals(listOf("GET", "GET"), calls.drop(2).map { it.first })
        val sent = sh.g.server.requests.patches().single().body!!.jsonObject["tags"]!!.jsonArray
        assertEquals(listOf("t-two"), sent.map { it.jsonPrimitiveContent() })
        assertEquals(listOf("t-two"), sh.g.server.item(sh.inv, tagged.id)!!.tags)
    }

    @Test
    fun saving_a_property_sends_the_freshly_fetched_map_plus_the_new_key() = runTest {
        val sh = shelf()
        val target = sh.g.server.addItem(sh.inv, "e2e props", properties = mapOf("size" to "L"))
        val vm = sh.item(target.id)
        advanceUntilIdle()

        // Someone else adds a property after this screen loaded: the PATCH must carry it (5.8).
        sh.g.items.setProperty(target.id, "color", "red")
        advanceUntilIdle()
        sh.g.server.clearRequests()

        vm.addProperty()
        vm.setPropertyKey("owner")
        vm.setPropertyValue("me")
        vm.save()
        advanceUntilIdle()

        val calls = sh.calls()
        assertEquals(listOf("GET" to "/items/${target.id}", "PATCH" to "/items/${target.id}"), calls.take(2))
        assertEquals(listOf("GET", "GET"), calls.drop(2).map { it.first }) // the refresh on Ok
        val sent = sh.g.server.requests.patches().single().body!!.jsonObject["properties"]!!.jsonObject
        assertEquals(setOf("size", "color", "owner"), sent.keys)
        assertNull(vm.state.value.property)
    }

    @Test
    fun removing_a_property_goes_through_remove_property() = runTest {
        val sh = shelf()
        val target = sh.g.server.addItem(sh.inv, "e2e props", properties = mapOf("size" to "L", "color" to "red"))
        val vm = sh.item(target.id)
        advanceUntilIdle()
        sh.g.server.clearRequests()

        vm.removeProperty("size")
        advanceUntilIdle()

        val calls = sh.calls()
        assertEquals(listOf("GET" to "/items/${target.id}", "PATCH" to "/items/${target.id}"), calls.take(2))
        assertEquals(listOf("GET", "GET"), calls.drop(2).map { it.first }) // the refresh on Ok
        assertEquals(setOf("color"), sh.g.server.item(sh.inv, target.id)!!.properties.keys)
    }

    @Test
    fun validation_failed_lands_on_the_field_and_keeps_the_editor_open() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.g.server.fail(
            method = "PATCH", pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
            status = 422, code = "validation_failed",
            details = buildJsonArray {
                add(
                    buildJsonObject {
                        put("field", "name")
                        put("message", "must be 1 to 200 characters")
                    },
                )
            },
        )

        vm.startEdit(ItemField.Name)
        vm.setDraft("")
        vm.save()
        advanceUntilIdle()

        assertEquals("must be 1 to 200 characters", vm.state.value.fieldErrors["name"])
        assertEquals(ItemField.Name, vm.state.value.editing)
        assertNull(vm.state.value.error)
    }

    @Test
    fun a_404_on_the_item_renders_the_gone_state() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.g.server.fail(
            method = "GET", pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
            status = 404, code = "not_found",
            details = buildJsonObject { put("resource", "item") },
        )

        vm.refresh()
        advanceUntilIdle()

        assertTrue(vm.state.value.gone)
        assertNull(vm.state.value.error)
    }

    @Test
    fun add_tag_by_scan_links_the_next_scan_and_refreshes_the_item() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.onItem(sh.s.itemC.id)
        advanceUntilIdle()

        vm.addTagByScan()
        advanceUntilIdle()
        assertTrue(vm.state.value.linking)
        assertIs<ScanState.Linking>(sh.g.pipeline.state.value)

        sh.scan("e2e-fresh-tag")
        advanceUntilIdle()

        assertTrue(vm.state.value.item!!.tags.contains("e2e-fresh-tag"))
        assertFalse(vm.state.value.linking)
        assertEquals(ScanState.Idle, sh.g.pipeline.state.value)
    }

    @Test
    fun a_scan_while_a_field_is_dirty_is_queued_until_cancel() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.onItem(sh.s.itemC.id)
        advanceUntilIdle()

        vm.startEdit(ItemField.Name)
        vm.setDraft("half typed")
        advanceUntilIdle()
        assertTrue(sh.g.graph.scanContext.value.dirty)

        sh.scan(sh.s.itemD.tags.first())
        advanceUntilIdle()
        assertIs<ScanState.Queued>(sh.g.pipeline.state.value)

        vm.cancel()
        // Not `advanceUntilIdle()`: the released scan resolves and opens the sheet, and task 7's
        // AUTO_DISMISS_MS = 8000 timer would then fire and put the machine back on `Idle`.
        advanceTimeBy(1_000)
        runCurrent()

        assertFalse(sh.g.graph.scanContext.value.dirty)
        assertIs<ScanState.Resolved>(sh.g.pipeline.state.value)
        assertNull(vm.state.value.editing)
    }

    @Test
    fun back_in_linking_cancels_the_link_before_the_screen_pops() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.onItem(sh.s.itemC.id)
        advanceUntilIdle()

        vm.addTagByScan()
        advanceUntilIdle()
        assertTrue(vm.state.value.linking)

        // 4.5: Back in `Linking` cancels the link first; `ItemScreen`'s BackHandler calls this, then pops.
        vm.cancelLinking()
        advanceUntilIdle()

        assertFalse(vm.state.value.linking)
        assertEquals(ScanState.Idle, sh.g.pipeline.state.value)
    }

    @Test
    fun a_scan_of_the_open_item_flashes_the_header_and_opens_no_sheet() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.onItem(sh.s.itemC.id)
        advanceUntilIdle()

        sh.scan(sh.s.itemC.tags.first())
        advanceTimeBy(300)
        runCurrent()

        assertTrue(vm.state.value.flashing)
        assertEquals(ScanState.Idle, sh.g.pipeline.state.value)

        advanceUntilIdle()
        assertFalse(vm.state.value.flashing)
    }

    @Test
    fun trash_re_renders_as_the_trashed_variant_and_restore_brings_it_back() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()
        sh.g.server.clearRequests()

        vm.trash()
        advanceUntilIdle()

        assertEquals(listOf("DELETE", "GET"), sh.calls().map { it.first })
        assertTrue(vm.state.value.trashed)
        assertFalse(vm.state.value.editable)

        vm.restore()
        advanceUntilIdle()

        assertFalse(vm.state.value.trashed)
        assertTrue(vm.state.value.editable)
    }

    @Test
    fun put_things_in_this_enters_stowing_with_this_item_as_the_box() = runTest {
        val sh = shelf()
        val vm = sh.item(sh.s.boxA.id)
        advanceUntilIdle()

        vm.stowInto()
        advanceUntilIdle()

        val state = sh.g.pipeline.state.value
        assertIs<ScanState.Stowing>(state)
        assertEquals(sh.s.boxA.id, state.box.id)
        assertEquals(sh.s.boxA.name, state.box.name)
    }

    @Test
    fun a_viewer_gets_no_editing_controls() = runTest {
        val sh = shelf()
        val viewer = sh.g.server.addUser("viewer@taldro.test")
        sh.g.server.addMember(sh.inv, viewer, "viewer")
        sh.g.signedIn(viewer, sh.inv)
        advanceUntilIdle()

        val vm = sh.item(sh.s.itemC.id)
        advanceUntilIdle()

        assertFalse(vm.state.value.canEdit)
        assertFalse(vm.state.value.editable)
        assertEquals("Home", vm.state.value.inventoryName)
    }
}

/** `JsonPrimitive.content` without importing the class into every assertion. */
private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveContent(): String =
    (this as kotlinx.serialization.json.JsonPrimitive).content
```

- [ ] **Step 3: Run to verify failure**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.ItemViewModelTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with `e: … ItemViewModelTest.kt:… Unresolved reference 'ItemViewModel'` and `Unresolved reference 'ItemField'`. No other unresolved reference: every other name in the file comes from tasks 2–8.

- [ ] **Step 4: Item testTags**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt`, inside `object Tags`, add after the last constant block (before `val all`):

```kotlin
    // Item (task 11; spec 4.5). Crumbs and children are keyed by server id, properties and tags by position.
    const val ITEM_ROOT = "item.root"
    const val ITEM_IMAGE = "item.image"
    const val ITEM_ADD_PHOTO = "item.addPhoto"
    const val ITEM_NAME = "item.name"
    const val ITEM_NAME_FIELD = "item.nameField"
    const val ITEM_DESCRIPTION = "item.description"
    const val ITEM_DESCRIPTION_FIELD = "item.descriptionField"
    const val ITEM_QUANTITY = "item.quantity"
    const val ITEM_QTY_MINUS = "item.qtyMinus"
    const val ITEM_QTY_PLUS = "item.qtyPlus"
    const val ITEM_SAVE = "item.save"
    const val ITEM_CANCEL = "item.cancel"
    const val ITEM_PROP_ADD = "item.propAdd"
    const val ITEM_TAG_ADD_BY_SCAN = "item.tagAddByScan"
    const val ITEM_LINKING_BANNER = "item.linkingBanner"
    const val ITEM_LINKING_CANCEL = "item.linkingCancel"
    const val ITEM_MOVE = "item.move"
    const val ITEM_STOW_INTO = "item.stowInto"
    const val ITEM_TRASH = "item.trash"
    const val ITEM_TRASHED_BANNER = "item.trashedBanner"
    const val ITEM_RESTORE = "item.restore"
    const val ITEM_ERROR = "item.error"
    const val ITEM_ERROR_CODE = "item.errorCode"
    const val ITEM_GONE = "item.gone"
    const val ITEM_GONE_BACK = "item.goneBack"
    const val ITEM_FLASH = "item.flash"

    fun itemCrumb(itemId: String): String = "item.crumb.$itemId"

    fun itemChild(itemId: String): String = "item.child.$itemId"

    fun itemProp(n: Int): String = "item.prop.$n"

    fun itemPropKey(n: Int): String = "item.propKey.$n"

    fun itemPropValue(n: Int): String = "item.propValue.$n"

    fun itemPropRemove(n: Int): String = "item.propRemove.$n"

    fun itemTag(n: Int): String = "item.tag.$n"

    fun itemTagRemove(n: Int): String = "item.tagRemove.$n"

    fun itemFieldError(field: String): String = "item.fieldError.$field"
```

and append these twenty-six elements to the `listOf(...)` of `val all`, after the last element it already has:

```kotlin
        ITEM_ROOT, ITEM_IMAGE, ITEM_ADD_PHOTO, ITEM_NAME, ITEM_NAME_FIELD, ITEM_DESCRIPTION,
        ITEM_DESCRIPTION_FIELD, ITEM_QUANTITY, ITEM_QTY_MINUS, ITEM_QTY_PLUS, ITEM_SAVE, ITEM_CANCEL,
        ITEM_PROP_ADD, ITEM_TAG_ADD_BY_SCAN, ITEM_LINKING_BANNER, ITEM_LINKING_CANCEL, ITEM_MOVE,
        ITEM_STOW_INTO, ITEM_TRASH, ITEM_TRASHED_BANNER, ITEM_RESTORE, ITEM_ERROR, ITEM_ERROR_CODE,
        ITEM_GONE, ITEM_GONE_BACK, ITEM_FLASH,
```

Run from `app/`: `./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.ui.TagsTest'`

Expected: `BUILD SUCCESSFUL` — task 1's convention test accepts all twenty-six (`item.addPhoto`, `item.nameField`, `item.qtyMinus`, `item.errorCode`, `item.goneBack` are lower camel after the dot, ASCII, no duplicates). `item.goneBack` is the Back button of the `item.gone` body: Global Constraints give every interactive element a tag and task 14's `TestTagAuditTest` walks that route (see "Plan defects found" 11).

- [ ] **Step 5: Failing test — the Item rows of 5.9**

Append to `app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt` (task 7's file). Add no
import: task 7's import block already carries every name this class uses (`ItemDto`, `FakeClock`,
`FakeTaldroServer`, `IndexEntry`, `TaldroError`, `Feedback`, `JobRef`, `SessionId`, `assertIs`), and `BoxRef`,
`Resolution`, `ScanContext`, `ScanEffect`, `ScanInput`, `ScanState`, `ScannedTag` and `ScanSource` are in the
file's own package. If the file that landed on `main` differs, add only what the compiler names.

The class carries its own fixtures. `ScanMachineTest`'s `drill`, `home`, `here()`, `scanned()` and
`confirmed()` are **private members of a sibling class**, which Kotlin does not share across classes even in
one file, so this class builds the two items it needs from its own `FakeTaldroServer` and writes its own
helpers. Two shapes are task 7's and not negotiable here: `ScanInput.Confirmed` carries the `ScanContext` the
confirmation landed in (a pure reducer cannot be handed one beside the input, so `reduce` takes exactly
`(state, input)`), and `Linking × Scanned` on a clean context goes straight to `Idle` with one
`BeginRow(tag, JobRef.Link(itemId))` — the pipeline resolves and performs the link, the machine does not.

```kotlin
/**
 * The rows of 5.9 that only fire while `Item` is on top: `Linking`, the silent provisional, the same-item
 * flash, the suppressed skeleton, and `Put things in this` from `Item` (task 11).
 */
class ScanMachineItemTest {
    private val clock = FakeClock()
    private val machine = ScanMachine(clock)
    private val server = FakeTaldroServer(clock = FakeClock())
    private val owner = server.addUser("owner@example.com")
    private val home = server.addInventory("Home", owner)
    private val itemC = server.addItem(home.id, "e2e item C", tags = listOf("e2e-item-c"))
    private val itemD = server.addItem(home.id, "e2e item D", tags = listOf("e2e-item-d"))

    private val tag = ScannedTag("e2e-item-c", ScanSource.NFC, clock.now())
    private val onItem = ScanContext(ScanHost.Item, itemC.id, false, null, null)

    private fun entry(item: ItemDto) =
        IndexEntry(item.id, item.name, item.parentId, null, item.childCount, item.tags, item.updatedAt)

    private fun scanned(context: ScanContext, guess: IndexEntry?) =
        ScanInput.Scanned(seq = 1L, tag = tag, context = context, row = null, guess = guess)

    /** Task 7's `Confirmed` carries the context the confirmation lands in; every row here lands over `Item`. */
    private fun confirmed(resolution: Resolution, corrected: Boolean = false, context: ScanContext = onItem) =
        ScanInput.Confirmed(seq = 1L, resolution = resolution, corrected = corrected, context = context)

    private fun here(item: ItemDto) = Resolution.Here(tag.value, item, home, emptyList())

    @Test
    fun add_tag_by_scan_enters_linking_and_opens_a_tape_session() {
        val t = machine.reduce(ScanState.Idle, ScanInput.AddTagByScan(itemC.id))

        assertEquals(ScanState.Linking(itemC.id, null), t.state)
        assertTrue(t.effects.any { it is ScanEffect.BeginTapeSession })
    }

    @Test
    fun a_scan_in_linking_hands_the_tag_to_the_link_row_and_ends_idle() {
        val t = machine.reduce(ScanState.Linking(itemC.id, null), scanned(onItem, null))

        assertEquals(ScanState.Idle, t.state)
        val begin = t.effects.filterIsInstance<ScanEffect.BeginRow>().single()
        assertEquals(JobRef.Link(itemC.id), begin.ref)
        assertEquals(tag, begin.tag)
    }

    @Test
    fun linking_ends_on_cancel_on_back_and_when_the_item_leaves_the_top() {
        val start = ScanState.Linking(itemC.id, null)

        assertEquals(ScanState.Idle, machine.reduce(start, ScanInput.Cancel).state)
        assertEquals(ScanState.Idle, machine.reduce(start, ScanInput.Back).state)
        val left = ScanContext(ScanHost.Item, itemD.id, false, null, null)
        assertEquals(ScanState.Idle, machine.reduce(start, ScanInput.ContextChanged(left)).state)
    }

    @Test
    fun a_scan_of_the_item_on_top_is_a_silent_provisional_that_flashes() {
        val t = machine.reduce(ScanState.Idle, scanned(onItem, entry(itemC)))

        val state = t.state
        assertIs<ScanState.Provisional>(state)
        assertTrue(state.silent)
        assertTrue(t.effects.any { it is ScanEffect.Flash && it.itemId == itemC.id })
        assertTrue(t.effects.any { it is ScanEffect.Haptic && it.feedback == Feedback.RESOLVED })
    }

    @Test
    fun a_silent_provisional_confirmed_unchanged_shows_nothing() {
        val provisional = ScanState.Provisional(1L, tag, entry(itemC), silent = true)

        val t = machine.reduce(provisional, confirmed(here(itemC)))

        assertEquals(ScanState.Idle, t.state)
    }

    @Test
    fun a_silent_provisional_that_the_server_corrects_opens_the_sheet() {
        val provisional = ScanState.Provisional(1L, tag, entry(itemC), silent = true)

        val t = machine.reduce(provisional, confirmed(here(itemD), corrected = true))

        assertIs<ScanState.Resolved>(t.state)
        assertTrue(t.effects.any { it is ScanEffect.Haptic && it.feedback == Feedback.CORRECTED })
    }

    @Test
    fun a_silent_provisional_whose_lookup_fails_stays_silent() {
        val provisional = ScanState.Provisional(1L, tag, entry(itemC), silent = true)
        val failed = Resolution.Failed(tag.value, TaldroError.Network(RuntimeException("offline")), entry(itemC))

        val t = machine.reduce(provisional, confirmed(failed))

        assertEquals(ScanState.Idle, t.state)
    }

    @Test
    fun a_confirmed_here_for_the_item_on_top_flashes_and_opens_no_sheet() {
        val t = machine.reduce(ScanState.Resolving(1L, tag), confirmed(here(itemC)))

        assertEquals(ScanState.Idle, t.state)
        assertTrue(t.effects.any { it is ScanEffect.Flash && it.itemId == itemC.id })
    }

    @Test
    fun an_index_miss_over_item_starts_no_skeleton_timer() {
        val t = machine.reduce(ScanState.Idle, scanned(onItem, null))

        assertIs<ScanState.Resolving>(t.state)
        assertTrue(t.effects.none { it is ScanEffect.StartSkeletonTimer })
    }

    @Test
    fun put_things_in_this_from_item_enters_stowing_with_that_box() {
        val box = BoxRef(itemC.id, itemC.name, listOf("e2e box A"))

        val t = machine.reduce(ScanState.Idle, ScanInput.StowIntoItem(box))

        val state = t.state
        assertIs<ScanState.Stowing>(state)
        assertEquals(box, state.box)
        assertEquals(SessionId.PENDING, state.session)
        assertTrue(t.effects.any { it is ScanEffect.BeginTapeSession })
        assertTrue(t.effects.any { it is ScanEffect.CancelAutoDismiss })
    }
}
```

`StowIntoItem` is the only name in the class that does not exist yet; step 7 adds it. Everything else is task
7's, so those nine cases must pass the moment the file compiles.

- [ ] **Step 6: Run to verify failure**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.scan.ScanMachineItemTest'
```

Expected: `BUILD FAILED` on `:shared:compileDebugUnitTestKotlinAndroid` with
`e: … ScanMachineTest.kt:… Unresolved reference 'StowIntoItem'`, next to the two references step 3 already
saw (`ItemViewModel`, `ItemField` in `ItemViewModelTest.kt`): the test source set compiles as one unit and the
view model only arrives in step 8. No other unresolved reference.

- [ ] **Step 7: `ScanInput.StowIntoItem` and its reducer row**

Spec 4.5 puts **Put things in this** on `Item`, but 5.9's only entry into `Stowing` is
`Resolved.Here × StowInto`, and `ScanInput.StowInto` is a `data object` carrying no box. Add the missing input
rather than fake a resolution (see "Plan defects found" 3). It lands before the view model because
`ItemViewModel.stowInto()` (step 8) names `ScanInput.StowIntoItem`: `commonMain` does not compile the other
way round, and no test of this task can run while it does not.

In `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanInput.kt`, in the "Stow and Linking" group, after `data object Done`:

```kotlin
    /**
     * `Item` › Put things in this (4.5). No scan is behind it, so the box comes from the screen that already
     * holds the item and its `path`; `StowInto` stays the sheet's input.
     */
    data class StowIntoItem(val box: BoxRef) : ScanInput
```

In `app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt`, add this private function next to the one that handles `StowInto`:

```kotlin
    /**
     * `Idle`, any `Resolved.*` or `Failed` × `StowIntoItem(box)` → `Stowing`. The sheet, if one is open, closes
     * with its auto-dismiss timer; no `FetchPath` is needed because `Item` handed over a complete `BoxRef`.
     */
    private fun stowIntoItem(state: ScanState, box: BoxRef): Transition =
        when (state) {
            is ScanState.Idle, is ScanState.Resolved, is ScanState.Failed -> {
                val stowing = ScanState.Stowing(box, SessionId.PENDING, null)
                Transition(
                    stowing,
                    listOf(ScanEffect.CancelAutoDismiss, ScanEffect.BeginTapeSession(stowing)),
                )
            }
            else -> Transition(state)
        }
```

and call it from the input dispatch, next to the `ScanInput.StowInto` arm:

```kotlin
            is ScanInput.StowIntoItem -> stowIntoItem(state, input.box)
```

Run from `app/`:

```bash
./gradlew --no-daemon :shared:compileDebugKotlinAndroid
```

Expected: `BUILD SUCCESSFUL` — `commonMain` is whole. The unit-test source set still does not compile until
step 8 lands `ItemViewModel`, so both test classes run together in step 9. `ScanPipeline` needs no change:
`BeginTapeSession` and `CancelAutoDismiss` are effects it already performs (task 9), and the `Stowing` rows it
drives are unchanged.

- [ ] **Step 8: `ItemViewModel`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/vm/ItemViewModel.kt`:

```kotlin
package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.ItemsPage
import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.role
import com.taldro.app.cache.ItemCache
import com.taldro.app.cache.ListCache
import com.taldro.app.cache.ListKeys
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ErrorParser
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.BoxRef
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanEffect
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanPipeline
import com.taldro.app.scan.ScanState
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The three tap-to-edit fields of 4.5; each save is one `PATCH` carrying only that field. */
enum class ItemField(val wire: String) {
    Name("name"),
    Description("description"),
    Quantity("quantity"),
}

/**
 * A property row being edited. `index` is the row's position (the testTag qualifier); `originalKey` is null
 * for a row added by `item.propAdd` and non-null while an existing row is edited, so a renamed key is a
 * `setProperties` mutation and not a stray extra key.
 */
data class PropertyDraft(
    val index: Int,
    val originalKey: String?,
    val key: String,
    val value: String,
)

data class ItemUiState(
    val id: String,
    val item: ItemDto? = null,
    val crumbs: List<PathEntry> = emptyList(),
    val children: List<ItemDto> = emptyList(),
    val childrenCapped: Boolean = false,
    val loading: Boolean = false,
    val resolving: Boolean = false,
    val busy: Boolean = false,
    val editing: ItemField? = null,
    val draft: String = "",
    val property: PropertyDraft? = null,
    val linking: Boolean = false,
    val queued: Boolean = false,
    val flashing: Boolean = false,
    val gone: Boolean = false,
    val canEdit: Boolean = false,
    val inventoryName: String? = null,
    val error: TaldroError? = null,
    val fieldErrors: Map<String, String> = emptyMap(),
) {
    val trashed: Boolean get() = item?.deletedAt != null

    /** A text field on this screen holds unsaved input (section 4): the pipeline queues scans while it is true. */
    val dirty: Boolean get() = editing != null || property != null

    val editable: Boolean get() = canEdit && !trashed && item != null

    val properties: List<Pair<String, String>> get() = item?.properties.orEmpty().toList().sortedBy { it.first }

    val tags: List<String> get() = item?.tags.orEmpty()
}

/**
 * One item. Fetches on construction and on every `ON_RESUME` of its back-stack entry (4.5) — the only refresh
 * rule; no picker hands a result back. Tags and properties are written through `ItemRepository`'s
 * read-modify-write functions (5.8), never from `state.item`. Writes are not optimistic: `busy` holds until the
 * server answers and the returned `ItemDto` is what re-renders.
 */
class ItemViewModel(
    val itemId: String,
    private val items: ItemRepository,
    private val cache: ItemCache,
    private val lists: ListCache,
    private val active: ActiveInventory,
    private val pipeline: ScanPipeline,
    private val tape: Tape,
    private val haptics: Haptics,
    private val scanContext: MutableStateFlow<ScanContext>,
) : ViewModel() {
    private val _state =
        MutableStateFlow(
            ItemUiState(
                id = itemId,
                item = cache.get(itemId),
                children = lists.peek<ItemsPage>(ListKeys.children(itemId))?.value?.items.orEmpty(),
                canEdit = active.current.value?.role()?.canEdit == true,
                inventoryName = active.current.value?.name,
            ),
        )
    val state: StateFlow<ItemUiState> = _state.asStateFlow()

    private var flashJob: Job? = null
    private val linkJob = JobRef.Link(itemId)

    init {
        viewModelScope.launch {
            active.current.collect { inventory ->
                _state.update {
                    it.copy(canEdit = inventory?.role()?.canEdit == true, inventoryName = inventory?.name)
                }
            }
        }
        viewModelScope.launch {
            pipeline.state.collect { scan ->
                _state.update {
                    it.copy(
                        linking = scan is ScanState.Linking && scan.itemId == itemId,
                        resolving = scan is ScanState.Resolving || scan is ScanState.Provisional,
                        queued = scan is ScanState.Queued,
                    )
                }
            }
        }
        // The Linking row finishes after the machine has already returned to Idle (5.9), so the refresh hangs
        // off the Tape row, not off the state.
        viewModelScope.launch {
            tape.rows
                .map { rows -> rows.firstOrNull { it.job == linkJob && it.status != RowStatus.Pending }?.id }
                .distinctUntilChanged()
                .filter { it != null }
                .collect { refresh() }
        }
        viewModelScope.launch {
            pipeline.navigation
                .filterIsInstance<ScanEffect.Flash>()
                .filter { it.itemId == itemId }
                .collect { flash() }
        }
        refresh()
    }

    /** `ON_RESUME` of this entry, and after every write that changed the item or its children (4.5, 6.6). */
    fun refresh() {
        if (_state.value.gone) return
        viewModelScope.launch {
            _state.update { it.copy(loading = true) }
            fetch()
            _state.update { it.copy(loading = false) }
        }
        loadChildren()
    }

    fun retry() {
        _state.update { it.copy(error = null, gone = false) }
        refresh()
    }

    private suspend fun fetch(): Boolean =
        when (val result = items.get(itemId)) {
            is ApiResult.Ok -> {
                _state.update {
                    it.copy(item = result.value, crumbs = result.value.path.orEmpty(), error = null, gone = false)
                }
                true
            }
            is ApiResult.Err -> {
                applyError(result.error)
                false
            }
        }

    private fun loadChildren() {
        viewModelScope.launch {
            when (val result = items.children(itemId, LEVEL_LIMIT)) {
                is ApiResult.Ok ->
                    _state.update {
                        it.copy(
                            children = result.value.items,
                            childrenCapped = result.value.items.size >= LEVEL_LIMIT,
                        )
                    }
                is ApiResult.Err -> applyError(result.error)
            }
        }
    }

    // --- inline field editing ---

    fun startEdit(field: ItemField) {
        val item = _state.value.item ?: return
        if (!_state.value.editable || _state.value.busy) return
        val draft =
            when (field) {
                ItemField.Name -> item.name
                // `description` is nullable (API section 8); the draft is a String, so the `when` must be one.
                ItemField.Description -> item.description.orEmpty()
                ItemField.Quantity -> item.quantity.toString()
            }
        _state.update { it.copy(editing = field, draft = draft, property = null, fieldErrors = emptyMap()) }
        setDirty(true)
    }

    fun setDraft(text: String) {
        if (_state.value.editing == null) return
        _state.update { it.copy(draft = text) }
    }

    fun stepQuantity(delta: Int) {
        if (_state.value.editing != ItemField.Quantity) return
        val next = ((_state.value.draft.toIntOrNull() ?: 0) + delta).coerceIn(0, MAX_QUANTITY)
        _state.update { it.copy(draft = next.toString()) }
    }

    fun cancel() {
        _state.update { it.copy(editing = null, property = null, draft = "", fieldErrors = emptyMap()) }
        setDirty(false)
    }

    fun save() {
        when {
            _state.value.property != null -> saveProperty()
            _state.value.editing != null -> saveField()
            else -> Unit
        }
    }

    private fun saveField() {
        val field = _state.value.editing ?: return
        val draft = _state.value.draft
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null, fieldErrors = emptyMap()) }
        setDirty(false)
        viewModelScope.launch {
            val result =
                when (field) {
                    ItemField.Name -> items.patch(itemId, UpdateItem(name = draft.trim()))
                    ItemField.Description -> items.patch(itemId, UpdateItem(description = draft))
                    ItemField.Quantity -> items.setQuantity(itemId, draft.toIntOrNull() ?: 0)
                }
            finishWrite(result, closeEditor = true)
        }
    }

    // --- properties (read-modify-write, 5.8) ---

    fun addProperty() {
        if (!_state.value.editable || _state.value.busy) return
        val index = _state.value.properties.size
        _state.update {
            it.copy(property = PropertyDraft(index, null, "", ""), editing = null, fieldErrors = emptyMap())
        }
        setDirty(true)
    }

    fun editProperty(index: Int) {
        if (!_state.value.editable || _state.value.busy) return
        val (key, value) = _state.value.properties.getOrNull(index) ?: return
        _state.update {
            it.copy(property = PropertyDraft(index, key, key, value), editing = null, fieldErrors = emptyMap())
        }
        setDirty(true)
    }

    fun setPropertyKey(key: String) {
        _state.update { it.copy(property = it.property?.copy(key = key)) }
    }

    fun setPropertyValue(value: String) {
        _state.update { it.copy(property = it.property?.copy(value = value)) }
    }

    private fun saveProperty() {
        val draft = _state.value.property ?: return
        if (_state.value.busy || draft.key.isBlank()) return
        _state.update { it.copy(busy = true, error = null, fieldErrors = emptyMap()) }
        setDirty(false)
        viewModelScope.launch {
            val key = draft.key.trim()
            val previous = draft.originalKey
            val result =
                if (previous != null && previous != key) {
                    items.setProperties(itemId) { fresh -> fresh - previous + (key to draft.value) }
                } else {
                    items.setProperty(itemId, key, draft.value)
                }
            finishWrite(result, closeEditor = true)
        }
    }

    fun removeProperty(key: String) {
        if (!_state.value.editable || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch { finishWrite(items.removeProperty(itemId, key), closeEditor = false) }
    }

    // --- tags ---

    fun removeTag(tag: String) {
        if (!_state.value.editable || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch { finishWrite(items.removeTag(itemId, tag), closeEditor = false) }
    }

    /** Enters `Linking(itemId)` (5.9): the next scan goes to `LinkTagController`, the banner shows meanwhile. */
    fun addTagByScan() {
        if (!_state.value.editable) return
        pipeline.input(ScanInput.AddTagByScan(itemId))
    }

    fun cancelLinking() {
        pipeline.input(ScanInput.Cancel)
    }

    // --- thumb bar ---

    /** **Put things in this**: the box projection is built from the item and its crumbs; no `GET` is needed. */
    fun stowInto() {
        val item = _state.value.item ?: return
        if (!_state.value.editable) return
        pipeline.input(
            ScanInput.StowIntoItem(BoxRef(item.id, item.name, _state.value.crumbs.map { it.name })),
        )
    }

    /** `DELETE` then `GET`, so the screen re-renders in place as the trashed variant (4.5). */
    fun trash() {
        if (!_state.value.editable || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = items.trash(itemId)) {
                is ApiResult.Ok -> fetch()
                is ApiResult.Err -> applyError(result.error)
            }
            _state.update { it.copy(busy = false) }
        }
    }

    /** The restore body has no `path` (API section 8) and may have re-parented the item, so refetch. */
    fun restore() {
        if (!_state.value.canEdit || _state.value.busy) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            when (val result = items.restore(itemId)) {
                is ApiResult.Ok -> fetch()
                is ApiResult.Err -> applyError(result.error)
            }
            _state.update { it.copy(busy = false) }
            loadChildren()
        }
    }

    /** A re-scan of the open item, or an open that resolves to it (section 4): the header flashes for 600 ms. */
    fun flash() {
        flashJob?.cancel()
        flashJob =
            viewModelScope.launch {
                _state.update { it.copy(flashing = true) }
                delay(FLASH_MS)
                _state.update { it.copy(flashing = false) }
            }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    // --- shared write tail ---

    private fun finishWrite(result: ApiResult<ItemDto>, closeEditor: Boolean) {
        when (result) {
            is ApiResult.Ok -> {
                _state.update {
                    it.copy(
                        item = result.value,
                        busy = false,
                        error = null,
                        fieldErrors = emptyMap(),
                        editing = if (closeEditor) null else it.editing,
                        property = if (closeEditor) null else it.property,
                        draft = if (closeEditor) "" else it.draft,
                    )
                }
                refresh()
            }
            is ApiResult.Err -> applyError(result.error)
        }
    }

    /**
     * 6.7: a 404 naming the item is "that item is gone"; a 404 naming the inventory was already reported to
     * `ActiveInventory` by the repository (6.8) and is only a banner here; 422 lands on the field nodes.
     */
    private fun applyError(error: TaldroError) {
        when {
            error is TaldroError.NotFound && error.resource != ErrorParser.RESOURCE_INVENTORY ->
                _state.update { it.copy(gone = true, error = null, busy = false, loading = false) }
            error is TaldroError.Validation ->
                _state.update {
                    it.copy(
                        fieldErrors = error.fields.associate { field -> field.field to field.message },
                        busy = false,
                        loading = false,
                    )
                }
            else -> _state.update { it.copy(error = error, busy = false, loading = false) }
        }
        if (error !is TaldroError.Validation) haptics.play(Feedback.ERROR)
    }

    /**
     * The screen's edit state is one half of `ScanContext` (section 4). The view model writes it itself so the
     * context is already clean when `FieldSettled` releases a queued scan; a composition-driven callback would
     * race the input.
     */
    private fun setDirty(dirty: Boolean) {
        scanContext.update { it.copy(dirty = dirty) }
        if (!dirty) pipeline.input(ScanInput.FieldSettled)
    }

    companion object {
        const val FLASH_MS = 600L
        const val LEVEL_LIMIT = 1000
        const val MAX_QUANTITY = 1_000_000
    }
}
```

- [ ] **Step 9: Run `ItemViewModelTest` and `ScanMachineItemTest` green**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.vm.ItemViewModelTest' \
  --tests 'com.taldro.app.scan.ScanMachineItemTest'
```

Expected: `BUILD SUCCESSFUL`; `app/shared/build/reports/tests/testDebugUnitTest/index.html` shows 26 tests
(16 + 10), 0 failures. Two cases can only go red for a reason outside this task's files, and both are fixed
where they belong, not here:

- `saving_a_property_sends_the_freshly_fetched_map_plus_the_new_key` failing with one recorded call instead of
  `GET, PATCH` means task 6's `setProperty` / `setProperties` skipped the fetch — fix `ItemRepository`
  (spec 5.8, 11.2).
- `the_children_page_refetches_after_a_move_into_this_box` failing with a stale list means task 6's `move` did
  not invalidate `children:<new parent>` — fix `ItemRepository` (6.6).

- [ ] **Step 10: Failing test — `NavigatorTest`**

The `Item` entries on the stack must always be one descending path (section 4), because `ItemScreen`'s crumbs call `openAncestor` and its children call `pushItem`. `NavHostController` is an `expect class` with no constructor in common code and `org.jetbrains.androidx.navigation` publishes no `navigation-testing` artifact, so this test runs under Robolectric in `androidUnitTest`, on the Android actual, and is executed by the same `:shared:testDebugUnitTest` task (see "Plan defects found" 2).

Create `app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/nav/NavigatorTest.kt`:

```kotlin
package com.taldro.app.ui.nav

import android.content.Context
import androidx.lifecycle.ViewModelStore
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import androidx.navigation.toRoute
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NavigatorTest {
    private lateinit var nav: NavHostController
    private lateinit var navigator: Navigator
    private val flashed = mutableListOf<String>()

    private val garage = "0191e6c0-0000-7000-8000-000000000a01"
    private val shelf = "0191e6c0-0000-7000-8000-000000000a02"
    private val bin = "0191e6c0-0000-7000-8000-000000000a03"
    private val drill = "0191e6c0-0000-7000-8000-000000000a04"

    @Before
    fun setUp() {
        val context: Context = ApplicationProvider.getApplicationContext()
        nav = NavHostController(context)
        nav.navigatorProvider.addNavigator(ComposeNavigator())
        nav.setViewModelStore(ViewModelStore())
        nav.graph =
            nav.createGraph(startDestination = ScanRoute) {
                composable<ScanRoute> { }
                composable<ItemRoute> { }
                composable<BrowseRoute> { }
            }
        navigator = Navigator(nav)
        navigator.onSameItem = { flashed += it }
    }

    /** The back stack as labels, root graph entry dropped. */
    private fun stack(): List<String> =
        nav.currentBackStack.value.mapNotNull { entry: NavBackStackEntry ->
            when {
                entry.destination.route?.contains("ScanRoute") == true -> "Scan"
                entry.destination.route?.contains("ItemRoute") == true -> "Item(${entry.toRoute<ItemRoute>().id})"
                entry.destination.route?.contains("BrowseRoute") == true -> "Browse"
                else -> null
            }
        }

    @Test
    fun a_crumb_then_a_child_never_grows_the_stack() {
        navigator.pushItem(garage)
        navigator.pushItem(shelf)
        navigator.pushItem(bin)
        assertEquals(listOf("Scan", "Item($garage)", "Item($shelf)", "Item($bin)"), stack())

        navigator.openAncestor(garage)
        assertEquals(listOf("Scan", "Item($garage)"), stack())

        navigator.pushItem(shelf)
        navigator.openAncestor(garage)
        navigator.pushItem(shelf)
        assertEquals(listOf("Scan", "Item($garage)", "Item($shelf)"), stack())
    }

    @Test
    fun an_ancestor_that_is_not_on_the_stack_replaces_the_item_run() {
        navigator.openItemFromScan(drill)
        assertEquals(listOf("Scan", "Item($drill)"), stack())

        navigator.openAncestor(garage)

        assertEquals(listOf("Scan", "Item($garage)"), stack())
    }

    @Test
    fun open_item_from_scan_pops_to_scan_first() {
        navigator.pushItem(garage)
        navigator.pushItem(shelf)

        navigator.openItemFromScan(drill)

        assertEquals(listOf("Scan", "Item($drill)"), stack())
    }

    @Test
    fun an_ancestor_above_browse_keeps_browse_below_it() {
        navigator.pushItem(garage)
        navigator.openBrowse(BrowseRoute(parentId = garage))
        navigator.pushItem(shelf)
        navigator.pushItem(bin)
        assertEquals(listOf("Scan", "Item($garage)", "Browse", "Item($shelf)", "Item($bin)"), stack())

        navigator.openAncestor(drill)

        assertEquals(listOf("Scan", "Item($garage)", "Browse", "Item($drill)"), stack())
    }

    @Test
    fun the_same_item_flashes_instead_of_navigating() {
        navigator.pushItem(garage)

        navigator.pushItem(garage)
        navigator.openItemFromScan(garage)
        navigator.openAncestor(garage)

        assertEquals(listOf("Scan", "Item($garage)"), stack())
        assertEquals(listOf(garage, garage, garage), flashed)
        assertEquals(garage, navigator.itemOnTop.value)
    }
}
```

- [ ] **Step 11: Run `NavigatorTest`**

Run from `app/`:

```bash
./gradlew --no-daemon :shared:testDebugUnitTest --tests 'com.taldro.app.ui.nav.NavigatorTest'
```

Expected: `BUILD SUCCESSFUL`, 5 tests, 0 failures — the test characterises task 3's `Navigator` and this task only reads it. Two failures are possible and both are corrected in `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt`, in this PR, because `ItemScreen` depends on them:

- `the_same_item_flashes_instead_of_navigating` failing with a grown stack or `itemOnTop.value == null` means `itemOnTop` is collected from `nav.currentBackStackEntryFlow` in a scope `Navigator(nav)` does not have. Feed it from a listener instead, which updates synchronously:

```kotlin
    private val _itemOnTop = MutableStateFlow<String?>(null)
    val itemOnTop: StateFlow<String?> = _itemOnTop.asStateFlow()

    init {
        nav.addOnDestinationChangedListener { _, _, _ ->
            _itemOnTop.value =
                nav.currentBackStackEntry
                    ?.takeIf { it.destination.hasRoute<ItemRoute>() }
                    ?.toRoute<ItemRoute>()
                    ?.id
        }
    }
```

- `an_ancestor_above_browse_keeps_browse_below_it` failing means `openAncestor` popped past the non-`Item` entry; it must pop only the `Item` run above the nearest non-`Item` entry and then navigate (section 4).

- [ ] **Step 12: `ItemScreen`**

Create `app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ItemScreen.kt`:

```kotlin
package com.taldro.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.images.imageRef
import com.taldro.app.images.thumbRef
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.Breadcrumb
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.HoldToConfirm
import com.taldro.app.ui.components.ProgressHairline
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.nav.BrowseRoute
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.extended
import com.taldro.app.ui.theme.itemName
import com.taldro.app.ui.theme.tagMono
import com.taldro.app.vm.ItemField
import com.taldro.app.vm.ItemUiState
import com.taldro.app.vm.ItemViewModel

/**
 * One item (4.5). Every edit is its own Save / Cancel pair in the `ThumbBar`; crumbs go through
 * `Navigator.openAncestor`, children through `pushItem`, Move through `BrowseRoute(pickMoveOf)`. The screen
 * re-fetches on every `ON_RESUME` of its back-stack entry, which is the only refresh rule.
 */
@Composable
fun ItemScreen(
    vm: ItemViewModel,
    navigator: Navigator,
    images: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()

    RefreshOnResume(vm)
    FlashOnSameItem(vm, navigator)
    ItemBackHandler(state, vm, navigator)

    Box(modifier.fillMaxSize().testTag(Tags.ITEM_ROOT)) {
        if (state.gone) {
            GoneBody(onBack = { navigator.back() })
            return@Box
        }
        Column(Modifier.fillMaxSize()) {
            ProgressHairline(visible = state.loading || state.resolving || state.busy)
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                item { ItemHeader(state, images) }
                item { CrumbRow(state, navigator) }
                item { NameBlock(state, vm) }
                item { DescriptionBlock(state, vm) }
                item { QuantityBlock(state, vm) }
                item { PropertiesBlock(state, vm) }
                item { TagsBlock(state, vm) }
                items(state.children.size) { index -> ChildRow(state.children[index], images, navigator) }
                item { ChildrenFooter(state) }
            }
            ItemThumbBar(state, vm, navigator)
        }
    }
}

/** 4.5: fetch on entry and again each time this entry returns to the top of the stack. */
@Composable
private fun RefreshOnResume(vm: ItemViewModel) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, vm) {
        val observer =
            LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_RESUME) vm.refresh()
            }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
}

/** Section 4: an open that targets the item already on top flashes the header instead of navigating. */
@Composable
private fun FlashOnSameItem(vm: ItemViewModel, navigator: Navigator) {
    DisposableEffect(navigator, vm) {
        val handler: (String) -> Unit = { id -> if (id == vm.itemId) vm.flash() }
        navigator.onSameItem = handler
        onDispose { if (navigator.onSameItem === handler) navigator.onSameItem = { } }
    }
}

/**
 * 4.5: Back pops to whatever opened this screen, but a dirty field is cancelled first, and so is a `Linking`
 * session — one gesture, no prompt, and `ScanContext.dirty` is clean before the entry goes away. The handler
 * is enabled only in those two states, so an ordinary Back keeps the `NavHost`'s own behaviour.
 */
@Composable
private fun ItemBackHandler(state: ItemUiState, vm: ItemViewModel, navigator: Navigator) {
    BackHandler(state.dirty || state.linking) {
        if (state.dirty) vm.cancel()
        if (state.linking) vm.cancelLinking()
        navigator.back()
    }
}

@Composable
private fun GoneBody(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
        Text(
            text = "That item is gone",
            style = MaterialTheme.typography.itemName,
            modifier = Modifier.testTag(Tags.ITEM_GONE),
        )
        Button(
            onClick = onBack,
            modifier = Modifier.height(56.dp).testTag(Tags.ITEM_GONE_BACK),
        ) { Text("Back") }
    }
}

@Composable
private fun ItemHeader(state: ItemUiState, images: ImageLoader?) {
    val item = state.item
    Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) {
        if (item?.image != null) {
            AsyncImage(
                model = item.imageRef(),
                imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
                contentDescription = "Photo of ${item.name}",
                modifier = Modifier.fillMaxWidth().height(180.dp).testTag(Tags.ITEM_IMAGE),
            )
        } else {
            TextButton(
                onClick = { },
                enabled = state.editable,
                modifier = Modifier.height(48.dp).testTag(Tags.ITEM_ADD_PHOTO),
            ) {
                Text("Add photo")
            }
        }
        if (state.flashing) {
            Surface(
                color = MaterialTheme.extended.liveContainer,
                modifier = Modifier.fillMaxWidth().height(8.dp).testTag(Tags.ITEM_FLASH),
            ) { Box(Modifier.fillMaxWidth()) }
        }
    }
}

@Composable
private fun CrumbRow(state: ItemUiState, navigator: Navigator) {
    Breadcrumb(
        root = null,
        rootTag = null,
        crumbs = state.crumbs,
        tagFor = { id -> Tags.itemCrumb(id) },
        onRoot = { },
        onCrumb = { id -> navigator.openAncestor(id) },
    )
}

@Composable
private fun NameBlock(state: ItemUiState, vm: ItemViewModel) {
    if (state.editing == ItemField.Name) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = vm::setDraft,
            label = { Text("Name") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_NAME_FIELD),
        )
    } else {
        Text(
            text = state.item?.name.orEmpty(),
            style = MaterialTheme.typography.itemName,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = state.editable) { vm.startEdit(ItemField.Name) }
                    .testTag(Tags.ITEM_NAME),
        )
    }
    FieldError(state, "name")
}

@Composable
private fun DescriptionBlock(state: ItemUiState, vm: ItemViewModel) {
    if (state.editing == ItemField.Description) {
        OutlinedTextField(
            value = state.draft,
            onValueChange = vm::setDraft,
            label = { Text("Description") },
            modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_DESCRIPTION_FIELD),
        )
    } else {
        Text(
            text = state.item?.description.orEmpty(),
            style = MaterialTheme.typography.body,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable(enabled = state.editable) { vm.startEdit(ItemField.Description) }
                    .testTag(Tags.ITEM_DESCRIPTION),
        )
    }
    FieldError(state, "description")
}

@Composable
private fun QuantityBlock(state: ItemUiState, vm: ItemViewModel) {
    val editing = state.editing == ItemField.Quantity
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = if (editing) state.draft else state.item?.quantity?.toString().orEmpty(),
            style = MaterialTheme.typography.itemName,
            modifier =
                Modifier
                    .clickable(enabled = state.editable) { vm.startEdit(ItemField.Quantity) }
                    .testTag(Tags.ITEM_QUANTITY),
        )
        if (editing) {
            TextButton(
                onClick = { vm.stepQuantity(-1) },
                modifier = Modifier.size(48.dp).testTag(Tags.ITEM_QTY_MINUS),
            ) { Text("-") }
            TextButton(
                onClick = { vm.stepQuantity(1) },
                modifier = Modifier.size(48.dp).testTag(Tags.ITEM_QTY_PLUS),
            ) { Text("+") }
        }
    }
    FieldError(state, "quantity")
}

@Composable
private fun PropertiesBlock(state: ItemUiState, vm: ItemViewModel) {
    state.properties.forEachIndexed { index, entry ->
        val draft = state.property?.takeIf { it.index == index }
        Row(Modifier.fillMaxWidth().testTag(Tags.itemProp(index)), verticalAlignment = Alignment.CenterVertically) {
            PropertyCell(
                text = draft?.key ?: entry.first,
                editing = draft != null,
                tag = Tags.itemPropKey(index),
                enabled = state.editable,
                onEdit = { vm.editProperty(index) },
                onChange = vm::setPropertyKey,
            )
            PropertyCell(
                text = draft?.value ?: entry.second,
                editing = draft != null,
                tag = Tags.itemPropValue(index),
                enabled = state.editable,
                onEdit = { vm.editProperty(index) },
                onChange = vm::setPropertyValue,
            )
            if (state.editable) {
                HoldToConfirm(
                    onConfirmed = { vm.removeProperty(entry.first) },
                    modifier = Modifier.size(48.dp).testTag(Tags.itemPropRemove(index)),
                ) { Text("Remove") }
            }
        }
    }
    val adding = state.property?.takeIf { it.originalKey == null }
    if (adding != null) {
        Row(
            Modifier.fillMaxWidth().testTag(Tags.itemProp(adding.index)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PropertyCell(adding.key, true, Tags.itemPropKey(adding.index), true, { }, vm::setPropertyKey)
            PropertyCell(adding.value, true, Tags.itemPropValue(adding.index), true, { }, vm::setPropertyValue)
        }
    }
    if (state.editable) {
        TextButton(onClick = vm::addProperty, modifier = Modifier.height(48.dp).testTag(Tags.ITEM_PROP_ADD)) {
            Text("Add property")
        }
    }
}

/**
 * One half of a property row. `RowScope` is the point: an `OutlinedTextField` carries a 280 dp default
 * minimum width, so two of them side by side ask for 560 dp and the value cell — the one flow 04 taps as
 * `item.propValue.0` — is laid out past the right edge of a portrait phone. `weight(1f)` hands each cell a
 * fixed width instead, which the field's `defaultMinSize` cannot widen.
 */
@Composable
private fun RowScope.PropertyCell(
    text: String,
    editing: Boolean,
    tag: String,
    enabled: Boolean,
    onEdit: () -> Unit,
    onChange: (String) -> Unit,
) {
    if (editing) {
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            singleLine = true,
            modifier = Modifier.weight(1f).testTag(tag),
        )
    } else {
        Text(
            text = text,
            style = MaterialTheme.typography.body,
            modifier = Modifier.weight(1f).clickable(enabled = enabled) { onEdit() }.testTag(tag),
        )
    }
}

@Composable
private fun TagsBlock(state: ItemUiState, vm: ItemViewModel) {
    state.tags.forEachIndexed { index, tag ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tag, style = MaterialTheme.typography.tagMono, modifier = Modifier.testTag(Tags.itemTag(index)))
            if (state.editable) {
                HoldToConfirm(
                    onConfirmed = { vm.removeTag(tag) },
                    modifier = Modifier.size(48.dp).testTag(Tags.itemTagRemove(index)),
                ) { Text("Remove") }
            }
        }
    }
    if (state.editable) {
        TextButton(
            onClick = vm::addTagByScan,
            modifier = Modifier.height(48.dp).testTag(Tags.ITEM_TAG_ADD_BY_SCAN),
        ) { Text("Add tag by scan") }
    }
    if (state.linking) {
        Surface(color = MaterialTheme.extended.unknownContainer, modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "Hold the new tag to the phone",
                    color = MaterialTheme.extended.onUnknownContainer,
                    modifier = Modifier.weight(1f).testTag(Tags.ITEM_LINKING_BANNER),
                )
                TextButton(
                    onClick = vm::cancelLinking,
                    modifier = Modifier.height(48.dp).testTag(Tags.ITEM_LINKING_CANCEL),
                ) { Text("Cancel") }
            }
        }
    }
}

@Composable
private fun ChildRow(child: ItemDto, images: ImageLoader?, navigator: Navigator) {
    Row(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clickable { navigator.pushItem(child.id) }
            .testTag(Tags.itemChild(child.id)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = child.thumbRef(),
            imageLoader = images ?: SingletonImageLoader.get(LocalPlatformContext.current),
            contentDescription = null,
            modifier = Modifier.size(44.dp),
        )
        Text(child.name, style = MaterialTheme.typography.body, modifier = Modifier.weight(1f))
        if (child.childCount > 0) Text("${child.childCount}", style = MaterialTheme.typography.body)
    }
}

@Composable
private fun ChildrenFooter(state: ItemUiState) {
    if (state.childrenCapped) Text("first 1000", style = MaterialTheme.typography.body)
}

@Composable
private fun FieldError(state: ItemUiState, field: String) {
    val message = state.fieldErrors[field] ?: return
    Text(
        text = message,
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.body,
        modifier = Modifier.testTag(Tags.itemFieldError(field)),
    )
}

/** 3.3: the bottom 40 % holds the primary and every destructive action, and the Save / Cancel pair. */
@Composable
private fun ItemThumbBar(state: ItemUiState, vm: ItemViewModel, navigator: Navigator) {
    ThumbBar {
        state.error?.let { error ->
            ErrorBanner(
                error = error,
                tag = Tags.ITEM_ERROR,
                codeTag = Tags.ITEM_ERROR_CODE,
                onRetry = vm::retry,
            )
        }
        if (state.trashed) {
            Text(
                text = "In trash since ${state.item?.deletedAt}",
                color = MaterialTheme.extended.onTrashedContainer,
                modifier = Modifier.fillMaxWidth().testTag(Tags.ITEM_TRASHED_BANNER),
            )
        }
        when {
            state.dirty ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = vm::save,
                        enabled = !state.busy,
                        modifier = Modifier.height(56.dp).weight(1f).testTag(Tags.ITEM_SAVE),
                    ) { Text("Save") }
                    TextButton(
                        onClick = vm::cancel,
                        modifier = Modifier.height(48.dp).testTag(Tags.ITEM_CANCEL),
                    ) { Text("Cancel") }
                }
            state.trashed && state.canEdit ->
                Button(
                    onClick = vm::restore,
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth().height(56.dp).testTag(Tags.ITEM_RESTORE),
                ) { Text("Restore") }
            state.editable ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { navigator.openBrowse(BrowseRoute(pickMoveOf = vm.itemId)) },
                        modifier = Modifier.height(56.dp).testTag(Tags.ITEM_MOVE),
                    ) { Text("Move…") }
                    Button(
                        onClick = {
                            navigator.popToScan()
                            vm.stowInto()
                        },
                        modifier = Modifier.height(56.dp).testTag(Tags.ITEM_STOW_INTO),
                    ) { Text("Put things in this") }
                    TrashControl(state, vm)
                }
            else ->
                Text("Viewer in ${state.inventoryName.orEmpty()}", style = MaterialTheme.typography.body)
        }
    }
}

/** 4.5: `HoldToConfirm` when the item has children, a plain 48 dp target otherwise. */
@Composable
private fun TrashControl(state: ItemUiState, vm: ItemViewModel) {
    val hasChildren = (state.item?.childCount ?: 0) > 0
    if (hasChildren) {
        HoldToConfirm(
            onConfirmed = vm::trash,
            enabled = !state.busy,
            modifier = Modifier.height(56.dp).testTag(Tags.ITEM_TRASH),
        ) { Text("Trash") }
    } else {
        Button(
            onClick = vm::trash,
            enabled = !state.busy,
            modifier = Modifier.height(56.dp).testTag(Tags.ITEM_TRASH),
        ) { Text("Trash") }
    }
}
```

Three notes for the executor, all mechanical:

- `androidx.compose.ui.backhandler.BackHandler` is Compose Multiplatform's common back handler (task 12 uses the same one for the camera panel), so the Back rule of 4.5 lives in `commonMain` and no `expect` seam is needed. If the compiler asks for an opt-in on this version, add `@OptIn(ExperimentalComposeUiApi::class)` to `ItemBackHandler` and nothing else. The handler itself is not unit-tested here — `commonTest` composes nothing; what it calls is: `cancel()` is asserted by `a_scan_while_a_field_is_dirty_is_queued_until_cancel` and `cancelLinking()` by `back_in_linking_cancels_the_link_before_the_screen_pops`.
- `import androidx.compose.foundation.lazy.items` is not used: the children are composed through `items(count)` with an index, so a `LazyColumn` key collision cannot hide a duplicate testTag.
- `item.image` / `item.addPhoto` are composed here because the testTag catalogue assigns every `item.*` tag to this task, but `PhotoRoute` has no destination until task 12; the header's `onClick` is therefore `{ }` and task 12 replaces both with `navigator.openPhoto(vm.itemId, capture = state.item?.image == null)` when it adds the route (see "Plan defects found" 8).

- [ ] **Step 13: Destination, graph factory, lints and build**

In `app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt`, inside `MainNavHost`'s `NavHost { … }`, after the destination task 10 added:

```kotlin
        composable<ItemRoute> { entry ->
            val route: ItemRoute = entry.toRoute()
            val vm: ItemViewModel = viewModel(key = route.id) { graph.itemViewModel(route.id) }
            ItemScreen(vm = vm, navigator = navigator, images = graph.images)
        }
```

with the imports `androidx.lifecycle.viewmodel.compose.viewModel`, `androidx.navigation.toRoute`,
`com.taldro.app.ui.screens.ItemScreen` and `com.taldro.app.vm.ItemViewModel`.

In `app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt`, after `fun signInViewModel()`:

```kotlin
    /** One per `ItemRoute` entry; `viewModel(key = id)` in the NavHost gives each entry its own instance. */
    fun itemViewModel(itemId: String): ItemViewModel =
        ItemViewModel(
            itemId = itemId,
            items = items,
            cache = itemCache,
            lists = listCache,
            active = activeInventory,
            pipeline = pipeline,
            tape = tape,
            haptics = haptics,
            scanContext = scanContext,
        )
```

Then, from `app/`:

```bash
./gradlew --no-daemon ktlintFormat
./gradlew --no-daemon ktlintCheck detekt
./gradlew --no-daemon :shared:testDebugUnitTest :androidApp:assembleDebug :androidApp:verifyReleaseManifest
./gradlew --no-daemon :shared:compileCommonMainKotlinMetadata
```

Expected: four `BUILD SUCCESSFUL` lines. The iOS compile is the standing check that nothing JVM-only leaked into `commonMain` (Global Constraints); `verifyReleaseManifest` is run because the debug source set is untouched but the manifest gate is cheap. If ktlint reports `standard:max-line-length` on any line of this task's files, wrap it — the `.editorconfig` limit is 120 for `.kt` and `.kts` alike.

- [ ] **Step 14: The four flows**

Create `app/e2e/flows/04-create-item-properties.yaml`:

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml
- openLink: "taldro-debug://scan?tag=${E2E_TAG_NEW}"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Unknown"
    timeout: 10000
- tapOn:
    id: "resolve.createName"
- inputText: "e2e created ${RUN_ID}"
- tapOn:
    id: "resolve.create"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 10000
- tapOn:
    id: "resolve.open"
- assertVisible:
    id: "item.root"
- assertVisible:
    id: "item.name"
    text: "e2e created ${RUN_ID}"
- tapOn:
    id: "item.propAdd"
- tapOn:
    id: "item.propKey.0"
- inputText: "color"
- tapOn:
    id: "item.propValue.0"
- inputText: "red"
- tapOn:
    id: "item.save"
- extendedWaitUntil:
    visible:
      id: "item.prop.0"
    timeout: 10000
- back
- assertVisible:
    id: "scan.root"
- assertVisible:
    id: "scan.state"
    text: "Idle"
```

Create `app/e2e/flows/07-open-known-tag.yaml` (the runner's pass 2 re-runs this file with `FORCE_NO_INDEX=true`, which exercises the confirmation row of 5.9 where pass 1 exercises the silent provisional; the second injection carries `delay_ms=2000` so it lands outside the 1500 ms dedupe window without a sleep step):

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml
- openLink: "taldro-debug://scan?tag=${E2E_TAG_ITEM_C}"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 10000
- tapOn:
    id: "resolve.open"
- assertVisible:
    id: "item.root"
- assertVisible:
    id: "item.crumb.${E2E_BOX_A_ID}"
- openLink: "taldro-debug://scan?tag=${E2E_TAG_ITEM_C}&delay_ms=2000"
- extendedWaitUntil:
    visible:
      id: "item.flash"
    timeout: 8000
- assertNotVisible:
    id: "resolve.sheet"
- assertVisible:
    id: "item.root"
```

Create `app/e2e/flows/10-move-item.yaml`:

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml
- openLink: "taldro-debug://scan?tag=${E2E_TAG_ITEM_D}"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 10000
- tapOn:
    id: "resolve.open"
- assertVisible:
    id: "item.root"
- tapOn:
    id: "item.move"
- assertVisible:
    id: "browse.root"
- tapOn:
    id: "browse.row.${E2E_BOX_A_ID}"
- tapOn:
    id: "browse.pickHere"
- extendedWaitUntil:
    visible:
      id: "item.crumb.${E2E_BOX_A_ID}"
    timeout: 15000
- back
- assertVisible:
    id: "scan.root"
- tapOn:
    id: "scan.tapeStrip"
- extendedWaitUntil:
    visible:
      id: "tape.row.status.0"
      text: "Done"
    timeout: 10000
```

The strip's own node renders the session count as copy and holds no row, so it is tapped, never asserted on: the move's row is what proves the write landed, and `tape.row.status.<n>` renders the `RowStatus` class name, which Global Constraints list as one of the four things a flow may read (task 7 composes the rows only while the strip is expanded).

Create `app/e2e/flows/11b-trash-item.yaml`:

```yaml
appId: com.taldro.app.debug
env:
  FORCE_NO_INDEX: "false"
---
- runFlow: subflows/sign-in.yaml
- openLink: "taldro-debug://scan?tag=${E2E_TAG_ITEM_C}"
- extendedWaitUntil:
    visible:
      id: "resolve.variant"
      text: "Here"
    timeout: 10000
- tapOn:
    id: "resolve.open"
- assertVisible:
    id: "item.root"
- tapOn:
    id: "item.trash"
- extendedWaitUntil:
    visible:
      id: "item.trashedBanner"
    timeout: 15000
- tapOn:
    id: "item.restore"
- extendedWaitUntil:
    notVisible:
      id: "item.trashedBanner"
    timeout: 15000
- back
- assertVisible:
    id: "scan.root"
- tapOn:
    id: "scan.browse"
- tapOn:
    id: "browse.tabTrash"
- assertVisible:
    id: "browse.root"
- assertNotVisible:
    id: "browse.restore.${E2E_ITEM_C_ID}"
```

Before the gate, check the injector contract by hand once against the installed debug build (the emulator must be up; `run.sh` boots it, so do this after a first gate run or after `app/e2e/run.sh --flows 07`):

```bash
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
"$ANDROID_HOME/platform-tools/adb" shell am broadcast -a com.taldro.app.debug.SCAN \
  --es tag e2e-box-a -p com.taldro.app.debug
```

Expected: `Broadcast completed: result=0`.

- [ ] **Step 15: Gate — the flows against staging**

`--flows 04,07,10,11b` runs those four files in pass 1 and, because the list names `07`, the runner's pass 2 as well (`FORCE_NO_INDEX=true` against a freshly seeded `e2e-<RUN_ID>-p2`). `.env.e2e` holds `TALDRO_E2E_BASE_URL=https://staging.api.taldro.com` and `TALDRO_E2E_SEED_TOKEN` (Bitwarden, "taldro staging seed owner", AI Access collection); the `bash -c` wrapper is there because the login shell is fish.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-11-item
bash -c 'set -a; . ./.env.e2e; set +a; export RUN_ID=$(date -u +%Y%m%dT%H%M%SZ); \
  echo "RUN_ID=$RUN_ID"; app/e2e/run.sh --flows 04,07,10,11b'
ls app/e2e/out/*/
```

Expected: the runner boots `taldro-e2e`, installs the debug APK, runs `connectedDebugAndroidTest`, seeds pass 1, reports `[PASSED] 04-create-item-properties`, `[PASSED] 07-open-known-tag`, `[PASSED] 10-move-item`, `[PASSED] 11b-trash-item`, then seeds pass 2 and reports `[PASSED] 07-open-known-tag` a second time, and exits 0. `app/e2e/out/<RUN_ID>/` holds the Maestro report, the screenshots and `logcat.txt`; teardown leaves no `e2e-<RUN_ID>*` inventory behind. Attach that directory's screenshots to the PR and name the `RUN_ID` (Conventions).

If staging is down, the local API is the documented fallback and the run is reported as such, never as a staging run:

```bash
docker compose -f compose.test.yml up -d
bash -c 'set -a; . ./.env.e2e.local; set +a; app/e2e/run.sh --flows 04,07,10,11b'
```

with `TALDRO_E2E_BASE_URL=http://10.0.2.2:8090` and the seed token from that fresh database's bootstrap `POST /auth/register`.

- [ ] **Step 16: Full gate and commit**

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-11-item/app
./gradlew --no-daemon ktlintCheck detekt :shared:testDebugUnitTest
```

Expected: `BUILD SUCCESSFUL`; the report shows `ItemViewModelTest` 16, `ScanMachineItemTest` 10, `NavigatorTest` 5, and every earlier test class unchanged.

```bash
cd ~/Sync/code/taldro/.claude/worktrees/app-11-item
git add app/shared/src/commonMain/kotlin/com/taldro/app/vm/ItemViewModel.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/screens/ItemScreen.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/TestTags.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/TaldroNavHost.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/di/AppGraph.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanInput.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/scan/ScanMachine.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/vm/ItemViewModelTest.kt \
        app/shared/src/commonTest/kotlin/com/taldro/app/scan/ScanMachineTest.kt
git commit -m "feat(app): item detail with inline edits, properties, tags, move and trash"

git add app/shared/src/androidUnitTest/kotlin/com/taldro/app/ui/nav/NavigatorTest.kt \
        app/shared/src/commonMain/kotlin/com/taldro/app/ui/nav/Navigator.kt
git commit -m "test(app): the item back stack is always one descending path"

git add app/e2e/flows/04-create-item-properties.yaml app/e2e/flows/07-open-known-tag.yaml \
        app/e2e/flows/10-move-item.yaml app/e2e/flows/11b-trash-item.yaml
git commit -m "test(app): flows for create, open, move and trash on Item"

git push -u origin app-11-item
gh pr create --title "feat(app): item detail with inline edits, properties, tags, move and trash" --body "$(cat <<'EOF'
Task 11 of docs/superpowers/plans/2026-09-11-taldro-app.

`ItemViewModel` and `ItemScreen`: inline name / description / quantity edits (one `PATCH` per save, only the
changed field), properties and tags through the read-modify-write functions of 5.8, add-tag-by-scan through
`Linking`, the children page, crumbs through `Navigator.openAncestor`, Move through `BrowseRoute(pickMoveOf)`,
Put things in this, Trash with the trashed variant, the viewer variant, `item.gone` and `item.flash`. Flows
04, 07, 10 and 11b.

Verified:
- `./gradlew --no-daemon ktlintCheck detekt :shared:testDebugUnitTest` — BUILD SUCCESSFUL; ItemViewModelTest 16,
  ScanMachineItemTest 10, NavigatorTest 5, 0 failures.
- `./gradlew --no-daemon :androidApp:assembleDebug :androidApp:verifyReleaseManifest :shared:compileCommonMainKotlinMetadata`
  — BUILD SUCCESSFUL.
- `app/e2e/run.sh --flows 04,07,10,11b` against staging — pass 1 four flows PASSED, pass 2 `07` PASSED with
  FORCE_NO_INDEX=true. RUN_ID <fill in>; screenshots attached from app/e2e/out/<RUN_ID>/.

Deliberately left out: the photo header only composes `item.image` / `item.addPhoto`; `PhotoRoute` and the
capture path are task 12. The physical NFC read path is untested — every scan here goes through the debug
injector.
EOF
)"
```

## Plan defects found

1. **File name.** The README's task index names this file `11-item.md`; it is written as `11-item.md`, as `01-gradle-skeleton.md` was before being renamed. One of the two should move so every cross-reference in the README resolves.
2. **`NavigatorTest` cannot live in `commonTest`.** The README's file structure lists `commonTest/.../ui/nav/NavigatorTest.kt` "over a `TestNavHostController`". `androidx.navigation.NavHostController` is an `expect class` whose common declaration exposes no constructor (only `setLifecycleOwner` and `setViewModelStore`), and `org.jetbrains.androidx.navigation` publishes no `navigation-testing` artifact at all — Maven Central lists only `navigation-common`, `navigation-compose` and `navigation-runtime` (checked 2026-09-11). Pulling `androidx.navigation:navigation-testing` instead would put a second `androidx.navigation.NavHostController` on the Android classpath. This task therefore puts the test in `androidUnitTest` under Robolectric, where it still runs inside `:shared:testDebugUnitTest` and `mise run app:test`. The README's file structure and task-index row should say so.
3. **No input carries "Put things in this" from `Item`.** Spec 4.5 puts the action on `Item`, but 5.9's only entry into `Stowing` is `Resolved.Here × StowInto`, and `ScanInput.StowInto` is a `data object`. This task adds `ScanInput.StowIntoItem(box: BoxRef)` and its reducer row (step 7, before `ItemViewModel` names it); the README's `scan` block should list the input and the row.
4. **`HoldToConfirm` has two incompatible assumed signatures.** Task 9's file assumes `HoldToConfirm(label: String, onConfirm: () -> Unit, modifier, enabled)`; task 10's assumes `HoldToConfirm(onConfirmed: () -> Unit, modifier, enabled, content: @Composable RowScope.() -> Unit)`. Task 8 owns the file and the README fixes neither, so whichever lands first silently breaks the other. This task uses task 10's slot form. The same gap applies to `ThumbBar`, `ErrorBanner`, `ProgressHairline`, `TapeRowView` and `Breadcrumb`: the README's Shared interfaces should carry the composable signatures, as it carries every other cross-task signature.
5. **The generated item models are not the names the README used.** The API plan declares `ItemDto` (list and write responses), `ItemDetail` (`ItemDto` + `path`, a *separate* schema), `ItemsPage`, `CreateItem` and `UpdateItem`; the README's three older spellings are names the generator will not emit and have since been corrected across the plan. More than a rename: the single-item body is a different type from the list body, which `ItemCache`, `TagIndex` and every view model assume is one type. `ItemUiState.item` is `ItemDto?` here because two of its three sources (`ItemCache.get` and every write response) are `ItemDto`; the third, `fetch()`'s `items.get`, answers `ItemDetail`, so it needs `detail.toItem(json)` (task 6) and `ItemViewModel` holds no `Json` — task 6 owns that seam. The package is pinned to `com.taldro.app.api.generated.models` (README Global Constraints, task 2).
6. **No convention for reporting `ScanContext.dirty`.** Section 4 says `TaldroApp` builds the context "from the current back-stack entry and the screens' edit state", but nothing fixes how a screen reports it. Task 9's `StowPanel` takes an `onDirtyChanged` callback, which reaches the pipeline a frame later than the `FieldSettled` the same tap sends — the queued scan then replays against a context that is still dirty and re-queues. This task has `ItemViewModel` write `AppGraph.scanContext` itself, so the flag is clean before `FieldSettled` is sent. The README should fix one of the two for every screen.
7. **`ItemViewModel` and the per-screen view-model factories are unspecified.** The README's Shared interfaces define `ScanViewModel` in full but list `ItemViewModel`, `BrowseViewModel`, `PhotoViewModel`, `SettingsViewModel` and `MembersViewModel` only in the file table, and `AppGraph` has no factory for a route-scoped view model beyond task 3's `signInViewModel()`. This task adds `AppGraph.itemViewModel(itemId)` in that style; tasks 12 and 13 will need the same and should follow it.
8. **`item.image` / `item.addPhoto` land one task before their destination.** The testTag catalogue assigns every `item.*` tag to task 11, but `PhotoRoute` has no destination until task 12, so the header cannot navigate yet. This task composes both nodes with an inert `onClick`; task 12 wires `Navigator.openPhoto`. The catalogue should split the two rows, or task 12's row should say it takes them over.
9. **Task 10's file on disk stops at step 5** (no `BrowseScreen`, no `11a-restore.yaml`, no gate). Flow `10-move-item.yaml` here selects `browse.row.${E2E_BOX_A_ID}` and taps `browse.pickHere`, so this task's gate cannot run until task 10 is finished and merged.
10. **Every worktree needs its own `app/local.properties`.** `.gitignore` ignores it and `ANDROID_HOME` is exported in no shell profile on this machine, so a fresh `git worktree add` gives a tree where every `./gradlew` fails with *SDK location not found*. Step 1 writes it; the README's "Conventions for every task" should say so once instead of each task file repeating it, and `.mise.toml`'s `[env]` should carry `ANDROID_HOME` so `mise run app:test` and `mise run check` work from a clean shell.
11. **The `item.gone` body's Back button has no catalogued testTag.** Spec 4.5's testTag list and the README's Item catalogue row both end at `item.gone` / `item.flash`, but `item.gone` is a body with a Back button in it, and Global Constraints give *every* interactive element a tag — which task 14's `TestTagAuditTest` enforces route by route. This task adds `item.goneBack` (step 4, step 12); the catalogue row and the spec's list should gain it.
