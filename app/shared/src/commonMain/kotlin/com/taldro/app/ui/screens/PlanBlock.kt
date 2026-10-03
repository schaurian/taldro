package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.taldro.app.api.generated.models.PlanDto
import com.taldro.app.plan.PlanCopy
import com.taldro.app.platform.storePolicy
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import kotlin.time.Clock
import kotlin.time.Instant

/**
 * Settings › **Plan** (#186): the web's account-page card, word for word -- the About line, its second line when
 * there is one, and the way to the plan screen. The group the mail names ("Settings → Plan → Enter plan key");
 * composed by `SettingsScreen` only once `GET /me/plan` has answered (plans plan, decided question 3).
 */
@Composable
fun SettingsPlanBlock(
    plan: PlanDto,
    onOpen: () -> Unit,
    now: Instant = Clock.System.now(),
    keyEntry: Boolean = storePolicy().planKeyEntry,
) {
    val view = PlanCopy.planView(plan, now)
    Text(view.about, Modifier.testTag(Tags.SETTINGS_PLAN_ABOUT), style = MaterialTheme.typography.titleMedium)
    view.aboutNote?.let {
        Text(
            it,
            Modifier.testTag(Tags.SETTINGS_PLAN_ABOUT_NOTE),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    TextButton(
        onClick = onOpen,
        shape = MaterialTheme.shapes.medium,
        modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.SETTINGS_PLAN_OPEN),
    ) { Text(if (keyEntry) PlanCopy.PLAN_CARD_LINK else PlanCopy.PLAN_CARD_LINK_NO_KEY) }
}
