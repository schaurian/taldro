package com.taldro.app.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.InputStream

/**
 * A document the person chose, read through the `ContentResolver`. Every call hops to
 * `Dispatchers.IO`: these are blocking reads on somebody's storage provider, and doing them on the
 * caller's dispatcher stalls whatever else shares it. The mirror of `ContentSink`.
 *
 * `InputStream.read(into, 0, into.size)` is already the contract [FileHandle] asks for -- at most
 * `into.size` bytes, -1 at the end -- so nothing here re-implements it.
 */
private class ContentHandle(
    override val stream: InputStream,
    override val name: String,
    override val size: Long,
) : FileHandle,
    StreamBacked {
    override suspend fun read(into: ByteArray): Int = withContext(Dispatchers.IO) { stream.read(into, 0, into.size) }

    /**
     * NonCancellable, because the usual reason to close is that the job reading the file was
     * cancelled -- and a close that is itself cancelled leaves the provider holding a descriptor
     * nothing will ever release. A provider that throws on close is not worth failing over.
     */
    override suspend fun close() {
        withContext(NonCancellable + Dispatchers.IO) { runCatching { stream.close() } }
    }
}

/**
 * `OpenableColumns` is what a `content://` provider promises and not what it guarantees: either
 * column may be absent or null. The last path segment is the fallback name -- it is what the
 * Documents provider usually puts there -- and `-1` the fallback size, which [FileHandle.size]
 * documents as "the provider did not say".
 */
private fun describe(
    context: Context,
    uri: Uri,
): Pair<String, Long> {
    val fallback =
        uri.lastPathSegment
            ?.substringAfterLast('/')
            .orEmpty()
            .ifBlank { "import.zip" }
    val projection = arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
    context.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) {
            val nameAt = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            val sizeAt = cursor.getColumnIndex(OpenableColumns.SIZE)
            val name = if (nameAt >= 0 && !cursor.isNull(nameAt)) cursor.getString(nameAt) else fallback
            val size = if (sizeAt >= 0 && !cursor.isNull(sizeAt)) cursor.getLong(sizeAt) else -1L
            return name to size
        }
    }
    return fallback to -1L
}

@Composable
actual fun rememberFilePicker(): FilePicker {
    val context = LocalContext.current
    val pending = remember { arrayOfNulls<CompletableDeferred<Uri?>>(1) }
    // Unlike CreateDocument, OpenDocument takes its mime types at LAUNCH, so one launcher serves
    // whatever `open` is asked for and no `require` is needed to keep the two in step.
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            pending[0]?.complete(uri)
            pending[0] = null
        }
    return remember(context) {
        object : FilePicker {
            override suspend fun open(mimeType: String): FileHandle? = open(listOf(mimeType))

            override suspend fun open(mimeTypes: List<String>): FileHandle? {
                val answer = CompletableDeferred<Uri?>()
                pending[0] = answer
                launcher.launch(mimeTypes.toTypedArray())
                val uri = answer.await() ?: return null
                return withContext(Dispatchers.IO) {
                    val (name, size) = describe(context, uri)
                    val stream =
                        context.contentResolver.openInputStream(uri)
                            ?: error("the chosen file could not be opened for reading")
                    ContentHandle(stream, name, size)
                }
            }
        }
    }
}
