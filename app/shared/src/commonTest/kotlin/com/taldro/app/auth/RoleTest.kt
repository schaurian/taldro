package com.taldro.app.auth

import com.taldro.app.fake.inventory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoleTest {
    @Test
    fun wire_values_round_trip_and_an_unknown_role_is_a_viewer() {
        assertEquals(Role.OWNER, Role.fromWire("owner"))
        assertEquals(Role.EDITOR, Role.fromWire("editor"))
        assertEquals(Role.VIEWER, Role.fromWire("viewer"))
        assertEquals(Role.VIEWER, Role.fromWire("superuser"), "anything the app does not know hides every control")
        assertEquals("editor", Role.EDITOR.wire)
    }

    @Test
    fun edit_and_owner_gates() {
        assertTrue(Role.OWNER.canEdit)
        assertTrue(Role.EDITOR.canEdit)
        assertFalse(Role.VIEWER.canEdit)
        assertTrue(Role.OWNER.isOwner)
        assertFalse(Role.EDITOR.isOwner)
    }

    @Test
    fun a_summary_reports_its_role_and_a_missing_summary_can_do_nothing() {
        val editor = inventory("inv-1", "Home", role = "editor")
        assertEquals(Role.EDITOR, editor.role())
        assertTrue(editor.canEdit)
        assertFalse(editor.isOwner)
        val none: com.taldro.app.api.generated.models.InventorySummary? = null
        assertFalse(none.canEdit)
        assertFalse(none.isOwner)
    }
}
