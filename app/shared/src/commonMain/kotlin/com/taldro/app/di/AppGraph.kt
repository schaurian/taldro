package com.taldro.app.di

import com.taldro.app.net.BaseUrl
import com.taldro.app.net.TaldroClient
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope

/**
 * Everything by constructor, in the order of the plan's "Shared interfaces > di" section, with no lateinit and no
 * lazy proxy. Task 1 held the three values the shell needs; task 2 adds the engine, `BaseUrl` and `TaldroClient`.
 * Every later task inserts its parameters and properties at the position that section fixes (tokenStore, clock: 3;
 * scanner, codeScanner, haptics: 5; imageLoaderFactory: 6) and the order never changes afterwards.
 */
class AppGraph(
    engine: HttpClientEngine,
    val scope: CoroutineScope,
    val debug: Boolean,
    val forceNoIndex: Boolean,
) {
    val baseUrl: BaseUrl = BaseUrl()

    /**
     * The token is read at request time, never captured: task 3 replaces this lambda with
     * `{ session.current.value?.token }` and assigns `client.onUnauthorized` as the last statement of `init`.
     */
    val client: TaldroClient = TaldroClient(baseUrl.value, { null }, engine, debug)
}
