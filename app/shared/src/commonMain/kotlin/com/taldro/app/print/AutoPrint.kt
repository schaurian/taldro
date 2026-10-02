package com.taldro.app.print

import com.taldro.app.api.generated.models.JobState
import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.api.generated.models.PrintRequest
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.PrintPreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

data class AutoPrintState(
    val printerName: String? = null,
    val on: Boolean = true,
) {
    /** Only when the inventory has a printer (spec *Printing*). */
    val showSwitch: Boolean get() = printerName != null
}

data class NoteRecord(
    val job: String,
    val printer: String,
    val sentAt: Instant,
    /** The words of a refused print (no job was made); the note then says them with Print again. */
    val refused: String? = null,
    /** The printer the job went to, so **Print again** asks the same one (spec *Printing*, the web's note). */
    val printerId: String? = null,
)

sealed interface PrintNote {
    val text: String

    data class Sent(
        override val text: String,
    ) : PrintNote

    data class Waiting(
        override val text: String,
    ) : PrintNote

    data class Failed(
        override val text: String,
    ) : PrintNote
}

/**
 * The **Print label** switch and what follows a save with it on (#420): one per graph, shared by the
 * three create forms and the item screen. Notes live in memory only (decided question 24).
 *
 * [scope] is the graph's: the print after a save is launched there, not in the form's `viewModelScope`,
 * because the photo form is popped the moment its save lands and its scope would cancel the request.
 */
class AutoPrint(
    private val repo: PrinterRepository,
    private val preference: PrintPreference,
    private val clock: AppClock,
    private val scope: CoroutineScope,
) {
    private val mutable = MutableStateFlow(AutoPrintState(on = preference.read() ?: true))
    val state: StateFlow<AutoPrintState> = mutable.asStateFlow()

    private val records = MutableStateFlow<Map<String, NoteRecord>>(emptyMap())
    val notes: StateFlow<Map<String, NoteRecord>> = records.asStateFlow()

    /**
     * Reads the active inventory's default printer. Called when a create form opens. A failed read
     * clears it: no switch is the safe answer when nobody knows whether a printer exists.
     */
    suspend fun refresh() {
        val name =
            when (val r = repo.list()) {
                is ApiResult.Ok ->
                    r.value.printers
                        .firstOrNull { it.isDefault }
                        ?.name
                is ApiResult.Err -> null
            }
        mutable.update { it.copy(printerName = name) }
    }

    fun setOn(on: Boolean) {
        preference.write(on)
        mutable.update { it.copy(on = on) }
    }

    /** The second request after a save; its failure is never the save's. */
    suspend fun afterCreate(itemId: String) {
        if (!state.value.showSwitch) return
        if (!state.value.on) return
        send(itemId)
    }

    /** [afterCreate] on the graph's scope, so it outlives the form that saved. */
    fun launchAfterCreate(itemId: String): Job = scope.launch { afterCreate(itemId) }

    /** On the printer that failed, drawn afresh: always a new job; a refusal replaces the note too. */
    suspend fun printAgain(itemId: String) {
        val previous = records.value[itemId]
        send(itemId, previous?.printerId, previous?.printer)
    }

    fun clear(itemId: String) = records.update { it - itemId }

    private suspend fun send(
        itemId: String,
        printerId: String? = null,
        printerName: String? = null,
    ) {
        val r = repo.print(itemId, PrintRequest(printerId = printerId))
        if (r is ApiResult.Ok) {
            val job = r.value.job
            val note = NoteRecord(job.id, job.printerName, clock.now(), printerId = job.printerId)
            records.update { it + (itemId to note) }
        }
        if (r is ApiResult.Err) {
            // The web's toast after a refused print, said where the Android person looks: on the item.
            val printer = printerName ?: state.value.printerName.orEmpty()
            val note = NoteRecord("", printer, clock.now(), refused = refusal(r.error), printerId = printerId)
            records.update { it + (itemId to note) }
        }
    }

    suspend fun job(record: NoteRecord): PrintJob? =
        if (record.refused != null) null else (repo.job(record.job) as? ApiResult.Ok)?.value

    companion object {
        val WAITING_AFTER: Duration = 60.seconds

        /** What the note says now, the web's `noteView`, or null once there is nothing to say. */
        fun view(
            n: NoteRecord,
            job: PrintJob?,
            now: Instant,
        ): PrintNote? {
            if (n.refused != null) return PrintNote.Failed(n.refused)
            return when (job?.state ?: JobState.WAITING) {
                JobState.PRINTED, JobState.CANCELLED -> null
                JobState.FAILED -> PrintNote.Failed(PrintCopy.notPrinted(PrintCopy.reasonWords(job?.reason)))
                else ->
                    if (now - n.sentAt >= WAITING_AFTER) {
                        PrintNote.Waiting(PrintCopy.waitingFor(n.printer))
                    } else {
                        PrintNote.Sent(PrintCopy.labelSent(n.printer))
                    }
            }
        }

        /** The refusal's `details.reason`, or null. */
        fun reasonOf(error: TaldroError): String? =
            when (error) {
                is TaldroError.Conflict -> error.reason
                is TaldroError.BadRequest -> error.reason
                else -> null
            }

        /**
         * A refused print in the web's words (`NewPage.tsx`): the queue ceiling, else `Label not printed: <reason>`
         * from the shared table -- `unknown` when there is no reason, never the server's own message (parity #6).
         */
        fun refusal(error: TaldroError): String =
            when (val reason = reasonOf(error)) {
                "print_queue_full" -> PrintCopy.QUEUE_FULL
                else -> PrintCopy.notPrinted(PrintCopy.reasonWords(reason))
            }
    }
}
