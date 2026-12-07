package dev.focusdown.app.domain.engine

import dev.focusdown.app.domain.model.OrientationState
import dev.focusdown.app.domain.model.SessionCategory
import dev.focusdown.app.domain.model.SessionConfig
import dev.focusdown.app.domain.model.SessionResult
import dev.focusdown.app.domain.model.TimerPhase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Drives one focus session end-to-end: count-up against orientation, pickup grace
 * periods, overtime, and freehand (no-target) runs.
 *
 * Session rules:
 *  - **Starting up**: right after [start], if the phone isn't already face down, the session
 *    waits in [TimerPhase.WaitingToStart] for up to [startupGracePeriodSeconds] for it to be
 *    flipped over. This is *not* a pickup — nothing has begun yet, so nothing is lost if it
 *    expires; the session just quietly returns to idle.
 *  - **Preset/custom** ([SessionConfig.targetSeconds] set): counts up while face down.
 *    Picking the phone up before the target is reached starts a [gracePeriodSeconds]
 *    countdown; if it expires while still face up, the session ends in [TimerPhase.Failed]
 *    and nothing is logged. Returning face down in time resumes from the exact same
 *    [TimerPhase.Running.elapsedSeconds].
 *  - **Reaching the target**: with [SessionConfig.overtimeEnabled] `false`, the session
 *    completes immediately and is logged. With it `true`, counting continues past the
 *    target — `canFail` becomes `false` from that point on.
 *  - **Freehand** ([SessionConfig.targetSeconds] `== null`): behaves like the overtime phase
 *    from the very start — `canFail` is always `false`.
 *  - **Pickups once `canFail` is false** (overtime past the target, or anywhere in freehand):
 *    there's no grace period at all — the instant the phone is picked up, the session ends
 *    and logs whatever time has accumulated. This is deliberately different from the
 *    pre-target case: once there's no way to "fail" anymore, there's nothing to wait out a
 *    countdown for either.
 *  - **Manual controls**: [giveUp] abandons the session with nothing logged (meaningful
 *    while `canFail` is true); [endSession] ends and logs immediately with whatever time
 *    has accumulated (meaningful once `canFail` is false, as a way to stop before any pickup).
 *  - **Pause** ([pause]/[resume]): freezes the clock in [TimerPhase.Paused]; while paused,
 *    orientation is ignored entirely. [resume] waits up to [startupGracePeriodSeconds] for the
 *    phone to go face down again (no pickup counted); if it doesn't, the session simply stays
 *    paused rather than failing.
 *  - **No pause mode** ([SessionConfig.noPauseEnabled]): the session can't be paused —
 *    [pause] does nothing, and the screens leave out the Pause button ([pauseAllowed]). It
 *    otherwise runs by the rules above: a pickup still starts the grace period, and so on.
 *  - **The onboarding test drive** ([SessionConfig.practice]): after the initial flip, the
 *    clock keeps running whatever the orientation, so lifting the phone mid-test just lets it
 *    finish. Each pickup is still counted.
 *
 * [SessionResult.focusedSeconds] counts real (monotonic) time. The clock keeps running through
 * a pickup and its grace period, so a lift undone in time costs nothing and never moves the
 * end time; if the grace period expires, the session fails and nothing is logged.
 *
 * Zero Android dependencies — just needs a [Flow] of [OrientationState] — so it's
 * fully testable on the plain JVM.
 */
class FocusTimerEngine(
    private val scope: CoroutineScope,
    orientationFlow: Flow<OrientationState>,
    private val tickIntervalMillis: Long = 1_000L,
    val gracePeriodSeconds: Int = DEFAULT_GRACE_PERIOD_SECONDS,
    val startupGracePeriodSeconds: Int = DEFAULT_STARTUP_GRACE_PERIOD_SECONDS,
    private val nowMillis: () -> Long = System::currentTimeMillis,
    /**
     * A steady clock that keeps counting while the phone sleeps (on Android,
     * `SystemClock.elapsedRealtime`). Focus time is measured with it, so a tick that fires late
     * because the CPU was asleep still credits the time that really passed.
     */
    private val clockMillis: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val mutablePhase = MutableStateFlow<TimerPhase>(TimerPhase.Idle)
    val phase: StateFlow<TimerPhase> = mutablePhase.asStateFlow()

    private val mutablePauseAllowed = MutableStateFlow(true)
    /** Whether the current session can be paused: `false` in No pause mode. */
    val pauseAllowed: StateFlow<Boolean> = mutablePauseAllowed.asStateFlow()

    private val mutableStartMissed = MutableStateFlow(false)
    /**
     * `true` when the last session never began: the phone wasn't put face down before the
     * startup countdown ran out. Set just before the phase goes back to [TimerPhase.Idle].
     */
    val startMissed: StateFlow<Boolean> = mutableStartMissed.asStateFlow()

    private val orientationState: StateFlow<OrientationState> = orientationFlow.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = OrientationState.FACE_UP,
    )

    private var runJob: Job? = null

    // Snapshot of the in-progress run. Kept as fields (not locals inside the run loop) so
    // that endSession()/giveUp(), called from outside the run loop's own coroutine, can
    // read the latest values.
    private var elapsedSeconds = 0L
    /** Face-down time in milliseconds; [elapsedSeconds] is its whole seconds. */
    private var elapsedMillis = 0L
    private var pickupCount = 0
    private var sessionStartedAtMillis = 0L
    private var activeConfig: SessionConfig? = null
    private var activeCategory: SessionCategory? = null

    /** Starts a new session, cancelling any run already in progress. */
    fun start(config: SessionConfig, category: SessionCategory) {
        require(config.targetSeconds == null || config.targetSeconds > 0) {
            "targetSeconds must be positive, or null for freehand"
        }
        runJob?.cancel()
        mutablePauseAllowed.value = !config.noPauseEnabled
        mutableStartMissed.value = false
        elapsedSeconds = 0L
        elapsedMillis = 0L
        pickupCount = 0
        sessionStartedAtMillis = nowMillis()
        activeConfig = config
        activeCategory = category
        runJob = scope.launch { runLoop(config, category, resuming = false) }
    }

    /**
     * Freezes the clock. Allowed while running, during a grace period, or while waiting for
     * the phone to go back down after a resume — i.e. whenever the person can actually see
     * and tap the screen mid-session. Never in No pause mode.
     */
    fun pause() {
        val config = activeConfig ?: return
        if (config.noPauseEnabled) return
        pauseNow(config)
    }

    /**
     * Pauses for a phone call. Unlike [pause] this works in No pause mode too, since taking a
     * call isn't choosing to stop. Returns whether it paused.
     */
    fun pauseForCall(): Boolean {
        val config = activeConfig ?: return false
        return pauseNow(config)
    }

    private fun pauseNow(config: SessionConfig): Boolean {
        val current = mutablePhase.value
        val pausable = current is TimerPhase.Running ||
            current is TimerPhase.GracePeriod ||
            (current is TimerPhase.WaitingToStart && current.isResuming)
        if (!pausable) return false
        runJob?.cancel()
        publishPaused(config.targetSeconds)
        return true
    }

    /** Leaves [TimerPhase.Paused]: waits for the phone to go face down, then carries on. */
    fun resume() {
        val config = activeConfig ?: return
        val category = activeCategory ?: return
        if (mutablePhase.value !is TimerPhase.Paused) return
        runJob?.cancel()
        runJob = scope.launch { runLoop(config, category, resuming = true) }
    }

    /** Abandons the current session — nothing gets logged. Only meaningful while `canFail` is true. */
    fun giveUp() {
        runJob?.cancel()
        clearActiveRun()
        mutablePhase.value = TimerPhase.Idle
    }

    /** Ends the current session right now and logs whatever time has accumulated. */
    fun endSession() {
        val config = activeConfig ?: return
        val category = activeCategory ?: return
        runJob?.cancel()
        emitCompleted(config.targetSeconds, category)
    }

    private fun clearActiveRun() {
        activeConfig = null
        activeCategory = null
    }

    private fun canFail(targetSeconds: Long?): Boolean =
        targetSeconds != null && elapsedSeconds < targetSeconds

    private fun publishPaused(targetSeconds: Long?) {
        mutablePhase.value = TimerPhase.Paused(elapsedSeconds, targetSeconds, canFail(targetSeconds))
    }

    private fun publishRunning(targetSeconds: Long?) {
        mutablePhase.value = TimerPhase.Running(
            elapsedSeconds = elapsedSeconds,
            targetSeconds = targetSeconds,
            canFail = canFail(targetSeconds),
            isFaceDown = orientationState.value == OrientationState.FACE_DOWN,
        )
    }

    private suspend fun runLoop(config: SessionConfig, category: SessionCategory, resuming: Boolean) {
        val targetSeconds = config.targetSeconds

        if (orientationState.value != OrientationState.FACE_DOWN && config.waitForFlip && !resuming) {
            // No countdown at all: waits, insisting on the flip, for as long as it takes.
            mutablePhase.value = TimerPhase.WaitingToStart(0, untimed = true)
            orientationState.first { it == OrientationState.FACE_DOWN }
        }
        if (orientationState.value != OrientationState.FACE_DOWN) {
            var flippedInTime = runStartupGracePeriod(isResuming = resuming)
            if (!flippedInTime && config.practice && !resuming) {
                // The onboarding test doesn't give up when the countdown runs out: it keeps
                // insisting on the flip, for as long as it takes.
                mutablePhase.value = TimerPhase.WaitingToStart(0, untimed = true)
                orientationState.first { it == OrientationState.FACE_DOWN }
                flippedInTime = true
            }
            if (!flippedInTime) {
                if (resuming) {
                    // Never fail out of a pause — just stay paused until asked again.
                    publishPaused(targetSeconds)
                } else {
                    // Never actually started: nothing to fail or log, it just stands down.
                    clearActiveRun()
                    mutableStartMissed.value = true
                    mutablePhase.value = TimerPhase.Idle
                }
                return
            }
        }

        // The session starts when the phone first goes down, not when Start was tapped: a
        // Pomodoro round can wait a long while for that flip after its break.
        if (!resuming) sessionStartedAtMillis = nowMillis()

        if (config.practice) {
            runPracticeLoop(config, category)
            return
        }

        while (true) {
            val canFail = canFail(targetSeconds)

            if (orientationState.value == OrientationState.FACE_DOWN) {
                mutablePhase.value = TimerPhase.Running(elapsedSeconds, targetSeconds, canFail)

                // Race the tick against a pickup so a flip mid-second registers instantly.
                val tickStarted = clockMillis()
                val untilNextSecond = tickIntervalMillis - elapsedMillis % tickIntervalMillis
                val flippedMidTick = awaitOrientationChange(OrientationState.FACE_UP, untilNextSecond)
                if (!flippedMidTick) {
                    // Credit the time that really passed: with the CPU asleep, a tick can fire
                    // long after it was due, and counting it as one second made sessions drag.
                    elapsedMillis += (clockMillis() - tickStarted).coerceAtLeast(0L)
                    elapsedSeconds = elapsedMillis / tickIntervalMillis

                    val justReachedTarget = targetSeconds != null && elapsedSeconds >= targetSeconds
                    if (justReachedTarget && !config.overtimeEnabled) {
                        // A late tick can overshoot; the session is exactly its target.
                        elapsedSeconds = targetSeconds!!
                        elapsedMillis = elapsedSeconds * tickIntervalMillis
                        emitCompleted(targetSeconds, category)
                        return
                    }
                } else {
                    // Pickup mid-tick: credit the partial second too, so jitter loses nothing.
                    elapsedMillis += (clockMillis() - tickStarted).coerceAtLeast(0L)
                    elapsedSeconds = elapsedMillis / tickIntervalMillis
                }
            } else {
                pickupCount += 1

                if (!canFail) {
                    // Overtime past the target, or freehand: no grace period — a pickup ends
                    // the session right now with whatever time has accumulated.
                    emitCompleted(targetSeconds, category)
                    return
                }

                val recovered = runGracePeriod(config, category)
                if (mutablePhase.value is TimerPhase.Completed) return
                if (!recovered) {
                    mutablePhase.value = TimerPhase.Failed(elapsedSeconds, targetSeconds)
                    return
                }
            }
        }
    }

    /**
     * Counts down [startupGracePeriodSeconds] right after [start] while waiting for the
     * phone to be flipped face down for the first time. Not a pickup — [pickupCount] is
     * untouched here.
     *
     * @return `true` the moment the phone goes face down, `false` if the countdown reaches
     *   zero while it's still face up.
     */
    private suspend fun runStartupGracePeriod(isResuming: Boolean): Boolean {
        var secondsLeft = startupGracePeriodSeconds

        while (secondsLeft > 0) {
            mutablePhase.value = TimerPhase.WaitingToStart(secondsLeft, isResuming)

            val flippedMidTick = awaitOrientationChange(OrientationState.FACE_DOWN, tickIntervalMillis)
            if (flippedMidTick) return true
            secondsLeft -= 1
        }

        return orientationState.value == OrientationState.FACE_DOWN
    }

    /**
     * No-pause mode: the clock ticks on a plain timer regardless of orientation, while a
     * child coroutine watches orientation purely to count pickups and keep
     * [TimerPhase.Running.isFaceDown] current for the UI.
     */
    /** The test drive's run: the clock keeps going whatever the orientation, counting pickups. */
    private suspend fun runPracticeLoop(config: SessionConfig, category: SessionCategory) = coroutineScope {
        val targetSeconds = config.targetSeconds

        val watcher = launch {
            var previous = orientationState.value
            orientationState.collect { current ->
                if (previous == OrientationState.FACE_DOWN && current == OrientationState.FACE_UP) {
                    pickupCount += 1
                }
                previous = current
                publishRunning(targetSeconds)
            }
        }

        while (true) {
            publishRunning(targetSeconds)
            delay(tickIntervalMillis)
            elapsedSeconds += 1

            val reachedTarget = targetSeconds != null && elapsedSeconds >= targetSeconds
            if (reachedTarget && !config.overtimeEnabled) {
                watcher.cancel()
                emitCompleted(targetSeconds, category)
                return@coroutineScope
            }
        }
    }

    /**
     * Counts down [gracePeriodSeconds] while the phone is face up. Only ever called while
     * `canFail` is true (see [runLoop]) — once it's false a pickup ends the session directly,
     * so [TimerPhase.GracePeriod.canFail] is always `true` for every state this emits.
     *
     * @return `true` the moment the phone is flipped back face down (caller resumes the
     *   run), `false` if the countdown reaches zero while still face up.
     */
    private suspend fun runGracePeriod(config: SessionConfig, category: SessionCategory): Boolean {
        val targetSeconds = config.targetSeconds
        var secondsLeft = gracePeriodSeconds

        while (secondsLeft > 0) {
            mutablePhase.value = TimerPhase.GracePeriod(elapsedSeconds, targetSeconds, secondsLeft, canFail = true)

            val tickStarted = clockMillis()
            val recoveredMidTick = awaitOrientationChange(OrientationState.FACE_DOWN, tickIntervalMillis)
            // The focus clock keeps running during the grace window (monotonic time).
            elapsedMillis += (clockMillis() - tickStarted).coerceAtLeast(0L)
            elapsedSeconds = elapsedMillis / tickIntervalMillis
            if (targetSeconds != null && elapsedSeconds >= targetSeconds && !config.overtimeEnabled) {
                elapsedSeconds = targetSeconds
                elapsedMillis = targetSeconds * tickIntervalMillis
                emitCompleted(targetSeconds, category)
                return true
            }
            if (recoveredMidTick) return true
            secondsLeft -= 1
        }

        return orientationState.value == OrientationState.FACE_DOWN
    }

    /**
     * Suspends until [orientationState] reaches [target], or returns `false` after
     * [withinMillis] if it never does. Checking the *current* value first means an
     * already-matching state resolves instantly instead of waiting for a fresh emission.
     */
    private suspend fun awaitOrientationChange(target: OrientationState, withinMillis: Long): Boolean {
        if (orientationState.value == target) return true
        val matched = withTimeoutOrNull(withinMillis) {
            orientationState.first { it == target }
        }
        return matched != null
    }

    private fun emitCompleted(targetSeconds: Long?, category: SessionCategory) {
        val result = SessionResult(
            startedAtEpochMillis = sessionStartedAtMillis,
            focusedSeconds = elapsedSeconds,
            pickupCount = pickupCount,
            category = category,
            endedAtEpochMillis = nowMillis(),
        )
        clearActiveRun()
        mutablePhase.value = TimerPhase.Completed(result)
    }

    companion object {
        const val DEFAULT_GRACE_PERIOD_SECONDS = 10
        const val DEFAULT_STARTUP_GRACE_PERIOD_SECONDS = 4
    }
}
