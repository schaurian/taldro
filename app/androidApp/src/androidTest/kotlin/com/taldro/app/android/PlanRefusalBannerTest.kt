package com.taldro.app.android

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.plan.PlanCopy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ErrorBanner
import com.taldro.app.ui.nav.LocalOpenPlan
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.ExperimentalTime

/**
 * The banner every create, edit, tag and photo write shows its failure in -- Home, a Place, Item, the draft form,
 * the Stow panel, the resolve sheet -- meeting a plan refusal (plans plan, decided question 6).
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class PlanRefusalBannerTest {
    @get:Rule
    val compose = createComposeRule()

    private fun refused(
        reason: PlanReason,
        limit: Long? = null,
        used: Long? = null,
        seats: Long? = null,
    ) = TaldroError.PlanRefused(
        PlanRefusal(reason, limit = limit, used = used, seats = seats),
        403,
        "the API said this",
        "r1",
    )

    private fun show(
        error: TaldroError,
        openPlan: (() -> Unit)?,
        onRetry: () -> Unit = {},
    ) {
        compose.setContent {
            TaldroTheme {
                CompositionLocalProvider(LocalOpenPlan provides openPlan) {
                    ErrorBanner(
                        error = error,
                        tag = Tags.HOME_ERROR,
                        codeTag = Tags.HOME_ERROR_CODE,
                        retryTag = Tags.HOME_ERROR_RETRY,
                        onRetry = onRetry,
                    )
                }
            }
        }
    }

    /**
     * **MUST-RUN mutation MC1.** The item limit, where the create is: the plan's sentence (never the API's), the
     * wire code beside it, **See your plan**, and no Retry -- the same request would be refused again.
     * Mutation: `val plan: TaldroError.PlanRefused? = null` in `ErrorBanner` (it treats a plan refusal like any
     * other error) -> Retry is composed and `assertDoesNotExist()` on it fails first; the link is gone too. Only
     * the plan branch composes a node tagged `planLinkOf(tag)` or leaves Retry out.
     */
    @Test
    fun explains_the_item_limit_where_the_create_is_with_a_way_to_the_plan() {
        var opened = 0
        var retried = 0
        show(
            refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2000),
            openPlan = { opened += 1 },
            onRetry = { retried += 1 },
        )

        compose.onNodeWithText(PlanCopy.itemsFullRefused(2000)).assertIsDisplayed()
        compose.onNodeWithText("the API said this").assertDoesNotExist()
        compose.onNodeWithTag(Tags.HOME_ERROR_CODE).assertTextEquals("forbidden")
        compose.onNodeWithTag(Tags.HOME_ERROR_RETRY).assertDoesNotExist()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertTextEquals(PlanCopy.PLAN_LINK).performClick()
        assertEquals(1, opened)
        assertEquals(0, retried)
    }

    /** A seat is on somebody else's plan: only an owner of that inventory can change it, so no link is offered. */
    @Test
    fun a_seat_refusal_offers_no_way_to_the_plan() {
        show(refused(PlanReason.SEATS_USED, seats = 8, used = 8), openPlan = {})
        compose.onNodeWithText(PlanCopy.SEATS_REFUSED).assertIsDisplayed()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertDoesNotExist()
    }

    /** Signed out there is no plan to see: `LocalOpenPlan` is provided only by the signed-in graph. */
    @Test
    fun without_a_signed_in_graph_there_is_no_link() {
        show(refused(PlanReason.ITEMS_EXCEEDED, limit = 2000, used = 2104), openPlan = null)
        compose.onNodeWithText(PlanCopy.itemsOverRefused(2000, 2104)).assertIsDisplayed()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertDoesNotExist()
    }

    /** Every other failure reads exactly as before, Retry included. */
    @Test
    fun every_other_failure_reads_as_before_with_its_retry() {
        var retried = 0
        show(TaldroError.Server(500, "Something broke", "r2"), openPlan = {}, onRetry = { retried += 1 })
        compose.onNodeWithText("Something broke").assertIsDisplayed()
        compose.onNodeWithTag(Tags.planLinkOf(Tags.HOME_ERROR)).assertDoesNotExist()
        compose.onNodeWithTag(Tags.HOME_ERROR_RETRY).performClick()
        assertEquals(1, retried)
    }
}
