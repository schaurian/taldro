package com.taldro.app.android

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.text.TextStyle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.auth.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.screens.HubScreen
import com.taldro.app.ui.screens.TrashScreen
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.ui.theme.itemName
import com.taldro.app.vm.HubUiState
import com.taldro.app.vm.TrashUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.ExperimentalTime

/**
 * The step 3 review note, pinned: `ScreenHeader` hard-wired its title to `itemName` (h3, 18/650), so the two
 * screens the redesign wants louder above the fold — the hub's inventory name at h1 (28/650, spec 3.5) and
 * Trash's own word at h2 (21/650, spec 3.6) — could only get there by hand-rolling a second header and losing
 * the back target, the insets and the gutter with it. The component takes a `titleStyle` instead; these tests
 * are what stops it being quietly hard-wired again.
 *
 * Height is the observable, because a `TextStyle` is not in the semantics tree. It is compared against a
 * REFERENCE `Text` carrying the same string and the same style in the same composition, never against the
 * token's `lineHeight`: Compose trims the leading above the first line and below the last, so a one-line title
 * measures the font's natural height (~1.17 × the size) and not the 1.22/1.30/1.35 the design tokens fix. The
 * reference moves with whatever the platform does, so these tests pin the STYLE and nothing about the font.
 */
@OptIn(ExperimentalTime::class)
@RunWith(AndroidJUnit4::class)
class ScreenHeaderTest {
    @get:Rule
    val compose = createComposeRule()

    /** A bare `Text` in the same composition: what the title node must measure if it got the style. */
    @Composable
    private fun Reference(
        text: String,
        style: TextStyle,
        tag: String,
    ) {
        Text(text = text, style = style, modifier = Modifier.testTag(tag))
    }

    private fun heightOfTag(tag: String): Float {
        val node = compose.onNodeWithTag(tag).fetchSemanticsNode()
        return node.size.height.toFloat()
    }

    /**
     * MUTATION that fails this test: delete the `titleStyle` parameter from `ScreenHeader` and restore
     * `style = MaterialTheme.typography.itemName` on its `Text`. The h2 and h1 headers then measure the same as
     * their h3 references, so both `assertTrue`s and both `assertEquals`es on them fail — which is precisely the
     * state the review note caught.
     */
    @Test
    fun a_header_draws_its_title_at_the_style_it_is_handed() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                val type = MaterialTheme.typography
                Column {
                    ScreenHeader(
                        title = DEFAULT_WORD,
                        backTag = "t.back.default",
                        onBack = {},
                        titleModifier = Modifier.testTag(H3_TITLE),
                    )
                    ScreenHeader(
                        title = MEDIUM_WORD,
                        backTag = "t.back.medium",
                        onBack = {},
                        titleModifier = Modifier.testTag(H2_TITLE),
                        titleStyle = type.headlineMedium,
                    )
                    ScreenHeader(
                        title = LARGE_WORD,
                        backTag = "t.back.large",
                        onBack = {},
                        titleModifier = Modifier.testTag(H1_TITLE),
                        titleStyle = type.headlineLarge,
                    )
                    Reference(DEFAULT_WORD, type.itemName, REF_DEFAULT_H3)
                    Reference(MEDIUM_WORD, type.headlineMedium, REF_MEDIUM_H2)
                    Reference(MEDIUM_WORD, type.itemName, REF_MEDIUM_H3)
                    Reference(LARGE_WORD, type.headlineLarge, REF_LARGE_H1)
                    Reference(LARGE_WORD, type.itemName, REF_LARGE_H3)
                }
            }
        }

        // The default is still h3: no screen that had a header before the redesign changes size.
        assertEquals("default title is h3", heightOfTag(REF_DEFAULT_H3), heightOfTag(H3_TITLE), TOLERANCE_PX)
        assertEquals("an h2 title is drawn at h2", heightOfTag(REF_MEDIUM_H2), heightOfTag(H2_TITLE), TOLERANCE_PX)
        assertEquals("an h1 title is drawn at h1", heightOfTag(REF_LARGE_H1), heightOfTag(H1_TITLE), TOLERANCE_PX)
        // And each is bigger than the h3 it would fall back to, so the equalities above cannot pass by accident.
        assertTrue("h2 is not h3", heightOfTag(H2_TITLE) > heightOfTag(REF_MEDIUM_H3) + TOLERANCE_PX)
        assertTrue("h1 is not h3", heightOfTag(H1_TITLE) > heightOfTag(REF_LARGE_H3) + TOLERANCE_PX)
    }

    /**
     * MUTATION that fails this test: drop `titleStyle = MaterialTheme.typography.headlineLarge` from
     * `HubScreen`'s `ScreenHeader` call. The inventory name falls back to h3 and the hub's whole point — the
     * name is the loudest thing above the fold (3.5) — goes with it.
     */
    @Test
    fun the_hub_puts_its_inventory_name_at_h1() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                val type = MaterialTheme.typography
                Column {
                    Reference(INVENTORY, type.headlineLarge, REF_LARGE_H1)
                    Reference(INVENTORY, type.itemName, REF_LARGE_H3)
                    HubScreen(
                        state =
                            HubUiState(
                                inventoryName = INVENTORY,
                                role = Role.OWNER,
                                itemCount = 247,
                                updatedAt = Clock.System.now() - 2.days,
                                trashCount = 12,
                                memberCount = 3,
                                inviteCount = 1,
                                inventoryCount = 3,
                            ),
                        onBack = {},
                        onEverything = {},
                        onTrash = {},
                        onPeople = {},
                        onInvites = {},
                        onSettings = {},
                        onSwitch = {},
                        onAccount = {},
                    )
                }
            }
        }
        val name = heightOfTag(Tags.HUB_NAME)
        assertEquals("the inventory name is h1", heightOfTag(REF_LARGE_H1), name, TOLERANCE_PX)
        assertTrue("h1, not the h3 the component used to hard-wire", name > heightOfTag(REF_LARGE_H3) + TOLERANCE_PX)
    }

    /**
     * MUTATION that fails this test: drop `titleStyle = MaterialTheme.typography.headlineMedium` from
     * `TrashScreen`'s `ScreenHeader` call. "Trash" falls back to h3 and reads as one more pushed screen rather
     * than the destination 3.6 promoted it to.
     *
     * The screen's own title carries no tag, so it is selected as the "Trash" node UNDER `trash.root` — which is
     * what keeps the two references, both of which also say "Trash", out of the match.
     */
    @Test
    fun trash_titles_itself_at_h2() {
        compose.setContent {
            TaldroTheme(darkTheme = false) {
                val type = MaterialTheme.typography
                Column {
                    Reference(TRASH, type.headlineMedium, REF_MEDIUM_H2)
                    Reference(TRASH, type.itemName, REF_MEDIUM_H3)
                    TrashScreen(
                        state = TrashUiState(canEdit = true, loaded = true),
                        onBack = {},
                        onRestore = {},
                        onPurge = {},
                        onEmpty = {},
                    )
                }
            }
        }
        val titleNode =
            compose
                .onNode(hasText(TRASH) and hasAnyAncestor(hasTestTag(Tags.TRASH_ROOT)))
                .fetchSemanticsNode()
        val title = titleNode.size.height.toFloat()
        assertEquals("the Trash title is h2", heightOfTag(REF_MEDIUM_H2), title, TOLERANCE_PX)
        assertTrue("h2, not the h3 the component used to hard-wire", title > heightOfTag(REF_MEDIUM_H3) + TOLERANCE_PX)
    }

    private companion object {
        const val DEFAULT_WORD = "Default"
        const val MEDIUM_WORD = "Medium"
        const val LARGE_WORD = "Large"
        const val INVENTORY = "Home"
        const val TRASH = "Trash"

        const val H3_TITLE = "screenHeader.test.h3"
        const val H2_TITLE = "screenHeader.test.h2"
        const val H1_TITLE = "screenHeader.test.h1"
        const val REF_DEFAULT_H3 = "screenHeader.ref.default.h3"
        const val REF_MEDIUM_H2 = "screenHeader.ref.medium.h2"
        const val REF_MEDIUM_H3 = "screenHeader.ref.medium.h3"
        const val REF_LARGE_H1 = "screenHeader.ref.large.h1"
        const val REF_LARGE_H3 = "screenHeader.ref.large.h3"

        /** A title and its reference are the same text at the same style: they agree to the pixel. */
        const val TOLERANCE_PX = 1f
    }
}
