package dev.j3pf.outlookbridge.calendar

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.UriMatcher
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import java.util.concurrent.atomic.AtomicLong

internal class FakeCalendarMappingStore : CalendarMappingStore {
    private val mappings = mutableMapOf<String, CalendarMapping>()

    override suspend fun get(calendarKey: String): CalendarMapping? = mappings[calendarKey]

    override suspend fun save(mapping: CalendarMapping) {
        mappings[mapping.calendarKey] = mapping
    }

    fun put(mapping: CalendarMapping) {
        mappings[mapping.calendarKey] = mapping
    }

    fun value(calendarKey: String): CalendarMapping? = mappings[calendarKey]
}

internal class FakeCalendarProvider : ContentProvider() {
    private val nextCalendarId = AtomicLong(100L)
    private val nextEventId = AtomicLong(1L)
    private val nextReminderId = AtomicLong(1L)
    private val calendars = linkedMapOf<Long, MutableMap<String, Any?>>()
    private val events = linkedMapOf<Long, MutableMap<String, Any?>>()
    private val reminders = linkedMapOf<Long, MutableMap<String, Any?>>()
    var rejectLocalCalendarCreation = false
    var rejectSyncIdWrites = false
    var rejectSyncIdQueries = false
    var enforceSyncAdapterOnWrites = false
    var queryCount = 0
        private set
    var updateCount = 0
        private set

    override fun onCreate(): Boolean = true

    @Synchronized
    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        queryCount++
        if (rejectSyncIdQueries && selection.orEmpty().contains(CalendarContract.Events._SYNC_ID, ignoreCase = true)) {
            throw IllegalArgumentException("_SYNC_ID is not supported")
        }
        val rows = when (uri.pathSegments.firstOrNull()) {
            "calendars" -> calendars
            "events" -> events
            "reminders" -> reminders
            else -> error("Unsupported calendar URI: $uri")
        }
        val uriId = uri.pathSegments.lastOrNull()?.toLongOrNull()
        val selected = rows.filter { (id, row) ->
            (uriId == null || id == uriId) && matches(row, selection, selectionArgs)
        }
        val columns = projection?.toList() ?: selected.flatMap { it.value.keys }.distinct().toList()
        return MatrixCursor(columns.toTypedArray()).apply {
            selected.forEach { (id, row) ->
                addRow(columns.map { column -> if (column == "_id") id else row[column] })
            }
        }
    }

    @Synchronized
    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val input = values ?: ContentValues()
        when (uri.pathSegments.firstOrNull()) {
            "calendars" -> {
                if (enforceSyncAdapterOnWrites && !hasValidSyncAdapterParams(uri, input.getAsString(CalendarContract.Calendars.ACCOUNT_NAME), input.getAsString(CalendarContract.Calendars.ACCOUNT_TYPE))) {
                    throw IllegalArgumentException("Only sync adapters may create calendars")
                }
                if (rejectLocalCalendarCreation &&
                    input.getAsString(CalendarContract.Calendars.ACCOUNT_TYPE) == CalendarContract.ACCOUNT_TYPE_LOCAL
                ) {
                    throw SecurityException("Local calendar creation is denied")
                }
                val id = nextCalendarId.getAndIncrement()
                calendars[id] = input.toMap().apply { put(CalendarContract.Calendars._ID, id) }
                return Uri.withAppendedPath(uri, id.toString())
            }
            "events" -> {
                if (enforceSyncAdapterOnWrites && input.containsKey(CalendarContract.Events._SYNC_ID)) {
                    val calId = input.getAsLong(CalendarContract.Events.CALENDAR_ID)
                    val cal = calId?.let { calendars[it] }
                    val expectedName = cal?.get(CalendarContract.Calendars.ACCOUNT_NAME)?.toString()
                    val expectedType = cal?.get(CalendarContract.Calendars.ACCOUNT_TYPE)?.toString()
                    if (!hasValidSyncAdapterParams(uri, expectedName, expectedType)) {
                        throw IllegalArgumentException("Only sync adapters may write to _sync_id")
                    }
                }
                if (rejectSyncIdWrites && input.containsKey(CalendarContract.Events._SYNC_ID)) {
                    throw IllegalArgumentException("_SYNC_ID is not supported")
                }
                val id = nextEventId.getAndIncrement()
                events[id] = input.toMap().apply { put(CalendarContract.Events._ID, id) }
                return Uri.withAppendedPath(uri, id.toString())
            }
            "reminders" -> {
                val id = nextReminderId.getAndIncrement()
                reminders[id] = input.toMap()
                return Uri.withAppendedPath(uri, id.toString())
            }
            else -> error("Unsupported calendar URI: $uri")
        }
    }

    @Synchronized
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int {
        val rows = table(uri)
        val uriId = uri.pathSegments.lastOrNull()?.toLongOrNull()
        var changed = 0
        rows.forEach { (id, row) ->
            if ((uriId == null || id == uriId) && matches(row, selection, selectionArgs)) {
                row.putAll((values ?: ContentValues()).toMap())
                changed++
            }
        }
        updateCount += changed
        return changed
    }

    @Synchronized
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val rows = table(uri)
        val uriId = uri.pathSegments.lastOrNull()?.toLongOrNull()
        val ids = rows.filter { (id, row) ->
            (uriId == null || id == uriId) && matches(row, selection, selectionArgs)
        }.keys.toList()
        ids.forEach(rows::remove)
        return ids.size
    }

    override fun getType(uri: Uri): String? = null

    fun addCalendar(
        id: Long,
        name: String = "Personal",
        accountName: String = "user@example.test",
        accountType: String = "local.test",
        accessLevel: Int = CalendarContract.Calendars.CAL_ACCESS_OWNER,
    ) {
        calendars[id] = mutableMapOf<String, Any?>(
            CalendarContract.Calendars._ID to id,
            CalendarContract.Calendars.NAME to name,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME to name,
            CalendarContract.Calendars.ACCOUNT_NAME to accountName,
            CalendarContract.Calendars.ACCOUNT_TYPE to accountType,
            "calendar_access_level" to accessLevel,
        )
    }

    @Synchronized
    fun eventCount(): Int = events.size
    fun reminderCount(): Int = reminders.size
    fun event(id: Long): Map<String, Any?>? = events[id]
    fun editEvent(id: Long, key: String, value: Any?) {
        events[id]?.set(key, value)
    }
    fun removeEvent(id: Long) {
        events.remove(id)
    }
    fun removeCalendar(id: Long) {
        calendars.remove(id)
    }

    private fun table(uri: Uri): MutableMap<Long, MutableMap<String, Any?>> = when (uri.pathSegments.firstOrNull()) {
        "calendars" -> calendars
        "events" -> events
        "reminders" -> reminders
        else -> error("Unsupported calendar URI: $uri")
    }

    private fun matches(row: Map<String, Any?>, selection: String?, args: Array<out String>?): Boolean {
        if (selection.isNullOrBlank()) return true
        val clauses = selection.split(Regex("\\s+AND\\s+", RegexOption.IGNORE_CASE))
        return clauses.mapIndexed { index, clause ->
            val column = clause.substringBefore('=').trim().trim('(', ')')
            val expected = args?.getOrNull(index) ?: clause.substringAfter('=', "").trim().trim('"', '\'')
            row[column]?.toString() == expected
        }.all { it }
    }

    private fun hasValidSyncAdapterParams(uri: Uri, accountName: String?, accountType: String?): Boolean {
        val isSyncAdapter = uri.getBooleanQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, false)
        val uriName = uri.getQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME)
        val uriType = uri.getQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE)
        return isSyncAdapter &&
            !uriName.isNullOrBlank() &&
            !uriType.isNullOrBlank() &&
            (accountName == null || uriName == accountName) &&
            (accountType == null || uriType == accountType)
    }

    private fun ContentValues.toMap(): MutableMap<String, Any?> =
        valueSet().associateTo(mutableMapOf()) { it.key to it.value }
}
