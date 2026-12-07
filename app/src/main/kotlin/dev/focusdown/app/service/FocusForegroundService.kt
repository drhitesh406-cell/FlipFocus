package dev.focusdown.app.service

import android.app.Notification
import android.app.NotificationChannel
import java.time.LocalDate
import dev.focusdown.app.data.goals.GoalHistory
import java.time.ZoneId
import java.time.Instant
import dev.focusdown.app.widget.WidgetLaunch
import androidx.core.app.NotificationManagerCompat
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import dev.focusdown.app.MainActivity
import dev.focusdown.app.data.backup.BackupManager
import dev.focusdown.app.data.dnd.DoNotDisturbController
import dev.focusdown.app.data.local.AppDatabase
import dev.focusdown.app.data.repository.SessionRepository
import dev.focusdown.app.data.sensor.OrientationSensorSource
import dev.focusdown.app.data.settings.SettingsRepository
import dev.focusdown.app.domain.engine.FocusTimerEngine
import dev.focusdown.app.domain.engine.PomodoroController
import dev.focusdown.app.domain.engine.PomodoroPlan
import dev.focusdown.app.domain.engine.PomodoroStage
import dev.focusdown.app.domain.engine.PomodoroState
import dev.focusdown.app.domain.model.SessionCategory
import dev.focusdown.app.domain.model.SessionConfig
import dev.focusdown.app.domain.model.TimerPhase
import dev.focusdown.app.domain.model.SessionRecord
import dev.focusdown.app.domain.model.SessionResult
import dev.focusdown.app.domain.stats.Milestone
import dev.focusdown.app.domain.stats.MilestoneCalculator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import dev.focusdown.app.data.settings.ReminderKind
import dev.focusdown.app.reminders.ReminderReceiver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import dev.focusdown.app.R
import dev.focusdown.app.automation.StateBroadcaster
import dev.focusdown.app.ui.components.displayLabel
import android.content.BroadcastReceiver
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import dev.focusdown.app.ui.lockscreen.LockScreenActivity

/**
 * Owns the [FocusTimerEngine] for the lifetime of an actual focus session — not the
 * lifetime of the Activity. The caller starts this with
 * [android.content.Context.startForegroundService] the moment a session begins, so it
 * keeps running with the screen off or the app backgrounded, and only stops itself once
 * the session reaches [TimerPhase.Idle].
 *
 * Also responsible for the side effects of a session: Do Not Disturb, the "timer finished"
 * sound/vibration, recording completed sessions, and the optional auto-backup.
 */
class FocusForegroundService : LifecycleService() {

    inner class LocalBinder : Binder() {
        val service: FocusForegroundService get() = this@FocusForegroundService
    }

    private val binder = LocalBinder()

    private val orientationSource by lazy { OrientationSensorSource(this) }
    private val dndController by lazy { DoNotDisturbController(this) }
    private val repository by lazy { SessionRepository(AppDatabase.getInstance(this)) }
    private val settingsRepository by lazy { SettingsRepository(this) }
    private val backupManager by lazy { BackupManager(this) }
    private val goalHistory by lazy { GoalHistory(this) }

    val engine: FocusTimerEngine by lazy {
        FocusTimerEngine(
            scope = lifecycleScope,
            orientationFlow = orientationSource.observe(),
            clockMillis = SystemClock::elapsedRealtime,
        )
    }

    private var activeConfig: SessionConfig? = null
    private var activeCategory: SessionCategory? = null

    /** Runs a Pomodoro's rounds and breaks on top of [engine]; its state is `null` outside one. */
    val pomodoro: PomodoroController by lazy {
        PomodoroController(
            scope = lifecycleScope,
            phases = engine.phase,
            startRound = startRound@{ waitForFlip ->
                val config = pomodoroConfig ?: return@startRound
                val category = activeCategory ?: return@startRound
                startEngine(config.copy(waitForFlip = waitForFlip), category, fresh = false)
            },
            stopEngine = { engine.giveUp() },
            onBreakOver = ::alertBreakOver,
        )
    }
    /** The settings each round of the running Pomodoro starts with. */
    private var pomodoroConfig: SessionConfig? = null
    /** When the current Pomodoro started; its rounds are saved under it. */
    private var currentPomodoroId: Long = 0

    private var lockScreenEnabled = false

    private val mutableMilestones = MutableStateFlow<List<Milestone>>(emptyList())
    /** Milestones the session that just finished reached (for the result dialog). */
    val milestonesReached: StateFlow<List<Milestone>> = mutableMilestones.asStateFlow()

    private val mutableSavedSessionId = MutableStateFlow<Long?>(null)
    /** The id the session that just finished was saved under, once it has been (for the result dialog's edits). */
    val savedSessionId: StateFlow<Long?> = mutableSavedSessionId.asStateFlow()

    private val mutableGoalReached = MutableStateFlow(false)
    /** The session that just finished took its day past the daily goal (for the result dialog). */
    val goalReached: StateFlow<Boolean> = mutableGoalReached.asStateFlow()

    /** The screen going off mid-run is when the lock-screen view is put in place. */
    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = showOnLockScreenIfWanted()
    }
    /** The finished session's save, for reminders held during it to wait for. */
    private var lastSave: Job? = null

    private val pickupWarning by lazy { PickupWarning(this) }

    /**
     * Keeps the CPU awake while a session or break is under way. Without it the phone sleeps
     * with the screen off: the timer falls behind, the end alert comes late and pickups go
     * unnoticed. Renewed on every update, so it lapses by itself if a session gets stuck.
     */
    private val wakeLock by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FlipFocus:session")
            .apply { setReferenceCounted(false) }
    }

    private fun keepAwake(awake: Boolean) {
        if (awake) {
            wakeLock.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
        } else if (wakeLock.isHeld) {
            wakeLock.release()
        }
    }

    /** The session was paused for a call, so it resumes when the call ends. */
    private var pausedForCall = false
    private var callMode = AudioManager.MODE_NORMAL
    private val modeListener: Any? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) AudioManager.OnModeChangedListener { onAudioModeChanged(it) } else null
    private var pickupSound = false
    private var pickupVibrate = false

    /** So the "timer finished" alert fires once per session, even with overtime. */
    private var alertedForTarget = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        lifecycleScope.launch {
            engine.phase.collect { phase -> onPhaseChanged(phase) }
        }
        lifecycleScope.launch {
            pomodoro.state.collect { state ->
                if (state?.stage == PomodoroStage.BREAK) {
                    keepAwake(true)
                    showBreak(state)
                }
            }
        }
        lifecycleScope.launch {
            settingsRepository.settings.collect {
                lockScreenEnabled = it.lockScreenEnabled
                pickupSound = it.pickupSound
                pickupVibrate = it.pickupVibrate
            }
        }
        // Android 12 and later say when a call starts and ends without the phone-state
        // permission, through the audio mode; earlier versions can't, so calls aren't noticed.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val audio = getSystemService(AudioManager::class.java)
            callMode = audio.mode
            audio.addOnModeChangedListener(ContextCompat.getMainExecutor(this), modeListener as AudioManager.OnModeChangedListener)
        }
        ContextCompat.registerReceiver(
            this,
            screenOffReceiver,
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }

    override fun onDestroy() {
        keepAwake(false)
        pickupWarning.stop()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                getSystemService(AudioManager::class.java).removeOnModeChangedListener(modeListener as AudioManager.OnModeChangedListener)
            }
        }
        runCatching { unregisterReceiver(screenOffReceiver) }
        super.onDestroy()
    }

    /** Tells other apps the session finished, once it's saved (so today's total includes it). */
    private fun announceFinished(phase: TimerPhase.Completed) {
        lastBroadcastState = "finished"
        sendState("finished", phase)
    }

    /**
     * Opens [LockScreenActivity] behind the now-off screen, so the timer is there when the
     * phone wakes. Only while the timer is running (not while waiting for the flip or paused),
     * never for the onboarding test, and only with "Display over other apps" — the permission
     * that lets an app open a screen from the background.
     */
    private fun showOnLockScreenIfWanted() {
        if (!lockScreenEnabled || activeConfig?.practice == true) return
        if (!android.provider.Settings.canDrawOverlays(this)) return
        val phase = engine.phase.value
        if (phase !is TimerPhase.Running && phase !is TimerPhase.GracePeriod) return
        runCatching {
            startActivity(Intent(this, LockScreenActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    // ---- Automation: state sent to other apps ------------------------------------------

    /** The state last sent to other apps; the service starts out idle, which isn't news. */
    private var lastBroadcastState = "idle"

    /** Sends the state to other apps when it changes (not on every tick). */
    private fun broadcastIfChanged(phase: TimerPhase) {
        // The onboarding test drive isn't a real session.
        if (activeConfig?.practice == true) return
        val name = when (phase) {
            is TimerPhase.Idle -> "idle"
            is TimerPhase.WaitingToStart -> "ready"
            is TimerPhase.Running -> "running"
            is TimerPhase.GracePeriod -> "picked_up"
            is TimerPhase.Paused -> "paused"
            is TimerPhase.Failed -> "failed"
            // Sent once it's saved, so today's total includes it.
            is TimerPhase.Completed -> return
        }
        if (name == lastBroadcastState) return
        lastBroadcastState = name
        sendState(name, phase)
    }

    private fun sendState(name: String, phase: TimerPhase) {
        val (elapsed, target) = when (phase) {
            is TimerPhase.Running -> phase.elapsedSeconds to phase.targetSeconds
            is TimerPhase.GracePeriod -> phase.elapsedSeconds to phase.targetSeconds
            is TimerPhase.Paused -> phase.elapsedSeconds to phase.targetSeconds
            is TimerPhase.Failed -> phase.elapsedSeconds to phase.targetSeconds
            is TimerPhase.Completed -> phase.result.focusedSeconds to activeConfig?.targetSeconds
            is TimerPhase.WaitingToStart -> 0L to activeConfig?.targetSeconds
            is TimerPhase.Idle -> 0L to null
        }
        val endsAt = if (phase is TimerPhase.Running && target != null) {
            System.currentTimeMillis() + (target - elapsed).coerceAtLeast(0) * 1000
        } else {
            0L
        }
        val category = if (phase is TimerPhase.Idle) "" else activeCategory?.displayLabel(this).orEmpty()
        // Not the service's own scope: on idle the service stops at once, which would cancel it.
        val appContext = applicationContext
        broadcastScope.launch {
            StateBroadcaster.send(
                appContext,
                StateBroadcaster.State(
                    state = name,
                    elapsedSeconds = elapsed,
                    targetMinutes = (target ?: 0L) / 60,
                    endsAt = endsAt,
                    category = category,
                    todayMinutes = todaySeconds() / 60,
                ),
            )
        }
    }

    /** Today's saved focus. */
    private suspend fun todaySeconds(): Long {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val start = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return repository.sessions.first().filter { it.startedAtEpochMillis in start until end }.sumOf { it.focusedSeconds }
    }

    /** The notification's buttons. */
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_SKIP_BREAK -> skipBreak()
            ACTION_EXTEND_BREAK -> extendBreak()
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onBind(intent: Intent): IBinder {
        super.onBind(intent)
        return binder
    }

    /** Starts a session. The caller is expected to have already started this service in
     * the foreground — see `HomeViewModel` — so the run survives the Activity going away. */
    fun start(config: SessionConfig, category: SessionCategory) {
        if (pomodoro.state.value != null) pomodoro.end()
        pomodoroConfig = null
        startEngine(config, category, fresh = true)
    }

    /**
     * Starts a Pomodoro: [plan]'s rounds, each a session with [config]'s options (its length
     * is the plan's focus time). The caller starts the service in the foreground first, as for [start].
     */
    fun startPomodoro(plan: PomodoroPlan, config: SessionConfig, category: SessionCategory) {
        pomodoroConfig = config.copy(targetSeconds = plan.focusMinutes * 60L, overtimeEnabled = false)
        activeCategory = category
        mutableGoalReached.value = false
        mutableMilestones.value = emptyList()
        currentPomodoroId = System.currentTimeMillis()
        pomodoro.start(plan)
    }

    /** One session: [fresh] for a new one; a Pomodoro's later rounds keep what the earlier ones reached. */
    private fun startEngine(config: SessionConfig, category: SessionCategory, fresh: Boolean) {
        activeConfig = config
        activeCategory = category
        if (fresh) {
            mutableGoalReached.value = false
            mutableMilestones.value = emptyList()
        }
        alertedForTarget = false
        engine.start(config, category)
    }

    fun skipBreak() = pomodoro.skipBreak()

    /** Five more minutes of break, once per break. */
    fun extendBreak() = pomodoro.extendBreak()

    fun retryRound() = pomodoro.retryRound()

    /** Stops the Pomodoro; its finished rounds stay saved. */
    fun endPomodoro() {
        pomodoroConfig = null
        pomodoro.end()
    }

    fun giveUp() = engine.giveUp()

    fun endSession() = engine.endSession()

    fun pause() = engine.pause()

    fun resume() = engine.resume()

    /**
     * A call pauses the session: once it's answered (or a voice or video call starts in another
     * app), or while it's ringing if the phone has been picked up. When it ends, the session
     * waits for the flip as after Resume.
     */
    private fun onAudioModeChanged(mode: Int) {
        callMode = mode
        when (mode) {
            AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_CALL_SCREENING ->
                pauseForCall()
            AudioManager.MODE_RINGTONE -> if (engine.phase.value is TimerPhase.GracePeriod) pauseForCall()
            else -> if (pausedForCall) {
                pausedForCall = false
                // Pause allowed: stay frozen, the Resume button (screen + notification) restarts it.
                // No pause mode: carry on by itself; the phone gets the usual few seconds to go face down.
                if (engine.phase.value is TimerPhase.Paused && !engine.pauseAllowed.value) engine.resume()
            }
        }
    }

    private fun pauseForCall() {
        if (engine.pauseForCall()) pausedForCall = true
    }

    private fun onPhaseChanged(phase: TimerPhase) {
        broadcastIfChanged(phase)
        // Picked up to see who's ringing.
        if (phase is TimerPhase.GracePeriod && callMode == AudioManager.MODE_RINGTONE) {
            pauseForCall()
            return
        }
        // Resumed or ended some other way: it's no longer the call's pause to undo.
        if (phase !is TimerPhase.Paused && phase !is TimerPhase.WaitingToStart) pausedForCall = false
        if (phase is TimerPhase.GracePeriod) {
            if (pickupSound || pickupVibrate) {
                pickupWarning.tick(phase.graceSecondsLeft, engine.gracePeriodSeconds, pickupSound, pickupVibrate)
            }
        } else {
            pickupWarning.stop()
        }
        // A Pomodoro counts as under way from its first round to its end, breaks included.
        val active = (phase !is TimerPhase.Idle && phase !is TimerPhase.Completed && phase !is TimerPhase.Failed) ||
            pomodoro.state.value != null
        keepAwake(active)
        val heldReminders = synchronized(reminderLock) {
            val ended = sessionActive && !active
            sessionActive = active
            if (ended) heldReminders.toList().also { heldReminders.clear() } else emptyList()
        }
        val dndForSession = activeConfig?.dndEnabled == true
        when (phase) {
            is TimerPhase.Idle -> {
                if (engine.startMissed.value) StartMissedNotice.post()
                if (dndForSession) dndController.restore()
                activeConfig = null
                pomodoroConfig = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            is TimerPhase.Failed -> {
                if (dndForSession) dndController.restore()
                stopForeground(STOP_FOREGROUND_REMOVE)
                // Deliberately not recorded: a failed run is defined as "not logged".
            }

            is TimerPhase.Completed -> {
                if (dndForSession) dndController.restore()
                // A Pomodoro round with a break to follow stays in the foreground for the
                // break: the app is likely in the background then, where it couldn't return.
                val breakFollows = pomodoro.state.value?.let { it.round < it.plan.rounds } == true
                if (!breakFollows) stopForeground(STOP_FOREGROUND_REMOVE)
                val target = activeConfig?.targetSeconds
                if (target != null && phase.result.focusedSeconds >= target) alertTargetReached()
                // The onboarding test drive is never saved (or backed up).
                val config = activeConfig
                mutableSavedSessionId.value = null
                if (config != null && !config.practice) {
                    // One step after another: the goal and milestones are checked before the
                    // session is saved, so it isn't counted twice. Not the service's own scope:
                    // dismissing the result stops the service, which mustn't cut the save or
                    // the backup short.
                    val pomodoroId = currentPomodoroId.takeIf { pomodoroConfig != null }
                    lastSave = saveScope.launch {
                        checkDailyGoal(phase.result.startedAtEpochMillis, phase.result.focusedSeconds)
                        checkMilestones(phase.result)
                        mutableSavedSessionId.value = repository.recordSession(phase.result, pomodoroId)
                        announceFinished(phase)
                        runAutoBackup()
                    }
                }
                // Stays alive (but not foreground) until the result dialog is dismissed —
                // that dismissal calls giveUp(), landing in the Idle branch above.
            }

            else -> {
                if (dndForSession) dndController.enable()
                if (phase is TimerPhase.Running && phase.targetSeconds != null &&
                    phase.elapsedSeconds >= phase.targetSeconds
                ) {
                    alertTargetReached() // overtime: target reached but still counting
                }
                startForeground(NOTIFICATION_ID, buildNotification(phase))
            }
        }

        // Reminders that came due during the session go out now, checked against their
        // conditions once the session just finished (if any) is saved.
        if (heldReminders.isNotEmpty()) {
            val save = lastSave
            val appContext = applicationContext
            saveScope.launch {
                save?.join()
                // One held from yesterday is no use once the session ends on a new day.
                val today = LocalDate.now()
                heldReminders.filter { (_, day) -> day == today }.forEach { (kind, _) ->
                    appContext.sendBroadcast(
                        Intent(appContext, ReminderReceiver::class.java)
                            .setAction(ReminderReceiver.ACTION_REMIND)
                            .putExtra(ReminderReceiver.EXTRA_KIND, kind.name),
                    )
                }
            }
        }
    }

    // ---- Daily goal ---------------------------------------------------------------------

    /**
     * Whether this session took its day from short of the daily goal to past it; if so, the
     * result dialog says so and a notification goes up.
     */
    private suspend fun checkDailyGoal(startedAtEpochMillis: Long, focusedSeconds: Long) {
        val zone = ZoneId.systemDefault()
        val day = Instant.ofEpochMilli(startedAtEpochMillis).atZone(zone).toLocalDate()
        goalHistory.saveUpToToday()
        val goal = goalHistory.goalDays.first().secondsFor(day, LocalDate.now(zone))
        if (goal <= 0) return
        val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val before = repository.sessions.first().filter { it.startedAtEpochMillis in dayStart until dayEnd }.sumOf { it.focusedSeconds }
        if (before < goal && before + focusedSeconds >= goal) {
            mutableGoalReached.value = true
            notifyGoalReached(goal)
        }
    }

    /** The milestones this session reaches: the history with and without it. */
    private suspend fun checkMilestones(result: SessionResult) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val history = repository.sessions.first()
        val goals = goalHistory.goalDays.first()
        val before = MilestoneCalculator.calculate(history, goals, today, zone)
        val thisOne = SessionRecord(0, result.startedAtEpochMillis, result.focusedSeconds, result.pickupCount, null, null)
        val after = MilestoneCalculator.calculate(history + thisOne, goals, today, zone)
        // A Pomodoro's rounds add up, for the summary at the end.
        val reached = MilestoneCalculator.newlyReached(before, after)
        mutableMilestones.value = if (pomodoro.state.value != null) mutableMilestones.value + reached else reached
    }

    private fun notifyGoalReached(goalSeconds: Long) {
        val manager = NotificationManagerCompat.from(this)
        if (!manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(GOAL_CHANNEL_ID, getString(R.string.goal_channel_name), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = getString(R.string.goal_channel_description)
                },
            )
        }
        val openStats = PendingIntent.getActivity(this, 0, WidgetLaunch.openStatsIntent(this), PendingIntent.FLAG_IMMUTABLE)
        val hours = goalSeconds / 3600
        val minutes = (goalSeconds % 3600) / 60
        val goalText = when {
            hours > 0 && minutes > 0 -> getString(R.string.duration_h_m, hours.toInt(), minutes.toInt())
            hours > 0 -> getString(R.string.duration_h, hours.toInt())
            else -> getString(R.string.duration_m, minutes.toInt())
        }
        val notification = NotificationCompat.Builder(this, GOAL_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile)
            .setContentTitle(getString(R.string.goal_reached))
            .setContentText(getString(R.string.goal_reached_body, goalText))
            .setContentIntent(openStats)
            .setAutoCancel(true)
            .build()
        @SuppressLint("MissingPermission") // checked above: areNotificationsEnabled()
        manager.notify(GOAL_NOTIFICATION_ID, notification)
    }

    // ---- "Timer finished" alert --------------------------------------------------------

    private fun alertTargetReached() {
        if (alertedForTarget) return
        alertedForTarget = true
        lifecycleScope.launch {
            val settings = settingsRepository.settings.first()
            if (settings.vibrate) vibrate()
            if (settings.playSound) playTone(settings.alarmToneUri)
        }
    }

    /** A Pomodoro break ran out: the next round is waiting for the flip. */
    private fun alertBreakOver() {
        lifecycleScope.launch {
            val settings = settingsRepository.settings.first()
            if (settings.vibrate) vibrate()
            if (settings.playSound) playTone(settings.alarmToneUri)
        }
    }

    /** The notification during a Pomodoro break, kept up to date each second. */
    private fun showBreak(state: PomodoroState) {
        val title = getString(if (state.longBreak) R.string.pomodoro_long_break else R.string.pomodoro_short_break)
        val left = state.breakSecondsLeft
        val text = getString(R.string.pomodoro_break_left, "%d:%02d".format(left / 60, left % 60), state.round + 1, state.plan.rounds)
        val notification = baseNotification(title, text)
            .setProgress(state.breakSeconds, state.breakSeconds - left, false)
            .addAction(0, getString(R.string.pomodoro_skip_break), serviceAction(ACTION_SKIP_BREAK))
            .apply { if (!state.breakExtended) addAction(0, getString(R.string.pomodoro_extend_break), serviceAction(ACTION_EXTEND_BREAK)) }
            .build()
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun vibrate() {
        val vibrator: Vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300, 150, 500), -1))
    }

    private suspend fun playTone(uriString: String?) {
        val uri = uriString?.let(Uri::parse) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val ringtone: Ringtone = RingtoneManager.getRingtone(this, uri) ?: return
        ringtone.audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        ringtone.play()
        // Alarm-type tones can loop; cap the alert so it's a chime, not an alarm clock.
        delay(MAX_TONE_MILLIS)
        if (ringtone.isPlaying) ringtone.stop()
    }

    private suspend fun runAutoBackup() {
        val folder = settingsRepository.settings.first().autoBackupFolderUri ?: return
        runCatching { backupManager.backupToFolder(Uri.parse(folder)) }
            .onFailure { Log.w(TAG, "Auto-backup failed", it) }
    }

    // ---- Notification ----------------------------------------------------------------

    private fun buildNotification(phase: TimerPhase): Notification {
        val (sessionTitle, text) = notificationContent(phase)
        // In a Pomodoro, which round it is comes first.
        val title = pomodoro.state.value?.let { getString(R.string.pomodoro_round_title, it.round, it.plan.rounds, sessionTitle) } ?: sessionTitle
        val builder = baseNotification(title, text)
        progressOf(phase)?.let { builder.setProgress(100, it, false) }
        addSessionActions(builder, phase)
        return builder.build()
    }

    /**
     * The lock screen's buttons: Pause or Resume (not in No pause mode), and Give up (End once
     * it can't fail). Those two
     * ask first there, so here they open the app on the same question.
     */
    private fun addSessionActions(builder: NotificationCompat.Builder, phase: TimerPhase) {
        val canFail = when (phase) {
            is TimerPhase.Running -> phase.canFail
            is TimerPhase.GracePeriod -> true
            is TimerPhase.Paused -> phase.canFail
            is TimerPhase.WaitingToStart -> if (phase.isResuming) true else return
            else -> return
        }
        when {
            phase is TimerPhase.Paused -> builder.addAction(0, getString(R.string.resume), serviceAction(ACTION_RESUME))
            // No pause mode: no Pause button here either.
            !engine.pauseAllowed.value -> Unit
            phase is TimerPhase.WaitingToStart -> builder.addAction(0, getString(R.string.stay_paused), serviceAction(ACTION_PAUSE))
            else -> builder.addAction(0, getString(R.string.pause), serviceAction(ACTION_PAUSE))
        }
        val confirm = PendingIntent.getActivity(
            this,
            REQUEST_CONFIRM_END,
            WidgetLaunch.confirmEndIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        builder.addAction(0, getString(if (canFail) R.string.give_up else R.string.end_session), confirm)
    }

    private fun serviceAction(action: String): PendingIntent = PendingIntent.getService(
        this,
        action.hashCode(),
        Intent(this, FocusForegroundService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun baseNotification(title: String, text: String): NotificationCompat.Builder {
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_tile) // the app's own icon, as on its other notifications
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        return builder
    }

    private fun progressOf(phase: TimerPhase): Int? {
        val (elapsed, target) = when (phase) {
            is TimerPhase.Running -> phase.elapsedSeconds to phase.targetSeconds
            is TimerPhase.GracePeriod -> phase.elapsedSeconds to phase.targetSeconds
            is TimerPhase.Paused -> phase.elapsedSeconds to phase.targetSeconds
            else -> return null
        }
        if (target == null || target == 0L) return null
        return ((elapsed * 100) / target).toInt().coerceIn(0, 100)
    }

    private fun notificationContent(phase: TimerPhase): Pair<String, String> = when (phase) {
        is TimerPhase.WaitingToStart ->
            getString(if (phase.isResuming) R.string.notification_resuming else R.string.notification_get_ready) to
                if (phase.untimed && pomodoro.state.value != null) getString(R.string.pomodoro_flip_to_start)
                else if (phase.untimed) getString(R.string.notification_flip_for_test) else getString(R.string.notification_flip_within, phase.secondsLeft)
        is TimerPhase.Running -> when {
            !phase.isFaceDown -> getString(R.string.notification_focusing_lifted) to formatStopwatch(phase.elapsedSeconds)
            phase.targetSeconds != null && phase.elapsedSeconds >= phase.targetSeconds ->
                getString(R.string.notification_overtime) to formatStopwatch(phase.elapsedSeconds)
            else -> getString(R.string.notification_focusing) to formatStopwatch(phase.elapsedSeconds)
        }
        is TimerPhase.GracePeriod -> getString(R.string.notification_put_down) to getString(R.string.notification_fails_in, phase.graceSecondsLeft)
        is TimerPhase.Paused -> getString(R.string.notification_paused) to formatStopwatch(phase.elapsedSeconds)
        else -> getString(R.string.notification_focus_session) to "" // Idle/Failed/Completed never reach here; see onPhaseChanged.
    }

    private fun formatStopwatch(totalSeconds: Long): String {
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        val clock = if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds) else "%02d:%02d".format(minutes, seconds)
        return getString(R.string.notification_elapsed, clock)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = getString(R.string.notification_channel_description)
        }
        manager.createNotificationChannel(channel)
    }

    companion object {
        /** How long the wake lock lasts unless renewed; every update during a session renews it. */
        private const val WAKE_LOCK_TIMEOUT_MILLIS = 60 * 60 * 1000L

        /** A session is under way: a Pomodoro from its first round to its end, breaks included. */
        @Volatile
        var sessionActive = false
            private set

        private val reminderLock = Any()
        /** Reminders that came due during the session, and the day they did; sent once it ends, that same day. */
        private val heldReminders = mutableMapOf<ReminderKind, LocalDate>()

        /**
         * Holds [kind] until the session under way ends, when it's checked against its condition
         * then (a session given up, or one that didn't reach the goal, still gets it), unless the
         * session runs past midnight: it's dropped then, being about a day that's over. `false`
         * when no session is under way. The receiver still sends a streak at risk right away.
         */
        fun holdReminderIfSessionActive(kind: ReminderKind): Boolean = synchronized(reminderLock) {
            if (sessionActive) heldReminders[kind] = LocalDate.now()
            sessionActive
        }

        /** Outlives the service, so a state sent as it stops still goes out. */
        private val broadcastScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        /** Outlives the service too, for saving a finished session and backing it up. */
        private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
        private const val TAG = "FocusService"
        private const val CHANNEL_ID = "focus_session"
        private const val NOTIFICATION_ID = 1001
        private const val GOAL_CHANNEL_ID = "daily_goal"
        private const val GOAL_NOTIFICATION_ID = 1002
        private const val MAX_TONE_MILLIS = 6_000L
        private const val ACTION_PAUSE = "dev.focusdown.app.service.PAUSE"
        private const val ACTION_RESUME = "dev.focusdown.app.service.RESUME"
        private const val ACTION_SKIP_BREAK = "dev.focusdown.app.service.SKIP_BREAK"
        private const val ACTION_EXTEND_BREAK = "dev.focusdown.app.service.EXTEND_BREAK"
        private const val REQUEST_CONFIRM_END = 1
    }
}
