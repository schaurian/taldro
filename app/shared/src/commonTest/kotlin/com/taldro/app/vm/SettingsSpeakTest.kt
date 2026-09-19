package com.taldro.app.vm

import com.taldro.app.fake.FakeHaptics
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.SpeakPreference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * "Speak answers": what it stores, what it answers before anybody has touched it, and how a value from a
 * future version degrades.
 *
 * It is a plain Boolean and not slice 1's tri-state. The auto-draft switch needs a third value because it
 * defaults ON where the server has AI and OFF where it does not, so "never chosen" and "chosen false" are
 * different facts. This one defaults off everywhere, so they are the same fact and a third value would be a
 * distinction with nothing behind it.
 */
class SettingsSpeakTest {
    /**
     * OFF until somebody says otherwise -- unlike the draft switch, which defaults on where the server has AI
     * because drafting is what the person asked for by taking the photograph. A phone that starts talking was
     * not asked to.
     * Mutation (MUST-RUN, MA6 first half): default `SpeakPreference.InMemory`'s `stored` to `true` -> the
     * first two assertions fail.
     */
    @Test
    fun speaking_is_off_until_somebody_turns_it_on() {
        val store = SpeakPreference.InMemory()
        assertFalse(store.read())
        val preferences = ScannerPreferences(FakeHaptics(), speakStore = store)
        assertFalse(preferences.speakAnswers.value)
    }

    /**
     * A tap writes through to the store and publishes at once: the flow is what Settings renders AND what the
     * ask screen reads on the way in, and a write that only reached the store would leave the switch showing
     * the old position until the screen was rebuilt.
     * Mutation: drop `speakState.value = on` from `setSpeakAnswers` -> the second assertion reads `false`.
     */
    @Test
    fun a_tap_is_stored_and_published() {
        val store = SpeakPreference.InMemory()
        val preferences = ScannerPreferences(FakeHaptics(), speakStore = store)
        preferences.setSpeakAnswers(true)
        assertTrue(store.read())
        assertTrue(preferences.speakAnswers.value)
        preferences.setSpeakAnswers(false)
        assertFalse(store.read())
        assertFalse(preferences.speakAnswers.value)
    }

    /**
     * The value is a WIRE STRING, like `ThemeChoice.wire` and `HomeScope.wire`, so a value a future version
     * writes degrades to the default instead of throwing on somebody's phone at launch.
     * Mutation: make `fromWire` return `true` for an unknown string -> the third assertion fails.
     */
    @Test
    fun an_unknown_stored_value_degrades_to_off() {
        assertEquals(true, SpeakPreference.fromWire(SpeakPreference.ON))
        assertEquals(false, SpeakPreference.fromWire(SpeakPreference.OFF))
        assertEquals(false, SpeakPreference.fromWire("loudly"))
        assertEquals(false, SpeakPreference.fromWire(null))
    }
}
