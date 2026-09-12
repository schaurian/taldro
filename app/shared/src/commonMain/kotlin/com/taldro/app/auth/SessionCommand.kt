package com.taldro.app.auth

import com.taldro.app.scan.ScannedTag

/**
 * What the scan pipeline may ask the session to do (spec 5.9, 6.2). Sent by ScanPipeline effects, collected by
 * Session on the application scope; the pipeline never holds or calls Session. The handler is task 4's.
 */
sealed interface SessionCommand {
    /** Switch to [inventoryId]; when [resubmit] is set, feed it to `pipeline.submit` once the index is rebuilt. */
    data class SwitchInventory(
        val inventoryId: String,
        val resubmit: ScannedTag?,
    ) : SessionCommand
}
