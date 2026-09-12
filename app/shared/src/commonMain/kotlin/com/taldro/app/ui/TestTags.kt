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

    const val SIGNIN_ROOT = "signin.root"
    const val SIGNIN_BASE_URL = "signin.baseUrl"
    const val SIGNIN_EMAIL = "signin.email"
    const val SIGNIN_PASSWORD = "signin.password"
    const val SIGNIN_SUBMIT = "signin.submit"
    const val SIGNIN_REGISTER_TOGGLE = "signin.registerToggle"
    const val SIGNIN_INVITE_CODE = "signin.inviteCode"
    const val SIGNIN_INVITE_PREVIEW = "signin.invitePreview"
    const val SIGNIN_DISPLAY_NAME = "signin.displayName"
    const val SIGNIN_REGISTER = "signin.register"
    const val SIGNIN_ERROR = "signin.error"

    /** Sibling of [SIGNIN_ERROR]: the API `code`, so flows assert on codes and not on copy (9.3). */
    const val SIGNIN_ERROR_CODE = "signin.errorCode"
    const val SIGNIN_PROGRESS = "signin.progress"

    /** Every constant above, for `TagsTest`. Builders for qualified tags are not listed. */
    val all: List<String> =
        listOf(
            SCAN_ROOT,
            SCAN_STATE,
            SIGNIN_ROOT,
            SIGNIN_BASE_URL,
            SIGNIN_EMAIL,
            SIGNIN_PASSWORD,
            SIGNIN_SUBMIT,
            SIGNIN_REGISTER_TOGGLE,
            SIGNIN_INVITE_CODE,
            SIGNIN_INVITE_PREVIEW,
            SIGNIN_DISPLAY_NAME,
            SIGNIN_REGISTER,
            SIGNIN_ERROR,
            SIGNIN_ERROR_CODE,
            SIGNIN_PROGRESS,
        )
}
