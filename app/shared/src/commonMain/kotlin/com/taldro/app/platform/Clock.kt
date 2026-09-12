package com.taldro.app.platform

import kotlin.time.Clock
import kotlin.time.Instant

/** The only clock the app reads, so tests inject [com.taldro.app.fake.FakeClock] instead of the system clock. */
fun interface AppClock {
    fun now(): Instant
}

/** The real clock. kotlinx-datetime 0.7 aliases its `Instant`/`Clock` to `kotlin.time`, so this is the same type. */
object SystemClock : AppClock {
    override fun now(): Instant = Clock.System.now()
}
