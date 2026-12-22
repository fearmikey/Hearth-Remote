package com.fearmikey.hearthremote.remote

import com.fearmikey.hearthremote.core.api.VolumeCapabilities
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Moves the TV's volume to the slider's level with Volume Up/Down presses, the same path as the
 * −/+ buttons.
 *
 * Why presses and not Companion SetVolume: on a real Apple TV that controls the TV's volume over
 * HDMI-CEC, dragging with SetVolume did nothing while the −/+ presses worked. CEC has no absolute
 * volume, only relative steps, so the Apple TV most likely acknowledges SetVolume without the TV
 * following. Presses work on every setup where the buttons do.
 *
 * Pure state machine, no clock or coroutines inside: the caller feeds the TV's reported level
 * ([onLevel]) and the slider's target ([retarget]), asks [next] what to do at a given time, and
 * performs the [Action] (press a key and report [pressDone], wait until a time or until something
 * changes, or idle).
 *
 * How it steps: the first press of a session measures the TV's step size (the first level change
 * after it). After that each burst sends the presses needed for the rest of the distance (at most
 * [maxBurst], one every [pressIntervalMs]), waits until the level has moved by the expected amount
 * or, once it moved at all, has been quiet for [quietMs] (at most [maxWaitMs] after the last
 * press), re-learns the step from what moved, and
 * plans again. It stops when the level is within half a step of the target, after [maxPresses]
 * presses in one gesture, when a burst moved nothing (the TV is at its limit or isn't following),
 * after a second overshoot for the same target, or when the TV stops reporting a level.
 */
class VolumeStepper(
    initialStep: Float = DEFAULT_STEP,
    private val maxPresses: Int = 50,
    private val maxBurst: Int = 10,
    private val pressIntervalMs: Long = 130,
    private val quietMs: Long = 400,
    private val maxWaitMs: Long = 1_500,
) {
    sealed interface Action {
        data class Press(val up: Boolean) : Action
        /** Nothing to do before [untilMs]; wake earlier when the level or the target changes. */
        data class Wait(val untilMs: Long) : Action
        /** Idle until the next [retarget]. */
        data object Done : Action
    }

    enum class Stop { REACHED, CAP, STUCK, OVERSHOOT, NO_LEVEL, CANCELLED }

    private enum class Phase { IDLE, PLAN, BURST, SETTLE }

    /** The TV's volume step (0..1 per press); learned from what each burst moved. Kept for the session. */
    var step: Float = initialStep
        private set
    /** True once a press has been seen to move the level. */
    var learned: Boolean = false
        private set
    /** Why the last gesture ended; null while stepping or before the first gesture. */
    var stopReason: Stop? = null
        private set
    /** Presses sent in the current gesture. */
    var presses: Int = 0
        private set
    val active: Boolean get() = phase != Phase.IDLE

    private var phase = Phase.IDLE
    private var level: Float? = null
    private var target: Float? = null
    private var up = true
    private var burstSize = 0
    private var burstSent = 0
    private var burstStart = 0f
    private var nextPressAt = Long.MIN_VALUE
    private var lastPressAt = Long.MIN_VALUE
    private var lastChangeAt = Long.MIN_VALUE
    private var misses = 0
    private var lastPlanUp: Boolean? = null
    private var lastPlanTarget: Float? = null
    private var overshoots = 0
    /** The gesture gave up (cap, TV not following, overshoot): further moves wait for a new finger-down. */
    private var halted = false

    /** A new finger-down on the slider: fresh press budget, overshoot count and halt; the learned step stays. */
    fun newGesture() {
        presses = 0
        overshoots = 0
        misses = 0
        lastPlanUp = null
        lastPlanTarget = null
        halted = false
    }

    /** The slider asks for [level] (0..1); starts stepping when idle, otherwise the next plan uses it. */
    fun retarget(level: Float) {
        target = level.coerceIn(0f, 1f)
        if (phase == Phase.IDLE && !halted) {
            stopReason = null
            phase = Phase.PLAN
        }
    }

    /** The TV reported [reported] at [nowMs] (null: it no longer reports a level). */
    fun onLevel(reported: Float?, nowMs: Long) {
        if (reported != level) {
            level = reported
            lastChangeAt = nowMs
        }
        if (reported == null && phase != Phase.IDLE) stop(Stop.NO_LEVEL)
    }

    /**
     * The press asked for by the last [Action.Press] finished at [nowMs] (the TV acknowledged it).
     * The quiet window starts here: a slow round trip must not count as "the level stopped moving".
     */
    fun pressDone(nowMs: Long) {
        if (nowMs > lastPressAt) lastPressAt = nowMs
    }

    /** Stop stepping (the user pressed −/+, the session closed). */
    fun cancel() {
        if (phase != Phase.IDLE) stop(Stop.CANCELLED)
    }

    fun next(nowMs: Long): Action {
        if (phase == Phase.IDLE) return Action.Done
        val l = level ?: return stop(Stop.NO_LEVEL)
        val t = target ?: return stop(Stop.CANCELLED)
        return when (phase) {
            Phase.IDLE -> Action.Done
            Phase.PLAN -> plan(l, t, nowMs)
            Phase.BURST -> burst(l, t, nowMs)
            Phase.SETTLE -> settle(l, t, nowMs)
        }
    }

    private fun plan(l: Float, t: Float, nowMs: Long): Action {
        val diff = t - l
        if (abs(diff) <= step / 2) return stop(Stop.REACHED)
        if (presses >= maxPresses) return stop(Stop.CAP)
        val goUp = diff > 0
        // Same target, other direction: the last burst overshot. Correct once, then accept the level.
        if (lastPlanUp != null && lastPlanUp != goUp && lastPlanTarget == t) {
            overshoots++
            if (overshoots > 1) return stop(Stop.OVERSHOOT)
        }
        lastPlanUp = goUp
        lastPlanTarget = t
        up = goUp
        val needed = max(1, (abs(diff) / step).roundToInt())
        burstSize = if (learned) minOf(needed, maxBurst, maxPresses - presses) else 1
        burstSent = 0
        burstStart = l
        phase = Phase.BURST
        nextPressAt = max(nextPressAt, nowMs)
        return burst(l, t, nowMs)
    }

    private fun burst(l: Float, t: Float, nowMs: Long): Action {
        // The target moved (finger still dragging): stop pressing once the level we expect is close enough.
        val expected = burstStart + sign() * burstSent * step
        if ((t - expected) * sign() <= step / 2) {
            if (burstSent == 0) return plan(l, t, nowMs)
            phase = Phase.SETTLE
            return settle(l, t, nowMs)
        }
        if (nowMs < nextPressAt) return Action.Wait(nextPressAt)
        presses++
        burstSent++
        lastPressAt = nowMs
        nextPressAt = nowMs + pressIntervalMs
        if (burstSent >= burstSize) phase = Phase.SETTLE
        return Action.Press(up)
    }

    private fun settle(l: Float, t: Float, nowMs: Long): Action {
        val moved = (l - burstStart) * sign()
        val reachedExpected = if (learned) moved >= burstSent * step - step / 2 else moved > MIN_OBSERVABLE
        // "Quiet" ends a burst only once something moved: a slow report (busy phone, slow CEC
        // round trip) must not look like a TV at its limit. With no movement at all, wait the full
        // [maxWaitMs] before calling it stuck.
        val movedSome = moved > MIN_OBSERVABLE
        val quietSince = max(lastPressAt, lastChangeAt)
        val quiet = movedSome && nowMs - quietSince >= quietMs
        val timedOut = nowMs - lastPressAt >= maxWaitMs
        if (!reachedExpected && !quiet && !timedOut) {
            val quietAt = if (movedSome) quietSince + quietMs else Long.MAX_VALUE
            return Action.Wait(min(quietAt, lastPressAt + maxWaitMs))
        }
        if (moved > MIN_OBSERVABLE) {
            step = (moved / burstSent).coerceIn(MIN_STEP, MAX_STEP)
            learned = true
            misses = 0
        } else {
            // Nothing moved: the TV is at its limit or isn't following. Before the step is known,
            // allow one more single press in case the first update got lost.
            misses++
            if (learned || misses >= 2) return stop(Stop.STUCK)
        }
        phase = Phase.PLAN
        return plan(l, t, nowMs)
    }

    private fun sign(): Float = if (up) 1f else -1f

    private fun stop(reason: Stop): Action {
        phase = Phase.IDLE
        stopReason = reason
        halted = reason == Stop.CAP || reason == Stop.STUCK || reason == Stop.OVERSHOOT
        return Action.Done
    }

    companion object {
        /**
         * Step assumed before the first press measures it. Only decides whether a tiny drag is worth
         * a press: TVs over HDMI-CEC usually step 1 %, pyatv's fake 5 %, AirPlay speakers ~6 %.
         */
        const val DEFAULT_STEP = 0.02f
        const val MIN_STEP = 0.005f
        const val MAX_STEP = 0.25f
        /** Smaller level changes count as no change (float noise). */
        const val MIN_OBSERVABLE = 0.002f
    }
}

/**
 * Watches whether the TV's reported volume level follows the volume presses.
 *
 * On a real Apple TV that controls the TV's volume over HDMI-CEC, Volume −/+ presses changed the
 * TV's real volume, but the level the Apple TV reported stayed at 48 % the whole time: CEC has no
 * absolute volume, so the Apple TV reports a fixed, made-up level. A slider (and a percentage)
 * would only show a number that means nothing there, and stepping toward it can't work.
 *
 * [Change.MOVED]: the level changed between two reports of one session ([onLevel]); that is the
 * proof that the level is real (the slider may show). The first report of a session is only a
 * baseline. [Change.MARK]: [minPresses] acknowledged presses in a row in the same direction
 * ([onPress]) with no level change by [settleMs] after the last one ([checkAt], [check]), unless
 * the level was already at the end the presses push toward (0 % for −, 100 % for +). Pure, time
 * passed in; the caller turns the changes into a per-TV [VolumeMark] ([volumeMarkAfter]) and passes
 * a stored static mark as [initiallyStatic] on the next connect.
 */
class VolumeStaticDetector(
    initiallyStatic: Boolean = false,
    private val settleMs: Long = 1_500,
    private val minPresses: Int = 2,
) {
    enum class Change { MARK, MOVED }

    /** True while the TV's reported level is believed to be fixed (presses don't move it). */
    var static: Boolean = initiallyStatic
        private set

    private var level: Float? = null
    private var runUp: Boolean? = null
    private var runStart: Float? = null
    private var runCount = 0
    private var lastPressAt = Long.MIN_VALUE

    /** A new connection: the next report is a baseline, not a change. */
    fun newSession() {
        level = null
        resetRun()
    }

    /** The TV reported [reported] (null: no level); returns [Change.MOVED] when it differs from the last report. */
    fun onLevel(reported: Float?): Change? {
        val prev = level
        level = reported
        if (reported == null || prev == null) {
            resetRun()
            return null
        }
        if (abs(reported - prev) <= VolumeStepper.MIN_OBSERVABLE) return null
        resetRun()
        static = false
        return Change.MOVED
    }

    /** A Volume Up/Down press (button, phone key or slider step) was acknowledged at [nowMs]. */
    fun onPress(up: Boolean, nowMs: Long) {
        val l = level
        val atLimit = l != null && if (up) l >= 1f - VolumeStepper.MIN_OBSERVABLE else l <= VolumeStepper.MIN_OBSERVABLE
        if (l == null || static || atLimit) {
            resetRun()
            return
        }
        if (runUp != up || runStart == null) {
            runUp = up
            runStart = l
            runCount = 0
        }
        runCount++
        lastPressAt = maxOf(lastPressAt, nowMs)
    }

    /** When [check] can decide, or null when no run of presses is waiting for the level. */
    fun checkAt(): Long? = if (!static && runCount >= minPresses) lastPressAt + settleMs else null

    /** Returns [Change.MARK] when the presses' settle time passed without the level moving. */
    fun check(nowMs: Long): Change? {
        val at = checkAt() ?: return null
        if (nowMs < at) return null
        val l = level
        val start = runStart
        resetRun()
        if (l == null || start == null || abs(l - start) > VolumeStepper.MIN_OBSERVABLE) return null
        static = true
        return Change.MARK
    }

    private fun resetRun() {
        runUp = null
        runStart = null
        runCount = 0
        lastPressAt = Long.MIN_VALUE
    }
}

/**
 * What the app remembers per TV about the level it reports (DeviceStore), so the slider can only
 * ever appear, never show up and then vanish.
 */
enum class VolumeMark {
    /** Nothing known yet: no slider until the TV announces absolute volume or the level is seen moving. */
    UNKNOWN,

    /** The level was seen moving, or the TV announced absolute volume over AirPlay: slider. */
    LIVE,

    /** The TV announced relative-only (or no) volume over AirPlay (HDMI-CEC): no slider. */
    STATIC_ANNOUNCED,

    /** Volume presses were seen not to move the reported level ([VolumeStaticDetector]): no slider. */
    STATIC_SEEN,
}

/**
 * May the slider show (when the TV also reports a level)? [caps] is what the TV announced over the
 * AirPlay now-playing link in this session (null: no AirPlay pairing, or not announced).
 * RELATIVE/NONE: never. ABSOLUTE/BOTH: yes, unless this TV's level was seen not to follow presses.
 * Unknown: only once the level was seen moving ([VolumeMark.LIVE]); by default hidden.
 */
fun volumeSliderAllowed(caps: VolumeCapabilities?, mark: VolumeMark): Boolean = when (caps) {
    VolumeCapabilities.RELATIVE, VolumeCapabilities.NONE -> false
    VolumeCapabilities.ABSOLUTE, VolumeCapabilities.BOTH -> mark != VolumeMark.STATIC_SEEN
    null -> mark == VolumeMark.LIVE
}

/** The TV announced [caps]: the new mark (a seen-static mark wins; it is cleared only by a moving level). */
fun volumeMarkAfter(mark: VolumeMark, caps: VolumeCapabilities?): VolumeMark = when {
    caps == null || mark == VolumeMark.STATIC_SEEN -> mark
    caps == VolumeCapabilities.ABSOLUTE || caps == VolumeCapabilities.BOTH -> VolumeMark.LIVE
    else -> VolumeMark.STATIC_ANNOUNCED
}

/**
 * The detector reported [change] while the TV's announced capabilities are [caps]: the new mark.
 * MARK always records the static level. MOVED makes the TV live, except while it announces
 * relative-only volume (then the next connect would show the slider and hide it again once the
 * announcement arrives).
 */
fun volumeMarkAfter(mark: VolumeMark, change: VolumeStaticDetector.Change?, caps: VolumeCapabilities?): VolumeMark = when (change) {
    null -> mark
    VolumeStaticDetector.Change.MARK -> VolumeMark.STATIC_SEEN
    VolumeStaticDetector.Change.MOVED ->
        if (caps == VolumeCapabilities.RELATIVE || caps == VolumeCapabilities.NONE) mark else VolumeMark.LIVE
}

/**
 * What the slider shows: nothing when the TV doesn't report a level (the layout stays as before),
 * otherwise the optimistic level while dragging or stepping, else the TV's.
 */
fun shownVolume(reported: Float?, optimistic: Float?): Float? = if (reported == null) null else optimistic ?: reported

/**
 * The percentage next to the slider: the finger's level while dragging, otherwise the TV's real
 * level (it counts up or down while the presses go out, then matches where the TV settled).
 */
fun volumeLabel(reported: Float?, optimistic: Float?, dragging: Boolean): Float? =
    if (reported == null) null else if (dragging && optimistic != null) optimistic else reported

/** 0..1 as a whole percentage, clamped. */
fun volumePercent(level: Float): Int = (level.coerceIn(0f, 1f) * 100).roundToInt()
