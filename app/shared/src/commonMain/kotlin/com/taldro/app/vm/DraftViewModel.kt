package com.taldro.app.vm

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.taldro.app.ai.AiConsent
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AiCounter
import com.taldro.app.ai.AiRepository
import com.taldro.app.ai.FindHandoff
import com.taldro.app.ai.autoDraftEnabled
import com.taldro.app.api.generated.models.AiDraft
import com.taldro.app.api.generated.models.CreateItem
import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateProbe
import com.taldro.app.api.generated.models.ImageWrite
import com.taldro.app.api.generated.models.MyAi
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.PlacementRequest
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.canEdit
import com.taldro.app.net.ApiResult
import com.taldro.app.net.ServerCapabilities
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.platform.ScannerPreferences
import com.taldro.app.platform.compressForUpload
import com.taldro.app.print.AutoPrint
import com.taldro.app.print.AutoPrintState
import com.taldro.app.repo.ItemRepository
import com.taldro.app.scan.CodePayload
import com.taldro.app.ui.nav.CarriedPlace
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * One row of the properties editor. [drafted] is the mark: a machine wrote this and nobody has touched it.
 */
data class DraftProperty(
    val key: String,
    val value: String,
    val drafted: Boolean = false,
)

/** The screen is either taking the photograph or editing what the photograph produced. There is no third state. */
enum class DraftStage { Capturing, Editing }

@Suppress("LongParameterList")
data class DraftUiState(
    val parentId: String?,
    val stage: DraftStage = DraftStage.Capturing,
    /** The compressed JPEG. It is never dropped by anything but **Retake**: see [DraftViewModel.retake]. */
    val photo: ByteArray? = null,
    val name: String = "",
    val nameDrafted: Boolean = false,
    val description: String = "",
    val descriptionDrafted: Boolean = false,
    val properties: List<DraftProperty> = emptyList(),
    /** What the person has accepted. Empty until they tap a suggestion; the create sends exactly this. */
    val tags: List<String> = emptyList(),
    /** What the draft proposed and nobody has decided about yet. */
    val suggestedTags: List<String> = emptyList(),
    val canDraft: Boolean = false,
    val autoDraft: Boolean = false,
    val generic: Boolean = false,
    val drafting: Boolean = false,
    /** The one line a failed or refused draft leaves behind; `null` while nothing has gone wrong. */
    val notice: String? = null,
    /** The API `code` beside [notice], so a flow asserts on a code and never on copy (global testTag rule). */
    val noticeCode: String? = null,
    /** `GET /me/ai`: the operator's cap and what is left of it. */
    val myAi: MyAi? = null,
    val busy: Boolean = false,
    val error: TaldroError? = null,
    /** #374. The box's name for the row; null draws **Top level**. [parentId] is the place itself. */
    val placeName: String? = null,
    /** The box's ancestors, root first; only a suggestion carries them. */
    val placePath: List<PathEntry> = emptyList(),
    /** Why this place, in words; only a suggestion has one. */
    val placeReason: String? = null,
    /** Given when the screen opened, or picked since: no answer replaces it. */
    val placePinned: Boolean = false,
    /** Given when the screen opened: the row is not drawn. */
    val placeFixed: Boolean = false,
    /** Non-null while the in-screen picker is open. */
    val placePicker: PlacePickerState? = null,
    /** #378: the last answer, with the probe it answers; any failure is null, which is no hint. */
    val duplicates: DuplicateAnswerFor? = null,
    /** #378: the rows the person said are not the same, for this form (a retake keeps them). */
    val dismissed: Set<String> = emptySet(),
    /** #378: the match whose **Add** is in flight, so a second tap is inert. */
    val dupAdding: String? = null,
    /** #378: the match whose **Add** failed; its row says so and the form is untouched. */
    val dupAddFailed: String? = null,
    /** The camera was opened from the form's **Add a photo**: Back returns to the form, not out of it. */
    val photoFromForm: Boolean = false,
) {
    /** #378: what the form holds now, as a probe. The draft form has no number field. */
    val dupProbe get() =
        duplicateProbe(
            name,
            description,
            properties.filter { it.key.isNotBlank() }.associate { it.key.trim() to it.value },
            tags,
            null,
        )

    /** #378: the rows to draw -- only for an answer to exactly what the form holds now. */
    val duplicateRows: List<DuplicateMatch> get() = visibleMatches(duplicates, dupProbe, dismissed)

    /**
     * A name is all an item needs, as on the web's form: the photograph is optional since **Add details**
     * (review r1) opens this form with none. A form opened from the camera still has one before it gets here.
     */
    val canSave: Boolean get() = name.isNotBlank() && !busy

    /**
     * A draft needs a server that has it, a photograph to send, no call already in flight, and an allowance
     * that is not spent -- `counter.exhausted`, which a spent taste sets. A counter with no line at all is the
     * unlimited case and the opposite of none left, so it never disables anything.
     */
    val canDraftNow: Boolean get() = canDraft && photo != null && !drafting && !counter.exhausted

    /** The web's `aiCounter`: `text` null renders no line, and is "no counter applies to you", never "none left". */
    val counter: AiCounter get() = AiCopy.aiCounter(myAi)

    /** `ByteArray` has identity equality, so a `data class` holding one needs both of these written out. */
    override fun equals(other: Any?): Boolean = this === other

    override fun hashCode(): Int = parentId.hashCode()
}

sealed interface DraftEvent {
    /** The create landed: the screen pops and the caller opens the item it made. */
    data class Created(
        val itemId: String,
    ) : DraftEvent

    /** #378: **Add n to it** landed on an existing item: the form closes and that item opens, with **Undo**. */
    data class Added(
        val itemId: String,
        val n: Int,
    ) : DraftEvent
}

/**
 * The whole new-item-from-photo form: the photograph, the fields, the marks, the offered tags, the notice
 * line and the counter.
 *
 * It is the only place that decides which of the API's answers becomes which sentence, and the only place
 * that knows what a draft FILLS and what it merely OFFERS. Nothing here writes anything until [save]: a draft
 * is not a write, no item exists yet, and "nothing is saved unsaid" is the rule the whole screen is built
 * around.
 */
@Suppress("LongParameterList", "TooManyFunctions")
@OptIn(FlowPreview::class)
class DraftViewModel(
    parentId: String?,
    private val items: ItemRepository,
    private val ai: AiRepository,
    private val capabilities: ServerCapabilities,
    private val preferences: ScannerPreferences,
    private val active: ActiveInventory,
    private val haptics: Haptics,
    /**
     * Where **Create it from this photo** left the draft and the photograph (#342). Read ONCE, in `init`, and
     * only when [fromFind]; reading clears it, so the next visit to this screen is a fresh camera.
     */
    private val findHandoff: FindHandoff = FindHandoff(),
    private val fromFind: Boolean = false,
    /** **Add details** (review r1): open on the form, no camera first, no photograph required. */
    private val manual: Boolean = false,
    /** What the quick panel's Name field held; only read when [manual]. */
    private val initialName: String = "",
    /**
     * Where Home's panel said **Goes in** (app sweep 2, #1): drawn in the place row WITH **Change**, pinned only
     * when the person picked it there. Ignored when [parentId] is given -- that is a screen opened inside a place.
     */
    carried: CarriedPlace? = null,
    /**
     * The entry's saved state (app sweep 2, #4): the form's typed words survive a process death through it.
     * Words only -- see [DraftFields] for what is kept out and why.
     */
    private val saved: SavedStateHandle = SavedStateHandle(),
    private val compress: suspend (ByteArray, Int, Int) -> ByteArray = { bytes, edge, quality ->
        compressForUpload(bytes, edge, quality)
    },
    /** Null in hand-built test fixtures: no switch, no print after the save. */
    private val autoPrint: AutoPrint? = null,
) : ViewModel() {
    /**
     * A screen opened inside a place starts PINNED (#374): that place is the person's choice, and nothing
     * asks about it or replaces it (MA1). A screen opened at the top level starts open.
     */
    private val mutable =
        MutableStateFlow(
            DraftUiState(parentId = parentId, placePinned = parentId != null, placeFixed = parentId != null)
                .withCarried(if (parentId == null) carried else null),
        )

    /** The words to ask about, or null for "ask nothing". Debounced in `init`. */
    private val placeWords = MutableStateFlow<PlacementRequest?>(null)

    /** #378: the words of the duplicate ask (debounced) and its tags (not debounced), beside [placeWords]. */
    private val dupWords = MutableStateFlow(DuplicateProbe(name = ""))
    private val dupTags = MutableStateFlow<List<String>>(emptyList())

    /** The picker's search, or null while it is closed. */
    private val pickerQueries = MutableStateFlow<String?>(null)
    val state: StateFlow<DraftUiState> = mutable.asStateFlow()

    private val channel = MutableSharedFlow<DraftEvent>(extraBufferCapacity = 1)
    val events: SharedFlow<DraftEvent> = channel.asSharedFlow()

    /** The Print label switch (#420): its state, shared with the other create forms through [AutoPrint]. */
    val printState: StateFlow<AutoPrintState> = autoPrint?.state ?: MutableStateFlow(AutoPrintState())

    fun setPrintOn(on: Boolean) {
        autoPrint?.setOn(on)
    }

    init {
        /**
         * A find already paid for a draft, so this screen opens with it APPLIED and asks for nothing.
         *
         * Through [apply], which is the function the screen's own success path calls: the marks, the property
         * rules and the tag acceptance are therefore identical, and there is exactly ONE way a draft reaches
         * this form. `captured` is deliberately NOT used -- it is what starts an automatic draft, and a
         * second provider call here would charge somebody twice for one photograph (MF11).
         */
        if (manual) {
            mutable.update { it.copy(stage = DraftStage.Editing, name = initialName) }
        }
        // Back from a process death: the words the person had typed, over the route's seed (#4).
        restoreFields()
        // A seeded name is words about the thing: an unpinned place is asked about, as a typed one would be.
        if (manual) placeChanged()
        if (fromFind) {
            findHandoff.take(active.id)?.let { handed ->
                mutable.update { it.copy(stage = DraftStage.Editing, photo = handed.photo) }
                apply(handed.draft)
            }
        }
        // The switch shows only while this inventory has a printer (#420).
        viewModelScope.launch { autoPrint?.refresh() }
        viewModelScope.launch {
            capabilities.refresh()
            val capability = capabilities.ai.value
            mutable.update {
                it.copy(
                    // Editor or above, the same role gate the create panel that opened this screen uses, and
                    // the same one the API enforces: drafting spends the instance's money.
                    canDraft = capability.drafts && active.current.value.canEdit,
                    autoDraft = autoDraftEnabled(preferences.autoDraftChoice.value, capability),
                    generic = capability.generic,
                )
            }
            refreshAllowance()
        }
        // #374. One request per settled pause, the latest words only; an answer to words the person has since
        // changed is cancelled by `collectLatest`. A failure -- an older server's 404, the contract's 501 -- is
        // Top level and no notice.
        viewModelScope.launch {
            placeWords.debounce(PLACE_DEBOUNCE_MS).distinctUntilChanged().collectLatest { body ->
                if (body == null || mutable.value.placePinned) return@collectLatest
                when (val result = items.suggestPlacement(body)) {
                    is ApiResult.Ok -> {
                        val suggestion = result.value.suggestion ?: return@collectLatest
                        mutable.update { it.withSuggestion(suggestion) }
                    }
                    // Parity #8: a failed ask is Top level with no reason line, never the previous words' place.
                    is ApiResult.Err -> mutable.update { it.withoutSuggestion() }
                }
            }
        }
        // #378. The words settle for 500 ms, a tag asks at once; the latest probe only. Any failure -- an older
        // server's 404, the contract's 501 -- is no hint, and no notice.
        viewModelScope.launch {
            combine(dupWords.debounce(DUP_DEBOUNCE_MS), dupTags) { w, tags ->
                duplicateProbe(w.name, w.description.orEmpty(), w.properties.orEmpty(), tags, null)
            }.distinctUntilChanged().collectLatest { probe ->
                if (probe == null) return@collectLatest
                val result = items.findDuplicates(listOf(probe))
                val answer =
                    (result as? ApiResult.Ok)?.let { ok ->
                        DuplicateAnswerFor(
                            probe,
                            ok.value.results
                                .firstOrNull()
                                ?.matches
                                .orEmpty(),
                        )
                    }
                mutable.update { it.copy(duplicates = answer) }
            }
        }
        viewModelScope.launch {
            pickerQueries.debounce(PICK_DEBOUNCE_MS).collectLatest { q -> if (q != null) loadPickRows(q) }
        }
        // Every change to the words is written to the entry's saved state as it happens (#4).
        viewModelScope.launch {
            mutable.map { DraftFields.of(it) }.distinctUntilChanged().collect { fields ->
                saved[SAVED_FIELDS] = savedJson.encodeToString(DraftFields.serializer(), fields)
            }
        }
    }

    private fun restoreFields() {
        val text = saved.get<String>(SAVED_FIELDS) ?: return
        val fields = runCatching { savedJson.decodeFromString(DraftFields.serializer(), text) }.getOrNull() ?: return
        // Words to come back to open the FORM, not the camera: a camera-first form restored in `Capturing` hid
        // them behind the viewfinder until a new photograph was taken.
        mutable.update { st ->
            val restored = fields.applyTo(st)
            if (fields.hasWords) restored.copy(stage = DraftStage.Editing) else restored
        }
    }

    /**
     * The shot, normalised at once -- the rule `PhotoViewModel.captured` established, for the same EXIF reason:
     * a CameraX capture carries its rotation in EXIF and the common decoder ignores it, so a preview that was
     * not normalised showed a sideways picture of what was uploaded upright. Here it buys a second thing: the
     * provider is handed exactly the bytes the item will carry.
     */
    fun captured(bytes: ByteArray?) {
        if (bytes == null) return
        viewModelScope.launch {
            mutable.update { it.copy(busy = true, notice = null, noticeCode = null) }
            val jpeg = runCatching { compress(bytes, MAX_EDGE, QUALITY) }.getOrNull()
            if (jpeg == null) {
                captureFailed(IllegalArgumentException("the capture could not be decoded"))
                return@launch
            }
            mutable.update { it.copy(photo = jpeg, stage = DraftStage.Editing, busy = false, photoFromForm = false) }
            if (mutable.value.autoDraft && mutable.value.canDraftNow) draft(auto = true)
        }
    }

    /** The camera or the picker refused. Nothing was sent, so nothing is retried; the form opens empty. */
    @Suppress("UnusedParameter") // The seam hands the failure over; the screen never shows its text.
    fun captureFailed(failure: Throwable) {
        haptics.play(Feedback.ERROR)
        mutable.update {
            it.copy(
                busy = false,
                stage = DraftStage.Editing,
                notice = PhotoViewModel.MESSAGE_CAPTURE_FAILED,
                noticeCode = PhotoViewModel.ERROR_CODE_CAPTURE,
            )
        }
    }

    /**
     * The manual **Draft from photo**, and what the switch runs by itself. One request, one answer, no write.
     * A second press while one is in flight is inert rather than a second paid call.
     */
    fun draftNow() = draft(auto = false)

    /**
     * [auto] is the switch's own draft. Either one is asked about first (App Store 5.1.2(i), `AiConsent`), and
     * on **Not now** nothing was sent: no notice, no haptic, the form as it was.
     */
    private fun draft(auto: Boolean) {
        val photo = mutable.value.photo ?: return
        if (mutable.value.drafting || !mutable.value.canDraft) return
        mutable.update { it.copy(drafting = true, notice = null, noticeCode = null) }
        viewModelScope.launch {
            val result = ai.draft(photo, auto)
            if (result is ApiResult.Err && result.error == AiConsent.declined) {
                mutable.update { it.copy(drafting = false) }
                return@launch
            }
            when (result) {
                is ApiResult.Ok -> apply(result.value)
                is ApiResult.Err -> {
                    haptics.play(Feedback.ERROR)
                    mutable.update {
                        it.copy(
                            drafting = false,
                            notice = AiCopy.noticeFor(result.error),
                            noticeCode = result.error.code,
                        )
                    }
                }
            }
            // After EVERY attempt, not only a good one: a refusal is the clearest moment to learn the
            // allowance is spent, and a provider failure that consumed tokens still costs an action.
            refreshAllowance()
        }
    }

    /**
     * What a draft FILLS, and what it only OFFERS.
     *
     * Name, description and properties are filled: they are free text on one item, nobody else's inventory
     * sees them, and a wrong one is a tap to correct. `serial` joins the properties, because that is where
     * text about the thing lives.
     *
     * Tags are offered. A tag is unique across the whole inventory and shares its namespace with item numbers
     * (API section 9), so a guessed tag another live item holds answers 409 `tag_taken` and would refuse the
     * WHOLE create -- and a tag is how a scan finds this thing later, which is not a guess to make on
     * somebody's behalf. `barcode` is offered with them, because a code printed on the thing is exactly what
     * that namespace is for. Each suggestion goes through `CodePayload.normalise` first, so a string the app
     * could never store as a tag is dropped rather than offered and refused on save.
     *
     * Every field the draft filled carries the mark, not only the ones `from_image` names: `from_image` is the
     * subset the model read off the picture rather than inferred, and a person correcting a form needs to know
     * every word they did not type, however the model arrived at it.
     */
    private fun apply(draft: AiDraft) {
        val fromDraft =
            draft.properties
                .map { (key, value) -> DraftProperty(key, value, drafted = true) }
                .sortedBy { it.key }
        val serial = draft.serial?.trim()?.takeIf { it.isNotEmpty() }
        val properties =
            (fromDraft + listOfNotNull(serial?.let { DraftProperty(SERIAL, it, true) }))
                .distinctBy { it.key }
        val suggested =
            (draft.tags + listOfNotNull(draft.barcode?.trim()?.takeIf { it.isNotEmpty() }))
                .mapNotNull { (CodePayload.normalise(it) as? CodePayload.Result.Tag)?.value }
                .distinct()
        mutable.update { st ->
            st.copy(
                drafting = false,
                // What the person TYPED is kept, as the web's `applyDraft` keeps it: only an empty field or
                // one the model filled before is replaced. Since **Add details** (review r1) a name can be
                // typed before there is a photograph to draft from.
                name = if (replaceable(st.name, st.nameDrafted)) draft.name.ifBlank { st.name } else st.name,
                nameDrafted =
                    if (replaceable(st.name, st.nameDrafted)) draft.name.isNotBlank() else st.nameDrafted,
                description =
                    if (replaceable(st.description, st.descriptionDrafted)) {
                        draft.description.ifBlank { st.description }
                    } else {
                        st.description
                    },
                descriptionDrafted =
                    if (replaceable(st.description, st.descriptionDrafted)) {
                        draft.description.isNotBlank()
                    } else {
                        st.descriptionDrafted
                    },
                properties = properties,
                suggestedTags = suggested.filterNot { it in st.tags },
                notice = null,
                noticeCode = null,
            )
        }
        haptics.play(Feedback.ADDED)
        placeChanged()
    }

    // --- the form ---

    fun setName(text: String) {
        mutable.update { it.copy(name = text, nameDrafted = false) }
        placeChanged()
    }

    fun setDescription(text: String) {
        mutable.update { it.copy(description = text, descriptionDrafted = false) }
        placeChanged()
    }

    /**
     * The person rejected what the model wrote in this field: the VALUE goes AND the MARK goes, together.
     *
     * Both halves, in one statement, and that is the whole rule (`ui/web/src/ai/draftState.ts::cleared`, and
     * `NewPage`'s `clearDrafted`). Taking only the mark off would leave the model's words in a box the person
     * believes they emptied, and **Add** would save a name nobody wrote; taking only the value out would leave
     * a "drafted" chip standing over an empty field.
     *
     * Spelled out per field rather than routed through [setName] with an empty string: [setName] drops the
     * mark as a SIDE EFFECT of the value having changed, and a rule that important should not depend on one.
     * Here it is one `copy`, it is named after the gesture the chip's dismiss performs, and either half can be
     * removed on its own to see the test fail.
     */
    fun clearDraftedName() {
        mutable.update { it.copy(name = "", nameDrafted = false) }
        placeChanged()
    }

    fun clearDraftedDescription() {
        mutable.update { it.copy(description = "", descriptionDrafted = false) }
        placeChanged()
    }

    fun addProperty() = mutable.update { it.copy(properties = it.properties + DraftProperty("", "")) }

    fun setPropertyKey(
        index: Int,
        key: String,
    ) = editRow(index) { it.copy(key = key, drafted = false) }

    fun setPropertyValue(
        index: Int,
        value: String,
    ) = editRow(index) { it.copy(value = value, drafted = false) }

    fun removeProperty(index: Int) {
        mutable.update { st -> st.copy(properties = st.properties.filterIndexed { i, _ -> i != index }) }
        placeChanged()
    }

    fun acceptTag(tag: String) {
        mutable.update { it.copy(tags = it.tags + tag, suggestedTags = it.suggestedTags - tag) }
        dupChanged()
    }

    fun dismissTag(tag: String) = mutable.update { it.copy(suggestedTags = it.suggestedTags - tag) }

    fun removeTag(tag: String) {
        mutable.update { it.copy(tags = it.tags - tag) }
        dupChanged()
    }

    fun clearError() = mutable.update { it.copy(error = null) }

    /**
     * **Add a photo** on a form that has none (review r1): to the camera, KEEPING everything typed. [retake]
     * starts a new item; this adds a picture to the one on screen. The capture comes back through [captured],
     * which is also what starts an automatic draft -- the same AI draft from photo the camera-first path has.
     */
    fun takePhoto() {
        mutable.update { it.copy(stage = DraftStage.Capturing, notice = null, noticeCode = null, photoFromForm = true) }
    }

    /** Back from the camera [takePhoto] opened: the form again, as it was. */
    fun backToForm() {
        mutable.update { it.copy(stage = DraftStage.Editing, photoFromForm = false) }
    }

    /** A new photograph is a new item: everything the old one produced goes, the ambient facts stay. */
    fun retake() {
        mutable.update {
            DraftUiState(
                parentId = it.parentId,
                canDraft = it.canDraft,
                autoDraft = it.autoDraft,
                generic = it.generic,
                myAi = it.myAi,
                // A new photograph is a new item in the SAME place: a given or picked place stays pinned (MA4).
                placeName = it.placeName,
                placePath = it.placePath,
                placeReason = it.placeReason,
                placePinned = it.placePinned,
                placeFixed = it.placeFixed,
                // #378: what the person said is not the same stays not the same for this form.
                duplicates = it.duplicates,
                dismissed = it.dismissed,
            )
        }
        dupChanged()
    }

    /**
     * The confirmation. One `POST …/items` with everything on screen, the photograph included. Nothing was
     * written before this tap -- that is what "nothing is saved unsaid" means here -- and `busy` is raised
     * before the launch so two taps in one frame cannot make two items.
     */
    @OptIn(ExperimentalEncodingApi::class)
    fun save() {
        val st = mutable.value
        val photo = st.photo
        if (!st.canSave) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val body =
                CreateItem(
                    name = st.name.trim(),
                    description = st.description,
                    image = photo?.let { ImageWrite(base64 = Base64.Default.encode(it), mime = JPEG) },
                    // Absent, never an explicit null: an `auto` inventory then gives the item the next number
                    // from its counter, which is the owner's "every item added gets a number" (API section 9).
                    // A custom number is typed on the item screen afterwards, where that editor already is.
                    number = null,
                    parentId = st.parentId,
                    properties =
                        st.properties
                            .filter { it.key.isNotBlank() }
                            .associate { it.key.trim() to it.value }
                            .ifEmpty { null },
                    tags = st.tags.ifEmpty { null },
                )
            when (val result = items.create(body)) {
                is ApiResult.Ok -> {
                    haptics.play(Feedback.ADDED)
                    mutable.update { it.copy(busy = false) }
                    channel.tryEmit(DraftEvent.Created(result.value.id))
                    // A second request; the save never waits for or depends on it (spec *Printing*).
                    autoPrint?.launchAfterCreate(result.value.id)
                }

                is ApiResult.Err -> {
                    haptics.play(Feedback.ERROR)
                    mutable.update { it.copy(busy = false, error = result.error) }
                }
            }
        }
    }

    // --- the place (#374) ---

    fun openPlacePicker() {
        mutable.update { it.copy(placePicker = PlacePickerState()) }
        pickerQueries.value = ""
    }

    fun setPlaceQuery(q: String) {
        mutable.update { st -> st.copy(placePicker = st.placePicker?.copy(query = q, loading = true)) }
        pickerQueries.value = q
    }

    fun pickPlace(pick: PlacePick) = mutable.update { st -> st.copy(placePicker = st.placePicker?.copy(picked = pick)) }

    /** The person's choice: it pins the place, so no later answer replaces it (MA2). */
    fun confirmPlace() {
        val pick = mutable.value.placePicker?.picked ?: return
        mutable.update { it.withChosenPlace(pick) }
        pickerQueries.value = null
        placeWords.value = null
    }

    fun closePlacePicker() {
        mutable.update { it.copy(placePicker = null) }
        pickerQueries.value = null
    }

    private fun placeChanged() {
        val st = mutable.value
        placeWords.value = if (st.placePinned) null else placementBody(st.name, st.description, st.properties)
        // The same words feed the duplicate ask (#378), pinned place or not.
        dupChanged()
    }

    // --- already here? (#378) ---

    private fun dupChanged() {
        val st = mutable.value
        val props = st.properties.filter { it.key.isNotBlank() }.associate { it.key.trim() to it.value }
        dupWords.value = DuplicateProbe(name = st.name, description = st.description, properties = props)
        dupTags.value = st.tags
    }

    /** **Not the same**: this row is gone for the rest of this form. */
    fun dismissDuplicate(id: String) = mutable.update { it.copy(dismissed = it.dismissed + id) }

    /**
     * **Add n to it**: ONE relative PATCH on the existing item, and no create -- the draft's photograph is not
     * attached. Success closes the form and opens that item with **Undo**; a failure keeps the form.
     */
    fun addToDuplicate(match: DuplicateMatch) {
        val n = addCount(match, DRAFT_QUANTITY) ?: return
        if (mutable.value.dupAdding != null) return
        mutable.update { it.copy(dupAdding = match.id, dupAddFailed = null) }
        viewModelScope.launch {
            when (items.addToQuantity(match.id, n)) {
                is ApiResult.Ok -> {
                    haptics.play(Feedback.ADDED)
                    mutable.update { it.copy(dupAdding = null) }
                    channel.tryEmit(DraftEvent.Added(match.id, n))
                }

                is ApiResult.Err -> {
                    haptics.play(Feedback.ERROR)
                    mutable.update { it.copy(dupAdding = null, dupAddFailed = match.id) }
                }
            }
        }
    }

    /** Empty: the top level's first page, as Browse shows it. Otherwise the whole inventory's matches. */
    private suspend fun loadPickRows(q: String) {
        val result = if (q.isBlank()) items.children(null) else items.search(q.trim())
        mutable.update { st ->
            val picker = st.placePicker ?: return@update st
            when (result) {
                is ApiResult.Ok -> st.copy(placePicker = picker.copy(rows = result.value.items, loading = false))
                is ApiResult.Err -> st.copy(placePicker = picker.copy(loading = false))
            }
        }
    }

    /** A property's words are words about the thing too, so an edit asks again where it goes (#374). */
    private fun editRow(
        index: Int,
        change: (DraftProperty) -> DraftProperty,
    ) {
        mutable.update { st ->
            st.copy(properties = st.properties.mapIndexed { i, row -> if (i == index) change(row) else row })
        }
        placeChanged()
    }

    /**
     * The counter. A failed read leaves the last number alone rather than putting a wrong one on screen: it is
     * decoration beside an action that works without it, and a stale number is less wrong than a zero.
     */
    private suspend fun refreshAllowance() {
        when (val result = ai.allowance()) {
            is ApiResult.Ok -> mutable.update { it.copy(myAi = result.value) }
            is ApiResult.Err -> Unit
        }
    }

    companion object {
        /** The same JPEG the photo screen produces (spec 6.5), because the API takes the same `image` object. */
        const val MAX_EDGE = 2048
        const val QUALITY = 85
        const val SERIAL = "serial"

        /** The picker's search settles faster than the placement ask: it answers a person looking at a list. */
        const val PICK_DEBOUNCE_MS = 250L
        private const val JPEG = "image/jpeg"

        /** The one key the form writes into its entry's saved state. */
        const val SAVED_FIELDS = "draft.fields"
        private val savedJson = Json { ignoreUnknownKeys = true }
    }
}

/**
 * What of the form survives a process death (app sweep 2, #4): the WORDS -- name, description, properties and
 * accepted tags, with their drafted marks. One JSON string, because a `Bundle` takes a string on every
 * platform. The photograph and the draft's offers stay out, for the reason `DraftRoute` gives: a photograph is a
 * megabyte, and saved state is written to disk by the system (`FindPhotoNotKeptTest`).
 */
@Serializable
internal data class DraftFields(
    val name: String = "",
    val nameDrafted: Boolean = false,
    val description: String = "",
    val descriptionDrafted: Boolean = false,
    val keys: List<String> = emptyList(),
    val values: List<String> = emptyList(),
    val drafted: List<Boolean> = emptyList(),
    val tags: List<String> = emptyList(),
) {
    val hasWords: Boolean
        get() = name.isNotBlank() || description.isNotBlank() || keys.any { it.isNotBlank() } || tags.isNotEmpty()

    fun applyTo(st: DraftUiState): DraftUiState =
        st.copy(
            name = name,
            nameDrafted = nameDrafted,
            description = description,
            descriptionDrafted = descriptionDrafted,
            properties =
                keys.indices.map { i ->
                    DraftProperty(keys[i], values.getOrElse(i) { "" }, drafted.getOrElse(i) { false })
                },
            tags = tags,
        )

    companion object {
        fun of(st: DraftUiState) =
            DraftFields(
                name = st.name,
                nameDrafted = st.nameDrafted,
                description = st.description,
                descriptionDrafted = st.descriptionDrafted,
                keys = st.properties.map { it.key },
                values = st.properties.map { it.value },
                drafted = st.properties.map { it.drafted },
                tags = st.tags,
            )
    }
}

/** Home's **Goes in**, seeded into a top-level form: visible, changeable, pinned only if the person picked it. */
private fun DraftUiState.withCarried(carried: CarriedPlace?): DraftUiState =
    if (carried == null) {
        this
    } else {
        copy(
            parentId = carried.id,
            placeName = carried.id?.let { carried.name },
            placeReason = if (carried.pinned) null else carried.reason,
            placePinned = carried.pinned,
        )
    }

/** The web's `replaceable`: a draft may fill a field that is empty or that a draft filled, never a typed one. */
private fun replaceable(
    value: String,
    drafted: Boolean,
) = value.isBlank() || drafted
