package com.taldro.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.backhandler.BackHandler
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.platform.openAppSystemSettings
import com.taldro.app.scan.CameraPreview
import com.taldro.app.scan.CodeScanner
import com.taldro.app.scan.CodeScannerState
import com.taldro.app.scan.ScannedTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.theme.DarkColors
import com.taldro.app.ui.theme.DarkExtendedColors
import com.taldro.app.ui.theme.LocalExtendedColors
import kotlinx.coroutines.launch

/**
 * Camera mode of `Scan` (spec 4.3): the preview replaces the backdrop, every decoded QR goes into
 * `ScanPipeline.submit` exactly like an NFC tag, and the permission states of 11.5 are panels over it.
 * `debug` adds the format readout of the labels spec's "Android" section.
 * Back goes through Compose Multiplatform's common `BackHandler`, which 1.9 marks experimental.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun CameraPanel(
    scanner: CodeScanner,
    onCode: (ScannedTag) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    debug: Boolean = false,
) {
    val state by scanner.state.collectAsState()
    val torchAvailable by scanner.torchAvailable.collectAsState()
    var torchOn by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    BackHandler(true) { onClose() }

    // Collecting binds the analysis use case; leaving camera mode cancels this and releases it (7.2).
    // Keyed on the boolean, never on `state` itself: `Ready` settles to `Active` the moment the preview
    // binds, and keying on the state restarted the collection across that transition — a second
    // `ImageAnalysis` bound before the first one's `awaitClose` had unbound it, which is Preview plus two
    // analysis use cases, a combination `bindToLifecycle` refuses. It took the process down on the emulator.
    val decoding = state == CodeScannerState.Ready || state == CodeScannerState.Active
    LaunchedEffect(scanner, decoding) {
        if (decoding) scanner.codes.collect(onCode)
    }

    CameraGround(modifier) {
        CameraPreview(scanner, Modifier.fillMaxSize())
        if (debug) {
            // Which format the decoder actually read, so a code that will not scan can be told from a code
            // that scans and then fails the tag rules. Debug builds only — it is a developer's readout.
            val format by scanner.lastFormat.collectAsState()
            Text(
                text = format ?: "—",
                modifier = Modifier.align(Alignment.TopStart).padding(16.dp).testTag(Tags.SCAN_CAMERA_FORMAT),
            )
        }
        if (state != CodeScannerState.Ready && state != CodeScannerState.Active) {
            PermissionPanel(
                state = state,
                onAllow = { scope.launch { scanner.requestPermission() } },
                modifier = Modifier.align(Alignment.Center).padding(24.dp),
            )
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (torchAvailable) {
                // Secondary: the outline, never a second fill (monochrome.md section 3).
                OutlinedButton(
                    onClick = {
                        torchOn = !torchOn
                        scanner.setTorch(torchOn)
                    },
                    shape = MaterialTheme.shapes.medium,
                    border = homeScanOutline(),
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SCAN_TORCH),
                ) {
                    Text(if (torchOn) "Torch off" else "Torch")
                }
            }
            Button(
                onClick = onClose,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.SCAN_CAMERA_CLOSE),
            ) {
                Text("Close")
            }
        }
    }
}

@Composable
private fun PermissionPanel(
    state: CodeScannerState,
    onAllow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (state) {
            CodeScannerState.NoCamera ->
                Text("This phone has no camera", style = MaterialTheme.typography.bodyLarge)
            CodeScannerState.PermissionDenied -> {
                Text("taldro needs the camera to read QR codes", style = MaterialTheme.typography.bodyLarge)
                Button(
                    onClick = { openAppSystemSettings() },
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .heightIn(min = SECONDARY_TARGET_DP.dp)
                            .testTag(Tags.SCAN_CAMERA_SETTINGS),
                ) {
                    Text("Open settings")
                }
            }
            else -> {
                Text("taldro needs the camera to read QR codes", style = MaterialTheme.typography.bodyLarge)
                Button(
                    onClick = onAllow,
                    shape = MaterialTheme.shapes.medium,
                    modifier =
                        Modifier
                            .heightIn(min = PRIMARY_TARGET_DP.dp)
                            .testTag(Tags.SCAN_CAMERA_PERMISSION),
                ) {
                    Text("Allow camera")
                }
            }
        }
        TextButton(onClick = {}, enabled = false, shape = MaterialTheme.shapes.medium) { Text("NFC keeps working") }
    }
}

/**
 * The black ground a camera preview or a photograph sits on, in EITHER theme, and the dark scheme for every
 * control drawn over it. The ground stays black because a viewfinder is a dark room (monochrome.md lets the
 * camera keep it); the scheme has to follow, or in light mode the primary is a black fill on a black ground and
 * the text is black on black. Inside, `primary` is white with black words, outlines are white, the spinner is
 * white, and `error` is the dark red that measures 6.16 on black.
 */
@Composable
internal fun CameraGround(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    MaterialTheme(
        colorScheme = DarkColors,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
    ) {
        CompositionLocalProvider(
            LocalExtendedColors provides DarkExtendedColors,
            LocalContentColor provides DarkColors.onSurface,
        ) {
            Box(modifier.fillMaxSize().background(Color.Black), content = content)
        }
    }
}
