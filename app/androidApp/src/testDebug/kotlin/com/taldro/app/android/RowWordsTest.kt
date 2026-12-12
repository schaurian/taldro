package com.taldro.app.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.MemberDto
import com.taldro.app.api.generated.models.Role
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ROW_ACTION_MAX_DP
import com.taldro.app.ui.screens.DraftForm
import com.taldro.app.ui.screens.DraftFormActions
import com.taldro.app.ui.screens.MemberRow
import com.taldro.app.ui.screens.PropertyRow
import com.taldro.app.ui.screens.TagRow
import com.taldro.app.ui.theme.TaldroTheme
import com.taldro.app.vm.DraftProperty
import com.taldro.app.vm.DraftStage
import com.taldro.app.vm.DraftUiState
import com.taldro.app.vm.MembersUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * A row's hold control never takes the row from the words beside it.
 *
 * `HoldToConfirm` fills its own width, and a `Row` measures an unweighted child against the whole remaining width
 * before it gives the weighted cells what is left. 0.13.0 shipped the item screen's property **Remove** unbounded:
 * on the owner's phone "Hyundai", "black" and "folding remote" rendered ONE LETTER PER LINE with the dimmed keys
 * drawn over them, and each row was hundreds of pixels tall. Nothing caught it, because every node was present
 * and displayed; only the WORDS were destroyed, and no assertion in the suite read a line count. These do: every
 * case composes the real row at a 360 dp phone's width and reads the laid-out text itself.
 */
@OptIn(ExperimentalTime::class)
@RunWith(RobolectricTestRunner::class)
class RowWordsTest {
    @get:Rule
    val compose = createComposeRule()

    /** A 360 dp phone; [gutter] is the screen's own side padding, which the item screen pays around its table. */
    private fun show(
        gutter: Int = GUTTER_DP,
        fontScale: Float = 1f,
        content: @Composable () -> Unit,
    ) {
        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                TaldroTheme(darkTheme = false) {
                    Box(Modifier.width(PHONE_DP.dp).padding(horizontal = gutter.dp)) {
                        Column(Modifier.fillMaxWidth()) { content() }
                    }
                }
            }
        }
    }

    @Composable
    private fun property(
        index: Int,
        key: String,
        value: String,
    ) = PropertyRow(
        index = index,
        key = key,
        value = value,
        editing = false,
        enabled = true,
        onEdit = { },
        onKeyChange = { },
        onValueChange = { },
        onRemove = { },
    )

    private fun node(tag: String): SemanticsNode = compose.onNodeWithTag(tag).fetchSemanticsNode()

    private fun bounds(tag: String): Rect = node(tag).boundsInRoot

    private fun layoutOf(node: SemanticsNode): TextLayoutResult {
        val out = mutableListOf<TextLayoutResult>()
        val action = node.config[SemanticsActions.GetTextLayoutResult].action
        assertTrue("no text layout on ${node.config}", action?.invoke(out) == true)
        return out.single()
    }

    private fun layoutOf(tag: String): TextLayoutResult = layoutOf(node(tag))

    /** The word "Remove" inside the control tagged [tag], as laid out — not the merged control around it. */
    private fun removeLabel(tag: String): TextLayoutResult =
        layoutOf(
            compose
                .onNode(hasText("Remove") and hasAnyAncestor(hasTestTag(tag)), useUnmergedTree = true)
                .fetchSemanticsNode(),
        )

    private fun dp(px: Float): Float = with(compose.density) { px.toDp().value }

    /** At least [MIN_CELL_DP] wide: the shape of a column that holds a word, which a squeezed one is not. */
    private fun assertRealWidth(tag: String) {
        val w = dp(bounds(tag).width)
        assertTrue("$tag is $w dp wide; its words need at least $MIN_CELL_DP", w >= MIN_CELL_DP)
    }

    private fun assertOneLine(
        what: String,
        layout: TextLayoutResult,
    ) {
        assertEquals("$what took ${layout.lineCount} lines: '${layout.layoutInput.text}'", 1, layout.lineCount)
        assertTrue("$what is ellipsized", !layout.isLineEllipsized(0))
    }

    /**
     * Every line of the text ends at a space, or at the end: a wrap BETWEEN words, never inside one. A column
     * squeezed to a character wide breaks after every letter, which is the defect.
     */
    private fun assertWrapsAtWords(tag: String) {
        val layout = layoutOf(tag)
        val text = layout.layoutInput.text.text
        for (line in 0 until layout.lineCount - 1) {
            val end = layout.getLineEnd(line)
            val atSpace = text[end - 1].isWhitespace() || text.getOrNull(end)?.isWhitespace() == true
            assertTrue("$tag broke inside a word after '${text.substring(0, end)}'", atSpace)
        }
    }

    /** Every glyph is drawn inside the node's own width, so no word is drawn over its neighbour's. */
    private fun assertDrawnInside(tag: String) {
        val layout = layoutOf(tag)
        for (line in 0 until layout.lineCount) {
            val right = layout.getLineRight(line)
            assertTrue(
                "$tag line $line ends at $right px, past its own ${layout.size.width} px",
                right <= layout.size.width + HALF_PX,
            )
        }
    }

    /** [left] ends at least [gap] dp before [right] starts: side by side, never on top of each other. */
    private fun assertApart(
        left: String,
        right: String,
        gap: Float = 0f,
    ) {
        val a = bounds(left)
        val b = bounds(right)
        assertTrue(
            "$left ends at ${dp(a.right)} dp and $right starts at ${dp(b.left)} dp: they need $gap dp between them",
            dp(b.left) - dp(a.right) >= gap - HALF_PX,
        )
    }

    /**
     * The owner's item, "Hyundai car key", as it came out of a photo draft: three short properties. Each key and
     * each value is one line in a real column, the key ends before the value starts, and Remove sits beside the
     * value at its bounded width. "folding remote" is allowed to wrap on a 360 dp phone — but only at its space.
     *
     * MUTATION (must-run): remove the width bound from `RemoveControl` —
     * `modifier.widthIn(max = ROW_ACTION_MAX_DP.dp)` back to `modifier` — and the key and value measure at
     * zero: `assertRealWidth` fails on `item.propKey.0`, and every one-line assertion after it would too.
     */
    @Test
    fun aPropertyRowGivesItsKeyAndItsValueTheirWords() {
        show {
            property(0, "brand", "Hyundai")
            property(1, "colour", "black")
            property(2, "type", "folding remote")
        }
        for (i in 0..2) {
            assertRealWidth(Tags.itemPropKey(i))
            assertRealWidth(Tags.itemPropValue(i))
            assertOneLine(Tags.itemPropKey(i), layoutOf(Tags.itemPropKey(i)))
            assertDrawnInside(Tags.itemPropKey(i))
            assertDrawnInside(Tags.itemPropValue(i))
            assertApart(Tags.itemPropKey(i), Tags.itemPropValue(i), gap = CELL_GAP_DP)
            assertApart(Tags.itemPropValue(i), Tags.itemPropRemove(i))
            assertOneLine("Remove on row $i", removeLabel(Tags.itemPropRemove(i)))
            val remove = dp(bounds(Tags.itemPropRemove(i)).width)
            assertTrue("Remove is $remove dp, past its bound", remove <= ROW_ACTION_MAX_DP + HALF_PX)
        }
        assertOneLine("Hyundai", layoutOf(Tags.itemPropValue(0)))
        assertOneLine("black", layoutOf(Tags.itemPropValue(1)))
        assertWrapsAtWords(Tags.itemPropValue(2))
    }

    /**
     * A long key and a sixty-character value: both wrap, at their spaces, inside their own columns, and the key
     * reads as the label of the value's FIRST line rather than floating halfway down the paragraph.
     *
     * MUTATION: `Alignment.Top` back to `Alignment.CenterVertically` in `PropertyRow` — the key's top drops
     * below the value's and the `assertEquals` on the two tops fails.
     */
    @Test
    fun aLongKeyAndALongValueWrapAtTheirSpacesSideBySide() {
        show { property(0, "where the spare is", LONG_VALUE) }
        val key = Tags.itemPropKey(0)
        val value = Tags.itemPropValue(0)
        assertRealWidth(key)
        assertRealWidth(value)
        assertTrue("the $LONG_VALUE_CHARS-character value fit on one line?", layoutOf(value).lineCount > 1)
        assertWrapsAtWords(key)
        assertWrapsAtWords(value)
        assertDrawnInside(key)
        assertDrawnInside(value)
        assertApart(key, value, gap = CELL_GAP_DP)
        assertApart(value, Tags.itemPropRemove(0))
        assertEquals("the key is not on the value's first line", bounds(value).top, bounds(key).top, HALF_PX)
    }

    /**
     * `dense` is what keeps the one word inside the bound at a large font: the bar-sized label is 16 sp, and at
     * a 1.3 font scale it no longer fits the box's text column and wraps inside "Remove".
     *
     * MUTATION: drop `dense = true` from `RemoveControl` — "Remove" lays out on two lines and `assertOneLine`
     * fails.
     */
    @Test
    fun removeKeepsItsWordOnOneLineAtALargeFontScale() {
        show(fontScale = LARGE_FONT) { property(0, "brand", "Hyundai") }
        assertOneLine("Remove at font scale $LARGE_FONT", removeLabel(Tags.itemPropRemove(0)))
        assertApart(Tags.itemPropValue(0), Tags.itemPropRemove(0))
    }

    /**
     * A tag row: a short tag keeps its whole badge beside a bounded Remove, and a tag as long as a QR payload
     * ellipsizes in what is left instead of taking the row and leaving Remove nothing.
     *
     * MUTATION (must-run): drop `.weight(1f, fill = false)` from the badge in `TagRow` — the long badge is
     * measured first, takes the row, and Remove measures zero: `assertRealWidth(itemTagRemove(1))` fails.
     * The `RemoveControl` bound mutation above turns this red too, from the other side: the short badge is left
     * zero and ellipsizes to nothing.
     */
    @Test
    fun aTagRowKeepsItsBadgeAndItsRemoveSideBySide() {
        show {
            TagRow(index = 0, tag = SHORT_TAG, onRemove = { })
            TagRow(index = 1, tag = LONG_TAG, onRemove = { })
        }
        assertOneLine(SHORT_TAG, layoutOf(compose.onNodeWithText(SHORT_TAG).fetchSemanticsNode()))
        assertApart(Tags.itemTag(0), Tags.itemTagRemove(0))
        assertApart(Tags.itemTag(1), Tags.itemTagRemove(1))
        for (i in 0..1) {
            assertRealWidth(Tags.itemTagRemove(i))
            assertOneLine("Remove on tag $i", removeLabel(Tags.itemTagRemove(i)))
        }
        assertRealWidth(Tags.itemTag(1))
    }

    /**
     * The photo-draft form's property row — what the owner's item came out of. It was already sound (its Remove
     * is a `TextButton`, which wraps its content), and this pins that: both fields keep a real width beside it.
     *
     * MUTATION (guard, not run): give the draft row's Remove `Modifier.fillMaxWidth()` — the two fields measure
     * at zero and `assertRealWidth(draftPropKey(0))` fails.
     */
    @Test
    fun aDraftPropertyRowGivesBothFieldsTheirWidth() {
        show(gutter = 0) {
            DraftForm(
                DraftUiState(
                    parentId = null,
                    stage = DraftStage.Editing,
                    photo = ByteArray(8),
                    name = "Hyundai car key",
                    nameDrafted = true,
                    properties =
                        listOf(
                            DraftProperty("brand", "Hyundai", drafted = true),
                            DraftProperty("colour", "black", drafted = true),
                            DraftProperty("type", "folding remote", drafted = true),
                        ),
                    canDraft = true,
                ),
                DraftFormActions(),
            )
        }
        for (i in 0..2) {
            // `boundsInRoot` is clipped to the window: a row the form has scrolled below the fold measures 0 wide.
            // The AI block's disclosure line (review #5) moved the third row there, so each row is brought in first.
            compose.onNodeWithTag(Tags.draftPropRemove(i)).performScrollTo()
            assertRealWidth(Tags.draftPropKey(i))
            assertRealWidth(Tags.draftPropValue(i))
            assertApart(Tags.draftPropKey(i), Tags.draftPropValue(i))
            assertApart(Tags.draftPropValue(i), Tags.draftPropRemove(i))
        }
    }

    /**
     * Members had the same shape as 0.13.0's property row: a weighted name column beside the role chip and an
     * UNBOUNDED dense Remove, which took every pixel the chip left. The name is one line in a real column now.
     *
     * MUTATION (must-run): remove `Modifier.widthIn(max = ROW_ACTION_MAX_DP.dp)` from the member row's Remove —
     * the name column measures zero and "Nadia" gets 0 px of the width it needs.
     */
    @Test
    fun aMemberRowKeepsTheNameBesideTheRoleAndTheRemove() {
        show {
            MemberRow(
                member =
                    MemberDto(
                        displayName = "Nadia",
                        email = "nadia@example.com",
                        joinedAt = Instant.parse("2026-03-04T12:00:00Z"),
                        role = Role.EDITOR,
                        userId = "u-nadia",
                    ),
                state = MembersUiState(isOwner = true, meUserId = "u-owner"),
                onCycleRole = { },
                onRemove = { },
            )
        }
        // The Text wraps its content, so its node is as wide as "Nadia" and no wider; what the column gave it is
        // read off the layout instead: one line, not ellipsized, and room for the whole word's natural width.
        val name = compose.onNodeWithText("Nadia").fetchSemanticsNode()
        val layout = layoutOf(name)
        val natural = layout.multiParagraph.intrinsics.maxIntrinsicWidth
        assertTrue(
            "the name got ${layout.size.width} px of the $natural px it needs",
            natural <= layout.size.width + HALF_PX,
        )
        assertOneLine("Nadia", layout)
        assertApart(Tags.membersRole("u-nadia"), Tags.membersRemove("u-nadia"))
        assertTrue(
            "the name runs under the role chip",
            name.boundsInRoot.right <= bounds(Tags.membersRole("u-nadia")).left + HALF_PX,
        )
    }

    /**
     * The join date is never the part an ellipsis eats. Address and date were one Text of two lines, and when the
     * width ran out the cut fell at the end -- on the date: the iOS row read "final5-robin@tal dro.test · joine…".
     * A long address at a large font, owner controls beside it: the line that says "joined" is laid out whole.
     *
     * MUTATION: put the address and the date back into one Text (`memberLine(member.email, …)`, `maxLines = 2`,
     * `overflow = TextOverflow.Ellipsis`) -- the "joined" line is ellipsized and this fails.
     */
    @Test
    fun aMemberRowShowsTheWholeJoinDateBesideALongAddress() {
        show(fontScale = LARGE_FONT) {
            MemberRow(
                member =
                    MemberDto(
                        displayName = "Robin Weber",
                        email = "robin.weber-household@example-family.com",
                        joinedAt = Instant.parse("2026-03-04T12:00:00Z"),
                        role = Role.EDITOR,
                        userId = "u-robin",
                    ),
                state = MembersUiState(isOwner = true, meUserId = "u-owner"),
                onCycleRole = { },
                onRemove = { },
            )
        }
        val joined =
            compose
                .onNode(
                    hasText(
                        "joined 4 Mar",
                        substring = true,
                    ) and hasAnyAncestor(hasTestTag(Tags.membersRow("u-robin"))),
                    useUnmergedTree = true,
                ).fetchSemanticsNode()
        val layout = layoutOf(joined)
        val last = layout.lineCount - 1
        assertTrue(
            "the join date is cut: '${layout.layoutInput.text}' ends its last line ellipsized",
            !layout.isLineEllipsized(last),
        )
        assertTrue("the date is drawn past its own width", layout.getLineRight(last) <= layout.size.width + HALF_PX)
    }

    private companion object {
        const val PHONE_DP = 360
        const val GUTTER_DP = 16

        /** A cell narrower than this cannot hold "Hyundai" at the default font; the squeezed one was ~0. */
        const val MIN_CELL_DP = 56

        /** `PropertyRow`'s gap between key and value. */
        const val CELL_GAP_DP = 8f
        const val HALF_PX = 0.5f
        const val LARGE_FONT = 1.3f

        const val LONG_VALUE = "spare in the kitchen drawer, the dealer has the code on file"
        val LONG_VALUE_CHARS = LONG_VALUE.length

        const val SHORT_TAG = "e2e-typed-1726990000"
        const val LONG_TAG = "https://taldro.com/t/0f3c9a1b7e2d4c5a8b6f1e0d9c8b7a6f5e4d3c2b1a09f8e7d6c5b4a3f2e1d0c9b8a7"
    }
}
