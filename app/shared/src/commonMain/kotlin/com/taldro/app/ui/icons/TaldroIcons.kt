package com.taldro.app.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/**
 * The app's icon set: sixteen hand-written `ImageVector`s on a 24 dp viewport, in commonMain, with no Gradle
 * dependency behind them — `material-icons-extended` is a megabyte for sixteen glyphs. Spec section 10 has
 * required a leading icon on rows and sheet variants since the start; this is what implements it.
 *
 * Every glyph is filled black here and tinted by `Icon()` from `LocalContentColor`, so a caller never picks a
 * colour — and an icon is redundancy beside a word, never the only signal (redesign spec, shared rules: "every
 * affordance carries a word"). Path data follows the Material Design icons (Apache 2.0).
 */
object TaldroIcons {
    /** A trailing "there is more this way": the enter target on a row, the crumb separator. */
    val Chevron: ImageVector = icon("chevron", "M10 6 8.59 7.41 13.17 12l-4.58 4.59L10 18l6-6z")

    val Back: ImageVector = icon("back", "M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z")

    val Close: ImageVector =
        icon(
            "close",
            "M19 6.41 17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z",
        )

    val Search: ImageVector =
        icon(
            "search",
            "M15.5 14h-.79l-.28-.27C15.41 12.59 16 11.11 16 9.5 16 5.91 13.09 3 9.5 3S3 5.91 3 9.5 5.91 16 9.5 16" +
                "c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5z" +
                "m-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z",
        )

    val Camera: ImageVector =
        icon(
            "camera",
            "M12 12m-3.2 0a3.2 3.2 0 1 0 6.4 0a3.2 3.2 0 1 0-6.4 0",
            "M9 2 7.17 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V6c0-1.1-.9-2-2-2h-3.17L15 2H9z" +
                "m3 15c-2.76 0-5-2.24-5-5s2.24-5 5-5 5 2.24 5 5-2.24 5-5 5z",
        )

    val Nfc: ImageVector =
        icon(
            "nfc",
            "M20 2H4c-1.1 0-2 .9-2 2v16c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4c0-1.1-.9-2-2-2zm0 18H4V4h16v16z" +
                "M18 6h-5c-1.1 0-2 .9-2 2v2.28c-.6.35-1 .98-1 1.72 0 1.1.9 2 2 2s2-.9 2-2" +
                "c0-.74-.4-1.38-1-1.72V8h3v8H8V8h2V6H6v12h12V6z",
        )

    /** A container — a thing with `child_count > 0`. */
    val Box: ImageVector =
        icon(
            "box",
            "M20 2H4c-1 0-2 .9-2 2v3.01c0 .72.43 1.34 1 1.69V20c0 1.1 1.1 2 2 2h14c.9 0 2-.9 2-2V8.7" +
                "c.57-.35 1-.97 1-1.69V4c0-1.1-1-2-2-2zm-5 12H9v-2h6v2zm5-7H4V4h16v3z",
        )

    /**
     * A thing that is not a container: Material's `category`. Drawn in the empty photo box of a photoless item,
     * beside [Box] for a photoless container (review r1, P1 #4); the web's `Photo` draws the same paths.
     */
    val Item: ImageVector =
        icon(
            "item",
            "M12 2l-5.5 9h11z",
            "M17.5 13c-2.49 0-4.5 2.01-4.5 4.5s2.01 4.5 4.5 4.5 4.5-2.01 4.5-4.5-2.01-4.5-4.5-4.5z",
            "M3 13.5h8v8H3z",
        )

    /** Where a thing is — the locate line's leading glyph and the sheet's "IN" block. */
    val Place: ImageVector =
        icon(
            "place",
            "M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5c-1.38 0-2.5-1.12-2.5-2.5" +
                "s1.12-2.5 2.5-2.5 2.5 1.12 2.5 2.5-1.12 2.5-2.5 2.5z",
        )

    val Tag: ImageVector =
        icon(
            "tag",
            "M17.63 5.84C17.27 5.33 16.67 5 16 5L5 5.01C3.9 5.01 3 5.9 3 7v10c0 1.1.9 1.99 2 1.99L16 19" +
                "c.67 0 1.27-.33 1.63-.84L22 12l-4.37-6.16z",
        )

    val Trash: ImageVector =
        icon("trash", "M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z")

    /** Material's `print`: the hub's Printers tile. */
    val Printer: ImageVector =
        icon(
            "printer",
            "M19 8H5c-1.66 0-3 1.34-3 3v6h4v4h12v-4h4v-6c0-1.66-1.34-3-3-3zm-3 11H8v-5h8v5z" +
                "m3-7c-.55 0-1-.45-1-1s.45-1 1-1 1 .45 1 1-.45 1-1 1zm-1-9H6v4h12V3z",
        )

    val Restore: ImageVector =
        icon(
            "restore",
            "M13 3c-4.97 0-9 4.03-9 9H1l3.89 3.89.07.14L9 12H6c0-3.87 3.13-7 7-7s7 3.13 7 7-3.13 7-7 7" +
                "c-1.93 0-3.68-.79-4.94-2.06l-1.42 1.42C8.27 19.99 10.51 21 13 21c4.97 0 9-4.03 9-9s-4.03-9-9-9z" +
                "m-1 5v5l4.28 2.54.72-1.21-3.5-2.08V8H12z",
        )

    val Check: ImageVector = icon("check", "M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z")

    /** The `Unknown` variant's glyph: a tag nothing is bound to. */
    val Question: ImageVector =
        icon(
            "question",
            "M11 18h2v-2h-2v2zm1-16C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 18" +
                "c-4.41 0-8-3.59-8-8s3.59-8 8-8 8 3.59 8 8-3.59 8-8 8z" +
                "m0-14c-2.21 0-4 1.79-4 4h2c0-1.1.9-2 2-2s2 .9 2 2" +
                "c0 2-3 1.75-3 5h2c0-2.25 3-2.5 3-5 0-2.21-1.79-4-4-4z",
        )

    val Pencil: ImageVector =
        icon(
            "pencil",
            "M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04c.39-.39.39-1.02 0-1.41l-2.34-2.34" +
                "c-.39-.39-1.02-.39-1.41 0l-1.83 1.83 3.75 3.75 1.84-1.83z",
        )

    /** The microphone for "ask taldro" (slice 2). The standard Material "mic" outline, in this app's own set. */
    val Microphone: ImageVector =
        icon(
            "microphone",
            "M12 14c1.66 0 3-1.34 3-3V5c0-1.66-1.34-3-3-3S9 3.34 9 5v6c0 1.66 1.34 3 3 3z",
            "M17 11c0 2.76-2.24 5-5 5s-5-2.24-5-5H5c0 3.53 2.61 6.43 6 6.92V21h2v-3.08c3.39-.49 6-3.39 6-6.92h-2z",
        )

    val Plus: ImageVector = icon("plus", "M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")

    val Person: ImageVector =
        icon(
            "person",
            "M12 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm0 2c-2.67 0-8 1.34-8 4v2h16v-2" +
                "c0-2.66-5.33-4-8-4z",
        )

    /** People: more than one person, so it is not the account's single [Person] (review r1, #18). */
    val People: ImageVector =
        icon(
            "people",
            "M16 11c1.66 0 2.99-1.34 2.99-3S17.66 5 16 5c-1.66 0-3 1.34-3 3s1.34 3 3 3zm-8 0c1.66 0 2.99-1.34 " +
                "2.99-3S9.66 5 8 5C6.34 5 5 6.34 5 8s1.34 3 3 3zm0 2c-2.33 0-7 1.17-7 3.5V19h14v-2.5c0-2.33-4.67-" +
                "3.5-7-3.5zm8 0c-.29 0-.62.02-.97.05 1.16.84 1.97 1.97 1.97 3.45V19h6v-2.5c0-2.33-4.67-3.5-7-3.5z",
        )

    /** Invite codes: letting somebody in, not the label-shaped [Tag] it borrowed (review r1, #18). */
    val PersonAdd: ImageVector =
        icon(
            "person_add",
            "M15 12c2.21 0 4-1.79 4-4s-1.79-4-4-4-4 1.79-4 4 1.79 4 4 4zm-9-2V7H4v3H1v2h3v3h2v-3h3v-2H6zm9 4c-2.67 " +
                "0-8 1.34-8 4v2h16v-2c0-2.66-5.33-4-8-4z",
        )

    /** The item screen's **More** (design review r2, P1-4): three dots, always beside the word. */
    val More: ImageVector =
        icon(
            "more",
            "M12 8c1.1 0 2-.9 2-2s-.9-2-2-2-2 .9-2 2 .9 2 2 2zm0 2c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2zm0 " +
                "6c-1.1 0-2 .9-2 2s.9 2 2 2 2-.9 2-2-.9-2-2-2z",
        )

    /** Every glyph, for the test that pins the set: twenty-two, uniquely named, none empty. */
    val all: List<ImageVector> =
        listOf(
            Chevron,
            Back,
            Close,
            Search,
            Camera,
            Nfc,
            Box,
            Item,
            Place,
            Tag,
            Trash,
            Printer,
            Restore,
            Check,
            Question,
            Pencil,
            Plus,
            Person,
            Microphone,
            People,
            PersonAdd,
            More,
        )
}

private const val VIEWPORT = 24f

private fun icon(
    name: String,
    vararg paths: String,
): ImageVector =
    ImageVector
        .Builder(
            name = "taldro.$name",
            defaultWidth = VIEWPORT.dp,
            defaultHeight = VIEWPORT.dp,
            viewportWidth = VIEWPORT,
            viewportHeight = VIEWPORT,
        ).apply {
            paths.forEach { d -> addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black)) }
        }.build()
