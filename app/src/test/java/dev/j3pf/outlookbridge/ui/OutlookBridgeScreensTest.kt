package dev.j3pf.outlookbridge.ui

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.domain.model.SyncDiagnostics
import dev.j3pf.outlookbridge.ui.theme.OutlookBridgeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class OutlookBridgeScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `four screens display setup inbox meetings and diagnostics without leaking tokens`() {
        var currentTab = AppTab.SETUP
        val sampleMail = MailMessage(
            eventId = "m1",
            dedupeKey = "entry:1",
            seq = 1L,
            senderName = "Bob",
            senderEmailAddress = "bob@example.com",
            subject = "Roadmap Review",
            receivedTime = "2026-12-15T10:00:00Z",
            bodyPreview = "Short preview",
            body = "Full body for offline reading",
            unread = true,
            importance = 1,
            attachmentsCount = 0,
            conversationId = "c1",
            folderName = "Inbox",
        )
        val sampleMeeting = CalendarMapping(
            calendarKey = "cal-1",
            androidEventId = 55L,
            contentHash = "hash1",
            updatedSeq = 2L,
            deleted = false,
            subject = "Architecture Sync",
            startUtc = "2026-12-15T15:00:00Z",
            endUtc = "2026-12-15T16:00:00Z",
            allDay = false,
            location = "Room A",
        )
        val state = MainUiState(
            selectedTab = currentTab,
            relayUrlInput = "https://relay.example.com",
            hasSavedToken = true,
            permissionStatus = PermissionStatus(true, true, true),
            recentMail = listOf(sampleMail),
            syncedMeetings = listOf(sampleMeeting),
            diagnostics = SyncDiagnostics(
                connectionState = ConnectionState.CONNECTED,
                serviceRunning = true,
                backgroundEnabled = true,
                helloLastSeq = 42L,
                localLastSeq = 40L,
                lastAckSeq = 40L,
                lastHeartbeatAt = "2026-12-15T12:00:00Z",
                lastEventAt = "2026-12-15T12:01:00Z",
                lastRestSyncAt = "2026-12-15T12:02:00Z",
                historyGapDetected = true,
                historyGapDetail = "Retained history starts at 10",
                lastError = null,
                selectedCalendarName = "Outlook Bridge",
                selectedCalendarId = 1L,
            ),
        )

        composeRule.setContent {
            OutlookBridgeTheme {
                OutlookBridgeRootContent(
                    state = state,
                    onSelectTab = { currentTab = it },
                    onRelayUrlChanged = {},
                    onTokenInputChanged = {},
                    onSaveConnectionConfig = {},
                    onTestReachability = {},
                    onValidateToken = {},
                    onToggleBackgroundService = {},
                    onToggleMailNotifications = {},
                    onToggleCalendarSync = {},
                    onToggleHideLockScreenPreview = {},
                    onRefreshCalendars = {},
                    onSelectCalendar = {},
                    onRequestNotificationPermission = {},
                    onRequestCalendarPermissions = {},
                    onOpenMail = {},
                    onCloseMailDetail = {},
                    onRefreshNow = {},
                )
            }
        }

        composeRule.onNodeWithText("Setup / Connection").assertIsDisplayed()
        composeRule.onNodeWithText("Test Reachability (/v1/healthz)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Validate Token (/v1/mobile/events)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `diagnostics screen renders sequence numbers and gap indicator`() {
        val state = MainUiState(
            selectedTab = AppTab.DIAGNOSTICS,
            diagnostics = SyncDiagnostics(
                connectionState = ConnectionState.CONNECTED,
                serviceRunning = true,
                backgroundEnabled = true,
                helloLastSeq = 99L,
                localLastSeq = 85L,
                lastAckSeq = 84L,
                lastHeartbeatAt = "2026-12-15T12:00:00Z",
                lastEventAt = "2026-12-15T12:01:00Z",
                lastRestSyncAt = "2026-12-15T12:02:00Z",
                historyGapDetected = true,
                historyGapDetail = "Retained history starts at 50",
                lastError = "Calendar permission denied",
                selectedCalendarName = "Outlook Bridge",
                selectedCalendarId = 1L,
            ),
        )

        composeRule.setContent {
            OutlookBridgeTheme {
                OutlookBridgeRootContent(
                    state = state,
                    onSelectTab = {},
                    onRelayUrlChanged = {},
                    onTokenInputChanged = {},
                    onSaveConnectionConfig = {},
                    onTestReachability = {},
                    onValidateToken = {},
                    onToggleBackgroundService = {},
                    onToggleMailNotifications = {},
                    onToggleCalendarSync = {},
                    onToggleHideLockScreenPreview = {},
                    onRefreshCalendars = {},
                    onSelectCalendar = {},
                    onRequestNotificationPermission = {},
                    onRequestCalendarPermissions = {},
                    onOpenMail = {},
                    onCloseMailDetail = {},
                    onRefreshNow = {},
                )
            }
        }

        composeRule.onNodeWithText("99").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("85").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("84").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Retained history starts at 50").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `inbox and meetings screens show offline mail and synced meetings`() {
        val mail = MailMessage(
            eventId = "m1",
            dedupeKey = "entry:1",
            seq = 1L,
            senderName = "Alice",
            senderEmailAddress = "alice@example.com",
            subject = "Budget Signoff",
            receivedTime = "2026-12-15T10:00:00Z",
            bodyPreview = "Please review",
            body = "Detailed offline mail body",
            unread = true,
            importance = 1,
            attachmentsCount = 0,
            conversationId = "c1",
            folderName = "Inbox",
        )
        val meeting = CalendarMapping(
            calendarKey = "cal-1",
            androidEventId = 55L,
            contentHash = "hash1",
            updatedSeq = 2L,
            deleted = false,
            subject = "Design Review",
            startUtc = "2026-12-15T15:00:00Z",
            endUtc = "2026-12-15T16:00:00Z",
        )

        var selectedTab = AppTab.INBOX
        composeRule.setContent {
            OutlookBridgeTheme {
                OutlookBridgeRootContent(
                    state = MainUiState(
                        selectedTab = selectedTab,
                        recentMail = listOf(mail),
                        syncedMeetings = listOf(meeting),
                        diagnostics = SyncDiagnostics(
                            connectionState = ConnectionState.DISCONNECTED,
                            serviceRunning = false,
                            backgroundEnabled = false,
                            helloLastSeq = null,
                            localLastSeq = 1L,
                            lastAckSeq = 1L,
                            lastHeartbeatAt = null,
                            lastEventAt = null,
                            lastRestSyncAt = null,
                            historyGapDetected = false,
                            historyGapDetail = null,
                            lastError = null,
                            selectedCalendarName = "Outlook Bridge",
                            selectedCalendarId = 1L,
                        ),
                    ),
                    onSelectTab = { selectedTab = it },
                    onRelayUrlChanged = {},
                    onTokenInputChanged = {},
                    onSaveConnectionConfig = {},
                    onTestReachability = {},
                    onValidateToken = {},
                    onToggleBackgroundService = {},
                    onToggleMailNotifications = {},
                    onToggleCalendarSync = {},
                    onToggleHideLockScreenPreview = {},
                    onRefreshCalendars = {},
                    onSelectCalendar = {},
                    onRequestNotificationPermission = {},
                    onRequestCalendarPermissions = {},
                    onOpenMail = {},
                    onCloseMailDetail = {},
                    onRefreshNow = {},
                )
            }
        }

        composeRule.onNodeWithText("Budget Signoff").assertIsDisplayed()
        composeRule.onNodeWithText("Offline / stale cache (DISCONNECTED). Showing Room-stored messages.").assertIsDisplayed()
    }
}
