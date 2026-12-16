package dev.j3pf.outlookbridge.calendar

import dev.j3pf.outlookbridge.domain.model.CalendarSnapshotItem
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class CalendarFieldMapperTest {
    @Test
    fun mapsCalendarUpsertFieldsAndConservativeUnknownEnums() {
        val payload = upsert(
            startUtc = "2025-03-09T12:30:00Z",
            endUtc = "2025-03-09T13:30:00Z",
            location = null,
            organizer = null,
            bodyPreview = null,
            busyStatus = 91,
            meetingStatus = 6,
            responseStatus = 73,
            reminderMinutes = 15,
        )

        val values = CalendarFieldMapper.map(payload)

        assertEquals(Instant.parse(payload.startUtc).toEpochMilli(), values.startMillis)
        assertEquals(Instant.parse(payload.endUtc).toEpochMilli(), values.endMillis)
        assertEquals(payload.subject, values.title)
        assertEquals("", values.location)
        assertNull(values.organizer)
        assertNull(values.description)
        assertEquals(CalendarEventValues.AVAILABILITY_BUSY, values.availability)
        assertEquals(91, values.busyStatusRaw)
        assertEquals(CalendarEventValues.STATUS_CONFIRMED, values.status)
        assertEquals(6, values.meetingStatusRaw)
        assertEquals(73, values.responseStatusRaw)
        assertEquals(15, values.reminderMinutes)
        assertEquals(payload.isRecurring, values.isRecurring)
    }

    @Test
    fun mapsOutlookBusyMeetingAndReminderValuesWithoutNumericStatusLeakage() {
        val expectedAvailability = mapOf(
            0 to CalendarEventValues.AVAILABILITY_FREE,
            1 to CalendarEventValues.AVAILABILITY_TENTATIVE,
            2 to CalendarEventValues.AVAILABILITY_BUSY,
            3 to CalendarEventValues.AVAILABILITY_BUSY,
            4 to CalendarEventValues.AVAILABILITY_BUSY,
            -20 to CalendarEventValues.AVAILABILITY_BUSY,
        )
        expectedAvailability.forEach { (raw, expected) ->
            assertEquals(expected, CalendarFieldMapper.map(upsert(busyStatus = raw)).availability)
            assertEquals(raw, CalendarFieldMapper.map(upsert(busyStatus = raw)).busyStatusRaw)
        }
        listOf(5, 7).forEach { raw ->
            val mapped = CalendarFieldMapper.map(upsert(meetingStatus = raw))
            assertEquals(CalendarEventValues.STATUS_CANCELED, mapped.status)
            assertEquals(raw, mapped.meetingStatusRaw)
        }
        listOf(0, 1, 2, 3, 4, 6, 8).forEach { raw ->
            assertEquals(
                CalendarEventValues.STATUS_CONFIRMED,
                CalendarFieldMapper.map(upsert(meetingStatus = raw)).status,
            )
        }
        assertEquals(0, CalendarFieldMapper.map(upsert(reminderMinutes = 0)).reminderMinutes)
        assertEquals(-1, CalendarFieldMapper.map(upsert(reminderMinutes = -1)).reminderMinutes)
    }

    @Test
    fun allDayUsesUtcMidnightAndExclusiveEndWithoutDeviceZoneConversion() {
        val oneDay = CalendarFieldMapper.map(
            upsert(
                startUtc = "2025-03-09T00:00:00Z",
                endUtc = "2025-03-10T00:00:00Z",
                allDay = true,
            ),
        )
        assertEquals(Instant.parse("2025-03-09T00:00:00Z").toEpochMilli(), oneDay.startMillis)
        assertEquals(Instant.parse("2025-03-10T00:00:00Z").toEpochMilli(), oneDay.endMillis)

        val explicitMultiDay = CalendarFieldMapper.map(
            upsert(
                startUtc = "2025-03-09T00:00:00Z",
                endUtc = "2025-03-12T00:00:00Z",
                allDay = true,
            ),
        )
        assertEquals(3L * 24L * 60L * 60L * 1000L, explicitMultiDay.endMillis - explicitMultiDay.startMillis)

        val equalBoundary = CalendarFieldMapper.map(
            upsert(
                startUtc = "2025-03-09T00:00:00Z",
                endUtc = "2025-03-09T00:00:00Z",
                allDay = true,
            ),
        )
        assertEquals(24L * 60L * 60L * 1000L, equalBoundary.endMillis - equalBoundary.startMillis)

        val timesWithinDates = CalendarFieldMapper.map(
            upsert(
                startUtc = "2025-03-09T19:00:00Z",
                endUtc = "2025-03-10T06:00:00Z",
                allDay = true,
            ),
        )
        assertEquals(Instant.parse("2025-03-09T00:00:00Z").toEpochMilli(), timesWithinDates.startMillis)
        assertEquals(Instant.parse("2025-03-10T00:00:00Z").toEpochMilli(), timesWithinDates.endMillis)
    }

    @Test
    fun mapsSnapshotsAndComputesStableUpsertHashFromPayloadContent() {
        val payload = upsert(isRecurring = true)
        val item = CalendarSnapshotItem(
            calendarKey = payload.calendarKey,
            globalAppointmentId = payload.globalAppointmentId,
            entryId = payload.entryId,
            subject = payload.subject,
            startUtc = payload.startUtc,
            endUtc = payload.endUtc,
            allDay = payload.allDay,
            location = payload.location,
            organizer = payload.organizer,
            bodyPreview = payload.bodyPreview,
            isRecurring = payload.isRecurring,
            meetingStatus = payload.meetingStatus,
            responseStatus = payload.responseStatus,
            busyStatus = payload.busyStatus,
            reminderMinutes = payload.reminderMinutes,
            deleted = false,
            contentHash = "snapshot-hash",
            updatedSeq = 20,
            updatedAt = "2025-03-09T00:00:00Z",
        )
        assertEquals(CalendarFieldMapper.map(payload), CalendarFieldMapper.map(item))
        assertEquals(
            CalendarFieldMapper.computeUpsertContentHash(payload),
            CalendarFieldMapper.computeUpsertContentHash(payload.copy()),
        )
        assertNotEquals(
            CalendarFieldMapper.computeUpsertContentHash(payload),
            CalendarFieldMapper.computeUpsertContentHash(payload.copy(subject = "Changed")),
        )
        assertNotEquals(
            CalendarFieldMapper.computeUpsertContentHash(payload.copy(location = null)),
            CalendarFieldMapper.computeUpsertContentHash(payload.copy(location = "")),
        )
    }

    @Test
    fun interpretsZAsLocalWallClockForTimedEventsWhenEnabledWhileKeepingAllDayUtc() {
        val bogota = java.time.ZoneId.of("America/Bogota")
        val timedPayload = upsert(
            startUtc = "2026-12-16T14:00:00.000Z",
            endUtc = "2026-12-16T16:00:00.000Z",
            allDay = false,
        )

        val compensated = CalendarFieldMapper.map(
            timedPayload,
            interpretZAsLocalTime = true,
            localZone = bogota,
        )
        assertEquals(Instant.parse("2026-12-16T19:00:00Z").toEpochMilli(), compensated.startMillis)
        assertEquals(Instant.parse("2026-12-16T21:00:00Z").toEpochMilli(), compensated.endMillis)
        assertEquals("America/Bogota", compensated.eventTimeZone)

        val allDayPayload = upsert(
            startUtc = "2026-12-16T00:00:00.000Z",
            endUtc = "2026-12-17T00:00:00.000Z",
            allDay = true,
        )
        val allDayCompensated = CalendarFieldMapper.map(
            allDayPayload,
            interpretZAsLocalTime = true,
            localZone = bogota,
        )
        assertEquals(Instant.parse("2026-12-16T00:00:00Z").toEpochMilli(), allDayCompensated.startMillis)
        assertEquals(Instant.parse("2026-12-17T00:00:00Z").toEpochMilli(), allDayCompensated.endMillis)
        assertEquals("UTC", allDayCompensated.eventTimeZone)
    }

    private fun upsert(
        startUtc: String = "2025-03-09T12:30:00Z",
        endUtc: String = "2025-03-09T13:30:00Z",
        allDay: Boolean = false,
        location: String? = "Room 1",
        organizer: String? = "organizer@example.test",
        bodyPreview: String? = "Agenda",
        isRecurring: Boolean = false,
        meetingStatus: Int = 0,
        responseStatus: Int = 2,
        busyStatus: Int = 2,
        reminderMinutes: Int = 0,
    ) = RelayEventPayload.CalendarUpsert(
        calendarKey = "calendar-key",
        globalAppointmentId = "global-id",
        entryId = "entry-id",
        subject = "Planning",
        startUtc = startUtc,
        endUtc = endUtc,
        allDay = allDay,
        location = location,
        organizer = organizer,
        bodyPreview = bodyPreview,
        isRecurring = isRecurring,
        meetingStatus = meetingStatus,
        responseStatus = responseStatus,
        busyStatus = busyStatus,
        reminderMinutes = reminderMinutes,
    )
}
