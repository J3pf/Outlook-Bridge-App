package dev.j3pf.outlookbridge.calendar

import android.Manifest
import android.app.Application
import android.content.Context
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshotItem
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.ports.CalendarApplyOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarListResult
import dev.j3pf.outlookbridge.domain.ports.CalendarTargetResult
import dev.j3pf.outlookbridge.domain.ports.CalendarUpsertSyncInput
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidCalendarSyncAdapterTest {
    private lateinit var context: Context
    private lateinit var provider: FakeCalendarProvider
    private lateinit var store: FakeCalendarMappingStore
    private lateinit var adapter: AndroidCalendarSyncAdapter
    private val target = CalendarTarget(
        calendarId = 10L,
        displayName = "Personal",
        accountName = "user@example.test",
        accountType = "local.test",
        isLocalDedicated = false,
        isWritable = true,
    )

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        shadowOf(context.applicationContext as Application).grantPermissions(
            Manifest.permission.READ_CALENDAR,
            Manifest.permission.WRITE_CALENDAR,
        )
        provider = FakeCalendarProvider()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, provider)
        provider.addCalendar(target.calendarId)
        store = FakeCalendarMappingStore()
        adapter = AndroidCalendarSyncAdapter(context, store)
    }

    @Test
    fun insertsOnceThenNoOpsOnSameContentWhileAdvancingUpdatedSequence() = runBlocking {
        val first = adapter.applyCalendarEvent(target, input(seq = 1))
        assertTrue(first is CalendarApplyOutcome.Inserted)
        val eventId = (first as CalendarApplyOutcome.Inserted).androidEventId
        val second = adapter.applyCalendarEvent(target, input(seq = 2))
        assertEquals(CalendarApplyOutcome.Unchanged(eventId), second)
        assertEquals(1, provider.eventCount())
        assertEquals(0, provider.updateCount)
        assertEquals(null, provider.event(eventId)?.get(CalendarContract.Events.RRULE))
        assertEquals(2L, store.value("key-1")?.updatedSeq)
        assertEquals(eventId, store.value("key-1")?.androidEventId)
    }

    @Test
    fun updatesChangedContentAndRestoresExternallyEditedProviderValues() = runBlocking {
        val inserted = adapter.applyCalendarEvent(target, input(seq = 1)) as CalendarApplyOutcome.Inserted
        val changed = adapter.applyCalendarEvent(target, input(seq = 2, subject = "Changed"))
        assertEquals(CalendarApplyOutcome.Updated(inserted.androidEventId), changed)
        assertEquals("Changed", provider.event(inserted.androidEventId)?.get(CalendarContract.Events.TITLE))
        provider.editEvent(inserted.androidEventId, CalendarContract.Events.TITLE, "Edited on device")
        val restored = adapter.applyCalendarEvent(target, input(seq = 3, subject = "Changed"))
        assertEquals(CalendarApplyOutcome.Updated(inserted.androidEventId), restored)
        assertEquals("Changed", provider.event(inserted.androidEventId)?.get(CalendarContract.Events.TITLE))
        assertEquals(1, provider.eventCount())
    }

    @Test
    fun contentHashChangeUpdatesEvenWhenAndroidFieldsAreUnchanged() = runBlocking {
        val inserted = adapter.applyCalendarEvent(target, input(seq = 1)) as CalendarApplyOutcome.Inserted
        val changedRawResponse = adapter.applyCalendarEvent(target, input(seq = 2, responseStatus = 88))
        assertEquals(CalendarApplyOutcome.Updated(inserted.androidEventId), changedRawResponse)
        assertEquals(1, provider.updateCount)
        assertEquals(88, store.value("key-1")?.responseStatusRaw)
    }

    @Test
    fun externallyDeletedProviderRowIsRecoveredOrInsertedOnlyOnce() = runBlocking {
        val inserted = adapter.applyCalendarEvent(target, input(seq = 1)) as CalendarApplyOutcome.Inserted
        provider.removeEvent(inserted.androidEventId)
        val recovered = adapter.applyCalendarEvent(target, input(seq = 2))
        assertTrue(recovered is CalendarApplyOutcome.Inserted)
        assertEquals(1, provider.eventCount())
        val repeated = adapter.applyCalendarEvent(target, input(seq = 3))
        assertEquals(CalendarApplyOutcome.Unchanged((recovered as CalendarApplyOutcome.Inserted).androidEventId), repeated)
        assertEquals(1, provider.eventCount())
    }

    @Test
    fun rejectsUnsupportedSyncIdWritesOrRecoveryQueriesWithoutInsertingDuplicates() = runBlocking {
        provider.rejectSyncIdWrites = true
        val rejectedWrite = adapter.applyCalendarEvent(target, input(seq = 1))
        assertTrue(rejectedWrite is CalendarApplyOutcome.ProviderError)
        assertTrue((rejectedWrite as CalendarApplyOutcome.ProviderError).syncIdUnsupported)
        assertEquals(0, provider.eventCount())

        provider.rejectSyncIdWrites = false
        store.put(
            CalendarMapping(
                calendarKey = "key-1",
                androidEventId = 404L,
                contentHash = "old",
                updatedSeq = 0,
                deleted = false,
            ),
        )
        provider.rejectSyncIdQueries = true
        val rejectedQuery = adapter.applyCalendarEvent(target, input(seq = 2))
        assertTrue(rejectedQuery is CalendarApplyOutcome.ProviderError)
        assertTrue((rejectedQuery as CalendarApplyOutcome.ProviderError).syncIdUnsupported)
        assertEquals(0, provider.eventCount())
    }

    @Test
    fun deniedPermissionsAndNoWritableCalendarsAreReportedWithoutProviderMutation() = runBlocking {
        shadowOf(context.applicationContext as Application).denyPermissions(Manifest.permission.WRITE_CALENDAR)
        assertEquals(CalendarListResult.PermissionDenied, adapter.listWritableCalendars())
        assertEquals(CalendarTargetResult.PermissionDenied, adapter.ensureOrCreateTargetCalendar(null))
        assertEquals(CalendarApplyOutcome.PermissionDenied, adapter.applyCalendarEvent(target, input(seq = 1)))
        assertEquals(0, provider.eventCount())

        shadowOf(context.applicationContext as Application).grantPermissions(Manifest.permission.WRITE_CALENDAR)
        provider.removeCalendar(10L)
        provider.addCalendar(11L, accessLevel = CalendarContract.Calendars.CAL_ACCESS_READ)
        provider.rejectLocalCalendarCreation = true
        val noWritable = adapter.ensureOrCreateTargetCalendar(null)
        assertTrue(noWritable is CalendarTargetResult.SelectionRequired)
        assertTrue((noWritable as CalendarTargetResult.SelectionRequired).available.isEmpty())
    }

    @Test
    fun prefersDedicatedLocalCalendarAndFallsBackToSelectedWritableCalendar() = runBlocking {
        val local = adapter.ensureOrCreateTargetCalendar(preferredCalendarId = 10L)
        assertTrue(local is CalendarTargetResult.Ready)
        assertTrue((local as CalendarTargetResult.Ready).target.isLocalDedicated)
        assertEquals("OutlookBridgeLocal", local.target.accountName)

        provider.removeCalendar(100L)
        provider.rejectLocalCalendarCreation = true
        val fallback = adapter.ensureOrCreateTargetCalendar(preferredCalendarId = 10L)
        assertEquals(CalendarTargetResult.Ready(target), fallback)
    }

    @Test
    fun replacesReminderRowsAndDeletesEventAndRemindersIdempotently() = runBlocking {
        val inserted = adapter.applyCalendarEvent(target, input(seq = 1, reminderMinutes = 15)) as CalendarApplyOutcome.Inserted
        assertEquals(1, provider.reminderCount())
        val updated = adapter.applyCalendarEvent(target, input(seq = 2, reminderMinutes = 30))
        assertEquals(CalendarApplyOutcome.Updated(inserted.androidEventId), updated)
        assertEquals(1, provider.reminderCount())
        val mapping = store.value("key-1")!!
        val deleted = adapter.deleteCalendarEvent(target, dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput(3, "key-1"))
        assertEquals(CalendarDeleteOutcome.Deleted, deleted)
        assertEquals(0, provider.eventCount())
        assertEquals(0, provider.reminderCount())
        assertTrue(store.value("key-1")!!.deleted)
        assertNotEquals(mapping.updatedSeq, store.value("key-1")!!.updatedSeq)
        assertEquals(
            CalendarDeleteOutcome.AlreadyAbsent,
            adapter.deleteCalendarEvent(target, dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput(4, "key-1")),
        )
    }

    @Test
    fun zeroReminderRemovesPreviousReminderRows() = runBlocking {
        adapter.applyCalendarEvent(target, input(seq = 1, reminderMinutes = 10))
        val outcome = adapter.applyCalendarEvent(target, input(seq = 2, reminderMinutes = 0))
        assertTrue(outcome is CalendarApplyOutcome.Updated)
        assertEquals(0, provider.reminderCount())
    }

    @Test
    fun snapshotReconciliationHonorsPerItemSequenceAndDoesNotDeleteAbsentRows() = runBlocking {
        val inserted = adapter.applyCalendarEvent(target, input(seq = 10)) as CalendarApplyOutcome.Inserted
        val staleTombstone = snapshotItem(deleted = true, updatedSeq = 9)
        val result = adapter.reconcileSnapshot(target, CalendarSnapshot(items = listOf(staleTombstone), lastSeq = 500))
        assertEquals(0, result.deletedCount)
        assertFalse(store.value("key-1")!!.deleted)
        assertEquals(1, provider.eventCount())

        val emptyResult = adapter.reconcileSnapshot(target, CalendarSnapshot(items = emptyList(), lastSeq = 600))
        assertEquals(0, emptyResult.deletedCount)
        assertEquals(1, provider.eventCount())
        assertEquals(inserted.androidEventId, store.value("key-1")?.androidEventId)

        val restored = snapshotItem(deleted = false, updatedSeq = 11)
        val upsertResult = adapter.reconcileSnapshot(target, CalendarSnapshot(items = listOf(restored), lastSeq = 700))
        assertEquals(1, upsertResult.upsertedCount)
        assertEquals("snapshot-hash", store.value("key-1")?.contentHash)
        val tombstone = snapshotItem(deleted = true, updatedSeq = 12)
        val deleteResult = adapter.reconcileSnapshot(target, CalendarSnapshot(items = listOf(tombstone), lastSeq = 800))
        assertEquals(1, deleteResult.deletedCount)
        assertEquals(0, provider.eventCount())
        assertTrue(store.value("key-1")!!.deleted)
        val repeatedTombstone = adapter.reconcileSnapshot(target, CalendarSnapshot(items = listOf(tombstone), lastSeq = 900))
        assertEquals(1, repeatedTombstone.deletedCount)
        assertEquals(0, provider.eventCount())
    }

    @Test
    fun providerErrorsUseTheSelectedLanguage() = runBlocking {
        provider.rejectLocalCalendarCreation = true
        val englishAdapter = AndroidCalendarSyncAdapter(context, store, languageProvider = { "en" })

        val result = englishAdapter.ensureOrCreateTargetCalendar(preferredCalendarId = null)

        assertTrue(result is CalendarTargetResult.SelectionRequired)
        assertEquals("Select a writable calendar.", (result as CalendarTargetResult.SelectionRequired).reason)
    }

    @Test
    fun usesCallerIsSyncAdapterForDedicatedCalendarCreationAndSyncIdMutations() = runBlocking {
        provider.enforceSyncAdapterOnWrites = true
        val ready = adapter.ensureOrCreateTargetCalendar(preferredCalendarId = null)
        assertTrue(ready is CalendarTargetResult.Ready)
        val dedicated = (ready as CalendarTargetResult.Ready).target
        assertTrue(dedicated.isLocalDedicated)

        val inserted = adapter.applyCalendarEvent(dedicated, input(seq = 1, subject = "Reunión"))
        assertTrue("Expected Inserted but got $inserted", inserted is CalendarApplyOutcome.Inserted)
        val eventId = (inserted as CalendarApplyOutcome.Inserted).androidEventId

        val updated = adapter.applyCalendarEvent(dedicated, input(seq = 2, subject = "Reunión actualizada"))
        assertEquals(CalendarApplyOutcome.Updated(eventId), updated)

        val deleted = adapter.deleteCalendarEvent(
            dedicated,
            dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput(3, "key-1"),
        )
        assertEquals(CalendarDeleteOutcome.Deleted, deleted)
    }

    private fun input(
        seq: Long,
        subject: String = "Meeting",
        reminderMinutes: Int = 0,
        responseStatus: Int = 87,
    ) = CalendarUpsertSyncInput(
        seq = seq,
        payload = RelayEventPayload.CalendarUpsert(
            calendarKey = "key-1",
            globalAppointmentId = null,
            entryId = null,
            subject = subject,
            startUtc = "2025-03-09T12:30:00Z",
            endUtc = "2025-03-09T13:30:00Z",
            allDay = false,
            location = null,
            organizer = null,
            bodyPreview = null,
            isRecurring = true,
            meetingStatus = 0,
            responseStatus = responseStatus,
            busyStatus = 4,
            reminderMinutes = reminderMinutes,
        ),
    )

    private fun snapshotItem(deleted: Boolean, updatedSeq: Long) = CalendarSnapshotItem(
        calendarKey = "key-1",
        globalAppointmentId = null,
        entryId = null,
        subject = "Meeting",
        startUtc = "2025-03-09T12:30:00Z",
        endUtc = "2025-03-09T13:30:00Z",
        allDay = false,
        location = null,
        organizer = null,
        bodyPreview = null,
        isRecurring = true,
        meetingStatus = 0,
        responseStatus = 87,
        busyStatus = 4,
        reminderMinutes = 0,
        deleted = deleted,
        contentHash = "snapshot-hash",
        updatedSeq = updatedSeq,
        updatedAt = "2025-03-09T00:00:00Z",
    )
}
