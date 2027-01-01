package com.example.pa_aggressive_reminders.engine

import com.example.pa_aggressive_reminders.data.LocationEntry
import com.example.pa_aggressive_reminders.data.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GeofenceSelectorTest {

    private data class Town(val name: String, val latitude: Double, val longitude: Double)

    private val alicante = Town("alicante", 38.3452, -0.4815)
    private val santaPola = Town("santaPola", 38.1917, -0.5553)
    private val benidorm = Town("benidorm", 38.5411, -0.1225)
    private val torrevieja = Town("torrevieja", 37.9787, -0.6822)
    private val calpe = Town("calpe", 38.6447, 0.0445)
    private val murcia = Town("murcia", 37.9922, -1.1307)

    /** 250 shops: 80 in Alicante, then 50, 50, 30, 20 and 20 along the coast and inland. */
    private val costaBlanca = shops(alicante, 80) + shops(santaPola, 50) + shops(benidorm, 50) +
        shops(torrevieja, 30) + shops(calpe, 20) + shops(murcia, 20)

    @Test
    fun distancesMatchTheMap() {
        val expectedKm = mapOf(santaPola to 18, benidorm to 38, torrevieja to 44, calpe to 57, murcia to 69)

        for ((town, km) in expectedKm) {
            assertEquals(town.name, km * 1000.0, distance(alicante, town), 1_500.0)
        }
        assertEquals(0.0, distance(alicante, alicante), 0.0)
        // One degree of longitude across the antimeridian, at the equator.
        assertEquals(111_195.0, GeofenceSelector.distanceMeters(0.0, 179.5, 0.0, -179.5), 1.0)
    }

    @Test
    fun requestIdsRoundTrip() {
        assertEquals("g:t1:e1", GeofenceSelector.shopRequestId("t1", "e1"))
        assertEquals("t1", GeofenceSelector.triggerIdOf("g:t1:e1"))
        for (other in listOf(GeofenceSelector.RECENTER_REQUEST_ID, "", "g:t1", "x:t1:e1")) {
            assertNull(other, GeofenceSelector.triggerIdOf(other))
        }
        val uuids = Trigger.LocationGeofence(locations = shops(alicante, 1))
        assertTrue(GeofenceSelector.circles(listOf(uuids)).single().requestId.length <= 100)
    }

    @Test
    fun onlyResolvedLocationsBecomeCircles() {
        val first = Trigger.LocationGeofence("t1", shops(alicante, 2) + LocationEntry(addressOrCoords = "Pending"), 150f)
        val second = Trigger.LocationGeofence("t2", shops(benidorm, 1), 300f)

        val circles = GeofenceSelector.circles(listOf(first, second))

        assertEquals(listOf("g:t1:alicante0", "g:t1:alicante1", "g:t2:benidorm0"), circles.map { it.requestId })
        assertEquals(listOf(150.0, 150.0, 300.0), circles.map { it.radiusMeters })
    }

    @Test
    fun ninetyOrFewerNeedNoBubble() {
        for (count in listOf(0, 1, 90)) {
            val selection = select(costaBlanca.take(count), alicante)
            assertEquals(count, selection.shops.size)
            assertNull(selection.recenter)
        }
        assertNotNull(select(costaBlanca.take(91), alicante).recenter)
    }

    @Test
    fun hundredsSelectTheNearestNinetyAndOneBubble() {
        val selection = select(costaBlanca, alicante)

        assertEquals(mapOf("alicante" to 80, "santaPola" to 10), townCounts(selection))
        val bubble = selection.recenter!!
        assertEquals(GeofenceSelector.RECENTER_REQUEST_ID, bubble.requestId)
        assertEquals(alicante.latitude, bubble.latitude, 0.0)
        assertEquals(alicante.longitude, bubble.longitude, 0.0)
        // Location #91 is in Santa Pola, and every shop is within a few hundred meters of its town's center.
        assertEquals(distance(alicante, santaPola) / 2, bubble.radiusMeters, 500.0)
    }

    @Test
    fun bubbleIsHalfTheDistanceToTheFirstShopLeftOut() {
        val near = shops(alicante, 90)

        val bubble = select(near + shops(benidorm, 1), alicante).recenter!!

        assertEquals(distance(alicante, benidorm) / 2, bubble.radiusMeters, 0.001)
    }

    @Test
    fun bubbleRadiusIsClamped() {
        val madrid = Town("madrid", 40.4168, -3.7038)
        val near = shops(alicante, 90)

        assertEquals(500.0, select(shops(alicante, 120), alicante).recenter!!.radiusMeters, 0.0)
        assertEquals(50_000.0, select(near + shops(madrid, 1), alicante).recenter!!.radiusMeters, 0.0)
    }

    @Test
    fun distanceIsMeasuredToTheEdgeOfEachCircle() {
        // The wide circle's center is farther away, but its edge is closer than that of any small one.
        val small = Trigger.LocationGeofence("small", shops(santaPola, 90), 100f)
        val wide = Trigger.LocationGeofence("wide", shops(benidorm, 1), 30_000f)

        val selection = select(listOf(small, wide), alicante)

        assertEquals("g:wide:benidorm0", selection.shops.first().requestId)
        assertEquals(90, selection.shops.size)
        val insideWide = selection.shops.first()
        assertEquals(0.0, GeofenceSelector.edgeDistanceMeters(insideWide, benidorm.latitude, benidorm.longitude), 0.0)
    }

    @Test
    fun recenteringSwapsInTheDestinationsShops() {
        val inBenidorm = select(costaBlanca, benidorm)
        assertEquals(50, townCounts(inBenidorm)["benidorm"])
        assertEquals(20, townCounts(inBenidorm)["calpe"])
        assertEquals(benidorm.latitude, inBenidorm.recenter!!.latitude, 0.0)

        val inMurcia = select(costaBlanca, murcia)
        assertEquals(20, townCounts(inMurcia)["murcia"])
        assertEquals(30, townCounts(inMurcia)["torrevieja"])
        assertNull(townCounts(inMurcia)["benidorm"])
    }

    /** Spreads [count] shops over a few hundred meters, starting at the town's center. */
    private fun shops(town: Town, count: Int) = List(count) { index ->
        LocationEntry(
            id = "${town.name}$index",
            addressOrCoords = "${town.name} $index",
            latitude = town.latitude + (index % 10) * 0.0002,
            longitude = town.longitude + (index / 10) * 0.0002,
        )
    }

    private fun select(shops: List<LocationEntry>, user: Town) =
        select(listOf(Trigger.LocationGeofence("t", shops)), user)

    @JvmName("selectFromTriggers")
    private fun select(triggers: List<Trigger.LocationGeofence>, user: Town) =
        GeofenceSelector.select(GeofenceSelector.circles(triggers), user.latitude, user.longitude)

    private fun townCounts(selection: GeofenceSelection): Map<String, Int> = selection.shops
        .groupingBy { it.requestId.substringAfterLast(':').trimEnd { char -> char.isDigit() } }
        .eachCount()

    private fun distance(from: Town, to: Town) =
        GeofenceSelector.distanceMeters(from.latitude, from.longitude, to.latitude, to.longitude)
}
