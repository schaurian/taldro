package com.taldro.app.repo

import com.taldro.app.api.generated.models.ImportSummary
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.platform.FileHandle
import com.taldro.app.platform.ZIP_MIME

/**
 * `POST /inventories/import`: the archive the person picked, streamed up, and the summary of what the
 * server made from it. Never a merge and never an id -- an import always creates a NEW inventory owned by
 * the caller, which is why this repository takes no inventory and holds no active-inventory dependency.
 *
 * Nothing is cached and nothing is retried. An import spends a 60-second per-user cooldown and rebuilds a
 * whole inventory; a second attempt is the person's to make, with their eyes on the sentence that says why
 * the first one did not finish.
 */
class ImportRepository(
    private val client: TaldroClient,
) {
    suspend fun import(handle: FileHandle): ApiResult<ImportSummary> =
        try {
            client.upload(
                path = "inventories/import",
                mediaType = ZIP_MIME,
                size = handle.size,
                read = handle::read,
                decode = ImportSummary.serializer(),
            )
        } finally {
            // Whether it worked or not. A handle held past a failure is a descriptor the system cannot
            // reclaim and, on some providers, a file the person cannot pick again.
            handle.close()
        }
}
