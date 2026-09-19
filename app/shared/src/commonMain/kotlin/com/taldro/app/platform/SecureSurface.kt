package com.taldro.app.platform

import androidx.compose.runtime.Composable

/**
 * While this is composed, the window may not be captured: no screenshot, no screen recording, no Recents
 * thumbnail. Composed by exactly one caller -- the panel that shows a freshly created API token, which is the
 * only place in this app where a live bearer is ever on screen.
 *
 * It is scoped to the SURFACE and not to the screen, and it is cleared on dispose, because a window left
 * secure breaks every later capture in the process -- `BrandMarkTest`'s among them, which would come back
 * black with no explanation.
 *
 * Where the platform cannot do this, the actual is a documented no-op rather than an error: refusing to
 * compose the panel would be refusing to show a person the token they just asked for.
 */
@Composable
expect fun SecureSurface()
