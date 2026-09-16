package com.taldro.app.platform

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSThread
import platform.UIKit.UIImpactFeedbackGenerator
import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UINotificationFeedbackGenerator
import platform.UIKit.UINotificationFeedbackType
import platform.UIKit.UISelectionFeedbackGenerator
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_after
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_time

/**
 * UIKit's three feedback generators behind a seam, so [IosHaptics] is testable over a recorder — the
 * same shape `VibratorSeam` gives `AndroidHaptics` (`Haptics.android.kt`). Without it the `enabled`
 * rule has no observable effect and nothing can prove a disabled Haptics plays nothing.
 */
internal interface FeedbackGenerators {
    fun impact(
        style: UIImpactFeedbackStyle,
        scale: Double,
    )

    fun notification(type: UINotificationFeedbackType)

    fun selection()
}

private object UiKitGenerators : FeedbackGenerators {
    override fun impact(
        style: UIImpactFeedbackStyle,
        scale: Double,
    ) = UIImpactFeedbackGenerator(style).impactOccurredWithIntensity(scale)

    override fun notification(type: UINotificationFeedbackType) =
        UINotificationFeedbackGenerator().notificationOccurred(type)

    override fun selection() = UISelectionFeedbackGenerator().selectionChanged()
}

/**
 * Spec 3.4's six feedbacks over UIKit's three generators. The mapping is chosen so the pairs that mean
 * opposite things stay distinguishable by feel, exactly as the Android table keeps REFUSED (two low
 * ticks) apart from ERROR (a 120 ms buzz).
 *
 * Every call hops to the main queue: UIKit's feedback generators are main-thread-only, and the pipeline
 * plays haptics from `stateDispatcher`, which is a background worker.
 */
class IosHaptics internal constructor(
    private val generators: FeedbackGenerators,
) : Haptics {
    constructor() : this(UiKitGenerators)

    override var enabled: Boolean = true

    override fun play(
        feedback: Feedback,
        intensity: Float,
    ) {
        if (!enabled) return
        onMain {
            when (feedback) {
                Feedback.RESOLVED -> generators.impact(UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium, 1.0)
                Feedback.ADDED ->
                    generators.impact(
                        UIImpactFeedbackStyle.UIImpactFeedbackStyleLight,
                        addedScale(intensity).toDouble(),
                    )
                Feedback.CORRECTED -> {
                    generators.impact(UIImpactFeedbackStyle.UIImpactFeedbackStyleLight, 1.0)
                    // 60 ms, the same gap the Android CORRECTED composition uses between tick and click.
                    after(CORRECTED_GAP_MS) {
                        generators.impact(UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium, 1.0)
                    }
                }
                Feedback.REFUSED ->
                    generators.notification(UINotificationFeedbackType.UINotificationFeedbackTypeWarning)
                Feedback.NEUTRAL -> generators.selection()
                Feedback.ERROR -> generators.notification(UINotificationFeedbackType.UINotificationFeedbackTypeError)
            }
        }
    }

    @OptIn(ExperimentalForeignApi::class)
    private fun after(
        millis: Long,
        block: () -> Unit,
    ) = dispatch_after(dispatch_time(DISPATCH_TIME_NOW, millis * NANOS_PER_MS), dispatch_get_main_queue()) { block() }

    private fun onMain(block: () -> Unit) {
        if (NSThread.isMainThread) block() else after(0L, block)
    }

    private companion object {
        const val CORRECTED_GAP_MS = 60L
        const val NANOS_PER_MS = 1_000_000L
    }
}

actual fun haptics(): Haptics = IosHaptics()
