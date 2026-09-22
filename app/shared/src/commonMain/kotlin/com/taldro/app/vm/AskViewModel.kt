package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiCounter
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.AiWhere
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.questionTurn
import com.taldro.app.ai.turnOfAnswer
import com.taldro.app.ai.turnsOfThread
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ScannerPreferences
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
) {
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
            when (val result = ai.ask(threadId = mutable.value.threadId, question = question)) {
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
                        mutableEvents.tryEmit(AskEvent.Speak(answer.id, answer.body))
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
            it.copy(threadId = null, turns = emptyList(), pending = null, notice = null, noticeCode = null)
        }
    }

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

    private fun aiDisabled(error: TaldroError): Boolean =
        error is TaldroError.Server && error.status == SERVICE_UNAVAILABLE && error.reason == AI_DISABLED

    private companion object {
        const val SERVICE_UNAVAILABLE = 503
        const val AI_DISABLED = "ai_disabled"
    }
}
