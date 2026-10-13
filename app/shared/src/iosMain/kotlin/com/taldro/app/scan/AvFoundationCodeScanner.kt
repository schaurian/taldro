package com.taldro.app.scan

import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import platform.AVFoundation.AVAuthorizationStatusAuthorized
import platform.AVFoundation.AVAuthorizationStatusDenied
import platform.AVFoundation.AVAuthorizationStatusNotDetermined
import platform.AVFoundation.AVAuthorizationStatusRestricted
import platform.AVFoundation.AVCaptureConnection
import platform.AVFoundation.AVCaptureDevice
import platform.AVFoundation.AVCaptureDeviceInput
import platform.AVFoundation.AVCaptureMetadataOutput
import platform.AVFoundation.AVCaptureMetadataOutputObjectsDelegateProtocol
import platform.AVFoundation.AVCaptureOutput
import platform.AVFoundation.AVCaptureSession
import platform.AVFoundation.AVCaptureSessionPresetHigh
import platform.AVFoundation.AVCaptureTorchModeOff
import platform.AVFoundation.AVCaptureTorchModeOn
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVMetadataMachineReadableCodeObject
import platform.AVFoundation.AVMetadataObjectTypeAztecCode
import platform.AVFoundation.AVMetadataObjectTypeCodabarCode
import platform.AVFoundation.AVMetadataObjectTypeCode128Code
import platform.AVFoundation.AVMetadataObjectTypeCode39Code
import platform.AVFoundation.AVMetadataObjectTypeCode39Mod43Code
import platform.AVFoundation.AVMetadataObjectTypeCode93Code
import platform.AVFoundation.AVMetadataObjectTypeDataMatrixCode
import platform.AVFoundation.AVMetadataObjectTypeEAN13Code
import platform.AVFoundation.AVMetadataObjectTypeEAN8Code
import platform.AVFoundation.AVMetadataObjectTypeITF14Code
import platform.AVFoundation.AVMetadataObjectTypeInterleaved2of5Code
import platform.AVFoundation.AVMetadataObjectTypePDF417Code
import platform.AVFoundation.AVMetadataObjectTypeQRCode
import platform.AVFoundation.AVMetadataObjectTypeUPCECode
import platform.AVFoundation.authorizationStatusForMediaType
import platform.AVFoundation.hasTorch
import platform.AVFoundation.requestAccessForMediaType
import platform.AVFoundation.torchMode
import platform.darwin.NSObject
import platform.darwin.dispatch_get_main_queue

/**
 * Every format `ZxingCodeScanner` reads (#144), which is also the widest list AVFoundation offers for a
 * machine-readable-code output. It is a list rather than a set because `setMetadataObjectTypes` throws on
 * a duplicate and on a type the connected device does not support; the caller intersects it with
 * `availableMetadataObjectTypes` before it is set, which is what keeps an older device working.
 *
 * UPC-A has no AVFoundation type: iOS reports a UPC-A as an EAN-13 with a leading zero, which is the same
 * payload Android's zxing decoder hands back for it, so nothing downstream can tell the two platforms apart.
 */
internal val CODE_FORMATS: List<String> =
    // `listOfNotNull`: the bindings type every `AVMetadataObjectType` global as nullable. None of them is
    // null at runtime; a null would mean a type this SDK does not define, which is exactly the thing that
    // must not reach `setMetadataObjectTypes`.
    listOfNotNull(
        AVMetadataObjectTypeQRCode,
        AVMetadataObjectTypeAztecCode,
        AVMetadataObjectTypeDataMatrixCode,
        AVMetadataObjectTypePDF417Code,
        AVMetadataObjectTypeEAN8Code,
        AVMetadataObjectTypeEAN13Code,
        AVMetadataObjectTypeUPCECode,
        AVMetadataObjectTypeCode39Code,
        AVMetadataObjectTypeCode39Mod43Code,
        AVMetadataObjectTypeCode93Code,
        AVMetadataObjectTypeCode128Code,
        AVMetadataObjectTypeITF14Code,
        AVMetadataObjectTypeInterleaved2of5Code,
        AVMetadataObjectTypeCodabarCode,
    )

/**
 * The debug overlay's readout (`scan.cameraFormat`), in the same words `ZxingCodeScanner.formatName`
 * uses — a developer comparing the two phones on one label has to read one vocabulary, not two.
 */
internal fun formatName(type: String?): String =
    when (type) {
        AVMetadataObjectTypeQRCode -> "QR"
        AVMetadataObjectTypeDataMatrixCode -> "Data Matrix"
        AVMetadataObjectTypeAztecCode -> "Aztec"
        AVMetadataObjectTypePDF417Code -> "PDF417"
        AVMetadataObjectTypeEAN13Code -> "EAN-13"
        AVMetadataObjectTypeEAN8Code -> "EAN-8"
        AVMetadataObjectTypeUPCECode -> "UPC-E"
        AVMetadataObjectTypeCode39Code, AVMetadataObjectTypeCode39Mod43Code -> "Code 39"
        AVMetadataObjectTypeCode93Code -> "Code 93"
        AVMetadataObjectTypeCode128Code -> "Code 128"
        AVMetadataObjectTypeITF14Code, AVMetadataObjectTypeInterleaved2of5Code -> "ITF"
        AVMetadataObjectTypeCodabarCode -> "Codabar"
        else -> "unknown"
    }

/** Spec 7.2: at most one emission per payload per 1500 ms. Extracted so the window is a test, not a comment. */
internal fun dedupe(
    value: String,
    nowMs: Long,
    lastSeen: MutableMap<String, Long>,
): Boolean {
    // Long.MIN_VALUE / 2 and not 0: `nowMs` is an epoch millisecond in production but 0 in a test, and a
    // default of 0 would hold back the very first payload of a run that starts at the epoch.
    if (nowMs - (lastSeen[value] ?: (Long.MIN_VALUE / 2)) < DEDUPE_MS) return false
    lastSeen[value] = nowMs
    return true
}

private const val DEDUPE_MS = 1500L

/**
 * `AVCaptureSession` + `AVCaptureMetadataOutput` (spec 7.5). The iOS twin of `ZxingCodeScanner`: the same
 * five states, the same dedupe window, the same "collecting binds, cancelling releases" contract on
 * [codes], and the same raw payload — normalisation is `CodePayload`'s, in `ScanPipeline.accept`, so a
 * printed label reads identically whichever phone saw it. The preview layer lives in `CameraPreview.ios.kt`
 * and reads [session]; there is no second capture path, so unlike CameraX there is nothing to share a
 * session with.
 */
@OptIn(ExperimentalForeignApi::class)
class AvFoundationCodeScanner(
    private val clock: AppClock = SystemClock,
) : CodeScanner {
    val session = AVCaptureSession()

    private val stateFlow = MutableStateFlow<CodeScannerState>(CodeScannerState.PermissionRequired)
    override val state: StateFlow<CodeScannerState> = stateFlow.asStateFlow()

    private val torchFlow = MutableStateFlow(false)
    override val torchAvailable: StateFlow<Boolean> = torchFlow.asStateFlow()

    private val formatFlow = MutableStateFlow<String?>(null)
    override val lastFormat: StateFlow<String?> = formatFlow.asStateFlow()

    private val device: AVCaptureDevice? = AVCaptureDevice.defaultDeviceWithMediaType(AVMediaTypeVideo)

    init {
        refreshState()
    }

    /** Re-reads the hardware and the authorisation; called when the camera surface resumes. */
    fun refreshState() {
        stateFlow.value =
            if (device == null) {
                CodeScannerState.NoCamera
            } else {
                when (AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo)) {
                    AVAuthorizationStatusAuthorized ->
                        if (session.running) CodeScannerState.Active else CodeScannerState.Ready
                    AVAuthorizationStatusNotDetermined -> CodeScannerState.PermissionRequired
                    AVAuthorizationStatusDenied, AVAuthorizationStatusRestricted ->
                        CodeScannerState.PermissionDenied
                    else -> CodeScannerState.PermissionRequired
                }
            }
    }

    /**
     * iOS presents the camera alert itself, so unlike Android there is no launcher to route this through
     * and `CameraPreview` owns nothing but the surface. Restricted (parental controls) is permanent, which
     * is what `PermissionDenied` means to `CameraPanel`: it offers `openAppSystemSettings()`.
     */
    override suspend fun requestPermission(): Boolean {
        if (device == null) return false
        val answer = CompletableDeferred<Boolean>()
        AVCaptureDevice.requestAccessForMediaType(AVMediaTypeVideo) { granted -> answer.complete(granted) }
        val granted = answer.await()
        stateFlow.value = if (granted) CodeScannerState.Ready else CodeScannerState.PermissionDenied
        return granted
    }

    override fun setTorch(on: Boolean) {
        val d = device ?: return
        if (!d.hasTorch) return
        if (d.lockForConfiguration(null)) {
            d.torchMode = if (on) AVCaptureTorchModeOn else AVCaptureTorchModeOff
            d.unlockForConfiguration()
        }
    }

    override val codes: Flow<ScannedTag> =
        callbackFlow {
            val d = device
            if (d == null ||
                AVCaptureDevice.authorizationStatusForMediaType(AVMediaTypeVideo) != AVAuthorizationStatusAuthorized
            ) {
                close()
                return@callbackFlow
            }
            val lastSeen = mutableMapOf<String, Long>()
            val delegate =
                object : NSObject(), AVCaptureMetadataOutputObjectsDelegateProtocol {
                    override fun captureOutput(
                        output: AVCaptureOutput,
                        didOutputMetadataObjects: List<*>,
                        fromConnection: AVCaptureConnection,
                    ) {
                        val at = clock.now()
                        didOutputMetadataObjects
                            .filterIsInstance<AVMetadataMachineReadableCodeObject>()
                            .forEach { code ->
                                val value = code.stringValue ?: return@forEach
                                if (dedupe(value, at.toEpochMilliseconds(), lastSeen)) {
                                    formatFlow.value = formatName(code.type)
                                    trySend(ScannedTag(value, ScanSource.QR, at))
                                }
                            }
                    }
                }
            val output = AVCaptureMetadataOutput()
            withContext(Dispatchers.Main) {
                session.beginConfiguration()
                session.sessionPreset = AVCaptureSessionPresetHigh
                val input = AVCaptureDeviceInput.deviceInputWithDevice(d, null)
                if (input != null && session.canAddInput(input)) session.addInput(input)
                if (session.canAddOutput(output)) session.addOutput(output)
                session.commitConfiguration()
                output.setMetadataObjectsDelegate(delegate, dispatch_get_main_queue())
                // Intersected, not set wholesale: AVFoundation raises on a type the connected device
                // cannot produce, and the list is only knowable AFTER the output is added to the session.
                val available = output.availableMetadataObjectTypes.filterIsInstance<String>()
                output.metadataObjectTypes = CODE_FORMATS.filter { it in available }
                session.startRunning()
                torchFlow.value = d.hasTorch
                stateFlow.value = CodeScannerState.Active
            }
            awaitClose {
                output.setMetadataObjectsDelegate(null, null)
                session.stopRunning()
                session.removeOutput(output)
                setTorch(false)
                torchFlow.value = false
                stateFlow.value = CodeScannerState.Ready
            }
        }
}
