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
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.ui.MainUiState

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
    onRefreshCalendars: () -> Unit,
    onSelectCalendar: (CalendarTarget) -> Unit,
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
        Text("Setup / Connection", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Relay Endpoint & Token", style = MaterialTheme.typography.titleMedium)
                OutlinedTextField(
                    value = state.relayUrlInput,
                    onValueChange = onRelayUrlChanged,
                    label = { Text("Relay Base URL (https://...)") },
                    placeholder = { Text("https://relay.example/") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = state.tokenInput,
                    onValueChange = onTokenInputChanged,
                    label = {
                        Text(if (state.hasSavedToken) "Replace Mobile Token (saved)" else "Mobile Bearer Token")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                state.configValidationError?.let { err ->
                    Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Button(onClick = onSaveConnectionConfig, modifier = Modifier.fillMaxWidth()) {
                    Text("Save Configuration")
                }
                OutlinedButton(
                    onClick = onTestReachability,
                    enabled = !state.isTestingReachability,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Test Reachability (/v1/healthz)")
                }
                state.reachabilityStatus?.let { status ->
                    Text(status, style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(
                    onClick = onValidateToken,
                    enabled = !state.isValidatingToken,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Validate Token (/v1/mobile/events)")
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
                Text("Background Delivery & Permissions", style = MaterialTheme.typography.titleMedium)
                SwitchRow(
                    title = "Background Sync Service",
                    checked = state.backgroundServiceEnabled,
                    onCheckedChange = onToggleBackgroundService,
                )
                SwitchRow(
                    title = "Mail Notifications",
                    checked = state.mailNotificationsEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !state.permissionStatus.notificationsGranted) {
                            onRequestNotificationPermission()
                        }
                        onToggleMailNotifications(enabled)
                    },
                )
                SwitchRow(
                    title = "Hide Mail Preview on Lock Screen",
                    checked = state.hidePreviewOnLockScreen,
                    onCheckedChange = onToggleHideLockScreenPreview,
                )
                SwitchRow(
                    title = "Sync Meetings to Device Calendar",
                    checked = state.calendarSyncEnabled,
                    onCheckedChange = { enabled ->
                        if (enabled && !(state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted)) {
                            onRequestCalendarPermissions()
                        }
                        onToggleCalendarSync(enabled)
                    },
                )
                Text(
                    "Notifications permission: ${if (state.permissionStatus.notificationsGranted) "Granted" else "Denied"}",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!state.permissionStatus.notificationsGranted) {
                    OutlinedButton(onClick = onRequestNotificationPermission) {
                        Text("Grant Notification Permission")
                    }
                }
                Text(
                    "Calendar permissions: ${if (state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted) "Granted" else "Denied"}",
                    style = MaterialTheme.typography.bodySmall,
                )
                if (!(state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted)) {
                    OutlinedButton(onClick = onRequestCalendarPermissions) {
                        Text("Grant Calendar Permissions")
                    }
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("Target Calendar Picker", style = MaterialTheme.typography.titleMedium)
                OutlinedButton(onClick = onRefreshCalendars) {
                    Text("Refresh Writable Calendars")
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
