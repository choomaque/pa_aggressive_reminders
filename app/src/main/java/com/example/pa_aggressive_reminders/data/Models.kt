package com.example.pa_aggressive_reminders.data

import com.example.pa_aggressive_reminders.engine.LocationParser
import java.time.DayOfWeek
import java.time.LocalTime
import java.util.UUID
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

@Serializable
data class Routine(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val description: String = "",
    val enabled: Boolean = true,
    /** No triggers means the routine is inactive. */
    val triggers: List<Trigger> = emptyList(),
    val comboMode: ComboMode = ComboMode.ALL,
    /** Valid range is 1..60. */
    val frequencyPerHour: Int = 1,
    /** Seconds before the nag can be closed. Valid range is 0..60. */
    val cooldownSeconds: Int = 5,
    val playSound: Boolean = false,
    val vibrate: Boolean = false,
)

@Serializable
enum class ComboMode { ALL, ANY }

@Serializable
enum class MessageOrder { ROUND_ROBIN, SHUFFLED }

/** Why a location's coordinates couldn't be looked up. */
@Serializable
enum class LocationIssue { NOT_FOUND, OFFLINE, INVALID_LINK }

/** Waits to be looked up while it has neither coordinates nor a [lookupIssue]. */
@Serializable
data class LocationEntry(
    val id: String = UUID.randomUUID().toString(),
    /** Raw address, "lat,lng", or Google Maps URL as the user entered it. */
    val addressOrCoords: String,
    val label: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val lookupIssue: LocationIssue? = null,
) {
    val isResolved: Boolean get() = latitude != null && longitude != null

    /** Opens the exact spot in Google Maps, or null until the coordinates are known. */
    val canonicalMapsUrl: String?
        get() = if (latitude != null && longitude != null) {
            LocationParser.canonicalMapsUrl(latitude, longitude)
        } else {
            null
        }
}

@Serializable
data class NagMessage(
    val title: String,
    val description: String = "",
)

@Serializable
sealed interface Trigger {
    /** Key for this trigger's entries in [RuntimeState]. */
    val id: String

    /**
     * Active from [start] until just before [end] on each of [days]. When [end] is before [start], it covers both ends
     * of the same calendar day: Friday 22:00-07:00 means Friday 00:00-07:00 and 22:00-24:00, not Saturday morning.
     */
    @Serializable
    @SerialName("time_window")
    data class TimeWindow(
        override val id: String = UUID.randomUUID().toString(),
        val days: Set<DayOfWeek>,
        @Serializable(with = LocalTimeSerializer::class) val start: LocalTime,
        @Serializable(with = LocalTimeSerializer::class) val end: LocalTime,
    ) : Trigger

    /** Inside any of [locations], which can hold hundreds of entries. */
    @Serializable
    @SerialName("location_geofence")
    data class LocationGeofence(
        override val id: String = UUID.randomUUID().toString(),
        val locations: List<LocationEntry> = emptyList(),
        val radiusMeters: Float = 100f,
    ) : Trigger

    /** Satisfied after [thresholdMinutes] of continuous use across [packageNames]. */
    @Serializable
    @SerialName("app_usage")
    data class AppUsage(
        override val id: String = UUID.randomUUID().toString(),
        val packageNames: Set<String>,
        val thresholdMinutes: Int,
    ) : Trigger

    /** Shows one of [messages] per phone unlock, picked by [order]. */
    @Serializable
    @SerialName("phone_unlock")
    data class PhoneUnlock(
        override val id: String = UUID.randomUUID().toString(),
        val messages: List<NagMessage> = emptyList(),
        val order: MessageOrder = MessageOrder.ROUND_ROBIN,
    ) : Trigger
}

/** Salted PBKDF2 hash plus the persisted failed-attempt backoff. */
@Serializable
data class PinRecord(
    val saltBase64: String,
    val hashBase64: String,
    val iterations: Int,
    /** How many symbols the PIN has. Only shown while the app is unlocked. */
    val pinLength: Int,
    val failedAttempts: Int = 0,
    val lockedUntilEpochMillis: Long = 0L,
)

/** Where a [Trigger.PhoneUnlock] is in its rotation. All values are indices into its messages. */
@Serializable
data class UnlockMessageCursor(
    /** Next message for [MessageOrder.ROUND_ROBIN]. */
    val nextIndex: Int = 0,
    /** Messages [MessageOrder.SHUFFLED] has yet to show in this cycle, in the order it will show them. */
    val remainingBag: List<Int> = emptyList(),
    /** The last message shown, or null if none was yet. */
    val lastIndex: Int? = null,
)

@Serializable
data class RuntimeState(
    /** Routine id to the time its nag was last dismissed. */
    val lastDismissedAtMillis: Map<String, Long> = emptyMap(),
    /** Routine ids waiting to be shown, in FIFO order. */
    val pendingRoutineIds: List<String> = emptyList(),
    /** Request ids of the individual geofences the device is currently inside. */
    val insideGeofenceKeys: Set<String> = emptySet(),
    /** Ids of geofence triggers the device is currently inside, derived from [insideGeofenceKeys]. */
    val insideGeofenceTriggerIds: Set<String> = emptySet(),
    /** App-usage trigger id to the start of its current unbroken streak. */
    val usageStreakStartedAtMillis: Map<String, Long> = emptyMap(),
    /** Ids of queued or showing routines that a phone unlock triggered. Keeps them due until dismissed. */
    val pendingUnlockRoutineIds: Set<String> = emptySet(),
    /** Phone-unlock trigger id to its place in the message rotation. */
    val unlockMessageCursors: Map<String, UnlockMessageCursor> = emptyMap(),
)

internal object LocalTimeSerializer : KSerializer<LocalTime> {
    override val descriptor =
        PrimitiveSerialDescriptor("com.example.pa_aggressive_reminders.LocalTime", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LocalTime) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): LocalTime = LocalTime.parse(decoder.decodeString())
}
