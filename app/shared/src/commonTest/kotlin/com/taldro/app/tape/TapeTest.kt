package com.taldro.app.tape

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.fake.FakeClock
import com.taldro.app.job.JobKind
import com.taldro.app.job.RefusalReason
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.TaldroError
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class TapeTest {
    private val scheduler = TestCoroutineScheduler()
    private val dispatcher = StandardTestDispatcher(scheduler)
    private val clock = FakeClock()
    private val active = ActiveInventory()

    private fun tape() = Tape(dispatcher = dispatcher, clock = clock, activeInventory = active)

    private fun done(
        label: String,
        effects: List<RowEffect>,
    ) = RowOutcome(RowStatus.Done, effects, label, effects.itemId(), null)

    private fun List<RowEffect>.itemId(): String? =
        when (val first = firstOrNull()) {
            is RowEffect.Moved -> first.itemId
            is RowEffect.Created -> first.itemId
            is RowEffect.Restored -> first.itemId
            is RowEffect.Linked -> first.itemId
            is RowEffect.Quantity -> first.itemId
            null -> null
        }

    @Test
    fun begin_inserts_a_pending_row_at_the_top_before_any_call() =
        runTest(dispatcher) {
            val tape = tape()
            val first = tape.begin("e2e-item-a", JobRef.Restore("i1"), "e2e item A", null)
            clock.advance(1.seconds)
            val second = tape.begin("e2e-item-c", JobRef.Restore("i2"), "e2e item C", "/thumb")
            val rows = tape.rows.value
            assertEquals(listOf(second, first), rows.map { it.id }, "newest first")
            assertEquals(RowStatus.Pending, rows[0].status)
            assertTrue(rows[0].effects.isEmpty())
            assertEquals("e2e-item-c", rows[0].tag)
            assertEquals("/thumb", rows[0].thumbUrl)
            assertNull(rows[0].itemId)
            assertEquals(clock.now(), rows[0].at)
            assertEquals(RowId(1), first)
            assertEquals(RowId(2), second)
        }

    @Test
    fun finish_overwrites_the_projection_and_stores_the_effects() =
        runTest(dispatcher) {
            val tape = tape()
            val row = tape.begin("e2e-new", JobRef.Create("Untitled", "box"), "e2e-new", null)
            tape.finish(row, done("Untitled", listOf(RowEffect.Created("i9"))))
            val stored = tape.rows.value.single()
            assertEquals(RowStatus.Done, stored.status)
            assertEquals(listOf(RowEffect.Created("i9")), stored.effects)
            assertEquals("Untitled", stored.label)
            assertEquals("i9", stored.itemId)
            tape.rename(row, "Drill")
            assertEquals(
                "Drill",
                tape.rows.value
                    .single()
                    .label,
            )
        }

    @Test
    fun sessions_group_rows_and_the_count_is_per_session() =
        runTest(dispatcher) {
            val tape = tape()
            val first = tape.beginSession()
            val a = tape.begin("a", JobRef.Restore("i1"), "a", null)
            val b = tape.begin("b", JobRef.Restore("i2"), "b", null)
            tape.finish(a, done("a", listOf(RowEffect.Restored("i1", null))))
            tape.finish(b, RowOutcome(RowStatus.Refused(RefusalReason.Self), emptyList(), "b", null, null))
            assertEquals(
                1,
                tape.rows.value
                    .filter { it.session == first }
                    .countingRows(),
            )

            val second = tape.beginSession()
            assertEquals(second, tape.currentSession.value)
            val c = tape.begin("c", JobRef.Restore("i3"), "c", null)
            assertEquals(
                0,
                tape.rows.value
                    .filter { it.session == second }
                    .countingRows(),
            )
            tape.finish(c, done("c", listOf(RowEffect.Restored("i3", null))))
            assertEquals(
                1,
                tape.rows.value
                    .filter { it.session == second }
                    .countingRows(),
            )
            assertEquals(
                listOf(c),
                tape.rows.value
                    .filter { it.session == second }
                    .map { it.id },
            )
            assertEquals(2, tape.rows.value.countingRows(), "the strip counts the whole Tape")
        }

    @Test
    fun an_undo_counts_out_only_when_the_server_has_answered() =
        runTest(dispatcher) {
            val tape = tape()
            tape.beginSession()
            val row = tape.begin("a", JobRef.Restore("i1"), "a", null)
            tape.finish(row, done("a", listOf(RowEffect.Restored("i1", null))))
            assertEquals(1, tape.rows.value.countingRows())
            tape.beginUndo(row)
            assertEquals(
                RowStatus.Undoing,
                tape.rows.value
                    .single()
                    .status,
            )
            assertEquals(1, tape.rows.value.countingRows(), "Undoing still counts")
            tape.finishUndo(row, RowStatus.Undone)
            assertEquals(0, tape.rows.value.countingRows())
            tape.finishUndo(row, RowStatus.UndoFailed(TaldroError.Overflow, retryable = true, undone = 0))
            assertEquals(0, tape.rows.value.countingRows(), "UndoFailed counts out conservatively")
        }

    @Test
    fun restart_and_begin_undo_only_move_the_statuses_they_are_allowed_to() =
        runTest(dispatcher) {
            val tape = tape()
            val row = tape.begin("a", JobRef.Restore("i1"), "a", null)
            tape.restart(row)
            assertEquals(
                RowStatus.Pending,
                tape.rows.value
                    .single()
                    .status,
                "Pending is left alone",
            )
            tape.beginUndo(row)
            assertEquals(
                RowStatus.Pending,
                tape.rows.value
                    .single()
                    .status,
                "a Pending row cannot be undone",
            )

            val effects = listOf(RowEffect.Moved("i1", null, "box"))
            tape.finish(row, RowOutcome(RowStatus.Failed(TaldroError.Overflow, true), effects, "a", "i1", null))
            tape.restart(row)
            val restarted = tape.rows.value.single()
            assertEquals(RowStatus.Pending, restarted.status)
            assertEquals(effects, restarted.effects, "effects and label survive until the next finish")
            assertEquals("i1", restarted.itemId)

            tape.finish(row, done("a", effects))
            tape.beginUndo(row)
            assertEquals(
                RowStatus.Undoing,
                tape.rows.value
                    .single()
                    .status,
            )
            tape.finishUndo(row, RowStatus.UndoFailed(TaldroError.Overflow, retryable = true, undone = 1))
            tape.beginUndo(row)
            assertEquals(
                RowStatus.Undoing,
                tape.rows.value
                    .single()
                    .status,
                "a retryable UndoFailed may resume",
            )
        }

    @Test
    fun rows_of_a_session_is_a_flow_and_clear_empties_the_tape() =
        runTest(dispatcher) {
            val tape = tape()
            val session = tape.beginSession()
            tape.begin("a", JobRef.Restore("i1"), "a", null)
            assertEquals(1, tape.rowsOf(session).first().size)
            tape.clear()
            assertTrue(tape.rows.value.isEmpty())
            assertEquals(SessionId.PENDING, tape.currentSession.value)
        }

    @Test
    fun the_row_records_the_active_inventory() =
        runTest(dispatcher) {
            val tape = tape()
            val row = tape.begin("a", JobRef.Restore("i1"), "a", null)
            assertEquals(
                "",
                tape.rows.value
                    .single { it.id == row }
                    .inventoryId,
                "no inventory selected yet",
            )
            assertIs<JobRef.Restore>(
                tape.rows.value
                    .single()
                    .job,
            )
            assertEquals(
                JobKind.Restore,
                tape.rows.value
                    .single()
                    .job.kind,
            )
        }
}
