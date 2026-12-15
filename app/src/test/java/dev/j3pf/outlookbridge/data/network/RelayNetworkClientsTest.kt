package dev.j3pf.outlookbridge.data.network

import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.model.WsServerFrame
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.WsClientEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class RelayNetworkClientsTest {
    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `health is unauthenticated and mobile endpoints carry bearer token`() = runBlocking {
        server.enqueue(MockResponse().setBody("""{"ok":true,"service":"relay","version":"1","uptimeSec":5,"lastSeq":9,"wsClients":2}"""))
        server.enqueue(MockResponse().setBody("""{"events":[],"hasMore":false,"lastSeq":0}"""))
        server.enqueue(MockResponse().setBody("""{"items":[],"lastSeq":0}"""))
        server.enqueue(MockResponse().setBody("""{"ok":true,"lastAckSeq":4}"""))
        val api = OkHttpRelayApiClient()
        val baseUrl = server.url("/").toString().trimEnd('/')

        assertTrue(api.checkHealth(baseUrl) is RelayCallResult.Success<*>)
        assertTrue(api.fetchEvents(baseUrl, "secret-token", sinceSeq = 3, limit = 17) is RelayCallResult.Success<*>)
        assertTrue(api.fetchCalendarSnapshot(baseUrl, "secret-token", includeDeleted = true) is RelayCallResult.Success<*>)
        assertTrue(api.postAck(baseUrl, "secret-token", "device-1", 4) is RelayCallResult.Success<*>)

        val health = server.takeRequest()
        assertEquals("/v1/healthz", health.path)
        assertEquals(null, health.getHeader("Authorization"))
        val events = server.takeRequest()
        assertEquals("/v1/mobile/events?sinceSeq=3&limit=17", events.path)
        assertEquals("Bearer secret-token", events.getHeader("Authorization"))
        val calendar = server.takeRequest()
        assertEquals("/v1/mobile/calendar?includeDeleted=true", calendar.path)
        assertEquals("Bearer secret-token", calendar.getHeader("Authorization"))
        val ack = server.takeRequest()
        assertEquals("POST", ack.method)
        assertEquals("/v1/mobile/ack", ack.path)
        assertEquals("Bearer secret-token", ack.getHeader("Authorization"))
        assertEquals("""{"deviceId":"device-1","platform":"android","lastAckSeq":4}""", ack.body.readUtf8())
    }

    @Test
    fun `events parse mail calendar delete heartbeat and unknown types safely`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """
                {
                  "events":[
                    {"seq":1,"eventId":"mail-1","dedupeKey":"d1","type":"mail.received","occurredAt":"o1","receivedAt":"r1","payload":{"entryId":"entry","conversationId":"conversation","folderName":"Inbox","subject":"Subject","senderName":"Sender","senderEmailAddress":"sender@example.com","receivedTime":"2025-01-01T00:00:00Z","unread":true,"importance":2,"attachmentsCount":1,"body":"actual body","bodyText":"legacy body","bodyPreview":"preview","futureField":7}},
                    {"seq":2,"eventId":"delete-1","dedupeKey":"d2","type":"calendar.delete","occurredAt":"o2","receivedAt":"r2","payload":{"calendarKey":"cal-1","ignored":true}},
                    {"seq":3,"eventId":"heartbeat-1","dedupeKey":"d3","type":"daemon.heartbeat","occurredAt":"o3","receivedAt":"r3","payload":{"node":{"healthy":true},"count":2}},
                    {"seq":4,"eventId":"heartbeat-empty","dedupeKey":"d4","type":"daemon.heartbeat","occurredAt":"o4","receivedAt":"r4","payload":{}},
                    {"seq":5,"eventId":"future-1","dedupeKey":"d5","type":"future.event","occurredAt":"o5","receivedAt":"r5","payload":[1,"unknown"]}
                  ],"hasMore":true,"lastSeq":100,"futurePageField":true
                }
                """.trimIndent(),
            ),
        )
        val result = OkHttpRelayApiClient().fetchEvents(
            server.url("/").toString(), "token", sinceSeq = 0, limit = 10,
        )
        assertTrue("expected events page", result is RelayCallResult.Success<*>)
        val page = (result as RelayCallResult.Success<EventsPage>).value
        assertTrue(page.hasMore)
        assertEquals(100L, page.lastSeq)
        val mail = page.events[0].payload as RelayEventPayload.MailReceived
        assertEquals("actual body", mail.body)
        assertEquals("preview", mail.bodyPreview)
        assertEquals("sender@example.com", mail.senderEmailAddress)
        assertEquals(RelayEventType.MailReceived, page.events[0].type)
        assertEquals(RelayEventPayload.CalendarDelete("cal-1"), page.events[1].payload)
        assertEquals(setOf("node", "count"), (page.events[2].payload as RelayEventPayload.DaemonHeartbeat).fieldNames)
        assertEquals(emptySet<String>(), (page.events[3].payload as RelayEventPayload.DaemonHeartbeat).fieldNames)
        assertEquals(RelayEventType.Unknown("future.event"), page.events[4].type)
        assertEquals(RelayEventPayload.Unknown("future.event"), page.events[4].payload)
    }

    @Test
    fun `calendar upsert and snapshot fields map into domain models`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """
                {"events":[{"seq":8,"eventId":"cal-event","dedupeKey":"cal-dedupe","type":"calendar.upsert","occurredAt":"o","receivedAt":"r","payload":{"calendarKey":"key","globalAppointmentId":"global","entryId":"entry","subject":"Meeting","startUtc":"s","endUtc":"e","allDay":false,"location":null,"organizer":"owner","bodyPreview":"agenda","isRecurring":true,"meetingStatus":5,"responseStatus":1,"busyStatus":2,"reminderMinutes":10}}],"hasMore":false,"lastSeq":8}
                """.trimIndent(),
            ),
        )
        server.enqueue(
            MockResponse().setBody(
                """
                {"items":[{"calendarKey":"key","globalAppointmentId":null,"entryId":null,"subject":"Meeting","startUtc":"s","endUtc":"e","allDay":false,"location":null,"organizer":null,"bodyPreview":null,"isRecurring":false,"meetingStatus":0,"responseStatus":0,"busyStatus":2,"reminderMinutes":0,"deleted":true,"contentHash":"hash","updatedSeq":8,"updatedAt":"u"}],"lastSeq":99}
                """.trimIndent(),
            ),
        )
        val api = OkHttpRelayApiClient()
        val eventResult = api.fetchEvents(server.url("/").toString(), "token", 0)
        val event = (eventResult as RelayCallResult.Success<EventsPage>).value.events.single()
        val upsert = event.payload as RelayEventPayload.CalendarUpsert
        assertEquals("key", upsert.calendarKey)
        assertEquals("Meeting", upsert.subject)
        assertEquals(10, upsert.reminderMinutes)
        val snapshotResult = api.fetchCalendarSnapshot(server.url("/").toString(), "token")
        val snapshot = (snapshotResult as RelayCallResult.Success<CalendarSnapshot>).value
        assertEquals(99L, snapshot.lastSeq)
        assertTrue(snapshot.items.single().deleted)
    }

    @Test
    fun `http status and malformed payload failures are sanitized`() = runBlocking {
        val token = "never-include-this-token"
        val api = OkHttpRelayApiClient()
        val baseUrl = server.url("/").toString()
        val statuses = listOf(401, 400, 404, 503)
        statuses.forEach { status -> server.enqueue(MockResponse().setResponseCode(status).setBody("echo $token")) }
        val errors = statuses.map {
            api.fetchEvents(baseUrl, token, sinceSeq = 0)
        }.map { (it as RelayCallResult.Failure).error }
        assertTrue(errors[0] is RelayError.Unauthorized)
        assertTrue(errors[1] is RelayError.BadRequest)
        assertTrue(errors[2] is RelayError.NotFound)
        assertTrue(errors[3] is RelayError.ServerError)
        assertTrue(errors.all { !it.message.contains(token) })

        server.enqueue(MockResponse().setBody("{not-json"))
        val malformed = api.fetchEvents(baseUrl, token, sinceSeq = 0) as RelayCallResult.Failure
        assertTrue(malformed.error is RelayError.MalformedPayload)
        assertFalse(malformed.error.message.contains(token))
    }

    @Test
    fun `public http is rejected before sending authenticated request`() = runBlocking {
        val result = OkHttpRelayApiClient().fetchEvents(
            "http://relay.example.invalid", "secret-token", sinceSeq = 0,
        )
        assertTrue(result is RelayCallResult.Failure)
        assertTrue((result as RelayCallResult.Failure).error is RelayError.InsecureTransport)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `websocket authenticates and parses known and unknown server frames`() = runBlocking {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                        webSocket.send("""{"type":"hello","lastSeq":42,"serverTime":"now"}""")
                        webSocket.send("""{"type":"event","event":{"seq":1,"eventId":"e","dedupeKey":"d","type":"daemon.heartbeat","occurredAt":"o","receivedAt":"r","payload":{}}}""")
                        webSocket.send("""{"type":"pong","serverTime":"then"}""")
                        webSocket.send("""{"type":"ack","lastAckSeq":7}""")
                        webSocket.send("""{"type":"error","error":"invalid_message"}""")
                        webSocket.send("""{"type":"error","error":"unsupported_message"}""")
                        webSocket.send("""{"type":"future-frame","anything":true}""")
                        webSocket.send("{not-json")
                        webSocket.close(1000, "done")
                    }
                },
            ),
        )
        val events = withTimeout(5_000) {
            OkHttpRelayWebSocketClient().connect(server.url("/").toString(), "ws-secret")
                .take(9)
                .toList()
        }
        assertEquals(WsClientEvent.Connected, events.first())
        val frames = events.drop(1).map { (it as WsClientEvent.Frame).frame }
        assertEquals(WsServerFrame.Hello(42, "now"), frames[0])
        assertTrue(frames[1] is WsServerFrame.Event)
        assertEquals(WsServerFrame.Pong("then"), frames[2])
        assertEquals(WsServerFrame.Ack(7), frames[3])
        assertEquals(WsServerFrame.Error("invalid_message"), frames[4])
        assertEquals(WsServerFrame.Error("unsupported_message"), frames[5])
        assertEquals(WsServerFrame.Unknown("future-frame"), frames[6])
        assertTrue(frames[7] is WsServerFrame.Unknown)
        val request = server.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(request)
        assertEquals("Bearer ws-secret", request!!.getHeader("Authorization"))
    }

    @Test
    fun `websocket sends ack and ping JSON frames`() = runBlocking {
        val received = Channel<String>(Channel.UNLIMITED)
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onMessage(webSocket: WebSocket, text: String) {
                        received.trySend(text)
                        if (text.contains("\"type\":\"ping\"")) webSocket.close(1000, "done")
                    }
                },
            ),
        )
        val client = OkHttpRelayWebSocketClient()
        val events = Channel<WsClientEvent>(Channel.UNLIMITED)
        val collector = CoroutineScope(Dispatchers.IO).launch {
            client.connect(server.url("/").toString(), "token").collect { events.send(it) }
        }
        try {
            assertEquals(WsClientEvent.Connected, withTimeout(5_000) { events.receive() })
            assertTrue(client.sendAck("device-id", 12))
            assertTrue(client.sendPing())
            val ack = Json.parseToJsonElement(withTimeout(5_000) { received.receive() }).jsonObject
            assertEquals("ack", ack.getValue("type").jsonPrimitive.content)
            assertEquals("device-id", ack.getValue("deviceId").jsonPrimitive.content)
            assertEquals("android", ack.getValue("platform").jsonPrimitive.content)
            assertEquals("12", ack.getValue("lastAckSeq").jsonPrimitive.content)
            val ping = Json.parseToJsonElement(withTimeout(5_000) { received.receive() }).jsonObject
            assertEquals("ping", ping.getValue("type").jsonPrimitive.content)
            val request = server.takeRequest(2, TimeUnit.SECONDS)
            assertNotNull(request)
            assertEquals("Bearer token", request!!.getHeader("Authorization"))
        } finally {
            client.close()
            collector.cancel()
        }
    }

    @Test
    fun `network errors are mapped without exposing bearer token`() = runBlocking {
        val token = "offline-secret"
        val result = OkHttpRelayApiClient().fetchEvents(
            "http://127.0.0.1:1", token, sinceSeq = 0,
        ) as RelayCallResult.Failure
        assertTrue(result.error is RelayError.NetworkFailure)
        assertFalse(result.error.message.contains(token))
    }

    @Test
    fun `public unencrypted websocket URL is rejected before sending token`() = runBlocking {
        val events = OkHttpRelayWebSocketClient()
            .connect("http://relay.example.invalid", "secret-token")
            .toList()
        val disconnected = events.single() as WsClientEvent.Disconnected
        assertTrue(disconnected.isError)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `websocket reports authentication rejection without exposing token`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401).setBody("private token echoed"))
        val token = "private-token"
        val events = withTimeout(5_000) {
            OkHttpRelayWebSocketClient().connect(server.url("/").toString(), token).toList()
        }
        val rejection = events.filterIsInstance<WsClientEvent.AuthRejected>().single()
        assertEquals(401, rejection.code)
        assertFalse(rejection.message.contains(token))
        val request = server.takeRequest()
        assertEquals("Bearer $token", request.getHeader("Authorization"))
    }
}
