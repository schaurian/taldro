package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.JobState
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.api.generated.models.Media
import com.taldro.app.api.generated.models.Pairing
import com.taldro.app.api.generated.models.PrintJob
import com.taldro.app.api.generated.models.Printer
import com.taldro.app.api.generated.models.PrinterAgent
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.canEdit
import com.taldro.app.auth.isOwner
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.PrinterRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What an owner asked to remove, waiting for the confirmation the web does not ask for. */
sealed interface PrinterRemoval {
    val id: String
    val name: String

    data class OfPrinter(
        override val id: String,
        override val name: String,
    ) : PrinterRemoval

    data class OfAgent(
        override val id: String,
        override val name: String,
    ) : PrinterRemoval
}

data class PrintersUiState(
    val printers: List<Printer> = emptyList(),
    val agents: List<PrinterAgent> = emptyList(),
    /** The WAITING jobs of each printer that has any, by printer id: what the web's `Jobs` block lists. */
    val jobs: Map<String, List<PrintJob>> = emptyMap(),
    /** False until the first listing answers, so the empty state never flashes over printers on their way. */
    val loaded: Boolean = false,
    /** One write at a time, as on Trash: two taps in one frame must not both reach the server. */
    val busy: Boolean = false,
    /** Pairing, using a queue, every setting, test prints, Cancel all and both removals (`Member<Owner>`). */
    val isOwner: Boolean = false,
    /** Cancelling one waiting label is an editor's (`cancel_job` takes `Member<Editor>`). */
    val canEdit: Boolean = false,
    /** The code **Add printer** made, shown until the screen goes. */
    val pairing: Pairing? = null,
    /** A removal waiting for its confirmation; nothing is deleted until [PrintersViewModel.confirmRemoval]. */
    val removal: PrinterRemoval? = null,
    val error: TaldroError? = null,
    val errorMessage: String? = null,
) {
    val isEmpty: Boolean get() = loaded && printers.isEmpty() && agents.isEmpty()
}

/**
 * Inventory › Printers, the web's `PrintersPage` (#420) on the phone: pairing, agents and their queues, each
 * printer's media and settings, test prints and the waiting labels. Every member may look (decided question
 * 26); the writes follow the server's roles exactly, and the guard is taken before the launch from the live
 * role -- a downgrade with the screen open must not be able to write, and a viewer's tap never leaves the
 * device to collect a 403 the app already knows.
 *
 * Every write is followed by a refetch of the listing and the waiting labels, which is the web's
 * `invalidateQueries` of `printers` and `printerJobs`.
 */
class PrintersViewModel(
    private val repo: PrinterRepository,
    private val active: ActiveInventory,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val mutable = MutableStateFlow(roles(PrintersUiState()))
    val state: StateFlow<PrintersUiState> = mutable.asStateFlow()

    init {
        work.launch { active.current.collect { mutable.update(::roles) } }
        work.launch { fetch() }
    }

    /** The listing and the waiting labels again; the screen calls it every 10 s, the web's `refetchInterval`. */
    fun refresh() {
        work.launch { fetch() }
    }

    fun pair() =
        owner {
            when (val result = repo.createPairing()) {
                is ApiResult.Ok -> {
                    mutable.update { it.copy(pairing = result.value) }
                    result
                }
                is ApiResult.Err -> result
            }
        }

    fun usePrinter(
        agentId: String,
        queue: String,
    ) = owner { repo.use(agentId, queue) }

    /** Trimmed; a blank name or the name it already has sends nothing (the web's `onBlur` rule). */
    fun rename(
        id: String,
        name: String,
    ) {
        val trimmed = name.trim()
        val current = printer(id) ?: return
        if (trimmed.isEmpty() || trimmed == current.name) return
        owner { repo.rename(id, trimmed.take(MAX_NAME_LENGTH)) }
    }

    /** Only for a printer that is not the default already; the server refuses `is_default: false`. */
    fun makeDefault(id: String) {
        val current = printer(id) ?: return
        if (current.isDefault) return
        owner { repo.makeDefault(id) }
    }

    fun setContent(
        id: String,
        content: LabelContent,
    ) = owner { repo.setContent(id, content) }

    fun setShowName(
        id: String,
        show: Boolean,
    ) = owner { repo.setShowName(id, show) }

    /** `null` is **Other size**: the owner's choice is cleared. */
    fun setManualMedia(
        id: String,
        media: Media?,
    ) = owner { repo.setManualMedia(id, media) }

    /** Disabled on the web while the loaded labels do not fit; the server would answer `label_too_small`. */
    fun testPrint(id: String) {
        val current = printer(id) ?: return
        if (!current.fits) return
        owner { repo.testPrint(id) }
    }

    fun cancelJob(jobId: String) = write(allowed = mutable.value.canEdit) { repo.cancelJob(jobId) }

    fun cancelAll(printerId: String) = owner { repo.cancelAll(printerId) }

    /** Asks first: nothing is deleted until [confirmRemoval]. */
    fun askRemovePrinter(id: String) {
        val current = printer(id) ?: return
        if (!mutable.value.isOwner) return
        mutable.update { it.copy(removal = PrinterRemoval.OfPrinter(id, current.name)) }
    }

    fun askRemoveAgent(id: String) {
        val agent = mutable.value.agents.firstOrNull { it.id == id } ?: return
        if (!mutable.value.isOwner) return
        mutable.update { it.copy(removal = PrinterRemoval.OfAgent(id, agent.name)) }
    }

    fun dismissRemoval() {
        mutable.update { it.copy(removal = null) }
    }

    fun confirmRemoval() {
        val removal = mutable.value.removal ?: return
        mutable.update { it.copy(removal = null) }
        owner {
            when (removal) {
                is PrinterRemoval.OfPrinter -> repo.deletePrinter(removal.id)
                is PrinterRemoval.OfAgent -> repo.deleteAgent(removal.id)
            }
        }
    }

    fun clearError() {
        mutable.update { it.copy(error = null, errorMessage = null) }
    }

    private fun printer(id: String): Printer? = mutable.value.printers.firstOrNull { it.id == id }

    private fun owner(call: suspend () -> ApiResult<*>) = write(allowed = mutable.value.isOwner, call = call)

    private fun write(
        allowed: Boolean,
        call: suspend () -> ApiResult<*>,
    ) {
        if (mutable.value.busy || !allowed) return
        mutable.update { it.copy(busy = true, error = null, errorMessage = null) }
        work.launch {
            val refused = (call() as? ApiResult.Err)?.error
            mutable.update { it.copy(busy = false) }
            fetch()
            // The refetch clears the banner on its way through; a refusal is put back after it.
            if (refused != null) mutable.update { it.withError(refused) }
        }
    }

    private suspend fun fetch() {
        when (val result = repo.list()) {
            is ApiResult.Ok -> {
                val view = result.value
                val jobs =
                    view.printers
                        .filter { it.waiting > 0 }
                        .associate { p ->
                            p.id to
                                (repo.jobs(p.id) as? ApiResult.Ok)
                                    ?.value
                                    .orEmpty()
                                    .filter { it.state == JobState.WAITING }
                        }.filterValues { it.isNotEmpty() }
                val present = view.printers.map { p -> p.id } + view.agents.map { a -> a.id }
                mutable.update {
                    it.copy(
                        printers = view.printers,
                        agents = view.agents,
                        jobs = jobs,
                        loaded = true,
                        error = null,
                        errorMessage = null,
                        // A removal asked about a printer or agent that has since gone has nothing to confirm.
                        removal = it.removal?.takeIf { r -> r.id in present },
                    )
                }
            }
            is ApiResult.Err -> mutable.update { it.copy(loaded = true).withError(result.error) }
        }
    }

    private fun roles(state: PrintersUiState): PrintersUiState {
        val inventory = active.current.value
        return state.copy(isOwner = inventory.isOwner, canEdit = inventory.canEdit)
    }

    private fun PrintersUiState.withError(error: TaldroError): PrintersUiState =
        copy(
            error = error,
            errorMessage =
                when (error) {
                    is TaldroError.Network -> "No connection"
                    is TaldroError.Timeout -> "That took too long"
                    is TaldroError.Forbidden -> "Only the owner can change printers"
                    is TaldroError.NotFound -> "That is gone"
                    is TaldroError.Conflict -> conflictWords(error)
                    else -> error.message.ifBlank { "Something went wrong" }
                },
        )

    /** A print refusal in the web's words; any other conflict as the server put it. */
    private fun conflictWords(error: TaldroError.Conflict): String =
        when {
            error.reason != null -> AutoPrint.refusal(error)
            else -> error.message.ifBlank { "Something went wrong" }
        }

    companion object {
        /** `PrinterPatch.name`: 1 to 100 characters. */
        const val MAX_NAME_LENGTH = 100

        /** The web's `refetchInterval` for a printer's jobs. */
        const val POLL_MS = 10_000L
    }
}
