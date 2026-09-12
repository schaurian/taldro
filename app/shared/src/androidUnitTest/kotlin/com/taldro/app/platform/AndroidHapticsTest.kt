package com.taldro.app.platform

import android.content.Context
import android.os.VibrationEffect
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The haptic table of spec 3.4, asserted on the pure mapping rather than on a shadow's internals, plus the two things
 * only a real Context can show: that `enabled = false` reaches the vibrator with nothing, and that API 28 (minSdk)
 * resolves a vibrator at all.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AndroidHapticsTest {
    private class RecordingVibrator(
        override val hasVibrator: Boolean = true,
        private val primitives: Boolean = true,
    ) : VibratorSeam {
        val effects = mutableListOf<VibrationEffect>()

        override fun supportsPrimitives(vararg ids: Int): Boolean = primitives

        override fun play(effect: VibrationEffect) {
            effects += effect
        }
    }

    @Test
    fun primitiveTableOfSection34() {
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 0))),
            patternFor(Feedback.RESOLVED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.4f, 0))),
            patternFor(Feedback.ADDED, 0f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.9f, 0))),
            patternFor(Feedback.ADDED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(
                listOf(
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 1f, 0),
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 60),
                ),
            ),
            patternFor(Feedback.CORRECTED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(
                listOf(
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 0),
                    HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 80),
                ),
            ),
            patternFor(Feedback.REFUSED, 1f, primitives = true),
        )
        assertEquals(
            HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.3f, 0))),
            patternFor(Feedback.NEUTRAL, 1f, primitives = true),
        )
        assertEquals(HapticPattern.OneShot(120, 200), patternFor(Feedback.ERROR, 1f, primitives = true))
    }

    @Test
    fun fallbackTableOfSection34() {
        assertEquals(HapticPattern.OneShot(20, 180), patternFor(Feedback.RESOLVED, 1f, primitives = false))
        assertEquals(HapticPattern.OneShot(12, 120), patternFor(Feedback.ADDED, 1f, primitives = false))
        assertEquals(
            HapticPattern.Waveform(listOf(0L, 10L, 60L, 20L), -1),
            patternFor(Feedback.CORRECTED, 1f, primitives = false),
        )
        assertEquals(
            HapticPattern.Waveform(listOf(0L, 25L, 80L, 25L), -1),
            patternFor(Feedback.REFUSED, 1f, primitives = false),
        )
        assertEquals(HapticPattern.OneShot(10, 80), patternFor(Feedback.NEUTRAL, 1f, primitives = false))
        assertEquals(HapticPattern.OneShot(120, 200), patternFor(Feedback.ERROR, 1f, primitives = false))
    }

    @Test
    fun addedRisesWithTheSessionCountAndIsClamped() {
        assertEquals(0.4f, addedScale(-1f), 0.001f)
        assertEquals(0.65f, addedScale(0.5f), 0.001f)
        assertEquals(0.9f, addedScale(2f), 0.001f)
    }

    @Test
    fun disabledPlaysNothingAndEnabledPlaysOnce() {
        val seam = RecordingVibrator()
        val haptics = AndroidHaptics(seam)
        haptics.enabled = false
        haptics.play(Feedback.RESOLVED)
        assertTrue(seam.effects.isEmpty())
        haptics.enabled = true
        haptics.play(Feedback.ERROR)
        assertEquals(1, seam.effects.size)
    }

    @Test
    fun aDeviceWithoutAVibratorIsSilent() {
        val seam = RecordingVibrator(hasVibrator = false)
        AndroidHaptics(seam).play(Feedback.RESOLVED)
        assertTrue(seam.effects.isEmpty())
    }

    @Test
    @Config(sdk = [28])
    fun minSdkResolvesAVibratorAndPlays() {
        // The type argument is required: the test also sees the internal VibratorSeam constructor, so without it
        // Kotlin cannot pick T for getApplicationContext<T : Context>() between the two overloads.
        val haptics = AndroidHaptics(ApplicationProvider.getApplicationContext<Context>())
        haptics.play(Feedback.ERROR)
        haptics.play(Feedback.CORRECTED)
    }
}
