package dev.j3pf.outlookbridge.di

import android.content.Context
import androidx.room.Room
import dev.j3pf.outlookbridge.calendar.AndroidCalendarSyncAdapter
import dev.j3pf.outlookbridge.data.local.RoomLocalEventStore
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.data.local.db.RoomCalendarMappingRepository
import dev.j3pf.outlookbridge.data.local.security.KeystoreTokenStore
import dev.j3pf.outlookbridge.data.local.settings.DataStoreSettingsStore
import dev.j3pf.outlookbridge.data.network.OkHttpRelayApiClient
import dev.j3pf.outlookbridge.data.network.OkHttpRelayWebSocketClient
import dev.j3pf.outlookbridge.notifications.AndroidNotificationDispatcher
import dev.j3pf.outlookbridge.notifications.NotificationOutboxProcessor
import dev.j3pf.outlookbridge.sync.RoomCalendarMappingStore
import dev.j3pf.outlookbridge.sync.SyncCoordinator
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    val database: OutlookBridgeDatabase by lazy {
        Room.databaseBuilder(
            appContext,
            OutlookBridgeDatabase::class.java,
            "outlook_bridge.db",
        ).build()
    }

    val calendarMappingRepository: RoomCalendarMappingRepository by lazy {
        RoomCalendarMappingRepository(database.calendarMappingDao())
    }

    val localEventStore: RoomLocalEventStore by lazy {
        RoomLocalEventStore(database)
    }

    val tokenStore: KeystoreTokenStore by lazy {
        KeystoreTokenStore(appContext)
    }

    val settingsStore: DataStoreSettingsStore by lazy {
        DataStoreSettingsStore(appContext)
    }

    val apiClient: OkHttpRelayApiClient by lazy {
        OkHttpRelayApiClient(okHttpClient)
    }

    val webSocketClient: OkHttpRelayWebSocketClient by lazy {
        OkHttpRelayWebSocketClient(okHttpClient)
    }

    val calendarSyncAdapter: AndroidCalendarSyncAdapter by lazy {
        AndroidCalendarSyncAdapter(appContext, RoomCalendarMappingStore(calendarMappingRepository))
    }

    val notificationDispatcher: AndroidNotificationDispatcher by lazy {
        AndroidNotificationDispatcher(appContext)
    }

    val outboxProcessor: NotificationOutboxProcessor by lazy {
        NotificationOutboxProcessor(localEventStore, notificationDispatcher)
    }

    val syncCoordinator: SyncCoordinator by lazy {
        SyncCoordinator(
            apiClient = apiClient,
            webSocketClient = webSocketClient,
            localEventStore = localEventStore,
            calendarSyncAdapter = calendarSyncAdapter,
            notificationDispatcher = notificationDispatcher,
            outboxProcessor = outboxProcessor,
            tokenStore = tokenStore,
            settingsStore = settingsStore,
        )
    }
}
