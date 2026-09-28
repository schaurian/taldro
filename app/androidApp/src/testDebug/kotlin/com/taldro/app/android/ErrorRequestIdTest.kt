package com.taldro.app.android

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.components.ErrorLine
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime

/**
 * #168, parity rows T7 and E1: the API's `request_id` on every error surface, which is the only string on the
 * screen that ties a failure somebody is looking at to a line in the pod log.
 *
 * Asserted through the TWO shared composables and never per screen. `ErrorBanner` is the banner of Home, a
 * Place, Item, the draft form, the Stow panel, the resolve sheet, Threads and Plan -- and of a plan refusal,
 * which the web renders through `PlanNotice` with the id on it, so both halves of the web's pair keep the id
 * here too. `ErrorLine` is the error line of Trash, Members, Settings and the Hub. A screen that composes
 * either gets the node; one that does not could not be given it by a test.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class ErrorRequestIdTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(content: @Composable () -> Unit) {
        compose.setContent { TaldroTheme { content() } }
    }

    private fun banner(error: TaldroError) =
        show {
            ErrorBanner(
                error = error,
                tag = Tags.HOME_ERROR,
                codeTag = Tags.HOME_ERROR_CODE,
                retryTag = Tags.HOME_ERROR_RETRY,
                onRetry = {},
            )
        }

    private fun line(error: TaldroError) =
        show {
            ErrorLine(error = error, tag = Tags.TRASH_ERROR, codeTag = Tags.TRASH_ERROR_CODE)
        }

    /**
     * **The rule.** A refusal that carried a `request_id` shows it, verbatim, under the message and the code.
     * Mutation MRID1: drop `ErrorRequestId(error.requestId, tag)` from `ErrorBanner` -> RED here.
     */
    @Test
    fun a_banner_shows_the_request_id_the_refusal_carried() {
        banner(TaldroError.Server(500, "Something went wrong", "req_01JB8QF2"))

        compose.onNodeWithText("Something went wrong").assertIsDisplayed()
        compose.onNodeWithTag(Tags.HOME_ERROR_CODE).assertTextEquals("internal")
        compose.onNodeWithTag(Tags.requestIdOf(Tags.HOME_ERROR)).assertTextEquals("req_01JB8QF2").assertIsDisplayed()
    }

    /**
     * And one without an id shows NOTHING where it would be -- no empty monospace line. `Overflow` is one of
     * the arms the app makes for itself, which never came from a response and has no handle to offer.
     * Mutation MRID2: render the id unconditionally -> RED here.
     */
    @Test
    fun a_banner_without_a_request_id_shows_nothing_where_it_would_be() {
        banner(TaldroError.Overflow)

        compose.onNodeWithTag(Tags.HOME_ERROR_CODE).assertTextEquals("overflow")
        compose.onNodeWithTag(Tags.requestIdOf(Tags.HOME_ERROR)).assertDoesNotExist()
    }

    /**
     * A plan refusal is an explanation rather than a fault, and still an ops handle: the web renders it through
     * `PlanNotice`, with the id on it. Both halves of the web's pair keep it here.
     */
    @Test
    fun a_plan_refusal_carries_its_request_id_too() {
        banner(
            TaldroError.PlanRefused(
                PlanRefusal(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000, seats = null),
                403,
                "the API said this",
                "req_plan_7",
            ),
        )

        compose.onNodeWithTag(Tags.requestIdOf(Tags.HOME_ERROR)).assertTextEquals("req_plan_7").assertIsDisplayed()
    }

    /**
     * The other shared surface: Trash, Members, Settings and the Hub.
     * Mutation MRID3: drop `ErrorRequestId(error.requestId, tag)` from `ErrorLine` -> RED here.
     */
    @Test
    fun an_error_line_shows_the_request_id_the_refusal_carried() {
        line(TaldroError.NotTrashed(409, "That is already gone", "req_trash_3"))

        compose.onNodeWithTag(Tags.TRASH_ERROR_CODE).assertTextEquals("not_trashed")
        compose.onNodeWithTag(Tags.requestIdOf(Tags.TRASH_ERROR)).assertTextEquals("req_trash_3").assertIsDisplayed()
    }

    /** And the same silence where there is no id to show. */
    @Test
    fun an_error_line_without_a_request_id_shows_nothing_where_it_would_be() {
        line(TaldroError.Refused("You can only view this inventory"))

        compose.onNodeWithTag(Tags.TRASH_ERROR_CODE).assertTextEquals("refused")
        compose.onNodeWithTag(Tags.requestIdOf(Tags.TRASH_ERROR)).assertDoesNotExist()
    }
}
