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
import com.taldro.app.platform.aiPreference
import com.taldro.app.platform.haptics
import com.taldro.app.platform.homePreference
import com.taldro.app.platform.importResume
import com.taldro.app.platform.lastBaseUrl
import com.taldro.app.platform.printPreference
import com.taldro.app.platform.receiptFiles
import com.taldro.app.platform.speakPreference
import com.taldro.app.platform.themePreference
import com.taldro.app.scan.MlKitCodeScanner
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
    private var builtFrom: Extras? = null

    /** The Activity reader mode and, later, CameraX bind to. Written on the main thread, read from arm()/disarm(). */
    @Volatile
    var foregroundActivity: ComponentActivity? = null
        private set

    val nfc: NfcTagScanner by lazy { NfcTagScanner(activityProvider = { foregroundActivity }) }

    /**
     * One CameraX session per process: the QR scanner, the `Photo` preview and its `ImageCapture` share it.
     * A property of the Application and not something `graph()` builds: a launch whose `Extras` differ gets a
     * new graph, and every one of those graphs must share this one scanner.
     */
    val code: MlKitCodeScanner by lazy { MlKitCodeScanner(this, { foregroundActivity }) }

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
     * Built once per distinct `Extras`. `base_url` and `force_no_index` arrive with the launch intent, not with the
     * process, and `BuildHooks.httpEngine()` reads `DebugGraph.engineOverride` at build time — so a launch whose
     * extras differ from the ones in force gets a graph over the engine that is installed now. In release
     * `LaunchExtras.read` always answers `Extras(null, false)`, so the graph is still built exactly once there.
     */
    fun graph(extras: Extras): AppGraph =
        synchronized(lock) {
            built?.takeIf { builtFrom == extras } ?: AppGraph(
                engine = BuildHooks.httpEngine(),
                tokenStore = tokenStore(),
                scanner = BuildHooks.tagScanner(nfc),
                codeScanner = code,
                haptics = haptics(),
                clock = SystemClock,
                scope = scope,
                debug = BuildConfig.DEBUG,
                forceNoIndex = extras.forceNoIndex,
                imageLoaderFactory = { client, baseUrl ->
                    imageLoader(this, client, baseUrl, cacheDir.resolve("taldro_images").absolutePath.toPath())
                },
                launchBaseUrl = extras.baseUrl,
                lastBaseUrl = lastBaseUrl(),
                importResume = importResume(),
                receiptFiles = receiptFiles(),
                themePreference = themePreference(),
                homePreference = homePreference(),
                aiPreference = aiPreference(),
                speakPreference = speakPreference(),
                printPreference = printPreference(),
            ).also { graph ->
                built = graph
                builtFrom = extras
                graph.images?.let { loader -> SingletonImageLoader.setSafe { loader } }
            }
        }
}
