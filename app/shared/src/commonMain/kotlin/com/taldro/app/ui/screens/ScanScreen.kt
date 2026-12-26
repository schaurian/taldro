package com.taldro.app.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.auth.SessionNotice
import com.taldro.app.auth.VerificationState
import com.taldro.app.platform.ImageSource
import com.taldro.app.platform.KeepScreenOn
import com.taldro.app.scan.ScanInput
import com.taldro.app.scan.ScanState
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.QueuedChip
import com.taldro.app.ui.nav.DraftRoute
import com.taldro.app.ui.nav.Navigator
import com.taldro.app.vm.FindViewModel
import com.taldro.app.vm.HomeViewModel
import com.taldro.app.vm.ScanViewModel

/**
 * The base of the stack (spec 4.3, redesign spec 2.1). Two branches and one camera overlay.
 *
 * The IDLE branch is now [HomeScreen] — the whole inventory — where it was a status line over a void. The
 * route keeps its name, its never-popped place and its `ScanHost.Scan` identity, and that is deliberate rather
 * than timid: `ScanMachine` encodes `host == ScanHost.Scan` as *"the Stow panel is on screen"*
 * (ScanMachine.kt:445 and :530), and the Stow panel is composed inside this route. A new base route mapped to
 * `ScanHost.Scan` would tell the machine a Stow panel is visible when none is — the user taps "Put things in
 * this", the sheet dismisses, and every later tag is filed into a box with no header, no count and no Done.
 * Mapping it to `Inert` instead ends every Stow session the moment you leave Item. Keeping `ScanRoute` as the
 * identity of the base entry sidesteps both, and everything that reads the back stack keeps working unchanged.
 *
 * The STOW branch is untouched. Stow is on in `Stowing` and in `Queued(resume = Stowing)`, and both reach the
 * panel through one `if` at one call site: two `when` arms would be two composition groups, and moving between
 * them would dispose the panel — the rename field's text with it, and its `DisposableEffect` would release the
 * scan the moment it queued.
 *
 * Camera mode stays an in-composition overlay of this Box rather than a destination, and is opened from the
 * look-up panel's **Scan a QR code** (redesign 3.2) now that the bare **Camera** primary is gone from the
 * bottom of the inventory screen. `onOpenItem` and `onBrowse` are wired by `MainNavHost`'s `composable<ScanRoute>`.
 *
 * `keepAwake` is `Settings › Keep the screen on while scanning` (4.8); it is applied in this wrapper because
 * the wrapper is composed in Stow and in the camera panel too.
 */
@Composable
@Suppress("LongParameterList")
fun ScanScreen(
    vm: ScanViewModel,
    home: HomeViewModel,
    navigator: Navigator,
    debug: Boolean,
    notice: SessionNotice?,
    onDismissNotice: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenItem: (String) -> Unit = {},
    keepAwake: Boolean = true,
    /** Defaulted so every other caller of this screen is unchanged; `MainNavHost` passes the real one. */
    verification: VerificationState = VerificationState.HIDDEN,
    onResendVerification: () -> Unit = {},
    /** Forwarded to Home's create panel; defaulted so this screen's other callers are unchanged. */
    aiDrafts: Boolean = false,
    onDraftFromPhoto: () -> Unit = {},
    /** **Add details** (review r1), forwarded to Home's create panel. */
    onAddDetails: (DraftRoute) -> Unit = {},
    /**
     * **AI photo** (#342). The option appears on the look-up panel only when the server has the route AND this
     * screen was given what it takes to run one -- a view model and a picture source. All three are defaulted,
     * so every existing caller of this screen composes exactly what it composed before.
     */
    aiFind: Boolean = false,
    find: FindViewModel? = null,
    imageSource: ImageSource? = null,
    /** **Create it from this photo**: the draft and the photograph are already handed over; this navigates. */
    onFindDraft: () -> Unit = {},
) {
    // Keep the screen on while this route is visible, in every mode it has (3.3); Settings owns the switch (4.8).
    KeepScreenOn(enabled = keepAwake)
    // The view model hands over an OBJECT, never a destination; this is the screen that knows where the draft
    // form is. In a `SideEffect` so the binding happens once a composition has actually been applied, and is
    // re-bound whenever either changes rather than left pointing at a host that has gone.
    SideEffect { find?.onCreate = onFindDraft }
    val state by vm.state.collectAsStateWithLifecycle()
    var cameraOpen by rememberSaveable { mutableStateOf(false) }
    // Not `rememberSaveable`: the answer belongs to a photograph this app keeps only in memory, so a surface
    // restored after process death would come back empty and claim to be mid-find (plan, decided question 2).
    var findOpen by remember { mutableStateOf(false) }
    val codeScanner = vm.codeScanner
    // 5.9: a scan queued behind the rename field keeps the Stow session it interrupted, and so keeps the panel.
    val stow =
        when (val s = state) {
            is ScanState.Stowing -> s
            is ScanState.Queued -> s.resume as? ScanState.Stowing
            else -> null
        }
    Box(modifier = modifier.fillMaxSize().testTag(Tags.SCAN_ROOT)) {
        if (stow != null) {
            val rows by vm.stowRows.collectAsStateWithLifecycle()
            val count by vm.stowCount.collectAsStateWithLifecycle()
            val renameError by vm.renameError.collectAsStateWithLifecycle()
            // The window is edge-to-edge (`MainActivity` sets no `decorFitsSystemWindows`), so this surface keeps
            // itself off all three insets. `statusBarsPadding`: the debug state node and the panel's header
            // start at the top of the window and would otherwise sit under the status bar, where Maestro
            // reports them as not visible and a thumb cannot reach them. `navigationBarsPadding`: **Done** and
            // the banner's hold-to-confirm are the last children of the `ThumbBar`, which adds 12.dp of its
            // own, so without it the panel's primary action sits in the navigation-bar strip — where a tap on
            // the sheet's own last control (`resolve.stowInto`, measured [53,2369][1027,2400] on a 2400 px
            // screen) went to the system and not to the button. It is applied before `imePadding`, which
            // consumes what this one already paid, so the keyboard does not add the bar's height twice.
            // `imePadding`: a rename field raises the keyboard, which would otherwise cover the rows below it
            // and **Done**.
            Column(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .imePadding(),
            ) {
                if (state is ScanState.Queued) QueuedChip()
                StowPanel(
                    state = stow,
                    rows = rows,
                    count = count,
                    queued = state is ScanState.Queued,
                    renameError = renameError,
                    holderName = vm::holderName,
                    onDone = { vm.input(ScanInput.Done) },
                    onUndo = vm::undoRow,
                    onRetry = vm::retryRow,
                    onOpen = { id ->
                        vm.setDirty(false) // writes the context clean, then settles the field
                        vm.input(ScanInput.Done) // 4.3: ends the session, releasing the scan if one is waiting
                        onOpenItem(id)
                    },
                    onRename = vm::rename,
                    onSwitch = vm::switchInventory,
                    onDirtyChanged = vm::setDirty,
                    modifier = Modifier.weight(1f),
                )
            }
            // `ScanState.name` verbatim (9.1), as Home draws it: laid over the panel and painted in no colour.
            if (debug) ScanStateProbe(state.name, Modifier.statusBarsPadding())
        } else {
            HomeScreen(
                vm = home,
                scan = vm,
                navigator = navigator,
                debug = debug,
                notice = notice,
                onDismissNotice = onDismissNotice,
                onOpenItem = onOpenItem,
                onCamera = { cameraOpen = true },
                verification = verification,
                onResendVerification = onResendVerification,
                aiDrafts = aiDrafts,
                onDraftFromPhoto = onDraftFromPhoto,
                onAddDetails = onAddDetails,
                aiFind = aiFind && find != null && imageSource != null,
                onFindByPhoto = { findOpen = true },
            )
        }
        if (findOpen && find != null && imageSource != null) {
            val findState by find.state.collectAsStateWithLifecycle()
            FindPanel(
                state = findState,
                actions =
                    FindActions(
                        captured = find::captured,
                        captureFailed = find::captureFailed,
                        findNow = find::findNow,
                        createFromPhoto = {
                            // The view model hands the draft and the photograph over and makes NO request;
                            // this closes the surface and the host navigates (MF11). It empties itself after the
                            // hand-off; NOT `find.closed()`, which drops the slot the draft screen is about to read.
                            findOpen = false
                            find.createFromPhoto()
                        },
                        tryAnother = find::tryAnother,
                        openItem = { id ->
                            findOpen = false
                            find.closed()
                            onOpenItem(id)
                        },
                        close = {
                            findOpen = false
                            find.closed()
                        },
                    ),
                imageSource = imageSource,
                codeScanner = codeScanner,
                onDirtyChanged = vm::setDirty,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (cameraOpen && codeScanner != null) {
            CameraPanel(
                scanner = codeScanner,
                onCode = vm::submitScanned,
                onClose = { cameraOpen = false },
                modifier = Modifier.fillMaxSize(),
                debug = debug,
            )
        }
    }
}
