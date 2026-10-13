package com.taldro.app.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiConsent
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiCounter
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.AiWhere
import com.taldro.app.ai.FindHandoff
import com.taldro.app.ai.FindState
import com.taldro.app.ai.findState
import com.taldro.app.api.generated.models.FindAnswer
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.canEdit
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.platform.compressForUpload
import com.taldro.app.repo.FindRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The find surface's whole state: the photograph, the call, the answer and the line a failure leaves.
 *
 * [photo] is the compressed JPEG and lives HERE and in [FindHandoff] and nowhere else -- not in
 * `rememberSaveable`, not in a route argument, not in a file (`FindPhotoNotKeptTest`).
 */
@Suppress("LongParameterList")
data class FindUiState(
    val photo: ByteArray? = null,
    val working: Boolean = false,
    val answer: FindAnswer? = null,
    /** One plain sentence from [AiCopy.noticeForFind] for every failure that is not a plan's own refusal. */
    val notice: String? = null,
    /** The API `code` beside [notice], so a flow asserts on a code and never on copy (global testTag rule). */
    val noticeCode: String? = null,
    /**
     * A plan refusal, which is an explanation and not a fault: it is rendered as the plan's own banner where
     * the action is -- the plan's sentence, **See your plan**, the request id, and no Retry (#186). Everything
     * else is [notice], one line.
     */
    val refusal: TaldroError.PlanRefused? = null,
    /** `GET /me/ai`, whole (#186): the counter is decided from all of it, not from the taste alone. */
    val myAi: MyAi? = null,
    val generic: Boolean = false,
    /** Editor or above. **Create it from this photo** is composed for nobody else (plan, decided question 8). */
    val canWrite: Boolean = false,
    /** The capture is being compressed. Not [working]: nothing has been sent and nothing is being paid for. */
    val busy: Boolean = false,
) {
    /** The web's `aiCounter`: `text` null renders no line and is "no counter applies to you", never "none left". */
    val counter: AiCounter get() = AiCopy.aiCounter(myAi, AiWhere.INVENTORY)

    /** Which of the three answers is on screen, or null before there is one. */
    val state: FindState? get() = answer?.let { findState(it) }

    /**
     * A find needs a photograph, no call already in flight, and an allowance that is not spent --
     * `counter.exhausted`, which a spent taste, a spent plan allowance, a lapsed plan, a seat taken by others
     * and a plan without AI all set. A counter with no line at all is the unlimited case and never disables.
     */
    val canFindNow: Boolean get() = photo != null && !working && !busy && !counter.exhausted

    /** `ByteArray` has identity equality, so a `data class` holding one needs both of these written out. */
    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = answer.hashCode()
}

/**
 * **AI photo**: a photograph of the thing in your hand, matched against this inventory.
 *
 * It owns the photograph, the one call and which of the three answers is on screen. [onCreate] is handed the
 * draft that came back WITH the answer and **makes no request of its own**: one provider call per find,
 * already paid for (MF11). The photograph goes with it through [handoff], in memory.
 */
@Suppress("LongParameterList")
class FindViewModel(
    private val find: FindRepository,
    private val ai: AiRepository,
    private val capabilities: ServerCapabilities,
    private val active: ActiveInventory,
    private val handoff: FindHandoff,
    private val haptics: Haptics,
    private val compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
        compressForUpload(bytes, edge, quality)
    },
) : ViewModel() {
    private val mutable = MutableStateFlow(FindUiState())
    val state: StateFlow<FindUiState> = mutable.asStateFlow()

    /**
     * Where the draft goes. Set by the screen, which is what knows where the draft form is; the view model
     * hands over an object and never a destination.
     */
    var onCreate: (() -> Unit)? = null

    init {
        /**
         * Both of these are COLLECTED and not read once, and a real run against staging is why.
         *
         * This view model belongs to the app's start destination, which is composed before an inventory has
         * been chosen -- so a one-shot `active.current.value.canEdit` is read against `null`, comes back
         * false, and **Create it from this photo** is then missing for an OWNER, for the whole life of the
         * screen. The same is true of the capability: `GET /server` may not have answered yet. Collecting
         * also makes the two right after a switch, where a find in somebody else's inventory may be
         * view-only and the counter is a different plan's.
         */
        viewModelScope.launch {
            capabilities.ai.collect { capability -> mutable.update { it.copy(generic = capability.generic) } }
        }
        viewModelScope.launch {
            active.current.collect { inventory ->
                mutable.update { it.copy(canWrite = inventory.canEdit) }
                if (inventory != null) refreshAllowance()
            }
        }
        viewModelScope.launch { capabilities.refresh() }
    }

    /**
     * The shot, normalised at once -- `DraftViewModel.captured`'s rule and the same EXIF reason: a CameraX
     * capture carries its rotation in EXIF and the common decoder ignores it. Here it buys a second thing:
     * the provider is handed exactly the bytes an item created from this answer would carry.
     *
     * It does NOT send. The photograph is taken, and the AI action beside it is the press that spends.
     */
    fun captured(bytes: ByteArray?) {
        if (bytes == null) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true, notice = null, noticeCode = null, refusal = null) }
            val jpeg = runCatching { compress(bytes, MAX_EDGE, QUALITY) }.getOrNull()
            if (jpeg == null) {
                captureFailed(IllegalArgumentException("the capture could not be decoded"))
                return@launch
            }
            mutable.update { it.copy(photo = jpeg, busy = false, answer = null) }
        }
    }

    /** The camera or the picker refused. Nothing was sent, so nothing is retried and nothing is charged. */
    @Suppress("UnusedParameter") // The seam hands the failure over; the screen never shows its text.
    fun captureFailed(failure: Throwable) {
        haptics.play(Feedback.ERROR)
        mutable.update {
            it.copy(
                busy = false,
                notice = PhotoViewModel.MESSAGE_CAPTURE_FAILED,
                noticeCode = PhotoViewModel.ERROR_CODE_CAPTURE,
            )
        }
    }

    /**
     * The press that spends: ONE request, ONE answer, no retry. A second press while one is in flight is
     * inert rather than a second paid call.
     */
    fun findNow() {
        val photo = mutable.value.photo ?: return
        if (mutable.value.working) return
        mutable.update { it.copy(working = true, notice = null, noticeCode = null, refusal = null, answer = null) }
        viewModelScope.launch {
            val result = find.find(photo)
            // **Not now** (App Store 5.1.2(i)): nothing was sent; the photograph stays, nothing else is said.
            if (result is ApiResult.Err && result.error == AiConsent.declined) {
                mutable.update { it.copy(working = false) }
                return@launch
            }
            when (result) {
                is ApiResult.Ok -> {
                    haptics.play(Feedback.ADDED)
                    mutable.update { it.copy(working = false, answer = result.value) }
                }

                is ApiResult.Err -> {
                    haptics.play(Feedback.ERROR)
                    mutable.update {
                        it.copy(
                            working = false,
                            // The plan's refusal is drawn as the plan's own banner; handing it to the line as
                            // well would say the same thing twice in two voices.
                            notice =
                                if (result.error is TaldroError.PlanRefused) {
                                    null
                                } else {
                                    AiCopy.noticeForFind(result.error)
                                },
                            noticeCode = result.error.code,
                            refusal = result.error as? TaldroError.PlanRefused,
                        )
                    }
                    if (aiDisabled(result.error)) capabilities.refresh(force = true)
                }
            }
            // After EVERY attempt, not only a good one: a find that failed may still have been charged for,
            // and a counter that is too high beside an action that just failed is the worst of both answers.
            refreshAllowance()
        }
    }

    /**
     * **Create it from this photo**, in every one of the three states and in none of them a second call.
     *
     * The draft came back WITH the answer, so the hand-off is an object: the draft and the photograph go into
     * [FindHandoff] and the screen navigates. Nothing here reaches the network.
     *
     * Then the surface's own copy goes, exactly as [closed] clears it -- but NOT the hand-off slot, which the
     * draft screen has not read yet ([closed] drops it, and a create that called it would open an empty
     * form). This view model outlives the surface: it belongs to the scan screen, so an answer left here was
     * shown again the next time the surface opened, after an inventory switch too -- the previous
     * inventory's candidates under the new one's name.
     */
    fun createFromPhoto() {
        val st = mutable.value
        val draft = st.answer?.draft ?: return
        val photo = st.photo ?: return
        val inv = active.id ?: return
        handoff.hand(inv, draft, photo)
        onCreate?.invoke()
        clear()
    }

    /** A new photograph is a new question: the answer goes, the line goes, the camera comes back. */
    fun tryAnother() = clear()

    /** The surface is leaving. Nothing is left holding a photograph -- neither this nor the hand-off slot. */
    fun closed() {
        handoff.drop()
        clear()
    }

    private fun clear() {
        mutable.update { FindUiState(myAi = it.myAi, generic = it.generic, canWrite = it.canWrite) }
    }

    private fun aiDisabled(error: TaldroError): Boolean =
        error is TaldroError.Server && error.status == SERVICE_UNAVAILABLE && error.reason == AI_DISABLED

    /**
     * `GET /me/ai?inventory=<active>` (#186): a find is charged to the plan covering THIS inventory, which may
     * be somebody else's. A failed read leaves the last number alone rather than putting a wrong one on screen.
     */
    private suspend fun refreshAllowance() {
        when (val result = ai.allowanceHere()) {
            is ApiResult.Ok -> mutable.update { it.copy(myAi = result.value) }
            is ApiResult.Err -> Unit
        }
    }

    companion object {
        /** The same JPEG the photo screen and the draft screen produce: the API takes the same `image` object. */
        const val MAX_EDGE = 2048
        const val QUALITY = 85
        private const val SERVICE_UNAVAILABLE = 503
        private const val AI_DISABLED = "ai_disabled"
    }
}
