package com.taldro.app.android

import android.content.ContentProvider
import org.robolectric.Robolectric

/**
 * Compose Multiplatform resources (`painterResource(Res.drawable...)`, the mark on SignIn among them) read the
 * application's assets through a context that the library's own `AndroidContextProvider` records when the
 * platform creates it. A device creates every manifest provider before `Application.onCreate`; Robolectric does
 * not create this one, and the first resource read fails with "Android context is not initialized".
 *
 * So a test that composes a resource creates the provider itself, under the authority the merged manifest gives
 * it -- the provider checks that authority and refuses the library's unexpanded placeholder. The class is
 * `internal` to the library, hence the name lookup.
 */
fun installComposeResourcesContext() {
    @Suppress("UNCHECKED_CAST")
    val provider = Class.forName("org.jetbrains.compose.resources.AndroidContextProvider") as Class<ContentProvider>
    Robolectric.setupContentProvider(provider, "${BuildConfig.APPLICATION_ID}.resources.AndroidContextProvider")
}
