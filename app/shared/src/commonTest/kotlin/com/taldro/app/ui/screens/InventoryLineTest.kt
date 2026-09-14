package com.taldro.app.ui.screens

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.auth.Role
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import com.taldro.app.api.generated.models.Role as WireRole

/**
 * The second line of an Inventories row (redesign spec 3.7). Both halves of it were wrong on the screen and
 * right in every test, because nothing asserted the string until now — it took a screenshot to see them.
 */
@OptIn(ExperimentalTime::class)
class InventoryLineTest {
    private val t = Instant.parse("2026-09-14T10:00:00Z")

    private fun summary(
        role: WireRole,
        items: Long,
    ) = InventorySummary(
        createdAt = t,
        id = "inv-1",
        itemCount = items,
        name = "Home",
        role = role,
        updatedAt = t,
    )

    /**
     * MUTATION that fails this test: put `inventory.role().wire` back in `inventoryLine`. Every case reads
     * "owner"/"editor"/"viewer" — the raw wire enum — and the user meets two vocabularies for the same fact one
     * push apart: "Can edit" on the hub and on Members, "editor" here.
     */
    @Test
    fun a_row_says_the_role_in_the_same_three_words_the_hub_and_members_use() {
        assertEquals("Owner · 7 items", inventoryLine(summary(WireRole.OWNER, 7)))
        assertEquals("Can edit · 7 items", inventoryLine(summary(WireRole.EDITOR, 7)))
        assertEquals("Can view · 7 items", inventoryLine(summary(WireRole.VIEWER, 7)))
        // The same function Members calls, so the screens cannot drift apart again.
        assertEquals("Can edit", roleWord(Role.EDITOR))
    }

    /**
     * MUTATION that fails this test: drop the `itemCount == 1L` branch and interpolate "${itemCount} items".
     * An inventory holding one thing reads "1 items" — which is what the screenshot of this screen showed.
     */
    @Test
    fun one_item_is_an_item() {
        assertEquals("Owner · 1 item", inventoryLine(summary(WireRole.OWNER, 1)))
        assertEquals("Owner · 0 items", inventoryLine(summary(WireRole.OWNER, 0)))
        assertEquals("Owner · 2 items", inventoryLine(summary(WireRole.OWNER, 2)))
    }
}
