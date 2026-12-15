package dev.j3pf.outlookbridge.calendar

import dev.j3pf.outlookbridge.domain.model.CalendarMapping

/** Persistence boundary for calendar identity and sync metadata. */
interface CalendarMappingStore {
    suspend fun get(calendarKey: String): CalendarMapping?
    suspend fun save(mapping: CalendarMapping)
}
