package com.taldro.app.fake

import com.taldro.app.api.generated.models.InventorySummary
import com.taldro.app.api.generated.models.ItemDto

/** The e2e shelf of spec 9.5, in memory. `trashed` is the item after its `DELETE`. */
data class Seeded(
    val inventory: InventorySummary,
    val boxA: ItemDto,
    val boxB: ItemDto,
    val itemInB: ItemDto,
    val itemA: ItemDto,
    val itemC: ItemDto,
    val itemD: ItemDto,
    val trashed: ItemDto,
)

fun FakeTaldroServer.seedInventory(
    owner: FakeTaldroServer.FakeUser,
    name: String = "Home",
): Seeded {
    val inventory = addInventory(name, owner)
    val inv = inventory.id
    val boxA = addItem(inv, "e2e box A", tags = listOf("e2e-box-a"))
    val boxB = addItem(inv, "e2e box B", parentId = boxA.id, tags = listOf("e2e-box-b"))
    val itemInB = addItem(inv, "e2e in B", parentId = boxB.id, tags = listOf("e2e-item-in-b"))
    val itemA = addItem(inv, "e2e item A", tags = listOf("e2e-item-a"))
    val itemC = addItem(inv, "e2e item C", parentId = boxA.id, tags = listOf("e2e-item-c"))
    val itemD = addItem(inv, "e2e item D", tags = listOf("e2e-item-d"))
    val trashedLive = addItem(inv, "e2e trashed", tags = listOf("e2e-item-trashed"))
    trashItem(inv, trashedLive.id)
    return Seeded(
        inventory = inventory,
        boxA = item(inv, boxA.id)!!,
        boxB = item(inv, boxB.id)!!,
        itemInB = itemInB,
        itemA = itemA,
        itemC = itemC,
        itemD = itemD,
        trashed = item(inv, trashedLive.id)!!,
    )
}
