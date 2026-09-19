package com.taldro.app.auth

import kotlin.jvm.JvmInline

/**
 * The one bearer the API ever puts in a response body (`CreatedTokenDto.token`), wrapped so that it cannot
 * print itself.
 *
 * This is not decoration. The secret is held in a `data class` UI state, and a `data class` prints every field
 * in its generated `toString()` -- which is what a crash report, the Compose layout inspector, a `println`
 * during a debugging session and any future logging of the state would all reach for. The value class costs
 * nothing at runtime and makes "never logged" a property of the type rather than a rule people remember.
 *
 * [reveal] is the only way out, and it has exactly two callers: the clipboard and the one `Text` that shows
 * the secret. Both are on a surface that carries `FLAG_SECURE`.
 */
@JvmInline
value class TokenSecret(
    private val value: String,
) {
    fun reveal(): String = value

    override fun toString(): String = "TokenSecret(hidden)"
}
