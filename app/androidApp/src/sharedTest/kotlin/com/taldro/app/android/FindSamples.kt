package com.taldro.app.android

import com.taldro.app.ai.AiCopy
import com.taldro.app.api.generated.models.AiAccess
import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.FindAnswer
import com.taldro.app.api.generated.models.FindCandidate
import com.taldro.app.api.generated.models.FindMatch
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.net.PlanReason
import com.taldro.app.net.PlanRefusal
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.ImageSource
import com.taldro.app.vm.FindUiState
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * Fixed find answers for the instrumented tests and the captures: no view model, no server, no provider, and
 * no AI action spent to produce any of them.
 *
 * The photograph is a handful of bytes that no decoder will accept, ON PURPOSE. `FindPanel` composes the
 * preview NODE for as long as the bytes exist, decodable or not -- "the photo stays on screen whatever came
 * back" is a rule about the bytes -- so a sample that could not be drawn still exercises exactly the rule,
 * and no binary fixture lives in the repository. [FindShotsTest] paints its own picture instead.
 */
@OptIn(ExperimentalTime::class)
object FindSamples {
    private val at = Instant.parse("2026-09-22T10:00:00Z")

    /** Recognisable in a saved-state dump and in a file: what `FindPhotoNotKeptTest` looks for. */
    val PHOTO: ByteArray = "TALDRO-FIND-PHOTOGRAPH-MARKER".encodeToByteArray()

    /** A picture source that is never reached: every sample already holds a photograph. */
    val NO_CAMERA: ImageSource =
        object : ImageSource {
            override suspend fun capture(): ByteArray? = null

            override suspend fun pick(): ByteArray? = null
        }

    fun candidate(
        id: String,
        name: String,
        score: Float,
        path: List<PathEntry> = emptyList(),
        number: String? = null,
    ): FindCandidate =
        FindCandidate(
            childCount = 0,
            createdAt = at,
            description = "",
            id = id,
            inventoryId = "inv_1",
            name = name,
            properties = emptyMap(),
            quantity = 1,
            tags = emptyList(),
            updatedAt = at,
            path = path,
            score = score,
            number = number,
        )

    fun draft(name: String): AiDraft =
        AiDraft(
            confidence = 0.82,
            description = "Blue 18 V cordless drill with a battery",
            fromImage = listOf("name"),
            generic = false,
            model = "claude-sonnet-5",
            name = name,
            properties = emptyMap(),
            tags = emptyList(),
        )

    private fun taste(remaining: Long) = MyAi(access = AiAccess.TASTE, tasteRemaining = remaining)

    @Suppress("LongParameterList") // One named parameter per field a sample ever varies; a bag would hide it.
    private fun state(
        answer: FindAnswer?,
        canWrite: Boolean = true,
        remaining: Long = 3,
        working: Boolean = false,
        notice: String? = null,
        noticeCode: String? = null,
        refusal: TaldroError.PlanRefused? = null,
    ) = FindUiState(
        photo = PHOTO,
        working = working,
        answer = answer,
        notice = notice,
        noticeCode = noticeCode,
        refusal = refusal,
        myAi = taste(remaining),
        generic = false,
        canWrite = canWrite,
    )

    private val cellar = listOf(PathEntry("p_1", "Keller"), PathEntry("p_2", "Regal B"))

    /** FP03: one candidate named, two more behind **Not it?**. */
    fun sure(
        canWrite: Boolean = true,
        remaining: Long = 3,
    ): FindUiState =
        state(
            answer =
                FindAnswer(
                    candidates =
                        listOf(
                            candidate("itm_1", "Bohrmaschine", 0.71f, cellar, number = "000-042"),
                            candidate("itm_2", "Akkuschrauber", 0.52f, cellar),
                            candidate("itm_3", "Stichsäge", 0.44f),
                        ),
                    draft = draft("Bohrmaschine"),
                    matched = FindMatch.MEANING,
                    sure = true,
                ),
            canWrite = canWrite,
            remaining = remaining,
        )

    /** FP04: a comparison, in the API's own order, with no claim about any of them. */
    fun maybe(words: Boolean = false): FindUiState =
        state(
            answer =
                FindAnswer(
                    candidates =
                        listOf(
                            candidate("itm_1", "Akkuschrauber", 0.41f, cellar),
                            candidate("itm_2", "Bohrmaschine", 0.39f, cellar, number = "000-042"),
                        ),
                    draft = draft("Bohrmaschine"),
                    matched = if (words) FindMatch.WORDS else FindMatch.MEANING,
                    sure = false,
                ),
        )

    /** FP05: nothing near, and the name it looked for. */
    fun none(): FindUiState =
        state(
            answer =
                FindAnswer(
                    candidates = emptyList(),
                    draft = draft("Espressomaschine"),
                    matched = FindMatch.MEANING,
                    sure = false,
                ),
        )

    /** FP02: the photograph on screen and the action saying what it is doing. */
    fun working(): FindUiState = state(answer = null, working = true)

    /** FP06: the plan's own refusal, where the action is. */
    fun refused(): FindUiState =
        state(
            answer = null,
            refusal = TaldroError.PlanRefused(PlanRefusal(PlanReason.NO_AI), 403, "the API said this", "req-find-1"),
        )

    /** Every other failure, the `501` window included: one line, with its wire code beside it. */
    fun failed(): FindUiState = state(answer = null, notice = AiCopy.FIND_FAILED, noticeCode = "bad_gateway")
}
