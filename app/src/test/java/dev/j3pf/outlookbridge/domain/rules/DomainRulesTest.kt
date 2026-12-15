package dev.j3pf.outlookbridge.domain.rules

import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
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
