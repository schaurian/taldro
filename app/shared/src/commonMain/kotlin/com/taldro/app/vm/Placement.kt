package com.taldro.app.vm

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.Placement
import com.taldro.app.api.generated.models.PlacementRequest
import com.taldro.app.api.generated.models.PlacementRule

/**
 * The words of "where does this belong?" (#374), mapped one to one onto the web's
 * `ui/web/src/routes/items/placeCopy.ts`, which is THE table. Nothing here says "AI": a placement spends
 * nothing.
 */
object PlaceCopy {
    const val LABEL = "Goes in"
    const val TOP = "Top level"
    const val CHANGE = "Change"
    const val NEWEST = "The newest box in this inventory"
    const val PICK_TITLE = "Where does it go?"
    const val PICK_SEARCH = "Search for the destination"
    const val PICK_CONFIRM = "Put it here"
    const val PICK_CANCEL = "Cancel"

    fun likes(
        likes: Int,
        of: Int,
    ): String =
        when (likes) {
            1 -> "The thing most like this is in it"
            of -> "All $of things most like this are in it"
            else -> "$likes of the $of things most like this are in it"
        }

    fun topLikes(
        likes: Int,
        of: Int,
    ): String =
        when (likes) {
            1 -> "The thing most like this is not in a box"
            of -> "All $of things most like this are not in a box"
            else -> "$likes of the $of things most like this are not in a box"
        }

    fun path(path: List<PathEntry>): String = path.joinToString(" › ") { it.name }

    /** The web's `ItemPicker` renders `${confirmLabel} — ${name}`; this is the same sentence. */
    fun pickConfirm(name: String?): String = if (name == null) PICK_CONFIRM else "$PICK_CONFIRM — $name"

    fun reason(s: Placement): String =
        when (s.rule) {
            PlacementRule.LIKES -> likes(s.likes, s.of)
            PlacementRule.TOP -> topLikes(s.likes, s.of)
            PlacementRule.NEWEST -> NEWEST
        }
}

/** One settled pause in typing, the web's `PLACEMENT_DEBOUNCE_MS`. */
const val PLACE_DEBOUNCE_MS = 500L

/** Fewer characters than this ask nothing, the web's `MIN_CHARS`. */
const val PLACE_MIN_CHARS = 3

/** A row the person tapped in the picker. `id` null is the top level. */
data class PlacePick(
    val id: String?,
    val name: String,
)

data class PlacePickerState(
    val query: String = "",
    val rows: List<ItemDto> = emptyList(),
    val picked: PlacePick? = null,
    val loading: Boolean = true,
)

/** The words the server is asked about, or null when there are too few to be a kind of thing. */
fun placementBody(
    name: String,
    description: String,
    properties: List<DraftProperty>,
): PlacementRequest? {
    val n = name.trim()
    val d = description.trim()
    if ("$n $d".trim().length < PLACE_MIN_CHARS) return null
    val filled = properties.filter { it.key.isNotBlank() && it.value.isNotBlank() }
    val props = filled.associate { it.key.trim() to it.value }
    return PlacementRequest(name = n, description = d, properties = props)
}

/** An answer, applied -- unless the place is pinned, which is the whole rule (MA1, MA2). */
fun DraftUiState.withSuggestion(s: Placement): DraftUiState =
    if (placePinned) {
        this
    } else {
        copy(
            parentId = s.place?.id,
            placeName = s.place?.name,
            placePath = s.place?.path.orEmpty(),
            placeReason = PlaceCopy.reason(s),
        )
    }

/** A failed ask (parity #8): Top level with no reason line, unless the person pinned a place. */
fun DraftUiState.withoutSuggestion(): DraftUiState =
    if (placePinned) this else copy(parentId = null, placeName = null, placePath = emptyList(), placeReason = null)

/** The person's choice from the picker: it pins the place, and the picker closes. */
fun DraftUiState.withChosenPlace(pick: PlacePick): DraftUiState =
    copy(
        parentId = pick.id,
        placeName = pick.id?.let { pick.name },
        placePath = emptyList(),
        placeReason = null,
        placePinned = true,
        placePicker = null,
    )
