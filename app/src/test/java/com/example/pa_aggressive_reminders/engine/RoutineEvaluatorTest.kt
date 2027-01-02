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

    private val unlock = Trigger.PhoneUnlock("p", listOf(NagMessage("Hi")))
    private val onUnlock = Routine(id = "unlock", title = "Unlock", triggers = listOf(unlock), frequencyPerHour = 60)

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
    fun unlockRoutineFiresOnlyOnUnlock() {
        for (mode in ComboMode.entries) {
            val routine = onUnlock.copy(comboMode = mode)

            val other = evaluate(listOf(routine))
            assertNull("$mode", other.routineToShow)
            assertFalse("$mode", other.showUnlockMessage)
            assertEquals("$mode", state, other.updatedState)

            val unlocked = evaluate(listOf(routine), phoneUnlocked = true)
            assertEquals("$mode", routine, unlocked.routineToShow)
            assertTrue("$mode", unlocked.showUnlockMessage)
            assertEquals("$mode", listOf("unlock"), unlocked.updatedState.pendingRoutineIds)
            assertEquals("$mode", setOf("unlock"), unlocked.updatedState.pendingUnlockRoutineIds)
            assertNull("$mode", unlocked.nextWakeAtMillis)
        }
        assertNull(evaluate(listOf(onUnlock.copy(enabled = false)), phoneUnlocked = true).routineToShow)
    }

    @Test
    fun throttledUnlockIsDroppedWithoutAWake() {
        val unlockAndUsage = onUnlock.copy(triggers = listOf(unlock, met), comboMode = ComboMode.ALL)

        for (routine in listOf(onUnlock, unlockAndUsage)) {
            val throttled = evaluate(listOf(routine), dismissed(routine, now - minute + 1), phoneUnlocked = true)
            assertNull(throttled.routineToShow)
            assertEquals(emptyList<String>(), throttled.updatedState.pendingRoutineIds)
            assertEquals(emptySet<String>(), throttled.updatedState.pendingUnlockRoutineIds)
            assertNull(throttled.nextWakeAtMillis)

            // Being due later isn't enough: it takes another unlock.
            assertNull(evaluate(listOf(routine), throttled.updatedState, at = now + minute).routineToShow)
            assertEquals(
                routine,
                evaluate(listOf(routine), throttled.updatedState, phoneUnlocked = true, at = now + minute).routineToShow,
            )
        }
    }

    @Test
    fun throttledAnyRoutineStillWakesForItsOtherTrigger() {
        val routine = onUnlock.copy(triggers = listOf(unlock, met), comboMode = ComboMode.ANY)

        val throttled = evaluate(listOf(routine), dismissed(routine, now), phoneUnlocked = true)

        assertEquals(now + minute, throttled.nextWakeAtMillis)
        assertEquals(emptySet<String>(), throttled.updatedState.pendingUnlockRoutineIds)
    }

    @Test
    fun queuedUnlockSurvivesOtherEvaluations() {
        val routines = listOf(first, onUnlock)
        val blocked = evaluate(routines, showing = "r1", canShow = false, phoneUnlocked = true)
        assertEquals(listOf("unlock"), blocked.updatedState.pendingRoutineIds)
        assertEquals(setOf("unlock"), blocked.updatedState.pendingUnlockRoutineIds)

        // The screen turns off and on again, then the usage poll runs.
        var current = blocked.updatedState
        repeat(3) { current = evaluate(routines, current, showing = "r1", canShow = false).updatedState }
        assertEquals(blocked.updatedState, current)

        val afterClose = evaluate(routines, RoutineEvaluator.markDismissed(current, "r1", now))
        assertEquals(onUnlock, afterClose.routineToShow)
        assertTrue(afterClose.showUnlockMessage)
    }

    @Test
    fun dismissingUnlockRoutineEndsItsLatch() {
        val shown = evaluate(listOf(onUnlock), phoneUnlocked = true).updatedState
        val whileShowing = evaluate(listOf(onUnlock), shown, showing = "unlock").updatedState
        assertEquals(emptyList<String>(), whileShowing.pendingRoutineIds)
        assertEquals(setOf("unlock"), whileShowing.pendingUnlockRoutineIds)

        val dismissed = RoutineEvaluator.markDismissed(whileShowing, "unlock", now)
        assertEquals(mapOf("unlock" to now), dismissed.lastDismissedAtMillis)
        assertEquals(emptySet<String>(), dismissed.pendingUnlockRoutineIds)

        val later = evaluate(listOf(onUnlock), dismissed, at = now + 2 * minute)
        assertNull(later.routineToShow)
        assertNull(later.nextWakeAtMillis)
    }

    @Test
    fun detachedUnlockRoutineStaysLatched() {
        val shown = evaluate(listOf(onUnlock), phoneUnlocked = true).updatedState
        val whileShowing = evaluate(listOf(onUnlock), shown, showing = "unlock").updatedState

        // The system removed the overlay: queued again, but not shown right away.
        val detached = evaluate(listOf(onUnlock), whileShowing, canShow = false)
        assertNull(detached.routineToShow)
        assertEquals(listOf("unlock"), detached.updatedState.pendingRoutineIds)
        assertEquals(setOf("unlock"), detached.updatedState.pendingUnlockRoutineIds)

        val next = evaluate(listOf(onUnlock), detached.updatedState)
        assertEquals(onUnlock, next.routineToShow)
        assertTrue(next.showUnlockMessage)
    }

    @Test
    fun staleUnlockLatchesAreDropped() {
        val latched = state.copy(pendingRoutineIds = listOf("unlock"), pendingUnlockRoutineIds = setOf("unlock"))
        val withoutUnlock = onUnlock.copy(triggers = listOf(met))

        for (showing in listOf(null, "unlock")) {
            for (routines in listOf(emptyList(), listOf(onUnlock.copy(enabled = false)), listOf(withoutUnlock))) {
                val result = evaluate(routines, latched, showing)
                assertEquals("$routines", emptySet<String>(), result.updatedState.pendingUnlockRoutineIds)
                assertFalse("$routines", result.showUnlockMessage)
            }
        }
    }

    @Test
    fun latchedRoutineThatIsNoLongerDueIsDroppedWithoutAWake() {
        // Shown and detached, then edited to a lower frequency.
        val latched = dismissed(onUnlock, now - 2 * minute).copy(pendingUnlockRoutineIds = setOf("unlock"))

        val result = evaluate(listOf(onUnlock.copy(frequencyPerHour = 1)), latched)

        assertEquals(emptySet<String>(), result.updatedState.pendingUnlockRoutineIds)
        assertNull(result.nextWakeAtMillis)
    }

    @Test
    fun queuedAllRoutineIsDroppedOnceItsOtherTriggerEnds() {
        val routine = onUnlock.copy(triggers = listOf(unlock, window("22:00", "23:00")), comboMode = ComboMode.ALL)
        val latched = evaluate(listOf(routine), canShow = false, phoneUnlocked = true).updatedState
        assertEquals(setOf("unlock"), latched.pendingUnlockRoutineIds)

        val afterWindow = evaluate(listOf(routine), latched, at = now + 60 * minute)

        assertNull(afterWindow.routineToShow)
        assertEquals(emptyList<String>(), afterWindow.updatedState.pendingRoutineIds)
        assertEquals(emptySet<String>(), afterWindow.updatedState.pendingUnlockRoutineIds)
    }

    @Test
    fun comboModeCombinesUnlockWithOtherTriggers() {
        val satisfied = listOf(met, window("22:00", "23:00"), place("g"))
        val unsatisfied = listOf(unmet, window("23:00", "23:30"), place("other"))
        fun isActive(mode: ComboMode, other: Trigger, phoneUnlocked: Boolean) = RoutineEvaluator.isRoutineActive(
            onUnlock.copy(triggers = listOf(unlock, other), comboMode = mode),
            insideGeofence("g"),
            now,
            zone,
            phoneUnlocked,
        )

        for (other in satisfied) {
            assertTrue("$other", isActive(ComboMode.ALL, other, phoneUnlocked = true))
            assertFalse("$other", isActive(ComboMode.ALL, other, phoneUnlocked = false))
            assertTrue("$other", isActive(ComboMode.ANY, other, phoneUnlocked = false))
        }
        for (other in unsatisfied) {
            assertFalse("$other", isActive(ComboMode.ALL, other, phoneUnlocked = true))
            assertTrue("$other", isActive(ComboMode.ANY, other, phoneUnlocked = true))
            assertFalse("$other", isActive(ComboMode.ANY, other, phoneUnlocked = false))
        }
    }

    @Test
    fun unlockMessageShowsWheneverAnUnlockIsInvolved() {
        val either = onUnlock.copy(triggers = listOf(unlock, window("22:00", "23:00")), comboMode = ComboMode.ANY)

        val byWindow = evaluate(listOf(either))
        assertEquals(either, byWindow.routineToShow)
        assertFalse(byWindow.showUnlockMessage)
        assertEquals(emptySet<String>(), byWindow.updatedState.pendingUnlockRoutineIds)

        val byBoth = evaluate(listOf(either), phoneUnlocked = true)
        assertEquals(either, byBoth.routineToShow)
        assertTrue(byBoth.showUnlockMessage)

        // Queued by its window while the screen was off, then the phone is unlocked.
        val queued = evaluate(listOf(either), canShow = false).updatedState
        assertTrue(evaluate(listOf(either), queued, phoneUnlocked = true).showUnlockMessage)

        // An unlock doesn't matter to routines without that trigger.
        val unrelated = evaluate(listOf(first), phoneUnlocked = true)
        assertEquals(first, unrelated.routineToShow)
        assertFalse(unrelated.showUnlockMessage)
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
        phoneUnlocked: Boolean = false,
        at: Long = now,
    ) = RoutineEvaluator.evaluate(routines, state, at, showing, canShow, zone, phoneUnlocked)
}
