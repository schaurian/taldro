package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiConsent
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiCounter
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.AiWhere
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.ProposalLines
import com.taldro.app.ai.questionTurn
import com.taldro.app.ai.turnOfAnswer
import com.taldro.app.ai.turnsOfThread
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.Pick
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.api.generated.models.ProposalView
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.SystemClock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** The contract's own cap (`ai::ask::QUESTION_MAX`). Above it the API answers `422`; this app never sends one. */
const val QUESTION_MAX: Int = 2000

/**
 * The card's own state for one turn's proposal (#460): the picks and the unchecked ops are LOCAL until **Do it**
 * -- nothing is sent on a pick or a toggle -- and [notice] is the one line a tap that did not work leaves.
 */
data class ProposalCardState(
    val picks: Map<Int, Pick> = emptyMap(),
    val unchecked: Set<Int> = emptySet(),
    /** A confirm, cancel or undo is in flight: every control of the card is disabled. */
    val busy: Boolean = false,
    /** The request in flight is an undo, so **Undo** reads "Undoing…". */
    val undoing: Boolean = false,
    /** `ask.action.stale`, `.closed` or `.failed`; null after a tap that worked. */
    val notice: String? = null,
)

data class AskUiState(
    /** `GET /server`'s `ai.ask`. False draws NOTHING about asking and sends nothing (must-run MA1). */
    val canAsk: Boolean = false,
    /** `ai.generic`: the operator configured something other than Anthropic, and one label says so. */
    val generic: Boolean = false,
    /** The thread this conversation belongs to: null until the first answer names one. */
    val threadId: String? = null,
    val turns: List<AskTurn> = emptyList(),
    /**
     * The question that has been sent and not yet answered. It is NOT a committed turn: a failure clears it
     * and leaves the conversation as it was, because a transcript holding a question that was never answered
     * says something that did not happen. The screen draws it as a question turn plus [AiCopy.ASK_THINKING].
     */
    val pending: String? = null,
    val typed: String = "",
    /** One plain sentence from [AiCopy.noticeForAsk]. Never an `ErrorBanner`: the retry is the Ask control. */
    val notice: String? = null,
    /** The API `code` beside it, so flows assert on codes and never on copy (spec 6.7, 9.3). */
    val noticeCode: String? = null,
    /** `GET /me/ai`, whole (#186): the counter is decided from all of it, not from the taste alone. */
    val myAi: MyAi? = null,
    /** A conversation opened from the list is being read back. */
    val loading: Boolean = false,
    /** Each proposal card's local state, by the id of the turn that carries the proposal. */
    val cards: Map<String, ProposalCardState> = emptyMap(),
) {
    fun card(turnId: String): ProposalCardState = cards[turnId] ?: ProposalCardState()

    val sending: Boolean get() = pending != null

    val canSend: Boolean
        get() = canAsk && !sending && typed.isNotBlank() && typed.trim().length <= QUESTION_MAX

    val sendLabel: String get() = if (sending) AiCopy.ASK_SENDING else AiCopy.ASK_SEND

    /** The web's `aiCounter`: `text` null renders no line at all. **Ask** stays enabled either way. */
    val counter: AiCounter get() = AiCopy.aiCounter(myAi, AiWhere.INVENTORY)

    val empty: Boolean get() = turns.isEmpty() && pending == null

    /** **New conversation** is offered only when there is one to leave. */
    val canStartNew: Boolean get() = turns.isNotEmpty() || threadId != null
}

/**
 * What this screen asks the PLATFORM to do, as opposed to what it draws. Speaking is the phone's, not the
 * server's, and it needs a `TextToSpeech` that only a composition can `remember`, so the view model says what
 * should be spoken and the screen owns the engine. That also keeps this class free of every platform type,
 * which is what lets the whole of the behaviour above be tested in `commonTest` with no phone at all.
 */
sealed interface AskEvent {
    data class Speak(
        val turnId: String,
        val text: String,
    ) : AskEvent

    data object StopSpeaking : AskEvent
}

/**
 * "Ask taldro" (spec "Ask taldro"): one conversation about one inventory.
 *
 * [seedThreadId] is a SEED, not a binding. It is the route argument that opened this screen -- a conversation
 * picked from the list -- and once read the view model owns the thread id, learning a new one from the first
 * answer of a fresh conversation. That is why **New conversation** clears this object instead of navigating:
 * pushing a second `AskRoute` would stack Ask on Ask and make Back walk out through conversations the person
 * thought they had left.
 */
class AskViewModel(
    private val seedThreadId: String?,
    private val ai: AiRepository,
    private val capabilities: ServerCapabilities,
    private val preferences: ScannerPreferences,
    private val clock: AppClock = SystemClock,
) : ViewModel() {
    private val mutable = MutableStateFlow(AskUiState())
    val state: StateFlow<AskUiState> = mutable.asStateFlow()

    private val mutableEvents = MutableSharedFlow<AskEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<AskEvent> = mutableEvents.asSharedFlow()

    /** Turns made in this session have no server id yet; this counter gives them a stable `LazyColumn` key. */
    private var localTurns = 0

    init {
        viewModelScope.launch {
            capabilities.ai.collect { capability ->
                mutable.update { it.copy(canAsk = capability.ask, generic = capability.generic) }
            }
        }
        viewModelScope.launch {
            // Not `force`: this screen is reached from Home, which asked on the way in. A stale "no AI" here
            // would be a screen that cannot be reached at all, so there is nothing to correct.
            capabilities.refresh()
            if (!capabilities.ai.value.ask) return@launch
            refreshAllowance()
            seedThreadId?.let { loadThread(it) }
        }
    }

    fun setTyped(question: String) = mutable.update { it.copy(typed = question) }

    fun send() {
        if (!mutable.value.canSend) return
        val question = mutable.value.typed.trim()
        // Before the request, not after the answer: a new question replaces whatever is being read aloud, and
        // the person should not have to listen to the last answer while waiting for the next one.
        mutableEvents.tryEmit(AskEvent.StopSpeaking)
        mutable.update { it.copy(pending = question, notice = null, noticeCode = null) }
        viewModelScope.launch {
            val result = ai.ask(threadId = mutable.value.threadId, question = question)
            // **Not now** (App Store 5.1.2(i)): nothing was sent, and the question stays in the box.
            if (result is ApiResult.Err && result.error == AiConsent.declined) {
                mutable.update { it.copy(pending = null) }
                return@launch
            }
            when (result) {
                is ApiResult.Ok -> {
                    val asked = questionTurn("local-${localTurns++}", question)
                    val answer = turnOfAnswer(id = "local-${localTurns++}", answer = result.value)
                    mutable.update {
                        it.copy(
                            turns = it.turns + asked + answer,
                            threadId = result.value.threadId,
                            typed = "",
                            pending = null,
                        )
                    }
                    if (preferences.speakAnswers.value) {
                        mutableEvents.tryEmit(AskEvent.Speak(answer.id, spokenText(answer)))
                    }
                }

                is ApiResult.Err -> {
                    mutable.update {
                        it.copy(
                            pending = null,
                            notice = AiCopy.noticeForAsk(result.error),
                            noticeCode = result.error.code,
                        )
                    }
                    if (aiDisabled(result.error)) capabilities.refresh(force = true)
                }
            }
            // On settle, both ways: a question that failed may still have been charged for.
            refreshAllowance()
        }
    }

    /** Keeps [AskUiState.typed]: those are the person's words, and this control was about the conversation. */
    fun newConversation() {
        mutableEvents.tryEmit(AskEvent.StopSpeaking)
        mutable.update {
            it.copy(
                threadId = null,
                turns = emptyList(),
                pending = null,
                notice = null,
                noticeCode = null,
                cards = emptyMap(),
            )
        }
    }

    // --- the proposal card (#460): nothing below runs except from a tap ---

    /** Picks one of an op's stored choices: [itemId] for "which one?", [toId] for "where?". Local only. */
    fun pick(
        turnId: String,
        index: Int,
        itemId: String? = null,
        toId: String? = null,
    ) = updateCard(turnId) { card ->
        val old = card.picks[index] ?: Pick(index = index)
        val next = old.copy(itemId = itemId ?: old.itemId, toId = toId ?: old.toId)
        card.copy(picks = card.picks + (index to next))
    }

    /** Checks or unchecks one op of a proposal with several. Local only. */
    fun toggle(
        turnId: String,
        index: Int,
    ) = updateCard(turnId) { card ->
        card.copy(unchecked = if (index in card.unchecked) card.unchecked - index else card.unchecked + index)
    }

    /**
     * **Do it**: the ONE place this app confirms a proposal. Never from an answer arriving, a reload or a pick
     * (must-run MD1). The body is [ProposalLines.confirmBody]; the card then draws the server's answer.
     */
    fun doIt(turnId: String) {
        val view = proposalOf(turnId) ?: return
        val card = mutable.value.card(turnId)
        if (card.busy || !ProposalLines.canConfirm(view, card.picks, card.unchecked)) return
        val body = ProposalLines.confirmBody(view, card.picks, card.unchecked)
        updateCard(turnId) { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            when (val result = ai.confirm(view.id, body)) {
                is ApiResult.Ok -> settle(turnId, result.value, null)
                is ApiResult.Err -> failed(turnId, view, result.error)
            }
        }
    }

    fun cancel(turnId: String) {
        val view = proposalOf(turnId) ?: return
        if (mutable.value.card(turnId).busy || view.state != ProposalState.PROPOSED) return
        updateCard(turnId) { it.copy(busy = true, notice = null) }
        viewModelScope.launch {
            when (val result = ai.cancel(view.id)) {
                is ApiResult.Ok -> settle(turnId, view.copy(state = ProposalState.CANCELLED), null)
                is ApiResult.Err -> failed(turnId, view, result.error)
            }
        }
    }

    fun undo(turnId: String) {
        val view = proposalOf(turnId) ?: return
        val change = view.change ?: return
        if (mutable.value.card(turnId).busy || !ProposalLines.canUndo(view, clock.now())) return
        updateCard(turnId) { it.copy(busy = true, undoing = true, notice = null) }
        viewModelScope.launch {
            when (val result = ai.undo(change.changeId, view)) {
                is ApiResult.Ok ->
                    settle(
                        turnId,
                        view.copy(change = change.copy(undoneAt = clock.now(), left = result.value.left)),
                        null,
                    )
                is ApiResult.Err -> failed(turnId, view, result.error)
            }
        }
    }

    /**
     * The web's rule: stale -> the fresh view the 409 carries, and the stale line; closed -> the proposal read
     * again, and the closed line; anything else -> the failed line, with the card as it was.
     */
    private suspend fun failed(
        turnId: String,
        view: ProposalView,
        error: TaldroError,
    ) {
        when {
            error is TaldroError.ProposalStale && error.proposal != null ->
                settle(turnId, error.proposal, AiCopy.ACTION_STALE)
            error is TaldroError.ProposalClosed -> {
                val fresh = (ai.proposal(view.id) as? ApiResult.Ok)?.value ?: view
                settle(turnId, fresh, AiCopy.ACTION_CLOSED)
            }
            else -> updateCard(turnId) { it.copy(busy = false, undoing = false, notice = AiCopy.ACTION_FAILED) }
        }
    }

    private fun settle(
        turnId: String,
        view: ProposalView,
        notice: String?,
    ) = mutable.update { st ->
        st.copy(
            turns = st.turns.map { if (it.id == turnId) it.copy(proposal = view) else it },
            cards = st.cards + (turnId to st.card(turnId).copy(busy = false, undoing = false, notice = notice)),
        )
    }

    private fun proposalOf(turnId: String): ProposalView? =
        mutable.value.turns
            .firstOrNull { it.id == turnId }
            ?.proposal

    private fun updateCard(
        turnId: String,
        change: (ProposalCardState) -> ProposalCardState,
    ) = mutable.update { st -> st.copy(cards = st.cards + (turnId to change(st.card(turnId)))) }

    private suspend fun loadThread(id: String) {
        mutable.update { it.copy(loading = true, notice = null, noticeCode = null) }
        when (val result = ai.thread(id)) {
            is ApiResult.Ok ->
                mutable.update {
                    it.copy(loading = false, threadId = result.value.id, turns = turnsOfThread(result.value))
                }
            // The same sentence every failure gets. What separates a thread that is not there from a provider
            // that is down is the CODE beside it, which is this app's convention and what a flow asserts on.
            is ApiResult.Err ->
                mutable.update {
                    it.copy(
                        loading = false,
                        notice = AiCopy.noticeForAsk(result.error),
                        noticeCode = result.error.code,
                    )
                }
        }
    }

    /** A failed read leaves the last number alone: it is decoration beside a control that works without it. */
    private suspend fun refreshAllowance() {
        // `allowanceHere`, not `allowance` (#186): a question is charged to the plan covering THIS inventory.
        when (val result = ai.allowanceHere()) {
            is ApiResult.Ok -> mutable.update { it.copy(myAi = result.value) }
            is ApiResult.Err -> Unit
        }
    }

    /**
     * What Speak answers reads: the answer, then -- only while its proposal is open -- "Tap Do it to confirm."
     * Nothing is ever confirmed by voice (ruling D1); this line says where the decision is.
     */
    private fun spokenText(turn: AskTurn): String =
        if (turn.proposal?.state == ProposalState.PROPOSED) {
            "${turn.body} ${AiCopy.ACTION_TAP_TO_CONFIRM}"
        } else {
            turn.body
        }

    private fun aiDisabled(error: TaldroError): Boolean =
        error is TaldroError.Server && error.status == SERVICE_UNAVAILABLE && error.reason == AI_DISABLED

    private companion object {
        const val SERVICE_UNAVAILABLE = 503
        const val AI_DISABLED = "ai_disabled"
    }
}
