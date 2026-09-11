@file:Suppress("ktlint:standard:filename")

package com.taldro.app.ui

/**
 * Every testTag the app composes (spec section 4; plan "testTag catalogue"). Screens never write a tag string
 * inline: the audit (task 14) and the Maestro flows read the same names. Convention `<screen>.<element>[.<qualifier>]`,
 * lower camel after the dot, ASCII; a qualifier is a server id or a zero-based position, never a tag value or a name.
 * Each task adds its constants (and builders for qualified tags) here and appends the constants to [all].
 */
object Tags {
    const val SCAN_ROOT = "scan.root"

    /** Debug builds only; renders `ScanState.name` verbatim from task 7, the literal "Idle" until then. */
    const val SCAN_STATE = "scan.state"

    /** Every constant above, for `TagsTest`. Builders for qualified tags are not listed. */
    val all: List<String> = listOf(SCAN_ROOT, SCAN_STATE)
}
