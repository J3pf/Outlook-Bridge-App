package dev.j3pf.outlookbridge.data.local.db

import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class RoomCalendarMappingRepository(
    private val dao: CalendarMappingDao,
) {
    suspend fun get(calendarKey: String): CalendarMapping? =
        dao.getByCalendarKey(calendarKey)?.toDomain()

    suspend fun upsert(mapping: CalendarMapping) {
        dao.upsert(mapping.toEntity())
    }

    fun observeActive(): Flow<List<CalendarMapping>> =
        dao.observeActive().map { mappings -> mappings.map(CalendarMappingEntity::toDomain) }

    fun observeAll(): Flow<List<CalendarMapping>> =
        dao.observeAll().map { mappings -> mappings.map(CalendarMappingEntity::toDomain) }
}

private fun CalendarMapping.toEntity() = CalendarMappingEntity(
    calendarKey = calendarKey,
    androidEventId = androidEventId,
    contentHash = contentHash,
    updatedSeq = updatedSeq,
    deleted = deleted,
    subject = subject,
    startUtc = startUtc,
    endUtc = endUtc,
    allDay = allDay,
    location = location,
    organizer = organizer,
    bodyPreview = bodyPreview,
    isRecurring = isRecurring,
    busyStatusRaw = busyStatusRaw,
    meetingStatusRaw = meetingStatusRaw,
    responseStatusRaw = responseStatusRaw,
    reminderMinutes = reminderMinutes,
)

private fun CalendarMappingEntity.toDomain() = CalendarMapping(
    calendarKey = calendarKey,
    androidEventId = androidEventId,
    contentHash = contentHash,
    updatedSeq = updatedSeq,
    deleted = deleted,
    subject = subject,
    startUtc = startUtc,
    endUtc = endUtc,
    allDay = allDay,
    location = location,
    organizer = organizer,
    bodyPreview = bodyPreview,
    isRecurring = isRecurring,
    busyStatusRaw = busyStatusRaw,
    meetingStatusRaw = meetingStatusRaw,
    responseStatusRaw = responseStatusRaw,
    reminderMinutes = reminderMinutes,
)
