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
}

/** `JsonPrimitive.content` without importing the class into every assertion. */
private fun kotlinx.serialization.json.JsonElement.jsonPrimitiveContent(): String =
    (this as kotlinx.serialization.json.JsonPrimitive).content
