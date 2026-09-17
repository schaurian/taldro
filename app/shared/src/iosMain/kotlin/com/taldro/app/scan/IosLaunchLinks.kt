package com.taldro.app.scan

import platform.Foundation.NSURL
import platform.Foundation.NSURLComponents
import platform.Foundation.NSURLQueryItem
import kotlin.time.Instant

/** What a `taldro-debug://scan` URL asks for (spec 9.2), the iOS twin of `DebugScanLinkActivity`. */
data class Injection(
    val tag: String,
    val source: ScanSource,
    val delayMs: Long,
)

/**
 * The two URLs that reach this app from outside (spec "Host app"):
 *
 * 1. `https://<a taldro UI origin>/t/<tag>` — a universal link. #144 puts this form on every generated
 *    label and on NFC stickers written with it, and the design's rule is that the apps "recognise the
 *    link form and treat it as a scan of `<tag>`". It is the iOS equivalent of Android's NFC dispatch
 *    Intent, and like it the tag goes to `AppGraph.launchScans` rather than to the pipeline directly.
 * 2. `taldro-debug://scan?tag=…&source=…&delay_ms=…` — debug builds only, identical in every character
 *    to the Android scheme, so the Maestro flows' `openLink` steps run unchanged on both platforms.
 *
 * The `/t/` prefix is stripped **here** and not left to [CodePayload], which normalises what this hands
 * on. `CodePayload` matches a taldro link by the shape of its tag — `tt-` and 16 base32 characters — so
 * that a foreign `/t/…` URL is never stolen from its own app. That rule is right for a payload a camera
 * read off an unknown sticker and wrong for this one: a universal link is delivered only for a domain
 * whose association document this app matched, so whatever follows `/t/` is a taldro tag whatever its
 * shape, and handing the whole URL on would turn `…/t/box-17` into a tag equal to that URL. What
 * [CodePayload] still does, in `ScanPipeline.accept`, is hold the remainder to `TagHygiene`'s rules.
 *
 * The host allow-list is not decoration either. Universal links are only ever delivered for a domain
 * whose association document this app matched, but `open(url:)` is a public entry point any app can
 * call with any URL, so the check is made here rather than trusted from the OS.
 */
object IosLaunchLinks {
    const val UNIVERSAL_PATH = "/t/"
    const val DEBUG_SCHEME = "taldro-debug"
    const val DEBUG_HOST = "scan"

    /** Every origin that serves taldro's web UI. A tag link from anywhere else is not a taldro tag. */
    private val HOSTS = setOf("ui.taldro.com", "staging.ui.taldro.com")

    fun scannedTag(
        url: String,
        at: Instant,
    ): ScannedTag? {
        val parsed = NSURL.URLWithString(url) ?: return null
        if (parsed.scheme?.lowercase() != "https") return null
        if (parsed.host?.lowercase() !in HOSTS) return null
        // `path` is percent-DECODED by Foundation, which is what makes a tag with a space survive.
        val path = parsed.path ?: return null
        if (!path.startsWith(UNIVERSAL_PATH)) return null
        val tag = path.removePrefix(UNIVERSAL_PATH).trim()
        if (tag.isEmpty()) return null
        // ScanSource.QR: the link form IS the printed code of #144, and the pipeline's dedupe and the
        // Tape's wording both read the source.
        return ScannedTag(tag, ScanSource.QR, at)
    }

    fun injection(url: String): Injection? {
        val components = NSURLComponents(string = url) ?: return null
        if (components.scheme?.lowercase() != DEBUG_SCHEME) return null
        if (components.host?.lowercase() != DEBUG_HOST) return null
        val query = components.queryItems.orEmpty().filterIsInstance<NSURLQueryItem>()
        val tag = query.value("tag").orEmpty()
        if (tag.isEmpty()) return null
        val source =
            when (query.value("source")?.lowercase()) {
                "qr" -> ScanSource.QR
                else -> ScanSource.NFC
            }
        val delayMs = query.value("delay_ms")?.toLongOrNull() ?: 0L
        return Injection(tag, source, delayMs.coerceAtLeast(0L))
    }

    /** The trimmed value of one query item, or null when the URL carries no such item. */
    private fun List<NSURLQueryItem>.value(name: String): String? {
        val item = firstOrNull { it.name == name } ?: return null
        return item.value?.trim()
    }
}
