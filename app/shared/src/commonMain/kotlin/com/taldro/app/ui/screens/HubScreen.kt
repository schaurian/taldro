package com.taldro.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.theme.body

/**
 * The inventory hub (redesign spec 3.5): a list of destinations, no ThumbBar. Step 3 lands the route, the back
 * target and the one tile that gives Trash its front door; step 7 ports the rest of the web's Overview here.
 */
@Composable
fun HubScreen(
    inventoryName: String,
    onBack: () -> Unit,
    onTrash: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(Tags.HUB_ROOT),
    ) {
        ScreenHeader(title = inventoryName, backTag = Tags.HUB_BACK, onBack = onBack)
        HubTile(
            title = "Trash",
            sentence = "Things you removed. Restore them or clear them out.",
            icon = TaldroIcons.Trash,
            onClick = onTrash,
            modifier = Modifier.testTag(Tags.HUB_TRASH),
        )
        // Step 4's one addition to this screen, and it is not decoration: Home retires `scan.settings`
        // (redesign 7), and the redesign's answer to "where did Settings go" is "one tap further away, through
        // the Hub". Without this tile that PR would ship an app whose Settings — sign out, theme, devices,
        // danger zone — is reachable from nowhere at all. Step 7 rebuilds the rest of this screen around it.
        HubTile(
            title = "Settings",
            sentence = "Your account, this inventory, devices and appearance.",
            icon = TaldroIcons.Person,
            onClick = onSettings,
            modifier = Modifier.testTag(Tags.HUB_SETTINGS),
        )
    }
}

/** A 72 dp tile row: a leading icon, the title, and one dimmed sentence saying what is behind it (3.5). */
@Composable
private fun HubTile(
    title: String,
    sentence: String,
    icon: ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .height(TILE_DP.dp)
                .clickable(onClick = onClick)
                .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(
                sentence,
                style = MaterialTheme.typography.body,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private const val TILE_DP = 72
