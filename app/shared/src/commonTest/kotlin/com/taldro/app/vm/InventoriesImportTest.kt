package com.taldro.app.vm

import com.taldro.app.auth.SessionNotice
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.fieldDetails
import com.taldro.app.fake.importSummaryJson
import com.taldro.app.fake.user
import com.taldro.app.net.FieldError
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.FilePicker
import com.taldro.app.platform.RecordingSource
import com.taldro.app.platform.ZIP_MIME
import com.taldro.app.ui.screens.noticeText
import com.taldro.app.ui.text.ImportCopy
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class InventoriesImportTest {
    private val base = "https://staging.api.taldro.com"
    private val path = "/inventories/import"

    private class FakePicker(
        private val handle: FileHandle?,
    ) : FilePicker {
        var askedFor: String? = null

        override suspend fun open(mimeType: String): FileHandle? {
            askedFor = mimeType
            return handle
        }
    }

    private suspend fun TestScope.harness(g: TestGraph): InventoriesViewModel {
        g.server.respond("GET", "/inventories", 200, JsonArray(emptyList()))
        g.session.signIn(base, "tal_new", user("u1", "a@example.com"))
        val vm = InventoriesViewModel(g.session, g.graph.inventories, g.active, g.graph.imports, scope = g.scope)
        advanceUntilIdle()
        return vm
    }

    /** `events` has no replay, so a test that wants them collects them. */
    private fun events(
        g: TestGraph,
        vm: InventoriesViewModel,
    ): List<InventoriesEvent> {
        val seen = mutableListOf<InventoriesEvent>()
        g.scope.launch { vm.events.collect { seen += it } }
        return seen
    }

    @Test
    fun theImportSendsTheChosenFileAndSelectsWhatItMade() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", path, 201, importSummaryJson("inv-new", "Restored", 12, 3, 1))
            val vm = harness(g)
            val seen = events(g, vm)
            val picker = FakePicker(RecordingSource(ByteArray(8)))

            vm.chooseImportFile(picker)
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(ZIP_MIME, picker.askedFor, "the picker is asked for a zip, not for anything")
            assertEquals(ImportCopy.done("Restored", 12, 3), vm.uiState.value.importStatus)
            assertEquals(null, vm.uiState.value.importError)
            assertFalse(vm.uiState.value.importBusy)
            assertEquals("inv-new", g.active.id, "the new inventory is the active one")
            assertTrue(seen.contains(InventoriesEvent.Selected), "and the screen closes onto it")
            // Which is why the sentence travels: this screen is gone by the time anyone could read it.
            assertEquals(
                SessionNotice.Imported("Restored", 12, 3),
                g.session.notice.value,
                "the sentence is said on the screen the import opened",
            )
            assertEquals(ImportCopy.done("Restored", 12, 3), noticeText(g.session.notice.value))
            g.close()
        }

    /**
     * The must-run rule of this screen: **choosing is not importing.** The first tap opens a conversation
     * with the person and sends nothing -- the request spends a 60 s per-user cooldown, and spending it on
     * somebody who has not yet said "this file" locks them out for a minute for nothing.
     */
    @Test
    fun nothingIsUploadedUntilTheChosenFileIsConfirmed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", path, 201, importSummaryJson("inv-new", "Restored", 1, 0, 0))
            val vm = harness(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()

            assertEquals("home-2026-09-18.zip", vm.uiState.value.importFile, "the file is named before it is sent")
            assertEquals(0, g.server.count("POST", path), "choosing a file uploads nothing")

            vm.importInventory()
            advanceUntilIdle()

            assertEquals(1, g.server.count("POST", path), "and confirming it uploads it once")
            g.close()
        }

    @Test
    fun cancellingThePickerCostsNothingAndAStaleConfirmSendsNothing() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = harness(g)

            vm.chooseImportFile(FakePicker(null))
            advanceUntilIdle()
            // The tap a disabled button is supposed to prevent. The view model refuses it anyway.
            vm.importInventory()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.importBusy)
            assertEquals(null, vm.uiState.value.importFile)
            assertEquals(null, vm.uiState.value.importError)
            assertEquals(0, g.server.count("POST", path), "no request was made")
            g.close()
        }

    @Test
    fun aFailureIsOneSentenceAndNothingIsSelected() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.server.fail(
                "POST",
                path,
                status = 422,
                code = "validation_failed",
                message = "bad",
                details = fieldDetails("format" to "x"),
            )
            val vm = harness(g)
            val seen = events(g, vm)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(
                ImportCopy.failure(TaldroError.Validation(listOf(FieldError("format", "x")), 422, "bad", null)),
                vm.uiState.value.importError,
            )
            assertEquals(null, vm.uiState.value.importStatus)
            assertFalse(vm.uiState.value.importBusy, "the screen is usable again: a failure is not a spinner")
            assertEquals(null, g.active.id, "a failed import selects nothing")
            assertEquals(null, g.session.notice.value, "and announces nothing")
            assertFalse(seen.contains(InventoriesEvent.Selected))
            g.close()
        }

    @Test
    fun theStatusLineSaysWhatIsHappeningWhileItRuns() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            g.server.respond("POST", path, 201, importSummaryJson("inv-new", "Restored", 1, 0, 0))
            val gate = g.server.gate("POST", path, exact = true)
            val vm = harness(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.importBusy, "the button says Importing… while the archive is going up")
            assertEquals(ImportCopy.WORKING, vm.uiState.value.importStatus)

            gate.release.complete(Unit)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.importBusy)
            g.close()
        }
}
