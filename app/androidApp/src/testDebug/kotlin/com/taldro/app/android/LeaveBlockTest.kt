package com.taldro.app.android

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.screens.LeaveBlock
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * **Leave** on People, the one home it has on every platform (design review r2). The only owner sees why they
 * cannot, as on the web; everyone else gets the hold.
 */
@RunWith(RobolectricTestRunner::class)
class LeaveBlockTest {
    @get:Rule
    val compose = createComposeRule()

    /** MUTATION: drop the `if (soleOwner)` note -> the reason is missing and this fails. */
    @Test
    fun theOnlyOwnerIsToldWhyAndCannotHold() {
        compose.setContent {
            TaldroTheme(darkTheme = false) { LeaveBlock(soleOwner = true, busy = false, onLeave = {}) }
        }
        compose.onNodeWithTag(Tags.MEMBERS_SOLE_OWNER).assertExists()
        compose.onNodeWithTag(Tags.MEMBERS_LEAVE).assertExists()
    }

    @Test
    fun anyoneElseGetsTheHoldWithoutTheNote() {
        compose.setContent {
            TaldroTheme(darkTheme = false) { LeaveBlock(soleOwner = false, busy = false, onLeave = {}) }
        }
        compose.onNodeWithTag(Tags.MEMBERS_SOLE_OWNER).assertDoesNotExist()
        compose.onNodeWithTag(Tags.MEMBERS_LEAVE).assertExists()
    }
}
