package com.dailyfocus.app.domain

import com.dailyfocus.app.data.db.ExerciseExecution
import com.dailyfocus.app.data.db.ExerciseTarget
import kotlin.math.roundToInt

/** Pure rules for exercise targets and progress. */
object ExerciseProgress {
    /** Total target in the exercise's own unit: reps, seconds or km. */
    fun goal(e: ExerciseExecution): Double = when (e.target) {
        ExerciseTarget.REPS -> (e.setsPlanned.coerceAtLeast(1) * e.reps.coerceAtLeast(1)).toDouble()
        ExerciseTarget.TIME -> (e.setsPlanned.coerceAtLeast(1) * e.targetSec.coerceAtLeast(1)).toDouble()
        ExerciseTarget.DISTANCE -> e.targetKm.coerceAtLeast(0.01)
    }

    fun done(e: ExerciseExecution): Double = when (e.target) {
        ExerciseTarget.REPS -> e.repsDone.toDouble()
        ExerciseTarget.TIME -> e.secDone.toDouble()
        ExerciseTarget.DISTANCE -> e.kmDone
    }

    fun fraction(e: ExerciseExecution): Float = (done(e) / goal(e)).coerceIn(0.0, 1.0).toFloat()

    /** Reached when the logged amount meets the goal (tiny tolerance for km rounding). */
    fun isMet(e: ExerciseExecution): Boolean = done(e) + 1e-6 >= goal(e)

    /** Whole sets finished, derived from the logged amount. */
    fun setsFromProgress(e: ExerciseExecution): Int = when (e.target) {
        ExerciseTarget.REPS -> (e.repsDone / e.reps.coerceAtLeast(1)).coerceAtMost(e.setsPlanned)
        ExerciseTarget.TIME -> (e.secDone / e.targetSec.coerceAtLeast(1)).coerceAtMost(e.setsPlanned)
        ExerciseTarget.DISTANCE -> if (isMet(e)) e.setsPlanned else 0
    }

    /** Applies newly logged values and recomputes sets/completed. Values are totals, never negative. */
    fun withProgress(e: ExerciseExecution, reps: Int? = null, sec: Int? = null, km: Double? = null): ExerciseExecution {
        val u = e.copy(
            repsDone = (reps ?: e.repsDone).coerceAtLeast(0),
            secDone = (sec ?: e.secDone).coerceAtLeast(0),
            kmDone = ((km ?: e.kmDone).coerceAtLeast(0.0) * 100).roundToInt() / 100.0,
        )
        return u.copy(setsDone = setsFromProgress(u), completed = isMet(u))
    }

    /** One more set done: adds one set's worth (or [reps] actually done for rep exercises). */
    fun addSet(e: ExerciseExecution, reps: Int? = null): ExerciseExecution = when (e.target) {
        ExerciseTarget.REPS -> withProgress(e, reps = e.repsDone + (reps ?: e.reps.coerceAtLeast(1)))
        ExerciseTarget.TIME -> withProgress(e, sec = e.secDone + e.targetSec.coerceAtLeast(1))
        ExerciseTarget.DISTANCE -> withProgress(e, km = e.targetKm)
    }

    fun fillToGoal(e: ExerciseExecution): ExerciseExecution = when (e.target) {
        ExerciseTarget.REPS -> withProgress(e, reps = maxOf(e.repsDone, goal(e).toInt()))
        ExerciseTarget.TIME -> withProgress(e, sec = maxOf(e.secDone, goal(e).toInt()))
        ExerciseTarget.DISTANCE -> withProgress(e, km = maxOf(e.kmDone, e.targetKm))
    }

    fun clock(sec: Int): String = if (sec >= 3600) "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60) else "%d:%02d".format(sec / 60, sec % 60)

    fun km(v: Double): String = if (v == v.toLong().toDouble()) "${v.toLong()}" else String.format(java.util.Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    /** "18 / 30 reps", "6:00 / 15:00", "1.2 / 3 km". */
    fun label(e: ExerciseExecution): String = when (e.target) {
        ExerciseTarget.REPS -> "${e.repsDone} / ${goal(e).toInt()} reps · ${e.setsDone}/${e.setsPlanned} sets"
        ExerciseTarget.TIME -> "${clock(e.secDone)} / ${clock(goal(e).toInt())}" + if (e.setsPlanned > 1) " · ${e.setsDone}/${e.setsPlanned} rounds" else ""
        ExerciseTarget.DISTANCE -> "${km(e.kmDone)} / ${km(e.targetKm)} km"
    }

    fun remainingSummary(list: List<ExerciseExecution>): String {
        val left = list.filter { !it.completed }
        return "${left.size} of ${list.size} exercises not finished: " + left.take(3).joinToString { it.name } + if (left.size > 3) "…" else ""
    }
}
