package com.taldro.app.platform

import platform.UIKit.UIImpactFeedbackStyle
import platform.UIKit.UINotificationFeedbackType
import kotlin.test.Test
import kotlin.test.assertEquals

private class RecordingGenerators : FeedbackGenerators {
    val impacts = mutableListOf<Pair<UIImpactFeedbackStyle, Double>>()
    val notifications = mutableListOf<UINotificationFeedbackType>()
    var selections = 0

    val calls: Int get() = impacts.size + notifications.size + selections

    override fun impact(
        style: UIImpactFeedbackStyle,
        scale: Double,
    ) {
        impacts += style to scale
    }

    override fun notification(type: UINotificationFeedbackType) {
        notifications += type
    }

    override fun selection() {
        selections++
    }
}

/**
 * Kotlin/Native runs tests on the main thread, so `onMain` executes inline and every synchronous leg of
 * the table is observable here. CORRECTED's second impact is deliberately not asserted: it is a 60 ms
 * `dispatch_after` and would need the run loop pumped.
 */
class IosHapticsTest {
    @Test
    fun aDisabledHapticsPlaysNothing() {
        val recorder = RecordingGenerators()
        val haptics = IosHaptics(recorder)
        haptics.enabled = false
        Feedback.entries.forEach { haptics.play(it, 1f) }
        assertEquals(0, recorder.calls, "a disabled Haptics plays nothing (spec 3.4)")
    }

    @Test
    fun anEnabledHapticsPlaysEveryFeedback() {
        val recorder = RecordingGenerators()
        val haptics = IosHaptics(recorder)
        Feedback.entries.forEach { haptics.play(it, 1f) }
        // RESOLVED, ADDED, CORRECTED -> impact; REFUSED, ERROR -> notification; NEUTRAL -> selection.
        assertEquals(3, recorder.impacts.size)
        assertEquals(2, recorder.notifications.size)
        assertEquals(1, recorder.selections)
    }

    @Test
    fun addedScalesWithTheSessionCount() {
        val recorder = RecordingGenerators()
        val haptics = IosHaptics(recorder)
        haptics.play(Feedback.ADDED, 0f)
        haptics.play(Feedback.ADDED, 1f)
        // A tolerance because the scale crosses Float -> Double: 0.4f.toDouble() is 0.4000000059604645.
        assertEquals(0.4, recorder.impacts[0].second, TOLERANCE)
        assertEquals(0.9, recorder.impacts[1].second, TOLERANCE)
        assertEquals(
            listOf(UIImpactFeedbackStyle.UIImpactFeedbackStyleLight, UIImpactFeedbackStyle.UIImpactFeedbackStyleLight),
            recorder.impacts.map { it.first },
        )
    }

    @Test
    fun resolvedIsAMediumImpactAtFullStrength() {
        val recorder = RecordingGenerators()
        IosHaptics(recorder).play(Feedback.RESOLVED, 0f)
        assertEquals(UIImpactFeedbackStyle.UIImpactFeedbackStyleMedium to 1.0, recorder.impacts.single())
    }

    @Test
    fun refusedWarnsAndErrorErrs() {
        val recorder = RecordingGenerators()
        val haptics = IosHaptics(recorder)
        haptics.play(Feedback.REFUSED, 1f)
        haptics.play(Feedback.ERROR, 1f)
        assertEquals(
            listOf(
                UINotificationFeedbackType.UINotificationFeedbackTypeWarning,
                UINotificationFeedbackType.UINotificationFeedbackTypeError,
            ),
            recorder.notifications,
        )
    }

    private companion object {
        const val TOLERANCE = 1e-6
    }
}
