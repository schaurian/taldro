package com.taldro.app.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.SystemClock
import com.taldro.app.platform.compressForUpload
import com.taldro.app.scan.LaunchLinks
import com.taldro.app.scan.NfcTagIntents
import com.taldro.app.scan.ScanSource
import com.taldro.app.scan.ScannedTag
import com.taldro.app.ui.TaldroApp
import com.taldro.app.vm.ShareRefusal
import com.taldro.app.vm.SharedReceipt
import com.taldro.app.vm.sharedReceipt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val nfcStateReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                (application as TaldroApplication).nfc.onAdapterStateChanged()
            }
        }

    override fun onStart() {
        super.onStart()
        ContextCompat.registerReceiver(
            this,
            nfcStateReceiver,
            IntentFilter(NfcAdapter.ACTION_ADAPTER_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onStop() {
        unregisterReceiver(nfcStateReceiver)
        super.onStop()
    }

    /**
     * Held rather than re-read from the Application on every Intent: `graph(extras)` builds a new graph when the
     * extras differ, and a tag Intent carries none — re-reading it here would swap a debug launch's `base_url`
     * graph for a fresh one under the running UI.
     */
    private lateinit var graph: AppGraph

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        graph = (application as TaldroApplication).graph(LaunchExtras.read(intent))
        // A fresh launch only. A recreation — rotation is locked out, but process death is not — hands the same
        // Intent back with a saved state, and its tag was offered the first time. A relaunch from Recents after
        // the user backed out hands it back with no saved state; NfcTagIntents drops that one by its
        // FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY.
        if (savedInstanceState == null) {
            offerLaunchedTag(intent)
            offerLaunchedLink(intent)
            offerSharedReceipt(intent)
        }
        setContent {
            val choice by graph.preferences.theme.collectAsState()
            SystemBarsFollowTheTheme(dark = choice.isDark(systemDark = isSystemInDarkTheme()))
            // The one root semantics node (spec 9.3): every testTag below becomes a resource id for Maestro's `id:`.
            Box(Modifier.semantics { testTagsAsResourceId = true }) {
                TaldroApp(graph)
            }
        }
    }

    /**
     * Paints the status- and navigation-bar *icons* for the theme the app actually resolved (spec 4.8), which is
     * the only thing that follows `ThemeChoice` at runtime.
     *
     * `themes.xml` cannot do this. Its `android:windowLightStatusBar` is selected by the `-night` resource
     * qualifier — the *system* theme — while the app paints its ground from the user's in-app choice, so Settings
     * on **Dark** under a light system left `values/themes.xml`'s `true` in force and the clock and status icons
     * were drawn black on the app's near-black bar: invisible. The two XML files stay as they are and now serve
     * only as the pre-composition default, which is the correct first frame for the `System` choice the app ships
     * with (and for the window background their parents pick, which follows the same qualifier); this effect owns
     * the appearance from the first composition on, before anything Compose draws reaches the screen.
     *
     * A `SideEffect` and not `onCreate`: `isDark` changes while the Activity lives — a tap on Settings › Theme, or
     * the system flipping to night under `ThemeChoice.SYSTEM` — and each of those has to repaint the bars. Writing
     * it once at startup is the bug in a second costume. `enableEdgeToEdge` is deliberately not used: at
     * `targetSdk 36` the platform already enforces edge-to-edge, its `SystemBarStyle` reads the *configuration*
     * uiMode rather than `ThemeChoice`, and on API 28-34 it would additionally change how every screen lays out —
     * far past a status-bar fix.
     */
    @Composable
    private fun SystemBarsFollowTheTheme(dark: Boolean) {
        SideEffect {
            WindowInsetsControllerCompat(window, window.decorView).apply {
                isAppearanceLightStatusBars = !dark
                isAppearanceLightNavigationBars = !dark
            }
        }
    }

    /**
     * singleTask: a tag waved while this Activity exists — in the background or up on SignIn — arrives here.
     *
     * No `setIntent(intent)`: nothing reads `getIntent()` after `onCreate` (the launch extras are read there,
     * once), and replacing it would make `ActivityScenario` stop matching this Activity — it compares
     * `getIntent()` with the Intent it launched — so the instrumented tests could never close it.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        offerLaunchedTag(intent)
        offerLaunchedLink(intent)
        offerSharedReceipt(intent)
    }

    /**
     * The share target (#377): *Share → taldro → Read receipt (AI)* lands here through the `ReadReceipt` alias.
     * The document is read off the main thread and within the client's limits, then waits in
     * `AppGraph.receiptInbox` until a signed-in graph routes it -- after sign-in, if there was none. Nothing is
     * sent from here.
     */
    private fun offerSharedReceipt(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val context = applicationContext
        graph.scope.launch(Dispatchers.IO) {
            val input = ShareIntents.read(context, intent) ?: return@launch
            val shared =
                if (input.overLimit) {
                    SharedReceipt.Refused(ShareRefusal.TOO_LARGE)
                } else {
                    sharedReceipt(
                        input.bytes,
                        input.text,
                    ) { bytes, edge, quality -> compressForUpload(bytes, edge, quality) }
                }
            graph.receiptInbox.put(shared)
        }
    }

    /**
     * The verified `https` links of the intent filter in `AndroidManifest.xml` (`/t/<tag>` and `/invite/<code>` on
     * the taldro UI origins), parsed by the same [LaunchLinks] as iOS's universal links: a tag waits in
     * `AppGraph.launchScans` like an NFC dispatch, a code in `AppGraph.launchInvites` for Register or Join.
     */
    private fun offerLaunchedLink(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        // Recents hands back the Intent that launched the task; its link was offered the first time.
        if ((intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return
        val url = intent.dataString ?: return
        LaunchLinks.tag(url)?.let { tag ->
            // ScanSource.QR, as on iOS: the link form IS the printed code of #144.
            graph.launchScans.offer(ScannedTag(tag, ScanSource.QR, SystemClock.now()))
            return
        }
        LaunchLinks.inviteCode(url)?.let(graph.launchInvites::offer)
    }

    /**
     * The OS launch path (spec 7.1): the Tag an NFC dispatch Intent carries becomes the ScannedTag reader mode
     * would have emitted, and waits in `AppGraph.launchScans` until the pipeline can act on it. Any other Intent
     * (the launcher's, a debug link's) carries no tag and does nothing here.
     */
    private fun offerLaunchedTag(intent: Intent?) {
        val tag = NfcTagIntents.scannedTag(intent, SystemClock) ?: return
        graph.launchScans.offer(tag)
    }
}
