package dev.j3pf.outlookbridge.calendar

import android.Manifest
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.provider.CalendarContract
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshotItem
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.ports.CalendarApplyOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput
import dev.j3pf.outlookbridge.domain.ports.CalendarListResult
import dev.j3pf.outlookbridge.domain.ports.CalendarReconcileOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarSyncAdapter
import dev.j3pf.outlookbridge.domain.ports.CalendarTargetResult
import dev.j3pf.outlookbridge.domain.ports.CalendarUpsertSyncInput
import dev.j3pf.outlookbridge.i18n.AppLocale
import dev.j3pf.outlookbridge.i18n.localizedFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.TimeZone

/** CalendarContract adapter; the mapping store keeps provider identity separate from provider APIs. */
class AndroidCalendarSyncAdapter(
    private val context: Context,
    private val mappingStore: CalendarMappingStore,
    private val languageProvider: () -> String = { AppLocale.SPANISH },
    private val treatZAsLocalProvider: () -> Boolean = { false },
) : CalendarSyncAdapter {
    private val resolver: ContentResolver
        get() = context.contentResolver
    private val mutationMutex = Mutex()

    override suspend fun listWritableCalendars(): CalendarListResult = withContext(Dispatchers.IO) {
        if (!hasCalendarPermissions()) return@withContext CalendarListResult.PermissionDenied
        try {
            CalendarListResult.Success(queryWritableCalendars())
        } catch (error: SecurityException) {
            CalendarListResult.Error(localizedError(R.string.cal_err_permission_denied))
        } catch (error: IllegalArgumentException) {
            CalendarListResult.Error(localizedError(R.string.cal_err_query_rejected))
        }
    }

    override suspend fun ensureOrCreateTargetCalendar(preferredCalendarId: Long?): CalendarTargetResult =
        mutationMutex.withLock {
            withContext(Dispatchers.IO) {
                if (!hasCalendarPermissions()) return@withContext CalendarTargetResult.PermissionDenied
                val calendars = try {
                    queryWritableCalendars()
                } catch (error: SecurityException) {
                    return@withContext CalendarTargetResult.Error(localizedError(R.string.cal_err_permission_denied))
                } catch (error: IllegalArgumentException) {
                    return@withContext CalendarTargetResult.Error(localizedError(R.string.cal_err_query_rejected))
                }

                calendars.firstOrNull { it.isLocalDedicated }?.let {
                    return@withContext CalendarTargetResult.Ready(it)
                }

                val localCalendar = tryCreateDedicatedCalendar()
                if (localCalendar != null) return@withContext CalendarTargetResult.Ready(localCalendar)

                val preferred = calendars.firstOrNull { it.calendarId == preferredCalendarId && it.isWritable }
                if (preferred != null) return@withContext CalendarTargetResult.Ready(preferred)
                CalendarTargetResult.SelectionRequired(
                    reason = if (calendars.isEmpty()) {
                        localizedError(R.string.cal_err_no_writable_available)
                    } else {
                        localizedError(R.string.cal_err_select_writable)
                    },
                    available = calendars,
                )
            }
        }

    override suspend fun applyCalendarEvent(
        target: CalendarTarget,
        input: CalendarUpsertSyncInput,
    ): CalendarApplyOutcome = mutationMutex.withLock {
        withContext(Dispatchers.IO) {
            applyCalendarEventLocked(target, input, CalendarFieldMapper.computeUpsertContentHash(input.payload))
        }
    }

    override suspend fun deleteCalendarEvent(
        target: CalendarTarget,
        input: CalendarDeleteSyncInput,
    ): CalendarDeleteOutcome = mutationMutex.withLock {
        withContext(Dispatchers.IO) {
            deleteCalendarEventLocked(target, input)
        }
    }

    private suspend fun deleteCalendarEventLocked(
        target: CalendarTarget,
        input: CalendarDeleteSyncInput,
    ): CalendarDeleteOutcome {
        if (!hasCalendarPermissions()) return CalendarDeleteOutcome.PermissionDenied
        if (!target.isWritable) return CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_not_writable))
        val mapping = mappingStore.get(input.calendarKey)
        if (mapping != null && input.seq < mapping.updatedSeq) return CalendarDeleteOutcome.AlreadyAbsent
        val writable = try {
            targetStillWritable(target)
        } catch (error: SecurityException) {
            return CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_permission_denied))
        } catch (error: IllegalArgumentException) {
            return CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_query_rejected))
        }
        if (!writable) return CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_no_longer_writable))

        return try {
            var event = mapping?.androidEventId?.let { queryEventById(it, target) }
            val mappedEventIsInAnotherCalendar = event != null && event.calendarId != target.calendarId
            if (mappedEventIsInAnotherCalendar) event = null
            if (event == null) {
                if (!mappedEventIsInAnotherCalendar) mapping?.androidEventId?.let(::deleteReminders)
                if (mapping != null && !target.syncIdSupported) {
                    return CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_sync_id_unsupported))
                }
                event = findEventBySyncId(target, input.calendarKey)
            }
            val eventId = event?.id
            if (eventId != null) {
                deleteReminders(eventId)
                resolver.delete(
                    ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
                        .asSyncAdapterUri(target.accountName, target.accountType),
                    null,
                    null,
                )
            }
            val deletedMapping = (mapping ?: emptyMapping(input.calendarKey, input.seq)).copy(
                androidEventId = eventId ?: mapping?.androidEventId,
                updatedSeq = input.seq,
                deleted = true,
            )
            mappingStore.save(deletedMapping)
            if (eventId == null) CalendarDeleteOutcome.AlreadyAbsent else CalendarDeleteOutcome.Deleted
        } catch (error: SyncIdProviderException) {
            CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_sync_id_rejected))
        } catch (error: SecurityException) {
            CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_permission_denied))
        } catch (error: IllegalArgumentException) {
            CalendarDeleteOutcome.ProviderError(localizedError(R.string.cal_err_operation_rejected))
        }
    }

    override suspend fun reconcileSnapshot(
        target: CalendarTarget,
        snapshot: CalendarSnapshot,
    ): CalendarReconcileOutcome = mutationMutex.withLock {
        withContext(Dispatchers.IO) {
            var upserted = 0
            var deleted = 0
            val errors = mutableListOf<String>()
            snapshot.items.forEach { item ->
                val existing = mappingStore.get(item.calendarKey)
                if (existing != null && item.updatedSeq < existing.updatedSeq) return@forEach
                if (item.deleted) {
                    when (val outcome = deleteCalendarEventLocked(target, CalendarDeleteSyncInput(item.updatedSeq, item.calendarKey))) {
                        CalendarDeleteOutcome.Deleted, CalendarDeleteOutcome.AlreadyAbsent -> deleted++
                        CalendarDeleteOutcome.PermissionDenied -> errors += localizedError(R.string.cal_err_delete_permission, item.calendarKey)
                        is CalendarDeleteOutcome.ProviderError -> errors += outcome.message
                    }
                } else {
                    val payload = item.toUpsertPayload()
                    when (val outcome = applyCalendarEventLocked(
                        target,
                        CalendarUpsertSyncInput(item.updatedSeq, payload),
                        item.contentHash,
                    )) {
                        is CalendarApplyOutcome.Inserted, is CalendarApplyOutcome.Updated, is CalendarApplyOutcome.Unchanged -> upserted++
                        CalendarApplyOutcome.PermissionDenied -> errors += localizedError(R.string.cal_err_apply_permission, item.calendarKey)
                        is CalendarApplyOutcome.ProviderError -> errors += outcome.message
                    }
                }
            }
            CalendarReconcileOutcome(upsertedCount = upserted, deletedCount = deleted, errors = errors)
        }
    }

    private suspend fun applyCalendarEventLocked(
        target: CalendarTarget,
        input: CalendarUpsertSyncInput,
        contentHash: String,
    ): CalendarApplyOutcome {
        if (!hasCalendarPermissions()) return CalendarApplyOutcome.PermissionDenied
        if (!target.isWritable) return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_not_writable))
        val values = CalendarFieldMapper.map(input.payload, interpretZAsLocalTime = treatZAsLocalProvider())
        val existingMapping = mappingStore.get(input.payload.calendarKey)
        if (existingMapping != null && input.seq < existingMapping.updatedSeq) {
            return CalendarApplyOutcome.Unchanged(existingMapping.androidEventId ?: 0L)
        }
        val writable = try {
            targetStillWritable(target)
        } catch (error: SecurityException) {
            return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_permission_denied))
        } catch (error: IllegalArgumentException) {
            return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_query_rejected))
        }
        if (!writable) return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_no_longer_writable))
        if (!target.syncIdSupported && existingMapping?.androidEventId == null) {
            return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_sync_id_unsupported), syncIdUnsupported = true)
        }

        return try {
            var event = existingMapping?.androidEventId?.let { queryEventById(it, target) }
            if (event != null && event.calendarId != target.calendarId) event = null
            if (event == null) event = findEventBySyncId(target, input.payload.calendarKey)
            if (event == null) {
                if (!target.syncIdSupported) {
                    return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_sync_id_unsupported), syncIdUnsupported = true)
                }
                val insertValues = values.toContentValues(target.calendarId).apply {
                    put(CalendarContract.Events._SYNC_ID, input.payload.calendarKey)
                }
                val insertedUri = try {
                    resolver.insert(
                        CalendarContract.Events.CONTENT_URI.asSyncAdapterUri(target.accountName, target.accountType),
                        insertValues,
                    )
                } catch (error: SecurityException) {
                    return CalendarApplyOutcome.ProviderError(
                        localizedError(R.string.cal_err_sync_id_rejected),
                        syncIdUnsupported = true,
                    )
                } catch (error: IllegalArgumentException) {
                    return CalendarApplyOutcome.ProviderError(
                        localizedError(R.string.cal_err_sync_id_rejected),
                        syncIdUnsupported = true,
                    )
                } ?: return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_no_event_uri))
                val eventId = ContentUris.parseId(insertedUri)
                replaceReminders(eventId, values.reminderMinutes)
                mappingStore.save(input.payload.toMapping(eventId, contentHash, input.seq))
                return CalendarApplyOutcome.Inserted(eventId)
            }

            val expected = values.toContentValues(target.calendarId)
            val eventChanged = !expected.matches(event)
            val remindersChanged = !remindersMatch(event.id, values.reminderMinutes)
            val contentHashChanged = existingMapping != null && existingMapping.contentHash != contentHash
            if (!eventChanged && !remindersChanged && !contentHashChanged) {
                mappingStore.save(input.payload.toMapping(event.id, contentHash, input.seq))
                return CalendarApplyOutcome.Unchanged(event.id)
            }
            if (eventChanged || contentHashChanged) {
                val count = resolver.update(
                    ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.id)
                        .asSyncAdapterUri(target.accountName, target.accountType),
                    expected,
                    null,
                    null,
                )
                if (count == 0) return CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_event_disappeared))
            }
            if (remindersChanged) replaceReminders(event.id, values.reminderMinutes)
            mappingStore.save(input.payload.toMapping(event.id, contentHash, input.seq))
            CalendarApplyOutcome.Updated(event.id)
        } catch (error: SyncIdProviderException) {
            CalendarApplyOutcome.ProviderError(
                localizedError(R.string.cal_err_sync_id_rejected),
                syncIdUnsupported = true,
            )
        } catch (error: SecurityException) {
            CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_permission_denied))
        } catch (error: IllegalArgumentException) {
            CalendarApplyOutcome.ProviderError(localizedError(R.string.cal_err_operation_rejected))
        }
    }

    private fun queryWritableCalendars(): List<CalendarTarget> {
        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CAL_ACCESS_LEVEL_COLUMN,
        )
        val calendars = mutableListOf<CalendarTarget>()
        resolver.query(CalendarContract.Calendars.CONTENT_URI, projection, null, null, null)?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow(CalendarContract.Calendars._ID)
            val nameColumn = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
            val accountNameColumn = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_NAME)
            val accountTypeColumn = cursor.getColumnIndexOrThrow(CalendarContract.Calendars.ACCOUNT_TYPE)
            val accessColumn = cursor.getColumnIndexOrThrow(CAL_ACCESS_LEVEL_COLUMN)
            while (cursor.moveToNext()) {
                val accountName = cursor.getString(accountNameColumn).orEmpty()
                val accountType = cursor.getString(accountTypeColumn).orEmpty()
                val isLocal = accountName == LOCAL_ACCOUNT_NAME && accountType == CalendarContract.ACCOUNT_TYPE_LOCAL
                val accessLevel = cursor.getInt(accessColumn)
                if (accessLevel < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                calendars += CalendarTarget(
                    calendarId = cursor.getLong(idColumn),
                    displayName = cursor.getString(nameColumn).orEmpty(),
                    accountName = accountName,
                    accountType = accountType,
                    isLocalDedicated = isLocal,
                    isWritable = true,
                    syncIdSupported = true,
                )
            }
        } ?: throw IllegalArgumentException("Calendar provider returned no calendar cursor.")
        return calendars
    }

    private fun tryCreateDedicatedCalendar(): CalendarTarget? {
        val values = ContentValues().apply {
            put(CalendarContract.Calendars.ACCOUNT_NAME, LOCAL_ACCOUNT_NAME)
            put(CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL)
            put(CalendarContract.Calendars.NAME, LOCAL_CALENDAR_NAME)
            put(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, LOCAL_CALENDAR_NAME)
            put(CalendarContract.Calendars.OWNER_ACCOUNT, LOCAL_ACCOUNT_NAME)
            put("calendar_color", DEFAULT_CALENDAR_COLOR)
            put(CalendarContract.Calendars.VISIBLE, 1)
            put(CalendarContract.Calendars.SYNC_EVENTS, 1)
            put(CalendarContract.Calendars.CALENDAR_TIME_ZONE, TimeZone.getDefault().id)
            put(CAL_ACCESS_LEVEL_COLUMN, CalendarContract.Calendars.CAL_ACCESS_OWNER)
        }
        return try {
            val uri = resolver.insert(
                CalendarContract.Calendars.CONTENT_URI.asSyncAdapterUri(LOCAL_ACCOUNT_NAME, CalendarContract.ACCOUNT_TYPE_LOCAL),
                values,
            ) ?: return null
            val id = ContentUris.parseId(uri)
            CalendarTarget(
                calendarId = id,
                displayName = LOCAL_CALENDAR_NAME,
                accountName = LOCAL_ACCOUNT_NAME,
                accountType = CalendarContract.ACCOUNT_TYPE_LOCAL,
                isLocalDedicated = true,
                isWritable = true,
            )
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun targetStillWritable(target: CalendarTarget): Boolean {
        val projection = arrayOf(CalendarContract.Calendars._ID, CAL_ACCESS_LEVEL_COLUMN)
        return resolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            projection,
            "${CalendarContract.Calendars._ID} = ?",
            arrayOf(target.calendarId.toString()),
            null,
        )?.use { cursor ->
            if (!cursor.moveToFirst()) return false
            return cursor.getInt(cursor.getColumnIndexOrThrow(CAL_ACCESS_LEVEL_COLUMN)) >=
                CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
        } ?: throw IllegalArgumentException("Calendar provider returned no calendar cursor.")
    }

    private fun queryEventById(eventId: Long, target: CalendarTarget): ProviderEvent? = querySingleEvent(
        ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
            .asSyncAdapterUri(target.accountName, target.accountType),
        null,
        null,
    )

    private fun findEventBySyncId(target: CalendarTarget, calendarKey: String): ProviderEvent? = try {
        querySingleEvent(
            CalendarContract.Events.CONTENT_URI.asSyncAdapterUri(target.accountName, target.accountType),
            "${CalendarContract.Events.CALENDAR_ID} = ? AND ${CalendarContract.Events._SYNC_ID} = ?",
            arrayOf(target.calendarId.toString(), calendarKey),
        )
    } catch (error: SecurityException) {
        throw SyncIdProviderException(localizedError(R.string.cal_err_sync_id_rejected))
    } catch (error: IllegalArgumentException) {
        throw SyncIdProviderException(localizedError(R.string.cal_err_sync_id_rejected))
    }

    private fun Uri.asSyncAdapterUri(accountName: String?, accountType: String?): Uri = buildUpon().apply {
        appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
        if (!accountName.isNullOrBlank() && !accountType.isNullOrBlank()) {
            appendQueryParameter(CalendarContract.Calendars.ACCOUNT_NAME, accountName)
            appendQueryParameter(CalendarContract.Calendars.ACCOUNT_TYPE, accountType)
        }
    }.build()

    private fun localizedError(resourceId: Int, vararg args: Any): String =
        context.localizedFor(languageProvider()).getString(resourceId, *args)

    private fun querySingleEvent(uri: Uri, selection: String?, selectionArgs: Array<String>?): ProviderEvent? {
        resolver.query(uri, EVENT_PROJECTION, selection, selectionArgs, null)?.use { cursor ->
            if (!cursor.moveToFirst()) return null
            return ProviderEvent.read(cursor)
        } ?: throw IllegalArgumentException("Calendar provider returned no event cursor.")
    }

    private fun replaceReminders(eventId: Long, reminderMinutes: Int) {
        resolver.delete(
            CalendarContract.Reminders.CONTENT_URI,
            "${CalendarContract.Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString()),
        )
        if (reminderMinutes > 0) {
            val reminder = ContentValues().apply {
                put(CalendarContract.Reminders.EVENT_ID, eventId)
                put(CalendarContract.Reminders.MINUTES, reminderMinutes)
                put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
            }
            resolver.insert(CalendarContract.Reminders.CONTENT_URI, reminder)
                ?: throw IllegalArgumentException("Calendar provider did not create the reminder.")
        }
    }

    private fun remindersMatch(eventId: Long, reminderMinutes: Int): Boolean {
        val found = mutableListOf<Pair<Int, Int>>()
        resolver.query(
            CalendarContract.Reminders.CONTENT_URI,
            arrayOf(CalendarContract.Reminders.MINUTES, CalendarContract.Reminders.METHOD),
            "${CalendarContract.Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString()),
            null,
        )?.use { cursor ->
            val minutesColumn = cursor.getColumnIndexOrThrow(CalendarContract.Reminders.MINUTES)
            val methodColumn = cursor.getColumnIndexOrThrow(CalendarContract.Reminders.METHOD)
            while (cursor.moveToNext()) found += cursor.getInt(minutesColumn) to cursor.getInt(methodColumn)
        } ?: throw IllegalArgumentException("Calendar provider returned no reminder cursor.")
        val expected = if (reminderMinutes > 0) {
            listOf(reminderMinutes to CalendarContract.Reminders.METHOD_ALERT)
        } else {
            emptyList()
        }
        return found == expected
    }

    private fun deleteReminders(eventId: Long) {
        resolver.delete(
            CalendarContract.Reminders.CONTENT_URI,
            "${CalendarContract.Reminders.EVENT_ID} = ?",
            arrayOf(eventId.toString()),
        )
    }

    private fun hasCalendarPermissions(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    private fun RelayEventPayload.CalendarUpsert.toMapping(
        androidEventId: Long,
        contentHash: String,
        seq: Long,
    ) = CalendarMapping(
        calendarKey = calendarKey,
        androidEventId = androidEventId,
        contentHash = contentHash,
        updatedSeq = seq,
        deleted = false,
        subject = subject,
        startUtc = startUtc,
        endUtc = endUtc,
        allDay = allDay,
        location = location,
        organizer = organizer,
        bodyPreview = bodyPreview,
        isRecurring = isRecurring,
        busyStatusRaw = busyStatus,
        meetingStatusRaw = meetingStatus,
        responseStatusRaw = responseStatus,
        reminderMinutes = reminderMinutes,
    )

    private fun CalendarSnapshotItem.toUpsertPayload() = RelayEventPayload.CalendarUpsert(
        calendarKey = calendarKey,
        globalAppointmentId = globalAppointmentId,
        entryId = entryId,
        subject = subject,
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

    private fun emptyMapping(calendarKey: String, seq: Long) = CalendarMapping(
        calendarKey = calendarKey,
        androidEventId = null,
        contentHash = "",
        updatedSeq = seq,
        deleted = true,
    )

    private fun ContentValues.matches(event: ProviderEvent): Boolean {
        valueSet().forEach { (column, expected) ->
            val actual = event.values[column]
            if (expected == null) {
                if (actual != null) return false
            } else if (expected.toString() != actual?.toString()) {
                return false
            }
        }
        return true
    }

    private data class ProviderEvent(val id: Long, val calendarId: Long, val values: Map<String, Any?>) {
        companion object {
            fun read(cursor: Cursor): ProviderEvent {
                val values = EVENT_PROJECTION.associateWith { column ->
                    val index = cursor.getColumnIndexOrThrow(column)
                    when (cursor.getType(index)) {
                        Cursor.FIELD_TYPE_NULL -> null
                        Cursor.FIELD_TYPE_INTEGER -> cursor.getLong(index)
                        Cursor.FIELD_TYPE_FLOAT -> cursor.getDouble(index)
                        else -> cursor.getString(index)
                    }
                }
                return ProviderEvent(
                    id = cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Events._ID)),
                    calendarId = cursor.getLong(cursor.getColumnIndexOrThrow(CalendarContract.Events.CALENDAR_ID)),
                    values = values,
                )
            }
        }
    }

    private class SyncIdProviderException(message: String) : RuntimeException(message)

    private companion object {
        const val LOCAL_ACCOUNT_NAME = "OutlookBridgeLocal"
        const val LOCAL_CALENDAR_NAME = "Outlook Bridge"
        const val DEFAULT_CALENDAR_COLOR = 0xFF607D8B.toInt()
        const val CAL_ACCESS_LEVEL_COLUMN = "calendar_access_level"
        val EVENT_PROJECTION = arrayOf(
            CalendarContract.Events._ID,
            CalendarContract.Events.CALENDAR_ID,
            CalendarContract.Events.DTSTART,
            CalendarContract.Events.DTEND,
            CalendarContract.Events.EVENT_TIMEZONE,
            CalendarContract.Events.ALL_DAY,
            CalendarContract.Events.TITLE,
            CalendarContract.Events.EVENT_LOCATION,
            CalendarContract.Events.ORGANIZER,
            CalendarContract.Events.DESCRIPTION,
            CalendarContract.Events.AVAILABILITY,
            CalendarContract.Events.STATUS,
            CalendarContract.Events.HAS_ALARM,
            CalendarContract.Events.RRULE,
        )
    }
}
