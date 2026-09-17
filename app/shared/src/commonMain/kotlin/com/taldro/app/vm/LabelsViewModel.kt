package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.net.ApiResult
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
    val labels: List<Label> = emptyList(),
    val spec: SheetSpec = LabelLayout.DEFAULT_SHEET,
    val busy: Boolean = false,
    /** The first refusal, in the sentence the server gave; the labels that did come back are still drawn. */
    val error: String? = null,
) {
    val pages: Int get() = LabelLayout.pageCount(labels.size, spec)
}

/**
 * The label sheet's model (spec "Printing"): one `tags/generate` per item, in order, then the sheet.
 *
 * Sequential and not parallel on purpose — `generate` takes the inventory's advisory lock, so a fan-out of
 * twenty would have the app queueing against itself for no gain on a job that prints a page.
 *
 * [load] runs once. Its guard is the difference between opening the screen and printing a second sheet: the
 * endpoint is idempotent, so a repeat would not mint new tags, but it would be a round trip and a lock per item
 * every time the composition restarts.
 */
class LabelsViewModel(
    private val ids: List<String>,
    private val items: ItemRepository,
    scope: CoroutineScope? = null,
) : ViewModel() {
    private val work: CoroutineScope = scope ?: viewModelScope

    private val _state = MutableStateFlow(LabelsUiState())
    val state: StateFlow<LabelsUiState> = _state.asStateFlow()

    private var started = false

    init {
        load()
    }

    fun load() {
        if (started) return
        started = true
        _state.update { it.copy(busy = true, error = null) }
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
