package com.taldro.app.vm

import com.taldro.app.api.generated.models.DuplicateMatch
import com.taldro.app.api.generated.models.DuplicateSignal
import com.taldro.app.api.generated.models.PathEntry
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** One `DuplicateMatch`, every field explicit, for the #378 tests. */
@OptIn(ExperimentalTime::class)
fun dupMatch(
    signal: DuplicateSignal,
    id: String = "i1",
    name: String = "Bohrmaschine",
    addOffer: Boolean = true,
    path: List<PathEntry> = listOf(PathEntry("p1", "Garage"), PathEntry("p2", "Regal A")),
): DuplicateMatch =
    DuplicateMatch(
        childCount = 0,
        createdAt = Instant.parse("2026-10-01T12:00:00Z"),
        description = "",
        id = id,
        inventoryId = "inv",
        name = name,
        properties = emptyMap(),
        quantity = 1,
        tags = emptyList(),
        updatedAt = Instant.parse("2026-10-01T12:00:00Z"),
        addOffer = addOffer,
        path = path,
        signal = signal,
    )
