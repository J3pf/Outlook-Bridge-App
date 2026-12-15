package dev.j3pf.outlookbridge.calendar

import android.Manifest
import android.app.Application
import android.content.Context
import android.provider.CalendarContract
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.ports.CalendarUpsertSyncInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.util.concurrent.ConcurrentHashMap

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], manifest = Config.NONE)
class AndroidCalendarSyncAdapterConcurrencyTest {
    private lateinit var context: Context
    private lateinit var provider: FakeCalendarProvider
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

        val slowStore = object : CalendarMappingStore {
            private val map = ConcurrentHashMap<String, CalendarMapping>()
            override suspend fun get(calendarKey: String): CalendarMapping? {
                delay(15)
                return map[calendarKey]
            }

            override suspend fun save(mapping: CalendarMapping) {
                map[mapping.calendarKey] = mapping
            }
        }
        adapter = AndroidCalendarSyncAdapter(context, slowStore)
    }

    @Test
    fun `concurrent upserts for the same calendarKey insert exactly once`() = runBlocking {
        val payload = RelayEventPayload.CalendarUpsert(
            calendarKey = "concurrent|2026-12-15T15:00:00Z",
            globalAppointmentId = "concurrent",
            entryId = "entry-concurrent",
            subject = "Concurrent Sync",
            startUtc = "2026-12-15T15:00:00.000Z",
            endUtc = "2026-12-15T16:00:00.000Z",
            allDay = false,
            location = "Room 1",
            organizer = "org@example.com",
            bodyPreview = "Preview",
            isRecurring = false,
            meetingStatus = 1,
            responseStatus = 3,
            busyStatus = 2,
            reminderMinutes = 15,
        )

        (1..8).map {
            async(Dispatchers.Default) {
                adapter.applyCalendarEvent(target, CalendarUpsertSyncInput(1L, payload))
            }
        }.awaitAll()

        assertEquals(1, provider.eventCount())
    }
}
