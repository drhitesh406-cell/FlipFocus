package dev.focusdown.app.ui.home

import dev.focusdown.app.service.StartMissedNotice
import dev.focusdown.app.ui.components.todayFlow
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.focusdown.app.data.dnd.DoNotDisturbController
import dev.focusdown.app.data.local.AppDatabase
import dev.focusdown.app.data.repository.SessionRepository
import dev.focusdown.app.data.settings.SettingsRepository
import dev.focusdown.app.domain.model.DefaultCategories
import dev.focusdown.app.domain.model.SessionCategory
import dev.focusdown.app.ui.components.resolve
import java.time.ZoneId
import java.time.LocalDate
import dev.focusdown.app.domain.stats.Milestone
import dev.focusdown.app.domain.stats.StatsCalculator
import dev.focusdown.app.data.goals.GoalHistory
import dev.focusdown.app.domain.model.SessionConfig
import dev.focusdown.app.domain.model.TimerPhase
import dev.focusdown.app.service.FocusForegroundService
import dev.focusdown.app.domain.engine.PomodoroState
import dev.focusdown.app.domain.engine.PomodoroPlan
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Binds to [FocusForegroundService] and mirrors its state, rather than owning a
 * [dev.focusdown.app.domain.engine.FocusTimerEngine] directly. The engine has to live in
 * the service — not here — because this ViewModel dies with the Activity, and the whole
 * point of a focus session is that it keeps running after the screen locks or the app is
 * backgrounded.
 *
 * The bind happens immediately (so the Home screen can show live state whenever a session
 * is already in progress, e.g. after a process restart), but starting a *new* session also
 * explicitly starts the service in the foreground first — that's what lets it outlive this
 * ViewModel being cleared, not the binding itself.
 *
 * [categories] and [presetMinutes] are backed by Room via [SessionRepository] — they
 * survive process death and app restarts, unlike the earlier in-memory-only version.
 */
class HomeViewModel(application: Application) : AndroidViewModel(application) {

    private val dndController = DoNotDisturbController(application)
    private val repository = SessionRepository(AppDatabase.getInstance(application))
    private val settingsRepository = SettingsRepository(application)

    private var serviceBinder: FocusForegroundService.LocalBinder? = null
    /** The binder once connected, for work that has to wait for the service's real state. */
    private val connectedBinder = MutableStateFlow<FocusForegroundService.LocalBinder?>(null)
    private var phaseCollectionJob: Job? = null

    private val mutablePhase = MutableStateFlow<TimerPhase>(TimerPhase.Idle)
    val phase: StateFlow<TimerPhase> = mutablePhase.asStateFlow()

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val localBinder = binder as? FocusForegroundService.LocalBinder ?: return
            serviceBinder = localBinder
            connectedBinder.value = localBinder
            phaseCollectionJob?.cancel()
            phaseCollectionJob = viewModelScope.launch {
                localBinder.service.engine.phase.collect { mutablePhase.value = it }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            serviceBinder = null
            connectedBinder.value = null
            phaseCollectionJob?.cancel()
        }
    }

    // Overtime / DND / no-pause live in Settings, so the home toggles and the Timer options
    // screen are the same switch, and the choice survives restarts.
    private val settings = settingsRepository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = null,
    )

    /** The settings below have their stored values, not just their defaults. */
    val settingsLoaded: StateFlow<Boolean> = settings.map { it != null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    val overtimeEnabled: StateFlow<Boolean> = settingsFlag { it.overtimeEnabled }
    // Countdown and Pomodoro each have their own DND / no-pause; these follow the mode the screen is in.
    val dndEnabled: StateFlow<Boolean> = settingsFlag { if (it.pomodoroMode) it.pomodoroDndEnabled else it.dndEnabled }
    val noPauseEnabled: StateFlow<Boolean> = settingsFlag { if (it.pomodoroMode) it.pomodoroNoPauseEnabled else it.noPauseEnabled }

    private fun settingsFlag(read: (dev.focusdown.app.data.settings.AppSettings) -> Boolean): StateFlow<Boolean> =
        settings.map { it?.let(read) ?: false }
            .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val mutableSelectedCategory = MutableStateFlow(DefaultCategories.FOCUS)

    val categories: StateFlow<List<SessionCategory>> = repository.categories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = DefaultCategories.all,
    )

    /**
     * The chosen category, resolved against the live list: picks up renames made in
     * Settings, and falls back to the first category if the chosen one was deleted.
     */
    val selectedCategory: StateFlow<SessionCategory> =
        combine(mutableSelectedCategory, categories) { selected, list ->
            list.firstOrNull { it.id == selected.id } ?: list.firstOrNull() ?: selected
        }.stateIn(viewModelScope, SharingStarted.Eagerly, DefaultCategories.FOCUS)

    /** The session that just finished reached the day's goal, for the result dialog. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val goalReached: StateFlow<Boolean> = connectedBinder
        .flatMapLatest { it?.service?.goalReached ?: flowOf(false) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Whether the running session can be paused: `false` in No pause mode. */
    @OptIn(ExperimentalCoroutinesApi::class)
    /** The last session never began: the phone wasn't put face down in time. */
    val startMissed: StateFlow<Boolean> = StartMissedNotice.pending

    fun dismissStartMissed() = StartMissedNotice.dismiss()

    val pauseAllowed: StateFlow<Boolean> = connectedBinder
        .flatMapLatest { it?.service?.engine?.pauseAllowed ?: flowOf(true) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** The running Pomodoro, `null` outside one. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val pomodoro: StateFlow<PomodoroState?> = connectedBinder
        .flatMapLatest { it?.service?.pomodoro?.state ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The Timer screen is set to Pomodoro. */
    val pomodoroMode: StateFlow<Boolean> = settingsFlag { it.pomodoroMode }

    val pomodoroPlan: StateFlow<PomodoroPlan> = settingsRepository.settings
        .map { it.pomodoro }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PomodoroPlan())

    val pomodoroPresets: StateFlow<List<PomodoroPlan>> = settingsRepository.settings
        .map { it.pomodoroPresets }
        .stateIn(viewModelScope, SharingStarted.Eagerly, PomodoroPlan.DEFAULT_PRESETS)

    /** A new preset from the presets sheet, which becomes the picked one. */
    fun addPomodoroPreset(plan: PomodoroPlan) {
        viewModelScope.launch { settingsRepository.update { it.copy(pomodoroPresets = it.pomodoroPresets + plan, pomodoro = plan) } }
    }

    fun setPomodoroMode(on: Boolean) {
        viewModelScope.launch { settingsRepository.update { it.copy(pomodoroMode = on) } }
    }

    fun updatePomodoroPlan(change: (PomodoroPlan) -> PomodoroPlan) {
        viewModelScope.launch { settingsRepository.update { it.copy(pomodoro = change(it.pomodoro)) } }
    }

    /** Starts a Pomodoro with the saved plan and the Timer screen's options. */
    fun startPomodoro() {
        val context = getApplication<Application>()
        ContextCompat.startForegroundService(context, serviceIntent(context))
        val plan = pomodoroPlan.value
        val config = SessionConfig(
            targetSeconds = plan.focusMinutes * SECONDS_PER_MINUTE,
            overtimeEnabled = false,
            dndEnabled = dndEnabled.value,
            noPauseEnabled = noPauseEnabled.value,
        )
        val category = selectedCategory.value
        viewModelScope.launch {
            connectedBinder.filterNotNull().first().service.startPomodoro(plan, config, category)
        }
    }

    fun skipBreak() {
        serviceBinder?.service?.skipBreak()
    }

    fun extendBreak() {
        serviceBinder?.service?.extendBreak()
    }

    private val mutableEndConfirmation = MutableStateFlow(false)
    /** The notification's Give up / End was tapped: the session screen asks to confirm it. */
    val endConfirmationRequested: StateFlow<Boolean> = mutableEndConfirmation.asStateFlow()

    fun requestEndConfirmation() {
        mutableEndConfirmation.value = true
    }

    fun endConfirmationShown() {
        mutableEndConfirmation.value = false
    }

    fun retryRound() {
        serviceBinder?.service?.retryRound()
    }

    fun endPomodoro() {
        serviceBinder?.service?.endPomodoro()
    }

    /** Milestones the session that just finished reached, for the result dialog. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val milestonesReached: StateFlow<List<Milestone>> = connectedBinder
        .flatMapLatest { it?.service?.milestonesReached ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /**
     * Today's focus so far against today's goal, or `null` when today has no goal (or the bar is off).
     * Read again when history or the goals change, and at midnight.
     */
    val todayGoal: StateFlow<GoalProgress?> =
        combine(repository.sessions, GoalHistory(application).goalDays, settingsRepository.settings, todayFlow(application)) { sessions, goalDays, settings, today ->
            val zone = ZoneId.systemDefault()
            val goal = goalDays.secondsFor(today, today)
            // Turned off in Appearance: no bar.
            if (goal <= 0 || !settings.showGoalBar) {
                null
            } else {
                val done = StatsCalculator.sessionsIn(sessions, today, today.plusDays(1), zone).sumOf { it.focusedSeconds }
                GoalProgress(done, goal)
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val presetMinutes: StateFlow<List<Int>> = repository.presetMinutes.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(STOP_TIMEOUT_MILLIS),
        initialValue = DEFAULT_PRESET_MINUTES,
    )

    init {
        viewModelScope.launch { repository.ensureSeeded() }
        val context = getApplication<Application>()
        context.bindService(serviceIntent(context), serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onCleared() {
        super.onCleared()
        phaseCollectionJob?.cancel()
        getApplication<Application>().unbindService(serviceConnection)
    }

    fun selectCategory(category: SessionCategory) {
        mutableSelectedCategory.value = category
    }

    fun setOvertimeEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.update { it.copy(overtimeEnabled = enabled) } }
    }

    fun setDndEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.update { if (it.pomodoroMode) it.copy(pomodoroDndEnabled = enabled) else it.copy(dndEnabled = enabled) }
        }
    }

    fun setNoPauseEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.update { if (it.pomodoroMode) it.copy(pomodoroNoPauseEnabled = enabled) else it.copy(noPauseEnabled = enabled) }
        }
    }

    /** Whether the person has granted this app the special "Notification policy access" DND needs. */
    fun hasDndAccess(): Boolean = dndController.hasAccess()

    /** Intent for the system settings screen where that access is granted. */
    fun dndAccessSettingsIntent(): Intent = dndController.accessSettingsIntent()

    fun startPreset(minutes: Int) = startWithTarget(minutes * SECONDS_PER_MINUTE)

    private val mutableIsPractice = MutableStateFlow(false)
    /** True while the onboarding test drive is running or showing its result. */
    val isPractice: StateFlow<Boolean> = mutableIsPractice.asStateFlow()

    /** The onboarding test drive: a 5-second session that's never saved. */
    fun startPractice() {
        mutableIsPractice.value = true
        startService(
            config = SessionConfig(
                targetSeconds = PRACTICE_SECONDS,
                overtimeEnabled = false,
                dndEnabled = false,
                // Lifting the phone mid-test doesn't pause or fail it (the engine runs a test
                // drive that way), and it can't be paused.
                noPauseEnabled = true,
                practice = true,
            ),
        )
    }

    /** Ends the test drive (whatever state it's in) and returns the timer to setup. */
    fun finishPractice() {
        mutableIsPractice.value = false
        serviceBinder?.service?.giveUp()
    }


    fun startFreehand() {
        startService(
            config = SessionConfig(
                targetSeconds = null,
                overtimeEnabled = false,
                dndEnabled = dndEnabled.value,
                noPauseEnabled = noPauseEnabled.value,
            ),
        )
    }

    /** A widget set to "Ask every time", waiting for its category before it starts. */
    sealed interface WidgetStart {
        data class Countdown(val minutes: Int, val overtime: Boolean, val dnd: Boolean, val noPause: Boolean) : WidgetStart
        data class Pomodoro(val plan: PomodoroPlan, val dnd: Boolean, val noPause: Boolean) : WidgetStart
    }

    private val mutableAskCategory = MutableStateFlow<WidgetStart?>(null)

    /** Set while the Timer screen asks which category a widget's session is for. */
    val askCategory: StateFlow<WidgetStart?> = mutableAskCategory.asStateFlow()

    /** The category was picked: the widget's session starts with it. */
    fun startAskedWidget(category: SessionCategory) {
        val start = mutableAskCategory.value ?: return
        mutableAskCategory.value = null
        when (start) {
            is WidgetStart.Countdown -> startWidgetSession(start.minutes, start.overtime, start.dnd, start.noPause, category.id)
            is WidgetStart.Pomodoro -> startWidgetPomodoro(start.plan, category.id, start.dnd, start.noPause)
        }
    }

    /** The question was dismissed: nothing starts. */
    fun cancelAskedWidget() {
        mutableAskCategory.value = null
    }

    /** Right after the app opens the bind may not be through yet, and phase would still read Idle with a session running, so this checks the service's own state. */
    private suspend fun sessionUnderWay(): Boolean {
        val service = connectedBinder.filterNotNull().first().service
        val current = service.engine.phase.value
        return (current !is TimerPhase.Idle && current !is TimerPhase.Completed && current !is TimerPhase.Failed) ||
            service.pomodoro.state.value != null
    }

    /**
     * A session from the Timer widget or the Quick Settings tile: its own duration and
     * options. Without a category (a widget set to ask), the category is asked for first.
     * Ignored if a session is already under way.
     */
    fun startWidgetSession(minutes: Int, overtime: Boolean, dnd: Boolean, noPause: Boolean, categoryId: String? = null) {
        viewModelScope.launch {
            if (sessionUnderWay()) return@launch
            if (categoryId == null) {
                mutableAskCategory.value = WidgetStart.Countdown(minutes, overtime, dnd, noPause)
                return@launch
            }
            startService(
                config = SessionConfig(
                    targetSeconds = minutes * SECONDS_PER_MINUTE,
                    overtimeEnabled = overtime,
                    // DND only actually switches on with the access granted.
                    dndEnabled = dnd && dndController.hasAccess(),
                    noPauseEnabled = noPause,
                ),
                // A deleted category falls back to the first one, as on the Timer screen.
                category = repository.categories.first().resolve(categoryId),
            )
        }
    }

    /**
     * The Pomodoro widget: its own plan, category and options. Without a category (set to
     * ask), the category is asked for first. Ignored if a session is already under way.
     */
    fun startWidgetPomodoro(plan: PomodoroPlan, categoryId: String?, dnd: Boolean, noPause: Boolean) {
        viewModelScope.launch {
            if (sessionUnderWay()) return@launch
            if (categoryId == null) {
                mutableAskCategory.value = WidgetStart.Pomodoro(plan, dnd, noPause)
                return@launch
            }
            val service = connectedBinder.filterNotNull().first().service
            val context = getApplication<Application>()
            ContextCompat.startForegroundService(context, serviceIntent(context))
            val config = SessionConfig(
                targetSeconds = plan.focusMinutes * SECONDS_PER_MINUTE,
                overtimeEnabled = false,
                // DND only actually switches on with the access granted.
                dndEnabled = dnd && dndController.hasAccess(),
                noPauseEnabled = noPause,
            )
            // A deleted category falls back to the first one, as on the Timer screen.
            val category = repository.categories.first().resolve(categoryId) ?: selectedCategory.value
            service.startPomodoro(plan, config, category)
        }
    }

    private fun startWithTarget(targetSeconds: Long) {
        startService(
            config = SessionConfig(
                targetSeconds = targetSeconds,
                overtimeEnabled = overtimeEnabled.value,
                dndEnabled = dndEnabled.value,
                noPauseEnabled = noPauseEnabled.value,
            ),
        )
    }

    /**
     * Starts the service in the foreground first (so the run isn't tied to this ViewModel's
     * lifetime), then tells it to begin — using the binder if it's already connected, or a
     * one-shot connection if the bind from [init] hasn't completed yet.
     */
    private fun startService(config: SessionConfig, category: SessionCategory? = null) {
        val context = getApplication<Application>()
        ContextCompat.startForegroundService(context, serviceIntent(context))

        val category = category ?: selectedCategory.value
        val binder = serviceBinder
        if (binder != null) {
            binder.service.start(config, category)
        } else {
            context.bindService(
                serviceIntent(context),
                object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, ibinder: IBinder?) {
                        (ibinder as? FocusForegroundService.LocalBinder)?.service?.start(config, category)
                        context.unbindService(this)
                    }

                    override fun onServiceDisconnected(name: ComponentName?) = Unit
                },
                Context.BIND_AUTO_CREATE,
            )
        }
    }

    /** Abandons an in-progress session — nothing gets logged. */
    fun giveUp() {
        serviceBinder?.service?.giveUp()
    }

    fun pause() {
        serviceBinder?.service?.pause()
    }

    fun resume() {
        serviceBinder?.service?.resume()
    }

    /** Ends an in-progress (overtime/freehand) session now and logs the accumulated time. */
    fun endSession() {
        serviceBinder?.service?.endSession()
    }

    /** Called from the Failed/Completed result screen's "Done" button to return to setup. */
    fun dismissResult() {
        serviceBinder?.service?.giveUp()
    }

    private var categoryEdit: Job? = null
    private var notesEdit: Job? = null

    /** The id of the session the completion dialog is showing, once the service has saved it. */
    private suspend fun completedSessionId(): Long =
        connectedBinder.filterNotNull().first().service.savedSessionId.filterNotNull().first()

    /**
     * Re-categorizes the session just shown in the completion dialog. Waits for it to be saved,
     * so a quick tap doesn't change the session before it; a newer pick replaces one still waiting.
     */
    fun updateCompletedSessionCategory(category: SessionCategory) {
        categoryEdit?.cancel()
        categoryEdit = viewModelScope.launch { repository.updateSessionCategory(completedSessionId(), category) }
    }

    private var focusEdit: Job? = null

    /** Saves an edited focused time (seconds) and pickup count for the session just completed. */
    fun updateCompletedSessionFocus(seconds: Long, pickups: Int) {
        focusEdit?.cancel()
        focusEdit = viewModelScope.launch { repository.updateSessionFocus(completedSessionId(), seconds, pickups) }
    }

    /** Saves optional notes against the session just shown in the completion dialog, the same way. */
    fun updateCompletedSessionNotes(notes: String) {
        notesEdit?.cancel()
        notesEdit = viewModelScope.launch { repository.updateSessionNotes(completedSessionId(), notes) }
    }

    private fun serviceIntent(context: Context) = Intent(context, FocusForegroundService::class.java)

    private companion object {
        const val SECONDS_PER_MINUTE = 60L
        const val PRACTICE_SECONDS = 5L
        const val STOP_TIMEOUT_MILLIS = 5_000L
        val DEFAULT_PRESET_MINUTES = listOf(15, 25, 30, 45, 60)
    }
}

/** Today's focus [doneSeconds] toward its [goalSeconds]. */
data class GoalProgress(val doneSeconds: Long, val goalSeconds: Long) {
    val fraction: Float get() = (doneSeconds.toFloat() / goalSeconds).coerceIn(0f, 1f)
}
