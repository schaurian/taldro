package com.taldro.app.vm

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.auth.SessionNotice
import com.taldro.app.fake.EXPORTED_AT
import com.taldro.app.fake.FIXTURE_ITEMS
import com.taldro.app.fake.FakeArchives
import com.taldro.app.fake.FakeTaldroServer
import com.taldro.app.fake.SOURCE_INVENTORY
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.fieldDetails
import com.taldro.app.fake.fixtureEntries
import com.taldro.app.fake.importSummaryJson
import com.taldro.app.fake.manifestOf
import com.taldro.app.net.FieldError
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ExportArchives
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.FilePicker
import com.taldro.app.platform.RecordingSource
import com.taldro.app.platform.ZIP_MIME
import com.taldro.app.repo.ExportProblem
import com.taldro.app.repo.PendingPhotos
import com.taldro.app.repo.PhotoReason
import com.taldro.app.repo.PhotoTally
import com.taldro.app.ui.screens.noticeText
import com.taldro.app.ui.text.ImportCopy
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InventoriesImportTest {
    private val path = "/inventories/import"
    private val summary =
        "Imported Restored: 3 items, 2 of 2 photos. 1 photo belongs to an item in the trash and was not brought across."

    private class FakePicker(
        private val handle: FileHandle?,
    ) : FilePicker {
        var askedFor: String? = null
        var opened = 0

        override suspend fun open(mimeType: String): FileHandle? {
            askedFor = mimeType
            opened += 1
            return handle
        }
    }

    /** The server once the import has run: `Restored`, the fixture's A, B and D live and C in the trash. */
    private class Made(
        val owner: FakeTaldroServer.FakeUser,
        val inventory: InventorySummary,
        val a: ItemDto,
        val b: ItemDto,
        val c: ItemDto,
        val d: ItemDto,
    ) {
        val ids: Map<String, String> get() = mapOf("arc-a" to a.id, "arc-b" to b.id, "arc-c" to c.id, "arc-d" to d.id)

        fun record(
            user: String = owner.id,
            exportedAt: String = EXPORTED_AT,
        ) = PendingPhotos(user, inventory.id, SOURCE_INVENTORY, exportedAt, mapOf("arc-a" to a.id, "arc-d" to d.id))
    }

    private suspend fun made(
        g: TestGraph,
        aHasPhoto: Boolean = false,
    ): Made {
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        val inventory = g.server.addInventory("Restored", owner)
        val a = g.server.addItem(inventory.id, "Box", withImage = aHasPhoto)
        val b = g.server.addItem(inventory.id, "Lamp")
        val c = g.server.addItem(inventory.id, "Old chair")
        g.server.trashItem(inventory.id, c.id)
        val d = g.server.addItem(inventory.id, "Kettle")
        g.signedIn(owner, home.id)
        val m = Made(owner, inventory, a, b, c, d)
        g.server.respond("POST", path, 201, importSummaryJson(inventory.id, "Restored", 3, 0, 1, ids = m.ids))
        return m
    }

    private fun TestScope.vm(
        g: TestGraph,
        archives: ExportArchives = FakeArchives(fixtureEntries()),
    ): InventoriesViewModel {
        val vm =
            InventoriesViewModel(
                g.session,
                g.graph.inventories,
                g.active,
                g.graph.imports,
                pendingPhotos = g.pending,
                archives = archives,
                scope = g.scope,
            )
        advanceUntilIdle()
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

    /** Every item id that received a PATCH, refused ones included, in order. */
    private fun patched(g: TestGraph): List<String> =
        g.server
            .calls()
            .filter { it.startsWith("PATCH ") }
            .map { it.substringAfterLast('/') }

    private fun tally(arrived: Long) =
        PhotoTally(2, arrived, PhotoReason.entries.associateWith { if (it == PhotoReason.TRASHED) 1L else 0L })

    /** MUST-RUN (A1). No request carries a photograph: the import is the manifest, each photograph its own PATCH. */
    @Test
    fun theImportSendsTheManifestAloneThenEachPhoto() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            val vm = vm(g)
            val seen = events(g, vm)
            val picker = FakePicker(RecordingSource(ByteArray(8)))

            vm.chooseImportFile(picker)
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(ZIP_MIME, picker.askedFor)
            val sent = g.server.lastRequest("POST", path)
            assertContentEquals(
                FakeArchives.zipOf(manifestOf(FIXTURE_ITEMS)),
                sent.bodyBytes,
                "inventory.json alone, never the file",
            )
            assertEquals(listOf(m.a.id, m.d.id), patched(g))
            assertEquals(SessionNotice.Imported("Restored", 3, tally(2)), g.session.notice.value)
            assertEquals(summary, noticeText(g.session.notice.value))
            assertEquals(m.inventory.id, g.active.id, "the new inventory is the active one")
            assertTrue(seen.contains(InventoriesEvent.Selected), "and the screen closes onto it")
            assertNull(g.pending.read(m.owner.id), "a finished run leaves no record")
            g.close()
        }

    @Test
    fun nothingIsUploadedUntilTheChosenFileIsConfirmed() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()

            assertEquals("home-2026-09-18.zip", vm.uiState.value.importFile)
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
            made(g)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(null))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertFalse(vm.uiState.value.importBusy)
            assertNull(vm.uiState.value.importFile)
            assertEquals(0, g.server.count("POST", path))
            g.close()
        }

    @Test
    fun aFileThatIsNotAnExportIsRefusedBeforeAnyRequest() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val archives = FakeArchives(listOf("hello.txt" to "hi".encodeToByteArray()))
            val vm = vm(g, archives)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(ImportCopy.refusal(ExportProblem.NOT_AN_EXPORT), vm.uiState.value.importError)
            assertEquals(0, g.server.count("POST", path), "the cooldown was not spent on an impossible file")
            assertTrue(archives.readers.single().closed, "and the picked file is released")
            g.close()
        }

    @Test
    fun aFailureIsOneSentenceAndNothingIsSelected() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val details = fieldDetails("format" to "x")
            g.server.fail("POST", path, status = 422, code = "validation_failed", message = "bad", details = details)
            val vm = vm(g)
            val seen = events(g, vm)
            val before = g.active.id

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(
                ImportCopy.failure(TaldroError.Validation(listOf(FieldError("format", "x")), 422, "bad", null)),
                vm.uiState.value.importError,
            )
            assertFalse(vm.uiState.value.importBusy)
            assertEquals(before, g.active.id, "a failed import selects nothing")
            assertFalse(seen.contains(InventoriesEvent.Selected))
            assertEquals(emptyList<String>(), patched(g))
            g.close()
        }

    /** MUST-RUN (A4). A pause is the case the record exists for; Continue resumes without asking for the file. */
    @Test
    fun aPauseKeepsTheRecordAndContinueFinishesTheRun() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.server.failNetwork("PATCH", "/inventories/${m.inventory.id}/items/${m.d.id}", times = 3)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.photosPaused)
            assertEquals(ImportCopy.paused(1, 2), vm.uiState.value.importStatus)
            assertNotNull(g.pending.read(m.owner.id), "a pause keeps the way back")

            val again = FakePicker(null)
            vm.continuePhotos(again)
            advanceUntilIdle()

            assertEquals(0, again.opened, "the archive stayed open: Continue asks for nothing")
            assertEquals(summary, noticeText(g.session.notice.value))
            assertEquals(1, patched(g).count { it == m.a.id }, "what arrived is never sent twice")
            assertNull(g.pending.read(m.owner.id))
            g.close()
        }

    @Test
    fun aRecordFromAnEarlierRunIsOfferedAndContinueSkipsWhatArrived() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g, aHasPhoto = true)
            g.pending.write(m.record())
            val vm = vm(g)
            assertEquals("Restored", vm.uiState.value.pendingName)

            val picker = FakePicker(RecordingSource(ByteArray(8)))
            vm.continuePhotos(picker)
            advanceUntilIdle()

            assertEquals(1, picker.opened, "after a restart, Continue asks for the same file")
            assertEquals(listOf(m.d.id), patched(g))
            assertEquals(0, g.server.count("POST", path), "a resume is not a second import")
            assertEquals(summary, noticeText(g.session.notice.value))
            assertNull(g.pending.read(m.owner.id))
            g.close()
        }

    @Test
    fun aDifferentFileIsRefusedForAResumeAndNothingIsSent() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.pending.write(m.record(exportedAt = "2026-01-01T00:00:00Z"))
            val vm = vm(g)

            vm.continuePhotos(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()

            assertEquals(ImportCopy.wrongFile("Restored"), vm.uiState.value.importError)
            assertEquals(emptyList<String>(), patched(g))
            assertNotNull(g.pending.read(m.owner.id), "a wrong file is a retry, not a reason to forget")
            g.close()
        }

    @Test
    fun anotherPersonsRecordIsNotOffered() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.pending.write(m.record(user = "someone-else"))
            val vm = vm(g)
            assertNull(vm.uiState.value.pendingName)
            g.close()
        }

    @Test
    fun aForbiddenStopsTheRunSaysSoAndForgetsIt() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val m = made(g)
            g.server.fail("PATCH", "/inventories/${m.inventory.id}/items/${m.a.id}", status = 403, code = "forbidden")
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertEquals(ImportCopy.stoppedNoAccess("Restored"), vm.uiState.value.importError)
            assertEquals(listOf(m.a.id), patched(g))
            assertNull(g.pending.read(m.owner.id))
            g.close()
        }

    @Test
    fun theStatusLineSaysWhatIsHappeningWhileTheImportRuns() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            made(g)
            val gate = g.server.gate("POST", path, exact = true)
            val vm = vm(g)

            vm.chooseImportFile(FakePicker(RecordingSource(ByteArray(8))))
            advanceUntilIdle()
            vm.importInventory()
            advanceUntilIdle()

            assertTrue(vm.uiState.value.importBusy)
            assertEquals(ImportCopy.WORKING, vm.uiState.value.importStatus)
            gate.release.complete(Unit)
            advanceUntilIdle()
            assertFalse(vm.uiState.value.importBusy)
            g.close()
        }
}
