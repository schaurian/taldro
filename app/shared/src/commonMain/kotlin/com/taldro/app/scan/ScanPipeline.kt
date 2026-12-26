package com.taldro.app.scan

import com.taldro.app.api.generated.models.UpdateItem
import com.taldro.app.auth.ActiveInventory
import com.taldro.app.auth.PipelinePart
import com.taldro.app.auth.SessionCommand
import com.taldro.app.index.TagIndex
import com.taldro.app.job.ControllerFactory
import com.taldro.app.job.JobController
import com.taldro.app.job.RefusalReason
import com.taldro.app.job.RowOutcome
import com.taldro.app.net.ApiResult
import com.taldro.app.net.TaldroError
import com.taldro.app.platform.Feedback
import com.taldro.app.platform.Haptics
import com.taldro.app.repo.ItemRepository
import com.taldro.app.repo.toItem
import com.taldro.app.tape.JobRef
import com.taldro.app.tape.RowId
import com.taldro.app.tape.RowStatus
import com.taldro.app.tape.Tape
import com.taldro.app.tape.TapeUndo
import com.taldro.app.tape.countingRows
import kotlinx.coroutines.CompletableJob
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val CHANNEL_CAPACITY: Int = 16
const val DEDUPE_MS: Long = 1500
const val SKELETON_MS: Long = 150
const val AUTO_DISMISS_MS: Long = 8000
const val QUANTITY_COALESCE_MS: Long = 400
const val TOO_FAST: String = "Too fast — scan that one again"

/**
 * The one place that owns the scan channel, the single drain coroutine and the single-threaded
 * `stateDispatcher` every reduction runs on (spec 5.6). It performs the reducer's effects and is the only
 * caller of a [JobController]. It never holds or calls `Session`: a switch leaves as a [SessionCommand].
 *
 * The five parameters after `dispatcher` are this plan's: the pipeline reads the index guess itself, fetches
 * a `path`, renames a row, runs an undo, and re-arms a gesture scanner after each finished row (7.1).
 */
@Suppress("LongParameterList")
class ScanPipeline(
    private val machine: ScanMachine,
    private val resolver: ScanResolver,
    private val tape: Tape,
    private val haptics: Haptics,
    private val controllers: ControllerFactory,
    private val scanContext: StateFlow<ScanContext>,
    private val sessionCommands: SendChannel<SessionCommand>,
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    private val index: TagIndex,
    private val items: ItemRepository,
    private val undo: TapeUndo,
    private val scanner: TagScanner,
    private val active: ActiveInventory,
) : PipelinePart {
    private val events = Channel<ScanEvent>(CHANNEL_CAPACITY)

    private val _state = MutableStateFlow<ScanState>(ScanState.Idle)
    val state: StateFlow<ScanState> = _state.asStateFlow()

    /** The status line: set by `Status` effects and by `submit`'s rejections. */
    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status.asStateFlow()

    /** A server refusal of an inline rename: the row keeps its label and the Stow panel shows the banner. */
    data class RowError(
        val row: RowId,
        val error: TaldroError,
    )

    private val _rowErrors = MutableSharedFlow<RowError>(replay = 0, extraBufferCapacity = 4)
    val rowErrors: SharedFlow<RowError> = _rowErrors.asSharedFlow()

    /**
     * `OpenItem`, `OpenPlace`, `Flash`, `PickMoveTarget`, `PickAttachTarget`, `PickedInBrowse`; the pipeline
     * holds no Navigator.
     */
    private val _navigation =
        MutableSharedFlow<ScanEffect>(extraBufferCapacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val navigation: SharedFlow<ScanEffect> = _navigation.asSharedFlow()

    // Touched on `dispatcher` only.
    private var seq = 0L
    private var lastAccepted: ScannedTag? = null

    /**
     * Written where [enqueue] begins a row (for `submit` and for `BeginRow`), read by `SendCommand`, cleared by
     * [reset] — which the callers of 6.2 always pair with `Tape.clear()`, so this map and the Tape have exactly
     * the same lifetime and neither can outlive the other's rows. Touched on `dispatcher` only.
     */
    private val rowScans = mutableMapOf<RowId, ScannedTag>()

    /**
     * The parent of every coroutine this class launches, so that [reset] cancels all of them and no work
     * outlives a sign-out or an inventory switch (6.2). A tap accepted a moment before the reset must not
     * reach `tape.begin` after `Tape.clear`, nor `events.send` into the channel the restarted drain reads:
     * that write would run against the new inventory, or after the token store was cleared.
     *
     * Replaced — never re-used — by [reset]. It is read off `dispatcher` too (`submit` runs on whatever
     * thread the scanner calls it from): a launch that reads the outgoing job lands on a cancelled parent
     * and its body never runs, which is exactly what a concurrent reset asks for.
     */
    private var work: CompletableJob = SupervisorJob(scope.coroutineContext[Job])

    private var resolveJob: Job? = null
    private var skeletonJob: Job? = null
    private var dismissJob: Job? = null
    private var quantityJob: Job? = null

    /**
     * Rows the pipeline still owes a `Performed`. While one is outstanding the 8 s auto-dismiss stays down
     * (4.4) and the row's own `Performed` arms it again on the way out.
     *
     * A sheet write counts from the instant its `Perform` effect is **reduced**, not from when the drain
     * reaches [runRow]: the `ContextChanged(dirty = false)` the same tap produces is one `StateFlow` hop
     * behind it and 9d answers that with `StartAutoDismiss`, while the effect's own launch is several
     * dispatches away (`controllers.from`, a suspending `tape.begin`, `events.send`, the drain's turn). The
     * guard therefore has to be closed before that launch is dispatched (plan defect 13). Counted in at each of
     * the **four** places a row is dispatched — the `Perform` effect arm for a sheet write, [perform] for a
     * sheet button that brings its own controller, and the `Retry` and row-carrying `Scanned` arms for the
     * other two paths — and out in the one place it is counted out, [runRow]'s `finally`. Touched on
     * `dispatcher` only.
     *
     * Every new producer of `ScanEvent.Perform` has to count in here too: a row counted out but never in
     * drives the field negative, and a negative field reads as "nothing in flight" for every later write, so
     * the 8 s timer arms under an open request for the life of the process.
     */
    private var rowsInFlight = 0

    init {
        startDrain()
    }

    // --- the accepting side ---

    /**
     * Normalisation ([CodePayload], which runs hygiene), dedupe, then — in `Stowing` and not dirty —
     * `tape.begin`, then `trySend` (5.6).
     */
    override fun submit(tag: ScannedTag) {
        scope.launch(dispatcher + work) { accept(tag) }
    }

    private suspend fun accept(tag: ScannedTag) {
        when (val checked = CodePayload.normalise(tag.value)) {
            is CodePayload.Result.Refused -> {
                haptics.play(Feedback.REFUSED)
                _status.value = checked.message
            }
            is CodePayload.Result.Tag -> {
                val alternate =
                    tag.alternate?.let { (CodePayload.normalise(it) as? CodePayload.Result.Tag)?.value }
                val clean = tag.copy(value = checked.value, alternate = alternate)
                val last = lastAccepted
                if (last != null &&
                    last.value == clean.value &&
                    (clean.at - last.at).inWholeMilliseconds < DEDUPE_MS
                ) {
                    haptics.play(Feedback.NEUTRAL)
                    return
                }
                lastAccepted = clean
                _status.value = null
                val stowing = _state.value as? ScanState.Stowing
                val ref = if (stowing != null && !scanContext.value.dirty) JobRef.Stow(stowing.box) else null
                enqueue(clean, ref, burst = true)
            }
        }
    }

    /**
     * Mints the `seq`, begins the row when `ref` says the state takes rows, and enqueues. A burst uses
     * `trySend` and fails its row as `Overflow`; a released scan or a tap uses `send` and waits for a slot.
     */
    private suspend fun enqueue(
        tag: ScannedTag,
        ref: JobRef?,
        burst: Boolean,
    ) {
        val context = scanContext.value
        val generation = ++seq
        val row = ref?.let { tape.begin(tag.value, it, labelFor(tag), thumbFor(tag)) }
        row?.let { rowScans[it] = tag }
        val event = ScanEvent.Scanned(generation, tag, context, row)
        if (!burst) {
            sendLater(event)
            return
        }
        if (events.trySend(event).isSuccess) return
        haptics.play(Feedback.REFUSED)
        if (row == null) {
            _status.value = TOO_FAST
            return
        }
        tape.finish(
            row,
            RowOutcome(
                RowStatus.Failed(TaldroError.Overflow, retryable = true),
                emptyList(),
                labelFor(tag),
                null,
                thumbFor(tag),
            ),
        )
    }

    /** A user tap: the row is marked first, so it is exactly what the user sees while the tap waits. */
    fun retry(rowId: RowId) {
        scope.launch(dispatcher + work) {
            tape.restart(rowId)
            events.send(ScanEvent.Retry(rowId))
        }
    }

    fun undo(rowId: RowId) {
        scope.launch(dispatcher + work) {
            val row = tape.rows.value.firstOrNull { it.id == rowId } ?: return@launch
            val undoable =
                row.status == RowStatus.Done || (row.status as? RowStatus.UndoFailed)?.retryable == true
            if (!undoable) return@launch
            tape.beginUndo(rowId)
            events.send(ScanEvent.Undo(row))
        }
    }

    /**
     * A sheet button that brings the controller it built itself (tasks 9 and 11) — the fourth producer of
     * `ScanEvent.Perform`, and so the fourth place a row is counted into [rowsInFlight].
     */
    fun perform(
        controller: JobController,
        r: Resolution,
    ) {
        scope.launch(dispatcher + work) {
            // The body starts on `dispatcher`, so this is both the earliest the field may be touched at all
            // and still ahead of `tape.begin`'s suspension, where a `ContextChanged` would otherwise arm the
            // timer under the write this call is about to make.
            rowsInFlight++
            var handed = false
            try {
                val row = tape.begin(r.tag, controller.ref, labelOf(r), thumbOf(r))
                events.send(ScanEvent.Perform(controller, r, row))
                handed = true
            } finally {
                // Cancelled by a `reset` before the drain owned it, so `runRow` never counts it out.
                if (!handed) rowsInFlight--
            }
        }
    }

    /**
     * UI actions and `ContextChanged`: reduced on `dispatcher`, never on the caller's thread. `FieldSettled`
     * is the exception — it goes through the event channel, so it is ordered behind the scans it releases
     * (a scan accepted while the field was dirty can still be queued behind a write).
     */
    fun input(input: ScanInput) {
        if (input is ScanInput.FieldSettled) {
            scope.launch(dispatcher + work) { events.send(ScanEvent.FieldSettled) }
            return
        }
        scope.launch(dispatcher + work) { reduce(input) }
    }

    /**
     * Called only by `Session` (6.2), always from the application scope, never from a pipeline effect — a
     * caller that was itself launched on [work] would cancel the coroutine it is running in.
     *
     * Cancelling [work] takes the drain, the resolve, the three timers and every one-shot launch with it, so
     * the channel is drained with nothing left that could write into it, and the fresh job the restarted
     * drain runs under cannot be reached by anything dispatched before this call.
     */
    override suspend fun reset() {
        work.cancelAndJoin()
        resolveJob = null
        skeletonJob = null
        dismissJob = null
        quantityJob = null
        var drained = events.tryReceive()
        while (drained.isSuccess) drained = events.tryReceive()
        withContext(dispatcher) {
            lastAccepted = null
            rowScans.clear()
            // Every counted row died with `work` above; the restarted drain starts owing nothing.
            rowsInFlight = 0
            _state.value = ScanState.Idle
            _status.value = null
        }
        work = SupervisorJob(scope.coroutineContext[Job])
        startDrain()
    }

    // --- the draining side ---

    /** The one drain, always a child of the current [work]; [reset] replaces both together. */
    private fun startDrain() {
        scope.launch(dispatcher + work) {
            for (event in events) execute(event)
        }
    }

    private suspend fun execute(event: ScanEvent) {
        when (event) {
            is ScanEvent.Scanned -> scanned(event)
            // Counted into `rowsInFlight` already, by whichever of the four producers queued this event.
            is ScanEvent.Perform -> runRow(event.row, event.resolution.tag, event.controller, event.resolution)
            is ScanEvent.Retry -> {
                val row = tape.rows.value.firstOrNull { it.id == event.rowId } ?: return
                // Retry re-resolves the row's tag and hands the fresh resolution to a rebuilt controller (5.6).
                val controller = controllers.from(row.job)
                rowsInFlight++
                runRow(row.id, row.tag, controller)
            }
            is ScanEvent.Undo -> {
                val status = undo.undo(event.row)
                tape.finishUndo(event.row.id, status)
                haptics.play(
                    when {
                        status == RowStatus.Undone -> Feedback.ADDED
                        (status as? RowStatus.UndoFailed)?.retryable == true -> Feedback.ERROR
                        else -> Feedback.REFUSED
                    },
                )
            }
            is ScanEvent.Rename -> rename(event)
            // The release runs in the drain's own slice, after every scan that was accepted before it (5.9).
            ScanEvent.FieldSettled -> reduce(ScanInput.FieldSettled)
        }
    }

    private suspend fun scanned(event: ScanEvent.Scanned) {
        val row = event.row
        when {
            // A row-carrying event runs against its own JobRef whatever the state is, and opens no sheet (5.6).
            row != null -> {
                val stored = tape.rows.value.firstOrNull { it.id == row } ?: return
                val controller = controllers.from(stored.job)
                rowsInFlight++
                runRow(row, event.tag.value, controller)
            }
            isPick(event.context) -> pick(event.tag, event.context)
            else ->
                reduce(
                    ScanInput.Scanned(event.seq, event.tag, event.context, null, index.lookup(event.tag.value)),
                )
        }
    }

    /**
     * The one place a [JobController] is called; the drain holds the dispatcher only between suspensions.
     *
     * Its caller has already counted the row into [rowsInFlight]; this is the one place it is counted out, in a
     * `finally` **before** the `Performed` that re-arms the timer, so a controller that throws cannot leave the
     * sheet unable to dismiss itself.
     */
    private suspend fun runRow(
        row: RowId,
        tag: String,
        controller: JobController,
        given: Resolution? = null,
    ) {
        val outcome =
            try {
                controller.onResolution(given ?: resolveOnce(tag))
            } finally {
                rowsInFlight--
            }
        tape.finish(row, outcome)
        haptics.play(feedbackFor(outcome.status), intensityFor(outcome.status))
        reduce(ScanInput.Performed(row, outcome))
    }

    private suspend fun rename(event: ScanEvent.Rename) {
        when (val answer = items.patch(event.itemId, UpdateItem(name = event.name))) {
            is ApiResult.Ok -> tape.rename(event.row, answer.value.name)
            is ApiResult.Err -> {
                haptics.play(Feedback.ERROR)
                _status.value = answer.error.message
                _rowErrors.tryEmit(RowError(event.row, answer.error))
            }
        }
    }

    private fun isPick(context: ScanContext): Boolean =
        context.host == ScanHost.Browse && (context.pickMoveOf != null || context.pickAttachTag != null)

    /** 4.7: a qualifying `Here` selects the target, anything else is `NEUTRAL`; the state stays `Idle`. */
    private suspend fun pick(
        tag: ScannedTag,
        context: ScanContext,
    ) {
        val id = (resolveOnce(tag.value) as? Resolution.Here)?.item?.id
        val moving = context.pickMoveOf
        val qualifies =
            id != null && (moving == null || (id != moving && !index.isDescendant(id, ofId = moving)))
        if (qualifies) {
            haptics.play(Feedback.RESOLVED)
            _navigation.tryEmit(ScanEffect.PickedInBrowse(id))
        } else {
            haptics.play(Feedback.NEUTRAL)
        }
    }

    /** The resolver emits exactly one `Confirmed` (5.4); the fallback keeps a broken flow off the drain. */
    private suspend fun resolveOnce(tag: String): Resolution {
        var confirmed: Resolution? = null
        resolver.resolve(tag).collect { step ->
            if (step is ResolveStep.Confirmed) confirmed = step.resolution
        }
        return confirmed
            ?: Resolution.Failed(tag, TaldroError.Network(IllegalStateException("no confirmation")), null)
    }

    // --- reduction and effects ---

    private suspend fun reduce(input: ScanInput) {
        val transition = machine.reduce(_state.value, input)
        _state.value = transition.state
        transition.effects.forEach { run(it) }
    }

    @Suppress("CyclomaticComplexMethod", "LongMethod")
    private suspend fun run(effect: ScanEffect) {
        when (effect) {
            is ScanEffect.Haptic -> haptics.play(effect.feedback)
            is ScanEffect.Status -> _status.value = effect.message
            is ScanEffect.Resolve -> startResolve(effect)
            is ScanEffect.StartSkeletonTimer -> {
                skeletonJob?.cancel()
                skeletonJob = timer(SKELETON_MS) { ScanInput.SkeletonElapsed(effect.seq) }
            }
            ScanEffect.StartAutoDismiss -> {
                dismissJob?.cancel()
                dismissJob =
                    if (rowsInFlight > 0) null else timer(AUTO_DISMISS_MS) { ScanInput.AutoDismissElapsed }
            }
            ScanEffect.CancelAutoDismiss -> {
                dismissJob?.cancel()
                dismissJob = null
            }
            ScanEffect.StartQuantityTimer -> {
                quantityJob?.cancel()
                quantityJob = timer(QUANTITY_COALESCE_MS) { ScanInput.QuantityFlush }
            }
            is ScanEffect.FetchPath ->
                scope.launch(dispatcher + work) {
                    when (val answer = items.get(effect.itemId)) {
                        is ApiResult.Ok -> {
                            // An `ItemDetail`: the path is read off it, ids and all, before it is converted
                            // (spec 4.4).
                            val detail = answer.value
                            reduce(ScanInput.ItemRefreshed(detail.toItem(), active.current.value, detail.path))
                        }
                        // Dropping this is what left the place block drawing a skeleton for the life of the
                        // sheet: nothing else was ever going to answer the chain.
                        is ApiResult.Err -> reduce(ScanInput.PathUnavailable(effect.itemId))
                    }
                }
            is ScanEffect.Perform -> {
                // The write is in flight from here — this instant is still the tap's own reduction, and the
                // clean context it reports is already on its way (see [rowsInFlight]).
                rowsInFlight++
                scope.launch(dispatcher + work) {
                    var handed = false
                    try {
                        val controller = controllers.from(effect.ref)
                        val row =
                            effect.row ?: tape.begin(
                                effect.resolution.tag,
                                effect.ref,
                                labelOf(effect.resolution),
                                thumbOf(effect.resolution),
                            )
                        events.send(ScanEvent.Perform(controller, effect.resolution, row))
                        handed = true
                    } finally {
                        // Never handed over — a `reset` cancelled this launch — so `runRow` will not count it
                        // out and the sheet would be left unable to ever arm its timer again.
                        if (!handed) rowsInFlight--
                    }
                }
            }
            is ScanEffect.Retry -> retry(effect.row)
            is ScanEffect.Undo -> undo(effect.row)
            is ScanEffect.Rename ->
                tape.rows.value.firstOrNull { it.id == effect.row }?.itemId?.let { itemId ->
                    sendLater(ScanEvent.Rename(effect.row, itemId, effect.name))
                }
            // One slice: `Tape.beginSession` does not re-dispatch a caller already on `dispatcher` (5.6), and
            // `SessionStarted` is reduced before this reduction's next effect runs. `Linking` ignores it.
            is ScanEffect.BeginTapeSession -> reduce(ScanInput.SessionStarted(tape.beginSession()))
            is ScanEffect.BeginRow -> {
                // Hygiene and dedupe already ran for this tag; it is re-entered as it stands (5.6).
                lastAccepted = effect.tag
                enqueue(effect.tag, effect.ref, burst = false)
            }
            is ScanEffect.SendCommand -> sessionCommands.trySend(fill(effect.command)) // UNLIMITED: never fails
            ScanEffect.Arm -> scope.launch(work) { scanner.arm() }
            is ScanEffect.Flash,
            is ScanEffect.OpenItem,
            is ScanEffect.OpenPlace,
            is ScanEffect.PickMoveTarget,
            is ScanEffect.PickAttachTarget,
            is ScanEffect.PickedInBrowse,
            -> _navigation.tryEmit(effect)
        }
    }

    private fun startResolve(effect: ScanEffect.Resolve) {
        resolveJob?.cancel()
        resolveJob =
            scope.launch(dispatcher + work) {
                resolver.resolve(effect.tag.value, effect.tag.everywhere, effect.tag.alternate).collect { step ->
                    if (step is ResolveStep.Confirmed) {
                        reduce(
                            ScanInput.Confirmed(effect.seq, step.resolution, step.corrected, scanContext.value),
                        )
                    }
                }
            }
    }

    private fun timer(
        millis: Long,
        input: () -> ScanInput,
    ): Job =
        scope.launch(dispatcher + work) {
            delay(millis)
            reduce(input())
        }

    /** 5.9: the Stow banner's Switch resubmits the refused tag so it resolves again on the new inventory. */
    private fun fill(command: SessionCommand): SessionCommand =
        when (command) {
            is SessionCommand.SwitchInventory ->
                if (command.resubmit != null) command else command.copy(resubmit = refusedScan(command.inventoryId))
        }

    /**
     * The newest row of the current session refused as `Foreign` for that inventory — the row the banner named.
     * `rows` is newest first, so `firstOrNull` is the newest. Null when the row is gone: Session then switches
     * without resubmitting rather than inventing a scan.
     */
    private fun refusedScan(inventoryId: String): ScannedTag? =
        tape.rows.value
            .firstOrNull { row ->
                row.session == tape.currentSession.value &&
                    ((row.status as? RowStatus.Refused)?.reason as? RefusalReason.Foreign)
                        ?.matches
                        ?.any { it.inventory.id == inventoryId } == true
            }?.let { rowScans[it.id] }

    /** The drain must never block on its own channel, so an enqueue from a reduction is launched. */
    private fun sendLater(event: ScanEvent) {
        scope.launch(dispatcher + work) { events.send(event) }
    }

    // --- projections ---

    private fun labelFor(tag: ScannedTag): String = index.lookup(tag.value)?.name ?: tag.value

    private fun thumbFor(tag: ScannedTag): String? = index.lookup(tag.value)?.thumbUrl

    private fun labelOf(r: Resolution): String =
        when (r) {
            is Resolution.Here -> r.item.name
            is Resolution.TrashedHere -> r.item.name
            is Resolution.Elsewhere -> r.match.item.name
            is Resolution.Several ->
                r.matches
                    .firstOrNull()
                    ?.item
                    ?.name ?: r.tag
            is Resolution.Unknown -> index.lookup(r.tag)?.name ?: r.tag
            is Resolution.Failed -> r.guess?.name ?: r.tag
        }

    private fun thumbOf(r: Resolution): String? =
        when (r) {
            is Resolution.Here -> r.item.image?.thumbUrl
            is Resolution.TrashedHere -> r.item.image?.thumbUrl
            else -> index.lookup(r.tag)?.thumbUrl
        }

    private fun feedbackFor(status: RowStatus): Feedback =
        when {
            status == RowStatus.Done -> Feedback.ADDED
            status is RowStatus.Refused && status.reason == RefusalReason.AlreadyThere -> Feedback.NEUTRAL
            status is RowStatus.Refused -> Feedback.REFUSED
            status is RowStatus.Failed -> Feedback.ERROR
            else -> Feedback.NEUTRAL
        }

    /** `ADDED` rises from 0.4 to 0.9 with the session count (spec 3.4). */
    private fun intensityFor(status: RowStatus): Float {
        if (status != RowStatus.Done) return 1f
        val session = tape.currentSession.value
        val done =
            tape.rows.value
                .filter { it.session == session }
                .countingRows()
        return minOf(0.9f, 0.4f + 0.05f * done)
    }
}
