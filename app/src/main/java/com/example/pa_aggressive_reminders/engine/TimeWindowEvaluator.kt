package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.Trigger
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Matches each checked day on its own: an overnight window covers that day's early morning and late evening. */
object TimeWindowEvaluator {

    fun isActive(trigger: Trigger.TimeWindow, now: ZonedDateTime): Boolean {
        if (trigger.start == trigger.end || now.dayOfWeek !in trigger.days) return false
        val time = now.toLocalTime()
        return if (trigger.start < trigger.end) {
            time >= trigger.start && time < trigger.end
        } else {
            time >= trigger.start || time < trigger.end
        }
    }

    /** The first start strictly after [now], or null if the window never opens. */
    fun nextStartMillis(trigger: Trigger.TimeWindow, now: ZonedDateTime): Long? {
        if (trigger.days.isEmpty() || trigger.start == trigger.end) return null
        val nowMs = now.toInstant().toEpochMilli()
        val isOvernight = trigger.start > trigger.end

        // Day 7 is today's weekday again, for when today's start has already passed.
        for (offset in 0L..7L) {
            val date = now.toLocalDate().plusDays(offset)
            if (date.dayOfWeek !in trigger.days) continue

            val starts = buildList {
                // A window ending at 00:00 has no early-morning part.
                if (isOvernight && trigger.end > LocalTime.MIN) {
                    addAll(startsOn(date, LocalTime.MIN, trigger.end, now.zone))
                }
                addAll(startsOn(date, trigger.start, trigger.end.takeUnless { isOvernight }, now.zone))
            }
            starts.map { it.toInstant().toEpochMilli() }.filter { it > nowMs }.minOrNull()?.let { return it }
        }
        return null
    }

    /** Usually one instant, but two if clocks repeat [start], and maybe none if they skip it. */
    private fun startsOn(
        date: LocalDate,
        start: LocalTime,
        endExclusive: LocalTime?,
        zone: ZoneId,
    ): List<ZonedDateTime> {
        val local = LocalDateTime.of(date, start)
        val transition = zone.rules.getTransition(local)
        if (transition != null && transition.isGap) {
            // The window opens as soon as the clocks jump, unless they jump past all of it.
            val afterGap = transition.instant.atZone(zone)
            val isInWindow = afterGap.toLocalDate() == date &&
                (endExclusive == null || afterGap.toLocalTime() < endExclusive)
            return if (isInWindow) listOf(afterGap) else emptyList()
        }
        return zone.rules.getValidOffsets(local).map { ZonedDateTime.ofLocal(local, zone, it) }
    }
}
