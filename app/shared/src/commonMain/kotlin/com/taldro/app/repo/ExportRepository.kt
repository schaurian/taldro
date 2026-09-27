package com.taldro.app.repo

import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.FileSink
import kotlinx.coroutines.CancellationException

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
            is ApiResult.Ok -> finish(sink, result)
            // A failed export must not leave a half archive on the phone: it would look like a
            // backup and unzip like nothing.
            is ApiResult.Err -> {
                sink.abandon()
                result
            }
        }
    }

    /**
     * Closing is where a storage provider says the file did not make it -- the disk is full, the
     * cloud document could not be committed -- and it says so by throwing. Uncaught in the view
     * model's scope that is the app dying; caught, it is the same sentence as any other failed save,
     * and the half file goes the way every failed export's does.
     */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    private suspend fun finish(
        sink: FileSink,
        result: ApiResult.Ok<Unit>,
    ): ApiResult<Unit> =
        try {
            sink.close()
            result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            sink.abandon()
            ApiResult.Err(TaldroError.Refused(SAVE_FAILED))
        }

    companion object {
        /** A save the phone's storage refused: opening the document, or closing it. */
        const val SAVE_FAILED = "The file could not be saved"
    }
}
