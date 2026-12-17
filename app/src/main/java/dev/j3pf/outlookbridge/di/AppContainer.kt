package dev.j3pf.outlookbridge.di

import android.content.Context
import androidx.room.Room
import dev.j3pf.outlookbridge.calendar.AndroidCalendarSyncAdapter
import dev.j3pf.outlookbridge.i18n.AppLocale
import dev.j3pf.outlookbridge.data.local.AttachmentCacheStore
import dev.j3pf.outlookbridge.data.local.RoomLocalEventStore
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.data.local.db.RoomCalendarMappingRepository
import dev.j3pf.outlookbridge.data.local.security.KeystoreTokenStore
import dev.j3pf.outlookbridge.data.local.settings.DataStoreSettingsStore
import dev.j3pf.outlookbridge.data.network.OkHttpRelayApiClient
import dev.j3pf.outlookbridge.data.network.OkHttpRelayWebSocketClient
import dev.j3pf.outlookbridge.notifications.AndroidNotificationDispatcher
import dev.j3pf.outlookbridge.notifications.NotificationOutboxProcessor
import dev.j3pf.outlookbridge.sync.AttachmentDownloadManager
import dev.j3pf.outlookbridge.sync.RoomCalendarMappingStore
import dev.j3pf.outlookbridge.sync.SyncCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    private val languageScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    var currentLanguageTag: String = AppLocale.SPANISH
        private set

    @Volatile
    var currentTreatRelayZAsLocal: Boolean = true
        private set

    init {
        languageScope.launch {
            settingsStore.settings.collect { settings ->
                currentLanguageTag = AppLocale.normalize(settings.preferredLanguage)
                currentTreatRelayZAsLocal = settings.treatRelayZAsLocalTime
            }
        }
    }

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
        ).addMigrations(
            OutlookBridgeDatabase.MIGRATION_1_2,
            OutlookBridgeDatabase.MIGRATION_2_3,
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
        AndroidCalendarSyncAdapter(
            appContext,
            RoomCalendarMappingStore(calendarMappingRepository),
            languageProvider = { currentLanguageTag },
            treatZAsLocalProvider = { currentTreatRelayZAsLocal },
        )
    }

    val notificationDispatcher: AndroidNotificationDispatcher by lazy {
        AndroidNotificationDispatcher(
            appContext,
            languageProvider = { currentLanguageTag },
        )
    }

    val outboxProcessor: NotificationOutboxProcessor by lazy {
        NotificationOutboxProcessor(localEventStore, notificationDispatcher) { eventId ->
            database.notificationOutboxDao().getByEventId(eventId)?.mailKey?.takeIf(String::isNotBlank)
        }
    }

    val attachmentCacheStore: AttachmentCacheStore by lazy {
        AttachmentCacheStore(appContext)
    }

    val attachmentDownloadManager: AttachmentDownloadManager by lazy {
        AttachmentDownloadManager(
            apiClient = apiClient,
            tokenStore = tokenStore,
            settingsStore = settingsStore,
            localEventStore = localEventStore,
            attachmentCacheStore = attachmentCacheStore,
            temporaryDirectory = appContext.cacheDir,
        )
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
            attachmentDownloadManager = attachmentDownloadManager,
            localizedContext = appContext,
        )
    }
}
