package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.auth.tokenStore
import com.taldro.app.ui.Tags
import kotlinx.coroutines.runBlocking
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Second form (spec 9.3): a cleared launch opens SignIn. Task 7 signs in against FakeTaldroServer through
 * `DebugGraph.engineOverride` and asserts `scan.state`; task 8 adds `resolve.sheet`.
 */
@RunWith(AndroidJUnit4::class)
class SmokeTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun aClearedLaunchOpensSignIn() {
        compose.onNodeWithTag(Tags.SIGNIN_ROOT).assertIsDisplayed()
        compose.onNodeWithTag(Tags.SIGNIN_SUBMIT).assertIsDisplayed()
    }

    companion object {
        @BeforeClass
        @JvmStatic
        fun clearStoredSession() =
            runBlocking {
                tokenStore().clear()
            }
    }
}
