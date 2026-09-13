package com.taldro.app.android

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.ui.components.TagBadges
import com.taldro.app.ui.theme.TaldroTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Two badges and then the count, in words (design tokens: `xs` is "tag chips, the `+n` overflow count"). */
@RunWith(AndroidJUnit4::class)
class TagBadgeTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun theFirstTwoAreBadgesAndTheRestIsACount() {
        compose.setContent {
            TaldroTheme(darkTheme = false) { TagBadges(tags = listOf("wrench", "04:A3:F1", "garage", "loan")) }
        }
        compose.onNodeWithText("wrench").assertIsDisplayed()
        compose.onNodeWithText("04:A3:F1").assertIsDisplayed()
        compose.onNodeWithText("+2").assertIsDisplayed()
        compose.onNodeWithText("garage").assertDoesNotExist()
        compose.onNodeWithText("loan").assertDoesNotExist()
    }

    @Test
    fun exactlyTwoShowsNoCount() {
        compose.setContent { TaldroTheme(darkTheme = false) { TagBadges(tags = listOf("a", "b")) } }
        compose.onNodeWithText("a").assertIsDisplayed()
        compose.onNodeWithText("b").assertIsDisplayed()
        compose.onNodeWithText("+0").assertDoesNotExist()
    }
}
