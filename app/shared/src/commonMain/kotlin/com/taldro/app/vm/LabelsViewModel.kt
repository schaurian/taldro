package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.api.generated.models.LabelContent
import com.taldro.app.api.generated.models.PrintRequest
import com.taldro.app.api.generated.models.Printer
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.PrintCopy
import com.taldro.app.print.PrinterRepository
import com.taldro.app.repo.ItemRepository
import com.taldro.app.ui.labels.Label
import com.taldro.app.ui.labels.LabelLayout
import com.taldro.app.ui.labels.SheetSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class LabelsUiState(
    /** How many labels this sheet will hold: the ids it was opened with, before any is minted. */
    val count: Int = 0,
    /**
     * The person pressed **Create the tag(s)** (parity #2, the web's `started`). Opening the screen mints
     * nothing: every label is a tag written onto an item, so the press is the confirmation.
     */
    val started: Boolean = false,
    val labels: List<Label> = emptyList(),
    val spec: SheetSpec = LabelLayout.DEFAULT_SHEET,
    val busy: Boolean = false,
    /** The first refusal, in the sentence the server gave; the labels that did come back are still drawn. */
    val error: String? = null,
) {
    val pages: Int get() = LabelLayout.pageCount(labels.size, spec)
}

/** The **Send to** panel's state: the printers, the one-off choices and how many labels went out. */
data class SendState(
    val printers: List<Printer> = emptyList(),
    val printerId: String? = null,
    val content: LabelContent? = null,
    val showName: Boolean? = null,
    val large: Boolean = false,
    val busy: Boolean = false,
    val sent: Int? = null,
    val error: String? = null,
) {
    /** The chosen printer, else the default, else any. */
    val printer: Printer?
        get() =
            printers.firstOrNull { it.id == printerId } ?: printers.firstOrNull { it.isDefault }
                ?: printers.firstOrNull()
}

/**
 * The label sheet's model (spec "Printing"): one `tags/generate` per item, in order, then the sheet.
 *
 * Sequential and not parallel on purpose — `generate` takes the inventory's advisory lock, so a fan-out of
 * twenty would have the app queueing against itself for no gain on a job that prints a page.
 *
 * [load] runs once, and only when the person presses **Create the tag(s)** -- never on opening the screen
 * (parity #2). Its guard is the difference between that press and printing a second sheet: the endpoint is
 * idempotent, so a repeat would not mint new tags, but it would be a round trip and a lock per item.
 */
class LabelsViewModel(
    private val ids: List<String>,
    private val items: ItemRepository,
    scope: CoroutineScope? = null,
    /** Null in hand-built test fixtures: no **Send to**. */
    private val printers: PrinterRepository? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val _state = MutableStateFlow(LabelsUiState(count = ids.size))
    val state: StateFlow<LabelsUiState> = _state.asStateFlow()

    private var started = false

    private val sendState = MutableStateFlow(SendState())

    /** **Send to <printer>** above the sheet (#420, decided question 23). */
    val send: StateFlow<SendState> = sendState.asStateFlow()

    init {
        val repo = printers
        if (repo != null) {
            work.launch {
                val r = repo.list()
                if (r is ApiResult.Ok) sendState.update { it.copy(printers = r.value.printers) }
            }
        }
    }

    fun setSendContent(c: LabelContent) = sendState.update { it.copy(content = c) }

    fun setSendShowName(on: Boolean) = sendState.update { it.copy(showName = on) }

    fun setSendLarge(on: Boolean) = sendState.update { it.copy(large = on) }

    /** The chooser shown when the inventory has more than one printer (parity #5, the web's `Select`). */
    fun setSendPrinter(id: String) = sendState.update { it.copy(printerId = id) }

    /**
     * One `print` per item on the chosen printer, with this print's one-off choices (decided question 23).
     * The first refusal stops the run, as on the web (`SendToPanel.tsx`): the rest would be refused for the
     * same reason, and the count says how far it got.
     */
    fun sendTo() {
        val repo = printers ?: return
        val st = sendState.value
        val printer = st.printer ?: return
        if (st.busy) return
        sendState.update { it.copy(busy = true, sent = null, error = null) }
        work.launch {
            var n = 0
            for (id in ids) {
                val body =
                    PrintRequest(
                        printerId = printer.id,
                        content = st.content ?: printer.content,
                        showName = st.showName ?: printer.showName,
                        large = st.large,
                    )
                when (val r = repo.print(id, body)) {
                    is ApiResult.Ok -> n += 1
                    is ApiResult.Err -> {
                        sendState.update { it.copy(error = sendRefusal(r.error)) }
                        break
                    }
                }
                sendState.update { it.copy(sent = n) }
            }
            sendState.update { it.copy(busy = false) }
        }
    }

    fun load() {
        if (started) return
        started = true
        _state.update { it.copy(started = true, busy = true, error = null) }
        work.launch {
            var firstError: String? = null
            val made = mutableListOf<Label>()
            for (id in ids) {
                val detail = items.get(id)
                if (detail is ApiResult.Err) {
                    firstError = firstError ?: detail.error.message
                    continue
                }
                val item = (detail as ApiResult.Ok).value
                when (val minted = items.generateTag(id)) {
                    is ApiResult.Err -> firstError = firstError ?: minted.error.message
                    is ApiResult.Ok -> {
                        made +=
                            Label(
                                // The link when the server has a public UI URL, else the bare tag: a label with
                                // the bare tag still scans in the apps and opens nothing in a phone's camera,
                                // which is better than a label with nothing on it.
                                payload = minted.value.url ?: minted.value.tag,
                                number = item.number.orEmpty(),
                                name = item.name,
                            )
                        _state.update { it.copy(labels = made.toList()) }
                    }
                }
            }
            _state.update { it.copy(busy = false, error = firstError) }
        }
    }

    /** The sheet controls. Corrected to something that fits A4, so no control can draw off the paper. */
    fun setSpec(spec: SheetSpec) {
        _state.update { it.copy(spec = LabelLayout.clamp(spec)) }
    }

    fun setStartAt(cell: Int) {
        _state.update { it.copy(spec = LabelLayout.clamp(it.spec.copy(startAt = cell))) }
    }
}

/** Send to's refusal line: the web's `TOO_SMALL` sentence for `label_too_small`, else the shared refusal. */
internal fun sendRefusal(error: TaldroError): String =
    if (AutoPrint.reasonOf(error) == "label_too_small") PrintCopy.TOO_SMALL else AutoPrint.refusal(error)
