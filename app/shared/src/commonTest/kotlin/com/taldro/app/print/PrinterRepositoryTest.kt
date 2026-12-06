package com.taldro.app.print

import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.fake.PrinterBodies
import com.taldro.app.fake.TestGraph
import com.taldro.app.fake.seedInventory
import com.taldro.app.net.ApiResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

/** The printer management calls (#420) on the wire: their routes and their PATCH bodies. */
class PrinterRepositoryTest {
    /**
     * One field per PATCH. `manual_media: null` CLEARS the owner's media choice, so a rename that carried the
     * other fields as nulls would wipe it; and "Other size" must send an explicit null, not an empty object.
     * MUTATION (MP5, must-run): `patch` sends `PrinterPatch(name = …)` through the generated `updatePrinter` -> the
     * rename body carries `manual_media` (or the clear sends `{}`) and the key-set assertion fails.
     */
    @Test
    fun every_patch_carries_exactly_its_one_field() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val path = "inventories/${s.inventory.id}/printers/${PrinterBodies.PRINTER_ID}"
            g.server.respond("PATCH", path, 200, PrinterBodies.printer())
            val repo = g.graph.printerRepo
            val id = PrinterBodies.PRINTER_ID

            fun last(): JsonObject =
                g.server
                    .lastRequest("PATCH", path)
                    .body!!
                    .jsonObject

            assertIs<ApiResult.Ok<*>>(repo.rename(id, "Keller"))
            assertEquals(setOf("name"), last().keys)
            assertEquals("Keller", last()["name"]!!.jsonPrimitive.content)

            repo.makeDefault(id)
            assertEquals(mapOf("is_default" to "true"), last().mapValues { it.value.jsonPrimitive.content })

            repo.setContent(id, LabelContent.NUMBER_ONLY)
            assertEquals(mapOf("content" to "number_only"), last().mapValues { it.value.jsonPrimitive.content })

            repo.setShowName(id, false)
            assertEquals(mapOf("show_name" to "false"), last().mapValues { it.value.jsonPrimitive.content })

            repo.setManualMedia(id, PrintCopy.STOCKS.first { it.id == "dk-29x90" }.media)
            val media = last()["manual_media"]!!.jsonObject
            assertEquals(setOf("manual_media"), last().keys)
            assertEquals("29.0", media["width_mm"]!!.jsonPrimitive.content)
            assertEquals("die_cut", media["kind"]!!.jsonPrimitive.content)

            repo.setManualMedia(id, null)
            assertEquals(mapOf("manual_media" to JsonNull), last().toMap())
            g.close()
        }

    /** The routes the web's hooks call, one each. */
    @Test
    fun the_management_routes() =
        runTest {
            val g = TestGraph(scheduler = testScheduler)
            val owner = g.server.addUser("owner@example.com")
            val s = g.server.seedInventory(owner, "Home")
            g.signedIn(owner, s.inventory.id)
            val inv = "inventories/${s.inventory.id}"
            val printer = "$inv/printers/${PrinterBodies.PRINTER_ID}"
            g.server.respond("POST", "$inv/printers/pairings", 201, PrinterBodies.pairing())
            g.server.respond("POST", "$inv/printers", 201, PrinterBodies.printer())
            g.server.respond("POST", "$printer/test", 202, PrinterBodies.job("waiting"))
            g.server.respond("GET", "$printer/jobs", 200, PrinterBodies.jobs())
            g.server.respond("DELETE", "$printer/jobs", 204, null)
            g.server.respond("DELETE", "$inv/print-jobs/${PrinterBodies.JOB_ID}", 204, null)
            g.server.respond("DELETE", printer, 204, null)
            g.server.respond("DELETE", "$inv/printer-agents/${PrinterBodies.AGENT_ID}", 204, null)
            val repo = g.graph.printerRepo

            assertEquals("ABCD2345", (repo.createPairing() as ApiResult.Ok).value.code)
            assertIs<ApiResult.Ok<*>>(repo.use(PrinterBodies.AGENT_ID, "ZEBRA"))
            val use =
                g.server
                    .lastRequest("POST", "$inv/printers")
                    .body!!
                    .jsonObject
            assertEquals("ZEBRA", use["queue"]!!.jsonPrimitive.content)
            assertEquals(PrinterBodies.AGENT_ID, use["agent_id"]!!.jsonPrimitive.content)
            assertIs<ApiResult.Ok<*>>(repo.testPrint(PrinterBodies.PRINTER_ID))
            assertEquals(3, (repo.jobs(PrinterBodies.PRINTER_ID) as ApiResult.Ok).value.size)
            assertIs<ApiResult.Ok<*>>(repo.cancelAll(PrinterBodies.PRINTER_ID))
            assertIs<ApiResult.Ok<*>>(repo.cancelJob(PrinterBodies.JOB_ID))
            assertIs<ApiResult.Ok<*>>(repo.deletePrinter(PrinterBodies.PRINTER_ID))
            assertIs<ApiResult.Ok<*>>(repo.deleteAgent(PrinterBodies.AGENT_ID))
            for ((method, path) in listOf(
                "POST" to "$inv/printers/pairings",
                "POST" to "$printer/test",
                "DELETE" to "$printer/jobs",
                "DELETE" to "$inv/print-jobs/${PrinterBodies.JOB_ID}",
                "DELETE" to printer,
                "DELETE" to "$inv/printer-agents/${PrinterBodies.AGENT_ID}",
            )) {
                assertEquals(1, g.server.count(method, path), "$method $path")
            }
            g.close()
        }
}
