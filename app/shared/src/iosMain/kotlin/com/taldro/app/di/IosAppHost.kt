package com.taldro.app.di

import coil3.SingletonImageLoader
import com.taldro.app.auth.tokenStore
import com.taldro.app.images.imageLoader
import com.taldro.app.platform.SystemClock
import com.taldro.app.platform.aiPreference
import com.taldro.app.platform.haptics
import com.taldro.app.platform.homePreference
import com.taldro.app.platform.httpEngine
import com.taldro.app.platform.importResume
import com.taldro.app.platform.lastBaseUrl
import com.taldro.app.platform.printPreference
import com.taldro.app.platform.receiptFiles
import com.taldro.app.platform.speakPreference
import com.taldro.app.platform.themePreference
import com.taldro.app.scan.AvFoundationCodeScanner
import com.taldro.app.scan.CompositeTagScanner
import com.taldro.app.scan.CoreNfcTagScanner
import com.taldro.app.scan.InjectedTagScanner
import com.taldro.app.scan.IosLaunchLinks
import com.taldro.app.scan.TagScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okio.Path.Companion.toPath
import platform.Foundation.NSBundle
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDefaults
import platform.Foundation.NSUserDomainMask
import kotlin.time.Duration.Companion.milliseconds

/**
 * What `TaldroApplication` is on Android: the process-wide owner of the one `AppGraph` and of the
 * scanners every graph shares.
 *
 * The graph is built once and not per launch argument, unlike Android's `graph(extras)`: iOS has one
 * process per launch and Maestro's `launchApp: arguments:` arrive before the first read, so there is
 * never a second set of extras to rebuild for.
 */
object IosAppHost {
    /** Maestro's `launchApp: arguments:` land in NSUserDefaults' NSArgumentDomain as `-key value`. */
    private val defaults get() = NSUserDefaults.standardUserDefaults

    /** `applicationIdSuffix = ".debug"` on Android, `PRODUCT_BUNDLE_IDENTIFIER` per config here. */
    private const val DEBUG_SUFFIX = ".debug"

    /**
     * The iOS twin of `BuildConfig.DEBUG`, and it gates exactly what that gates on Android:
     * `scan.state`, the injected scanner and the `taldro-debug` scheme.
     *
     * Read from the **bundle id** and not from a launch argument. The plan asked for an argument; the
     * Maestro flows are the thing that needs this true, and they pass `base_url` and `force_no_index`
     * and nothing else — on Android `debug` is a build flag, so there was never an argument to pass.
     * Every flow therefore failed on `scan.state is visible` until this read the bundle id instead.
     * It is also strictly safer: `com.taldro.app.debug` is the Debug configuration's id and
     * `com.taldro.app` is Release's, so no App Store build can be talked into debug behaviour by
     * anything a caller passes.
     */
    val debug: Boolean = NSBundle.mainBundle.bundleIdentifier?.endsWith(DEBUG_SUFFIX) == true

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val nfc: CoreNfcTagScanner = CoreNfcTagScanner()

    val code: AvFoundationCodeScanner = AvFoundationCodeScanner()

    /** Debug builds only, the iOS half of spec 9.2; [open] feeds it from the URL scheme. */
    val injector: InjectedTagScanner = InjectedTagScanner(scope, SystemClock)

    private val scanner: TagScanner =
        if (debug) CompositeTagScanner(listOf(nfc, injector), scope) else nfc

    val graph: AppGraph by lazy {
        AppGraph(
            engine = httpEngine(),
            tokenStore = tokenStore(),
            scanner = scanner,
            codeScanner = code,
            haptics = haptics(),
            clock = SystemClock,
            scope = scope,
            debug = debug,
            forceNoIndex = defaults.stringForKey("force_no_index")?.trim() == "true",
            imageLoaderFactory = { client, baseUrl ->
                imageLoader(coil3.PlatformContext.INSTANCE, client, baseUrl, cachesDirectory().toPath())
            },
            launchBaseUrl = defaults.stringForKey("base_url")?.trim()?.takeIf { it.isNotEmpty() },
            lastBaseUrl = lastBaseUrl(),
            themePreference = themePreference(),
            homePreference = homePreference(),
            aiPreference = aiPreference(),
            speakPreference = speakPreference(),
            printPreference = printPreference(),
            importResume = importResume(),
            receiptFiles = receiptFiles(),
        ).also { built -> built.images?.let { loader -> SingletonImageLoader.setSafe { loader } } }
    }

    /**
     * Every URL the OS hands this app: a `/t/` universal link becomes a launch scan (the same gate Android's
     * NFC dispatch Intent goes through, so a cold launch holds it until a screen that takes scans is on
     * top), an `/invite/` one waits for Register or Join to take its code, and the debug scheme goes
     * straight to the injector.
     */
    fun open(url: String) {
        val scanned = IosLaunchLinks.scannedTag(url, SystemClock.now())
        if (scanned != null) {
            graph.launchScans.offer(scanned)
            return
        }
        val invite = IosLaunchLinks.inviteCode(url)
        if (invite != null) {
            graph.launchInvites.offer(invite)
            return
        }
        if (!debug) return
        IosLaunchLinks.injection(url)?.let { injection ->
            injector.inject(injection.tag, injection.source, injection.delayMs.milliseconds)
        }
    }

    private fun cachesDirectory(): String {
        val base =
            NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String
                ?: error("no caches directory")
        return "$base/taldro_images"
    }
}
