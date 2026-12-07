package dev.focusdown.app.ui.home

import androidx.compose.runtime.LaunchedEffect
import dev.focusdown.app.ui.components.pomodoroLengths
import androidx.compose.material.icons.filled.ExpandMore
import dev.focusdown.app.ui.components.PomodoroPresetDialog
import dev.focusdown.app.ui.components.PomodoroPresetSheet
import dev.focusdown.app.ui.components.PomodoroTimeline
import androidx.compose.foundation.border
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.CompositionLocalProvider
import dev.focusdown.app.domain.engine.PomodoroState
import dev.focusdown.app.domain.engine.PomodoroStage
import dev.focusdown.app.domain.engine.PomodoroPlan
import dev.focusdown.app.ui.components.milestoneTitle
import dev.focusdown.app.domain.stats.Milestone
import androidx.compose.material.icons.filled.EmojiEvents
import androidx.compose.material.icons.filled.Flag
import dev.focusdown.app.ui.components.formatDurationShort
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.background
import androidx.compose.animation.core.animateFloatAsState
import android.content.Intent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AllInclusive
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MoreTime
import androidx.compose.material.icons.outlined.DoNotDisturbOn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Icon
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.width
import dev.focusdown.app.ui.components.autoFocus
import dev.focusdown.app.ui.components.selectedAll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.focusdown.app.R
import dev.focusdown.app.ui.components.displayLabel
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.focusdown.app.domain.model.SessionCategory
import dev.focusdown.app.domain.engine.FocusTimerEngine
import dev.focusdown.app.domain.model.TimerPhase
import dev.focusdown.app.ui.components.FocusRing
import dev.focusdown.app.ui.components.PhoneFlip
import dev.focusdown.app.ui.components.ScreenTitle
import android.text.format.DateFormat
import java.util.Date
import dev.focusdown.app.ui.components.spotlightTarget
import dev.focusdown.app.ui.components.SpotlightAction
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import dev.focusdown.app.ui.components.HoldToConfirmButton
import androidx.compose.runtime.produceState
import kotlinx.coroutines.delay

@Composable
fun HomeRoute(
    modifier: Modifier = Modifier,
    viewModel: HomeViewModel = viewModel(),
) {
    val phase by viewModel.phase.collectAsState()
    val overtimeEnabled by viewModel.overtimeEnabled.collectAsState()
    val dndEnabled by viewModel.dndEnabled.collectAsState()
    val noPauseEnabled by viewModel.noPauseEnabled.collectAsState()
    val pauseAllowed by viewModel.pauseAllowed.collectAsState()
    val selectedCategory by viewModel.selectedCategory.collectAsState()
    val categories by viewModel.categories.collectAsState()
    val presetMinutes by viewModel.presetMinutes.collectAsState()
    val isPractice by viewModel.isPractice.collectAsState()
    val todayGoal by viewModel.todayGoal.collectAsState()
    val goalReached by viewModel.goalReached.collectAsState()
    val milestonesReached by viewModel.milestonesReached.collectAsState()
    val pomodoro by viewModel.pomodoro.collectAsState()
    val pomodoroMode by viewModel.pomodoroMode.collectAsState()
    val pomodoroPlan by viewModel.pomodoroPlan.collectAsState()
    val pomodoroPresets by viewModel.pomodoroPresets.collectAsState()
    val settingsLoaded by viewModel.settingsLoaded.collectAsState()
    val askCategory by viewModel.askCategory.collectAsState()
    val endConfirmationRequested by viewModel.endConfirmationRequested.collectAsState()
    val startMissed by viewModel.startMissed.collectAsState()

    // The tour's Timer steps after the mode switch (quick picks, Freehand, the test drive) are
    // Countdown's, so it switches to Countdown and waits for the screen to follow.
    SpotlightAction("timer.countdown") {
        viewModel.setPomodoroMode(false)
        viewModel.pomodoroMode.first { !it }
        withFrameNanos { }
    }

    // Until this screen's settings have loaded, its switches would show their defaults
    // (Timer rather than Pomodoro, overtime off…) and then jump; it's only a moment.
    if (!settingsLoaded) return

    HomeScreen(
        modifier = modifier,
        phase = phase,
        overtimeEnabled = overtimeEnabled,
        dndEnabled = dndEnabled,
        noPauseEnabled = noPauseEnabled,
        selectedCategory = selectedCategory,
        categories = categories,
        presetMinutes = presetMinutes,
        onCategorySelected = viewModel::selectCategory,
        onOvertimeToggled = viewModel::setOvertimeEnabled,
        onDndToggled = viewModel::setDndEnabled,
        onNoPauseToggled = viewModel::setNoPauseEnabled,
        hasDndAccess = viewModel::hasDndAccess,
        dndAccessSettingsIntent = viewModel::dndAccessSettingsIntent,
        onPresetSelected = viewModel::startPreset,
        onFreehandSelected = viewModel::startFreehand,
        onGiveUp = viewModel::giveUp,
        onEndSession = viewModel::endSession,
        onPause = if (pauseAllowed) viewModel::pause else null,
        onResume = viewModel::resume,
        onDismissResult = viewModel::dismissResult,
        isPractice = isPractice,
        onCompletedCategoryChanged = viewModel::updateCompletedSessionCategory,
        onCompletedNotesChanged = viewModel::updateCompletedSessionNotes,
        onCompletedFocusChanged = viewModel::updateCompletedSessionFocus,
        todayGoal = todayGoal,
        goalReached = goalReached,
        milestonesReached = milestonesReached,
        pomodoro = pomodoro,
        pomodoroMode = pomodoroMode,
        pomodoroPlan = pomodoroPlan,
        pomodoroPresets = pomodoroPresets,
        onPomodoroModeChanged = viewModel::setPomodoroMode,
        onPomodoroPlanChanged = viewModel::updatePomodoroPlan,
        onStartPomodoro = viewModel::startPomodoro,
        onAddPomodoroPreset = viewModel::addPomodoroPreset,
        onSkipBreak = viewModel::skipBreak,
        onExtendBreak = viewModel::extendBreak,
        endConfirmationRequested = endConfirmationRequested,
        onEndConfirmationShown = viewModel::endConfirmationShown,
        onRetryRound = viewModel::retryRound,
        onEndPomodoro = viewModel::endPomodoro,
    )

    if (startMissed) {
        AlertDialog(
            onDismissRequest = viewModel::dismissStartMissed,
            title = { Text(stringResource(R.string.start_missed_title)) },
            text = { Text(stringResource(R.string.start_missed_body)) },
            confirmButton = { TextButton(onClick = viewModel::dismissStartMissed) { Text(stringResource(R.string.ok)) } },
        )
    }

    // A widget set to "Ask every time": its session starts once a category is picked.
    if (askCategory != null) {
        WidgetCategoryDialog(categories = categories, onPick = viewModel::startAskedWidget, onDismiss = viewModel::cancelAskedWidget)
    }
}

/** Which category a widget's session is for, asked before it starts; Start is enabled once one is picked. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WidgetCategoryDialog(categories: List<SessionCategory>, onPick: (SessionCategory) -> Unit, onDismiss: () -> Unit) {
    var picked by remember { mutableStateOf<SessionCategory?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.widget_category_ask_title)) },
        text = {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                categories.forEach { category ->
                    FilterChip(
                        selected = category == picked,
                        onClick = { picked = category },
                        label = { Text(category.displayLabel()) },
                        // A step above the dialog's own surface colour, so they stand out from it.
                        colors = FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest),
                        border = null,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { picked?.let(onPick) }, enabled = picked != null) { Text(stringResource(R.string.start)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun HomeScreen(
    modifier: Modifier,
    phase: TimerPhase,
    overtimeEnabled: Boolean,
    dndEnabled: Boolean,
    noPauseEnabled: Boolean,
    selectedCategory: SessionCategory,
    categories: List<SessionCategory>,
    presetMinutes: List<Int>,
    onCategorySelected: (SessionCategory) -> Unit,
    onOvertimeToggled: (Boolean) -> Unit,
    onDndToggled: (Boolean) -> Unit,
    onNoPauseToggled: (Boolean) -> Unit,
    hasDndAccess: () -> Boolean,
    dndAccessSettingsIntent: () -> Intent,
    onPresetSelected: (Int) -> Unit,
    onFreehandSelected: () -> Unit,
    onGiveUp: () -> Unit,
    onEndSession: () -> Unit,
    /** `null` in No pause mode: there's no Pause button. */
    onPause: (() -> Unit)?,
    onResume: () -> Unit,
    onDismissResult: () -> Unit,
    isPractice: Boolean,
    onCompletedCategoryChanged: (SessionCategory) -> Unit,
    onCompletedNotesChanged: (String) -> Unit,
    onCompletedFocusChanged: (Long, Int) -> Unit,
    todayGoal: GoalProgress?,
    goalReached: Boolean,
    milestonesReached: List<Milestone>,
    /** The running Pomodoro, `null` outside one. */
    pomodoro: PomodoroState?,
    pomodoroMode: Boolean,
    pomodoroPlan: PomodoroPlan,
    pomodoroPresets: List<PomodoroPlan>,
    onPomodoroModeChanged: (Boolean) -> Unit,
    onPomodoroPlanChanged: ((PomodoroPlan) -> PomodoroPlan) -> Unit,
    onStartPomodoro: () -> Unit,
    onAddPomodoroPreset: (PomodoroPlan) -> Unit,
    onSkipBreak: () -> Unit,
    onExtendBreak: () -> Unit,
    endConfirmationRequested: Boolean,
    onEndConfirmationShown: () -> Unit,
    onRetryRound: () -> Unit,
    onEndPomodoro: () -> Unit,
) {
    // Failed/Completed aren't full screens of their own — the setup screen underneath is
    // always this, so a session ending doesn't feel like hitting a dead end; a dialog just
    // floats on top of it until dismissed.
    val setupContent: @Composable () -> Unit = {
        SetupContent(
            overtimeEnabled = overtimeEnabled,
            dndEnabled = dndEnabled,
            noPauseEnabled = noPauseEnabled,
            selectedCategory = selectedCategory,
            categories = categories,
            presetMinutes = presetMinutes,
            onCategorySelected = onCategorySelected,
            onOvertimeToggled = onOvertimeToggled,
            onDndToggled = onDndToggled,
            onNoPauseToggled = onNoPauseToggled,
            hasDndAccess = hasDndAccess,
            dndAccessSettingsIntent = dndAccessSettingsIntent,
            onPresetSelected = onPresetSelected,
            onFreehandSelected = onFreehandSelected,
            todayGoal = todayGoal,
            pomodoroMode = pomodoroMode,
            pomodoroPlan = pomodoroPlan,
            pomodoroPresets = pomodoroPresets,
            onPomodoroModeChanged = onPomodoroModeChanged,
            onPomodoroPlanChanged = onPomodoroPlanChanged,
            onStartPomodoro = onStartPomodoro,
            onAddPomodoroPreset = onAddPomodoroPreset,
        )
    }

    // A Pomodoro's breaks and ends are its own; during a round the usual screens show, with
    // the round above them.
    val pomodoroScreen: (@Composable () -> Unit)? = when (pomodoro?.stage) {
        PomodoroStage.BREAK -> { { BreakContent(pomodoro, onSkip = onSkipBreak, onExtend = onExtendBreak, onEnd = onEndPomodoro) } }
        PomodoroStage.ROUND_FAILED -> { { setupContent(); RoundFailedDialog(onRetry = onRetryRound, onEnd = onEndPomodoro) } }
        PomodoroStage.DONE -> { { setupContent(); PomodoroDoneDialog(pomodoro, goalReached, milestonesReached, onDismiss = onEndPomodoro) } }
        // Between a round finishing and its break starting.
        PomodoroStage.FOCUS -> if (phase is TimerPhase.Completed || phase is TimerPhase.Failed) { { setupContent() } } else null
        null -> null
    }

    Box(modifier = modifier.fillMaxSize()) {
      if (pomodoroScreen != null) {
        pomodoroScreen()
      } else CompositionLocalProvider(LocalPomodoroRound provides pomodoro) {
        when (phase) {
            is TimerPhase.Idle -> setupContent()

            is TimerPhase.WaitingToStart -> if (phase.isResuming) {
                SessionContent(
                    state = SessionUiState.Resuming(phase.secondsLeft),
                    onPause = onPause,
                    onResume = onResume,
                    onGiveUp = onGiveUp,
                    onEndSession = onEndSession,
                    confirmRequested = endConfirmationRequested,
                    onConfirmShown = onEndConfirmationShown,
                )
            } else {
                WaitingToStartContent(secondsLeft = phase.secondsLeft, untimed = phase.untimed, onCancel = onGiveUp)
            }

            is TimerPhase.Running -> SessionContent(
                state = SessionUiState.Running(phase.elapsedSeconds, phase.targetSeconds, phase.canFail, phase.isFaceDown),
                onPause = onPause,
                onResume = onResume,
                onGiveUp = onGiveUp,
                onEndSession = onEndSession,
                confirmRequested = endConfirmationRequested,
                onConfirmShown = onEndConfirmationShown,
            )

            is TimerPhase.GracePeriod -> SessionContent(
                state = SessionUiState.Grace(phase.elapsedSeconds, phase.targetSeconds, phase.graceSecondsLeft),
                onPause = onPause,
                onResume = onResume,
                onGiveUp = onGiveUp,
                onEndSession = onEndSession,
                confirmRequested = endConfirmationRequested,
                onConfirmShown = onEndConfirmationShown,
            )

            is TimerPhase.Paused -> SessionContent(
                state = SessionUiState.Paused(phase.elapsedSeconds, phase.targetSeconds, phase.canFail),
                onPause = onPause,
                onResume = onResume,
                onGiveUp = onGiveUp,
                onEndSession = onEndSession,
                confirmRequested = endConfirmationRequested,
                onConfirmShown = onEndConfirmationShown,
            )

            // The onboarding test drive has no result dialogs — the tour picks up from here.
            is TimerPhase.Failed -> {
                setupContent()
                if (!isPractice) SessionFailedDialog(onDismiss = onDismissResult)
            }

            is TimerPhase.Completed -> {
                setupContent()
                if (!isPractice) SessionCompleteDialog(
                    key = phase.result,
                    focusedSeconds = phase.result.focusedSeconds,
                    pickupCount = phase.result.pickupCount,
                    initialCategory = phase.result.category,
                    categories = categories,
                    onCategorySelected = onCompletedCategoryChanged,
                    onNotesChanged = onCompletedNotesChanged,
                    onFocusChanged = onCompletedFocusChanged,
                    onDismiss = onDismissResult,
                    goalReached = goalReached,
                    milestones = milestonesReached,
                )
            }
        }
      }
    }
}

/**
 * Duration + category + overtime/DND are all just local picks until "Start" is tapped —
 * nothing here calls into the engine on its own, except Freehand, which starts immediately
 * (it has no target to configure, so there's nothing for Start to gate).
 *
 * Layout, top to bottom: title, then the duration ring + "ends at" (the hero element,
 * pinned near the top), then Overtime/DND below it with room to breathe, then flexible
 * space, then the bottom cluster — duration chips, categories, Start/Freehand — each
 * separated enough to read as its own group rather than one continuous block.
 */
@Composable
internal fun SetupContent(
    overtimeEnabled: Boolean,
    dndEnabled: Boolean,
    noPauseEnabled: Boolean,
    selectedCategory: SessionCategory,
    categories: List<SessionCategory>,
    presetMinutes: List<Int>,
    onCategorySelected: (SessionCategory) -> Unit,
    onOvertimeToggled: (Boolean) -> Unit,
    onDndToggled: (Boolean) -> Unit,
    onNoPauseToggled: (Boolean) -> Unit,
    hasDndAccess: () -> Boolean,
    dndAccessSettingsIntent: () -> Intent,
    onPresetSelected: (Int) -> Unit,
    onFreehandSelected: () -> Unit,
    /** Shown at the top in portrait; `null` leaves it out. */
    title: String? = stringResource(R.string.tab_timer),
    initialMinutes: Int? = presetMinutes.firstOrNull(),
    /** The Quick Settings tile's sheet only starts timed sessions, so it hides Freehand. */
    showFreehand: Boolean = true,
    /** Shown as a bar between the session options and the presets; `null` without a goal today. */
    todayGoal: GoalProgress? = null,
    /** Timer or Pomodoro; `null` leaves out the switch (the Quick Settings tile's sheet). */
    pomodoroMode: Boolean? = null,
    pomodoroPlan: PomodoroPlan = PomodoroPlan(),
    pomodoroPresets: List<PomodoroPlan> = PomodoroPlan.DEFAULT_PRESETS,
    onPomodoroModeChanged: (Boolean) -> Unit = {},
    onPomodoroPlanChanged: ((PomodoroPlan) -> PomodoroPlan) -> Unit = {},
    onStartPomodoro: () -> Unit = {},
    /** Adds a preset (from the presets sheet) and picks it. */
    onAddPomodoroPreset: (PomodoroPlan) -> Unit = {},
) {
    val pomodoroOn = pomodoroMode == true
    val context = LocalContext.current
    var showDndAccessDialog by rememberSaveable { mutableStateOf(false) }

    val handleDndToggle: (Boolean) -> Unit = { enabled ->
        if (enabled && !hasDndAccess()) {
            showDndAccessDialog = true
        } else {
            onDndToggled(enabled)
        }
    }

    var selectedMinutes by rememberSaveable { mutableStateOf(initialMinutes) }
    // Tapping the number in the ring sets a one-off duration that isn't saved as a preset.
    var showCustomDialog by rememberSaveable { mutableStateOf(false) }

    val endsAtLabel = if (pomodoroOn) {
        // The whole Pomodoro, breaks included.
        stringResource(R.string.ends_at, formatEndTime(pomodoroPlan.totalMinutes * 60L))
    } else {
        selectedMinutes?.let { stringResource(R.string.ends_at, formatEndTime(it * 60L)) }
            ?: stringResource(R.string.ends_at_unknown)
    }

    // Two rows of roughly equal width; presets are added/edited in Settings → Countdown.
    val splitIndex = (presetMinutes.size + 1) / 2
    val firstChipRow = presetMinutes.take(splitIndex)
    val secondChipRow = presetMinutes.drop(splitIndex)

    // Hero (ring + mode toggles) and controls (durations, categories, start) are laid out
    // top-to-bottom in portrait and side by side in landscape, where stacking them clips.
    val heroBlock: @Composable (Dp) -> Unit = { ringSize ->
        if (pomodoroMode != null) {
            PomodoroModeSwitch(pomodoroOn, onPomodoroModeChanged)
            Spacer(modifier = Modifier.height(16.dp))
        }
        DurationRing(
            selectedMinutes = if (pomodoroOn) pomodoroPlan.focusMinutes else selectedMinutes,
            endsAtLabel = endsAtLabel,
            ringSize = ringSize,
            // In Pomodoro the length comes from the preset, changed in the presets sheet.
            onEditDuration = { showCustomDialog = true },
        )

        Spacer(modifier = Modifier.height(20.dp))

        Row(
            modifier = Modifier.spotlightTarget("timer.modes"),
            horizontalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            // A Pomodoro round ends when its time is up, for the break: no overtime.
            if (!pomodoroOn) WithTooltip(
                tooltipText = stringResource(R.string.overtime_tooltip),
            ) {
                SlashToggleIconButton(
                    icon = Icons.Filled.MoreTime,
                    contentDescription = stringResource(R.string.overtime),
                    checked = overtimeEnabled,
                    onCheckedChange = onOvertimeToggled,
                )
            }

            WithTooltip(tooltipText = stringResource(R.string.dnd_tooltip)) {
                SlashToggleIconButton(
                    icon = Icons.Outlined.DoNotDisturbOn,
                    contentDescription = stringResource(R.string.dnd_toggle_description),
                    checked = dndEnabled,
                    onCheckedChange = handleDndToggle,
                )
            }

            // Shown as "pause on pickup": a plain pause icon while pausing is allowed, slashed
            // (= "no pause") once No pause mode is on, so the slash reads the right way round.
            WithTooltip(
                tooltipText = stringResource(R.string.pause_toggle_tooltip),
            ) {
                SlashToggleIconButton(
                    icon = Icons.Filled.Pause,
                    contentDescription = stringResource(if (noPauseEnabled) R.string.no_pause_toggle_on_description else R.string.pause_toggle_on_description),
                    checked = !noPauseEnabled,
                    onCheckedChange = { pauseAllowed -> onNoPauseToggled(!pauseAllowed) },
                )
            }
        }
    }

    val controlsBlock: @Composable (Dp) -> Unit = { groupGap ->
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .spotlightTarget("timer.presets"),
            // Each chip has invisible touch padding above and below it (8dp each), so the rows
            // overlap by that much: the visible gap then matches the 8dp between chips in a row.
            verticalArrangement = Arrangement.spacedBy((-8).dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (pomodoroOn) {
                PomodoroPlanPicker(
                    presets = pomodoroPresets,
                    plan = pomodoroPlan,
                    onPick = { preset -> onPomodoroPlanChanged { preset } },
                    onAdd = onAddPomodoroPreset,
                )
            } else {
                DurationChipRow(firstChipRow, selectedMinutes, onPresetTapped = { selectedMinutes = it })
                if (secondChipRow.isNotEmpty()) {
                    DurationChipRow(secondChipRow, selectedMinutes, onPresetTapped = { selectedMinutes = it })
                }
            }
        }

        Spacer(modifier = Modifier.height(groupGap))

        CategoryRow(
            categories = categories,
            selectedCategory = selectedCategory,
            onCategorySelected = onCategorySelected,
        )

        Spacer(modifier = Modifier.height(groupGap))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp)
                    .spotlightTarget("timer.start"),
            ) {
                WithTooltip(tooltipText = stringResource(if (pomodoroOn) R.string.pomodoro_start_tooltip else R.string.start_tooltip)) {
                    Button(
                        onClick = { if (pomodoroOn) onStartPomodoro() else selectedMinutes?.let(onPresetSelected) },
                        enabled = pomodoroOn || selectedMinutes != null,
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        Text(stringResource(R.string.start))
                    }
                }
            }

            if (showFreehand && !pomodoroOn) Box(
                modifier = Modifier
                    .size(56.dp)
                    .spotlightTarget("timer.freehand"),
            ) {
                WithTooltip(tooltipText = stringResource(R.string.freehand_tooltip)) {
                    Button(
                        onClick = onFreehandSelected,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Icon(Icons.Filled.AllInclusive, contentDescription = stringResource(R.string.freehand_description))
                    }
                }
            }
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val portraitRing = if (pomodoroMode != null) (maxHeight - 500.dp).coerceIn(180.dp, 250.dp) else 250.dp
        if (maxWidth > maxHeight) {
            val ringSize = (maxHeight - if (pomodoroMode != null) 150.dp else 90.dp).coerceIn(120.dp, 250.dp)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    heroBlock(ringSize)
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (todayGoal != null) {
                        GoalBar(todayGoal)
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    controlsBlock(12.dp)
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (title != null) {
                    ScreenTitle(title)
                    Spacer(modifier = Modifier.height(16.dp))
                }
                // The mode switch takes some room, so the ring gives way on short screens.
                heroBlock(portraitRing)
                Spacer(modifier = Modifier.weight(1f))
                // Midway between the session options and the presets.
                if (todayGoal != null) {
                    GoalBar(todayGoal)
                    Spacer(modifier = Modifier.weight(1f))
                }
                controlsBlock(24.dp)
            }
        }
    }

    if (showCustomDialog && pomodoroOn) {
        // A one-off Pomodoro: it becomes the current plan without being added to the presets.
        PomodoroPresetDialog(
            title = stringResource(R.string.pomodoro_custom),
            initial = pomodoroPlan,
            confirmLabel = stringResource(R.string.set),
            onDismiss = { showCustomDialog = false },
            onConfirm = { plan ->
                onPomodoroPlanChanged { plan }
                showCustomDialog = false
            },
        )
    } else if (showCustomDialog) {
        CustomDurationDialog(
            initialMinutes = selectedMinutes,
            title = stringResource(R.string.set_duration),
            confirmLabel = stringResource(R.string.set),
            onConfirm = { minutes ->
                selectedMinutes = minutes
                showCustomDialog = false
            },
            onDismiss = { showCustomDialog = false },
        )
    }

    if (showDndAccessDialog) {
        AlertDialog(
            onDismissRequest = { showDndAccessDialog = false },
            title = { Text(stringResource(R.string.dnd_access_title)) },
            text = {
                Text(stringResource(R.string.dnd_access_body))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDndAccessDialog = false
                        context.startActivity(dndAccessSettingsIntent())
                    },
                ) {
                    Text(stringResource(R.string.open_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = { showDndAccessDialog = false }) { Text(stringResource(R.string.not_now)) }
            },
        )
    }
}

/** A line on the result dialog for something this session achieved. */
@Composable
private fun ResultHighlight(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
        Spacer(modifier = Modifier.width(6.dp))
        Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
    }
}

/**
 * Today's progress toward the daily goal: a slim bar that fills from the left, the empty
 * part showing what's left. Long-press for the numbers.
 */
@Composable
private fun GoalBar(progress: GoalProgress, modifier: Modifier = Modifier) {
    val description = stringResource(R.string.goal_bar_description, formatDurationShort(progress.doneSeconds), formatDurationShort(progress.goalSeconds))
    val fraction by animateFloatAsState(progress.fraction, animationSpec = tween(600), label = "goalBar")
    WithTooltip(tooltipText = description, modifier = modifier) {
        Box(
            modifier = Modifier
                .width(220.dp)
                .height(8.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f))
                .semantics { contentDescription = description },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(fraction)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
            )
        }
    }
}

/** The hero ring: the chosen duration (as a share of an hour) with its computed end time. */
@Composable
private fun DurationRing(
    selectedMinutes: Int?,
    endsAtLabel: String,
    ringSize: Dp = 250.dp,
    /** `null`: the number can't be tapped to change it. */
    onEditDuration: (() -> Unit)?,
) {
    FocusRing(
        progress = ((selectedMinutes ?: 0) / 60f).coerceAtMost(1f),
        modifier = Modifier.size(ringSize),
        animate = true,
    ) {
        // Small rings (landscape) get smaller text so it stays inside the circle.
        val compact = ringSize < 220.dp
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // The number (and its unit) is the way to set a one-off, non-preset duration.
            Column(
                modifier = Modifier
                    .spotlightTarget("timer.duration")
                    .clip(RoundedCornerShape(20.dp))
                    .then(
                        if (onEditDuration != null) {
                            Modifier.clickable(onClickLabel = stringResource(R.string.set_custom_duration_action), onClick = onEditDuration)
                        } else {
                            Modifier
                        },
                    )
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = selectedMinutes?.toString() ?: "--",
                    style = if (compact) MaterialTheme.typography.displayMedium else MaterialTheme.typography.displayLarge,
                    fontWeight = FontWeight.Black,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = pluralStringResource(R.plurals.minutes_unit, selectedMinutes ?: 0),
                        style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    )
                    if (onEditDuration != null) Spacer(modifier = Modifier.width(4.dp))
                    if (onEditDuration != null) Icon(
                        Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(if (compact) 12.dp else 14.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(if (compact) 2.dp else 6.dp))
            Text(
                text = endsAtLabel,
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun DurationChipRow(
    presets: List<Int>,
    selectedMinutes: Int?,
    onPresetTapped: (Int) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    ) {
        presets.forEach { minutes ->
            WithTooltip(tooltipText = stringResource(R.string.ends_at, formatEndTime(minutes * 60L))) {
                FilterChip(
                    selected = selectedMinutes == minutes,
                    onClick = { onPresetTapped(minutes) },
                    label = { Text("$minutes") },
                    colors = filledChipColors(),
                    border = null,
                )
            }
        }
    }
}

/**
 * Chip colours for the Home screen's choices: unselected chips get a soft fill instead of an
 * outline (used with `border = null`), so they're the same solid shape as the selected one.
 */
@Composable
private fun filledChipColors(): SelectableChipColors =
    FilterChipDefaults.filterChipColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)

@Composable
private fun CategoryRow(
    categories: List<SessionCategory>,
    selectedCategory: SessionCategory,
    onCategorySelected: (SessionCategory) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .spotlightTarget("timer.categories")
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        categories.forEach { category ->
            WithTooltip(tooltipText = stringResource(R.string.log_as_tooltip, category.displayLabel())) {
                FilterChip(
                    selected = category.id == selectedCategory.id,
                    onClick = { onCategorySelected(category) },
                    label = { Text(category.displayLabel()) },
                    colors = filledChipColors(),
                    border = null,
                )
            }
        }
    }
}

/**
 * An icon button acting as a boolean toggle: the icon in the accent colour when [checked],
 * and the same icon in red with a small diagonal slash through it when not — used for Overtime and DND so their
 * on/off state reads at a glance without needing a separate label + Switch each.
 */
@Composable
private fun SlashToggleIconButton(
    icon: ImageVector,
    contentDescription: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Accent colour when on; red with a slash when off.
    val tint = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
    val haloColor = MaterialTheme.colorScheme.background

    IconToggleButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(imageVector = icon, contentDescription = contentDescription, tint = tint)
            if (!checked) {
                Canvas(modifier = Modifier.size(24.dp)) {
                    // Inset well short of the corners so the slash reads as a small mark
                    // over the glyph, not a bar spanning the whole touch target.
                    val inset = size.minDimension * 0.28f
                    // A background-coloured halo first, so the slash stays visible over
                    // filled glyphs (e.g. the lock) instead of vanishing into them.
                    drawLine(
                        color = haloColor,
                        start = Offset(inset, size.height - inset),
                        end = Offset(size.width - inset, inset),
                        strokeWidth = 5.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = tint,
                        start = Offset(inset, size.height - inset),
                        end = Offset(size.width - inset, inset),
                        strokeWidth = 1.8.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
            }
        }
    }
}

@Composable
private fun CustomDurationDialog(
    initialMinutes: Int?,
    title: String,
    confirmLabel: String,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    var field by remember { mutableStateOf(selectedAll(initialMinutes?.toString().orEmpty())) }
    val minutes = field.text.toIntOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = field,
                    onValueChange = { input -> field = input.copy(text = input.text.filter(Char::isDigit).take(3)) },
                    label = { Text(stringResource(R.string.minutes)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.autoFocus(),
                )
                Text(
                    text = if (minutes != null && minutes > 0) {
                        stringResource(R.string.ends_at, formatEndTime(minutes * 60L))
                    } else {
                        stringResource(R.string.enter_minutes_hint)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { minutes?.takeIf { it > 0 }?.let(onConfirm) },
                enabled = minutes != null && minutes > 0,
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

/** Full-width, 56dp bottom button — the same size and position as the in-session buttons. */
@Composable
private fun BottomActionButton(
    label: String,
    tooltipText: String,
    onClick: () -> Unit,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
    ) {
        WithTooltip(tooltipText = tooltipText) {
            Button(
                onClick = onClick,
                colors = colors,
                modifier = Modifier.fillMaxSize(),
            ) {
                Text(label)
            }
        }
    }
}

@Composable
private fun WaitingToStartContent(
    secondsLeft: Int,
    untimed: Boolean,
    onCancel: () -> Unit,
) {
    SessionLayout(
        portraitRingSize = 250.dp,
        ring = { size ->
            FocusRing(
                // Once the onboarding test's countdown runs out, the ring stays full while it insists on the flip.
                progress = if (untimed) 1f else secondsLeft / FocusTimerEngine.DEFAULT_STARTUP_GRACE_PERIOD_SECONDS.toFloat(),
                modifier = Modifier.size(size),
                animate = true,
            ) {
                if (untimed) {
                    // A phone that keeps flipping over: shows exactly what to do.
                    val flip = rememberInfiniteTransition(label = "insistFlip").animateFloat(
                        initialValue = 0f,
                        targetValue = 180f,
                        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
                        label = "insistFlipAngle",
                    )
                    PhoneFlip(angle = { flip.value }, modifier = Modifier.size(size / 2))
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("$secondsLeft", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Black)
                        Text(stringResource(R.string.seconds_unit), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        },
        message = {
            Text(
                text = when {
                    LocalPomodoroRound.current != null -> stringResource(R.string.pomodoro_flip_to_start)
                    untimed -> stringResource(R.string.flip_to_start_test)
                    else -> stringResource(R.string.flip_to_begin)
                },
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
        },
        actions = {
            BottomActionButton(
                label = stringResource(R.string.cancel),
                tooltipText = stringResource(R.string.cancel_before_start_tooltip),
                onClick = onCancel,
            )
        },
    )
}

/**
 * Shared frame for the waiting and in-session screens: ring, then message, then the action
 * buttons pinned to the bottom in portrait; ring on the left and message + actions on the
 * right in landscape, where a stacked layout doesn't fit.
 */
@Composable
private fun SessionLayout(
    portraitRingSize: Dp,
    ring: @Composable (Dp) -> Unit,
    message: @Composable () -> Unit,
    actions: @Composable () -> Unit,
) {
    val round = LocalPomodoroRound.current
    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        if (maxWidth > maxHeight) {
            val ringSize = (maxHeight - 48.dp).coerceIn(140.dp, portraitRingSize)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) { ring(ringSize) }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (round != null) {
                        RoundProgress(round)
                        Spacer(modifier = Modifier.height(16.dp))
                    }
                    message()
                    Spacer(modifier = Modifier.height(24.dp))
                    actions()
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ScreenTitle(stringResource(R.string.tab_timer))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (round != null) {
                        RoundProgress(round)
                        Spacer(modifier = Modifier.height(24.dp))
                    }
                    ring(portraitRingSize)
                    Spacer(modifier = Modifier.height(32.dp))
                    message()
                }
                actions()
            }
        }
    }
}

/** Everything the in-session screen can be showing, flattened from the engine's phases. */
private sealed interface SessionUiState {
    val elapsedSeconds: Long
    val targetSeconds: Long?
    val canFail: Boolean

    data class Running(
        override val elapsedSeconds: Long,
        override val targetSeconds: Long?,
        override val canFail: Boolean,
        val isFaceDown: Boolean,
    ) : SessionUiState

    data class Grace(
        override val elapsedSeconds: Long,
        override val targetSeconds: Long?,
        val secondsLeft: Int,
    ) : SessionUiState {
        override val canFail: Boolean get() = true
    }

    data class Paused(
        override val elapsedSeconds: Long,
        override val targetSeconds: Long?,
        override val canFail: Boolean,
    ) : SessionUiState

    /** Resume was tapped; waiting for the phone to go face down again. */
    data class Resuming(val secondsLeft: Int) : SessionUiState {
        override val elapsedSeconds: Long get() = 0
        override val targetSeconds: Long? get() = null
        override val canFail: Boolean get() = true
    }
}

/**
 * The in-session screen: one ring whose colour and content follow the state (running,
 * overtime, grace countdown, paused, resuming), with Pause/Resume beside Give Up/End Session
 * in a fixed bottom row so the buttons never jump around between states.
 */
@Composable
private fun SessionContent(
    state: SessionUiState,
    /** `null` in No pause mode: there's no Pause button. */
    onPause: (() -> Unit)?,
    onResume: () -> Unit,
    onGiveUp: () -> Unit,
    onEndSession: () -> Unit,
    /** On the lock screen, ending the session either way needs a held confirmation. */
    lockScreen: Boolean = false,
    /** The notification's Give up / End was tapped: ask to confirm it, as the button here would. */
    confirmRequested: Boolean = false,
    onConfirmShown: () -> Unit = {},
) {
    var showGiveUpConfirmation by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(confirmRequested) {
        if (confirmRequested) {
            showGiveUpConfirmation = true
            onConfirmShown()
        }
    }
    // Resuming doesn't carry the session's own numbers — keep showing the last known ones.
    var lastElapsed by remember { mutableStateOf(0L) }
    var lastTarget by remember { mutableStateOf<Long?>(null) }
    var lastCanFail by remember { mutableStateOf(true) }
    if (state !is SessionUiState.Resuming) {
        lastElapsed = state.elapsedSeconds
        lastTarget = state.targetSeconds
        lastCanFail = state.canFail
    }
    val elapsed = lastElapsed
    val target = lastTarget
    val canFail = lastCanFail
    val inOvertime = target != null && elapsed >= target

    val colors = MaterialTheme.colorScheme
    val ringColor = when (state) {
        is SessionUiState.Grace -> colors.error
        is SessionUiState.Paused, is SessionUiState.Resuming -> colors.outline
        is SessionUiState.Running -> if (inOvertime) colors.tertiary else colors.primary
    }
    val ringProgress = when (state) {
        is SessionUiState.Grace -> state.secondsLeft / FocusTimerEngine.DEFAULT_GRACE_PERIOD_SECONDS.toFloat()
        is SessionUiState.Resuming -> state.secondsLeft / FocusTimerEngine.DEFAULT_STARTUP_GRACE_PERIOD_SECONDS.toFloat()
        else -> when {
            target == null -> (elapsed % 3600) / 3600f
            inOvertime -> 1f
            else -> elapsed / target.toFloat()
        }
    }

    val (bigText, smallText) = when (state) {
        // The countdown to put it back; "Ends at" goes under it in the ring (endsAtInRing).
        is SessionUiState.Grace -> "${state.secondsLeft}" to null
        is SessionUiState.Resuming -> "${state.secondsLeft}" to stringResource(R.string.flip_to_resume)
        else -> when {
            target == null -> formatStopwatch(elapsed) to stringResource(R.string.elapsed)
            inOvertime -> "+" + formatStopwatch(elapsed - target) to stringResource(R.string.overtime_lower)
            else -> formatStopwatch(target - elapsed) to stringResource(R.string.remaining)
        }
    }

    val (headline, detail) = when (state) {
        is SessionUiState.Grace -> stringResource(R.string.keep_focusing) to stringResource(R.string.put_back_down_to_resume)
        is SessionUiState.Paused -> stringResource(R.string.paused) to stringResource(R.string.paused_detail)
        is SessionUiState.Resuming -> stringResource(R.string.resuming) to stringResource(R.string.resuming_detail)
        is SessionUiState.Running -> when {
            !state.isFaceDown -> stringResource(R.string.phone_lifted) to stringResource(R.string.phone_lifted_detail)
            target == null -> stringResource(R.string.freehand) to stringResource(R.string.pickup_ends_session)
            inOvertime -> stringResource(R.string.overtime) to stringResource(R.string.pickup_ends_session)
            else -> stringResource(R.string.timer_in_progress) to null
        }
    }

    // "Ends at" is now + the focus time still left. The clock only counts face-down
    // time, so every pickup and pause pushes it later by exactly that long; it's recalculated
    // every second so it keeps moving while the clock is frozen (picked up, paused).
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(1_000L - System.currentTimeMillis() % 1_000L)
            value = System.currentTimeMillis()
        }
    }
    val timeFormat = DateFormat.getTimeFormat(LocalContext.current)
    // Only shown while the phone is picked up mid-session — the one time it's needed.
    val pickedUp = when (state) {
        is SessionUiState.Grace, is SessionUiState.Paused -> true
        is SessionUiState.Running -> !state.isFaceDown
        is SessionUiState.Resuming -> false
    }
    // In the ring while picked up or paused; below it when lifted in no-pause mode.
    val endsAtInRing = state is SessionUiState.Grace || state is SessionUiState.Paused
    val endsAt = if (pickedUp && target != null && !inOvertime) {
        stringResource(R.string.ends_at, timeFormat.format(Date(now + (target - elapsed) * 1_000L)))
    } else {
        null
    }

    SessionLayout(
        portraitRingSize = 270.dp,
        ring = { size ->
            FocusRing(
                progress = ringProgress,
                color = ringColor,
                trackColor = ringColor.copy(alpha = 0.25f),
                animate = state is SessionUiState.Running || state is SessionUiState.Grace,
                modifier = Modifier.size(size),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = bigText,
                        style = if (bigText.length > 5) MaterialTheme.typography.displayMedium else MaterialTheme.typography.displayLarge,
                        fontWeight = FontWeight.Black,
                    )
                    if (smallText != null) Text(smallText, style = MaterialTheme.typography.titleMedium)
                    if (endsAtInRing && endsAt != null) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            endsAt,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        },
        message = {
            Text(headline, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            if (detail != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            if (endsAt != null && !endsAtInRing) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = endsAt,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                )
            }
        },
        actions = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val isPaused = state is SessionUiState.Paused
                // No pause mode leaves the button out; Give up / End then fills the row.
                // Paused always shows Resume (e.g. after a call), even in No pause mode.
                if (onPause != null || isPaused) Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                ) {
                    WithTooltip(
                        tooltipText = when (state) {
                            is SessionUiState.Paused -> stringResource(R.string.resume_tooltip)
                            is SessionUiState.Resuming -> stringResource(R.string.stay_paused)
                            else -> stringResource(R.string.pause_tooltip)
                        },
                    ) {
                        Button(
                            onClick = if (isPaused) onResume else onPause ?: {},
                            modifier = Modifier.fillMaxSize(),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ),
                        ) {
                            Icon(
                                imageVector = if (isPaused) Icons.Filled.PlayArrow else Icons.Filled.Pause,
                                contentDescription = null,
                            )
                            Spacer(modifier = Modifier.size(8.dp))
                            Text(
                                when (state) {
                                    is SessionUiState.Paused -> stringResource(R.string.resume)
                                    is SessionUiState.Resuming -> stringResource(R.string.stay_paused)
                                    else -> stringResource(R.string.pause)
                                },
                            )
                        }
                    }
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(56.dp),
                ) {
                    WithTooltip(
                        tooltipText = if (canFail) {
                            stringResource(R.string.give_up_tooltip)
                        } else {
                            stringResource(R.string.end_session_tooltip)
                        },
                    ) {
                        Button(
                            onClick = if (canFail || lockScreen) {
                                { showGiveUpConfirmation = true }
                            } else {
                                onEndSession
                            },
                            modifier = Modifier.fillMaxSize(),
                            colors = if (canFail) {
                                ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                )
                            } else {
                                ButtonDefaults.buttonColors()
                            },
                        ) {
                            Text(stringResource(if (canFail) R.string.give_up else R.string.end_session))
                        }
                    }
                }
            }
        },
    )

    if (showGiveUpConfirmation && (canFail || lockScreen)) {
        // Giving up always takes a hold, so it can't happen on an impulse or a stray tap: a
        // phone in a pocket can tap twice, but it can't hold a button down for over a second.
        // On the lock screen, ending a session that can't fail takes a hold too.
        AlertDialog(
            onDismissRequest = { showGiveUpConfirmation = false },
            title = { Text(stringResource(if (canFail) R.string.give_up_title else R.string.end_session_title)) },
            text = { Text(stringResource(if (canFail) R.string.give_up_body else R.string.end_session_body)) },
            confirmButton = {
                HoldToConfirmButton(
                    label = stringResource(if (canFail) R.string.hold_to_give_up else R.string.hold_to_end),
                    color = if (canFail) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                    onColor = if (canFail) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
                    onConfirmed = {
                        showGiveUpConfirmation = false
                        if (canFail) onGiveUp() else onEndSession()
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { showGiveUpConfirmation = false }) { Text(stringResource(R.string.keep_going)) }
            },
        )
    } else if (showGiveUpConfirmation) {
        // Ending (past the target, or Freehand) in the app is only asked about when it comes
        // from the notification, and a tap is enough.
        AlertDialog(
            onDismissRequest = { showGiveUpConfirmation = false },
            title = { Text(stringResource(if (canFail) R.string.give_up_title else R.string.end_session_title)) },
            text = { Text(stringResource(if (canFail) R.string.give_up_body else R.string.end_session_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showGiveUpConfirmation = false
                        if (canFail) onGiveUp() else onEndSession()
                    },
                ) {
                    Text(stringResource(if (canFail) R.string.give_up else R.string.end_session))
                }
            },
            dismissButton = {
                TextButton(onClick = { showGiveUpConfirmation = false }) { Text(stringResource(R.string.keep_going)) }
            },
        )
    }
}

/** The in-session view for the lock-screen timer: the same screen, with held confirmations. */
@Composable
internal fun LockScreenSession(
    phase: TimerPhase,
    /** `null` in No pause mode: there's no Pause button. */
    onPause: (() -> Unit)?,
    onResume: () -> Unit,
    onGiveUp: () -> Unit,
    onEndSession: () -> Unit,
) {
    val state = when (phase) {
        is TimerPhase.Running -> SessionUiState.Running(phase.elapsedSeconds, phase.targetSeconds, phase.canFail, phase.isFaceDown)
        is TimerPhase.GracePeriod -> SessionUiState.Grace(phase.elapsedSeconds, phase.targetSeconds, phase.graceSecondsLeft)
        is TimerPhase.Paused -> SessionUiState.Paused(phase.elapsedSeconds, phase.targetSeconds, phase.canFail)
        is TimerPhase.WaitingToStart -> SessionUiState.Resuming(phase.secondsLeft)
        else -> return
    }
    SessionContent(state, onPause, onResume, onGiveUp, onEndSession, lockScreen = true)
}

@Composable
private fun SessionFailedDialog(onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.session_failed), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    stringResource(R.string.session_failed_body),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                ) {
                    Text(stringResource(R.string.done))
                }
            }
        }
    }
}

/**
 * The session-complete dialog: three stat blocks up top (focused time, pickups, category —
 * each with a bold value over a muted label so they read as distinct facts at a glance,
 * not one run-on sentence), then the actual editable category picker and an optional notes
 * field below. Category taps and notes edits are pushed up to the ViewModel immediately —
 * there's no separate "Save" step for either.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SessionCompleteDialog(
    /** Which session this is, so picks and notes reset for the next one. */
    key: Any,
    focusedSeconds: Long,
    pickupCount: Int,
    initialCategory: SessionCategory,
    categories: List<SessionCategory>,
    onCategorySelected: (SessionCategory) -> Unit,
    onNotesChanged: (String) -> Unit,
    onFocusChanged: (Long, Int) -> Unit,
    onDismiss: () -> Unit,
    /** This session took the day past its goal. */
    goalReached: Boolean = false,
    /** Milestones this session reached. */
    milestones: List<Milestone> = emptyList(),
) {
    var selectedCategory by remember(key) { mutableStateOf(initialCategory) }
    var notes by remember(key) { mutableStateOf("") }
    var minutesText by remember(key) { mutableStateOf((focusedSeconds / 60).toString()) }
    var pickupsText by remember(key) { mutableStateOf(pickupCount.toString()) }
    fun pushFocus() {
        val m = minutesText.toLongOrNull() ?: return
        val p = pickupsText.toIntOrNull() ?: return
        // Untouched minutes keep their exact seconds.
        val secs = if (m == focusedSeconds / 60) focusedSeconds else m * 60
        onFocusChanged(secs, p)
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxWidth(),
            ) {
                Text(stringResource(R.string.nice_work), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (goalReached) {
                    Spacer(modifier = Modifier.height(4.dp))
                    ResultHighlight(Icons.Filled.Flag, stringResource(R.string.goal_reached))
                }
                milestones.forEach { milestone ->
                    Spacer(modifier = Modifier.height(4.dp))
                    ResultHighlight(Icons.Filled.EmojiEvents, stringResource(R.string.milestone_reached, milestoneTitle(milestone)))
                }

                Spacer(modifier = Modifier.height(20.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    StatBlock(value = selectedCategory.displayLabel(), label = stringResource(R.string.category))
                }

                Spacer(modifier = Modifier.height(16.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = minutesText,
                        onValueChange = { v ->
                            minutesText = v.filter(Char::isDigit).take(4)
                            pushFocus()
                        },
                        label = { Text(stringResource(R.string.focused)) },
                        suffix = { Text("min") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedTextField(
                        value = pickupsText,
                        onValueChange = { v ->
                            pickupsText = v.filter(Char::isDigit).take(3)
                            pushFocus()
                        },
                        label = { Text(pluralStringResource(R.plurals.pickups_label, pickupsText.toIntOrNull() ?: 0)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                }

                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    stringResource(R.string.category),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    categories.forEach { category ->
                        FilterChip(
                            selected = category == selectedCategory,
                            onClick = {
                                selectedCategory = category
                                onCategorySelected(category)
                            },
                            label = { Text(category.label) },
                            colors = filledChipColors(),
                            border = null,
                        )
                    }
                }

                Spacer(modifier = Modifier.height(20.dp))

                OutlinedTextField(
                    value = notes,
                    onValueChange = {
                        notes = it
                        onNotesChanged(it)
                    },
                    label = { Text(stringResource(R.string.notes_optional)) },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                )

                Spacer(modifier = Modifier.height(24.dp))

                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                ) {
                    Text(stringResource(R.string.done))
                }
            }
        }
    }
}

/** A single stat with a bold, prominent value over a smaller muted label. */
@Composable
private fun StatBlock(value: String, label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** "25m 30s" style — used in the completion dialog's stat block. */
@Composable
private fun formatDurationLong(totalSeconds: Long): String {
    val minutes = (totalSeconds / 60).toInt()
    val seconds = (totalSeconds % 60).toInt()
    return if (minutes > 0) {
        stringResource(R.string.duration_m_s, minutes, seconds)
    } else {
        stringResource(R.string.duration_s, seconds)
    }
}

/** mm:ss stopwatch display for the active session. */
private fun formatStopwatch(totalSeconds: Long): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
}

/**
 * Wall-clock time-of-day [secondsFromNow] seconds from now, e.g. "3:45 PM" — in the app's
 * language and following the phone's 12/24-hour setting.
 */
@Composable
private fun formatEndTime(secondsFromNow: Long): String {
    val endMillis = System.currentTimeMillis() + secondsFromNow.coerceAtLeast(0) * 1_000L
    return DateFormat.getTimeFormat(LocalContext.current).format(Date(endMillis))
}

// ---- Pomodoro -------------------------------------------------------------------------------

/** The Pomodoro under way, for the in-session screens to show which round it is; `null` outside one. */
private val LocalPomodoroRound = compositionLocalOf<PomodoroState?> { null }

@Composable
private fun PomodoroModeSwitch(pomodoroOn: Boolean, onChange: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.width(260.dp).spotlightTarget("timer.pomodoro")) {
        listOf(false, true).forEachIndexed { index, pomodoro ->
            SegmentedButton(
                selected = pomodoroOn == pomodoro,
                onClick = { onChange(pomodoro) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = 2),
            ) {
                Text(stringResource(if (pomodoro) R.string.pomodoro else R.string.mode_timer))
            }
        }
    }
}

/**
 * The picked Pomodoro, drawn to scale with its minutes and described underneath; a tap opens
 * every preset to choose from.
 */
@Composable
private fun PomodoroPlanPicker(
    presets: List<PomodoroPlan>,
    plan: PomodoroPlan,
    onPick: (PomodoroPlan) -> Unit,
    onAdd: (PomodoroPlan) -> Unit,
) {
    var showSheet by rememberSaveable { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        // Tapping a block shows its length; the words under it open the presets.
        PomodoroTimeline(plan, labels = false, barHeight = 10.dp, tapForTimes = true)
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = stringResource(R.string.pomodoro_change_preset)) { showSheet = true }
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(pomodoroLengths(plan), style = MaterialTheme.typography.titleSmall, textAlign = TextAlign.Center, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.ExpandMore, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
    if (showSheet) {
        PomodoroPresetSheet(
            presets = presets,
            selected = plan,
            onPick = { onPick(it); showSheet = false },
            onAdd = { onAdd(it); showSheet = false },
            onDismiss = { showSheet = false },
        )
    }
}

/** "Round 2 of 4" over a dot per round: done ones filled, the current one ringed. */
@Composable
private fun RoundProgress(state: PomodoroState) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            stringResource(R.string.pomodoro_round_of, state.round, state.plan.rounds),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val primary = MaterialTheme.colorScheme.primary
            repeat(state.plan.rounds) { index ->
                val done = index < state.roundsCompleted
                val current = index == state.round - 1 && state.stage == PomodoroStage.FOCUS
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(if (done) primary else primary.copy(alpha = 0.25f))
                        .then(if (current) Modifier.border(2.dp, primary, CircleShape) else Modifier),
                )
            }
        }
    }
}

/** Between rounds: the break counting down, with the phone free to use. */
@Composable
private fun BreakContent(state: PomodoroState, onSkip: () -> Unit, onExtend: () -> Unit, onEnd: () -> Unit) {
    val color = MaterialTheme.colorScheme.tertiary
    SessionLayout(
        portraitRingSize = 270.dp,
        ring = { size ->
            FocusRing(
                progress = if (state.breakSeconds > 0) state.breakSecondsLeft / state.breakSeconds.toFloat() else 0f,
                color = color,
                trackColor = color.copy(alpha = 0.25f),
                animate = true,
                modifier = Modifier.size(size),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(formatStopwatch(state.breakSecondsLeft.toLong()), style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Black)
                    Text(stringResource(R.string.remaining), style = MaterialTheme.typography.titleMedium)
                }
            }
        },
        message = {
            Text(
                stringResource(if (state.longBreak) R.string.pomodoro_long_break else R.string.pomodoro_short_break),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                stringResource(R.string.pomodoro_break_detail),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(16.dp))
            RoundProgress(state)
        },
        actions = {
          Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // For when something comes up: a quiet button, and only once per break.
            if (!state.breakExtended) {
                WithTooltip(tooltipText = stringResource(R.string.pomodoro_extend_break_tooltip)) {
                    TextButton(onClick = onExtend) { Text(stringResource(R.string.pomodoro_extend_break)) }
                }
                Spacer(modifier = Modifier.height(8.dp))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(modifier = Modifier.weight(1f)) {
                    BottomActionButton(
                        label = stringResource(R.string.pomodoro_end),
                        tooltipText = stringResource(R.string.pomodoro_end_tooltip),
                        onClick = onEnd,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        ),
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    BottomActionButton(
                        label = stringResource(R.string.pomodoro_skip_break),
                        tooltipText = stringResource(R.string.pomodoro_skip_break_tooltip),
                        onClick = onSkip,
                    )
                }
            }
          }
        },
    )
}

/** A round was failed: the rounds before it stay saved; try it again, or stop there. */
@Composable
private fun RoundFailedDialog(onRetry: () -> Unit, onEnd: () -> Unit) {
    Dialog(onDismissRequest = {}) {
        Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.pomodoro_round_failed), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    stringResource(R.string.pomodoro_round_failed_body),
                    style = MaterialTheme.typography.bodyLarge,
                    textAlign = TextAlign.Center,
                )
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = onRetry,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                ) {
                    Text(stringResource(R.string.pomodoro_retry_round))
                }
                Spacer(modifier = Modifier.height(8.dp))
                TextButton(onClick = onEnd, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.pomodoro_end))
                }
            }
        }
    }
}

/** Every round done: what the Pomodoro added up to. */
@Composable
private fun PomodoroDoneDialog(state: PomodoroState, goalReached: Boolean, milestones: List<Milestone>, onDismiss: () -> Unit) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = RoundedCornerShape(28.dp), tonalElevation = 6.dp) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(stringResource(R.string.pomodoro_done), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                if (goalReached) {
                    Spacer(modifier = Modifier.height(4.dp))
                    ResultHighlight(Icons.Filled.Flag, stringResource(R.string.goal_reached))
                }
                milestones.forEach { milestone ->
                    Spacer(modifier = Modifier.height(4.dp))
                    ResultHighlight(Icons.Filled.EmojiEvents, stringResource(R.string.milestone_reached, milestoneTitle(milestone)))
                }
                Spacer(modifier = Modifier.height(20.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    StatBlock(value = "${state.roundsCompleted}", label = pluralStringResource(R.plurals.pomodoro_rounds_label, state.roundsCompleted))
                    StatBlock(value = formatDurationLong(state.focusedSeconds), label = stringResource(R.string.focused))
                }
                Spacer(modifier = Modifier.height(24.dp))
                Button(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp),
                ) {
                    Text(stringResource(R.string.done))
                }
            }
        }
    }
}
