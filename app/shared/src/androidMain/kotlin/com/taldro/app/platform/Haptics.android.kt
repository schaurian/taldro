package com.taldro.app.platform

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** One step of a primitive composition: the primitive id, its scale and the delay in ms before it. */
internal data class HapticStep(
    val primitive: Int,
    val scale: Float,
    val delayMs: Int,
)

/** What section 3.4 asks the vibrator for, as data, so the table is testable without a shadow. */
internal sealed interface HapticPattern {
    data class Primitives(
        val steps: List<HapticStep>,
    ) : HapticPattern

    data class OneShot(
        val millis: Long,
        val amplitude: Int,
    ) : HapticPattern

    data class Waveform(
        val timings: List<Long>,
        val repeat: Int,
    ) : HapticPattern
}

/** The vibrator, behind a seam: `AndroidHaptics` is then testable over a recorder. */
internal interface VibratorSeam {
    val hasVibrator: Boolean

    fun supportsPrimitives(vararg ids: Int): Boolean

    fun play(effect: VibrationEffect)
}

/** ADDED rises with the session count: 0.4 at the first row, 0.9 from the eleventh (3.4). */
internal fun addedScale(intensity: Float): Float = 0.4f + 0.5f * intensity.coerceIn(0f, 1f)

/** The whole of spec 3.4. `primitives` is `areAllPrimitivesSupported` on API 30+, false below. */
internal fun patternFor(
    feedback: Feedback,
    intensity: Float,
    primitives: Boolean,
): HapticPattern =
    when (feedback) {
        // Same on every API level (3.4).
        Feedback.ERROR -> HapticPattern.OneShot(120, 200)
        Feedback.RESOLVED ->
            if (primitives) {
                HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 0)))
            } else {
                HapticPattern.OneShot(20, 180)
            }
        Feedback.ADDED ->
            if (primitives) {
                val step = HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, addedScale(intensity), 0)
                HapticPattern.Primitives(listOf(step))
            } else {
                HapticPattern.OneShot(12, 120)
            }
        Feedback.CORRECTED ->
            if (primitives) {
                HapticPattern.Primitives(
                    listOf(
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 1f, 0),
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 60),
                    ),
                )
            } else {
                HapticPattern.Waveform(listOf(0L, 10L, 60L, 20L), -1)
            }
        Feedback.REFUSED ->
            if (primitives) {
                HapticPattern.Primitives(
                    listOf(
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 0),
                        HapticStep(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 1f, 80),
                    ),
                )
            } else {
                HapticPattern.Waveform(listOf(0L, 25L, 80L, 25L), -1)
            }
        Feedback.NEUTRAL ->
            if (primitives) {
                HapticPattern.Primitives(listOf(HapticStep(VibrationEffect.Composition.PRIMITIVE_TICK, 0.3f, 0)))
            } else {
                HapticPattern.OneShot(10, 80)
            }
    }

/**
 * Spec 7.3: `VibratorManager.defaultVibrator` on API 31+, `Vibrator` on 28–30; composition primitives when
 * `areAllPrimitivesSupported` says so (API 30+) and the 3.4 fallbacks otherwise.
 */
class AndroidHaptics internal constructor(
    private val vibrator: VibratorSeam,
) : Haptics {
    constructor(context: Context) : this(systemVibrator(context))

    override var enabled: Boolean = true

    override fun play(
        feedback: Feedback,
        intensity: Float,
    ) {
        if (!enabled || !vibrator.hasVibrator) return
        when (val pattern = patternFor(feedback, intensity, supportsPrimitives(feedback))) {
            is HapticPattern.OneShot ->
                vibrator.play(VibrationEffect.createOneShot(pattern.millis, pattern.amplitude))
            is HapticPattern.Waveform ->
                vibrator.play(VibrationEffect.createWaveform(pattern.timings.toLongArray(), pattern.repeat))
            is HapticPattern.Primitives -> {
                val composition = VibrationEffect.startComposition()
                pattern.steps.forEach { composition.addPrimitive(it.primitive, it.scale, it.delayMs) }
                vibrator.play(composition.compose())
            }
        }
    }

    /** The ids go to the seam as varargs, not as a spread array: detekt's SpreadOperator is active on main code. */
    private fun supportsPrimitives(feedback: Feedback): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return when (feedback) {
            Feedback.RESOLVED -> vibrator.supportsPrimitives(VibrationEffect.Composition.PRIMITIVE_CLICK)
            Feedback.ADDED, Feedback.NEUTRAL -> vibrator.supportsPrimitives(VibrationEffect.Composition.PRIMITIVE_TICK)
            Feedback.CORRECTED ->
                vibrator.supportsPrimitives(
                    VibrationEffect.Composition.PRIMITIVE_TICK,
                    VibrationEffect.Composition.PRIMITIVE_CLICK,
                )
            Feedback.REFUSED -> vibrator.supportsPrimitives(VibrationEffect.Composition.PRIMITIVE_LOW_TICK)
            Feedback.ERROR -> false
        }
    }
}

private fun systemVibrator(context: Context): VibratorSeam {
    val vibrator =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Vibrator::class.java)
        }
    return object : VibratorSeam {
        override val hasVibrator: Boolean = vibrator?.hasVibrator() == true

        override fun supportsPrimitives(vararg ids: Int): Boolean =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && vibrator?.areAllPrimitivesSupported(*ids) == true

        override fun play(effect: VibrationEffect) {
            vibrator?.vibrate(effect)
        }
    }
}

/** The Context comes from PlatformContext, which TaldroApplication fills before any graph exists (spec 7.4). */
actual fun haptics(): Haptics = AndroidHaptics(PlatformContext.context)
