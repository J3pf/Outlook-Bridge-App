package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr

@Composable
fun SetupScreen(
    state: MainUiState,
    onRelayUrlChanged: (String) -> Unit,
    onTokenInputChanged: (String) -> Unit,
    onSaveConnectionConfig: () -> Unit,
    onTestReachability: () -> Unit,
    onValidateToken: () -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onToggleMailNotifications: (Boolean) -> Unit,
    onToggleCalendarSync: (Boolean) -> Unit,
    onToggleHideLockScreenPreview: (Boolean) -> Unit,
    onToggleTreatRelayZAsLocalTime: (Boolean) -> Unit,
    onRefreshCalendars: () -> Unit,
    onSelectCalendar: (CalendarTarget) -> Unit,
    onSelectLanguage: (String) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestCalendarPermissions: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(appStr(R.string.setup_title), style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(appStr(R.string.setup_language_title), style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = state.preferredLanguage == "es",
                        onClick = { onSelectLanguage("es") },
                    )
                    Text(appStr(R.string.setup_language_es))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(
                        selected = state.preferredLanguage == "en",
                        onClick = { onSelectLanguage("en") },
                    )
                    Text(appStr(R.string.setup_language_en))
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(appStr(R.string.setup_endpoint_card_title), style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = state.relayUrlInput,
                    onValueChange = onRelayUrlChanged,
                    label = { Text(appStr(R.string.setup_relay_url_label)) },
                    placeholder = { Text(appStr(R.string.setup_relay_url_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(appStr(R.string.setup_relay_url_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    value = state.tokenInput,
                    onValueChange = onTokenInputChanged,
                    label = {
                        Text(
                            appStr(if (state.hasSavedToken) R.string.setup_token_replace_label else R.string.setup_token_label),
                        )
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.configValidationError?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = onSaveConnectionConfig, modifier = Modifier.fillMaxWidth()) {
                    Text(appStr(R.string.setup_save_config))
                }
                OutlinedButton(
                    onClick = onTestReachability,
                    enabled = !state.isTestingReachability,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(appStr(R.string.setup_test_reachability))
                }
                state.reachabilityStatus?.let { status ->
                    Text(status, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(
                    onClick = onValidateToken,
                    enabled = !state.isValidatingToken,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(appStr(R.string.setup_validate_token))
                }
                state.tokenValidationStatus?.let { status ->
                    Text(status, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(appStr(R.string.setup_delivery_card_title), style = MaterialTheme.typography.titleMedium)
                Text(appStr(R.string.setup_periodic_sync_hint), style = MaterialTheme.typography.bodySmall)
                SwitchRow(
                    title = appStr(R.string.setup_treat_z_as_local_label),
                    checked = state.treatRelayZAsLocalTime,
                    onCheckedChange = onToggleTreatRelayZAsLocalTime,
                )
                Text(appStr(R.string.setup_treat_z_as_local_hint), style = MaterialTheme.typography.bodySmall)
                SwitchRow(
                    title = appStr(R.string.setup_bg_service_label),
                    checked = state.backgroundServiceEnabled,
                    onCheckedChange = onToggleBackgroundService,
                )
                SwitchRow(
                    title = appStr(R.string.setup_mail_notifications_label),
                    checked = state.mailNotificationsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !state.permissionStatus.notificationsGranted) {
                            onRequestNotificationPermission()
                        }
                        onToggleMailNotifications(enabled)
                    },
                )
                SwitchRow(
                    title = appStr(R.string.setup_hide_lock_preview_label),
                    checked = state.hidePreviewOnLockScreen,
                    onCheckedChange = onToggleHideLockScreenPreview,
                )
                SwitchRow(
                    title = appStr(R.string.setup_calendar_sync_label),
                    checked = state.calendarSyncEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !(state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted)) {
                            onRequestCalendarPermissions()
                        }
                        onToggleCalendarSync(enabled)
                    },
                )
                Text(
                    appStr(
                        R.string.setup_notifications_permission_status,
                        appStr(if (state.permissionStatus.notificationsGranted) R.string.permission_granted else R.string.permission_denied),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!state.permissionStatus.notificationsGranted) {
                    OutlinedButton(onClick = onRequestNotificationPermission) {
                        Text(appStr(R.string.setup_grant_notifications))
                    }
                }
                Text(
                    appStr(
                        R.string.setup_calendar_permissions_status,
                        appStr(if (state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted) R.string.permission_granted else R.string.permission_denied),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!(state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted)) {
                    OutlinedButton(onClick = onRequestCalendarPermissions) {
                        Text(appStr(R.string.setup_grant_calendar))
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(appStr(R.string.setup_calendar_picker_title), style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = onRefreshCalendars) {
                    Text(appStr(R.string.setup_refresh_calendars))
                }
                state.calendarPickerMessage?.let { msg ->
                    Text(msg, style = MaterialTheme.typography.bodySmall)
                }
                state.availableCalendars.forEach { cal ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = state.selectedCalendarId == cal.calendarId,
                            onClick = { onSelectCalendar(cal) },
                        )
                        Column(modifier = Modifier.padding(start = 8.dp)) {
                            Text(cal.displayName, style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "${cal.accountName} (${cal.accountType})",
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SwitchRow(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
