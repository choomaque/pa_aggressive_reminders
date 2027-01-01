package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.Trigger
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

data class GeofenceCircle(
    val requestId: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Double,
)

data class GeofenceSelection(
    val shops: List<GeofenceCircle>,
    /** Surrounds the user; leaving it means other shops may be closer now. Null if every shop fits. */
    val recenter: GeofenceCircle?,
)

/** Picks which locations to watch, because Play Services allows only 100 geofences per app. */
object GeofenceSelector {

    /** Leaves room for the re-center bubble, and some spare. */
    const val MAX_SHOP_GEOFENCES = 90
    const val RECENTER_REQUEST_ID = "recenter"

    private const val MIN_RECENTER_RADIUS_METERS = 500.0
    private const val MAX_RECENTER_RADIUS_METERS = 50_000.0
    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val SHOP_PREFIX = "g"

    fun shopRequestId(triggerId: String, entryId: String) = "$SHOP_PREFIX:$triggerId:$entryId"

    /** Null if [requestId] doesn't belong to a shop. */
    fun triggerIdOf(requestId: String): String? =
        requestId.split(':').takeIf { it.size == 3 && it.first() == SHOP_PREFIX }?.get(1)

    /** One circle per location that has coordinates. */
    fun circles(triggers: List<Trigger.LocationGeofence>): List<GeofenceCircle> = triggers.flatMap { trigger ->
        trigger.locations.mapNotNull { entry ->
            GeofenceCircle(
                requestId = shopRequestId(trigger.id, entry.id),
                latitude = entry.latitude ?: return@mapNotNull null,
                longitude = entry.longitude ?: return@mapNotNull null,
                radiusMeters = trigger.radiusMeters.toDouble(),
            )
        }
    }

    fun select(circles: List<GeofenceCircle>, userLatitude: Double, userLongitude: Double): GeofenceSelection {
        val nearestFirst = circles.sortedBy { edgeDistanceMeters(it, userLatitude, userLongitude) }
        val firstLeftOut = nearestFirst.getOrNull(MAX_SHOP_GEOFENCES)
        return GeofenceSelection(
            shops = nearestFirst.take(MAX_SHOP_GEOFENCES),
            recenter = firstLeftOut?.let {
                val distance = distanceMeters(userLatitude, userLongitude, it.latitude, it.longitude)
                GeofenceCircle(
                    requestId = RECENTER_REQUEST_ID,
                    latitude = userLatitude,
                    longitude = userLongitude,
                    radiusMeters = (distance / 2).coerceIn(MIN_RECENTER_RADIUS_METERS, MAX_RECENTER_RADIUS_METERS),
                )
            },
        )
    }

    /** Distance to the rim of [circle], or 0 inside it, so large circles aren't outranked by slightly closer small ones. */
    fun edgeDistanceMeters(circle: GeofenceCircle, latitude: Double, longitude: Double): Double =
        (distanceMeters(latitude, longitude, circle.latitude, circle.longitude) - circle.radiusMeters).coerceAtLeast(0.0)

    /** Great-circle distance by the haversine formula. */
    fun distanceMeters(latitude1: Double, longitude1: Double, latitude2: Double, longitude2: Double): Double {
        val lat1 = Math.toRadians(latitude1)
        val lat2 = Math.toRadians(latitude2)
        val deltaLongitude = Math.toRadians(longitude2 - longitude1)
        val a = sin((lat2 - lat1) / 2).pow(2) + cos(lat1) * cos(lat2) * sin(deltaLongitude / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a.coerceAtMost(1.0)))
    }
}
