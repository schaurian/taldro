package com.taldro.app.platform

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle

/** The Context Android actuals read (spec 7.4). `TaldroApplication.onCreate` initialises it before any graph exists. */
object PlatformContext {
    @Volatile
    private var application: Application? = null

    @Volatile
    private var foreground: Activity? = null

    fun init(app: Application) {
        application = app
        app.registerActivityLifecycleCallbacks(Tracker)
    }

    val context: Context
        get() = checkNotNull(application) { "PlatformContext.init(application) must run before the app graph is built" }

    /**
     * The Activity on screen, or null when none is. `PrintManager.print` throws for any other Context — the
     * print dialog is attached to a window — so `printLabels` has to have this one and cannot make do with
     * [context].
     */
    val activity: Activity?
        get() = foreground

    private object Tracker : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            foreground = activity
        }

        override fun onActivityPaused(activity: Activity) {
            if (foreground === activity) foreground = null
        }

        override fun onActivityCreated(
            activity: Activity,
            savedInstanceState: Bundle?,
        ) = Unit

        override fun onActivityStarted(activity: Activity) = Unit

        override fun onActivityStopped(activity: Activity) = Unit

        override fun onActivitySaveInstanceState(
            activity: Activity,
            outState: Bundle,
        ) = Unit

        override fun onActivityDestroyed(activity: Activity) {
            if (foreground === activity) foreground = null
        }
    }
}
