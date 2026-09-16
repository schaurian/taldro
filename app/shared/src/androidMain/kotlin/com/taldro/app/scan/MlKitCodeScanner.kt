package com.taldro.app.scan

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.lifecycle.awaitInstance
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleOwner
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext

/**
 * CameraX preview + analysis bound to ML Kit, every format it can decode (spec "Scanning"). One instance
 * per process, built by `TaldroApplication`; `CameraPreview` binds the preview use case through it and
 * answers its permission requests, `CameraPanel` collects [codes], and `AndroidImageSource` binds an
 * `ImageCapture` beside it.
 */
class MlKitCodeScanner(
    private val context: Context,
    private val lifecycleOwnerProvider: () -> LifecycleOwner?,
    private val clock: AppClock = SystemClock,
) : CodeScanner {
    private val stateFlow = MutableStateFlow<CodeScannerState>(CodeScannerState.PermissionRequired)
    override val state: StateFlow<CodeScannerState> = stateFlow.asStateFlow()

    private val torchFlow = MutableStateFlow(false)
    override val torchAvailable: StateFlow<Boolean> = torchFlow.asStateFlow()

    private val formatFlow = MutableStateFlow<String?>(null)
    override val lastFormat: StateFlow<String?> = formatFlow.asStateFlow()

    private val permissionChannel = Channel<Unit>(Channel.BUFFERED)

    /** Read by `CameraPreview`, which owns the `RequestPermission` launcher. */
    internal val permissionRequests: ReceiveChannel<Unit> = permissionChannel

    private var pendingPermission: CompletableDeferred<Boolean>? = null
    private var provider: ProcessCameraProvider? = null
    private var preview: Preview? = null
    private var camera: Camera? = null

    /**
     * The analysis use case a live [codes] collection has bound, so the next collection can unbind it
     * before binding its own. `awaitClose` unbinds through the main executor, which is asynchronous: a
     * re-collection that starts in the same frame — `CodeScannerState.Ready` settling to `Active` used to
     * cause exactly that — would otherwise ask the camera for Preview + two ImageAnalysis, and
     * `bindToLifecycle` throws `No supported surface combination` for it. On the emulator that killed the
     * process from inside the flow. `bindPreview` has always unbound its predecessor this way; this is the
     * same rule for the analysis half.
     */
    private var analysis: ImageAnalysis? = null

    init {
        refreshState()
    }

    /** Re-reads the hardware and the permission; called when the camera surface resumes. */
    fun refreshState() {
        stateFlow.value =
            when {
                !hasCamera() -> CodeScannerState.NoCamera
                granted() ->
                    if (stateFlow.value == CodeScannerState.Active) {
                        CodeScannerState.Active
                    } else {
                        CodeScannerState.Ready
                    }
                stateFlow.value == CodeScannerState.PermissionDenied -> CodeScannerState.PermissionDenied
                else -> CodeScannerState.PermissionRequired
            }
    }

    override suspend fun requestPermission(): Boolean {
        if (granted()) {
            refreshState()
            return true
        }
        val answer = CompletableDeferred<Boolean>()
        pendingPermission = answer
        permissionChannel.send(Unit)
        return answer.await()
    }

    /** Called by `CameraPreview`'s permission launcher. */
    fun onPermissionResult(granted: Boolean) {
        stateFlow.value = if (granted) CodeScannerState.Ready else CodeScannerState.PermissionDenied
        pendingPermission?.complete(granted)
        pendingPermission = null
    }

    override fun setTorch(on: Boolean) {
        camera?.cameraControl?.enableTorch(on)
    }

    /** Binds the preview use case to the process-singleton provider; `PreviewView` supplies the surface. */
    suspend fun bindPreview(surfaceProvider: Preview.SurfaceProvider) {
        val owner = lifecycleOwnerProvider() ?: return
        if (!granted()) return
        val cameraProvider = ProcessCameraProvider.awaitInstance(context)
        provider = cameraProvider
        withContext(Dispatchers.Main) {
            preview?.let { cameraProvider.unbind(it) }
            val useCase = Preview.Builder().build()
            useCase.surfaceProvider = surfaceProvider
            preview = useCase
            val bound = cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, useCase)
            camera = bound
            torchFlow.value = bound.cameraInfo.hasFlashUnit()
            stateFlow.value = CodeScannerState.Active
        }
    }

    fun unbindPreview() {
        val useCase = preview ?: return
        val cameraProvider = provider
        preview = null
        camera = null
        torchFlow.value = false
        ContextCompat.getMainExecutor(context).execute { cameraProvider?.unbind(useCase) }
        stateFlow.value = if (granted()) CodeScannerState.Ready else CodeScannerState.PermissionRequired
    }

    override val codes: Flow<ScannedTag> =
        callbackFlow {
            val owner = lifecycleOwnerProvider()
            if (owner == null || !granted()) {
                close()
                return@callbackFlow
            }
            val cameraProvider = ProcessCameraProvider.awaitInstance(context)
            provider = cameraProvider
            val useCase =
                ImageAnalysis
                    .Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()
            val barcodes =
                BarcodeScanning.getClient(
                    BarcodeScannerOptions.Builder().setBarcodeFormats(FORMATS).build(),
                )
            val lastSeen = HashMap<String, Long>()
            useCase.setAnalyzer(ContextCompat.getMainExecutor(context)) { proxy ->
                analyse(proxy, barcodes, lastSeen) { trySend(it) }
            }
            val bound =
                withContext(Dispatchers.Main) {
                    analysis?.let { cameraProvider.unbind(it) }
                    analysis = useCase
                    // The camera can still refuse the combination — another use case the app does not own,
                    // or a device with a shorter list. Closing the flow leaves the preview running and the
                    // panel usable; letting it throw would take the process down with it.
                    runCatching {
                        cameraProvider.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, useCase)
                    }.isSuccess
                }
            if (!bound) {
                useCase.clearAnalyzer()
                barcodes.close()
                withContext(Dispatchers.Main) { if (analysis === useCase) analysis = null }
                close()
                return@callbackFlow
            }
            awaitClose {
                useCase.clearAnalyzer()
                barcodes.close()
                ContextCompat.getMainExecutor(context).execute {
                    if (analysis === useCase) analysis = null
                    cameraProvider.unbind(useCase)
                }
            }
        }

    private fun analyse(
        proxy: ImageProxy,
        barcodes: BarcodeScanner,
        lastSeen: MutableMap<String, Long>,
        emit: (ScannedTag) -> Unit,
    ) {
        val image = proxy.image
        if (image == null) {
            proxy.close()
            return
        }
        barcodes
            .process(InputImage.fromMediaImage(image, proxy.imageInfo.rotationDegrees))
            .addOnSuccessListener { found ->
                val at = clock.now()
                val now = at.toEpochMilliseconds()
                found.forEach { code ->
                    val value = code.rawValue
                    if (value != null && now - (lastSeen[value] ?: 0L) >= DEDUPE_MS) {
                        lastSeen[value] = now
                        formatFlow.value = formatName(code.format)
                        emit(ScannedTag(value, ScanSource.QR, at))
                    }
                }
            }.addOnCompleteListener { proxy.close() }
    }

    private fun hasCamera(): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)

    private fun granted(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
            PackageManager.PERMISSION_GRANTED

    companion object {
        /** Spec 7.2: at most one emission per payload per 1500 ms. */
        const val DEDUPE_MS = 1500L

        /**
         * Every format the spec lists — QR, Data Matrix, Aztec, PDF417, EAN-8/13, UPC-A/E, Code 39/93/128, ITF,
         * Codabar — which is exactly ML Kit's `FORMAT_ALL_FORMATS`. Naming the list instead would be the same set
         * written twice and a format silently dropped the day ML Kit adds one.
         */
        const val FORMATS: Int = Barcode.FORMAT_ALL_FORMATS

        @Suppress("CyclomaticComplexMethod")
        fun formatName(format: Int): String =
            when (format) {
                Barcode.FORMAT_QR_CODE -> "QR"
                Barcode.FORMAT_DATA_MATRIX -> "Data Matrix"
                Barcode.FORMAT_AZTEC -> "Aztec"
                Barcode.FORMAT_PDF417 -> "PDF417"
                Barcode.FORMAT_EAN_13 -> "EAN-13"
                Barcode.FORMAT_EAN_8 -> "EAN-8"
                Barcode.FORMAT_UPC_A -> "UPC-A"
                Barcode.FORMAT_UPC_E -> "UPC-E"
                Barcode.FORMAT_CODE_39 -> "Code 39"
                Barcode.FORMAT_CODE_93 -> "Code 93"
                Barcode.FORMAT_CODE_128 -> "Code 128"
                Barcode.FORMAT_ITF -> "ITF"
                Barcode.FORMAT_CODABAR -> "Codabar"
                else -> "unknown"
            }
    }
}
