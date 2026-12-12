package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.WarrantyBlock
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.PurchaseCopy
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Review r2: the default warranty is a dropdown, as on the web, not fifteen chips. */
@RunWith(RobolectricTestRunner::class)
class WarrantyDropdownTest {
    @get:Rule
    val compose = createComposeRule()

    private val picks = mutableListOf<Int>()

    @Before
    fun composeResources() = installComposeResourcesContext()

    private fun show(
        months: Int = 24,
        canSave: Boolean = false,
    ) {
        compose.setContent {
            TaldroTheme(darkTheme = true) {
                Column(Modifier.fillMaxWidth()) {
                    WarrantyBlock(months = months, canSave = canSave, onPick = { picks += it }, onSave = {})
                }
            }
        }
    }

    /**
     * Closed, it is one field that names the current term, and no term is on screen as a choice.
     *
     * Mutation: start the dropdown open (`rememberSaveable { mutableStateOf(true) }`) -> the 12-month option's
     * `assertDoesNotExist` fails.
     */
    @Test
    fun closedItIsOneFieldNamingTheCurrentTerm() {
        show(months = 24)
        compose.onNodeWithTag(Tags.SETTINGS_WARRANTY_FIELD).assertIsDisplayed()
        compose.onNodeWithText(PurchaseCopy.term(24)).assertIsDisplayed()
        compose.onNodeWithTag(Tags.settingsWarrantyOption(12)).assertDoesNotExist()
    }

    /**
     * Open, the current term is the selected one; picking another reports it and closes the list.
     *
     * Mutation: drop `open = false` from the pick -> the option's `assertDoesNotExist` after the pick fails.
     */
    @Test
    fun pickingATermReportsItAndCloses() {
        show(months = 24)
        compose.onNodeWithTag(Tags.SETTINGS_WARRANTY_FIELD).performClick()
        compose.onNodeWithTag(Tags.settingsWarrantyOption(24)).assertIsSelected()
        compose.onNodeWithTag(Tags.settingsWarrantyOption(12)).performClick()
        assertEquals(listOf(12), picks)
        compose.onNodeWithTag(Tags.settingsWarrantyOption(12)).assertDoesNotExist()
    }

    /** Save is off until the owner picked another term (`canSaveWarranty`). */
    @Test
    fun saveIsOffUntilSomethingChanged() {
        show(canSave = false)
        compose.onNodeWithTag(Tags.SETTINGS_WARRANTY_SAVE).assertIsNotEnabled()
    }
}
