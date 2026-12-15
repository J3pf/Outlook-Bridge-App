package dev.j3pf.outlookbridge.sync

import dev.j3pf.outlookbridge.calendar.CalendarMappingStore
import dev.j3pf.outlookbridge.data.local.db.RoomCalendarMappingRepository
import dev.j3pf.outlookbridge.domain.model.CalendarMapping

class RoomCalendarMappingStore(
    private val repository: RoomCalendarMappingRepository,
) : CalendarMappingStore {
    override suspend fun get(calendarKey: String): CalendarMapping? = repository.get(calendarKey)

    override suspend fun save(mapping: CalendarMapping) {
        repository.upsert(mapping)
    }
}
