package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.engine.UsageEventType.ACTIVITY_RESUMED
import com.example.pa_aggressive_reminders.engine.UsageEventType.KEYGUARD_SHOWN
import com.example.pa_aggressive_reminders.engine.UsageEventType.OTHER
import com.example.pa_aggressive_reminders.engine.UsageEventType.SCREEN_NON_INTERACTIVE
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageStreakTrackerTest {

    private val ab = Trigger.AppUsage(id = "ab", packageNames = setOf("com.a", "com.b"), thresholdMinutes = 5)
    private val bc = Trigger.AppUsage(id = "bc", packageNames = setOf("com.b", "com.c"), thresholdMinutes = 5)

    private val none = emptyMap<String, Long>()

    @Test
    fun resumingTargetAppStartsStreak() {
        assertEquals(mapOf("ab" to 100L), apply(resumed(100, "com.a")))
    }

    @Test
    fun resumingOtherAppDoesNotStartStreak() {
        assertEquals(none, apply(resumed(100, "com.other")))
    }

    @Test
    fun switchingBetweenTargetAppsKeepsStreakStart() {
        assertEquals(mapOf("ab" to 100L), apply(resumed(100, "com.a"), resumed(180_100, "com.b")))
    }

    @Test
    fun streakContinuesFromEarlierCall() {
        assertEquals(mapOf("ab" to 100L), apply(resumed(500, "com.b"), current = mapOf("ab" to 100L)))
        assertEquals(mapOf("ab" to 100L), apply(current = mapOf("ab" to 100L)))
    }

    @Test
    fun leavingTargetAppsResetsStreakWithoutGrace() {
        assertEquals(none, apply(resumed(100, "com.a"), resumed(200, "com.other")))
        assertEquals(
            mapOf("ab" to 201L),
            apply(resumed(100, "com.a"), resumed(200, "com.other"), resumed(201, "com.a")),
        )
    }

    @Test
    fun screenOffOrKeyguardResetsEveryStreak() {
        for (type in listOf(SCREEN_NON_INTERACTIVE, KEYGUARD_SHOWN)) {
            val streaks = apply(
                resumed(100, "com.b"),
                UsageEventRecord(200, type, "android"),
                triggers = listOf(ab, bc),
            )

            assertEquals(type.name, none, streaks)
        }
    }

    @Test
    fun otherEventsAreIgnored() {
        val streaks = apply(
            resumed(100, "com.a"),
            UsageEventRecord(200, OTHER, "com.a"),
            UsageEventRecord(201, OTHER, "com.other"),
            UsageEventRecord(202, ACTIVITY_RESUMED, null),
        )

        assertEquals(mapOf("ab" to 100L), streaks)
    }

    @Test
    fun overlappingTriggersAreTrackedSeparately() {
        val streaks = apply(
            resumed(100, "com.a"),
            resumed(200, "com.b"),
            triggers = listOf(ab, bc),
        )
        assertEquals(mapOf("ab" to 100L, "bc" to 200L), streaks)

        assertEquals(mapOf("bc" to 200L), apply(resumed(300, "com.c"), triggers = listOf(ab, bc), current = streaks))
    }

    @Test
    fun eventsAreReplayedInTimeOrder() {
        assertEquals(
            mapOf("ab" to 300L),
            apply(resumed(300, "com.a"), resumed(100, "com.a"), resumed(200, "com.other")),
        )
    }

    @Test
    fun streaksOfRemovedTriggersAreDropped() {
        assertEquals(mapOf("ab" to 100L), apply(current = mapOf("ab" to 100L, "gone" to 50L)))
    }

    private fun resumed(timeMs: Long, packageName: String) = UsageEventRecord(timeMs, ACTIVITY_RESUMED, packageName)

    private fun apply(
        vararg events: UsageEventRecord,
        triggers: List<Trigger.AppUsage> = listOf(ab),
        current: Map<String, Long> = emptyMap(),
    ) = UsageStreakTracker.applyEvents(triggers, current, events.toList())
}
