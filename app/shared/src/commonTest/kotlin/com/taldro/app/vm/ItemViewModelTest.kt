package com.taldro.app.vm

import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.Seeded
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.TaldroError
import com.taldro.app.scan.ScanContext
import com.taldro.app.scan.ScanHost
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScanState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.scan.TagHygiene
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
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

// detekt's LargeClass threshold is a production-code size rule and 1.23.x excludes no test source set; the
// review cases for M2, M4, L9 and the `ItemField.Description` gap carry this class past it. Every case here
// drives one `Shelf` — a private fixture plus the `shelf()` / `calls()` / `patches()` helpers — so splitting
// the class would duplicate that fixture rather than simplify anything. `BrowseViewModelTest` makes the same
// call for the same reason.
@Suppress("LargeClass")
class ItemViewModelTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)

    @BeforeTest
    fun main() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    /** The e2e shelf of spec 9.5 in memory, signed in as its owner, with the index built. */
    private class Shelf(
        val g: TestGraph,
        val s: Seeded,
    ) {
        val inv: String get() = s.inventory.id

        fun item(id: String): ItemViewModel =
            ItemViewModel(
                itemId = id,
                items = g.items,
                trashRepo = g.graph.trash,
                cache = g.cache,
                lists = g.lists,
                active = g.active,
                pipeline = g.pipeline,
                tape = g.tape,
                haptics = g.haptics,
                scanContext = g.graph.scanContext,
            )

        /** Recorded requests as (method, path after `/inventories/{inv}`), in order. */
        fun calls(): List<Pair<String, String>> =
            g.server.requests.map { it.method to it.path.substringAfter("/inventories/$inv") }

        fun onItem(id: String) = g.scanContext(ScanContext(ScanHost.Item, id, false, null, null))

        fun scan(tag: String) = g.pipeline.submit(ScannedTag(tag, ScanSource.NFC, g.clock.now()))
    }

    private suspend fun TestScope.shelf(): Shelf {
        // The index is on, as in pass 1: a scan of the item on top takes the silent provisional of 5.9.
        val g = TestGraph(scheduler = testScheduler, forceNoIndex = false)
        val owner = g.server.addUser("owner@taldro.test")
        val seeded = g.server.seedInventory(owner, "Home")
        g.signedIn(owner, seeded.inventory.id)
        advanceUntilIdle()
        return Shelf(g, seeded)
    }

    private fun List<FakeTaldroServer.Recorded>.patches() = filter { it.method == "PATCH" }

    @Test
    fun a_save_sends_one_patch_carrying_only_the_changed_field() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Name)
            vm.setDraft("renamed C")
            vm.save()
            advanceUntilIdle()

            val patch =
                sh.g.server.requests
                    .patches()
                    .single()
            assertEquals(setOf("name"), patch.body!!.jsonObject.keys)
            assertEquals("renamed C", patch.body.jsonObject["name"]!!.jsonPrimitiveContent())
            assertEquals(
                "renamed C",
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .name,
            )
            assertNull(vm.state.value.editing)
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun a_quantity_save_sends_only_quantity() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemA.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Quantity)
            vm.stepQuantity(+1)
            vm.stepQuantity(+1)
            vm.save()
            advanceUntilIdle()

            val patch =
                sh.g.server.requests
                    .patches()
                    .single()
            assertEquals(setOf("quantity"), patch.body!!.jsonObject.keys)
            assertEquals(
                3,
                sh.g.server
                    .item(sh.inv, sh.s.itemA.id)!!
                    .quantity,
            )
        }

    @Test
    fun the_refresh_on_return_refetches_the_path_after_a_move() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemD.id)
            advanceUntilIdle()
            assertEquals(
                emptyList(),
                vm.state.value.crumbs
                    .map { it.id },
            )

            // The MoveTarget picker moved it while this entry was not on top; nothing was handed back (4.5).
            sh.g.items.move(sh.s.itemD.id, sh.s.boxA.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.refresh()
            advanceUntilIdle()

            assertEquals(
                listOf(sh.s.boxA.id),
                vm.state.value.crumbs
                    .map { it.id },
            )
            assertTrue(sh.calls().contains("GET" to "/items/${sh.s.itemD.id}"))
        }

    @Test
    fun the_children_page_refetches_after_a_move_into_this_box() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.boxA.id)
            advanceUntilIdle()
            val before =
                vm.state.value.children
                    .map { it.id }
                    .toSet()
            assertTrue(before.contains(sh.s.itemC.id))
            assertFalse(before.contains(sh.s.itemD.id))

            sh.g.items.move(sh.s.itemD.id, sh.s.boxA.id)
            advanceUntilIdle()
            vm.refresh()
            advanceUntilIdle()

            assertTrue(
                vm.state.value.children
                    .map { it.id }
                    .contains(sh.s.itemD.id),
            )
            assertFalse(vm.state.value.childrenCapped)
        }

    @Test
    fun removing_a_tag_reads_the_item_immediately_before_the_patch() =
        runTest {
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
            val sent =
                sh.g.server.requests
                    .patches()
                    .single()
                    .body!!
                    .jsonObject["tags"]!!
                    .jsonArray
            assertEquals(listOf("t-two"), sent.map { it.jsonPrimitiveContent() })
            assertEquals(
                listOf("t-two"),
                sh.g.server
                    .item(sh.inv, tagged.id)!!
                    .tags,
            )
        }

    @Test
    fun saving_a_property_sends_the_freshly_fetched_map_plus_the_new_key() =
        runTest {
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
            val sent =
                sh.g.server.requests
                    .patches()
                    .single()
                    .body!!
                    .jsonObject["properties"]!!
                    .jsonObject
            assertEquals(setOf("size", "color", "owner"), sent.keys)
            assertNull(vm.state.value.property)
        }

    @Test
    fun removing_a_property_goes_through_remove_property() =
        runTest {
            val sh = shelf()
            val target =
                sh.g.server.addItem(sh.inv, "e2e props", properties = mapOf("size" to "L", "color" to "red"))
            val vm = sh.item(target.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.removeProperty("size")
            advanceUntilIdle()

            val calls = sh.calls()
            assertEquals(listOf("GET" to "/items/${target.id}", "PATCH" to "/items/${target.id}"), calls.take(2))
            assertEquals(listOf("GET", "GET"), calls.drop(2).map { it.first }) // the refresh on Ok
            assertEquals(
                setOf("color"),
                sh.g.server
                    .item(sh.inv, target.id)!!
                    .properties.keys,
            )
        }

    @Test
    fun validation_failed_lands_on_the_field_and_keeps_the_editor_open() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
                status = 422,
                code = "validation_failed",
                details =
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("field", "name")
                                put("message", "must be at least 1 characters")
                            },
                        )
                    },
            )

            vm.startEdit(ItemField.Name)
            vm.setDraft("")
            vm.save()
            advanceUntilIdle()

            assertEquals("must be at least 1 characters", vm.state.value.fieldErrors["name"])
            assertEquals(ItemField.Name, vm.state.value.editing)
            assertNull(vm.state.value.error)
        }

    @Test
    fun a_refused_property_names_no_field_node_so_it_lands_on_the_error_line() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            // The API reports a property on `properties.<key>`, a name no node on this screen carries (6.7).
            sh.g.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
                status = 422,
                code = "validation_failed",
                details =
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("field", "properties.owner")
                                put("message", "value must be at most 4096 characters")
                            },
                        )
                    },
            )

            vm.addProperty()
            vm.setPropertyKey("owner")
            vm.setPropertyValue("x".repeat(4_097))
            vm.save()
            advanceUntilIdle()

            val error = assertIs<TaldroError.Validation>(vm.state.value.error)
            assertEquals("properties.owner: value must be at most 4096 characters", error.message)
            assertEquals(emptyMap(), vm.state.value.fieldErrors)
            assertEquals(
                "owner",
                vm.state.value.property
                    ?.key,
            )
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun a_404_on_the_item_renders_the_gone_state() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.fail(
                method = "GET",
                pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
                status = 404,
                code = "not_found",
                details = buildJsonObject { put("resource", "item") },
            )

            vm.refresh()
            advanceUntilIdle()

            assertTrue(vm.state.value.gone)
            assertNull(vm.state.value.error)
        }

    @Test
    fun add_tag_by_scan_links_the_next_scan_and_refreshes_the_item() =
        runTest {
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

            assertTrue(
                vm.state.value.item!!
                    .tags
                    .contains("e2e-fresh-tag"),
            )
            assertFalse(vm.state.value.linking)
            assertEquals(ScanState.Idle, sh.g.pipeline.state.value)
        }

    @Test
    fun a_scan_while_a_field_is_dirty_is_queued_until_cancel() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.onItem(sh.s.itemC.id)
            advanceUntilIdle()

            vm.startEdit(ItemField.Name)
            vm.setDraft("half typed")
            advanceUntilIdle()
            assertTrue(sh.g.graph.scanContext.value.dirty)

            sh.scan(
                sh.s.itemD.tags
                    .first(),
            )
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
    fun a_refused_save_reports_the_field_dirty_again() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.onItem(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
                status = 422,
                code = "validation_failed",
                details =
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("field", "name")
                                put("message", "must be at least 1 characters")
                            },
                        )
                    },
            )

            vm.startEdit(ItemField.Name)
            vm.setDraft("")
            advanceUntilIdle()
            assertTrue(sh.g.graph.scanContext.value.dirty)

            // The save settles the field so a queued scan can run; it is refused and the editor stays open, so
            // the screen is unsaved input again and the next scan must queue behind it (section 4).
            vm.save()
            advanceUntilIdle()

            assertEquals(ItemField.Name, vm.state.value.editing)
            assertTrue(vm.state.value.dirty)
            assertTrue(sh.g.graph.scanContext.value.dirty)

            sh.scan(
                sh.s.itemD.tags
                    .first(),
            )
            advanceUntilIdle()
            assertIs<ScanState.Queued>(sh.g.pipeline.state.value)
        }

    @Test
    fun an_entry_back_on_top_with_its_editor_open_reports_dirty_again() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.onItem(sh.s.itemC.id)
            advanceUntilIdle()

            vm.startEdit(ItemField.Name)
            vm.setDraft("half typed")
            advanceUntilIdle()
            assertTrue(sh.g.graph.scanContext.value.dirty)

            // Another entry took the top and wrote the host half clean while this one stayed on the stack.
            sh.onItem(sh.s.itemD.id)
            advanceUntilIdle()
            assertFalse(sh.g.graph.scanContext.value.dirty)

            // Now this entry is back on top with its editor still open: `ON_RESUME` re-reports it (4.5).
            sh.onItem(sh.s.itemC.id)
            vm.onResume()
            advanceUntilIdle()

            assertTrue(sh.g.graph.scanContext.value.dirty)
            assertEquals(ItemField.Name, vm.state.value.editing)

            sh.scan(
                sh.s.itemD.tags
                    .first(),
            )
            advanceUntilIdle()
            assertIs<ScanState.Queued>(sh.g.pipeline.state.value)
        }

    @Test
    fun back_in_linking_cancels_the_link_before_the_screen_pops() =
        runTest {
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
    fun a_scan_of_the_open_item_flashes_the_header_and_opens_no_sheet() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.onItem(sh.s.itemC.id)
            advanceUntilIdle()

            sh.scan(
                sh.s.itemC.tags
                    .first(),
            )
            advanceTimeBy(300)
            runCurrent()

            assertTrue(vm.state.value.flashing)
            assertEquals(ScanState.Idle, sh.g.pipeline.state.value)

            advanceUntilIdle()
            assertFalse(vm.state.value.flashing)
        }

    @Test
    fun trash_re_renders_as_the_trashed_variant_and_restore_brings_it_back() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.trash()
            advanceUntilIdle()

            // The GET after the DELETE answers 404 for what is now a trashed item, as the API does, so the
            // trashed variant is the trash listing's `item` (11.6).
            val id = sh.s.itemC.id
            assertEquals(listOf("DELETE" to "/items/$id", "GET" to "/items/$id", "GET" to "/trash"), sh.calls())
            assertTrue(vm.state.value.trashed)
            assertFalse(vm.state.value.editable)
            assertFalse(vm.state.value.gone)

            vm.restore()
            advanceUntilIdle()

            assertFalse(vm.state.value.trashed)
            assertTrue(vm.state.value.editable)
        }

    /**
     * Design review r2, P1-5: **Take out of box** on the item screen sends ONE PATCH whose body is the explicit
     * `parent_id: null` and nothing else, and the screen re-reads the item, which is now at the top level.
     *
     * MUTATION: send `items.move(itemId, item.parentId)` (the box it is already in) instead of null -> the
     * body carries C's box id and the server still has C in box A.
     */
    @Test
    fun take_out_of_box_patches_parent_id_null_and_lands_at_the_top_level() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            assertEquals(
                sh.s.boxA.id,
                vm.state.value.item
                    ?.parentId,
            )
            sh.g.server.clearRequests()

            vm.takeOut()
            advanceUntilIdle()

            val patch =
                sh.g.server.requests
                    .patches()
                    .single()
            assertEquals(setOf("parent_id"), patch.body!!.jsonObject.keys)
            assertEquals(JsonNull, patch.body.jsonObject["parent_id"])
            assertNull(
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .parentId,
            )
            assertNull(
                vm.state.value.item
                    ?.parentId,
            )
            assertFalse(vm.state.value.busy)
        }

    /** At the top level there is no box to leave: no request at all (the menu omits the row there too). */
    @Test
    fun take_out_at_the_top_level_sends_nothing() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemA.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.takeOut()
            advanceUntilIdle()

            assertTrue(
                sh.g.server.requests
                    .patches()
                    .isEmpty(),
            )
        }

    @Test
    fun put_things_in_this_enters_stowing_with_this_item_as_the_box() =
        runTest {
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
    fun a_viewer_gets_no_editing_controls() =
        runTest {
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

    // --- the Tag field (4.5) ---

    @Test
    fun a_typed_tag_is_added_through_the_read_modify_write_pair() =
        runTest {
            val sh = shelf()
            val target = sh.g.server.addItem(sh.inv, "e2e typed", tags = listOf("t-one"))
            val vm = sh.item(target.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.setTagDraft(" e2e-typed ")
            vm.save()
            advanceUntilIdle()

            // The mirror of removing_a_tag_reads_the_item_immediately_before_the_patch: GET, then PATCH the union.
            val calls = sh.calls()
            assertEquals(listOf("GET" to "/items/${target.id}", "PATCH" to "/items/${target.id}"), calls.take(2))
            val sent =
                sh.g.server.requests
                    .patches()
                    .single()
                    .body!!
                    .jsonObject["tags"]!!
                    .jsonArray
            assertEquals(listOf("t-one", "e2e-typed"), sent.map { it.jsonPrimitiveContent() })
            assertEquals("", vm.state.value.tagDraft, "the field empties on success")
            assertFalse(vm.state.value.dirty)
        }

    @Test
    fun a_typed_tag_the_item_already_has_makes_no_call() =
        runTest {
            val sh = shelf()
            val target = sh.g.server.addItem(sh.inv, "e2e dup", tags = listOf("t-one"))
            val vm = sh.item(target.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.setTagDraft("t-one")
            vm.save()
            advanceUntilIdle()

            assertEquals(emptyList(), sh.calls())
            assertEquals(ItemViewModel.ALREADY_ON_THIS_ITEM, vm.state.value.fieldErrors[ItemViewModel.TAGS_FIELD])
            assertEquals("t-one", vm.state.value.tagDraft, "the text stays so it can be corrected")
        }

    @Test
    fun a_typed_tag_that_fails_hygiene_makes_no_call() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.setTagDraft("x".repeat(TagHygiene.MAX_LENGTH + 1))
            vm.save()
            advanceUntilIdle()

            assertEquals(emptyList(), sh.calls())
            assertEquals(TagHygiene.TOO_LONG, vm.state.value.fieldErrors[ItemViewModel.TAGS_FIELD])
        }

    @Test
    fun a_tag_bound_to_another_item_lands_on_the_tag_field() =
        runTest {
            val sh = shelf()
            val holder = sh.g.server.addItem(sh.inv, "e2e holder", tags = listOf("t-taken"))
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
                status = 409,
                code = "tag_taken",
                details =
                    buildJsonObject {
                        put("tag", "t-taken")
                        put("item_id", holder.id)
                    },
            )

            vm.setTagDraft("t-taken")
            vm.save()
            advanceUntilIdle()

            // A tag held by another item is never refused locally: TagIndex is a guess, so the 409 is the
            // authority.
            assertEquals(ItemViewModel.TAG_ON_ANOTHER_ITEM, vm.state.value.fieldErrors[ItemViewModel.TAGS_FIELD])
            assertNull(vm.state.value.error, "it belongs to the field, not to the banner")
            assertEquals("t-taken", vm.state.value.tagDraft)
            assertFalse(vm.state.value.busy)
        }

    @Test
    fun typing_a_tag_makes_the_screen_dirty_and_erasing_it_settles_again() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.onItem(sh.s.itemC.id)
            advanceUntilIdle()

            vm.setTagDraft("half")
            advanceUntilIdle()
            assertTrue(sh.g.graph.scanContext.value.dirty)

            sh.scan(
                sh.s.itemD.tags
                    .first(),
            )
            advanceUntilIdle()
            assertIs<ScanState.Queued>(sh.g.pipeline.state.value)
            assertTrue(vm.state.value.queued)

            vm.setTagDraft("")
            // Not `advanceUntilIdle()`: the released scan resolves and opens the sheet, and task 7's
            // AUTO_DISMISS_MS = 8000 timer would then fire and put the machine back on `Idle`.
            advanceTimeBy(1_000)
            runCurrent()

            assertFalse(sh.g.graph.scanContext.value.dirty)
            assertIs<ScanState.Resolved>(sh.g.pipeline.state.value)
        }

    /**
     * `scan.queuedChip` is ONE node. The sheet is hosted above the `NavHost`, so a queued sheet floats over
     * whatever screen is underneath, and it draws the chip itself — `ResolveSheet` does it from `SheetModel`.
     * `Item` drew a second one, because it read `queued` off the state class alone and never asked what the
     * queue was resuming INTO. `HomeScreen` has taken the `resume !is Resolved` guard since step 4 and
     * `ScanScreen` takes it structurally (its chip lives inside the Stow branch); this screen was the gap.
     *
     * A scan queued behind a dirty field with NO sheet up still belongs to this screen and still shows — the
     * case above pins that, and it is what stops this fix from being "never draw the chip".
     */
    @Test
    fun a_scan_queued_behind_an_open_sheet_leaves_the_chip_to_the_sheet() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.onItem(sh.s.itemC.id)
            advanceUntilIdle()

            // A clean scan first: it resolves and the sheet opens over Item. Not `advanceUntilIdle()` — task
            // 7's AUTO_DISMISS_MS would fire and put the machine back on `Idle`.
            sh.scan(
                sh.s.itemD.tags
                    .first(),
            )
            advanceTimeBy(1_000)
            runCurrent()
            assertIs<ScanState.Resolved>(sh.g.pipeline.state.value)

            // Now a field on the screen underneath goes dirty and a SECOND tag arrives: 5.9 queues it behind
            // the sheet it interrupted, and the sheet is what explains the wait.
            vm.setTagDraft("half")
            advanceTimeBy(1_000)
            runCurrent()
            sh.scan(
                sh.s.itemA.tags
                    .first(),
            )
            advanceTimeBy(1_000)
            runCurrent()

            val queued = assertIs<ScanState.Queued>(sh.g.pipeline.state.value)
            assertIs<ScanState.Resolved>(queued.resume, "the queue resumes into the sheet, not into this screen")
            assertFalse(
                vm.state.value.queued,
                "the sheet over this screen draws scan.queuedChip; a second node on that tag is the defect",
            )
        }

    @Test
    fun tapping_nfc_with_a_tag_typed_settles_the_draft_so_the_read_is_not_queued() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.onItem(sh.s.itemC.id)
            advanceUntilIdle()

            vm.setTagDraft("half")
            advanceUntilIdle()

            // Step 12 composes **Scan NFC tag** only while the field is blank, so this is the invariant in code
            // rather than a path a user can take — and `Linking` armed from a dirty context is the deadlock.
            vm.addTagByScan()
            advanceUntilIdle()

            assertIs<ScanState.Linking>(sh.g.pipeline.state.value)
            assertFalse(sh.g.graph.scanContext.value.dirty)
            assertEquals("", vm.state.value.tagDraft)
        }

    @Test
    fun opening_another_editor_discards_a_tag_being_typed() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()

            vm.setTagDraft("half")
            // Exactly one editor is open at a time, and each one nulls the others — the rule that keeps the three
            // arrangements of 4.5 exclusive. The cost is stated rather than hidden: the typed text is gone.
            vm.startEdit(ItemField.Name)
            advanceUntilIdle()

            assertEquals("", vm.state.value.tagDraft)
            assertEquals(ItemField.Name, vm.state.value.editing)
            assertTrue(vm.state.value.dirty, "the name draft is unsaved input in its place")
        }

    // --- `busy` belongs to the write that set it ---

    /**
     * `refresh()` is what `ON_RESUME` does, and it runs concurrently with every write on this screen. When its
     * reads failed, `applyError` cleared `busy` — the flag the *write* set — and **Trash** came back to life
     * under the banner while the `DELETE` was still open. A second hold then sent a second `DELETE`, which 404s,
     * and 6.7 turned that into `item.gone`: "That item is gone", about an item sitting in the trash, restorable.
     */
    @Test
    fun a_failed_background_read_does_not_re_arm_a_write_that_is_still_in_flight() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            // Held open: this is the window the second DELETE used to fit into.
            val delete = sh.g.server.gate("DELETE", "/inventories/${sh.inv}/items/${sh.s.itemC.id}")
            vm.trash()
            delete.arrived.await()
            runCurrent()
            assertTrue(vm.state.value.busy, "the DELETE holds the bar")

            // 503 and not a dropped connection: `retryOnExceptionIf` retries a GET, and this has to be the read
            // failing once. Both reads `refresh()` starts — the item and its children — get one.
            sh.g.server.fail("GET", "/inventories/${sh.inv}/items", 503, "unavailable", times = 2)
            vm.refresh()
            advanceUntilIdle()

            assertIs<TaldroError.Server>(vm.state.value.error, "the failed read is reported")
            assertTrue(vm.state.value.busy, "…and the write it did not belong to still holds Trash")

            // The damage, spelled out: a second hold under the banner sent a second DELETE, which 404s, and
            // 6.7 turned that into `item.gone` — for an item that is in the trash and restorable.
            vm.trash()
            advanceUntilIdle()
            assertEquals(
                1,
                sh.g.server.requests
                    .count { it.method == "DELETE" },
                "exactly one DELETE",
            )
            assertFalse(vm.state.value.gone)

            delete.release.complete(Unit)
            advanceUntilIdle()
            assertFalse(vm.state.value.busy, "the write's own tail is what clears it")
            assertTrue(vm.state.value.trashed, "…on the trashed variant, not on `item.gone`")
        }

    // --- a refusal the screen makes itself is never silent (6.7) ---

    /**
     * M4: `save()` dispatches to `saveProperty()` whenever a property row is open, and `dirty` stays true either
     * way, so a blank key left **Save** a live button that did nothing — no request, no message, no hairline,
     * and a Save / Cancel bar that never left. `saveTag` routes its local refusals to a field node; so does this.
     */
    @Test
    fun a_blank_property_key_lands_on_the_property_field_instead_of_doing_nothing() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.addProperty()
            vm.setPropertyValue("blue")
            vm.save()
            advanceUntilIdle()

            assertEquals(
                ItemViewModel.PROPERTY_NEEDS_A_KEY,
                vm.state.value.fieldErrors[ItemViewModel.PROPERTIES_FIELD],
            )
            assertEquals(emptyList(), sh.calls(), "and nothing was sent")
            assertFalse(vm.state.value.busy)
            assertEquals(
                "blue",
                vm.state.value.property
                    ?.value,
                "the row keeps what was typed",
            )
            assertTrue(vm.state.value.dirty)
        }

    /**
     * L9: `toIntOrNull() ?: 0` made a cleared field and a mistyped "12x" both mean zero, and PATCHed it. The
     * quantity the user was looking at was gone, with no validation message anywhere.
     */
    @Test
    fun a_quantity_draft_that_is_not_a_number_refuses_instead_of_patching_zero() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            val before =
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .quantity
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Quantity)
            vm.setDraft("")
            vm.save()
            advanceUntilIdle()

            assertEquals(ItemViewModel.QUANTITY_NEEDS_A_NUMBER, vm.state.value.fieldErrors["quantity"])
            assertEquals(ItemField.Quantity, vm.state.value.editing, "the editor stays open on the draft")

            vm.setDraft("12x")
            vm.save()
            advanceUntilIdle()

            assertEquals(ItemViewModel.QUANTITY_NEEDS_A_NUMBER, vm.state.value.fieldErrors["quantity"])
            assertEquals(emptyList(), sh.calls(), "neither draft reached the server")
            assertEquals(
                before,
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .quantity,
            )

            vm.setDraft(" 7 ")
            vm.save()
            advanceUntilIdle()

            assertEquals(emptyMap(), vm.state.value.fieldErrors)
            assertEquals(
                7,
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .quantity,
            )
        }

    /** The stepper reads the same draft, so it drew its zero from the same place. */
    @Test
    fun stepping_an_unparseable_quantity_keeps_what_was_typed_and_an_empty_field_steps_from_zero() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()

            vm.startEdit(ItemField.Quantity)
            vm.setDraft("12x")
            vm.stepQuantity(1)
            assertEquals("12x", vm.state.value.draft, "stepping must not silently replace typed text with 1")

            vm.setDraft("")
            vm.stepQuantity(1)
            assertEquals("1", vm.state.value.draft, "an empty box is a zero, and + on it is one")
        }

    // --- ItemField.Description: the only untrimmed field, and the only clear-as-"" (T1) ---

    /**
     * `name` is trimmed on the way out and `description` deliberately is not: a description is prose, and its
     * own leading blank line or trailing space is the user's. Nothing anywhere exercised this field.
     */
    @Test
    fun a_description_is_saved_exactly_as_typed_and_never_trimmed() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Description)
            vm.setDraft("  two spaces in front, and a trailing one  ")
            vm.save()
            advanceUntilIdle()

            val patch =
                sh.g.server.requests
                    .patches()
                    .single()
            assertEquals(setOf("description"), patch.body!!.jsonObject.keys, "one PATCH, carrying only this field")
            assertEquals(
                "  two spaces in front, and a trailing one  ",
                patch.body.jsonObject["description"]!!.jsonPrimitiveContent(),
            )
            assertEquals(
                "  two spaces in front, and a trailing one  ",
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .description,
            )
            assertNull(vm.state.value.editing)
        }

    /**
     * The tri-state of 4.5 and `PatchBody`, on the one field that can exercise all three: **clearing** a
     * description sends `"description": ""` — an explicit empty string that the server stores — and never an
     * explicit `null` (which means "no change" to no one) nor an omitted key (which would leave the old text).
     * Every other field on this screen is either non-nullable or never cleared, so this is the only path in the
     * app where a wrong answer here is visible at all.
     */
    @Test
    fun clearing_a_description_sends_an_explicit_empty_string_and_not_a_null_or_an_omission() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            vm.startEdit(ItemField.Description)
            vm.setDraft("something to erase")
            vm.save()
            advanceUntilIdle()
            sh.g.server.clearRequests()

            vm.startEdit(ItemField.Description)
            assertEquals("something to erase", vm.state.value.draft, "the editor opens on the stored value")
            vm.setDraft("")
            vm.save()
            advanceUntilIdle()

            val body =
                sh.g.server.requests
                    .patches()
                    .single()
                    .body!!
                    .jsonObject
            assertEquals(setOf("description"), body.keys, "the key is present, not omitted")
            assertEquals(JsonPrimitive(""), body["description"], "and it is \"\", not null")
            assertEquals(
                "",
                sh.g.server
                    .item(sh.inv, sh.s.itemC.id)!!
                    .description,
            )
            assertEquals(
                "",
                vm.state.value.item
                    ?.description,
            )
        }

    /** 6.7 on the third field: a 422 naming `description` has a node, so it never reaches the banner. */
    @Test
    fun a_refused_description_lands_on_its_own_field_node() =
        runTest {
            val sh = shelf()
            val vm = sh.item(sh.s.itemC.id)
            advanceUntilIdle()
            sh.g.server.fail(
                method = "PATCH",
                pathPrefix = "/inventories/${sh.inv}/items/${sh.s.itemC.id}",
                status = 422,
                code = "validation_failed",
                details =
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("field", "description")
                                put("message", "must be at most 4096 characters")
                            },
                        )
                    },
            )

            vm.startEdit(ItemField.Description)
            vm.setDraft("x".repeat(4_097))
            vm.save()
            advanceUntilIdle()

            assertEquals("must be at most 4096 characters", vm.state.value.fieldErrors["description"])
            assertNull(vm.state.value.error)
            assertEquals(ItemField.Description, vm.state.value.editing, "the refusal leaves the editor open")
            assertFalse(vm.state.value.busy)
        }
}

/** `JsonPrimitive.content` without importing the class into every assertion. */
private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveContent(): String =
    (this as kotlinx.serialization.json.JsonPrimitive).content
