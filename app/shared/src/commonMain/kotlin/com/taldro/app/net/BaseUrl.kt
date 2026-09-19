package com.taldro.app.net

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * What a typed Server address is, once it parses. The Android manifest permits cleartext so that a
 * self-hosted taldro on a home network can be reached at all, which moves the decision here -- where it can
 * name the host it refuses, explain itself, and be tested. iOS keeps the platform's own refusal (ATS),
 * because there is no iOS release pointing at a home server yet.
 */
sealed interface OriginKind {
    /** `https://...`. Nothing to say. */
    data object Encrypted : OriginKind

    /** `http://` to loopback, a private range or a local-network name: offered, with a warning. */
    data object PlainOnAPrivateNetwork : OriginKind

    /** `http://` to anything else: refused, and no confirmation changes that. */
    data object PlainOnThePublicInternet : OriginKind
}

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

        /** The four suffixes a network gives its own names. `.localhost` is in [isPrivate] below. */
        private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal")

        /**
         * Which of the three [OriginKind]s an origin is. Takes an origin [normalize] has accepted, so the
         * scheme is `http` or `https` and the authority is `host[:port]` and nothing else.
         */
        fun kindOf(origin: String): OriginKind {
            if (origin.startsWith("https://")) return OriginKind.Encrypted
            val host = origin.removePrefix("http://").substringBefore(':')
            return if (isPrivate(host)) {
                OriginKind.PlainOnAPrivateNetwork
            } else {
                OriginKind.PlainOnThePublicInternet
            }
        }

        /**
         * Loopback, the three RFC 1918 ranges, link-local, and the names a local network hands out. Anything
         * this cannot prove is private is treated as public, which is the safe direction: the cost of being
         * wrong here is a password crossing the internet in the clear.
         */
        private fun isPrivate(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".localhost")) return true
            if (LOCAL_SUFFIXES.any { host.endsWith(it) }) return true
            val octets = host.split('.')
            if (octets.size != 4) return false
            val n = octets.map { it.toIntOrNull() ?: return false }
            if (n.any { it !in 0..255 }) return false
            return n[0] == 127 ||
                n[0] == 10 ||
                (n[0] == 192 && n[1] == 168) ||
                (n[0] == 172 && n[1] in 16..31) ||
                (n[0] == 169 && n[1] == 254)
        }

        private fun failure(message: String): Result<String> = Result.failure(IllegalArgumentException(message))
    }
}
