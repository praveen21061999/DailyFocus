package com.dailyfocus.app.domain

import com.dailyfocus.app.data.db.ActiveTimerState
import com.dailyfocus.app.data.db.Phase
import com.dailyfocus.app.data.db.TimerMode

/** Derived, display-ready timer values. Computed from persisted timestamps, never from tick counts. */
data class TimerSnapshot(
    val active: Boolean,
    val paused: Boolean,
    val phase: Phase,
    val phaseElapsedMs: Long,
    /** Remaining in a planned phase; null for open-ended phases. Negative values mean overtime. */
    val phaseRemainingMs: Long?,
    val phaseOvertimeMs: Long,
    val taskElapsedMs: Long,
    val pauseMs: Long,
)

object TimerMath {
    fun phaseElapsed(s: ActiveTimerState, now: Long): Long {
        val running = if (s.paused || s.mode == TimerMode.NONE) 0L else (now - s.phaseStartedAt).coerceAtLeast(0L)
        return s.phaseAccumMs + running
    }

    fun snapshot(s: ActiveTimerState?, now: Long): TimerSnapshot {
        if (s == null || s.mode == TimerMode.NONE) {
            return TimerSnapshot(false, false, Phase.RUNNING, 0, null, 0, 0, 0)
        }
        val elapsed = phaseElapsed(s, now)
        val remaining = if (s.phasePlannedMs > 0) s.phasePlannedMs - elapsed else null
        val overtime = if (remaining != null && remaining < 0) -remaining else 0L
        val pause = if (s.paused && s.pausedAt != null) (now - s.pausedAt).coerceAtLeast(0) else 0
        return TimerSnapshot(
            active = true, paused = s.paused, phase = s.phase, phaseElapsedMs = elapsed,
            phaseRemainingMs = remaining, phaseOvertimeMs = overtime,
            taskElapsedMs = if (s.taskStartedAt > 0) (now - s.taskStartedAt).coerceAtLeast(0) else 0,
            pauseMs = pause,
        )
    }

    /** Wall-clock time at which the current planned phase reaches zero, or null. */
    fun phaseEndsAt(s: ActiveTimerState): Long? {
        if (s.mode == TimerMode.NONE || s.paused || s.phasePlannedMs <= 0) return null
        return s.phaseStartedAt + (s.phasePlannedMs - s.phaseAccumMs)
    }

    /** Which break follows the [completedFocusCount]-th completed focus session. */
    fun breakAfter(completedFocusCount: Int, longEvery: Int): Phase =
        if (completedFocusCount > 0 && longEvery > 0 && completedFocusCount % longEvery == 0) Phase.LONG_BREAK else Phase.SHORT_BREAK

    fun isBreakPhase(p: Phase) = p == Phase.SHORT_BREAK || p == Phase.LONG_BREAK || p == Phase.BREAK || p == Phase.WORKOUT_REST
}
