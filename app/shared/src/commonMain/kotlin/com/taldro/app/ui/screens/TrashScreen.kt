package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.ScreenHeader

/**
 * Trash, promoted out of Browse's segmented control (redesign spec 3.6). Step 3 lands the route and its back
 * target; step 7 lifts the rows, restore, purge and "Empty the trash" out of `BrowseScreen` into here.
 */
@Composable
fun TrashScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .testTag(Tags.TRASH_ROOT),
    ) {
        ScreenHeader(title = "Trash", backTag = Tags.TRASH_BACK, onBack = onBack)
    }
}
