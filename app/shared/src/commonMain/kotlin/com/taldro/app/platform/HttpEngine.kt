package com.taldro.app.platform

import io.ktor.client.engine.HttpClientEngine

/** The engine `TaldroClient` runs on: OkHttp on Android, Darwin when the iOS port lands (spec 7.4). */
expect fun httpEngine(): HttpClientEngine
