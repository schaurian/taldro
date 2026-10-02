package com.taldro.app.android

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import org.junit.Assert.fail

/**
 * The accessibility rules every composed surface is held to, read off the MERGED semantics tree -- the one
 * TalkBack walks. Google's Accessibility Test Framework (`enableAccessibilityChecks()`) was tried first and
 * reports nothing under Robolectric: it passed a Switch with no label at all, so these are written out instead.
 *
 *  - **name**: anything a person can activate (click, long-click, toggle) says what it is, in text or a content
 *    description. A Switch beside a separate Text is the common miss: TalkBack reads "Switch, off".
 *  - **target**: it occupies at least 48 x 48 dp of layout. This is the node's LAID-OUT size -- what M3's
 *    `minimumInteractiveComponentSize` reserves -- and not its drawn size, so a 32 dp chip in a 48 dp slot
 *    passes and a `size(34.dp)` icon button does not. Compose would still stretch the hit area of the latter
 *    into its neighbours' space, which is exactly the ambiguity the reserved slot prevents.
 *  - **state**: a node with a toggle role carries its state (`ToggleableState` or `Selected`) for the reader
 *    to announce.
 */
object A11yAudit {
    const val MIN_TARGET_DP = 48f

    fun findings(compose: ComposeContentTestRule): List<String> {
        val root = compose.onRoot().fetchSemanticsNode()
        val minPx = MIN_TARGET_DP * compose.density.density
        val out = mutableListOf<String>()

        fun walk(node: SemanticsNode) {
            check(node, minPx, out)
            node.children.forEach(::walk)
        }
        walk(root)
        clipped(compose, out)
        return out
    }

    /**
     * **clip**: no text is cut off. Two ways it happens at large font scales, both seen on the emulator at 200 %:
     * a line limit with no ellipsis (the text overflows its own layout and the rest is simply not drawn), and a
     * control of FIXED height whose label wrapped to a second line the control has no room for. The first is
     * read off the text layout; the second off the bounds: a text that ends below the control it labels.
     * An ellipsis is a deliberate truncation and passes.
     */
    private fun bottom(node: SemanticsNode): Float = node.positionInRoot.y + node.size.height

    private fun clipped(
        compose: ComposeContentTestRule,
        out: MutableList<String>,
    ) {
        fun walk(
            node: SemanticsNode,
            control: SemanticsNode?,
        ) {
            val c = node.config
            val here = if (c.contains(SemanticsActions.OnClick)) node else control
            val text = c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }
            if (!text.isNullOrBlank() && !c.contains(SemanticsProperties.EditableText)) {
                textClip(node, text.take(LABEL_CHARS))?.let { out += it }
                // Unclipped extents (position + size): `boundsInRoot` is already cut to the parent's clip, which
                // hides exactly the overflow this looks for.
                if (here != null && here !== node && bottom(node) > bottom(here) + SLACK_PX) {
                    out += "clip: \"${text.take(LABEL_CHARS)}\" ends below the control it labels"
                }
            }
            node.children.forEach { walk(it, here) }
        }
        walk(compose.onRoot(useUnmergedTree = true).fetchSemanticsNode(), null)
    }

    private fun textClip(
        node: SemanticsNode,
        label: String,
    ): String? {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
            ?.invoke(layouts)
        val layout = layouts.firstOrNull() ?: return null
        if (layout.lineCount == 0 || layout.isLineEllipsized(layout.lineCount - 1)) return null
        // `didExceedMaxLines` and not `hasVisualOverflow`: the latter is true for nearly every line under
        // Robolectric (line-height trim), while the former is exactly "the limit cut words off".
        if (layout.multiParagraph.didExceedMaxLines) return "clip: \"$label\" hits its line limit with no ellipsis"
        // A text squeezed into a FIXED-height control is measured against that height, so its node is no taller
        // than the control and only its layout knows: the paragraph runs past the box by more than a quarter of
        // a line (the slack absorbs the line-height trim every text shows here).
        val overflow = layout.multiParagraph.height - layout.size.height
        if (overflow > layout.getLineBottom(0) / 4) return "clip: \"$label\" is cut off at the bottom of its box"
        return null
    }

    private const val SLACK_PX = 1f
    private const val LABEL_CHARS = 40

    fun assertClean(
        compose: ComposeContentTestRule,
        surface: String,
    ) {
        val found = findings(compose)
        if (found.isNotEmpty()) fail("$surface:\n  " + found.joinToString("\n  "))
    }

    private fun check(
        node: SemanticsNode,
        minPx: Float,
        out: MutableList<String>,
    ) {
        val c = node.config
        if (c.contains(SemanticsProperties.HideFromAccessibility)) {
            return
        }
        val role = c.getOrNull(SemanticsProperties.Role)
        val actionable =
            c.contains(SemanticsActions.OnClick) || c.contains(SemanticsActions.OnLongClick) ||
                c.contains(SemanticsProperties.ToggleableState)
        if (!actionable) return
        val who = describe(node)
        if (name(node).isBlank()) out += "name: $who has no text or content description"
        val w = node.layoutInfo.width
        val h = node.layoutInfo.height
        // Half a pixel of slack: 48 dp is 126 px at the Robolectric default density, and layout rounds.
        if (w + 0.5f < minPx || h + 0.5f < minPx) {
            out += "target: $who lays out at ${dp(w, minPx)} x ${dp(h, minPx)} dp, under 48 x 48"
        }
        val toggleRole = role == Role.Switch || role == Role.Checkbox || role == Role.RadioButton || role == Role.Tab
        if (toggleRole && !c.contains(SemanticsProperties.ToggleableState) &&
            !c.contains(SemanticsProperties.Selected)
        ) {
            out += "state: $who has role $role and no toggle or selected state"
        }
    }

    fun name(node: SemanticsNode): String {
        val c = node.config
        return listOfNotNull(
            c.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "),
            c.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
            c.getOrNull(SemanticsProperties.EditableText)?.text,
        ).joinToString(" ").trim()
    }

    private fun describe(node: SemanticsNode): String {
        val c = node.config
        val tag = c.getOrNull(SemanticsProperties.TestTag)
        val role = c.getOrNull(SemanticsProperties.Role)
        val label = name(node).take(40)
        return "[" + listOfNotNull(tag?.let { "tag=$it" }, role?.let { "role=$it" }, "\"$label\"").joinToString(" ") +
            "]"
    }

    private fun dp(
        px: Int,
        minPx: Float,
    ): String = "%.0f".format(px * MIN_TARGET_DP / minPx)
}
