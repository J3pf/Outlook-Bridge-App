package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr
import dev.j3pf.outlookbridge.ui.components.BridgeAppHeader
import dev.j3pf.outlookbridge.ui.components.BridgePillButton
import dev.j3pf.outlookbridge.ui.components.BridgeSectionContainer
import dev.j3pf.outlookbridge.ui.theme.BridgeTokens
import dev.j3pf.outlookbridge.ui.theme.hairline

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
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BridgeAppHeader(
            greeting = appStr(R.string.setup_title),
            subtitle = appStr(R.string.setup_subtitle),
            isRefreshing = state.isRefreshing,
            onRefreshNow = {},
            connectionState = state.diagnostics.connectionState,
            showRefreshAction = false,
            compact = true,
        )

        BridgeSectionContainer(
            title = appStr(R.string.setup_language_section),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("setup-section-language"),
        ) {
            Text(appStr(R.string.setup_language_title), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

        BridgeSectionContainer(
            title = appStr(R.string.setup_endpoint_card_title),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("setup-section-endpoint"),
        ) {
            OutlinedTextField(
                value = state.relayUrlInput,
                onValueChange = onRelayUrlChanged,
                label = { Text(appStr(R.string.setup_relay_url_label)) },
                placeholder = { Text(appStr(R.string.setup_relay_url_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Text(appStr(R.string.setup_relay_url_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            state.configValidationError?.let { error ->
                SetupMessage(text = error, error = true)
            }
            BridgePillButton(
                text = appStr(R.string.setup_save_config),
                onClick = onSaveConnectionConfig,
                modifier = Modifier.fillMaxWidth(),
                prominent = true,
            )
            BridgePillButton(
                text = appStr(R.string.setup_test_reachability),
                onClick = onTestReachability,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isTestingReachability,
            )
            state.reachabilityStatus?.let { status -> SetupMessage(text = status) }
            BridgePillButton(
                text = appStr(R.string.setup_validate_token),
                onClick = onValidateToken,
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.isValidatingToken,
            )
            state.tokenValidationStatus?.let { status -> SetupMessage(text = status) }
        }

        BridgeSectionContainer(
            title = appStr(R.string.setup_delivery_card_title),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("setup-section-delivery"),
        ) {
            Text(
                appStr(R.string.setup_periodic_sync_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SwitchRow(
                title = appStr(R.string.setup_treat_z_as_local_label),
                checked = state.treatRelayZAsLocalTime,
                onCheckedChange = onToggleTreatRelayZAsLocalTime,
            )
            Text(
                appStr(R.string.setup_treat_z_as_local_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SetupDivider()
            SwitchRow(
                title = appStr(R.string.setup_bg_service_label),
                checked = state.backgroundServiceEnabled,
                onCheckedChange = onToggleBackgroundService,
            )
            SetupDivider()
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
            SetupDivider()
            SwitchRow(
                title = appStr(R.string.setup_hide_lock_preview_label),
                checked = state.hidePreviewOnLockScreen,
                onCheckedChange = onToggleHideLockScreenPreview,
            )
            SetupDivider()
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
            SetupDivider()
            SetupStatusRow(
                text = appStr(
                    R.string.setup_notifications_permission_status,
                    appStr(if (state.permissionStatus.notificationsGranted) R.string.permission_granted else R.string.permission_denied),
                ),
                granted = state.permissionStatus.notificationsGranted,
            )
            if (!state.permissionStatus.notificationsGranted) {
                BridgePillButton(
                    text = appStr(R.string.setup_grant_notifications),
                    onClick = onRequestNotificationPermission,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            SetupStatusRow(
                text = appStr(
                    R.string.setup_calendar_permissions_status,
                    appStr(if (state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted) R.string.permission_granted else R.string.permission_denied),
                ),
                granted = state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted,
            )
            if (!(state.permissionStatus.readCalendarGranted && state.permissionStatus.writeCalendarGranted)) {
                BridgePillButton(
                    text = appStr(R.string.setup_grant_calendar),
                    onClick = onRequestCalendarPermissions,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        BridgeSectionContainer(
            title = appStr(R.string.setup_calendar_section),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("setup-section-calendar"),
        ) {
            Text(
                appStr(R.string.setup_calendar_picker_title),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            BridgePillButton(
                text = appStr(R.string.setup_refresh_calendars),
                onClick = onRefreshCalendars,
                modifier = Modifier.fillMaxWidth(),
            )
            state.calendarPickerMessage?.let { message -> SetupMessage(text = message) }
            state.availableCalendars.forEach { calendar ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = state.selectedCalendarId == calendar.calendarId,
                        onClick = { onSelectCalendar(calendar) },
                    )
                    Column(modifier = Modifier.padding(start = 8.dp)) {
                        Text(calendar.displayName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "${calendar.accountName} (${calendar.accountType})",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupDivider() {
    HorizontalDivider(
        thickness = BridgeTokens.hairlineWidth,
        color = MaterialTheme.colorScheme.hairline,
    )
}

@Composable
private fun SetupStatusRow(text: String, granted: Boolean) {
    Text(
        text,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        color = if (granted) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SetupMessage(text: String, error: Boolean = false) {
    Text(
        text,
        modifier = Modifier.fillMaxWidth(),
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
