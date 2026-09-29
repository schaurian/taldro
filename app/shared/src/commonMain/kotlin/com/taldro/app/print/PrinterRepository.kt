package com.taldro.app.print

import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.api.generated.models.PrintQueued
import com.taldro.app.api.generated.models.PrintRequest
import com.taldro.app.api.generated.models.PrintersView
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError

/** The three printing calls the app makes (#420); setup stays on the web (spec *Clients*). */
class PrinterRepository(
    private val client: TaldroClient,
    private val active: ActiveInventory,
) {
    suspend fun list(): ApiResult<PrintersView> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.listPrinters(inv) }
    }

    suspend fun print(
        itemId: String,
        body: PrintRequest = PrintRequest(),
    ): ApiResult<PrintQueued> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.printItem(inv, itemId, body) }
    }

    suspend fun job(jobId: String): ApiResult<PrintJob> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.getPrintJob(inv, jobId) }
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
}
