package com.taldro.app.android

import android.app.Application
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.PlatformContext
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
     * intent and not with the process. Later calls return the same graph whatever extras they carry.
     */
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built ?: AppGraph(
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
            ).also { built = it }
        }
}
