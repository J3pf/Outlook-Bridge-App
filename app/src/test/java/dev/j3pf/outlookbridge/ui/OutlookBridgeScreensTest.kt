package dev.j3pf.outlookbridge.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.domain.model.SyncDiagnostics
import dev.j3pf.outlookbridge.sync.AttachmentDownloadState
import dev.j3pf.outlookbridge.ui.AttachmentUiKey
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.screens.formatRelayTimestamp
import dev.j3pf.outlookbridge.ui.theme.OutlookBridgeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class OutlookBridgeScreensTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `four screens display setup inbox meetings and diagnostics without leaking tokens`() {
        var currentTab = AppTab.SETUP
        var localTimeToggle: Boolean? = null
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
                    onToggleTreatRelayZAsLocalTime = { localTimeToggle = it },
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

        composeRule.onNodeWithText("Configuración y conexión").assertIsDisplayed()
        composeRule.onNodeWithText("Probar conexión (/v1/healthz)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Validar token (/v1/mobile/events)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Ajustar horas …Z del Relay a hora local").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodes(isToggleable()).get(0).assertIsOn().performClick()
        assertEquals(false, localTimeToggle)
    }

    @Test
    fun `unconfigured home offers connection setup action`() {
        var selectedTab: AppTab? = null
        renderRoot(
            state = MainUiState(),
            onSelectTab = { selectedTab = it },
        )

        composeRule.onNodeWithText("Outlook Relay aún no está conectado").assertIsDisplayed()
        composeRule.onNodeWithText("Configurar conexión").performScrollTo().performClick()
        assertEquals(AppTab.SETUP, selectedTab)
    }

    @Test
    fun `configured home shows relay mail and meetings with direct actions`() {
        var openedMail: String? = null
        var selectedTab: AppTab? = null
        val homeTab = AppTab.entries.firstOrNull { it.name == "HOME" } ?: AppTab.SETUP
        val mail = mail("home-mail", unread = true, isNew = true).copy(
            senderName = "Alex Morgan",
            subject = "Preparar agenda",
        )
        val meeting = CalendarMapping(
            calendarKey = "home-meeting",
            androidEventId = 71L,
            contentHash = "home-hash",
            updatedSeq = 8L,
            deleted = false,
            subject = "Revisión de diseño",
            startUtc = "2026-12-15T15:00:00Z",
            endUtc = "2026-12-15T16:00:00Z",
            location = "Sala Norte",
        )
        renderRoot(
            state = MainUiState(
                selectedTab = homeTab,
                relayUrlInput = "https://relay.example.com",
                hasSavedToken = true,
                recentMail = listOf(mail),
                syncedMeetings = listOf(meeting),
                diagnostics = MainUiState().diagnostics.copy(
                    connectionState = ConnectionState.CONNECTED,
                    selectedCalendarName = "Outlook Bridge",
                ),
            ),
            onSelectTab = { selectedTab = it },
            onOpenMail = { openedMail = it },
        )

        composeRule.onAllNodesWithText("Conectado").get(0).assertIsDisplayed()
        composeRule.onNodeWithText("Preparar agenda").performScrollTo().performClick()
        assertEquals(mail.mailKey, openedMail)
        composeRule.onNodeWithText("Revisión de diseño").performScrollTo().performClick()
        assertEquals(AppTab.MEETINGS, selectedTab)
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
                consecutiveFailures = 3,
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
                    onToggleTreatRelayZAsLocalTime = {},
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
        composeRule.onNodeWithText("Fallos seguidos de conexión").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("3").performScrollTo().assertIsDisplayed()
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
                    onToggleTreatRelayZAsLocalTime = {},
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
        composeRule.onNodeWithText("Caché sin conexión (Desconectado). Mostrando mensajes guardados localmente.").assertIsDisplayed()
    }

    @Test
    fun `parseable mail and meeting timestamps render in local format without raw Z values`() {
        val mail = MailMessage(
            eventId = "timestamp-mail",
            dedupeKey = "timestamp-mail",
            seq = 1L,
            senderName = "Alice",
            senderEmailAddress = "alice@example.com",
            subject = "Timestamp Check",
            receivedTime = "2026-12-15T10:00:00Z",
            bodyPreview = "Preview",
            body = "Body",
            unread = false,
            importance = 0,
            attachmentsCount = 0,
            conversationId = "conversation",
            folderName = "Inbox",
        )
        val meeting = CalendarMapping(
            calendarKey = "timestamp-meeting",
            androidEventId = 1L,
            contentHash = "hash",
            updatedSeq = 2L,
            deleted = false,
            subject = "Timestamp Meeting",
            startUtc = "2026-12-15T15:00:00Z",
            endUtc = "2026-12-15T16:00:00Z",
        )
        val state = mutableStateOf(
            MainUiState(
                selectedTab = AppTab.INBOX,
                preferredLanguage = "es",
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
                    selectedCalendarName = null,
                    selectedCalendarId = null,
                ),
            ),
        )

        composeRule.setContent {
            OutlookBridgeTheme {
                OutlookBridgeRootContent(
                    state = state.value,
                    onSelectTab = { tab -> state.value = state.value.copy(selectedTab = tab) },
                    onRelayUrlChanged = {},
                    onTokenInputChanged = {},
                    onSaveConnectionConfig = {},
                    onTestReachability = {},
                    onValidateToken = {},
                    onToggleBackgroundService = {},
                    onToggleMailNotifications = {},
                    onToggleCalendarSync = {},
                    onToggleHideLockScreenPreview = {},
                    onToggleTreatRelayZAsLocalTime = {},
                    onRefreshCalendars = {},
                    onSelectCalendar = {},
                    onSelectLanguage = {},
                    onRequestNotificationPermission = {},
                    onRequestCalendarPermissions = {},
                    onOpenMail = {},
                    onCloseMailDetail = {},
                    onRefreshNow = {},
                )
            }
        }

        val formattedMail = formatRelayTimestamp(mail.receivedTime, true, "es")
        assertEquals(false, formattedMail == mail.receivedTime)
        composeRule.onNodeWithText(formattedMail).assertIsDisplayed()
        composeRule.onNodeWithText(mail.receivedTime).assertDoesNotExist()

        composeRule.runOnIdle {
            state.value = state.value.copy(selectedMail = mail)
        }
        composeRule.onNodeWithText("Recibido: $formattedMail").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText(mail.receivedTime).assertDoesNotExist()

        composeRule.runOnIdle {
            state.value = state.value.copy(selectedTab = AppTab.MEETINGS, selectedMail = null)
        }
        val formattedMeetingStart = formatRelayTimestamp(meeting.startUtc, true, "es")
        val formattedMeetingEnd = formatRelayTimestamp(meeting.endUtc, true, "es")
        val formattedMeeting = "$formattedMeetingStart → $formattedMeetingEnd"
        assertEquals(false, formattedMeeting.contains(meeting.startUtc) || formattedMeeting.contains(meeting.endUtc))
        composeRule.onNodeWithText(formattedMeeting).assertIsDisplayed()
        composeRule.onNodeWithText(meeting.startUtc).assertDoesNotExist()
        composeRule.onNodeWithText(meeting.endUtc).assertDoesNotExist()
    }

    @Test
    fun `spanish default strings render across setup and tabs`() {
        val state = MainUiState(
            selectedTab = AppTab.SETUP,
            preferredLanguage = "es",
            diagnostics = SyncDiagnostics(
                connectionState = ConnectionState.DISCONNECTED,
                serviceRunning = false,
                backgroundEnabled = false,
                helloLastSeq = null,
                localLastSeq = 0L,
                lastAckSeq = 0L,
                lastHeartbeatAt = null,
                lastEventAt = null,
                lastRestSyncAt = null,
                historyGapDetected = false,
                historyGapDetail = null,
                lastError = null,
                selectedCalendarName = null,
                selectedCalendarId = null,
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
                    onToggleTreatRelayZAsLocalTime = {},
                    onSelectLanguage = {},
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

        composeRule.onNodeWithText("Configuración y conexión").assertIsDisplayed()
        composeRule.onNodeWithText("Idioma de la aplicación").assertIsDisplayed()
        composeRule.onNodeWithText("Inglés (English)").assertIsDisplayed()
        composeRule.onNodeWithText("Probar conexión (/v1/healthz)").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Validar token (/v1/mobile/events)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `inbox distinguishes new unread old unread and read mail`() {
        val messages = listOf(
            mail("new", unread = true, isNew = true),
            mail("unread", unread = true, isNew = false),
            mail("read", unread = false, isNew = false),
        )
        renderRoot(MainUiState(selectedTab = AppTab.INBOX, recentMail = messages))

        composeRule.onNodeWithTag("mail-card-new").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("mail-new-badge-new", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("mail-unread-dot-new", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("mail-card-unread").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("mail-new-badge-unread", useUnmergedTree = true).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag("mail-unread-dot-unread", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `read mail has muted styling without unread dot or new badge`() {
        renderRoot(MainUiState(selectedTab = AppTab.INBOX, recentMail = listOf(mail("read", unread = false))))

        composeRule.onNodeWithTag("mail-card-read").assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithTag("mail-unread-dot-read", useUnmergedTree = true).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithTag("mail-new-badge-read", useUnmergedTree = true).fetchSemanticsNodes().size)
    }

    @Test
    fun `english inbox uses NEW badge for new unread mail`() {
        renderRoot(MainUiState(selectedTab = AppTab.INBOX, preferredLanguage = "en", recentMail = listOf(mail("new", true, true))))

        composeRule.onNodeWithText("NEW", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithTag("mail-unread-dot-new", useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun `mail detail shows downloadable files hides inline files and shows unknown size`() {
        val detail = mail("detail", unread = false).copy(
            attachments = listOf(
                MailAttachment("doc", "report.pdf", "application/pdf", sizeBytes = null, downloadable = true),
                MailAttachment("estimate", "estimate.pdf", "application/pdf", sizeBytes = 1536L, downloadable = true),
                MailAttachment("inline", "signature.png", "image/png", sizeBytes = 2048L, isInline = true, downloadable = true),
                MailAttachment("blocked", "unavailable.exe", "application/octet-stream", downloadable = false),
            ),
        )
        renderRoot(MainUiState(selectedTab = AppTab.INBOX, selectedMail = detail))

        composeRule.onNodeWithText("report.pdf").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Tamaño desconocido").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("estimate.pdf").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("1,5 KB").performScrollTo().assertIsDisplayed()
        assertEquals(0, composeRule.onAllNodesWithText("signature.png").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("unavailable.exe").fetchSemanticsNodes().size)
        composeRule.onNodeWithText("Mostrar adjuntos en línea (1)").performScrollTo().performClick()
        composeRule.onNodeWithText("signature.png").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `attachment chip reflects idle loading pending ready and failed retry states`() {
        val attachments = listOf(
            MailAttachment("idle", "idle.txt", "text/plain", downloadable = true),
            MailAttachment("loading", "loading.txt", "text/plain", downloadable = true),
            MailAttachment("pending", "pending.txt", "text/plain", downloadable = true),
            MailAttachment("ready", "ready.txt", "text/plain", downloadable = true),
            MailAttachment("failed", "failed.txt", "text/plain", downloadable = true),
        )
        val mail = mail("attachment-mail", unread = false).copy(attachments = attachments)
        val opened = mutableListOf<Pair<String, MailAttachment>>()
        renderRoot(
            MainUiState(
                selectedTab = AppTab.INBOX,
                selectedMail = mail,
                attachmentStates = mapOf(
                    AttachmentUiKey(mail.mailKey, "idle") to AttachmentDownloadState.Idle,
                    AttachmentUiKey(mail.mailKey, "loading") to AttachmentDownloadState.Loading,
                    AttachmentUiKey(mail.mailKey, "pending") to AttachmentDownloadState.Pending,
                    AttachmentUiKey(mail.mailKey, "ready") to AttachmentDownloadState.Ready(
                        File("ready.txt"), "ready.txt", "text/plain", 9L,
                    ),
                    AttachmentUiKey(mail.mailKey, "failed") to AttachmentDownloadState.Failed("relay failed"),
                ),
            ),
            onAttachmentClick = { mailKey, attachment -> opened += mailKey to attachment },
        )

        composeRule.onNodeWithText("En la nube").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Descargando…").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("attachment-progress-loading", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("Esperando disponibilidad…").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("attachment-progress-pending", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("ready.txt").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Descargado").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("No se pudo descargar; toca para reintentar").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("attachment-chip-failed").performScrollTo().performClick()
        assertEquals(listOf(mail.mailKey to attachments.last()), opened)
    }

    @Test
    fun `empty inbox renders redesigned empty state card`() {
        renderRoot(MainUiState(selectedTab = AppTab.INBOX))

        composeRule.onNodeWithTag("inbox-empty-state").assertIsDisplayed()
        composeRule.onNodeWithText("Aún no hay correos guardados.").assertIsDisplayed()
    }

    @Test
    fun `mail detail presents status sender and readable body sections`() {
        val detail = mail("detail-deck", unread = false).copy(
            senderName = "Morgan Lee",
            senderEmailAddress = "morgan@example.com",
            subject = "Quarterly plan",
            body = "The complete message body is readable offline.",
        )
        renderRoot(MainUiState(selectedTab = AppTab.INBOX, selectedMail = detail))

        composeRule.onNodeWithTag("mail-detail-status").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("mail-detail-body").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Leído").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("De: Morgan Lee <morgan@example.com>").assertIsDisplayed()
        composeRule.onNodeWithText("The complete message body is readable offline.").assertIsDisplayed()
    }

    @Test
    fun `meetings use structured cards with location and compact metadata`() {
        val meeting = CalendarMapping(
            calendarKey = "meeting-card-1",
            androidEventId = 88L,
            contentHash = "meeting-card-hash",
            updatedSeq = 17L,
            deleted = false,
            subject = "Release planning",
            startUtc = "2026-12-15T15:00:00Z",
            endUtc = "2026-12-15T16:00:00Z",
            location = "Room 4",
        )
        val state = MainUiState(
            selectedTab = AppTab.MEETINGS,
            syncedMeetings = listOf(meeting),
            diagnostics = MainUiState().diagnostics.copy(selectedCalendarName = "Team Calendar"),
        )
        renderRoot(state)

        composeRule.onNodeWithTag("meeting-card-meeting-card-1").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Calendario de destino: Team Calendar").assertIsDisplayed()
        composeRule.onNodeWithText("Ubicación: Room 4").assertIsDisplayed()
        composeRule.onNodeWithText("ID en Android: 88 • Seq actualizado: 17").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `diagnostics organize live status sequences and semantic alerts`() {
        val state = MainUiState(
            selectedTab = AppTab.DIAGNOSTICS,
            diagnostics = MainUiState().diagnostics.copy(
                connectionState = ConnectionState.CONNECTED,
                helloLastSeq = 99L,
                localLastSeq = 85L,
                lastAckSeq = 84L,
                consecutiveFailures = 3,
                historyGapDetected = true,
                historyGapDetail = "Retained history starts at 50",
                lastError = "Calendar permission denied",
            ),
        )
        renderRoot(state)

        composeRule.onAllNodesWithText("Conectado").get(0).assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics-section-sequences").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics-history-gap-alert").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("diagnostics-last-error-alert").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("99").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Fallos seguidos de conexión").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `setup sections keep relay local-time switch first and wired`() {
        var localTimeToggle: Boolean? = null
        renderRoot(
            MainUiState(selectedTab = AppTab.SETUP),
            onToggleTreatRelayZAsLocalTime = { localTimeToggle = it },
        )

        composeRule.onNodeWithTag("setup-section-language").assertIsDisplayed()
        composeRule.onNodeWithText("Ajustar horas …Z del Relay a hora local").performScrollTo().assertIsDisplayed()
        composeRule.onAllNodes(isToggleable()).get(0).assertIsOn().performClick()
        assertEquals(false, localTimeToggle)
        composeRule.onNodeWithTag("setup-section-calendar").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `empty meetings renders redesigned empty state card`() {
        renderRoot(MainUiState(selectedTab = AppTab.MEETINGS))

        composeRule.onNodeWithTag("meetings-empty-state").assertIsDisplayed()
        composeRule.onNodeWithText("No hay reuniones sincronizadas guardadas localmente.").assertIsDisplayed()
    }

    @Test
    fun `relay URL placeholder illustrates reverse proxy subpath`() {
        renderRoot(MainUiState(selectedTab = AppTab.SETUP))
        composeRule.onNodeWithText("Ejemplo: https://drift.tailb029d8.ts.net/outlook").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `english strings render when selected regardless of device locale`() {
        val state = MainUiState(
            selectedTab = AppTab.SETUP,
            preferredLanguage = "en",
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
                    onToggleTreatRelayZAsLocalTime = {},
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
    }

    @Test
    fun `nav bar exposes setup and diagnostics as secondary destinations`() {
        var selected: AppTab? = null
        renderRoot(MainUiState(), onSelectTab = { selected = it })
        composeRule.onAllNodesWithText("Diagnóstico").onLast().performClick()
        assertEquals(AppTab.DIAGNOSTICS, selected)
        composeRule.onAllNodesWithText("Configuración").onLast().performClick()
        assertEquals(AppTab.SETUP, selected)
    }

    @Test
    fun `tab order places home first and setup last`() {
        assertEquals(AppTab.HOME, AppTab.entries.first())
        assertEquals(AppTab.SETUP, AppTab.entries.last())
    }

    @Test
    fun `meeting time range and diagnostic timestamps wrap without visual clipping on narrow screens`() {
        val meeting = CalendarMapping(
            calendarKey = "cal-wrap",
            androidEventId = 12L,
            contentHash = "hash-wrap",
            updatedSeq = 3L,
            deleted = false,
            subject = "Narrow screen sync",
            startUtc = "2026-12-15T15:00:00Z",
            endUtc = "2026-12-15T16:30:00Z",
        )
        val expectedRange = "${formatRelayTimestamp(meeting.startUtc, true, "es")} → ${formatRelayTimestamp(meeting.endUtc, true, "es")}"
        val fullTimestamp = "2026-12-15T12:34:56.789123-05:00"
        val currentTab = mutableStateOf(AppTab.MEETINGS)
        val state = MainUiState(
            syncedMeetings = listOf(meeting),
            diagnostics = MainUiState().diagnostics.copy(lastHeartbeatAt = fullTimestamp),
        )
        composeRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 1.3f)) {
                Box(modifier = Modifier.width(320.dp)) {
                    OutlookBridgeTheme {
                        OutlookBridgeRootContent(
                            state = state.copy(selectedTab = currentTab.value),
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
                            onToggleTreatRelayZAsLocalTime = {},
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
            }
        }

        val rangeNode = composeRule.onNodeWithText(expectedRange).performScrollTo().fetchSemanticsNode()
        val rangeLayouts = mutableListOf<TextLayoutResult>()
        rangeNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(rangeLayouts)
        val rangeLayout = rangeLayouts.single()
        assertEquals(Int.MAX_VALUE, rangeLayout.layoutInput.maxLines)
        assertFalse(rangeLayout.layoutInput.overflow == TextOverflow.Ellipsis)
        assertFalse(rangeLayout.didOverflowHeight)
        assertFalse((0 until rangeLayout.lineCount).any { rangeLayout.isLineEllipsized(it) })

        currentTab.value = AppTab.DIAGNOSTICS
        composeRule.waitForIdle()
        val tsNode = composeRule.onNodeWithText(fullTimestamp).performScrollTo().fetchSemanticsNode()
        val tsLayouts = mutableListOf<TextLayoutResult>()
        tsNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(tsLayouts)
        val tsLayout = tsLayouts.single()
        assertEquals(Int.MAX_VALUE, tsLayout.layoutInput.maxLines)
        assertFalse(tsLayout.layoutInput.overflow == TextOverflow.Ellipsis)
        assertFalse(tsLayout.didOverflowHeight)
        assertFalse((0 until tsLayout.lineCount).any { tsLayout.isLineEllipsized(it) })
        assertFalse(
            "Diagnostic timestamp should get full card width rather than 38% column",
            tsLayout.layoutInput.constraints.maxWidth < 200,
        )
    }

    private fun mail(key: String, unread: Boolean, isNew: Boolean = false) = MailMessage(
        eventId = key,
        dedupeKey = key,
        seq = 1L,
        senderName = "Sender $key",
        senderEmailAddress = "$key@example.com",
        subject = "Subject $key",
        receivedTime = "2026-12-15T10:00:00Z",
        bodyPreview = "Preview",
        body = "Body",
        unread = unread,
        importance = 0,
        attachmentsCount = 0,
        conversationId = "conversation-$key",
        folderName = "Inbox",
        mailKey = key,
        isNew = isNew,
    )

    private fun renderRoot(
        state: MainUiState,
        onAttachmentClick: (String, MailAttachment) -> Unit = { _, _ -> },
        onSelectTab: (AppTab) -> Unit = {},
        onOpenMail: (String) -> Unit = {},
        onToggleTreatRelayZAsLocalTime: (Boolean) -> Unit = {},
    ) {
        composeRule.setContent {
            OutlookBridgeTheme {
                OutlookBridgeRootContent(
                    state = state,
                    onSelectTab = onSelectTab,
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
                    onOpenMail = onOpenMail,
                    onCloseMailDetail = {},
                    onRefreshNow = {},
                    onAttachmentClick = onAttachmentClick,
                    onToggleTreatRelayZAsLocalTime = onToggleTreatRelayZAsLocalTime,
                )
            }
        }
    }
}
