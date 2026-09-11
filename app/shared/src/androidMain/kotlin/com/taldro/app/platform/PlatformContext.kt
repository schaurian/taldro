package com.taldro.app.platform

import android.app.Application
import android.content.Context

/** The Context Android actuals read (spec 7.4). `TaldroApplication.onCreate` initialises it before any graph exists. */
object PlatformContext {
    @Volatile
    private var application: Application? = null

    fun init(app: Application) {
        application = app
    }

    val context: Context
        get() = checkNotNull(application) { "PlatformContext.init(application) must run before the app graph is built" }
}
