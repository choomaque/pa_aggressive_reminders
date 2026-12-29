package com.example.pa_aggressive_reminders.data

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
)

@Serializable
enum class ComboMode { ALL, ANY }

@Serializable
sealed interface Trigger {
    /** Key for this trigger's entries in [RuntimeState]. */
    val id: String

    /** Wraps overnight when [end] is before [start], e.g. 22:00-07:00. */
    @Serializable
    @SerialName("time_window")
    data class TimeWindow(
        override val id: String = UUID.randomUUID().toString(),
        val days: Set<DayOfWeek>,
        @Serializable(with = LocalTimeSerializer::class) val start: LocalTime,
        @Serializable(with = LocalTimeSerializer::class) val end: LocalTime,
    ) : Trigger

    @Serializable
    @SerialName("location_geofence")
    data class LocationGeofence(
        override val id: String = UUID.randomUUID().toString(),
        val latitude: Double,
        val longitude: Double,
        val radiusMeters: Float,
    ) : Trigger

    /** Satisfied after [thresholdMinutes] of continuous use across [packageNames]. */
    @Serializable
    @SerialName("app_usage")
    data class AppUsage(
        override val id: String = UUID.randomUUID().toString(),
        val packageNames: Set<String>,
        val thresholdMinutes: Int,
    ) : Trigger
}

/** Salted PBKDF2 hash plus the persisted failed-attempt backoff. */
@Serializable
data class PinRecord(
    val saltBase64: String,
    val hashBase64: String,
    val iterations: Int,
    val failedAttempts: Int = 0,
    val lockedUntilEpochMillis: Long = 0L,
)

@Serializable
data class RuntimeState(
    /** Routine id to the time its nag was last dismissed. */
    val lastDismissedAtMillis: Map<String, Long> = emptyMap(),
    /** Routine ids waiting to be shown, in FIFO order. */
    val pendingRoutineIds: List<String> = emptyList(),
    /** Ids of geofence triggers the device is currently inside. */
    val insideGeofenceTriggerIds: Set<String> = emptySet(),
    /** App-usage trigger id to the start of its current unbroken streak. */
    val usageStreakStartedAtMillis: Map<String, Long> = emptyMap(),
)

internal object LocalTimeSerializer : KSerializer<LocalTime> {
    override val descriptor =
        PrimitiveSerialDescriptor("com.example.pa_aggressive_reminders.LocalTime", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: LocalTime) = encoder.encodeString(value.toString())

    override fun deserialize(decoder: Decoder): LocalTime = LocalTime.parse(decoder.decodeString())
}
