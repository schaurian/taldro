package com.taldro.app.platform

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

/** The provider's authority: `<applicationId>.receipts`, declared in the app's manifest. */
fun receiptAuthority(context: Context): String = "${context.packageName}.receipts"

@Composable
actual fun rememberDocumentOpener(): DocumentOpener {
    val context = LocalContext.current
    return remember(context) {
        object : DocumentOpener {
            override val available: Boolean = true

            override fun open(
                bytes: ByteArray,
                mime: String,
                name: String,
            ) {
                // Inside the receipt cache's own directory, so sign-out's wipe takes the copy with it.
                val dir = File(context.cacheDir, "receipts").apply { mkdirs() }
                val file = File(dir, "view-$name").apply { writeBytes(bytes) }
                val uri = FileProvider.getUriForFile(context, receiptAuthority(context), file)
                val view =
                    Intent(Intent.ACTION_VIEW)
                        .setDataAndType(uri, mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(view)
                } catch (_: ActivityNotFoundException) {
                    // No viewer for this type on the phone: nothing to open it with, and nothing else to do.
                }
            }
        }
    }
}
