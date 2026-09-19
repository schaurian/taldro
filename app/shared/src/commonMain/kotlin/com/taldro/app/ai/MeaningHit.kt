package com.taldro.app.ai

import com.taldro.app.api.generated.models.ItemDto
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.SearchHit
import com.taldro.app.api.generated.models.SearchMatch
import com.taldro.app.api.generated.models.SearchResults

/**
 * One hit the word search did not find. [path] is the server's own ancestry, root first, which is why a
 * meaning row can say where the thing is without waiting for the tag index to page (`LocateLine.Building`
 * never happens in this section).
 */
data class MeaningHit(
    val item: ItemDto,
    val path: List<PathEntry>,
)

/**
 * The hits worth drawing under the word matches: the ones the server labelled `meaning`, minus anything the
 * list above is already showing.
 *
 * Both filters are load-bearing. The server labels an item found BOTH ways `word`, because that is the
 * stronger statement to a person -- so a `word` hit here is one the grid above either has or will have on its
 * next page, and drawing it twice would be the same thing under two headings. [exclude] is the ids on screen
 * right now: without it the same item would carry `Tags.browseRow(id)` twice, and every Maestro `tapOn` on
 * that row would be ambiguous rather than merely ugly.
 */
fun meaningHitsOf(
    results: SearchResults,
    exclude: Set<String>,
): List<MeaningHit> =
    results.hits
        .filter { it.matched == SearchMatch.MEANING && it.id !in exclude }
        .map { MeaningHit(item = it.toItemDto(), path = it.path) }

/**
 * The generator flattened the contract's `#[serde(flatten)] item: ItemDto` into `SearchHit`'s own properties
 * (Task 1 Step 1's second finding), so the item a row draws has to be rebuilt here rather than read off a
 * nested field. It is the one place in the app that knows which of the two shapes the generator produced.
 */
private fun SearchHit.toItemDto(): ItemDto =
    ItemDto(
        childCount = childCount,
        createdAt = createdAt,
        description = description,
        id = id,
        inventoryId = inventoryId,
        name = name,
        properties = properties,
        quantity = quantity,
        tags = tags,
        updatedAt = updatedAt,
        deletedAt = deletedAt,
        image = image,
        number = number,
        parentId = parentId,
    )
