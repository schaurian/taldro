package com.taldro.app.ui.nav

import kotlinx.serialization.Serializable

@Serializable
object SignInRoute

/** The start of Main; never popped (spec section 4). */
@Serializable
object ScanRoute

@Serializable
data class ItemRoute(
    val id: String,
)

@Serializable
data class PhotoRoute(
    val itemId: String,
    val capture: Boolean,
)

@Serializable
data class BrowseRoute(
    val parentId: String? = null,
    /** MoveTarget mode: the item being moved. */
    val pickMoveOf: String? = null,
    /** AttachTarget mode: the tag being linked. */
    val pickAttachTag: String? = null,
)

@Serializable
object InventoriesRoute

@Serializable
object SettingsRoute

@Serializable
object MembersRoute
