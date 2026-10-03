package com.taldro.app.ai

import com.taldro.app.api.generated.models.AskItem
import com.taldro.app.api.generated.models.ChangeView
import com.taldro.app.api.generated.models.OpKind
import com.taldro.app.api.generated.models.OpView
import com.taldro.app.api.generated.models.PathEntry
import com.taldro.app.api.generated.models.ProposalState
import com.taldro.app.api.generated.models.ProposalView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlin.time.Instant

/** The web's `test/fixtures.ts` proposal fixtures, in Kotlin: the same names, paths and defaults. */
object ProposalFixtures {
    const val PROPOSAL_ID = "90000000-0000-7000-8000-000000000000"
    const val CHANGE_ID = "91000000-0000-7000-8000-000000000000"
    const val ATTIC_ID = "a1000000-0000-7000-8000-000000000000"

    fun askItem(
        id: String,
        name: String,
        vararg path: String,
    ): AskItem = AskItem(id = id, name = name, path = path.mapIndexed { i, p -> PathEntry("p-$i-$p", p) })

    val drill = askItem("a0000000-0000-7000-8000-000000000000", "Cordless drill", "Garage", "Shelf A")
    val drill2 = askItem("a2000000-0000-7000-8000-000000000000", "Cordless drill", "Basement")
    val attic = askItem(ATTIC_ID, "Attic")
    val batteries = askItem("b0000000-0000-7000-8000-000000000000", "AA batteries", "Kitchen", "Drawer")
    val tent = askItem("c0000000-0000-7000-8000-000000000000", "Tent", "Attic")
    val box = askItem("d0000000-0000-7000-8000-000000000000", "Box 3", "Basement")
    val router = askItem("e0000000-0000-7000-8000-000000000000", "Old router", "Office")
    val bag = askItem("f0000000-0000-7000-8000-000000000000", "Sleeping bag", "Attic")
    val things =
        (0 until 14).map { i ->
            askItem("a${i.toString().padStart(7, '0')}-0000-7000-8000-000000000001", "Thing ${i + 1}", "Box 3")
        }

    /** A move of the drill to the attic: the web's `opView()` default. */
    @Suppress("LongParameterList") // One named parameter per field a case overrides, as the web's `opView(over)`.
    fun op(
        index: Int = 0,
        op: OpKind = OpKind.MOVE,
        items: List<AskItem> = listOf(drill),
        choices: List<AskItem> = emptyList(),
        to: AskItem? = attic,
        toTop: Boolean = false,
        toChoices: List<AskItem> = emptyList(),
        value: String = "",
        amount: Int? = null,
        nowQuantity: Int? = null,
        contents: List<AskItem> = emptyList(),
        contentsCount: Int = contents.size,
    ): OpView =
        OpView(
            choices = choices,
            contents = contents,
            contentsCount = contentsCount,
            index = index,
            items = items,
            op = op,
            toChoices = toChoices,
            toTop = toTop,
            `value` = value,
            amount = amount,
            nowQuantity = nowQuantity,
            to = to,
        )

    fun view(
        ops: List<OpView> = listOf(op()),
        state: ProposalState = ProposalState.PROPOSED,
        change: ChangeView? = null,
    ): ProposalView =
        ProposalView(
            expiresAt = Instant.parse("2099-01-01T00:30:00Z"),
            id = PROPOSAL_ID,
            ops = ops,
            state = state,
            change = change,
        )

    fun change(
        count: Int = 1,
        undoUntil: String = "2099-01-01T00:00:00Z",
        undoneAt: String? = null,
    ): ChangeView =
        ChangeView(
            changeId = CHANGE_ID,
            count = count,
            left = emptyList(),
            undoUntil = Instant.parse(undoUntil),
            undoneAt = undoneAt?.let { Instant.parse(it) },
        )

    /** The wire form, for the fake server. */
    fun json(view: ProposalView): JsonElement = Json.encodeToJsonElement(ProposalView.serializer(), view)
}
