package com.taldro.app.vm

import com.taldro.app.ai.AiCapability
import com.taldro.app.ai.autoDraftEnabled
import com.taldro.app.fake.FakeHaptics
import com.taldro.app.fake.TestGraph
import com.taldro.app.platform.AiPreference
import com.taldro.app.platform.ScannerPreferences
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The stored AI switch. It is a TRI-STATE, and the whole point of these three cases is that "never chosen"
 * survives as its own value: the spec's default is ON, but only where the server has AI, so a first launch
 * against a provider-less instance must not be recorded as a choice the person never made.
 */
class SettingsAiTest {
    /** The capability of a server with drafts and nothing else: what slice 1's cases have always meant. */
    private val draftsOnly = AiCapability(drafts = true, ask = false, generic = false, smartSearch = false)

    /**
     * Nothing stored means nothing stored -- and, resolved against a server that HAS drafts, that reads ON.
     * Mutation: have `AiPreference.InMemory` default `stored` to `false` -> `assertNull(store.read())` fails.
     */
    @Test
    fun an_untouched_preference_has_no_value_at_all() {
        val store = AiPreference.InMemory()
        assertNull(store.read())
        val preferences = ScannerPreferences(FakeHaptics(), aiStore = store)
        assertNull(preferences.autoDraftChoice.value)
        assertEquals(true, autoDraftEnabled(preferences.autoDraftChoice.value, draftsOnly))
    }

    /**
     * A tap reaches the store AND the flow. One without the other is a switch that springs back on the next
     * launch, or one that does not move until it does.
     * Mutation: drop `aiStore.write(on)` from `setAutoDraft` -> `assertEquals(false, store.read())` fails.
     */
    @Test
    fun a_tap_is_stored_and_published() {
        val store = AiPreference.InMemory()
        val preferences = ScannerPreferences(FakeHaptics(), aiStore = store)
        preferences.setAutoDraft(false)
        assertEquals(false, store.read())
        assertEquals(false, preferences.autoDraftChoice.value)
        assertEquals(false, autoDraftEnabled(preferences.autoDraftChoice.value, draftsOnly))
        preferences.setAutoDraft(true)
        assertEquals(true, store.read())
        assertEquals(true, preferences.autoDraftChoice.value)
    }

    /**
     * A value this version does not know degrades to "never chosen", never to `false`: a store written by a
     * future version must not silently read as a choice against AI.
     * Mutation: make `fromWire` return `wire == ON` -> `assertNull(AiPreference.fromWire("maybe"))` fails.
     */
    @Test
    fun an_unknown_stored_value_degrades_to_never_chosen() {
        assertEquals(true, AiPreference.fromWire(AiPreference.ON))
        assertEquals(false, AiPreference.fromWire(AiPreference.OFF))
        assertNull(AiPreference.fromWire("maybe"))
        assertNull(AiPreference.fromWire(null))
    }

    private fun myAi(remaining: Long?) =
        buildJsonObject {
            put("access", JsonPrimitive(if (remaining == null) "all" else "taste"))
            put("ai_consent_at", JsonPrimitive(com.taldro.app.fake.CONSENTED_AT))
            put("taste_remaining", remaining?.let { JsonPrimitive(it) } ?: JsonNull)
        }

    /** Signs in and opens Settings, with the server document the case wants already in place. */
    private suspend fun TestScope.settings(
        g: TestGraph,
        drafts: Boolean,
        generic: Boolean = false,
    ): SettingsViewModel {
        g.server.setServer(drafts = drafts, generic = generic)
        val owner = g.server.addUser("owner@taldro.test")
        val home = g.server.addInventory("Home", owner)
        g.graph.baseUrl.set("https://api.example")
        g.signedIn(owner, home.id)
        // Built directly, not through `AppGraph.settingsViewModel()`: that factory reads `appVersion()`,
        // which needs a `PlatformContext` no unit test has. Every other Settings rig does the same.
        val vm =
            SettingsViewModel(
                session = g.session,
                account = g.graph.account,
                inventories = g.graph.inventories,
                exports = g.graph.exports,
                active = g.active,
                preferences = g.graph.preferences,
                ai = g.graph.aiRepo,
                verification = g.graph.verification,
                capabilities = g.graph.capabilities,
                baseUrl = g.graph.baseUrl,
                version = "1.4.0",
                scope = g.scope,
            )
        advanceUntilIdle()
        return vm
    }

    /**
     * The rule the whole slice rests on: with `ai.drafts` false there is no block, no switch and no line --
     * and the switch state behind them is off, so nothing downstream can read it as permission.
     * Mutation: hard-code `aiDrafts = true` in the AI collector -> `assertFalse(state.aiDrafts)` fails.
     */
    @Test
    fun a_server_without_ai_shows_no_ai_settings() =
        runTest {
            val sh = TestGraph(scheduler = testScheduler)
            val vm = settings(sh, drafts = false)
            val state = vm.state.value
            assertFalse(state.aiDrafts)
            assertNull(state.aiCounter)
            assertFalse(state.autoDraft, "a switch that cannot be honoured is never on")
            sh.close()
        }

    /**
     * A server that has it shows all three, and the paragraph names the provider the operator configured.
     * Mutation: make `aiPrivacy` read `AiCopy.privacy(false)` -> the `endsWith` assertion fails.
     */
    @Test
    fun a_server_with_ai_shows_the_switch_the_counter_and_the_paragraph() =
        runTest {
            val sh = TestGraph(scheduler = testScheduler)
            sh.server.respond("GET", "/me/ai", 200, myAi(3))
            val vm = settings(sh, drafts = true, generic = true)
            val state = vm.state.value
            assertTrue(state.aiDrafts)
            assertTrue(state.autoDraft)
            assertTrue(state.aiGeneric)
            assertEquals("3 AI actions left", state.aiCounter)
            assertTrue(state.aiPrivacy.endsWith("Provider: your own endpoint."), state.aiPrivacy)
            sh.close()
        }

    /**
     * `taste_remaining: null` means "no counter applies to you", never "none left". A zero there would tell
     * somebody with unlimited access that they have run out.
     * Mutation: make `aiCounter` read `AiCopy.aiActionsLeft(myAi?.tasteRemaining ?: 0)` -> `assertNull` fails.
     */
    @Test
    fun no_allowance_means_no_counter_and_not_a_zero() =
        runTest {
            val sh = TestGraph(scheduler = testScheduler)
            sh.server.respond("GET", "/me/ai", 200, myAi(null))
            val vm = settings(sh, drafts = true)
            assertNull(vm.state.value.aiCounter)
            assertTrue(vm.state.value.aiDrafts)
            sh.close()
        }

    /**
     * The tap reaches the STORE, not only the state: a switch that springs back on the next launch is worse
     * than one that never moved.
     * Mutation: make `setAutoDraft` update only `mutable` -> `assertEquals(false, store.read())` fails.
     */
    @Test
    fun the_settings_tap_is_written_through_to_the_store() =
        runTest {
            val store = AiPreference.InMemory()
            val sh = TestGraph(scheduler = testScheduler, aiPreference = store)
            sh.server.respond("GET", "/me/ai", 200, myAi(9))
            val vm = settings(sh, drafts = true)
            vm.setAutoDraft(false)
            advanceUntilIdle()
            assertEquals(false, store.read())
            assertFalse(vm.state.value.autoDraft)
            sh.close()
        }
}
