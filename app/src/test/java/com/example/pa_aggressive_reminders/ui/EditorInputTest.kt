package com.example.pa_aggressive_reminders.ui

import com.example.pa_aggressive_reminders.data.LocationEntry
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class EditorInputTest {

    @Test
    fun numberInputKeepsDigitsAndCapsAtMaximum() {
        val cleaned = listOf("", "-5", "007", "60", "61", "99999999999").map { cleanNumberInput(it, 0..60) }

        assertEquals(listOf("", "5", "7", "60", "60", "60"), cleaned)
    }

    @Test
    fun numberOutsideRangeIsRejected() {
        assertEquals(1, parseNumberInput("1", 1..60))
        assertNull(parseNumberInput("0", 1..60))
        assertNull(parseNumberInput("", 1..60))
    }

    @Test
    fun equalTimesMoveEndByHalfAnHour() {
        assertEquals(LocalTime.of(9, 30), separateEnd(LocalTime.of(9, 0), LocalTime.of(9, 0)))
        assertEquals(LocalTime.of(0, 15), separateEnd(LocalTime.of(23, 45), LocalTime.of(23, 45)))
        assertEquals(LocalTime.of(7, 0), separateEnd(LocalTime.of(22, 0), LocalTime.of(7, 0)))
    }

    @Test
    fun pastedLinesAreTrimmedAndDeduplicatedInOrder() {
        val existing = listOf(LocationEntry(addressOrCoords = "Shop 1", label = "Kept"))

        val locations = addLocationLines(existing, "  Shop 2 \r\n\n   \nShop 1\nShop 3\nShop 2\n")

        assertEquals(existing.first(), locations.first())
        assertEquals(listOf("Shop 1", "Shop 2", "Shop 3"), locations.map { it.addressOrCoords })
    }

    @Test
    fun linesWithCoordinatesAreResolvedImmediately() {
        val placeUrl = "https://www.google.com/maps/place/Estanco+Centro/@38.34,-0.48,17z/data=!8m2!3d38.3452!4d-0.4815"

        val (plain, place) = addLocationLines(emptyList(), "38.3452, -0.4815\n$placeUrl")

        assertEquals(listOf(38.3452, -0.4815, ""), listOf(plain.latitude, plain.longitude, plain.label))
        assertEquals(listOf(38.3452, -0.4815, "Estanco Centro"), listOf(place.latitude, place.longitude, place.label))
        assertEquals(placeUrl, place.addressOrCoords)
    }

    @Test
    fun otherLinesWaitForALookup() {
        val lines = listOf("Calle Mayor 1, Alicante", "https://maps.app.goo.gl/AbC123", "95, 10", "https://example.com")

        for (location in addLocationLines(emptyList(), lines.joinToString("\n"))) {
            assertFalse(location.addressOrCoords, location.isResolved)
            assertNull(location.addressOrCoords, location.lookupIssue)
        }
    }

    @Test
    fun hundredsOfPastedLinesAreAllKept() {
        assertEquals(250, addLocationLines(emptyList(), List(250) { "Shop $it" }.joinToString("\n")).size)
    }
}
