package com.taldro.app.platform

import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.darwin.Darwin

/**
 * NSURLSession, through ktor's Darwin engine (spec 7.4). The OkHttp actual's twin: the same timeouts,
 * headers and bearer are configured once in `TaldroClient`, and nothing about them is platform-specific.
 */
actual fun httpEngine(): HttpClientEngine = Darwin.create()
