package com.taldro.app.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.taldro.app.ui.TaldroApp

class MainActivity : ComponentActivity() {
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
