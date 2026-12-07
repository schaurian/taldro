package com.taldro.app.scan

import com.taldro.app.platform.AppClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * A scan that arrived with the launch Intent rather than through an armed scanner (spec 7.1, "The OS launch
 * path"): on Android the system's `TECH_DISCOVERED` dispatch, which fires only while taldro is *not* the resumed
 * Activity with reader mode on — a cold launch from the home screen, or a resume over another app or over SignIn.
 *
 * The pipeline cannot take such a scan on arrival: at a cold launch nothing is booted, the session is not restored,
 * no inventory is active and no screen that takes scans is on top, and a scan submitted then is dropped on the
 * inert `INITIAL` context (5.9, first row) or resolved against no inventory. So the gate holds it and delivers it —
 * through the same `ScanPipeline.submit` every other source reaches — at the first moment [ready] is true, exactly
 * once. `AppGraph` defines [ready] as signed in, an inventory active, and a screen that takes scans on top. A later
 * offer before that moment replaces the held one: the user waved a second tag, and the first is stale. Nothing is
 * dropped silently, and nothing is delivered twice.
 *
 * `at` is re-stamped from [clock] as the tag leaves the gate: like `InjectedTagScanner`, the instant recorded is
 * the one the pipeline sees, which is what keeps the 1.5 s dedupe honest against a reader-mode read of the same
 * tag still lying on the phone when the Main graph arms the radio a moment later.
 */
class LaunchScanGate(
    ready: Flow<Boolean>,
    private val clock: AppClock,
    private val deliver: (ScannedTag) -> Unit,
    scope: CoroutineScope,
) {
    private val held = MutableStateFlow<ScannedTag?>(null)

    /** The tag waiting for [ready], or null. `TaldroApp` reads it to bring a screen that takes scans on top. */
    val pending: StateFlow<ScannedTag?> = held.asStateFlow()

    init {
        scope.launch {
            combine(ready, held) { canAct, tag -> tag.takeIf { canAct } }
                .filterNotNull()
                .collect { tag ->
                    // Only the holder that observed this exact tag clears it: an offer that landed in between
                    // keeps its newer tag, and the combine emits again for that one.
                    if (held.compareAndSet(tag, null)) deliver(tag.copy(at = clock.now()))
                }
        }
    }

    /** Holds [tag] until the pipeline can act, replacing any tag still waiting. */
    fun offer(tag: ScannedTag) {
        held.value = tag
    }
}

/**
 * The two `https` links that open this app from outside, parsed the same way on both platforms: Android's
 * `autoVerify` intent filter (`AndroidManifest.xml`) and iOS's associated domains hand over the same URLs.
 *
 * - `https://<a taldro UI origin>/t/<tag>` — #144's link form, printed on every label: a scan of `<tag>`.
 * - `https://<a taldro UI origin>/invite/<code>` — the web's invite link (`useInvites.ts`, `inviteLink`): the
 *   code pre-fills the invite field on Register (signed out) or Join (signed in), and nothing is sent until
 *   the person presses the button.
 *
 * The host allow-list is checked here and not trusted from the OS: a verified link is delivered only for these
 * hosts, but `Activity` intents and iOS's `open(url:)` are public entry points any app can call with any URL.
 * `/invites` (the signed-in list on the web) is not `/invite/`, and a URL with user info, a port, or a scheme
 * other than `https` is nobody's link.
 */
object LaunchLinks {
    const val TAG_PATH = "/t/"
    const val INVITE_PATH = "/invite/"

    /**
     * Every origin that serves taldro's web UI. A link from anywhere else is not a taldro link. The UI moved to
     * production.taldro.com / staging.taldro.com on 2026-12-07; the old hosts stay because every label printed
     * before then carries them, and the web answers them with a 301 to the new ones.
     */
    val HOSTS = setOf("production.taldro.com", "staging.taldro.com", "ui.taldro.com", "staging.ui.taldro.com")

    /** The tag of a `/t/<tag>` link, percent-decoded, or null. */
    fun tag(url: String): String? = segment(url, TAG_PATH)

    /**
     * A `/t/<tag>` link as the scan it stands for, stamped by [clock]. ScanSource.QR: the link form IS the printed
     * code of #144, and the pipeline's dedupe and the Tape's wording both read the source.
     */
    fun scannedTag(
        url: String,
        clock: AppClock,
    ): ScannedTag? = tag(url)?.let { ScannedTag(it, ScanSource.QR, clock.now()) }

    /** The code of an `/invite/<code>` link, percent-decoded, or null. */
    fun inviteCode(url: String): String? = segment(url, INVITE_PATH)

    private fun segment(
        url: String,
        prefix: String,
    ): String? {
        val trimmed = url.trim()
        val scheme = "https://"
        if (!trimmed.startsWith(scheme, ignoreCase = true)) return null
        val rest = trimmed.substring(scheme.length)
        val authorityEnd = rest.indexOfAny(charArrayOf('/', '?', '#')).let { if (it < 0) rest.length else it }
        val host = rest.substring(0, authorityEnd).lowercase()
        if (host !in HOSTS) return null
        val afterAuthority = rest.substring(authorityEnd)
        val pathEnd = afterAuthority.indexOfAny(charArrayOf('?', '#')).let { if (it < 0) afterAuthority.length else it }
        val path = afterAuthority.substring(0, pathEnd)
        if (!path.startsWith(prefix)) return null
        val value = percentDecode(path.removePrefix(prefix).trimEnd('/'))?.trim() ?: return null
        return value.ifEmpty { null }
    }

    /** RFC 3986 percent-decoding as UTF-8; null for a malformed escape, which no taldro link carries. */
    private fun percentDecode(raw: String): String? {
        if ('%' !in raw) return raw
        val bytes = ArrayList<Byte>(raw.length)
        var i = 0
        while (i < raw.length) {
            if (raw[i] == '%') {
                bytes.add(escapedByte(raw, i) ?: return null)
                i += 3
                continue
            }
            // A whole run up to the next escape, so a surrogate pair is never split in two.
            val end = raw.indexOf('%', i).let { if (it < 0) raw.length else it }
            raw.substring(i, end).encodeToByteArray().forEach { bytes.add(it) }
            i = end
        }
        return bytes.toByteArray().decodeToString()
    }

    /** The byte a `%XX` escape at [at] spells, or null when two hex digits do not follow. */
    private fun escapedByte(
        raw: String,
        at: Int,
    ): Byte? {
        if (at + 2 >= raw.length) return null
        val high = raw[at + 1].digitToIntOrNull(16) ?: return null
        val low = raw[at + 2].digitToIntOrNull(16) ?: return null
        return (high * 16 + low).toByte()
    }
}

/**
 * An invite code that arrived with a launch link, held until the screen that takes it — Register when signed out,
 * Join on Inventories when signed in — is up to read it. Unlike [LaunchScanGate] there is no `ready` to wait for:
 * the screen *takes* the code when it is composed (or at once, when it already is), so it is consumed exactly once
 * and a second link replaces a code nobody has read yet.
 */
class LaunchInviteGate {
    private val held = MutableStateFlow<String?>(null)

    /** The code waiting for a screen, or null. The signed-in graph reads it to bring Inventories on top. */
    val pending: StateFlow<String?> = held.asStateFlow()

    /** Holds [code], replacing any code still waiting. */
    fun offer(code: String) {
        held.value = code
    }

    /** The waiting code, removed so no other screen takes it too; null when there is none. */
    fun take(): String? {
        while (true) {
            val code = held.value ?: return null
            if (held.compareAndSet(code, null)) return code
        }
    }
}
