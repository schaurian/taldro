package com.taldro.app.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.taldro.app.ai.AiCopy
import com.taldro.app.ai.AskTurn
import com.taldro.app.ai.TurnRole
import com.taldro.app.ai.VoiceCopy
import com.taldro.app.ai.VoiceInput
import com.taldro.app.platform.Speaker
import com.taldro.app.platform.rememberSpeaker
import com.taldro.app.platform.rememberSpeechRecogniser
import com.taldro.app.ui.Tags
import com.taldro.app.ui.components.AiDisclosure
import com.taldro.app.ui.components.COMPACT_TARGET_DP
import com.taldro.app.ui.components.EmptyState
import com.taldro.app.ui.components.PRIMARY_TARGET_DP
import com.taldro.app.ui.components.ProposalCard
import com.taldro.app.ui.components.ProposalCardActions
import com.taldro.app.ui.components.SECONDARY_TARGET_DP
import com.taldro.app.ui.components.ScreenHeader
import com.taldro.app.ui.components.ThumbBar
import com.taldro.app.ui.icons.TaldroIcons
import com.taldro.app.ui.theme.body
import com.taldro.app.vm.AskEvent
import com.taldro.app.vm.AskUiState
import com.taldro.app.vm.AskViewModel
import com.taldro.app.vm.ProposalCardState
import kotlinx.coroutines.flow.Flow
import kotlin.time.Clock

/**
 * "Ask taldro" (spec "Ask taldro"): one conversation about one inventory.
 *
 * The layout is the one this app uses for every screen with a primary: a header with a 48 dp back target, the
 * conversation filling the middle, and the question and its control in the thumb zone above the keyboard.
 *
 * `canAsk` false composes NOTHING but the header -- not the field, not the control, not the empty state --
 * because a screen that invited somebody to ask a server that cannot answer would be the whole feature lying
 * about itself. It is reachable in that state only by a deep link or by the capability going false while the
 * screen is open, and both of those are exactly when it matters.
 */
@Composable
fun AskScreen(
    vm: AskViewModel,
    onBack: () -> Unit,
    onOpenItem: (String) -> Unit,
    onThreads: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by vm.state.collectAsStateWithLifecycle()
    val recogniser = rememberSpeechRecogniser()
    val scope = rememberCoroutineScope()
    val voiceInput = remember(recogniser, vm) { VoiceInput(recogniser, scope, vm::setTyped) }
    val micAvailable by voiceInput.available.collectAsStateWithLifecycle()
    val voiceState by voiceInput.state.collectAsStateWithLifecycle()
    val speaker = rememberSpeaker()
    val speakingTurnId = spokenTurn(speaker, vm.events)
    AskScreen(
        state = state,
        actions =
            AskActions(
                onBack = onBack,
                onTyped = vm::setTyped,
                onSend = vm::send,
                onNewConversation = vm::newConversation,
                onThreads = onThreads,
                onOpenItem = onOpenItem,
                onPick = vm::pick,
                onToggle = vm::toggle,
                onDoIt = vm::doIt,
                onCancel = vm::cancel,
                onUndo = vm::undo,
            ),
        voice =
            VoiceState(
                micAvailable = micAvailable,
                listening = voiceState.listening,
                micNotice = voiceState.notice,
                speakingTurnId = speakingTurnId,
                onMic = voiceInput::tap,
                onStopSpeaking = speaker::stop,
            ),
        modifier = modifier,
    )
}

/**
 * The speaker's half of this screen: the events that reach the engine, and the rule about leaving.
 *
 * Its own composable, and PUBLIC, for one reason: the instrumented case that proves "leaving the screen stops
 * the speaking" composes THIS function with a fake speaker. Written inline in the stateful half above, that
 * case could only drive a copy of these three lines, and a copy is a test of itself.
 */
@Composable
fun spokenTurn(
    speaker: Speaker,
    events: Flow<AskEvent>,
): String? {
    val speakingTurnId by speaker.speaking.collectAsStateWithLifecycle()
    LaunchedEffect(events, speaker) {
        events.collect { event ->
            when (event) {
                is AskEvent.Speak -> speaker.speak(event.turnId, event.text)
                AskEvent.StopSpeaking -> speaker.stop()
            }
        }
    }
    // Leaving the screen silences it. Not pausing, not letting the sentence finish: a phone that goes on
    // reading an answer after somebody has walked out of the screen is a phone talking to a room.
    DisposableEffect(speaker) { onDispose { speaker.stop() } }
    return speakingTurnId
}

/** The lambdas the screen needs, as one parameter, so a test composes the screen without a view model. */
data class AskActions(
    val onBack: () -> Unit,
    val onTyped: (String) -> Unit,
    val onSend: () -> Unit,
    val onNewConversation: () -> Unit,
    val onThreads: () -> Unit,
    val onOpenItem: (String) -> Unit,
    /** The proposal card's taps (#460), each with the id of the turn that carries the proposal. */
    val onPick: (turnId: String, index: Int, itemId: String?, toId: String?) -> Unit = { _, _, _, _ -> },
    val onToggle: (turnId: String, index: Int) -> Unit = { _, _ -> },
    val onDoIt: (turnId: String) -> Unit = {},
    val onCancel: (turnId: String) -> Unit = {},
    val onUndo: (turnId: String) -> Unit = {},
) {
    fun proposal(turnId: String): ProposalCardActions =
        ProposalCardActions(
            onPick = { index, itemId, toId -> onPick(turnId, index, itemId, toId) },
            onToggle = { index -> onToggle(turnId, index) },
            onDoIt = { onDoIt(turnId) },
            onCancel = { onCancel(turnId) },
            onUndo = { onUndo(turnId) },
            onOpenItem = onOpenItem,
        )
}

/**
 * Everything about the microphone and the spoken answer, in one parameter with inert defaults.
 *
 * It exists here, empty, so that voice fills it without changing a signature and without touching a single
 * test written against this screen. Every field off is exactly what a phone with no on-device recogniser and
 * the Speak-answers switch off renders, which is also what this task ships.
 */
data class VoiceState(
    /** False composes no microphone at all -- not a disabled one, not one with a warning. */
    val micAvailable: Boolean = false,
    val listening: Boolean = false,
    /** One plain sentence from `VoiceCopy`, in the question field's supporting line. */
    val micNotice: String? = null,
    /** The turn being read aloud, or null. The "Tap to stop" line is drawn on exactly that turn. */
    val speakingTurnId: String? = null,
    val onMic: () -> Unit = {},
    val onStopSpeaking: () -> Unit = {},
)

@Composable
fun AskScreen(
    state: AskUiState,
    actions: AskActions,
    voice: VoiceState = VoiceState(),
    modifier: Modifier = Modifier,
) {
    Column(
        modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
            .testTag(Tags.ASK_ROOT),
    ) {
        ScreenHeader(title = AiCopy.ASK_HEADING, backTag = Tags.ASK_BACK, onBack = actions.onBack)
        if (!state.canAsk) return@Column
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = GUTTER_DP.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.canStartNew) {
                TextButton(
                    onClick = actions.onNewConversation,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.ASK_NEW),
                ) {
                    Text(AiCopy.NEW_CONVERSATION)
                }
            }
            TextButton(
                onClick = actions.onThreads,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.heightIn(min = SECONDARY_TARGET_DP.dp).testTag(Tags.ASK_THREADS),
            ) {
                Text(AiCopy.THREADS_HEADING)
            }
        }
        Conversation(
            turns = state.turns,
            pending = state.pending,
            empty = state.empty,
            speakingTurnId = voice.speakingTurnId,
            onOpenItem = actions.onOpenItem,
            onStopSpeaking = voice.onStopSpeaking,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            cards = state.cards,
            proposalActions = actions::proposal,
        )
        QuestionBar(state, actions, voice)
    }
}

/**
 * The transcript. ONE polite live region and not a second status region: `liveRegion = Polite` is Compose's
 * `role="log"`, the pending line lives INSIDE it as a turn rather than in a region of its own -- so "Looking
 * through this inventory…" is replaced in place by the answer it becomes and nothing interleaves -- and
 * `ScanStrip`'s live region is on a different destination, so there is never more than one on a screen.
 *
 * THE ONLY ITEMS IT EVER CHIPS ARE `turn.items` (must-run MA3). It does not read the answer text, it does not
 * look for ids in it, and it has no way to reach an item the API did not cite: every id in that list is one
 * the server hydrated from its own candidate set, which is one this caller may read. A chip built from a
 * string found in prose would be a link to an item this person may not be allowed to open, with a raw uuid
 * for a label.
 *
 * The body is a plain `Text`. Compose draws a `String` as characters, so an answer containing markup is those
 * characters and there is nothing to escape; the surfaces test pins it anyway, because the day somebody
 * reaches for an `AnnotatedString` parser to make item names bold is the day that stops being true.
 */
@Composable
fun Conversation(
    turns: List<AskTurn>,
    pending: String?,
    empty: Boolean,
    speakingTurnId: String?,
    onOpenItem: (String) -> Unit,
    onStopSpeaking: () -> Unit,
    modifier: Modifier = Modifier,
    cards: Map<String, ProposalCardState> = emptyMap(),
    proposalActions: ((String) -> ProposalCardActions)? = null,
) {
    if (empty) {
        Box(modifier.padding(GUTTER_DP.dp), contentAlignment = Alignment.TopCenter) {
            EmptyState(
                title = AiCopy.ASK_EMPTY_TITLE,
                body = AiCopy.ASK_EMPTY,
                modifier = Modifier.testTag(Tags.ASK_EMPTY),
            )
        }
        return
    }
    LazyColumn(
        modifier =
            modifier
                .semantics { liveRegion = LiveRegionMode.Polite }
                .testTag(Tags.ASK_LOG),
        contentPadding = PaddingValues(GUTTER_DP.dp),
        verticalArrangement = Arrangement.spacedBy(GUTTER_DP.dp),
    ) {
        items(turns, key = { it.id }) { turn ->
            // One root per lazy item: the answer and, under it, what it proposes to change.
            Column {
                TurnView(
                    turn = turn,
                    speaking = turn.id == speakingTurnId,
                    onOpenItem = onOpenItem,
                    onStopSpeaking = onStopSpeaking,
                )
                val view = turn.proposal
                if (view != null && proposalActions != null) {
                    // When the card was drawn: Undo is offered until `undo_until`, as of then (the web's rule).
                    val now = remember(view) { Clock.System.now() }
                    ProposalCard(
                        view = view,
                        card = cards[turn.id] ?: ProposalCardState(),
                        now = now,
                        actions = proposalActions(turn.id),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
        pending?.let { question ->
            item(key = PENDING_KEY) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    TurnLabel(AiCopy.TURN_YOU)
                    Text(question, style = MaterialTheme.typography.body)
                    TurnLabel(AiCopy.TURN_TALDRO)
                    Text(
                        AiCopy.ASK_THINKING,
                        Modifier.testTag(Tags.ASK_PENDING),
                        style = MaterialTheme.typography.body,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TurnView(
    turn: AskTurn,
    speaking: Boolean,
    onOpenItem: (String) -> Unit,
    onStopSpeaking: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TurnLabel(if (turn.role == TurnRole.YOU) AiCopy.TURN_YOU else AiCopy.TURN_TALDRO)
        // The answer is a tap target ONLY while it is being spoken, and then it carries the word below that
        // says so. A clickable with no visible effect is a lie.
        Text(
            turn.body,
            if (speaking) Modifier.clickable(onClick = onStopSpeaking) else Modifier,
            style = MaterialTheme.typography.body,
        )
        if (speaking) {
            Text(
                VoiceCopy.SPEAK_TAP_TO_STOP,
                Modifier
                    .clickable(onClick = onStopSpeaking)
                    .heightIn(min = SECONDARY_TARGET_DP.dp)
                    .testTag(Tags.ASK_SPEAK_STOP),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (turn.items.isNotEmpty()) {
            FlowRow(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics { contentDescription = AiCopy.ANSWER_ITEMS_LABEL },
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                turn.items.forEach { item ->
                    // A chip is a real control with a word on it: the item's NAME, which the API sends
                    // precisely so that no client ever has to render an id to a person.
                    OutlinedButton(
                        onClick = { onOpenItem(item.id) },
                        shape = MaterialTheme.shapes.medium,
                        border = monoOutlineEdge(),
                        modifier = Modifier.heightIn(min = COMPACT_TARGET_DP.dp).testTag(Tags.askItem(item.id)),
                    ) {
                        Text(item.name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** The dimmed word over a turn: who said it. */
@Composable
private fun TurnLabel(label: String) {
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun QuestionBar(
    state: AskUiState,
    actions: AskActions,
    voice: VoiceState,
) {
    ThumbBar {
        state.notice?.let { line ->
            Text(line, Modifier.testTag(Tags.ASK_NOTICE), style = MaterialTheme.typography.body)
            Text(
                state.noticeCode.orEmpty(),
                Modifier.testTag(Tags.ASK_NOTICE_CODE),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.counter.text?.let { counter ->
            Text(
                counter,
                Modifier.testTag(Tags.ASK_COUNTER),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // The microphone's own line is a ROW OF THE BAR, not the field's `supportingText`: a tagged node
        // inside that slot measured as not displayed on the emulator, and every other line on this screen --
        // the notice, its code, the counter -- is already a row here.
        when {
            voice.listening ->
                Text(
                    VoiceCopy.MIC_LISTENING,
                    Modifier.testTag(Tags.ASK_LISTENING),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

            voice.micNotice != null ->
                Text(
                    voice.micNotice,
                    Modifier.testTag(Tags.ASK_MIC_NOTICE),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

            else -> Unit
        }
        OutlinedTextField(
            value = state.typed,
            onValueChange = actions.onTyped,
            // The example question as the box's visible text, as on the web (review r1, P3): with a floating label
            // Material shows the placeholder only once the box has focus, so an empty Ask read "Your question". The
            // label stays the field's accessible name.
            placeholder = { Text(AiCopy.ASK_PLACEHOLDER) },
            // No microphone at all where the phone cannot recognise speech on the device -- not a disabled
            // one, not one with a warning. See `SpeechRecogniser`'s KDoc for what decides that.
            trailingIcon =
                if (voice.micAvailable) {
                    {
                        IconButton(onClick = voice.onMic, modifier = Modifier.testTag(Tags.ASK_MIC)) {
                            Icon(
                                if (voice.listening) TaldroIcons.Close else TaldroIcons.Microphone,
                                contentDescription =
                                    if (voice.listening) VoiceCopy.MIC_CANCEL else VoiceCopy.MIC_ACTION,
                            )
                        }
                    }
                } else {
                    null
                },
            textStyle = MaterialTheme.typography.body,
            shape = MaterialTheme.shapes.medium,
            modifier =
                Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = AiCopy.ASK_LABEL }
                    .testTag(Tags.ASK_FIELD),
        )
        Button(
            onClick = actions.onSend,
            enabled = state.canSend,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().heightIn(min = PRIMARY_TARGET_DP.dp).testTag(Tags.ASK_SEND),
        ) {
            Text(state.sendLabel)
        }
        // Review #5: who answers, beside the send button, every time.
        AiDisclosure(generic = state.generic, tag = Tags.ASK_DISCLOSURE)
    }
}

/** The pending turn's `LazyColumn` key. A constant, because there is never more than one. */
private const val PENDING_KEY = "ask.pending"

private const val GUTTER_DP = 16

/** A secondary (outline) button's edge, docs/design/theme.md section 3: 1.5 dp of ink; disabled, ink at 12 %. */
@Composable
private fun monoOutlineEdge(enabled: Boolean = true): BorderStroke {
    val ink = MaterialTheme.colorScheme.onSurface
    return BorderStroke(MONO_EDGE_DP.dp, if (enabled) ink else ink.copy(alpha = MONO_EDGE_DISABLED_ALPHA))
}

private const val MONO_EDGE_DP = 1.5f
private const val MONO_EDGE_DISABLED_ALPHA = 0.12f
