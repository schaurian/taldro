package com.taldro.app.android

import android.app.Application
import com.taldro.app.auth.tokenStore
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.PlatformContext
import com.taldro.app.platform.SystemClock
import com.taldro.app.platform.httpEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class TaldroApplication : Application() {
    /** The application scope: outlives every Activity and every pipeline reset (spec 6.2). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var built: AppGraph? = null

    override fun onCreate() {
        super.onCreate()
        PlatformContext.init(this)
    }

    /**
     * Built once, on the first Activity, because `force_no_index` and `base_url` arrive with the launch intent and not
     * with the process. `AppGraph.boot()` applies `base_url` (spec 9.3), wiping a stored session whose origin differs.
     *
     * Later calls still return the same graph whatever extras they carry, so a warm relaunch with a *different*
     * `base_url` keeps the origin the first launch chose. Every Maestro flow launches with `clearState: true`, which
     * starts a fresh process, so the flows never meet it; one graph per distinct `Extras` arrives with task 7
     * (ruling S3), when instrumented tests start sharing a process with different extras.
     */
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built ?: AppGraph(
                engine = httpEngine(),
                tokenStore = tokenStore(),
                clock = SystemClock,
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
                launchBaseUrl = extras.baseUrl,
            ).also { built = it }
        }
}
