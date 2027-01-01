package com.example.pa_aggressive_reminders.ui

import com.example.pa_aggressive_reminders.data.LocationEntry
import com.example.pa_aggressive_reminders.engine.LocationParser
import com.example.pa_aggressive_reminders.engine.ParsedLocation
import java.time.LocalTime

/** Keeps only digits and caps them at the end of [range]. Values below its start stay, so typing isn't disrupted. */
internal fun cleanNumberInput(input: String, range: IntRange): String {
    val digits = input.filter { it in '0'..'9' }
    if (digits.isEmpty()) return ""
    return (digits.toIntOrNull() ?: range.last).coerceAtMost(range.last).toString()
}

/** Null if [text] is empty or outside [range]. */
internal fun parseNumberInput(text: String, range: IntRange): Int? = text.toIntOrNull()?.takeIf { it in range }

/** Moves [end] 30 minutes past [start] if they are equal, wrapping past midnight. */
internal fun separateEnd(start: LocalTime, end: LocalTime): LocalTime = if (start == end) start.plusMinutes(30) else end

/** Appends each new, non-blank line of [text] to [existing], with coordinates if it contains them. */
internal fun addLocationLines(existing: List<LocationEntry>, text: String): List<LocationEntry> {
    val known = existing.mapTo(mutableSetOf()) { it.addressOrCoords }
    return existing + text.lines().map(String::trim)
        .filter { it.isNotEmpty() && known.add(it) }
        .map(::newLocation)
}

private fun newLocation(text: String): LocationEntry = when (val parsed = LocationParser.parse(text)) {
    is ParsedLocation.Coordinates -> LocationEntry(
        addressOrCoords = text,
        label = parsed.label,
        latitude = parsed.latitude,
        longitude = parsed.longitude,
    )

    else -> LocationEntry(addressOrCoords = text)
}
