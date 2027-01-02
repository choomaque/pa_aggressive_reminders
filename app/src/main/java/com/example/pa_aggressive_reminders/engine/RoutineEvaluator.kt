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
    /** Whether a phone unlock triggered [routineToShow], so it shows one of its unlock messages. */
    val showUnlockMessage: Boolean = false,
)

/** Decides which routine is due. All times are epoch milliseconds; time windows are read in the given zone. */
object RoutineEvaluator {

    fun intervalMillis(frequencyPerHour: Int): Long = 3_600_000L / frequencyPerHour.coerceIn(1, 60)

    fun isRoutineActive(
        routine: Routine,
        state: RuntimeState,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        phoneUnlocked: Boolean = false,
    ): Boolean = isRoutineActive(routine, state, Instant.ofEpochMilli(nowMs).atZone(zone), phoneUnlocked)

    private fun isRoutineActive(
        routine: Routine,
        state: RuntimeState,
        now: ZonedDateTime,
        phoneUnlocked: Boolean,
    ): Boolean {
        if (!routine.enabled || routine.triggers.isEmpty()) return false
        val unlocked = phoneUnlocked || routine.id in state.pendingUnlockRoutineIds
        return when (routine.comboMode) {
            ComboMode.ALL -> routine.triggers.all { isTriggerActive(it, state, now, unlocked) }
            ComboMode.ANY -> routine.triggers.any { isTriggerActive(it, state, now, unlocked) }
        }
    }

    /**
     * Queues due routines in FIFO order and picks the first one if [canShowOverlay] and nothing is showing.
     * The picked routine stays queued, so it isn't lost if its overlay never gets shown.
     *
     * [phoneUnlocked] is true only for the evaluation that an unlock causes. Routines queued by it stay due until they
     * are dismissed. For all others the unlock is lost.
     */
    fun evaluate(
        routines: List<Routine>,
        state: RuntimeState,
        nowMs: Long,
        currentlyShowingRoutineId: String?,
        canShowOverlay: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        phoneUnlocked: Boolean = false,
    ): EvalResult {
        val now = Instant.ofEpochMilli(nowMs).atZone(zone)
        val candidates = routines
            .filter { it.id != currentlyShowingRoutineId && isRoutineActive(it, state, now, phoneUnlocked) }
            .associateBy { it.id }
        val stillQueued = state.pendingRoutineIds.filter { it in candidates }
        val newlyDue = candidates.values.filter { dueAtMillis(it, state)?.let { dueAt -> nowMs >= dueAt } ?: true }
        val pending = (stillQueued + newlyDue.map { it.id }).distinct()

        val pendingUnlock = routines.filter { routine ->
            val wasLatched = routine.id in state.pendingUnlockRoutineIds
            val staysLatched = when (routine.id) {
                currentlyShowingRoutineId -> wasLatched
                in pending -> wasLatched || phoneUnlocked
                else -> false
            }
            staysLatched && routine.enabled && routine.triggers.any { it is Trigger.PhoneUnlock }
        }.mapTo(mutableSetOf()) { it.id }
        val updatedState = state.copy(pendingRoutineIds = pending, pendingUnlockRoutineIds = pendingUnlock)

        // Routines that were only active because of the unlock won't be due again without another one.
        val intervalEnds = candidates.values
            .filter { it.id !in pending && isRoutineActive(it, updatedState, now, phoneUnlocked = false) }
            .mapNotNull { dueAtMillis(it, state) }
        val enabledTriggers = routines.filter { it.enabled }.flatMap { it.triggers }
        val thresholdCrossings = enabledTriggers.filterIsInstance<Trigger.AppUsage>()
            .mapNotNull { thresholdAtMillis(it, state) }
        val timeWindowStarts = enabledTriggers.filterIsInstance<Trigger.TimeWindow>()
            .mapNotNull { TimeWindowEvaluator.nextStartMillis(it, now) }

        val routineToShow = pending.firstOrNull()
            ?.takeIf { canShowOverlay && currentlyShowingRoutineId == null }
            ?.let(candidates::getValue)
        return EvalResult(
            routineToShow = routineToShow,
            updatedState = updatedState,
            nextWakeAtMillis = (intervalEnds + thresholdCrossings + timeWindowStarts).filter { it > nowMs }.minOrNull(),
            showUnlockMessage = routineToShow != null && routineToShow.id in pendingUnlock,
        )
    }

    fun markDismissed(state: RuntimeState, routineId: String, nowMs: Long): RuntimeState = state.copy(
        lastDismissedAtMillis = state.lastDismissedAtMillis + (routineId to nowMs),
        pendingRoutineIds = state.pendingRoutineIds - routineId,
        pendingUnlockRoutineIds = state.pendingUnlockRoutineIds - routineId,
    )

    private fun isTriggerActive(
        trigger: Trigger,
        state: RuntimeState,
        now: ZonedDateTime,
        phoneUnlocked: Boolean,
    ): Boolean = when (trigger) {
        is Trigger.AppUsage -> thresholdAtMillis(trigger, state)?.let { now.toInstant().toEpochMilli() >= it } ?: false
        is Trigger.TimeWindow -> TimeWindowEvaluator.isActive(trigger, now)
        is Trigger.LocationGeofence -> trigger.id in state.insideGeofenceTriggerIds
        is Trigger.PhoneUnlock -> phoneUnlocked
    }

    /** Null while the trigger's apps aren't in use. */
    private fun thresholdAtMillis(trigger: Trigger.AppUsage, state: RuntimeState): Long? =
        state.usageStreakStartedAtMillis[trigger.id]?.let { it + trigger.thresholdMinutes.coerceAtLeast(1) * 60_000L }

    /** Null if the routine was never dismissed, which makes it due right away. */
    private fun dueAtMillis(routine: Routine, state: RuntimeState): Long? =
        state.lastDismissedAtMillis[routine.id]?.let { it + intervalMillis(routine.frequencyPerHour) }
}
