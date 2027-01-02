package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.ComboMode
import com.example.pa_aggressive_reminders.data.MessageOrder
import com.example.pa_aggressive_reminders.data.NagMessage
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.engine.PhoneUnlockIssue.CONFLICTS_WITH_EXISTING_ANY
import com.example.pa_aggressive_reminders.engine.PhoneUnlockIssue.DUPLICATE_TRIGGER_IN_ROUTINE
import com.example.pa_aggressive_reminders.engine.PhoneUnlockIssue.MUST_COMBINE_WITH_ALL
import com.example.pa_aggressive_reminders.engine.PhoneUnlockIssue.SECOND_STANDALONE_ROUTINE
import java.time.DayOfWeek
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneUnlockPolicyTest {

    private val window = Trigger.TimeWindow("t", setOf(DayOfWeek.MONDAY), LocalTime.of(9, 0), LocalTime.of(17, 0))
    private val others = listOf(
        window,
        Trigger.LocationGeofence("g"),
        Trigger.AppUsage("u", setOf("com.a"), thresholdMinutes = 5),
    )
    private val standalone = routine("standalone", ComboMode.ALL, unlock("p1"))
    private val withAll = routine("all", ComboMode.ALL, unlock("p2"), window)
    private val withAny = routine("any", ComboMode.ANY, unlock("p3"), window)

    @Test
    fun routinesWithoutPhoneUnlockAreAlwaysAllowed() {
        for (mode in ComboMode.entries) {
            val candidate = routine("r", mode, *others.toTypedArray())

            assertNull(PhoneUnlockPolicy.findIssue(candidate, listOf(standalone, withAll, withAny)))
            assertNull(PhoneUnlockPolicy.findIssue(candidate.copy(triggers = emptyList()), listOf(standalone)))
        }
    }

    @Test
    fun firstPhoneUnlockRoutineMayUseAnyCombination() {
        val unrelated = routine("unrelated", ComboMode.ANY, window)

        for (candidate in listOf(standalone, standalone.copy(comboMode = ComboMode.ANY), withAll, withAny)) {
            assertNull(candidate.id, PhoneUnlockPolicy.findIssue(candidate, listOf(unrelated)))
        }
    }

    @Test
    fun onlyOneStandaloneRoutineIsAllowed() {
        for (mode in ComboMode.entries) {
            val second = routine("second", mode, unlock("p"))

            assertEquals(SECOND_STANDALONE_ROUTINE, PhoneUnlockPolicy.findIssue(second, listOf(standalone)))
        }
    }

    @Test
    fun secondaryRoutineMustUseAll() {
        for (other in others) {
            val candidate = routine("second", ComboMode.ALL, unlock("p"), other)

            assertNull("$other", PhoneUnlockPolicy.findIssue(candidate, listOf(standalone)))
            assertEquals(
                "$other",
                MUST_COMBINE_WITH_ALL,
                PhoneUnlockPolicy.findIssue(candidate.copy(comboMode = ComboMode.ANY), listOf(standalone)),
            )
        }
    }

    @Test
    fun standaloneRoutineConflictsWithExistingAny() {
        assertEquals(CONFLICTS_WITH_EXISTING_ANY, PhoneUnlockPolicy.findIssue(standalone, listOf(withAll, withAny)))
        assertNull(PhoneUnlockPolicy.findIssue(standalone, listOf(withAll)))
    }

    @Test
    fun combinedRoutinesMayCoexistWithoutAStandaloneOne() {
        assertNull(PhoneUnlockPolicy.findIssue(withAny, listOf(withAll, withAny.copy(id = "any2"))))
        assertNull(PhoneUnlockPolicy.findIssue(withAll, listOf(withAny)))
    }

    @Test
    fun creationOrderDoesNotMatter() {
        val routines = listOf(standalone, standalone.copy(id = "standalone2"), withAll, withAny)

        for (a in routines) {
            for (b in routines.filter { it.id != a.id }) {
                assertEquals(
                    "${a.id} and ${b.id}",
                    PhoneUnlockPolicy.findIssue(a, listOf(b)) == null,
                    PhoneUnlockPolicy.findIssue(b, listOf(a)) == null,
                )
            }
        }
    }

    @Test
    fun disabledRoutinesCount() {
        val disabled = standalone.copy(enabled = false)

        assertEquals(
            SECOND_STANDALONE_ROUTINE,
            PhoneUnlockPolicy.findIssue(standalone.copy(id = "second"), listOf(disabled)),
        )
        assertEquals(MUST_COMBINE_WITH_ALL, PhoneUnlockPolicy.findIssue(withAny, listOf(disabled)))
        assertEquals(
            SECOND_STANDALONE_ROUTINE,
            PhoneUnlockPolicy.findIssue(disabled.copy(id = "second"), listOf(standalone)),
        )
    }

    @Test
    fun editingTheStandaloneRoutineIsAllowed() {
        val edited = standalone.copy(
            title = "New title",
            enabled = false,
            triggers = listOf(Trigger.PhoneUnlock("p1", listOf(NagMessage("New")), MessageOrder.SHUFFLED)),
        )

        assertNull(PhoneUnlockPolicy.findIssue(edited, listOf(standalone, withAll)))
    }

    @Test
    fun duplicateTriggersInOneRoutineAreRejected() {
        val twice = routine("r", ComboMode.ALL, unlock("p1"), unlock("p2"))

        assertEquals(DUPLICATE_TRIGGER_IN_ROUTINE, PhoneUnlockPolicy.findIssue(twice, emptyList()))
        assertEquals(
            DUPLICATE_TRIGGER_IN_ROUTINE,
            PhoneUnlockPolicy.findIssue(twice.copy(triggers = twice.triggers + window), emptyList()),
        )
        // Saved before this was checked: still counts as standalone.
        assertEquals(SECOND_STANDALONE_ROUTINE, PhoneUnlockPolicy.findIssue(standalone, listOf(twice)))
    }

    private fun unlock(id: String) = Trigger.PhoneUnlock(id, listOf(NagMessage("Hi")))

    private fun routine(id: String, mode: ComboMode, vararg triggers: Trigger) =
        Routine(id = id, title = id, triggers = triggers.toList(), comboMode = mode)
}
