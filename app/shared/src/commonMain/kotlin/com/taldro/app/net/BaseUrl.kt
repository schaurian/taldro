package com.taldro.app.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The API origin, and nothing else: no path, no `/api/v1`, no trailing slash (plan Global Constraints, spec 6.1).
 * `TaldroClient` appends the prefix, and image paths from the API already carry it, so they take the origin alone.
 */
class BaseUrl(
    initial: String = DEFAULT,
    private val onSet: (String) -> Unit = {},
) {
    private val state = MutableStateFlow(normalize(initial).getOrDefault(DEFAULT))

    val value: StateFlow<String> = state.asStateFlow()

    /**
     * Validates and stores. On failure the previous value is kept and the message is what the field renders, and
     * [onSet] does not run — only an accepted origin is remembered (task 13's `LastBaseUrl`). The constructor
     * normalizes `initial` without the hook, so building a `BaseUrl` writes nothing.
     */
    fun set(origin: String): Result<Unit> =
        normalize(origin).map {
            state.value = it
            onSet(it)
        }

    companion object {
        const val DEFAULT = "https://api.taldro.com"

        /** Host and optional port only; an IPv6 literal is out of scope, as is a proxy path prefix. */
        private val AUTHORITY = Regex("[A-Za-z0-9.\\-]+(:\\d{1,5})?")

        /** Trims, drops trailing slashes and lower-cases the host; scheme `http` or `https`, nothing after it. */
        fun normalize(origin: String): Result<String> {
            val trimmed = origin.trim().trimEnd('/')
            if (trimmed.isEmpty()) return failure("Enter a server address")
            val scheme =
                listOf("https://", "http://").firstOrNull { trimmed.startsWith(it) }
                    ?: return failure("Start with http:// or https://")
            val authority = trimmed.removePrefix(scheme)
            if (authority.isEmpty()) return failure("Enter a server address")
            if (!AUTHORITY.matches(authority)) {
                return failure("Leave off the path — just the host, like https://api.taldro.com")
            }
            return Result.success(scheme + authority.lowercase())
        }

        private fun failure(message: String): Result<String> = Result.failure(IllegalArgumentException(message))
    }
}
