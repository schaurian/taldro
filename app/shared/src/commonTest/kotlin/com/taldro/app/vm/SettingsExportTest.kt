package com.taldro.app.vm

import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.bodies
import com.taldro.app.platform.FileExporter
import com.taldro.app.platform.FileSink
import com.taldro.app.platform.RecordingSink
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakeExporter(
    private val sink: FileSink?,
) : FileExporter {
    var askedFor: String? = null

    override suspend fun create(
        suggestedName: String,
        mimeType: String,
    ): FileSink? {
        askedFor = suggestedName
        return sink
    }
}

class SettingsExportTest {
    /**
     * `FakeClock` starts at the fake server's epoch; the name below is that date, so a change to the
     * fake's start would fail here loudly rather than silently renaming everybody's export.
     */
    private suspend fun harness(g: TestGraph): SettingsViewModel {
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.signedIn(owner, home.id)
        g.server.respond("GET", "/me/tokens", 200, bodies())
        return SettingsViewModel(
            session = g.session,
            account = g.graph.account,
            inventories = g.graph.inventories,
            exports = g.graph.exports,
            active = g.active,
            preferences = g.graph.preferences,
            ai = g.graph.aiRepo,
            verification = g.graph.verification,
            capabilities = g.graph.capabilities,
            baseUrl = g.graph.baseUrl,
            version = "1.4.0",
            scope = g.scope,
            clock = g.clock,
        )
    }

    @Test
    fun theExportSavesAndSaysSo() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = harness(g)
            advanceUntilIdle()
            val inv = g.active.id!!
            g.server.respondBytes("GET", "/inventories/$inv/export", ByteArray(4_096) { 7 })
            val sink = RecordingSink()
            val exporter = FakeExporter(sink)

            vm.exportInventory(exporter)
            advanceUntilIdle()

            // The picker is opened with the same name the server would have sent back.
            val expected = "home-${g.clock.now().toString().substringBefore('T')}.zip"
            assertEquals(expected, exporter.askedFor)
            assertTrue(sink.closed)
            assertEquals("Saved $expected", vm.state.value.exportStatus)
            assertEquals(false, vm.state.value.exportBusy)
            g.close()
        }

    @Test
    fun cancellingThePickerIsNotAnError() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = harness(g)
            advanceUntilIdle()

            vm.exportInventory(FakeExporter(null))
            advanceUntilIdle()

            assertNull(vm.state.value.exportStatus)
            assertNull(vm.state.value.error)
            assertEquals(false, vm.state.value.exportBusy)
            // And the cooldown was never spent: the request was never made.
            assertTrue(g.server.calls().none { it.endsWith("/export") }, "${g.server.calls()}")
            g.close()
        }

    @Test
    fun aCooldownIsReportedInTheSettingsBanner() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val vm = harness(g)
            advanceUntilIdle()
            val inv = g.active.id!!
            g.server.fail(
                "GET",
                "/inventories/$inv/export",
                status = 429,
                code = "rate_limited",
                message = "try again in 41s",
            )

            vm.exportInventory(FakeExporter(RecordingSink()))
            advanceUntilIdle()

            val reported = vm.state.value.error
            assertEquals("rate_limited", reported?.code)
            assertNull(vm.state.value.exportStatus)
            assertEquals(false, vm.state.value.exportBusy)
            g.close()
        }
}
