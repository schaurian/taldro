package com.taldro.app.android.debug

import com.taldro.app.platform.SystemClock
import com.taldro.app.scan.InjectedTagScanner
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Process-wide debug statics (spec 9.2, 9.3). Both are read before `AppGraph` exists, which is why they are here and
 * not on the graph: `engineOverride` is how `SmokeTest`, `TestTagAuditTest` and `DebugInjectorTest` point the debug
 * build at `FakeTaldroServer` with no network, and `injector` is the one instance the receiver, the deep link and the
 * composite all share.
 */
object DebugGraph {
    @Volatile
    var engineOverride: HttpClientEngine? = null

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val injector: InjectedTagScanner = InjectedTagScanner(scope, SystemClock)
}
