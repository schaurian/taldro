package com.taldro.app.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.nfc.NfcAdapter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.core.content.ContextCompat
import com.taldro.app.di.AppGraph
import com.taldro.app.platform.SystemClock
import com.taldro.app.scan.NfcTagIntents
import com.taldro.app.ui.TaldroApp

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
        if (savedInstanceState == null) offerLaunchedTag(intent)
        setContent {
            // The one root semantics node (spec 9.3): every testTag below becomes a resource id for Maestro's `id:`.
            Box(Modifier.semantics { testTagsAsResourceId = true }) {
                TaldroApp(graph)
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
