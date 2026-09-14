package com.taldro.app.vm

import com.taldro.app.job.RefusalReason
import com.taldro.app.net.TaldroError
import com.taldro.app.tape.RowStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The sheet's banner, from the row's status. A refusal is an ANSWER, and the sheet never showed one: the
 * model's error was built from `RowStatus.Failed` alone, so a create the server answered 409 `tag_taken` —
 * which is what a trashed hit carrying three tags gets when a live item already holds one of them — left the
 * person with no banner, no explanation, and a **Create** button latched dead until the 8 s auto-dismiss threw
 * the name they had typed away.
 */
class SheetBannerTest {
    private val boom = TaldroError.Server(status = 500, message = "internal", requestId = "r1")

    @Test
    fun aFailureIsStillTheErrorItAlwaysWas() {
        assertEquals(boom, sheetBannerError(RowStatus.Failed(boom, retryable = true)))
    }

    @Test
    fun aRefusalReachesTheSheetInsteadOfVanishing() {
        val refused = RowStatus.Refused(RefusalReason.TagTaken("item-7"))
        val error = sheetBannerError(refused)
        assertTrue(error != null, "a refusal the sheet cannot show is a refusal the person is never told about")
        assertEquals("tag_taken", error.code)
    }

    /** The banner names the thing the tag is on, when the index knows it, rather than quoting an id. */
    @Test
    fun aTakenTagNamesItsHolder() {
        val refused = RowStatus.Refused(RefusalReason.TagTaken("item-7"))
        assertEquals(
            "That tag is already on Drill",
            sheetBannerError(refused) { id -> if (id == "item-7") "Drill" else null }!!.message,
        )
        assertEquals(
            "That tag is already on another item",
            sheetBannerError(refused) { null }!!.message,
            "an id is not something to put in front of a reader",
        )
    }

    @Test
    fun everyRefusalReasonSaysSomething() {
        val reasons =
            listOf(
                RefusalReason.Self,
                RefusalReason.AlreadyThere,
                RefusalReason.Cycle,
                RefusalReason.Viewer,
                RefusalReason.Foreign(emptyList()),
                RefusalReason.TagTaken("x"),
            )
        reasons.forEach { reason ->
            val error = sheetBannerError(RowStatus.Refused(reason))
            assertTrue(error != null && error.message.isNotBlank(), "no words for $reason")
        }
    }

    @Test
    fun anUnfinishedOrHappyRowRaisesNothing() {
        listOf(RowStatus.Pending, RowStatus.Done, RowStatus.Undoing, RowStatus.Undone, null).forEach { status ->
            assertNull(sheetBannerError(status), "$status is not something to put a banner up for")
        }
    }
}
