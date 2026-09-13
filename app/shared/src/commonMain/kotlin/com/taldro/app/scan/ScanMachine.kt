package com.taldro.app.scan

import com.taldro.app.auth.SessionCommand
import com.taldro.app.index.IndexEntry
import com.taldro.app.platform.AppClock
import com.taldro.app.platform.Feedback
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.SessionId

/**
 * The transition table of spec 5.9 as a pure reducer. Performs nothing; every pair the table does not name
 * returns the state unchanged. The `when` blocks are long on purpose — one table, one place.
 */
class ScanMachine(
    private val clock: AppClock,
) {
    @Suppress("CyclomaticComplexMethod")
    fun reduce(
        state: ScanState,
        input: ScanInput,
    ): Transition {
        // A scan on an inert screen is dropped wherever the machine is (5.9, first row).
        if (input is ScanInput.Scanned && input.context.host == ScanHost.Inert) {
            return Transition(state, listOf(ScanEffect.Haptic(Feedback.NEUTRAL)))
        }
        if (input is ScanInput.StowIntoItem) return stowIntoItem(input.box)
        return when (state) {
            ScanState.Idle -> idle(state, input)
            is ScanState.Resolving -> resolving(state, input)
            is ScanState.Provisional -> provisional(state, input)
            is ScanState.Resolved -> resolved(state, input)
            is ScanState.Failed -> failed(state, input)
            is ScanState.Stowing -> stowing(state, input)
            is ScanState.Linking -> linking(state, input)
            is ScanState.Queued -> queued(state, input)
        }
    }

    private fun idle(
        state: ScanState,
        input: ScanInput,
    ): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            is ScanInput.AddTagByScan -> {
                val linking = ScanState.Linking(input.itemId, null)
                Transition(linking, listOf(ScanEffect.BeginTapeSession(linking), ScanEffect.Arm))
            }
            else -> Transition(state)
        }

    /** The four `Scanned` rows of the sheet states: dirty, the item on top, an index hit, a miss. */
    private fun scan(input: ScanInput.Scanned): Transition {
        if (input.context.dirty) return Transition(ScanState.Queued(input.tag, ScanState.Idle))
        val guess = input.guess
        val onItem = input.context.host == ScanHost.Item
        return when {
            guess != null && onItem && guess.itemId == input.context.itemOnTop ->
                Transition(
                    ScanState.Provisional(input.seq, input.tag, guess, silent = true),
                    listOf(
                        ScanEffect.CancelAutoDismiss,
                        ScanEffect.Haptic(Feedback.RESOLVED),
                        ScanEffect.Flash(guess.itemId),
                        ScanEffect.Resolve(input.seq, input.tag),
                    ),
                )
            guess != null ->
                Transition(
                    ScanState.Provisional(input.seq, input.tag, guess, silent = false),
                    listOf(ScanEffect.CancelAutoDismiss, ScanEffect.Resolve(input.seq, input.tag)),
                )
            else ->
                Transition(
                    ScanState.Resolving(input.seq, input.tag),
                    buildList {
                        add(ScanEffect.CancelAutoDismiss)
                        add(ScanEffect.Resolve(input.seq, input.tag))
                        // Over `Item` the header shows the hairline instead and nothing opens (5.9).
                        if (!onItem) add(ScanEffect.StartSkeletonTimer(input.seq))
                    },
                )
        }
    }

    private fun resolving(
        state: ScanState.Resolving,
        input: ScanInput,
    ): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            is ScanInput.Confirmed ->
                if (input.seq != state.seq) Transition(state) else confirmed(state.tag, null, input)
            is ScanInput.SkeletonElapsed ->
                if (input.seq == state.seq) Transition(state.copy(skeleton = true)) else Transition(state)
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            else -> Transition(state)
        }

    private fun provisional(
        state: ScanState.Provisional,
        input: ScanInput,
    ): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            is ScanInput.Confirmed ->
                when {
                    input.seq != state.seq -> Transition(state)
                    state.silent -> silentConfirmed(state, input)
                    else -> confirmed(state.tag, state.guess, input)
                }
            // A read; the confirmation continues and its result reaches the cache only (5.9).
            ScanInput.Open -> Transition(ScanState.Idle, listOf(ScanEffect.OpenItem(state.guess.itemId)))
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            else -> Transition(state)
        }

    private fun confirmed(
        tag: ScannedTag,
        guess: IndexEntry?,
        input: ScanInput.Confirmed,
    ): Transition {
        val resolution = input.resolution
        if (resolution is Resolution.Failed) {
            return Transition(
                ScanState.Failed(tag, resolution.error, guess),
                listOf(ScanEffect.Haptic(Feedback.ERROR)),
            )
        }
        val here = resolution as? Resolution.Here
        if (here != null && input.context.host == ScanHost.Item && here.item.id == input.context.itemOnTop) {
            return Transition(
                ScanState.Idle,
                listOf(ScanEffect.Haptic(Feedback.RESOLVED), ScanEffect.Flash(here.item.id)),
            )
        }
        return Transition(
            ScanState.Resolved(tag, resolution),
            buildList {
                add(ScanEffect.Haptic(if (input.corrected) Feedback.CORRECTED else Feedback.RESOLVED))
                if (here != null) add(ScanEffect.FetchPath(here.item.id))
                // 4.4: every resolved variant dismisses itself after 8 s except `Unknown`, which never arms the
                // timer at all. That sheet asks the user to invent a name for a thing they are still picking up,
                // and eight seconds is not long enough to do that; it waits for them instead.
                if (resolution !is Resolution.Unknown) add(ScanEffect.StartAutoDismiss)
            },
        )
    }

    /** The three `Provisional(silent)` rows: only a server that named another item opens a sheet. */
    private fun silentConfirmed(
        state: ScanState.Provisional,
        input: ScanInput.Confirmed,
    ): Transition {
        val resolution = input.resolution
        val sameItem = (resolution as? Resolution.Here)?.item?.id == state.guess.itemId
        return when {
            resolution is Resolution.Failed -> Transition(ScanState.Idle)
            !input.corrected || sameItem -> Transition(ScanState.Idle)
            else ->
                Transition(
                    ScanState.Resolved(state.tag, resolution),
                    buildList {
                        add(ScanEffect.Haptic(Feedback.CORRECTED))
                        (resolution as? Resolution.Here)?.let { add(ScanEffect.FetchPath(it.item.id)) }
                        // A correction reaches here on `Unknown` too — the index guessed an item the server has
                        // no tag for — and that sheet arms no timer either (4.4).
                        if (resolution !is Resolution.Unknown) add(ScanEffect.StartAutoDismiss)
                    },
                )
        }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private fun resolved(
        state: ScanState.Resolved,
        input: ScanInput,
    ): Transition {
        val resolution = state.resolution
        val here = resolution as? Resolution.Here
        return when (input) {
            // 5.9: a scan arriving over a dirty context waits behind *this* sheet, whichever variant it shows,
            // so the chip explains the wait and the unsaved input survives it (N7). Every state that is not a
            // sheet keeps `scan()`'s own `Queued(tag, Idle)`.
            is ScanInput.Scanned ->
                if (input.context.dirty) {
                    Transition(ScanState.Queued(input.tag, state))
                } else {
                    scan(input)
                }
            is ScanInput.ItemRefreshed -> refreshed(state, input)
            is ScanInput.Performed -> performed(state, input)
            // Open is a read: `Here` and `TrashedHere` both have an item to open (3.2).
            ScanInput.Open ->
                openable(resolution)?.let { id ->
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.OpenItem(id)),
                    )
                } ?: Transition(state)
            ScanInput.CheckOut ->
                here?.let { perform(state, JobRef.Move(it.item.id, null), resolution) } ?: Transition(state)
            ScanInput.PutInBox ->
                here?.let {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.PickMoveTarget(it.item.id)),
                    )
                } ?: Transition(state)
            ScanInput.StowInto -> here?.let { stowInto(it) } ?: Transition(state)
            is ScanInput.Quantity -> quantity(state, here, input.delta)
            ScanInput.QuantityFlush -> quantityFlush(state, here)
            ScanInput.Restore ->
                (resolution as? Resolution.TrashedHere)
                    ?.let { perform(state, JobRef.Restore(it.item.id), resolution) } ?: Transition(state)
            ScanInput.Switch ->
                (resolution as? Resolution.Elsewhere)?.let { switchTo(state, it.match.inventory.id) }
                    ?: Transition(state)
            is ScanInput.Pick ->
                (resolution as? Resolution.Several)
                    ?.matches
                    ?.getOrNull(input.n)
                    ?.let { switchTo(state, it.inventory.id) } ?: Transition(state)
            is ScanInput.Create -> create(state, resolution, input.name)
            ScanInput.Attach ->
                (resolution as? Resolution.Unknown)?.let {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.CancelAutoDismiss, ScanEffect.PickAttachTarget(it.tag)),
                    )
                } ?: Transition(state)
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            // 4.4: an `Unknown` sheet arms no 8 s timer, so a field that settles has nothing to resume. It
            // still cancels one: `performed` arms the timer when a create answers, and a create that came back
            // refused or failed leaves that timer over a sheet whose name field the user is about to retype.
            is ScanInput.ContextChanged ->
                if (resolution is Resolution.Unknown && input.context.dirty) {
                    Transition(state, listOf(ScanEffect.CancelAutoDismiss))
                } else {
                    Transition(state)
                }
            else -> Transition(state)
        }
    }

    private fun perform(
        state: ScanState.Resolved,
        ref: JobRef,
        resolution: Resolution,
    ): Transition = Transition(state, listOf(ScanEffect.CancelAutoDismiss, ScanEffect.Perform(ref, resolution, null)))

    private fun openable(resolution: Resolution): String? =
        when (resolution) {
            is Resolution.Here -> resolution.item.id
            is Resolution.TrashedHere -> resolution.item.id
            else -> null
        }

    /** API section 10 rejects a blank name; nothing is sent and no Tape row is begun (5.7). */
    private fun create(
        state: ScanState.Resolved,
        resolution: Resolution,
        typed: String,
    ): Transition {
        if (resolution !is Resolution.Unknown) return Transition(state)
        val name = typed.trim()
        if (name.isEmpty()) return Transition(state)
        return perform(state, JobRef.Create(name, null), resolution)
    }

    /**
     * **Every** state × `StowIntoItem(box)` → `Stowing`. The sheet, if one is open, closes with its auto-dismiss
     * timer; no `FetchPath` is needed because `Item` handed over a complete `BoxRef`.
     *
     * Total on purpose. This is not a scan: it is **Put things in this**, tapped on a screen the user is looking
     * at, and `ItemScreen` navigates to the Stow panel on the same tap. Enumerating `Idle | Resolved.* | Failed`
     * left the four transient states hitting the `else` arm and returning the state unchanged — so a tap while a
     * tag lookup was resolving (`Resolving` / `Provisional`, a state this very screen renders a hairline for)
     * took the user off `Item` and gave them no Stow panel, with nothing on screen saying why; `Linking` and
     * `Queued` dropped it just as quietly. A background read must not veto an explicit command. From `Stowing`
     * it re-targets, which is the only honest answer once the panel is about to name a different box.
     */
    private fun stowIntoItem(box: BoxRef): Transition {
        val stowing = ScanState.Stowing(box, SessionId.PENDING, null)
        return Transition(stowing, listOf(ScanEffect.CancelAutoDismiss, ScanEffect.BeginTapeSession(stowing)))
    }

    private fun stowInto(here: Resolution.Here): Transition {
        val stowing =
            ScanState.Stowing(
                BoxRef(here.item.id, here.item.name, emptyList()),
                SessionId.PENDING,
                null,
            )
        return Transition(
            stowing,
            listOf(
                ScanEffect.CancelAutoDismiss,
                ScanEffect.BeginTapeSession(stowing),
                ScanEffect.FetchPath(here.item.id),
            ),
        )
    }

    private fun switchTo(
        state: ScanState.Resolved,
        inventoryId: String,
    ): Transition =
        Transition(
            ScanState.Idle,
            listOf(
                ScanEffect.CancelAutoDismiss,
                ScanEffect.SendCommand(SessionCommand.SwitchInventory(inventoryId, state.tag)),
            ),
        )

    private fun quantity(
        state: ScanState.Resolved,
        here: Resolution.Here?,
        delta: Int,
    ): Transition {
        if (here == null) return Transition(state)
        val from = state.pendingQuantity ?: here.item.quantity
        val to = (from + delta).coerceIn(0, MAX_QUANTITY)
        return Transition(
            state.copy(pendingQuantity = to),
            listOf(ScanEffect.CancelAutoDismiss, ScanEffect.StartQuantityTimer),
        )
    }

    private fun quantityFlush(
        state: ScanState.Resolved,
        here: Resolution.Here?,
    ): Transition {
        val pending = state.pendingQuantity ?: return Transition(state)
        if (here == null) return Transition(state.copy(pendingQuantity = null))
        return Transition(
            state.copy(pendingQuantity = null),
            listOf(
                ScanEffect.Perform(
                    JobRef.Quantity(here.item.id, here.item.quantity, pending),
                    state.resolution,
                    null,
                ),
                ScanEffect.StartAutoDismiss,
            ),
        )
    }

    private fun refreshed(
        state: ScanState.Resolved,
        input: ScanInput.ItemRefreshed,
    ): Transition {
        val current =
            when (val r = state.resolution) {
                is Resolution.Here -> r.item.id
                is Resolution.TrashedHere -> r.item.id
                else -> null
            }
        if (current != null && current != input.item.id) return Transition(state)
        // `Unknown` has no item yet: only the item that now carries the scanned tag may flip it (5.9).
        if (current == null && state.tag.value !in input.item.tags) return Transition(state)
        val inventory =
            when (val r = state.resolution) {
                is Resolution.Here -> r.inventory
                is Resolution.TrashedHere -> r.inventory
                else -> input.inventory
            } ?: return Transition(state)
        val elsewhere = (state.resolution as? Resolution.Here)?.elsewhere.orEmpty()
        val next =
            if (input.item.deletedAt == null) {
                Resolution.Here(state.tag.value, input.item, inventory, elsewhere)
            } else {
                Resolution.TrashedHere(state.tag.value, input.item, inventory)
            }
        return Transition(state.copy(resolution = next, path = input.path))
    }

    /** A sheet write answered: the item is re-fetched so the sheet re-renders with a fresh `path`. */
    private fun performed(
        state: ScanState.Resolved,
        input: ScanInput.Performed,
    ): Transition {
        val id = input.outcome.itemId
        return if (input.outcome.status == RowStatus.Done && id != null) {
            Transition(state, listOf(ScanEffect.FetchPath(id), ScanEffect.StartAutoDismiss))
        } else {
            Transition(state, listOf(ScanEffect.StartAutoDismiss))
        }
    }

    private fun failed(
        state: ScanState.Failed,
        input: ScanInput,
    ): Transition =
        when (input) {
            is ScanInput.Scanned -> scan(input)
            // Retry re-enters the same tag past hygiene and dedupe; the row for `resume` decides what it does.
            ScanInput.Retry ->
                Transition(
                    ScanState.Idle,
                    listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
                )
            ScanInput.Dismiss, ScanInput.Back, ScanInput.AutoDismissElapsed -> closeSheet()
            else -> Transition(state)
        }

    private fun stowing(
        state: ScanState.Stowing,
        input: ScanInput,
    ): Transition =
        when (input) {
            is ScanInput.Scanned ->
                if (input.context.dirty) {
                    Transition(ScanState.Queued(input.tag, state))
                } else {
                    // `submit` begins the row for a scan it accepts; a released `Queued` scan gets it here.
                    Transition(state, listOf(ScanEffect.BeginRow(input.tag, JobRef.Stow(state.box))))
                }
            is ScanInput.ItemRefreshed ->
                if (input.item.id == state.box.id) {
                    Transition(state.copy(box = state.box.copy(path = input.path.orEmpty())))
                } else {
                    Transition(state)
                }
            is ScanInput.Performed -> Transition(state.copy(activeRow = null), listOf(ScanEffect.Arm))
            // 5.6: the Tape's answer to BeginTapeSession; a late second answer never re-stamps a session.
            is ScanInput.SessionStarted ->
                if (state.session == SessionId.PENDING) {
                    Transition(state.copy(session = input.session))
                } else {
                    Transition(state)
                }
            is ScanInput.Rename -> Transition(state, listOf(ScanEffect.Rename(input.row, input.name)))
            is ScanInput.SwitchInventory ->
                Transition(
                    ScanState.Idle,
                    // The pipeline fills `resubmit` from the newest refused foreign row (task 9).
                    listOf(ScanEffect.SendCommand(SessionCommand.SwitchInventory(input.inventoryId, null))),
                )
            ScanInput.Done, ScanInput.Back -> Transition(ScanState.Idle)
            // Stowing cannot outlive the Stow panel (5.9); rows already begun still finish (5.6).
            is ScanInput.ContextChanged ->
                if (input.context.host != ScanHost.Scan) Transition(ScanState.Idle) else Transition(state)
            else -> Transition(state)
        }

    private fun linking(
        state: ScanState.Linking,
        input: ScanInput,
    ): Transition =
        when (input) {
            is ScanInput.Scanned ->
                if (input.context.dirty) {
                    Transition(ScanState.Queued(input.tag, state))
                } else {
                    Transition(ScanState.Idle, listOf(ScanEffect.BeginRow(input.tag, JobRef.Link(state.itemId))))
                }
            ScanInput.Cancel, ScanInput.Back -> Transition(ScanState.Idle)
            is ScanInput.ContextChanged ->
                if (input.context.itemOnTop != state.itemId) Transition(ScanState.Idle) else Transition(state)
            else -> Transition(state)
        }

    private fun queued(
        state: ScanState.Queued,
        input: ScanInput,
    ): Transition =
        when (input) {
            is ScanInput.Scanned ->
                Transition(state.copy(tag = input.tag), listOf(ScanEffect.Haptic(Feedback.NEUTRAL)))
            ScanInput.FieldSettled -> release(state)
            // 5.9: the sheet's Create while a scan waits performs the write and releases the scan together,
            // so the release never depends on which side of the tap `FieldSettled` lands (N7, N12).
            is ScanInput.Create -> queuedCreate(state, input.name)
            // The user leaving Stow with a scan still waiting (4.3). The Tape row's **Open** settles the field
            // and then sends `Done`; `FieldSettled` travels the event channel while `Done` is reduced straight
            // away, so `Done` normally reaches this state first and has to answer it. It releases the scan and
            // ends the session in the one transition: the scan is not dropped, and it is not left to a
            // `StowController` running behind a panel the user has walked out of. The release carries no
            // `JobRef`, so the drain reduces it against the state this transition leaves — `Idle` — with the
            // context of the moment it is enqueued, and the scan takes the ordinary sheet path, which is what
            // 4.3 asks for. The `FieldSettled` behind it is then reduced against a state that is no longer
            // `Queued` and does nothing, so exactly one `BeginRow` goes out whichever order the two arrive in.
            ScanInput.Done ->
                if (state.resume is ScanState.Stowing) {
                    Transition(
                        ScanState.Idle,
                        listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
                    )
                } else {
                    // No other surface sends `Done`: the sheet has none and `Linking` cancels (5.9).
                    Transition(state)
                }
            is ScanInput.ContextChanged ->
                if (endsResume(state.resume, input.context)) {
                    Transition(state.copy(resume = ScanState.Idle))
                } else {
                    Transition(state)
                }
            ScanInput.Dismiss, ScanInput.Back -> Transition(ScanState.Idle)
            else -> Transition(state)
        }

    private fun queuedCreate(
        state: ScanState.Queued,
        typed: String,
    ): Transition {
        val resume = state.resume
        if (resume !is ScanState.Resolved) return Transition(state)
        val created = create(resume, resume.resolution, typed)
        // A blank name sends nothing (9b), and then the scan just keeps waiting.
        if (created.effects.isEmpty()) return Transition(state)
        return Transition(created.state, created.effects + release(state).effects)
    }

    /** The waiting scan re-enters past hygiene and dedupe, and the surface it interrupted comes back (5.6). */
    private fun release(state: ScanState.Queued): Transition =
        Transition(
            state.resume,
            listOf(ScanEffect.BeginRow(state.tag.copy(at = clock.now()), null)),
        )

    private fun endsResume(
        resume: ScanState,
        context: ScanContext,
    ): Boolean =
        when (resume) {
            is ScanState.Stowing -> context.host != ScanHost.Scan
            is ScanState.Linking -> context.itemOnTop != resume.itemId
            else -> false
        }

    private fun closeSheet(): Transition = Transition(ScanState.Idle, listOf(ScanEffect.CancelAutoDismiss))
}
