package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.taldro.app.net.TaldroError
import com.taldro.app.ui.Tags
import com.taldro.app.ui.theme.body
import com.taldro.app.ui.theme.tagMono

/**
 * The `request_id` of the refusal above it (#168, parity rows T7 and E1), in the one place the app renders one.
 *
 * The API refuses with `{ error: { code, message, details, request_id } }` and the id is the only string on the
 * screen that ties the failure somebody is looking at to a line in the pod log: the code says what KIND of
 * failure it was, which the message usually says too, and the id says WHICH one. `tagMono` at the foot of the
 * surface is what the app's own spec asks for ("tags and request ids in `FontFamily.Monospace` at `bodySmall`",
 * section 3.3) and where `ErrorBanner.tsx` puts it on the web -- last, under the message and under **Retry**.
 *
 * Dimmed off [LocalContentColor] rather than given a colour of its own, so it sits at the same weight inside
 * the banner's `errorContainer`, inside a plan refusal's `trashedContainer` and on a screen's plain background.
 *
 * A null id composes NOTHING -- no empty node where one would be. Three arms of [TaldroError] are made by the
 * app itself and never came from a response (`Network`, `Refused`, `Overflow`), as are the local refusals
 * `BrowseViewModel` builds, and an empty monospace line under those would be a handle that leads nowhere.
 */
@Composable
fun ErrorRequestId(
    requestId: String?,
    bannerTag: String,
) {
    if (requestId == null) return
    Text(
        text = requestId,
        style = MaterialTheme.typography.tagMono,
        color = LocalContentColor.current.copy(alpha = REQUEST_ID_DIM),
        modifier = Modifier.testTag(Tags.requestIdOf(bannerTag)),
    )
}

/**
 * The error line a screen that is not a banner shows its refusal in -- Trash, Members, Settings and the Hub.
 * The message (the screen's own wording where it has one, the error's otherwise), the API `code` in a sibling
 * node so flows assert on codes and never on copy (6.7), and the request id.
 *
 * One composable and not four identical copies: the four were byte-for-byte the same Column, and the id had to
 * reach all of them. Anything a refusal grows later reaches them together now, the way it already reaches the
 * nine screens behind [ErrorBanner].
 */
@Composable
fun ErrorLine(
    error: TaldroError,
    tag: String,
    codeTag: String,
    modifier: Modifier = Modifier,
    message: String? = null,
) {
    Column(modifier) {
        Text(
            text = message ?: error.message,
            modifier = Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
            color = MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.body,
        )
        Text(error.code, Modifier.testTag(codeTag), style = MaterialTheme.typography.bodySmall)
        ErrorRequestId(error.requestId, tag)
    }
}

/** The id is a handle, not the answer: quieter than the code above it, still readable on either theme. */
private const val REQUEST_ID_DIM = 0.75f
