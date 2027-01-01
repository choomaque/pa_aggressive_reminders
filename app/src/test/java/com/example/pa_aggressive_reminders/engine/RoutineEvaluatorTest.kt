package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.ComboMode
import com.example.pa_aggressive_reminders.data.LocationEntry
import com.example.pa_aggressive_reminders.data.NagMessage
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.RuntimeState
import com.example.pa_aggressive_reminders.data.Trigger
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutineEvaluatorTest {

    /** Tuesday 2023-11-14 22:13:20 in [zone]. */
    private val now = 1_700_000_000_000L
    private val zone = ZoneOffset.UTC
    private val minute = 60_000L

    /** Both have been in use for 10 minutes: [met] is past its threshold, [unmet] is not. */
    private val met = usage("met", thresholdMinutes = 5)
    private val unmet = usage("unmet", thresholdMinutes = 15)
    private val state = RuntimeState(
        usageStreakStartedAtMillis = mapOf("met" to now - 10 * minute, "unmet" to now - 10 * minute),
    )

    private val first = Routine(id = "r1", title = "First", triggers = listOf(met), frequencyPerHour = 60)
    private val second = Routine(id = "r2", title = "Second", triggers = listOf(met), frequencyPerHour = 60)

    @Test
    fun intervalClampsFrequency() {
        assertEquals(
            listOf(60 * minute, 60 * minute, 30 * minute, minute, minute),
            listOf(0, 1, 2, 60, 99).map(RoutineEvaluator::intervalMillis),
        )
    }

    @Test
    fun disabledOrTriggerlessRoutinesAreInactive() {
        assertTrue(isActive(first))
        assertFalse(isActive(first.copy(enabled = false)))
        for (mode in ComboMode.entries) {
            assertFalse(isActive(first.copy(triggers = emptyList(), comboMode = mode)))
        }
    }

    @Test
    fun stubTriggersNeverActivate() {
        val unlock = Trigger.PhoneUnlock("p", listOf(NagMessage("Hi")))

        for (mode in ComboMode.entries) {
            assertFalse("$mode", isActive(first.copy(triggers = listOf(unlock), comboMode = mode)))
        }
    }

    @Test
    fun locationRoutineFiresOnlyInsideItsGeofences() {
        val routine = first.copy(triggers = listOf(place("g")))

        assertEquals(routine, evaluate(listOf(routine), insideGeofence("g")).routineToShow)
        assertNull(evaluate(listOf(routine), insideGeofence("other")).routineToShow)
        assertNull(evaluate(listOf(routine)).routineToShow)
    }

    @Test
    fun comboModeCombinesLocationWithUsageAndTimeWindow() {
        val inside = place("g")
        val outside = place("other")
        val satisfied = listOf(met, window("22:00", "23:00"))
        val unsatisfied = listOf(unmet, window("23:00", "23:30"))
        fun isActive(mode: ComboMode, vararg triggers: Trigger) = RoutineEvaluator.isRoutineActive(
            first.copy(triggers = triggers.toList(), comboMode = mode),
            insideGeofence("g"),
            now,
            zone,
        )

        for (other in satisfied) {
            assertTrue("$other", isActive(ComboMode.ALL, inside, other))
            assertFalse("$other", isActive(ComboMode.ALL, outside, other))
            assertTrue("$other", isActive(ComboMode.ANY, outside, other))
        }
        for (other in unsatisfied) {
            assertFalse("$other", isActive(ComboMode.ALL, inside, other))
            assertTrue("$other", isActive(ComboMode.ANY, inside, other))
            assertFalse("$other", isActive(ComboMode.ANY, outside, other))
        }
    }

    @Test
    fun comboModeCombinesTriggers() {
        val mixed = first.copy(triggers = listOf(met, unmet))

        assertFalse(isActive(mixed.copy(comboMode = ComboMode.ALL)))
        assertTrue(isActive(mixed.copy(comboMode = ComboMode.ANY)))
        assertTrue(isActive(first.copy(triggers = listOf(met, met), comboMode = ComboMode.ALL)))
        assertFalse(isActive(first.copy(triggers = listOf(unmet, unmet), comboMode = ComboMode.ANY)))
    }

    @Test
    fun timeWindowRoutineFiresOnlyInsideItsWindow() {
        val inside = first.copy(triggers = listOf(window("22:00", "23:00")))
        val outside = first.copy(triggers = listOf(window("23:00", "23:30")))

        assertEquals(inside, evaluate(listOf(inside)).routineToShow)
        assertNull(evaluate(listOf(outside)).routineToShow)
    }

    @Test
    fun timeWindowIsReadInTheGivenZone() {
        val routine = first.copy(triggers = listOf(window("22:00", "23:00")))

        assertTrue(RoutineEvaluator.isRoutineActive(routine, state, now, zone))
        assertFalse(RoutineEvaluator.isRoutineActive(routine, state, now, ZoneOffset.ofHours(1)))
    }

    @Test
    fun comboModeCombinesTimeWindowWithUsage() {
        val open = window("22:00", "23:00")
        val closed = window("23:00", "23:30")
        fun isActive(mode: ComboMode, vararg triggers: Trigger) =
            isActive(first.copy(triggers = triggers.toList(), comboMode = mode))

        assertTrue(isActive(ComboMode.ALL, open, met))
        assertFalse(isActive(ComboMode.ALL, open, unmet))
        assertFalse(isActive(ComboMode.ALL, closed, met))
        assertTrue(isActive(ComboMode.ANY, open, unmet))
        assertTrue(isActive(ComboMode.ANY, closed, met))
        assertFalse(isActive(ComboMode.ANY, closed, unmet))
    }

    @Test
    fun usageActivatesExactlyAtThreshold() {
        fun activeAfter(elapsedMs: Long, thresholdMinutes: Int) = RoutineEvaluator.isRoutineActive(
            first.copy(triggers = listOf(usage("u", thresholdMinutes))),
            RuntimeState(usageStreakStartedAtMillis = mapOf("u" to now - elapsedMs)),
            now,
        )

        assertFalse(activeAfter(5 * minute - 1, thresholdMinutes = 5))
        assertTrue(activeAfter(5 * minute, thresholdMinutes = 5))
        assertFalse(activeAfter(minute - 1, thresholdMinutes = 0))
        assertTrue(activeAfter(minute, thresholdMinutes = 0))
        assertFalse(RoutineEvaluator.isRoutineActive(first, RuntimeState(), now))
    }

    @Test
    fun firesImmediatelyUnlessRecentlyDismissed() {
        assertEquals(first, evaluate(listOf(first)).routineToShow)
        assertEquals(first, evaluate(listOf(first), dismissed(first, now - minute)).routineToShow)

        val waiting = evaluate(listOf(first), dismissed(first, now - minute + 1))
        assertNull(waiting.routineToShow)
        assertEquals(emptyList<String>(), waiting.updatedState.pendingRoutineIds)
        assertEquals(now + 1, waiting.nextWakeAtMillis)
    }

    @Test
    fun collidingRoutinesShowInFifoOrder() {
        val routines = listOf(first, second)

        val initial = evaluate(routines)
        assertEquals(first, initial.routineToShow)
        assertEquals(listOf("r1", "r2"), initial.updatedState.pendingRoutineIds)

        val whileShowing = evaluate(routines, initial.updatedState, showing = "r1")
        assertNull(whileShowing.routineToShow)
        assertEquals(listOf("r2"), whileShowing.updatedState.pendingRoutineIds)

        val afterClose = evaluate(routines, RoutineEvaluator.markDismissed(whileShowing.updatedState, "r1", now))
        assertEquals(second, afterClose.routineToShow)
        assertEquals(listOf("r2"), afterClose.updatedState.pendingRoutineIds)
    }

    @Test
    fun queueOrderBeatsListOrderAndHasNoDuplicates() {
        val result = evaluate(listOf(first, second), state.copy(pendingRoutineIds = listOf("r2", "r2")))

        assertEquals(second, result.routineToShow)
        assertEquals(listOf("r2", "r1"), result.updatedState.pendingRoutineIds)
    }

    @Test
    fun staleRoutinesLeaveTheQueue() {
        val disabled = first.copy(id = "off", enabled = false)
        val inactive = first.copy(id = "idle", triggers = listOf(unmet))
        val queued = state.copy(pendingRoutineIds = listOf("deleted", "off", "idle", "r2"))

        val result = evaluate(listOf(disabled, inactive, second), queued)

        assertEquals(second, result.routineToShow)
        assertEquals(listOf("r2"), result.updatedState.pendingRoutineIds)
    }

    @Test
    fun deferredRoutineStaysQueuedUntilOverlayCanShow() {
        val deferred = evaluate(listOf(first), canShow = false)
        assertNull(deferred.routineToShow)
        assertEquals(listOf("r1"), deferred.updatedState.pendingRoutineIds)

        assertEquals(first, evaluate(listOf(first), deferred.updatedState).routineToShow)
    }

    @Test
    fun markDismissedRecordsTimeAndDequeues() {
        val dismissed = RoutineEvaluator.markDismissed(state.copy(pendingRoutineIds = listOf("r1", "r2")), "r1", now)

        assertEquals(mapOf("r1" to now), dismissed.lastDismissedAtMillis)
        assertEquals(listOf("r2"), dismissed.pendingRoutineIds)
        assertEquals(state.usageStreakStartedAtMillis, dismissed.usageStreakStartedAtMillis)
    }

    @Test
    fun nextWakeIsTheEarliestUpcomingTime() {
        val waitingForThreshold = second.copy(triggers = listOf(unmet))
        val thresholdAt = now + 5 * minute

        assertEquals(thresholdAt, evaluate(listOf(waitingForThreshold)).nextWakeAtMillis)
        assertEquals(
            now + minute,
            evaluate(listOf(first, waitingForThreshold), dismissed(first, now)).nextWakeAtMillis,
        )
        assertEquals(
            thresholdAt,
            evaluate(listOf(first.copy(frequencyPerHour = 1), waitingForThreshold), dismissed(first, now)).nextWakeAtMillis,
        )
    }

    @Test
    fun nextWakeIncludesTimeWindowStarts() {
        // In use for 10 of 15 minutes, so its threshold is 5 minutes away.
        val waitingForThreshold = second.copy(triggers = listOf(unmet))
        val opensIn100Seconds = second.copy(id = "soon", triggers = listOf(window("22:15", "23:00")))
        val opensIn400Seconds = second.copy(id = "later", triggers = listOf(window("22:20", "23:00")))
        val justDismissed = dismissed(first, now) // Due again in a minute.
        fun nextWakeIn(state: RuntimeState, vararg routines: Routine) =
            evaluate(routines.toList(), state).nextWakeAtMillis?.minus(now)

        assertEquals(100_000L, nextWakeIn(state, waitingForThreshold, opensIn100Seconds))
        assertEquals(5 * minute, nextWakeIn(state, waitingForThreshold, opensIn400Seconds))
        assertEquals(minute, nextWakeIn(justDismissed, first, waitingForThreshold, opensIn100Seconds))
        assertNull(nextWakeIn(state, opensIn100Seconds.copy(enabled = false)))
    }

    @Test
    fun nextWakeIsNullWithoutUpcomingTimes() {
        assertNull(evaluate(emptyList()).nextWakeAtMillis)
        assertNull(evaluate(listOf(first)).nextWakeAtMillis)
        assertNull(evaluate(listOf(second.copy(triggers = listOf(unmet), enabled = false))).nextWakeAtMillis)
        assertNull(evaluate(listOf(second.copy(triggers = listOf(unmet))), RuntimeState()).nextWakeAtMillis)
    }

    private fun window(start: String, end: String) =
        Trigger.TimeWindow("t", setOf(DayOfWeek.TUESDAY), LocalTime.parse(start), LocalTime.parse(end))

    private fun place(id: String) = Trigger.LocationGeofence(id, listOf(LocationEntry(addressOrCoords = "0,0")))

    private fun insideGeofence(id: String) = state.copy(insideGeofenceTriggerIds = setOf(id))

    private fun usage(id: String, thresholdMinutes: Int) = Trigger.AppUsage(id, setOf("com.a"), thresholdMinutes)

    private fun dismissed(routine: Routine, atMs: Long) = state.copy(lastDismissedAtMillis = mapOf(routine.id to atMs))

    private fun isActive(routine: Routine) = RoutineEvaluator.isRoutineActive(routine, state, now, zone)

    private fun evaluate(
        routines: List<Routine>,
        state: RuntimeState = this.state,
        showing: String? = null,
        canShow: Boolean = true,
    ) = RoutineEvaluator.evaluate(routines, state, now, showing, canShow, zone)
}
