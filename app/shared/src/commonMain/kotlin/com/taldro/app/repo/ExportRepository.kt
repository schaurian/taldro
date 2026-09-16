package com.taldro.app.repo

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.FileSink

/**
 * `GET /inventories/{inv}/export`, streamed into a sink the person chose. Nothing is cached and
 * nothing is retried: an export is a deliberate act with a 60-second cooldown behind it, and a
 * second attempt is the person's to make.
 */
class ExportRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
) {
    suspend fun export(
        sink: FileSink,
        onProgress: suspend (Long) -> Unit,
    ): ApiResult<Unit> {
        // The same answer every other repository gives for the same state, word for word.
        val inventoryId =
            active.id
                ?: return ApiResult.Err(
                    TaldroError.BadRequest(null, "No inventory is selected", null),
                )
        var written = 0L
        val result =
            client.download("inventories/$inventoryId/export") { chunk, length ->
                sink.write(chunk, length)
                written += length
                onProgress(written)
            }
        return when (result) {
            is ApiResult.Ok -> {
                sink.close()
                result
            }
            // A failed export must not leave a half archive on the phone: it would look like a
            // backup and unzip like nothing.
            is ApiResult.Err -> {
                sink.abandon()
                result
            }
        }
    }
}
