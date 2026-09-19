package com.taldro.app.platform

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The preferences Settings owns (spec 4.8): haptics, keep-screen-on and the theme.
 *
 * The first two are in memory — nothing in the design asks for them to survive a restart, and the stores that do
 * persist ([LastBaseUrl], [ThemePreference]) each answer a line of their own. `keepAwake` is what `KeepScreenOn`
 * reads while `Scan` is visible (spec 3.3); [theme] is what `TaldroApp` resolves into `TaldroTheme(darkTheme)`,
 * and it *is* persisted, because a phone that forgets it is in dark mode every time it is restarted is worse
 * than one that never offered the choice.
 */
class ScannerPreferences(
    private val haptics: Haptics,
    private val themeStore: ThemePreference = ThemePreference.InMemory(),
    private val homeStore: HomePreference = HomePreference.InMemory(),
    private val aiStore: AiPreference = AiPreference.InMemory(),
    private val speakStore: SpeakPreference = SpeakPreference.InMemory(),
) {
    private val hapticsState = MutableStateFlow(haptics.enabled)
    val hapticsEnabled: StateFlow<Boolean> = hapticsState.asStateFlow()

    private val keepAwakeState = MutableStateFlow(true)
    val keepAwake: StateFlow<Boolean> = keepAwakeState.asStateFlow()

    /** Read once, at construction: the store is synchronous and this runs before the first composition. */
    private val themeState = MutableStateFlow(themeStore.read())
    val theme: StateFlow<ThemeChoice> = themeState.asStateFlow()

    /**
     * Read once, at construction, like [theme]: Settings composes from it on its first frame. It stays a
     * NULLABLE boolean all the way to the screen -- `com.taldro.app.ai.autoDraftEnabled` is the one place
     * that resolves "never chosen" against what the server can actually do.
     */
    private val autoDraftState = MutableStateFlow(aiStore.read())
    val autoDraftChoice: StateFlow<Boolean?> = autoDraftState.asStateFlow()

    fun setAutoDraft(on: Boolean) {
        aiStore.write(on)
        autoDraftState.value = on
    }

    /** Read once, at construction, like [theme]: the ask screen reads it on its first frame. */
    private val speakState = MutableStateFlow(speakStore.read())

    /** Whether an answer is read aloud (slice 2). Off until somebody turns it on. */
    val speakAnswers: StateFlow<Boolean> = speakState.asStateFlow()

    fun setSpeakAnswers(on: Boolean) {
        speakStore.write(on)
        speakState.value = on
    }

    fun setHaptics(on: Boolean) {
        haptics.enabled = on
        hapticsState.value = on
    }

    fun setKeepAwake(on: Boolean) {
        keepAwakeState.value = on
    }

    fun setTheme(choice: ThemeChoice) {
        themeStore.write(choice)
        themeState.value = choice
    }

    /** Read once, at construction, like [theme]: Home composes from it on its first frame. */
    private val homeState = MutableStateFlow(homeStore.read())

    /** Home's scope, sort and rows/cards choice (redesign 3.1), persisted per device. */
    val homeView: StateFlow<HomeView> = homeState.asStateFlow()

    fun setHomeScope(scope: HomeScope) = writeHome(homeState.value.copy(scope = scope))

    fun setHomeSort(sort: HomeSort) = writeHome(homeState.value.copy(sort = sort))

    fun setHomeLayout(layout: HomeLayout) = writeHome(homeState.value.copy(layout = layout))

    private fun writeHome(view: HomeView) {
        homeStore.write(view)
        homeState.value = view
    }
}
