package com.taldro.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.taldro.app.auth.AuthCopy
import com.taldro.app.auth.VerificationState
import com.taldro.app.ui.theme.extended

/**
 * "Verify your email — we sent a link to k@example.com", with **Resend**.
 *
 * It composes NOTHING when [VerificationState.show] is false -- not a collapsed row, not an empty `Surface`.
 * Home is a column of measured children and a zero-height placeholder is still a child; the banner has to be
 * absent rather than invisible.
 *
 * The tags are parameters because the same component is composed on two screens, and a tag names the screen
 * it is on (`<screen>.<element>`): one constant on both would give a Maestro `id:` two matches whenever
 * Settings is open over Home.
 */
@Composable
fun VerificationBanner(
    state: VerificationState,
    onResend: () -> Unit,
    bannerTag: String,
    resendTag: String,
    noticeTag: String,
    modifier: Modifier = Modifier,
) {
    if (!state.show) return
    Surface(
        // A warning (theme.md section 6): the amber container with its ink, as the web's verify banner.
        color = MaterialTheme.extended.trashedContainer,
        contentColor = MaterialTheme.extended.onTrashedContainer,
        shape = MaterialTheme.shapes.medium,
        modifier = modifier.fillMaxWidth().testTag(bannerTag),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = AuthCopy.verifyBanner(state.email),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                TaldroTextButton(
                    onClick = onResend,
                    // Off, not gone: this is the control the person just pressed, and removing it under a
                    // thumb is the flicker that makes people press twice -- which spends a mail slot.
                    enabled = !state.busy,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(resendTag),
                ) { Text(AuthCopy.RESEND) }
            }
            state.notice?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    modifier =
                        Modifier.testTag(noticeTag).semantics {
                            liveRegion =
                                LiveRegionMode.Polite
                        },
                )
            }
        }
    }
}
