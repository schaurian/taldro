package com.taldro.app.fake

import com.taldro.app.platform.AppClock
import kotlin.time.Duration
import kotlin.time.Instant

/** A clock the test moves by hand (README test harness, task 3). */
class FakeClock(
    start: Instant = Instant.parse("2026-09-11T00:00:00Z"),
) : AppClock {
    private var current: Instant = start

    override fun now(): Instant = current

    fun advance(by: Duration) {
        current += by
    }

    fun set(to: Instant) {
        current = to
    }
}
