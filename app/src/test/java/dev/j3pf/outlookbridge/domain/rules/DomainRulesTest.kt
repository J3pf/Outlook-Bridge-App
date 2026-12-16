package dev.j3pf.outlookbridge.domain.rules

import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailItem
import dev.j3pf.outlookbridge.domain.model.MailSnapshotCursor
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.rules.MailSnapshotPaginationRules
import dev.j3pf.outlookbridge.domain.rules.NotificationIdGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DomainRulesTest {

    @Test
    fun `url validator strips trailing slashes and builds https and wss endpoints`() {
        val result = RelayUrlValidator.normalizeAndValidate("  https://relay.example.com/prefix///  ")
        assertTrue(result is UrlValidationResult.Valid)
        val valid = result as UrlValidationResult.Valid
        assertEquals("https://relay.example.com/prefix", valid.httpBaseUrl)
        assertEquals("https://relay.example.com/prefix/v1/healthz", valid.httpUrl("/v1/healthz"))
        assertEquals("wss://relay.example.com/prefix/v1/mobile/ws", valid.webSocketUrl("/v1/mobile/ws"))
    }

    @Test
    fun `url validator rejects public unencrypted http and allows loopback http`() {
        val publicHttp = RelayUrlValidator.normalizeAndValidate("http://relay.example.com:10010/")
        assertTrue(publicHttp is UrlValidationResult.Invalid)

        val loopbackHttp = RelayUrlValidator.normalizeAndValidate("http://127.0.0.1:10010/")
        assertTrue(loopbackHttp is UrlValidationResult.Valid)
        assertEquals("ws://127.0.0.1:10010/v1/mobile/ws", (loopbackHttp as UrlValidationResult.Valid).webSocketUrl("/v1/mobile/ws"))

        val localhostHttp = RelayUrlValidator.normalizeAndValidate("http://localhost:10010")
        assertTrue(localhostHttp is UrlValidationResult.Valid)

        val badPort = RelayUrlValidator.normalizeAndValidate("https://relay.example.com:70000")
        assertTrue(badPort is UrlValidationResult.Invalid)
    }

    @Test
    fun `cursor pagination uses last returned event seq and ignores higher page lastSeq`() {
        val events = listOf(
            sampleEvent(seq = 11),
            sampleEvent(seq = 12),
        )
        val page = EventsPage(events = events, hasMore = true, lastSeq = 99)

        assertEquals(12L, CursorPaginationRules.nextSinceSeq(currentSinceSeq = 10L, page = page))
        assertEquals(10L, CursorPaginationRules.nextSinceSeq(currentSinceSeq = 10L, page = EventsPage(emptyList(), false, 99)))
        val outOfOrder = EventsPage(events = listOf(sampleEvent(15), sampleEvent(12)), hasMore = true, lastSeq = 99)
        assertEquals(12L, CursorPaginationRules.nextSinceSeq(currentSinceSeq = 10L, page = outOfOrder))
    }

    @Test
    fun `history gap detection triggers only when cursor lags retained history`() {
        assertFalse(CursorPaginationRules.evaluateHistoryGap(localLastSeq = 0L, firstReturnedSeq = 50L, serverLastSeq = 55L).gapDetected)
        assertFalse(CursorPaginationRules.evaluateHistoryGap(localLastSeq = 10L, firstReturnedSeq = 11L, serverLastSeq = 12L).gapDetected)
        assertFalse(CursorPaginationRules.evaluateHistoryGap(localLastSeq = 10L, firstReturnedSeq = null, serverLastSeq = 10L).gapDetected)

        assertTrue(CursorPaginationRules.evaluateHistoryGap(localLastSeq = 10L, firstReturnedSeq = 25L, serverLastSeq = 30L).gapDetected)
        assertTrue(CursorPaginationRules.evaluateHistoryGap(localLastSeq = 10L, firstReturnedSeq = null, serverLastSeq = 25L).gapDetected)
    }

    @Test
    fun `backoff policy grows exponentially and caps at 60 seconds`() {
        val d0Low = BackoffPolicy.nextDelayMillis(attempt = 0, jitterRatio = 0.2, randomUnit = 0.0)
        val d0High = BackoffPolicy.nextDelayMillis(attempt = 0, jitterRatio = 0.2, randomUnit = 1.0)
        val d3 = BackoffPolicy.nextDelayMillis(attempt = 3, jitterRatio = 0.0)
        val d20 = BackoffPolicy.nextDelayMillis(attempt = 20, jitterRatio = 0.2, randomUnit = 1.0)

        assertEquals(800L, d0Low)
        assertEquals(1_200L, d0High)
        assertEquals(8_000L, d3)
        assertTrue(d20 <= 60_000L)
        assertTrue(d20 >= 48_000L)
    }

    @Test
    fun `deterministic notification id is stable positive and never collides with foreground service id`() {
        val id1 = DeterministicNotificationId.fromEventId("evt-123")
        val id2 = DeterministicNotificationId.fromEventId("evt-123")
        val id3 = DeterministicNotificationId.fromEventId("evt-456")

        assertEquals(id1, id2)
        assertTrue(id1 > 0)
        assertNotEquals(1001, id1)
        assertNotEquals(id1, id3)
    }

    @Test
    fun `unknown event type preserves raw wire name safely`() {
        val known = RelayEventType.fromWire("mail.received")
        val unknown = RelayEventType.fromWire("future.event.v2")

        assertEquals(RelayEventType.MailReceived, known)
        assertEquals("future.event.v2", unknown.wireName)
    }

    @Test
    fun `mail endpoint urls preserve configured subpaths and encode path segments`() {
        val bases = listOf(
            "https://drift.tailb029d8.ts.net/outlook/" to "https://drift.tailb029d8.ts.net/outlook",
            "https://host.example/outlook" to "https://host.example/outlook",
        )
        bases.forEach { (input, expectedBase) ->
            val valid = RelayUrlValidator.normalizeAndValidate(input) as UrlValidationResult.Valid
            assertEquals("$expectedBase/v1/healthz", valid.healthUrl())
            assertEquals("$expectedBase/v1/mobile/events?sinceSeq=4&limit=9", valid.eventsUrl(4, 9))
            assertEquals("$expectedBase/v1/mobile/calendar?includeDeleted=true", valid.calendarUrl(true))
            assertEquals("$expectedBase/v1/mobile/ack", valid.ackUrl())
            assertEquals("${expectedBase.replaceFirst("https://", "wss://")}/v1/mobile/ws", valid.mobileWebSocketUrl())
            assertEquals(
                "$expectedBase/v1/mobile/mails?includeDeleted=true&limit=2&before=2026-12-15T12%3A00%3A00.000Z&beforeSeq=8",
                valid.mailsUrl(true, 2, "2026-12-15T12:00:00.000Z", 8),
            )
            assertEquals(
                "$expectedBase/v1/mobile/mails/entry%3Afolder%2Fid%20value/read",
                valid.mailReadUrl("entry:folder/id value"),
            )
            assertEquals(
                "$expectedBase/v1/mobile/mails/entry%3Aid/attachments/attach%3Aid%2F1/request",
                valid.attachmentRequestUrl("entry:id", "attach:id/1"),
            )
            assertEquals(
                "$expectedBase/v1/mobile/mails/entry%3Aid/attachments/attach%3Aid%2F1/status",
                valid.attachmentStatusUrl("entry:id", "attach:id/1"),
            )
            assertEquals("$expectedBase/v1/mobile/blobs/blob%2Fid", valid.blobUrl("blob/id"))
        }
    }

    @Test
    fun `mail notification ids and snapshot pagination are deterministic`() {
        assertEquals(NotificationIdGenerator.forMailKey("mail:key"), NotificationIdGenerator.forMailKey("mail:key"))
        assertEquals(NotificationIdGenerator.forMailKey("mail:key"), NotificationIdGenerator.forMailEvent("mail:key"))
        assertNotEquals(NotificationIdGenerator.forMailKey("mail:key"), NotificationIdGenerator.forMailKey("other"))

        val mail = MailItem(
            mailKey = "mail:key",
            entryId = "entry",
            conversationId = null,
            folderName = "Inbox",
            subject = "Subject",
            senderName = null,
            senderEmailAddress = "sender@example.com",
            receivedTime = "2026-12-15T12:00:00.000Z",
            unread = true,
            isNew = false,
            importance = 1,
            attachmentsCount = 1,
            attachments = listOf(MailAttachment("a", "file.pdf", "application/pdf", 12L, cached = false)),
            body = null,
            bodyPreview = "Preview",
            deleted = false,
            contentHash = "hash",
            updatedSeq = 17,
            updatedAt = "2026-12-15T12:01:00.000Z",
        )
        assertEquals(null, MailSnapshotPaginationRules.nextCursor(emptyList(), limit = 1))
        assertEquals(null, MailSnapshotPaginationRules.nextCursor(listOf(mail), limit = 2))
        assertEquals(
            MailSnapshotCursor(before = mail.receivedTime, beforeSeq = mail.updatedSeq),
            MailSnapshotPaginationRules.nextCursor(listOf(mail), limit = 1),
        )
    }

    private fun sampleEvent(seq: Long) = RelayEvent(
        seq = seq,
        eventId = "evt-$seq",
        dedupeKey = "dedupe-$seq",
        type = RelayEventType.DaemonHeartbeat,
        occurredAt = "2026-12-15T12:00:00.000Z",
        receivedAt = "2026-12-15T12:00:01.000Z",
        payload = RelayEventPayload.DaemonHeartbeat(),
    )
}
