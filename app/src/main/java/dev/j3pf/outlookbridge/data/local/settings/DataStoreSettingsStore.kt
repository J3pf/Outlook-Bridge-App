package dev.j3pf.outlookbridge.data.local.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.j3pf.outlookbridge.domain.model.AppSettings
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.i18n.AppLocale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID

private val Context.outlookBridgeSettingsDataStore by preferencesDataStore(name = "outlook_bridge_settings")

class DataStoreSettingsStore(
    private val dataStore: DataStore<Preferences>,
) : SettingsStore {
    constructor(context: Context) : this(context.applicationContext.outlookBridgeSettingsDataStore)

    private val deviceIdMutex = Mutex()

    override val settings: Flow<AppSettings> = dataStore.data
        .onStart { ensureDeviceId() }
        .map(::toAppSettings)

    override suspend fun getSettings(): AppSettings {
        ensureDeviceId()
        return dataStore.data.first().let(::toAppSettings)
    }

    override suspend fun updateRelayBaseUrl(url: String) {
        dataStore.edit { it[RELAY_BASE_URL] = url }
    }

    override suspend fun updateBackgroundServiceEnabled(enabled: Boolean) {
        dataStore.edit { it[BACKGROUND_SERVICE_ENABLED] = enabled }
    }

    override suspend fun updateSelectedCalendar(
        calendarId: Long?,
        accountName: String?,
        accountType: String?,
    ) {
        dataStore.edit { preferences ->
            if (calendarId == null) preferences.remove(SELECTED_CALENDAR_ID)
            else preferences[SELECTED_CALENDAR_ID] = calendarId
            if (accountName == null) preferences.remove(SELECTED_CALENDAR_ACCOUNT_NAME)
            else preferences[SELECTED_CALENDAR_ACCOUNT_NAME] = accountName
            if (accountType == null) preferences.remove(SELECTED_CALENDAR_ACCOUNT_TYPE)
            else preferences[SELECTED_CALENDAR_ACCOUNT_TYPE] = accountType
        }
    }

    override suspend fun updateNotificationPrefs(
        mailEnabled: Boolean,
        calendarSyncEnabled: Boolean,
        hideLockScreenPreview: Boolean,
    ) {
        dataStore.edit { preferences ->
            preferences[MAIL_NOTIFICATIONS_ENABLED] = mailEnabled
            preferences[CALENDAR_SYNC_ENABLED] = calendarSyncEnabled
            preferences[HIDE_PREVIEW_ON_LOCK_SCREEN] = hideLockScreenPreview
        }
    }

    override suspend fun updatePreferredLanguage(languageTag: String) {
        dataStore.edit { preferences ->
            preferences[PREFERRED_LANGUAGE] = AppLocale.normalize(languageTag)
        }
    }

    override suspend fun updateTreatRelayZAsLocalTime(enabled: Boolean) {
        dataStore.edit { preferences ->
            preferences[TREAT_RELAY_Z_AS_LOCAL_TIME] = enabled
        }
    }

    override suspend fun recordConnectionFailure(): Int {
        var updatedCount = 0
        dataStore.edit { preferences ->
            val next = (preferences[CONSECUTIVE_FAILURES] ?: 0) + 1
            preferences[CONSECUTIVE_FAILURES] = next
            updatedCount = next
        }
        return updatedCount
    }

    override suspend fun resetConnectionFailures() {
        dataStore.edit { preferences ->
            if ((preferences[CONSECUTIVE_FAILURES] ?: 0) != 0) {
                preferences[CONSECUTIVE_FAILURES] = 0
            }
        }
    }

    private suspend fun ensureDeviceId(): String = deviceIdMutex.withLock {
        var deviceId = ""
        dataStore.edit { preferences ->
            deviceId = preferences[DEVICE_ID]?.takeIf(String::isNotBlank)
                ?: UUID.randomUUID().toString()
            preferences[DEVICE_ID] = deviceId
        }
        deviceId
    }

    private fun toAppSettings(preferences: Preferences) = AppSettings(
        relayBaseUrl = preferences[RELAY_BASE_URL] ?: DEFAULT_RELAY_BASE_URL,
        deviceId = preferences[DEVICE_ID] ?: UUID.randomUUID().toString(),
        backgroundServiceEnabled = preferences[BACKGROUND_SERVICE_ENABLED] ?: DEFAULT_BACKGROUND_SERVICE_ENABLED,
        selectedCalendarId = preferences[SELECTED_CALENDAR_ID],
        selectedCalendarAccountName = preferences[SELECTED_CALENDAR_ACCOUNT_NAME],
        selectedCalendarAccountType = preferences[SELECTED_CALENDAR_ACCOUNT_TYPE],
        mailNotificationsEnabled = preferences[MAIL_NOTIFICATIONS_ENABLED] ?: DEFAULT_MAIL_NOTIFICATIONS_ENABLED,
        calendarSyncEnabled = preferences[CALENDAR_SYNC_ENABLED] ?: DEFAULT_CALENDAR_SYNC_ENABLED,
        hidePreviewOnLockScreen = preferences[HIDE_PREVIEW_ON_LOCK_SCREEN] ?: DEFAULT_HIDE_PREVIEW_ON_LOCK_SCREEN,
        preferredLanguage = AppLocale.normalize(preferences[PREFERRED_LANGUAGE]),
        consecutiveFailures = preferences[CONSECUTIVE_FAILURES] ?: 0,
        treatRelayZAsLocalTime = preferences[TREAT_RELAY_Z_AS_LOCAL_TIME] ?: true,
    )

    companion object {
        private val RELAY_BASE_URL = stringPreferencesKey("relayBaseUrl")
        private val DEVICE_ID = stringPreferencesKey("deviceId")
        private val BACKGROUND_SERVICE_ENABLED = booleanPreferencesKey("backgroundServiceEnabled")
        private val SELECTED_CALENDAR_ID = longPreferencesKey("selectedCalendarId")
        private val SELECTED_CALENDAR_ACCOUNT_NAME = stringPreferencesKey("selectedCalendarAccountName")
        private val SELECTED_CALENDAR_ACCOUNT_TYPE = stringPreferencesKey("selectedCalendarAccountType")
        private val MAIL_NOTIFICATIONS_ENABLED = booleanPreferencesKey("mailNotificationsEnabled")
        private val CALENDAR_SYNC_ENABLED = booleanPreferencesKey("calendarSyncEnabled")
        private val HIDE_PREVIEW_ON_LOCK_SCREEN = booleanPreferencesKey("hidePreviewOnLockScreen")
        private val PREFERRED_LANGUAGE = stringPreferencesKey("preferredLanguage")
        private val CONSECUTIVE_FAILURES = intPreferencesKey("consecutiveFailures")
        private val TREAT_RELAY_Z_AS_LOCAL_TIME = booleanPreferencesKey("treatRelayZAsLocalTime")

        private const val DEFAULT_RELAY_BASE_URL = ""
        private const val DEFAULT_BACKGROUND_SERVICE_ENABLED = false
        private const val DEFAULT_MAIL_NOTIFICATIONS_ENABLED = true
        private const val DEFAULT_CALENDAR_SYNC_ENABLED = false
        private const val DEFAULT_HIDE_PREVIEW_ON_LOCK_SCREEN = false
    }
}
