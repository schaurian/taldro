package com.taldro.app.platform

import io.ktor.client.engine.HttpClientEngine

/**
 * The Darwin engine arrives with the iOS port (spec 7.5). The actual exists now only because an `expect` must be
 * implemented for every declared target; v1 ships no iOS binary, so nothing calls it. See "Plan defects found" 3.
 *
 * No gate compiles this file today: `:shared:compileCommonMainKotlinMetadata`, which is what `app:lint` and the CI
 * `app` job run, compiles common metadata only, and the plan's Global Constraints keep the Apple compile tasks out
 * of every gate, task and CI job. The tasks that do compile it are `:shared:compileKotlinIosArm64` and
 * `:shared:compileKotlinIosSimulatorArm64` — and both of those succeed on this project's Linux hosts as well as on
 * a Mac (the Kotlin/Native Linux distribution ships the `ios_arm64` and `ios_simulator_arm64` platform klibs), so
 * the exclusion is a plan decision, not a platform limit. Raise it with the plan owner rather than assuming the
 * check is impossible.
 */
actual fun httpEngine(): HttpClientEngine =
    throw NotImplementedError("The Darwin engine arrives with the iOS port (spec 7.5)")
