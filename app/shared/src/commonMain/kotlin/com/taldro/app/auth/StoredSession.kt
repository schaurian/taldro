package com.taldro.app.auth

/** The persisted session (spec 6.2). `activeInventoryId` is the remembered inventory, null when none is selected. */
data class StoredSession(
    val baseUrl: String,
    val token: String,
    val userId: String,
    val activeInventoryId: String?,
)
