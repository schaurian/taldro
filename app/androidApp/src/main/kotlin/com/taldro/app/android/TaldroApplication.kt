package com.taldro.app.android

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.activity.ComponentActivity
import coil3.SingletonImageLoader
import com.taldro.app.auth.tokenStore
import com.taldro.app.di.AppGraph
import com.taldro.app.images.imageLoader
import com.taldro.app.platform.PlatformContext
import com.taldro.app.platform.SystemClock
import com.taldro.app.platform.haptics
import com.taldro.app.scan.NfcTagScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toPath

class TaldroApplication : Application() {
    /** The application scope: outlives every Activity and every pipeline reset (spec 6.2). */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()
    private var built: AppGraph? = null

    /** The Activity reader mode and, later, CameraX bind to. Written on the main thread, read from arm()/disarm(). */
    @Volatile
    var foregroundActivity: ComponentActivity? = null
        private set

    val nfc: NfcTagScanner by lazy { NfcTagScanner(activityProvider = { foregroundActivity }) }

    override fun onCreate() {
        super.onCreate()
        PlatformContext.init(this)
        registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    foregroundActivity = activity as? ComponentActivity
                    nfc.onAdapterStateChanged()
                }

                override fun onActivityPaused(activity: Activity) {
                    if (foregroundActivity === activity) foregroundActivity = null
                }

                override fun onActivityCreated(
                    activity: Activity,
                    state: Bundle?,
                ) = Unit

                override fun onActivityStarted(activity: Activity) = Unit

                override fun onActivityStopped(activity: Activity) = Unit

                override fun onActivitySaveInstanceState(
                    activity: Activity,
                    out: Bundle,
                ) = Unit

                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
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
                engine = BuildHooks.httpEngine(),
                tokenStore = tokenStore(),
                scanner = BuildHooks.tagScanner(nfc),
                codeScanner = null,
                haptics = haptics(),
                clock = SystemClock,
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
                imageLoaderFactory = { client, baseUrl ->
                    imageLoader(this, client, baseUrl, cacheDir.resolve("taldro_images").absolutePath.toPath())
                },
                launchBaseUrl = extras.baseUrl,
            ).also { graph ->
                built = graph
                graph.images?.let { loader -> SingletonImageLoader.setSafe { loader } }
            }
        }
}
