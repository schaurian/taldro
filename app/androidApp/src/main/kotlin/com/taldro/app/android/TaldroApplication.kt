package com.taldro.app.android

import android.app.Application
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.PlatformContext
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
     * Built once, on the first Activity, because `force_no_index` (and, from task 3, `base_url`) arrive with the launch
     * intent and not with the process.
     *
     * Later calls return the same graph whatever extras they carry, which is a hazard task 3 inherits: the process
     * outlives the Activity, so a warm relaunch carrying a *different* `base_url` is silently ignored and the app
     * keeps talking to the server the first launch chose, saying nothing. Task 2 only makes the graph hold a
     * `BaseUrl`; nothing reads `extras.baseUrl` yet, so nothing is stale until task 3 wires the extra in. The task
     * that does must also decide what a changed extra means here — rebuild the graph, or re-point `BaseUrl` on the
     * existing one — because from then on the debug and end-to-end flows depend on it.
     */
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built ?: AppGraph(
                engine = httpEngine(),
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
            ).also { built = it }
        }
}
