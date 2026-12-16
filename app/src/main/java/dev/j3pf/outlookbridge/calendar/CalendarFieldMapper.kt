package dev.j3pf.outlookbridge.calendar

import android.content.ContentValues
import android.provider.CalendarContract
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshotItem
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.rules.RelayTimestampParser
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** CalendarContract-ready event fields, retaining Outlook enum values for persistence/diagnostics. */
data class CalendarEventValues(
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val title: String,
    val location: String,
    val organizer: String?,
    val description: String?,
    val availability: Int,
    val status: Int,
    val reminderMinutes: Int,
    val isRecurring: Boolean,
    val busyStatusRaw: Int,
    val meetingStatusRaw: Int,
    val responseStatusRaw: Int,
    val eventTimeZone: String = "UTC",
) {
    fun toContentValues(calendarId: Long): ContentValues = ContentValues().apply {
        put(CalendarContract.Events.CALENDAR_ID, calendarId)
        put(CalendarContract.Events.DTSTART, startMillis)
        put(CalendarContract.Events.DTEND, endMillis)
        put(CalendarContract.Events.EVENT_TIMEZONE, eventTimeZone)
        put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
        put(CalendarContract.Events.TITLE, title)
        put(CalendarContract.Events.EVENT_LOCATION, location)
        putNullable(CalendarContract.Events.ORGANIZER, organizer)
        putNullable(CalendarContract.Events.DESCRIPTION, description)
        put(CalendarContract.Events.AVAILABILITY, availability)
        put(CalendarContract.Events.STATUS, status)
        put(CalendarContract.Events.HAS_ALARM, if (reminderMinutes > 0) 1 else 0)
        putNull(CalendarContract.Events.RRULE)
    }

    private fun ContentValues.putNullable(key: String, value: String?) {
        if (value == null) putNull(key) else put(key, value)
    }

    companion object {
        const val AVAILABILITY_FREE = CalendarContract.Events.AVAILABILITY_FREE
        const val AVAILABILITY_TENTATIVE = CalendarContract.Events.AVAILABILITY_TENTATIVE
        const val AVAILABILITY_BUSY = CalendarContract.Events.AVAILABILITY_BUSY
        const val STATUS_CANCELED = CalendarContract.Events.STATUS_CANCELED
        const val STATUS_CONFIRMED = CalendarContract.Events.STATUS_CONFIRMED
    }
}

/** Pure mapping from Relay calendar values to Android event fields. */
object CalendarFieldMapper {
    fun map(
        payload: RelayEventPayload.CalendarUpsert,
        interpretZAsLocalTime: Boolean = false,
        localZone: ZoneId = ZoneId.systemDefault(),
    ): CalendarEventValues = mapFields(
        startUtc = payload.startUtc,
        endUtc = payload.endUtc,
        allDay = payload.allDay,
        subject = payload.subject,
        location = payload.location,
        organizer = payload.organizer,
        bodyPreview = payload.bodyPreview,
        isRecurring = payload.isRecurring,
        busyStatus = payload.busyStatus,
        meetingStatus = payload.meetingStatus,
        responseStatus = payload.responseStatus,
        reminderMinutes = payload.reminderMinutes,
        interpretZAsLocalTime = interpretZAsLocalTime,
        localZone = localZone,
    )

    fun map(
        item: CalendarSnapshotItem,
        interpretZAsLocalTime: Boolean = false,
        localZone: ZoneId = ZoneId.systemDefault(),
    ): CalendarEventValues = mapFields(
        startUtc = item.startUtc,
        endUtc = item.endUtc,
        allDay = item.allDay,
        subject = item.subject,
        location = item.location,
        organizer = item.organizer,
        bodyPreview = item.bodyPreview,
        isRecurring = item.isRecurring,
        busyStatus = item.busyStatus,
        meetingStatus = item.meetingStatus,
        responseStatus = item.responseStatus,
        reminderMinutes = item.reminderMinutes,
        interpretZAsLocalTime = interpretZAsLocalTime,
        localZone = localZone,
    )

    /** Stable event-stream hash; framing distinguishes null, empty, and delimiter-containing values. */
    fun computeUpsertContentHash(payload: RelayEventPayload.CalendarUpsert): String {
        val fields = listOf(
            payload.calendarKey,
            payload.globalAppointmentId,
            payload.entryId,
            payload.subject,
            payload.startUtc,
            payload.endUtc,
            payload.allDay.toString(),
            payload.location,
            payload.organizer,
            payload.bodyPreview,
            payload.isRecurring.toString(),
            payload.meetingStatus.toString(),
            payload.responseStatus.toString(),
            payload.busyStatus.toString(),
            payload.reminderMinutes.toString(),
        )
        val canonical = fields.joinToString(separator = "") { value ->
            if (value == null) "-1:" else "${value.length}:$value"
        }
        return MessageDigest.getInstance("SHA-256")
            .digest(canonical.toByteArray(Charsets.UTF_8))
            .joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    private fun mapFields(
        startUtc: String,
        endUtc: String,
        allDay: Boolean,
        subject: String,
        location: String?,
        organizer: String?,
        bodyPreview: String?,
        isRecurring: Boolean,
        busyStatus: Int,
        meetingStatus: Int,
        responseStatus: Int,
        reminderMinutes: Int,
        interpretZAsLocalTime: Boolean,
        localZone: ZoneId,
    ): CalendarEventValues {
        val startMillis: Long
        val endMillis: Long
        val eventTimeZone: String
        if (allDay) {
            val start = Instant.parse(startUtc)
            val end = Instant.parse(endUtc)
            val startDate = start.atZone(ZoneOffset.UTC).toLocalDate()
            val endDate = end.atZone(ZoneOffset.UTC).toLocalDate()
            startMillis = startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val exclusiveEndDate = if (!endDate.isAfter(startDate)) startDate.plusDays(1) else endDate
            endMillis = exclusiveEndDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            eventTimeZone = "UTC"
        } else {
            val start = RelayTimestampParser.parseInstantOrNull(startUtc, interpretZAsLocalTime, localZone)
                ?: Instant.parse(startUtc)
            val end = RelayTimestampParser.parseInstantOrNull(endUtc, interpretZAsLocalTime, localZone)
                ?: Instant.parse(endUtc)
            startMillis = start.toEpochMilli()
            endMillis = end.toEpochMilli()
            eventTimeZone = if (interpretZAsLocalTime) localZone.id else "UTC"
        }
        val availability = when (busyStatus) {
            0 -> CalendarEventValues.AVAILABILITY_FREE
            1 -> CalendarEventValues.AVAILABILITY_TENTATIVE
            else -> CalendarEventValues.AVAILABILITY_BUSY
        }
        val status = if (meetingStatus == 5 || meetingStatus == 7) {
            CalendarEventValues.STATUS_CANCELED
        } else {
            CalendarEventValues.STATUS_CONFIRMED
        }
        return CalendarEventValues(
            startMillis = startMillis,
            endMillis = endMillis,
            allDay = allDay,
            title = subject,
            location = location ?: "",
            organizer = organizer,
            description = bodyPreview,
            availability = availability,
            status = status,
            reminderMinutes = reminderMinutes,
            isRecurring = isRecurring,
            busyStatusRaw = busyStatus,
            meetingStatusRaw = meetingStatus,
            responseStatusRaw = responseStatus,
            eventTimeZone = eventTimeZone,
        )
    }
}
