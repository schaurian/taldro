package com.taldro.app.print

import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.api.generated.models.Media
import com.taldro.app.api.generated.models.NewPrinter
import com.taldro.app.api.generated.models.Pairing
import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.api.generated.models.PrintQueued
import com.taldro.app.api.generated.models.PrintRequest
import com.taldro.app.api.generated.models.Printer
import com.taldro.app.api.generated.models.PrintersView
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroClient
import com.taldro.app.net.TaldroError
import com.taldro.app.net.map
import io.ktor.client.request.patch
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.encodeToJsonElement

/**
 * Every printing call the app makes (#420): the three the item and label screens use, and the printer
 * management the web's `PrintersPage` does -- pairing, using a queue, the printer's settings, test prints, the
 * waiting labels and removing a printer or an agent.
 */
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

    suspend fun createPairing(): ApiResult<Pairing> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.createPairing(inv) }
    }

    /** **Use this printer** on one of an agent's reported queues. */
    suspend fun use(
        agentId: String,
        queue: String,
    ): ApiResult<Printer> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.usePrinter(inv, NewPrinter(agentId = agentId, queue = queue)) }
    }

    suspend fun rename(
        id: String,
        name: String,
    ): ApiResult<Printer> = patch(id, "name", JsonPrimitive(name))

    /** Only `true` is ever sent: the server refuses `is_default: false` (exactly one default per inventory). */
    suspend fun makeDefault(id: String): ApiResult<Printer> = patch(id, "is_default", JsonPrimitive(true))

    suspend fun setContent(
        id: String,
        content: LabelContent,
    ): ApiResult<Printer> = patch(id, "content", JsonPrimitive(content.value))

    suspend fun setShowName(
        id: String,
        show: Boolean,
    ): ApiResult<Printer> = patch(id, "show_name", JsonPrimitive(show))

    /** `null` clears the owner's choice ("Other size"), so it goes out as a JSON null and not as nothing. */
    suspend fun setManualMedia(
        id: String,
        media: Media?,
    ): ApiResult<Printer> = patch(id, "manual_media", media?.let { client.json.encodeToJsonElement(it) } ?: JsonNull)

    suspend fun deletePrinter(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.deletePrinter(inv, id) }
    }

    suspend fun deleteAgent(id: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.deleteAgent(inv, id) }
    }

    suspend fun testPrint(id: String): ApiResult<PrintJob> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.testPrint(inv, id) }
    }

    suspend fun jobs(printerId: String): ApiResult<List<PrintJob>> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.listPrinterJobs(inv, printerId) }.map { it.jobs }
    }

    suspend fun cancelJob(jobId: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.cancelJob(inv, jobId) }
    }

    suspend fun cancelAll(printerId: String): ApiResult<Unit> {
        val inv = active.id ?: return noInventory()
        return client.call { printers.cancelAllJobs(inv, printerId) }
    }

    /**
     * One field per PATCH, hand-built: the generated `PrinterPatch` would go through a `Json` that writes its
     * unset fields as `null`, and `manual_media: null` CLEARS the owner's media choice -- a rename must not.
     */
    private suspend fun patch(
        id: String,
        field: String,
        value: JsonElement,
    ): ApiResult<Printer> {
        val inv = active.id ?: return noInventory()
        val body = JsonObject(mapOf(field to value))
        return client.raw(
            {
                patch("inventories/$inv/printers/$id") {
                    contentType(ContentType.Application.Json)
                    setBody(body)
                }
            },
            Printer.serializer(),
        )
    }

    private fun <T> noInventory(): ApiResult<T> =
        ApiResult.Err(TaldroError.BadRequest(null, "No inventory is selected", null))
}
