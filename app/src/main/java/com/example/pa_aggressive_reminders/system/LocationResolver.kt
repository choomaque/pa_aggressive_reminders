package com.example.pa_aggressive_reminders.system

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.util.Log
import com.example.pa_aggressive_reminders.data.LocationEntry
import com.example.pa_aggressive_reminders.data.LocationIssue
import com.example.pa_aggressive_reminders.data.Routine
import com.example.pa_aggressive_reminders.data.Trigger
import com.example.pa_aggressive_reminders.engine.LocationParser
import com.example.pa_aggressive_reminders.engine.ParsedLocation
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Looks up the coordinates of addresses and short links in the background, one at a time.
 * [updateRoutines] must apply [results] to whatever it saves.
 */
class LocationResolver(
    context: Context,
    private val scope: CoroutineScope,
    private val geofenceManager: GeofenceManager,
    private val updateRoutines: ((List<Routine>) -> List<Routine>) -> Job,
) {
    private val geocoder = Geocoder(context)
    private val queue = Channel<LocationEntry>(Channel.UNLIMITED)
    private val inFlightIds: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val mutableResults = MutableStateFlow<Map<String, LocationEntry>>(emptyMap())

    /** Finished lookups by entry id, including failed ones and those of entries that aren't saved yet. */
    val results: StateFlow<Map<String, LocationEntry>> = mutableResults.asStateFlow()

    init {
        scope.launch { processQueue() }
    }

    fun resolvePending(routines: List<Routine>) =
        resolve(routines.flatMap { it.triggers }.filterIsInstance<Trigger.LocationGeofence>().flatMap { it.locations })

    /** Queues the [entries] that still need a lookup. */
    fun resolve(entries: List<LocationEntry>) {
        for (entry in entries) {
            val isPending = !entry.isResolved && entry.lookupIssue == null && entry.id !in results.value
            if (isPending && inFlightIds.add(entry.id)) queue.trySend(entry)
        }
    }

    /** Looks up failed [entries] again. */
    fun retry(entries: List<LocationEntry>) {
        val ids = entries.mapTo(mutableSetOf()) { it.id }
        mutableResults.update { it - ids }
        updateRoutines { routines ->
            routines.mapLocations { if (it.id in ids) it.copy(lookupIssue = null) else it }
        }
        resolve(entries.map { it.copy(lookupIssue = null) })
    }

    private suspend fun processQueue() {
        var unsavedCount = 0
        for (entry in queue) {
            val result = lookUp(entry)
            mutableResults.update { it + (entry.id to result) }
            inFlightIds -= entry.id
            unsavedCount++
            if (unsavedCount >= BATCH_SIZE || inFlightIds.isEmpty()) {
                unsavedCount = 0
                updateRoutines { it }.join() // Every save applies the results.
                scope.launch { geofenceManager.sync() } // May wait for a location fix, which mustn't hold up lookups.
            }
            delay(LOOKUP_INTERVAL_MS) // Geocoders reject rapid bulk requests.
        }
    }

    private suspend fun lookUp(entry: LocationEntry): LocationEntry {
        var parsed = LocationParser.parse(entry.addressOrCoords)
        var redirects = 0
        while (parsed is ParsedLocation.ShortLink && redirects < MAX_REDIRECTS) {
            parsed = expand(parsed)
            redirects++
        }
        if (parsed is ParsedLocation.AddressQuery) parsed = geocode(parsed)
        return when (parsed) {
            is ParsedLocation.Coordinates -> entry.copy(
                label = entry.label.ifBlank { parsed.label },
                latitude = parsed.latitude,
                longitude = parsed.longitude,
                lookupIssue = null,
            )

            is ParsedLocation.Unusable -> entry.copy(lookupIssue = parsed.issue)
            // Still a short link after the last allowed redirect.
            is ParsedLocation.ShortLink, is ParsedLocation.AddressQuery ->
                entry.copy(lookupIssue = LocationIssue.INVALID_LINK)
        }
    }

    /** Reads where [link] leads without going there. */
    private fun expand(link: ParsedLocation.ShortLink): ParsedLocation = try {
        val connection = URL(link.url).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = HTTP_TIMEOUT_MS
            connection.readTimeout = HTTP_TIMEOUT_MS
            val status = connection.responseCode
            val target = connection.getHeaderField("Location")
            when {
                status >= 500 || status == HTTP_TOO_MANY_REQUESTS -> ParsedLocation.Unusable(LocationIssue.OFFLINE)
                status !in 300..399 || target == null || !LocationParser.isAllowedMapsRedirectUrl(target) ->
                    ParsedLocation.Unusable(LocationIssue.INVALID_LINK)

                else -> LocationParser.parse(target)
            }
        } finally {
            connection.disconnect()
        }
    } catch (e: IOException) {
        Log.i(TAG, "Can't expand a short link", e)
        ParsedLocation.Unusable(LocationIssue.OFFLINE)
    }

    private suspend fun geocode(address: ParsedLocation.AddressQuery): ParsedLocation {
        val matches = withTimeoutOrNull(GEOCODER_TIMEOUT_MS) { findAddresses(address.query) }
            ?: return ParsedLocation.Unusable(LocationIssue.OFFLINE)
        val match = matches.firstOrNull { it.hasLatitude() && it.hasLongitude() }
            ?: return ParsedLocation.Unusable(LocationIssue.NOT_FOUND)
        return ParsedLocation.Coordinates(match.latitude, match.longitude, address.label)
    }

    /** Null if the geocoder couldn't be reached. */
    private suspend fun findAddresses(query: String): List<Address>? = suspendCancellableCoroutine { continuation ->
        val listener = object : Geocoder.GeocodeListener {
            override fun onGeocode(addresses: List<Address>) = continuation.resume(addresses)

            override fun onError(errorMessage: String?) {
                Log.i(TAG, "Geocoder failed: $errorMessage")
                continuation.resume(null)
            }
        }
        geocoder.getFromLocationName(query, 1, listener)
    }

    private companion object {
        const val TAG = "LocationResolver"
        const val BATCH_SIZE = 10
        const val LOOKUP_INTERVAL_MS = 200L
        const val MAX_REDIRECTS = 3
        const val HTTP_TIMEOUT_MS = 5_000
        const val HTTP_TOO_MANY_REQUESTS = 429
        const val GEOCODER_TIMEOUT_MS = 15_000L
    }
}

/** This entry with the outcome of its lookup, if it has one. Coordinates it already has always win. */
internal fun LocationEntry.withLookup(lookups: Map<String, LocationEntry>): LocationEntry =
    if (isResolved) this else lookups[id] ?: this

internal fun List<Routine>.mapLocations(transform: (LocationEntry) -> LocationEntry): List<Routine> = map { routine ->
    routine.copy(
        triggers = routine.triggers.map { trigger ->
            if (trigger is Trigger.LocationGeofence) {
                trigger.copy(locations = trigger.locations.map(transform))
            } else {
                trigger
            }
        },
    )
}
