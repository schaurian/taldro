package com.taldro.app.platform

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * A document the person chose, written through the `ContentResolver`. Every call hops to
 * `Dispatchers.IO`: these are blocking file writes on somebody's storage provider, and doing them
 * on the caller's dispatcher stalls whatever else shares it.
 */
private class ContentSink(
    private val context: Context,
    private val uri: Uri,
    private val stream: OutputStream,
) : FileSink {
    override suspend fun write(
        chunk: ByteArray,
        length: Int,
    ) {
        withContext(Dispatchers.IO) { stream.write(chunk, 0, length) }
    }

    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) {
            stream.flush()
            stream.close()
        }
    }

    /**
     * NonCancellable, because the usual reason to abandon a document is that the job writing it was
     * cancelled -- and a cleanup that is itself cancelled leaves exactly the half file it exists to
     * remove. A provider that refuses the delete is not worth failing the export over: the stream
     * is closed either way.
     */
    override suspend fun abandon() {
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { stream.close() }
            runCatching { context.contentResolver.delete(uri, null, null) }
        }
    }
}

@Composable
actual fun rememberFileExporter(): FileExporter {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<CompletableDeferred<Uri?>>(1) }
    // The contract's mime type is fixed at construction; `create()` asserts the caller agrees, so a
    // second file type cannot be requested through this launcher by accident.
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ZIP_MIME)) { uri ->
            pending[0]?.complete(uri)
            pending[0] = null
        }
    return remember(context) {
        object : FileExporter {
            override suspend fun create(
                suggestedName: String,
                mimeType: String,
            ): FileSink? {
                require(mimeType == ZIP_MIME) { "this exporter creates $ZIP_MIME documents" }
                val answer = CompletableDeferred<Uri?>()
                pending[0] = answer
                launcher.launch(suggestedName)
                val uri = answer.await() ?: return null
                val stream =
                    withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri) }
                        ?: error("the chosen location could not be opened for writing")
                return ContentSink(context, uri, stream)
            }
        }
    }
}
