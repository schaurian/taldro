package com.taldro.app.android

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import com.taldro.app.vm.ReceiptLimits

/** What an `ACTION_SEND` carried (#377 share target): the document's first bytes up to the cap, or the text. */
class SharedInput(
    /** Null for a text share; [overLimit] when the stream ran past [ShareIntents.READ_LIMIT]. */
    val bytes: ByteArray?,
    val text: String?,
    val overLimit: Boolean,
)

/**
 * The share target's Intent, read (#377). A stream is read through the `ContentResolver` and never past
 * [READ_LIMIT]: a larger file is refused on the phone with nothing sent, and nothing beyond the limit is ever in
 * memory. Not a share, or a share without a stream or text: null, and the Intent is not this object's.
 */
object ShareIntents {
    /** An image is compressed afterwards, a PDF is not: the PDF limit is checked again on the bytes. */
    const val READ_LIMIT: Int = 4 * ReceiptLimits.DOCUMENT_MAX_BYTES

    fun read(
        context: Context,
        intent: Intent?,
    ): SharedInput? {
        if (intent?.action != Intent.ACTION_SEND) return null
        val stream = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        if (stream != null) return readStream(context, stream)
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString() ?: return null
        return SharedInput(bytes = null, text = text, overLimit = false)
    }

    private fun readStream(
        context: Context,
        uri: Uri,
    ): SharedInput {
        val input = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
        val bytes =
            input?.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(CHUNK)
                var total = 0
                while (true) {
                    val n = s.read(buffer)
                    if (n < 0) break
                    total += n
                    if (total > READ_LIMIT) return SharedInput(bytes = null, text = null, overLimit = true)
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            }
        return SharedInput(bytes = bytes, text = null, overLimit = bytes == null)
    }

    private const val CHUNK = 64 * 1024
}
