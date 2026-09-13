package com.taldro.app.auth

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.Role as WireRole

/**
 * The app-side role (spec 4.2, 6.6). `com.taldro.app.api.generated.models.Role` is the generated enum on
 * `InventorySummary.role`; this one is what the UI gates on, so a value the client does not know degrades to
 * VIEWER instead of throwing. Files that need both import the generated one aliased
 * (`import com.taldro.app.api.generated.models.Role as WireRole`).
 */
enum class Role(
    val wire: String,
) {
    VIEWER("viewer"),
    EDITOR("editor"),
    OWNER("owner"),
    ;

    val canEdit: Boolean get() = this != VIEWER
    val isOwner: Boolean get() = this == OWNER

    companion object {
        fun fromWire(wire: String): Role = entries.firstOrNull { it.wire == wire } ?: VIEWER
    }
}

fun InventorySummary.role(): Role = Role.fromWire(role.value)

/** No active inventory means no writes: every mutating control reads these two through `Session.active`. */
val InventorySummary?.canEdit: Boolean get() = this?.role()?.canEdit == true

val InventorySummary?.isOwner: Boolean get() = this?.role()?.isOwner == true

/** The app role as the generated request models want it. */
fun Role.toWire(): WireRole = WireRole.entries.first { it.value == wire }

/** The generated role as the app wants it; an unknown value is a viewer, like `Role.fromWire`. */
fun WireRole.toRole(): Role = Role.fromWire(value)
