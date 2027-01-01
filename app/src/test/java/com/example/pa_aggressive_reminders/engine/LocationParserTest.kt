package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.LocationIssue
import com.example.pa_aggressive_reminders.engine.ParsedLocation.AddressQuery
import com.example.pa_aggressive_reminders.engine.ParsedLocation.Coordinates
import com.example.pa_aggressive_reminders.engine.ParsedLocation.ShortLink
import com.example.pa_aggressive_reminders.engine.ParsedLocation.Unusable
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocationParserTest {

    private val alicante = Coordinates(38.3452, -0.4815)
    private val notFound = Unusable(LocationIssue.NOT_FOUND)
    private val invalidLink = Unusable(LocationIssue.INVALID_LINK)

    @Test
    fun plainCoordinates() {
        for (text in listOf("38.3452,-0.4815", " 38.3452 , -0.4815 ", "+38.3452,-0.4815")) {
            assertEquals(text, alicante, LocationParser.parse(text))
        }
        assertEquals(Coordinates(-90.0, 180.0), LocationParser.parse("-90,180"))
    }

    @Test
    fun outOfRangeCoordinatesAreRejected() {
        for (text in listOf("90.1,0", "-91,0", "0,180.5", "0,-181")) {
            assertEquals(text, notFound, LocationParser.parse(text))
        }
        assertEquals(invalidLink, LocationParser.parse("https://www.google.com/maps?q=95,10"))
        assertEquals(invalidLink, LocationParser.parse("geo:95,10"))
    }

    @Test
    fun outOfRangePinFallsBackToTheNextCoordinates() {
        assertEquals(alicante, LocationParser.parse("https://www.google.com/maps/@38.3452,-0.4815,17z/data=!3d95.0!4d10.0"))
    }

    @Test
    fun exactPinBeatsCameraCenter() {
        val url = "https://www.google.com/maps/place/Estanco+Centro/@38.34,-0.48,17z/" +
            "data=!3m1!4b1!4m6!3m5!1s0x0:0x0!8m2!3d38.3452!4d-0.4815!16s"

        assertEquals(alicante.copy(label = "Estanco Centro"), LocationParser.parse(url))
    }

    @Test
    fun cameraCenterIsUsedWithoutAPin() {
        assertEquals(alicante, LocationParser.parse("https://www.google.es/maps/@38.3452,-0.4815,15z?entry=ttu"))
    }

    @Test
    fun queryParameters() {
        for (query in listOf(
            "q=38.3452,-0.4815",
            "q=38.3452%2C-0.4815&z=17",
            "ll=38.3452,-0.4815",
            "api=1&query=38.3452%2C+-0.4815",
            "api=1&destination=38.3452,-0.4815",
        )) {
            assertEquals(query, alicante, LocationParser.parse("https://www.google.com/maps?$query"))
        }
        assertEquals(alicante, LocationParser.parse("http://maps.google.com/?q=38.3452,-0.4815"))
        assertEquals(alicante, LocationParser.parse("https://maps.google.com?q=38.3452,-0.4815"))
    }

    @Test
    fun droppedPinInThePath() {
        assertEquals(alicante, LocationParser.parse("https://www.google.com/maps/search/38.3452,+-0.4815?entry=tts"))
        assertEquals(
            alicante,
            LocationParser.parse("https://www.google.com/maps/place/38.3452,-0.4815/@38.34,-0.48,17z"),
        )
    }

    @Test
    fun geoUris() {
        assertEquals(alicante, LocationParser.parse("geo:38.3452,-0.4815"))
        assertEquals(alicante, LocationParser.parse("geo:38.3452,-0.4815;u=35?z=17"))
        assertEquals(alicante.copy(label = "Estanco 1"), LocationParser.parse("geo:0,0?q=38.3452,-0.4815(Estanco%201)"))
        assertEquals(AddressQuery("Calle Mayor 1", "Calle Mayor 1"), LocationParser.parse("geo:0,0?q=Calle+Mayor+1"))
        assertEquals(invalidLink, LocationParser.parse("geo:nowhere"))
    }

    @Test
    fun placeLabelIsDecoded() {
        val url = "https://www.google.com/maps/place/Estanco+N%C2%BA+5+%26+Tabacos/@38.3452,-0.4815,17z"

        assertEquals(alicante.copy(label = "Estanco Nº 5 & Tabacos"), LocationParser.parse(url))
    }

    @Test
    fun malformedEscapesAreKeptAsText() {
        assertEquals(
            alicante.copy(label = "100%_Tabaco"),
            LocationParser.parse("https://www.google.com/maps/place/100%_Tabaco/@38.3452,-0.4815,17z"),
        )
    }

    @Test
    fun mapsLinkWithOnlyTextNeedsGeocoding() {
        val expected = AddressQuery("Estanco Centro, Alicante", label = "Estanco Centro, Alicante")

        for (url in listOf(
            "https://www.google.com/maps/place/Estanco+Centro,+Alicante/data=!4m2!3m1!1s0x0:0x0",
            "https://maps.google.com?q=Estanco+Centro,+Alicante&ftid=0x0:0x0&entry=gps",
            "https://www.google.com/maps/search/?api=1&query=Estanco%20Centro%2C%20Alicante",
        )) {
            assertEquals(url, expected, LocationParser.parse(url))
        }
    }

    @Test
    fun shortLinksNeedExpanding() {
        for (url in listOf("https://maps.app.goo.gl/AbC123", "https://goo.gl/maps/AbC123", "https://maps.app.goo.gl/a?g_st=ic")) {
            assertEquals(url, ShortLink(url), LocationParser.parse(url))
        }
    }

    @Test
    fun otherLinksAreUnsupported() {
        for (url in listOf(
            "https://example.com/maps/@38.3452,-0.4815,17z",
            "https://www.google.com/search?q=estanco",
            "https://www.google.com/maps",
            "https://www.google.com/maps?cid=123",
            "http://maps.app.goo.gl/AbC123",
            "https://maps.app.goo.gl/",
            "https://goo.gl/AbC123",
            "https://maps.app.goo.gl@evil.com/a",
            "ftp://www.google.com/maps/@38.3452,-0.4815,17z",
        )) {
            assertEquals(url, invalidLink, LocationParser.parse(url))
        }
    }

    @Test
    fun anythingElseIsAnAddress() {
        for (text in listOf("Calle Mayor 1, 03002 Alicante", "asdf", "12")) {
            assertEquals(AddressQuery(text), LocationParser.parse(text))
        }
    }

    @Test
    fun redirectsStayOnGoogleMapsHosts() {
        for (url in listOf(
            "https://maps.app.goo.gl/a",
            "https://goo.gl/maps/a",
            "https://maps.google.com/?q=a",
            "https://maps.google.com?q=a",
            "https://www.google.com/maps/place/a",
            "https://google.es/maps",
            "https://WWW.Google.co.uk/maps",
            "https://www.google.com.mx/maps",
        )) {
            assertTrue(url, LocationParser.isAllowedMapsRedirectUrl(url))
        }
        for (url in listOf(
            "http://www.google.com/maps/place/a",
            "https://google.com.evil.com/maps",
            "https://evilgoogle.com/maps",
            "https://google.evil/maps",
            "https://accounts.google.com/maps",
            "https://www.google.com@evil.com/maps",
            "https://www.google.com:8443/maps",
            "https://www.google.com\\@evil.com/maps",
            "intent://maps.google.com/#Intent;end",
            "/maps/place/a",
            "",
        )) {
            assertFalse(url, LocationParser.isAllowedMapsRedirectUrl(url))
        }
    }

    @Test
    fun canonicalUrlUsesPlainDecimals() {
        val base = "https://www.google.com/maps/search/?api=1&query="

        assertEquals("${base}38.3452,-0.4815", LocationParser.canonicalMapsUrl(38.3452, -0.4815))
        assertEquals("${base}38.6,0.0005", LocationParser.canonicalMapsUrl(38.6, 0.0005))
        assertEquals("${base}40,0", LocationParser.canonicalMapsUrl(40.0, 0.0))
    }
}
