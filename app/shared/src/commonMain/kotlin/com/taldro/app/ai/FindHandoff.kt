package com.taldro.app.ai

import com.taldro.app.api.generated.models.AiDraft

/**
 * What **Create it from this photo** carries from the find surface to the draft screen: the draft that came
 * back WITH the answer, and the photograph it was made from. `ui/web/src/ai/photoHandoff.ts`, on this client.
 *
 * **In memory, for one navigation, and nowhere else.** A typed Navigation route's arguments are written into
 * the back stack's saved state, which Android may put on disk when the process is killed in the background --
 * so a photograph carried as a route argument would be written somewhere this app has promised it is not
 * (`FindPhotoNotKeptTest`, and the web's MF13). The draft is prose and small enough to travel that way, but it
 * travels with the photograph rather than apart from it: one hand-off is one thing to reason about, and a
 * screen that had the words without the picture would be a create form that silently dropped the photograph.
 *
 * `DraftRoute.fromFind` is what the route carries instead -- a boolean, which says only "read the slot".
 *
 * ONE slot, not a map: there is one draft screen and one navigation between setting this and reading it. It is
 * stamped with the inventory the photograph was taken in, so a hand-off that never landed cannot seed a draft
 * screen somewhere else, and [take] CLEARS it, so the second visit to the draft screen is a fresh camera and
 * not a repeat of somebody's last find. A process death loses it, which is the truth: there is no photograph
 * any more, and the screen opens on the camera as it does from every other entry point.
 */
class FindHandoff {
    data class Handed(
        val draft: AiDraft,
        /** The compressed JPEG, the same bytes the find was made from and the same the create will send. */
        val photo: ByteArray,
    ) {
        /** `ByteArray` has identity equality, so a `data class` holding one needs both of these written out. */
        override fun equals(other: Any?): Boolean = this === other

        override fun hashCode(): Int = draft.hashCode()
    }

    private var held: Pair<String, Handed>? = null

    /** Called by the find surface, immediately before it navigates to the draft screen. */
    fun hand(
        inventoryId: String,
        draft: AiDraft,
        photo: ByteArray,
    ) {
        held = inventoryId to Handed(draft, photo)
    }

    /** Called once by the draft screen's view model as it builds its first state. Reading CLEARS the slot. */
    fun take(inventoryId: String?): Handed? {
        val (inv, handed) = held ?: return null
        if (inv != inventoryId) return null
        held = null
        return handed
    }

    /** Nothing is left holding a photograph: the find surface's own cleanup, and the test seam. */
    fun drop() {
        held = null
    }
}
