package com.taldro.app.android

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.core.view.WindowInsetsControllerCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.taldro.app.android.debug.DebugGraph
import com.taldro.app.platform.ThemeChoice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The system bars follow the in-app theme, not the system one (spec 4.8).
 *
 * The defect this pins: `values/themes.xml` sets `android:windowLightStatusBar=true` and
 * `values-night/themes.xml` sets `false`, so the bar's appearance was picked by the `-night` resource qualifier —
 * the *system* theme — while the app painted its ground from `ThemeChoice`. Settings on **Dark** under a light
 * system therefore drew the clock and the status icons black on a near-black bar, and they vanished. Nothing in
 * the app called `WindowInsetsControllerCompat` at all.
 *
 * This is an instrumented test and not a unit test because the thing under test is a property of a real `Window`:
 * the assertion reads `isAppearanceLightStatusBars` back off the Activity's own insets controller, which is what
 * the platform draws the icons from — no stand-in for it exists off a device.
 *
 * It flips the choice on the **live** graph rather than launching twice, because "reacts to a change" is the half
 * of the fix a startup-only `enableEdgeToEdge`/`onCreate` call would get wrong; `DARK -> LIGHT -> DARK` also
 * catches an effect that fires once and then latches.
 */
@RunWith(AndroidJUnit4::class)
class StatusBarAppearanceTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private val application: TaldroApplication = ApplicationProvider.getApplicationContext()

    private lateinit var scenario: ActivityScenario<MainActivity>

    /**
     * The launch extras, kept so the test can ask `TaldroApplication` for *this* Activity's graph: `graph(extras)`
     * is cached per `Extras`, so the same value answers the instance `MainActivity.onCreate` is composing over
     * instead of building a second graph under the running UI.
     */
    private val extras = Extras(baseUrl = "https://bars-${System.nanoTime()}.taldro.test", forceNoIndex = false)

    @Before
    fun launch() {
        // The canned engine, installed before the Activity exists (the reason `SmokeTest` spells out): a launch
        // over the real OkHttp engine would spend `boot()` in DNS timeouts for a host that does not resolve.
        DebugGraph.engineOverride = SmokeApi.engine()
        val intent =
            Intent(application, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                .putExtra(LaunchExtras.BASE_URL, extras.baseUrl)
        scenario = ActivityScenario.launch(intent)
    }

    @After
    fun close() {
        // `ThemePreference` persists to SharedPreferences and this APK is not reinstalled between classes or
        // before the Maestro passes, so a leaked `DARK` would be the next lane's mystery. Reset before closing.
        choose(ThemeChoice.SYSTEM)
        scenario.close()
        DebugGraph.engineOverride = null
    }

    @Test
    fun the_system_bars_follow_the_in_app_theme_choice() {
        choose(ThemeChoice.DARK)
        assertAppearance(light = false, message = "Dark: the bars must draw LIGHT icons over the dark ground")

        choose(ThemeChoice.LIGHT)
        assertAppearance(light = true, message = "Light: the bars must draw DARK icons over the light ground")

        choose(ThemeChoice.DARK)
        assertAppearance(light = false, message = "Dark again: the effect re-runs on every change, it does not latch")
    }

    private fun choose(choice: ThemeChoice) {
        application.graph(extras).preferences.setTheme(choice)
    }

    /**
     * The choice reaches the composition through a `StateFlow`, so the effect lands a frame or two after
     * `setTheme` returns: settle first, then assert. When the effect is missing altogether this spends the
     * timeout and the assertions report what the window actually carries.
     */
    private fun assertAppearance(
        light: Boolean,
        message: String,
    ) {
        val deadline = System.nanoTime() + TIMEOUT_MS * NANOS_PER_MS
        var seen = appearance()
        while (seen.first != light && System.nanoTime() < deadline) {
            compose.waitForIdle()
            seen = appearance()
        }
        assertEquals("$message — status bar", light, seen.first)
        assertEquals("$message — navigation bar", light, seen.second)
    }

    /**
     * `isAppearanceLightStatusBars` to `isAppearanceLightNavigationBars`, read off the Activity's live window.
     * Read inside `onActivity` so both booleans come off the main thread, which is the only thread allowed to
     * touch the view root the compat controller delegates to.
     */
    private fun appearance(): Pair<Boolean, Boolean> {
        var result = false to false
        scenario.onActivity { activity ->
            val controller = WindowInsetsControllerCompat(activity.window, activity.window.decorView)
            result = controller.isAppearanceLightStatusBars to controller.isAppearanceLightNavigationBars
        }
        return result
    }

    private companion object {
        /** Generous for the same reason `SmokeTest`'s is: the e2e AVD is software-rendered and shares its host. */
        const val TIMEOUT_MS = 10_000L
        const val NANOS_PER_MS = 1_000_000L
    }
}
