package com.taldro.app.scan

import com.taldro.app.auth.ScannerPart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/**
 * A source of scanned tags (spec 7.1). `tags` is a hot SharedFlow(replay = 0, extraBufferCapacity = 8,
 * onBufferOverflow = DROP_OLDEST) in every implementation: a scanner that nobody collects drops tags rather than
 * suspending the radio callback.
 *
 * The supertype is how `SessionParts.scanner` (task 3) stays typed as `ScannerPart?` while `AppGraph` hands it
 * the real scanner — the same shape task 7 uses for `ScanPipeline : PipelinePart`. `Session.signOut` therefore
 * disarms the hardware without `auth` knowing what a `TagScanner` is.
 */
interface TagScanner : ScannerPart {
    val tags: Flow<ScannedTag>
    val state: StateFlow<ScannerState>

    /**
     * Whether the hardware reads in the background, so arming it is invisible and may be done for the user
     * (spec 7.1). Android's reader mode is ambient; CoreNFC is not — every `arm()` there puts a system sheet
     * on screen (7.5), so `ArmScannerWhileResumed` must not call it and only a gesture may. Default true: the
     * ambient reader is the shape every implementation but `CoreNfcTagScanner` has.
     */
    val ambient: Boolean get() = true

    /** Idempotent (7.1): arming an armed scanner is a no-op, and arming one that is Unavailable or Disabled cannot. */
    suspend fun arm()

    override suspend fun disarm()
}
