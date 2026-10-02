package com.taldro.app.fake

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** Canned bodies for the printing routes (#420): the fake server does not model printers. */
object PrinterBodies {
    const val PRINTER_ID = "44444444-4444-7444-8444-000000000001"
    const val JOB_ID = "66666666-6666-7666-8666-000000000001"

    fun view(withPrinter: Boolean): JsonElement =
        Json.parseToJsonElement(
            if (!withPrinter) {
                """{"printers":[],"agents":[],"setup_url":null}"""
            } else {
                """{"printers":[{"id":"$PRINTER_ID","agent_id":"55555555-5555-7555-8555-000000000001",
                   "queue":"QL700","name":"Werkstatt","is_default":true,"content":"qr_and_number","show_name":true,
                   "media":{"width_mm":62.0,"length_mm":null,"kind":"continuous"},"media_source":"printer",
                   "manual_media":null,"online":true,"fits":true,"waiting":0}],"agents":[],
                   "setup_url":"https://ui.test/inv/x/printers"}"""
            },
        )

    const val SECOND_PRINTER_ID = "44444444-4444-7444-8444-000000000002"

    /** Two printers, the default first: the case Send to's chooser exists for. */
    fun viewTwo(): JsonElement =
        Json.parseToJsonElement(
            """{"printers":[
               {"id":"$PRINTER_ID","agent_id":"55555555-5555-7555-8555-000000000001",
               "queue":"QL700","name":"Werkstatt","is_default":true,"content":"qr_and_number","show_name":true,
               "media":{"width_mm":62.0,"length_mm":null,"kind":"continuous"},"media_source":"printer",
               "manual_media":null,"online":true,"fits":true,"waiting":0},
               {"id":"$SECOND_PRINTER_ID","agent_id":"55555555-5555-7555-8555-000000000001",
               "queue":"DYMO","name":"Büro","is_default":false,"content":"qr_only","show_name":false,
               "media":{"width_mm":12.0,"length_mm":null,"kind":"continuous"},"media_source":"printer",
               "manual_media":null,"online":true,"fits":true,"waiting":0}],"agents":[],
               "setup_url":"https://ui.test/inv/x/printers"}""",
        )

    /** A `409 conflict` with no `details.reason`: the words must come from the table, not the message. */
    fun refusalWithoutReason(): JsonElement =
        Json.parseToJsonElement("""{"error":{"code":"conflict","message":"server words","request_id":"r"}}""")

    fun jobText(
        state: String,
        reason: String? = null,
    ): String =
        """{"id":"$JOB_ID","printer_id":"$PRINTER_ID","printer_name":"Werkstatt","item_id":null,"item_name":null,
           "state":"$state","reason":${reason?.let { "\"$it\"" } ?: "null"},"created_at":"2026-09-28T10:00:00Z",
           "sent_at":null,"finished_at":null}"""

    fun job(
        state: String,
        reason: String? = null,
    ): JsonElement = Json.parseToJsonElement(jobText(state, reason))

    fun queued(): JsonElement = Json.parseToJsonElement("""{"job":${jobText("waiting")}}""")

    /** A `409 conflict` envelope with `details.reason` (API section 8, decided question 15). */
    fun refusal(reason: String): JsonElement =
        Json.parseToJsonElement(
            """{"error":{"code":"conflict","message":"refused","details":{"reason":"$reason"},"request_id":"r"}}""",
        )
}
