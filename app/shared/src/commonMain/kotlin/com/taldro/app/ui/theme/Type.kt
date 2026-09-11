package com.taldro.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily

/** The Material 3 type scale. */
val TaldroTypography: Typography = Typography()

/** Item names (spec 3.3). */
val Typography.itemName: TextStyle get() = headlineSmall

/** Body copy (spec 3.3). */
val Typography.body: TextStyle get() = bodyLarge

/** The scan status line (spec 3.3). */
val Typography.scanStatus: TextStyle get() = displaySmall

/** Tags and request ids (spec section 10). */
val Typography.tagMono: TextStyle get() = bodySmall.copy(fontFamily = FontFamily.Monospace)
