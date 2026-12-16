package dev.j3pf.outlookbridge.data.network

import dev.j3pf.outlookbridge.domain.model.AttachmentRequestResult
import dev.j3pf.outlookbridge.domain.model.AttachmentStatusResult
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.DownloadedBlob
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.MarkReadResult
import dev.j3pf.outlookbridge.domain.model.MailSnapshotPage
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
import okio.Buffer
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
    fun `mail snapshot parses attachment metadata and cursor query through subpath`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """
                {"items":[{"mailKey":"entry:mail-1","entryId":"mail-1","conversationId":null,"folderName":"Inbox","subject":"Report","senderName":"Sender","senderEmailAddress":"sender@example.com","receivedTime":"2026-12-15T12:00:00.000Z","unread":true,"isNew":false,"importance":2,"attachmentsCount":1,"attachments":[{"attachmentId":"att:1","fileName":"report.pdf","contentType":"application/pdf","sizeBytes":1234,"index":1,"isInline":false,"downloadable":true,"cached":true,"blobId":"blob-1"}],"body":"Body","bodyPreview":"Preview","deleted":true,"contentHash":"hash","updatedSeq":7,"updatedAt":"2026-12-15T12:01:00.000Z"}],"lastSeq":99}
                """.trimIndent(),
            ),
        )
        val result = OkHttpRelayApiClient().fetchMails(
            server.url("/outlook/").toString(), "token", includeDeleted = true, limit = 2,
            before = "2026-12-15T12:00:00.000Z", beforeSeq = 8,
        ) as RelayCallResult.Success<MailSnapshotPage>
        val mail = result.value.items.single()
        assertEquals("entry:mail-1", mail.mailKey)
        assertFalse(mail.isNew)
        assertTrue(mail.deleted)
        assertEquals(7L, mail.updatedSeq)
        assertEquals("blob-1", mail.attachments.single().blobId)
        assertEquals(1234L, mail.attachments.single().sizeBytes)
        assertEquals(
            "/outlook/v1/mobile/mails?includeDeleted=true&limit=2&before=2026-12-15T12%3A00%3A00.000Z&beforeSeq=8",
            server.takeRequest().path,
        )
    }

    @Test
    fun `mail received upsert and delete events map rich payloads`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """
                {"events":[
                  {"seq":1,"eventId":"received","dedupeKey":"d1","type":"mail.received","occurredAt":"o1","receivedAt":"r1","payload":{"mailKey":"m1","entryId":"e1","conversationId":"c1","folderName":"Inbox","subject":"New","senderName":"N","senderEmailAddress":"n@example.com","receivedTime":"t1","unread":true,"isNew":true,"notify":true,"importance":1,"attachmentsCount":1,"attachments":[{"attachmentId":"a1","fileName":"a.pdf","contentType":"application/pdf","sizeBytes":9,"index":2,"isInline":false,"downloadable":true,"cached":false}],"body":"body","bodyPreview":"preview","contentHash":"h1","updatedSeq":1,"updatedAt":"u1"}},
                  {"seq":2,"eventId":"upsert","dedupeKey":"d2","type":"mail.upsert","occurredAt":"o2","receivedAt":"r2","payload":{"mailKey":"m1","entryId":"e1","subject":"Updated","receivedTime":"t1","unread":false,"isNew":false,"notify":false,"attachments":[],"deleted":false,"contentHash":"h2","updatedSeq":2,"updatedAt":"u2"}},
                  {"seq":3,"eventId":"delete","dedupeKey":"d3","type":"mail.delete","occurredAt":"o3","receivedAt":"r3","payload":{"mailKey":"m1","entryId":"e1","reason":"deleted_or_moved"}}
                ],"hasMore":false,"lastSeq":3}
                """.trimIndent(),
            ),
        )
        val page = (OkHttpRelayApiClient().fetchEvents(server.url("/").toString(), "token", 0)
            as RelayCallResult.Success<EventsPage>).value
        assertEquals(RelayEventType.MailReceived, page.events[0].type)
        val received = page.events[0].payload as RelayEventPayload.MailReceived
        assertEquals("m1", received.mailKey)
        assertTrue(received.isNew)
        assertTrue(received.notify)
        assertEquals("a1", received.attachments.single().attachmentId)
        assertEquals(RelayEventType.MailUpsert, page.events[1].type)
        val upsert = page.events[1].payload as RelayEventPayload.MailUpsert
        assertFalse(upsert.isNew)
        assertFalse(upsert.notify)
        assertEquals("h2", upsert.contentHash)
        assertEquals(RelayEventType.MailDelete, page.events[2].type)
        assertEquals(RelayEventPayload.MailDelete("m1", "e1", "deleted_or_moved"), page.events[2].payload)
    }

    @Test
    fun `mark read posts encoded mail key and maps response`() = runBlocking {
        server.enqueue(
            MockResponse().setBody(
                """{"ok":true,"mailKey":"entry:folder/id","unread":false,"isNew":false,"commandId":"cmd-1","updatedSeq":43}""",
            ),
        )
        val result = OkHttpRelayApiClient().markMailRead(
            server.url("/outlook").toString(), "token", "entry:folder/id", read = true,
        ) as RelayCallResult.Success<MarkReadResult>
        assertEquals("entry:folder/id", result.value.mailKey)
        assertFalse(result.value.unread)
        assertFalse(result.value.isNew)
        assertEquals(43L, result.value.updatedSeq)
        val request = server.takeRequest()
        assertEquals("/outlook/v1/mobile/mails/entry%3Afolder%2Fid/read", request.path)
        assertEquals("POST", request.method)
        assertEquals("{\"read\":true}", request.body.readUtf8())
        assertEquals("Bearer token", request.getHeader("Authorization"))
    }

    @Test
    fun `attachment request and status variants map with encoded subpath urls`() = runBlocking {
        val api = OkHttpRelayApiClient()
        val baseUrl = server.url("/outlook/").toString()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true,"status":"ready","blobId":"blob-1","downloadUrl":"/v1/mobile/blobs/blob-1","fileName":"ready.pdf","contentType":"application/pdf","sizeBytes":10}"""))
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"ok":true,"status":"pending","commandId":"cmd-2","mailKey":"m:/","attachmentId":"a:/"}"""))
        val ready = api.requestAttachment(baseUrl, "token", "m:/", "a:/") as RelayCallResult.Success<AttachmentRequestResult>
        val pending = api.requestAttachment(baseUrl, "token", "m:/", "a:/") as RelayCallResult.Success<AttachmentRequestResult>
        assertTrue(ready.value is AttachmentRequestResult.Ready)
        assertTrue(pending.value is AttachmentRequestResult.Pending)
        assertEquals("blob-1", (ready.value as AttachmentRequestResult.Ready).blobId)
        assertEquals("cmd-2", (pending.value as AttachmentRequestResult.Pending).commandId)
        val request = server.takeRequest()
        assertEquals("/outlook/v1/mobile/mails/m%3A%2F/attachments/a%3A%2F/request", request.path)
        assertEquals("{}", request.body.readUtf8())
        val pendingRequest = server.takeRequest()
        assertEquals("/outlook/v1/mobile/mails/m%3A%2F/attachments/a%3A%2F/request", pendingRequest.path)
        assertEquals("{}", pendingRequest.body.readUtf8())

        val statusResponses = listOf(
            """{"status":"ready","blobId":"blob-2","downloadUrl":"/v1/mobile/blobs/blob-2","fileName":"f.pdf","contentType":"application/pdf","sizeBytes":20}""",
            """{"status":"pending","commandId":"cmd-3"}""",
            """{"status":"failed","commandId":"cmd-4","error":"fetch_failed"}""",
            """{"status":"idle"}""",
        )
        statusResponses.forEach { server.enqueue(MockResponse().setBody(it)) }
        val statuses = statusResponses.map {
            api.fetchAttachmentStatus(baseUrl, "token", "m:/", "a:/") as RelayCallResult.Success<AttachmentStatusResult>
        }.map { it.value }
        assertTrue(statuses[0] is AttachmentStatusResult.Ready)
        assertTrue(statuses[1] is AttachmentStatusResult.Pending)
        assertTrue(statuses[2] is AttachmentStatusResult.Failed)
        assertEquals(AttachmentStatusResult.Idle, statuses[3])
        repeat(4) {
            assertEquals("/outlook/v1/mobile/mails/m%3A%2F/attachments/a%3A%2F/status", server.takeRequest().path)
        }
    }

    @Test
    fun `blob download streams bytes and captures response headers`() = runBlocking {
        server.enqueue(
            MockResponse()
                .addHeader("Content-Type", "application/pdf")
                .addHeader("Content-Length", "4")
                .addHeader("Content-Disposition", "attachment; filename=report.pdf; filename*=UTF-8''r%C3%A9sum%C3%A9%20final.pdf")
                .setBody(Buffer().write(byteArrayOf(0, 1, 2, 255.toByte()))),
        )
        val destination = java.io.File.createTempFile("relay-blob", ".bin")
        val result = OkHttpRelayApiClient().downloadBlob(
            server.url("/outlook").toString(), "token", "blob/id", destination,
        ) as RelayCallResult.Success<DownloadedBlob>
        assertEquals(destination, result.value.file)
        assertEquals("application/pdf", result.value.contentType)
        assertEquals(4L, result.value.contentLength)
        assertEquals("résumé final.pdf", result.value.fileName)
        assertTrue(destination.readBytes().contentEquals(byteArrayOf(0, 1, 2, 255.toByte())))
        val request = server.takeRequest()
        assertEquals("/outlook/v1/mobile/blobs/blob%2Fid", request.path)
        assertEquals("Bearer token", request.getHeader("Authorization"))
    }

    @Test
    fun `blob download maps unauthorized and missing responses`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(404))
        val api = OkHttpRelayApiClient()
        val unauthorized = api.downloadBlob(server.url("/").toString(), "token", "missing", java.io.File("unused"))
            as RelayCallResult.Failure
        val missing = api.downloadBlob(server.url("/").toString(), "token", "missing", java.io.File("unused"))
            as RelayCallResult.Failure
        assertTrue(unauthorized.error is RelayError.Unauthorized)
        assertTrue(missing.error is RelayError.NotFound)
    }

    @Test
    fun `websocket parses attachment completion frames on subpath`() = runBlocking {
        server.enqueue(
            MockResponse().withWebSocketUpgrade(
                object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                        webSocket.send("""{"type":"attachment.ready","mailKey":"m1","attachmentId":"a1","blobId":"b1","fileName":"f.pdf","contentType":"application/pdf","sizeBytes":12,"downloadUrl":"/v1/mobile/blobs/b1"}""")
                        webSocket.send("""{"type":"attachment.failed","mailKey":"m1","attachmentId":"a1","commandId":"cmd","error":"fetch_failed"}""")
                        webSocket.close(1000, "done")
                    }
                },
            ),
        )
        val events = withTimeout(5_000) {
            OkHttpRelayWebSocketClient().connect(server.url("/outlook").toString(), "token").take(3).toList()
        }
        val ready = (events[1] as WsClientEvent.Frame).frame as WsServerFrame.AttachmentReady
        assertEquals("b1", ready.blobId)
        assertEquals(12L, ready.sizeBytes)
        val failed = (events[2] as WsClientEvent.Frame).frame as WsServerFrame.AttachmentFailed
        assertEquals("fetch_failed", failed.error)
        assertEquals("/outlook/v1/mobile/ws", server.takeRequest().path)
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
