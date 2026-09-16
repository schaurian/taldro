package com.taldro.app.scan

/**
 * Every payload the app can read — a camera decode, an NFC UID, an NDEF URL, a pasted string — becomes a tag
 * here or is refused here (spec "Scanning"). One function, so a printed label behaves the same whichever
 * reader saw it.
 *
 * The order is: trim; a taldro link `http(s)://<host>/t/<tag>` becomes `<tag>`; anything else — another URL or
 * a bare string such as a product barcode — stands as it is and is then held to [TagHygiene]'s rules.
 *
 * Rule 2 matches a taldro link by the SHAPE OF ITS TAG and not by its origin, which is the one deviation from
 * the spec's wording: a client has no configured public UI origin (`TALDRO_PUBLIC_UI_URL` is the API's), and a
 * self-hosted instance is reachable through several. `tt-` plus 16 base32 characters is specific enough that no
 * foreign URL collides with it, and a `/t/<anything else>` link is left whole by rule 3 rather than stolen.
 */
object CodePayload {
    /** The one sentence this file adds; the other three are [TagHygiene]'s and name the rule that bit. */
    const val UNUSABLE = "This code can't be used as a tag"

    /** What `api/src/items/generate.rs` mints: `tt-` and 16 lowercase base32 characters. */
    val GENERATED = Regex("^tt-[a-z2-7]{16}$")

    private val LINK = Regex("^https?://[^/]+/t/([^/?#]*)/?$", RegexOption.IGNORE_CASE)

    sealed interface Result {
        data class Tag(
            val value: String,
        ) : Result

        data class Refused(
            val message: String,
        ) : Result
    }

    /** Whether [raw] is one of our own printed labels, i.e. a `/t/` link whose tag part is a minted tag. */
    fun isTaldroLink(raw: String): Boolean = tagPart(raw)?.matches(GENERATED) == true

    fun normalise(raw: String): Result {
        val trimmed = raw.trim()
        val link = tagPart(trimmed)
        if (link != null && link.matches(GENERATED)) return Result.Tag(link)
        // A link of ours whose tag part is empty is the one payload with no better sentence: it IS a taldro
        // label, so "that code was empty" would describe the wrong thing — the code is a perfectly good URL,
        // it just carries no tag.
        if (link != null && link.isEmpty()) return Result.Refused(UNUSABLE)
        return when (val checked = TagHygiene.check(trimmed)) {
            is TagHygiene.Result.Rejected -> Result.Refused(checked.message)
            is TagHygiene.Result.Accepted -> Result.Tag(checked.value)
        }
    }

    /** The `<tag>` of an `http(s)://<host>/t/<tag>` payload, or null when it is not that shape at all. */
    private fun tagPart(raw: String): String? = LINK.find(raw.trim())?.groupValues?.get(1)
}
