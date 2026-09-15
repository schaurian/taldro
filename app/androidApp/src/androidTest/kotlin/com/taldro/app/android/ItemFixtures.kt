package com.taldro.app.android

import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.Role
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/**
 * One `ItemDto` for the component tests of redesign step 6. Every field is explicit so that a required field
 * the generator adds later stops this compiling, which is the signal wanted — the same call `ItemDetail.toItem`
 * makes in `ItemRepository`.
 */
@OptIn(ExperimentalTime::class)
@Suppress("LongParameterList")
fun item(
    name: String,
    childCount: Long = 0,
    quantity: Int = 1,
    tags: List<String> = emptyList(),
    id: String = "00000000-0000-7000-8000-00000000000a",
    description: String = "",
    number: String? = null,
): ItemDto =
    ItemDto(
        childCount = childCount,
        createdAt = Instant.parse("2026-03-04T12:00:00Z"),
        description = description,
        id = id,
        inventoryId = "00000000-0000-7000-8000-0000000000ff",
        name = name,
        properties = emptyMap(),
        quantity = quantity,
        tags = tags,
        updatedAt = Instant.parse("2026-09-11T12:00:00Z"),
        deletedAt = null,
        image = null,
        number = number,
        parentId = null,
    )

/**
 * One `InventorySummary`, for the sheet variants that name an inventory — `Elsewhere`, `Several` — and for the
 * `Here` that carries the active one. Explicit for the same reason [item] is.
 */
@OptIn(ExperimentalTime::class)
fun inventory(
    name: String,
    id: String = "00000000-0000-7000-8000-0000000000ff",
): InventorySummary =
    InventorySummary(
        createdAt = Instant.parse("2026-03-04T12:00:00Z"),
        id = id,
        itemCount = 12,
        name = name,
        role = Role.OWNER,
        updatedAt = Instant.parse("2026-09-11T12:00:00Z"),
    )

/** How many nodes carry [tag] — zero included, which `onNodeWithTag` cannot express without throwing. */
fun ComposeContentTestRule.nodesWithTag(tag: String): Int = onAllNodesWithTag(tag).fetchSemanticsNodes().size

/** How many nodes render exactly [text]. Used to assert the ABSENCE of a glyph the design replaced with a word. */
fun ComposeContentTestRule.nodesWithText(text: String): Int = onAllNodesWithText(text).fetchSemanticsNodes().size
