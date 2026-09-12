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

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = (application as TaldroApplication).graph(LaunchExtras.read(intent))
        setContent {
            // The one root semantics node (spec 9.3): every testTag below becomes a resource id for Maestro's `id:`.
            Box(Modifier.semantics { testTagsAsResourceId = true }) {
                TaldroApp(graph)
            }
        }
    }
}
