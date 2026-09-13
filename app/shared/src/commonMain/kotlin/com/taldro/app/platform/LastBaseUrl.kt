package com.taldro.app.platform

/**
 * The last origin `BaseUrl` accepted, so SignIn prefills it after a sign-out and a restart (spec 4.1).
 * It sits beside the session record and never in it: `TokenStore.clear()` is right to drop a token and wrong to
 * drop a server address a self-hoster would then retype. Both calls are synchronous — `BaseUrl.set` writes from
 * whatever thread the field is on, and `AppGraph.boot` reads once per process.
 */
interface LastBaseUrl {
    fun read(): String?

    fun write(origin: String)

    /** What `AppGraph` builds unless the app shell passes one: nothing reaches disk, which is what a test wants. */
    class InMemory(
        private var stored: String? = null,
    ) : LastBaseUrl {
        override fun read(): String? = stored

        override fun write(origin: String) {
            stored = origin
        }
    }

    companion object {
        /** The one key, shared by both actuals. */
        const val KEY = "last_base_url"
    }
}

expect fun lastBaseUrl(): LastBaseUrl
