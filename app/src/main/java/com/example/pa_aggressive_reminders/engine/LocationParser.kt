package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.LocationIssue
import java.math.BigDecimal
import java.net.URLDecoder

/** What a pasted line turned out to be. Only [Coordinates] is final; the others need a lookup or can't be used. */
sealed interface ParsedLocation {
    data class Coordinates(val latitude: Double, val longitude: Double, val label: String = "") : ParsedLocation

    /** Text for a geocoder: a street address, or the place name from a Google Maps link without coordinates. */
    data class AddressQuery(val query: String, val label: String = "") : ParsedLocation

    /** A shortened Google Maps link that has to be expanded first. */
    data class ShortLink(val url: String) : ParsedLocation

    data class Unusable(val issue: LocationIssue) : ParsedLocation
}

/** Reads locations offline, without any network or geocoder access. */
object LocationParser {

    private const val NUMBER = """[-+]?\d+(?:\.\d+)?"""
    private val CoordinatePair = Regex("""($NUMBER)\s*,\s*($NUMBER)""")
    private val ExactPin = Regex("""!3d($NUMBER)!4d($NUMBER)""")
    private val CameraCenter = Regex("""@($NUMBER),($NUMBER)""")
    private val PathText = Regex("""/(place|search)/([^/]+)""")
    private val GeoUri = Regex("""geo:($NUMBER),($NUMBER)[^?]*(?:\?(.*))?""", RegexOption.IGNORE_CASE)
    private val LabeledPair = Regex("""($NUMBER)\s*,\s*($NUMBER)\s*\((.*)\)""")

    /** The whole authority is captured, so user info or a port never passes for a trusted host. */
    private val WebUrl = Regex("""(https?)://([^/?#]+)([^?#]*)(?:\?([^#]*))?(?:#.*)?""", RegexOption.IGNORE_CASE)
    private val GoogleHost = Regex("""(?:(?:www|maps)\.)?google\.(?:com|[a-z]{2}|com?\.[a-z]{2})""")
    private val QueryKeys = listOf("q", "ll", "query", "destination")

    fun parse(text: String): ParsedLocation {
        val input = text.trim()
        CoordinatePair.matchEntire(input)?.let { match ->
            return coordinates(match) ?: ParsedLocation.Unusable(LocationIssue.NOT_FOUND)
        }
        return when {
            input.startsWith("geo:", ignoreCase = true) -> parseGeoUri(input)
            "://" in input -> parseWebUrl(input)
            else -> ParsedLocation.AddressQuery(input)
        }
    }

    /** True for the only places an expanded short link may lead to. */
    fun isAllowedMapsRedirectUrl(url: String): Boolean {
        val (scheme, host) = WebUrl.matchEntire(url)?.destructured ?: return false
        return scheme.equals("https", ignoreCase = true) &&
            (host.lowercase() in setOf("maps.app.goo.gl", "goo.gl") || isGoogleHost(host))
    }

    fun canonicalMapsUrl(latitude: Double, longitude: Double): String {
        // Double.toString() would write coordinates near zero as "5.0E-4", which Maps can't read.
        fun plain(degrees: Double) = BigDecimal.valueOf(degrees).stripTrailingZeros().toPlainString()
        return "https://www.google.com/maps/search/?api=1&query=${plain(latitude)},${plain(longitude)}"
    }

    private fun parseWebUrl(url: String): ParsedLocation {
        val (scheme, host, path, query) = WebUrl.matchEntire(url)?.destructured ?: return InvalidLink
        if (isShortLink(scheme, host, path)) return ParsedLocation.ShortLink(url)

        val isMaps = isGoogleHost(host) &&
            (host.startsWith("maps.", ignoreCase = true) || path == "/maps" || path.startsWith("/maps/"))
        if (!isMaps) return InvalidLink

        val pathMatch = PathText.find(path)
        val pathText = pathMatch?.let { decode(it.groupValues[2]).trim() }.orEmpty()
        val pathCoordinates = CoordinatePair.matchEntire(pathText)
        val label = if (pathMatch?.groupValues?.get(1) == "place" && pathCoordinates == null) pathText else ""
        val queryTexts = queryValues(query)

        val decodedPath = decode(path)
        val matches = sequence {
            yield(ExactPin.find(decodedPath))
            yield(pathCoordinates)
            yield(CameraCenter.find(decodedPath))
            for (text in queryTexts) yield(CoordinatePair.matchEntire(text))
        }
        matches.filterNotNull().firstNotNullOfOrNull { coordinates(it, label) }?.let { return it }

        val searchText = (listOf(pathText) + queryTexts)
            .firstOrNull { it.isNotEmpty() && !CoordinatePair.matches(it) }
            ?: return InvalidLink
        return ParsedLocation.AddressQuery(searchText, label = searchText)
    }

    /** Apps often share `geo:0,0?q=<the real place>`, so the query wins over the coordinates before it. */
    private fun parseGeoUri(uri: String): ParsedLocation {
        val match = GeoUri.matchEntire(uri) ?: return InvalidLink
        val searchText = queryValues(match.groupValues[3]).firstOrNull().orEmpty()
        LabeledPair.matchEntire(searchText)?.let { pair ->
            return coordinates(pair, label = pair.groupValues[3].trim()) ?: InvalidLink
        }
        CoordinatePair.matchEntire(searchText)?.let { return coordinates(it) ?: InvalidLink }

        val position = coordinates(match)
        val isPlaceholder = position != null && position.latitude == 0.0 && position.longitude == 0.0
        return when {
            isPlaceholder && searchText.isNotEmpty() -> ParsedLocation.AddressQuery(searchText, label = searchText)
            position != null -> position.copy(label = searchText)
            else -> InvalidLink
        }
    }

    private fun isShortLink(scheme: String, host: String, path: String): Boolean =
        scheme.equals("https", ignoreCase = true) && when (host.lowercase()) {
            "maps.app.goo.gl" -> path.length > 1
            "goo.gl" -> path.startsWith("/maps/") && path.length > "/maps/".length
            else -> false
        }

    private fun isGoogleHost(host: String) = GoogleHost.matches(host.lowercase())

    /** Decoded, non-blank values of [QueryKeys], in that order. */
    private fun queryValues(query: String): List<String> {
        val parameters = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=', "") }
        return QueryKeys.mapNotNull { key -> parameters[key]?.let { decode(it).trim() }?.takeIf(String::isNotEmpty) }
    }

    private fun decode(text: String): String = try {
        URLDecoder.decode(text, "UTF-8")
    } catch (_: IllegalArgumentException) { // A stray % sign.
        text
    }

    /** Reads the first two groups of [match], or returns null if they aren't a place on Earth. */
    private fun coordinates(match: MatchResult, label: String = ""): ParsedLocation.Coordinates? {
        val latitude = match.groupValues[1].toDouble()
        val longitude = match.groupValues[2].toDouble()
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        return ParsedLocation.Coordinates(latitude, longitude, label)
    }

    private val InvalidLink = ParsedLocation.Unusable(LocationIssue.INVALID_LINK)
}
