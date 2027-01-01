package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.ComboMode
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.RuntimeState
import com.example.pa_aggressive_reminders.data.Trigger
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

data class EvalResult(
    val routineToShow: Routine?,
    val updatedState: RuntimeState,
    /** When to evaluate again even if nothing else happens, or null if no time is known. */
    val nextWakeAtMillis: Long?,
)

/** Decides which routine is due. All times are epoch milliseconds; time windows are read in the given zone. */
object RoutineEvaluator {

    fun intervalMillis(frequencyPerHour: Int): Long = 3_600_000L / frequencyPerHour.coerceIn(1, 60)

    fun isRoutineActive(
        routine: Routine,
        state: RuntimeState,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = isRoutineActive(routine, state, Instant.ofEpochMilli(nowMs).atZone(zone))

    private fun isRoutineActive(routine: Routine, state: RuntimeState, now: ZonedDateTime): Boolean {
        if (!routine.enabled || routine.triggers.isEmpty()) return false
        return when (routine.comboMode) {
            ComboMode.ALL -> routine.triggers.all { isTriggerActive(it, state, now) }
            ComboMode.ANY -> routine.triggers.any { isTriggerActive(it, state, now) }
        }
    }

    /**
     * Queues due routines in FIFO order and picks the first one if [canShowOverlay] and nothing is showing.
     * The picked routine stays queued, so it isn't lost if its overlay never gets shown.
     */
    fun evaluate(
        routines: List<Routine>,
        state: RuntimeState,
        nowMs: Long,
        currentlyShowingRoutineId: String?,
        canShowOverlay: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): EvalResult {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val candidates = routines
            .filter { it.id != currentlyShowingRoutineId && isRoutineActive(it, state, now) }
            .associateBy { it.id }
        val stillQueued = state.pendingRoutineIds.filter { it in candidates }
        val newlyDue = candidates.values.filter { dueAtMillis(it, state)?.let { dueAt -> nowMs >= dueAt } ?: true }
        val pending = (stillQueued + newlyDue.map { it.id }).distinct()

        val intervalEnds = candidates.values.filter { it.id !in pending }.mapNotNull { dueAtMillis(it, state) }
        val enabledTriggers = routines.filter { it.enabled }.flatMap { it.triggers }
        val thresholdCrossings = enabledTriggers.filterIsInstance<Trigger.AppUsage>()
            .mapNotNull { thresholdAtMillis(it, state) }
        val timeWindowStarts = enabledTriggers.filterIsInstance<Trigger.TimeWindow>()
            .mapNotNull { TimeWindowEvaluator.nextStartMillis(it, now) }

        return EvalResult(
            routineToShow = pending.firstOrNull()
                ?.takeIf { canShowOverlay && currentlyShowingRoutineId == null }
                ?.let(candidates::getValue),
            updatedState = state.copy(pendingRoutineIds = pending),
            nextWakeAtMillis = (intervalEnds + thresholdCrossings + timeWindowStarts).filter { it > nowMs }.minOrNull(),
        )
    }

    fun markDismissed(state: RuntimeState, routineId: String, nowMs: Long): RuntimeState = state.copy(
        lastDismissedAtMillis = state.lastDismissedAtMillis + (routineId to nowMs),
        pendingRoutineIds = state.pendingRoutineIds - routineId,
    )

    private fun isTriggerActive(trigger: Trigger, state: RuntimeState, now: ZonedDateTime): Boolean = when (trigger) {
        is Trigger.AppUsage -> thresholdAtMillis(trigger, state)?.let { now.toInstant().toEpochMilli() >= it } ?: false
        is Trigger.TimeWindow -> TimeWindowEvaluator.isActive(trigger, now)
        is Trigger.LocationGeofence -> trigger.id in state.insideGeofenceTriggerIds
        // Stored but not evaluated yet.
        is Trigger.PhoneUnlock -> false
    }

    /** Null while the trigger's apps aren't in use. */
    private fun thresholdAtMillis(trigger: Trigger.AppUsage, state: RuntimeState): Long? =
        state.usageStreakStartedAtMillis[trigger.id]?.let { it + trigger.thresholdMinutes.coerceAtLeast(1) * 60_000L }

    /** Null if the routine was never dismissed, which makes it due right away. */
    private fun dueAtMillis(routine: Routine, state: RuntimeState): Long? =
        state.lastDismissedAtMillis[routine.id]?.let { it + intervalMillis(routine.frequencyPerHour) }
}
