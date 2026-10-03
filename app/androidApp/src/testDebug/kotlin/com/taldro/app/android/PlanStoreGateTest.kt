package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.platform.storePolicy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.PlanActions
import com.taldro.app.ui.screens.PlanScreen
import com.taldro.app.ui.screens.SettingsPlanBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PlanUiState
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime

/**
 * Plan keys per store (`StorePolicy`): the App Store build shows a plan already attached -- its status, seats,
 * items and keys -- with no key form, no hint that points to buying and no Remove; the Play build keeps all three.
 * `keyEntry = false` is what the iOS actual passes (`IosStorePolicyTest` pins that); the default here is Android's.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class PlanStoreGateTest {
    @get:Rule
    val compose = createComposeRule()

    private fun show(
        plan: PlanDto,
        keyEntry: Boolean? = null,
    ) {
        compose.setContent {
            TaldroTheme {
                val state = PlanUiState(plan = plan)
                val actions = PlanActions(onBack = {}, onRetry = {})
                if (keyEntry == null) {
                    PlanScreen(state = state, actions = actions, now = PlanSamples.NOW)
                } else {
                    PlanScreen(state = state, actions = actions, now = PlanSamples.NOW, keyEntry = keyEntry)
                }
            }
        }
    }

    /**
     * Mutation: `if (keyEntry || !plan.redeemable) KeySection(…)` -> `KeySection(…)` -> the field exists; and
     * `!removable -> Unit` deleted -> the Remove button exists.
     */
    @Test
    fun without_key_entry_an_attached_plan_shows_its_status_and_keys_but_no_form_hint_or_remove() {
        show(PlanSamples.teams(), keyEntry = false)
        compose.onNodeWithTag(Tags.PLAN_SEATS).assertTextEquals("6 of 8 seats taken")
        compose.onNodeWithTag(Tags.planHeld(0)).assertExists()
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).assertDoesNotExist()
        compose.onNodeWithTag(Tags.PLAN_KEY_HINT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.PLAN_KEY_SUBMIT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.planHeldRemove(0)).assertDoesNotExist()
    }

    /** A Free account on iOS: nothing that says where a key comes from. */
    @Test
    fun without_key_entry_a_free_account_has_no_bought_home_or_teams_hint() {
        show(PlanSamples.free(), keyEntry = false)
        compose.onNodeWithTag(Tags.PLAN_KEY_HINT).assertDoesNotExist()
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).assertDoesNotExist()
    }

    /** Mutation: the Android actual returns `planKeyEntry = false` -> the field and Remove are gone here. */
    @Test
    fun the_android_build_keeps_key_entry_and_remove() {
        assertTrue(storePolicy().planKeyEntry)
        show(PlanSamples.teams())
        compose.onNodeWithTag(Tags.PLAN_KEY_FIELD).assertExists()
        compose.onNodeWithTag(Tags.PLAN_KEY_HINT).assertTextEquals(PlanCopy.KEY_HINT_RENEWAL)
        compose.onNodeWithTag(Tags.planHeldRemove(0)).assertExists()
    }

    /** Mutation: `if (keyEntry) … else …` -> always PLAN_CARD_LINK -> the link still says "and key". */
    @Test
    fun without_key_entry_the_settings_link_does_not_mention_a_key() {
        compose.setContent {
            TaldroTheme {
                Column(Modifier.fillMaxWidth()) {
                    SettingsPlanBlock(PlanSamples.teams(), onOpen = {}, now = PlanSamples.NOW, keyEntry = false)
                }
            }
        }
        compose.onNodeWithTag(Tags.SETTINGS_PLAN_OPEN).assertTextEquals(PlanCopy.PLAN_CARD_LINK_NO_KEY)
    }
}
