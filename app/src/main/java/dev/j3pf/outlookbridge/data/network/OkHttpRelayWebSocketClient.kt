package dev.j3pf.outlookbridge.data.network

import dev.j3pf.outlookbridge.data.network.dto.WsInboundFrame
import dev.j3pf.outlookbridge.data.network.dto.WsOutboundFrame
import dev.j3pf.outlookbridge.domain.model.WsServerFrame
import dev.j3pf.outlookbridge.domain.ports.RelayWebSocketClient
import dev.j3pf.outlookbridge.domain.ports.WsClientEvent
import dev.j3pf.outlookbridge.domain.rules.RelayUrlValidator
import dev.j3pf.outlookbridge.domain.rules.UrlValidationResult
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

class OkHttpRelayWebSocketClient(
    client: OkHttpClient = OkHttpClient(),
) : RelayWebSocketClient {
    private val client = client.newBuilder()
        .pingInterval(PING_INTERVAL_SECONDS, TimeUnit.SECONDS)
        .build()
    private val activeSocket = AtomicReference<WebSocket?>(null)

    override fun connect(baseUrl: String, token: String): Flow<WsClientEvent> = callbackFlow {
        val channel = this
        val validUrl = when (val result = RelayUrlValidator.normalizeAndValidate(baseUrl)) {
            is UrlValidationResult.Valid -> result
            is UrlValidationResult.Invalid -> {
                trySend(WsClientEvent.Disconnected(result.reason, isError = true))
                close()
                return@callbackFlow
            }
        }
        val request = try {
            Request.Builder()
                .url(validUrl.mobileWebSocketUrl())
                .header("Authorization", "Bearer $token")
                .build()
        } catch (_: Exception) {
            trySend(WsClientEvent.Disconnected("WebSocket request could not be prepared.", isError = true))
            close()
            return@callbackFlow
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: okhttp3.Response) {
                activeSocket.set(webSocket)
                channel.trySend(WsClientEvent.Connected)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                channel.trySend(WsClientEvent.Frame(parseFrame(text)))
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                channel.trySend(WsClientEvent.Frame(WsServerFrame.Unknown("binary")))
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                activeSocket.compareAndSet(webSocket, null)
                channel.trySend(WsClientEvent.Disconnected("WebSocket closed (code $code).", isError = false))
                channel.close()
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: okhttp3.Response?) {
                activeSocket.compareAndSet(webSocket, null)
                if (response?.code == 401) {
                    channel.trySend(WsClientEvent.AuthRejected(401, "Relay rejected the mobile token."))
                } else {
                    channel.trySend(WsClientEvent.Disconnected("WebSocket connection failed.", isError = true))
                }
                channel.close()
            }
        }

        val openedSocket = try {
            client.newWebSocket(request, listener).also(activeSocket::set)
        } catch (_: Exception) {
            trySend(WsClientEvent.Disconnected("WebSocket connection failed.", isError = true))
            close()
            return@callbackFlow
        }
        awaitClose {
            activeSocket.compareAndSet(openedSocket, null)
            openedSocket.cancel()
        }
    }

    override suspend fun sendAck(deviceId: String, lastAckSeq: Long): Boolean {
        if (deviceId.length !in 1..300 || lastAckSeq < 0L) return false
        val frame = WsOutboundFrame(
            type = "ack",
            deviceId = deviceId,
            platform = "android",
            lastAckSeq = lastAckSeq,
        )
        return send(frame)
    }

    override suspend fun sendPing(): Boolean = send(WsOutboundFrame(type = "ping"))

    override fun close() {
        activeSocket.getAndSet(null)?.close(1000, "Client closing")
    }

    private fun send(frame: WsOutboundFrame): Boolean {
        val socket = activeSocket.get() ?: return false
        val text = relayNetworkJson.encodeToString(frame)
        return socket.send(text)
    }

    private fun parseFrame(raw: String): WsServerFrame {
        val inbound = try {
            relayNetworkJson.decodeFromString<WsInboundFrame>(raw)
        } catch (_: Exception) {
            return WsServerFrame.Unknown("malformed")
        }
        return when (inbound.type) {
            "hello" -> if (inbound.lastSeq != null && inbound.serverTime != null) {
                WsServerFrame.Hello(inbound.lastSeq, inbound.serverTime)
            } else {
                WsServerFrame.Unknown(inbound.type)
            }
            "event" -> {
                val event = inbound.event ?: return WsServerFrame.Unknown(inbound.type)
                try {
                    WsServerFrame.Event(event.toDomain(relayNetworkJson))
                } catch (_: Exception) {
                    WsServerFrame.Unknown(inbound.type)
                }
            }
            "pong" -> inbound.serverTime?.let(WsServerFrame::Pong)
                ?: WsServerFrame.Unknown(inbound.type)
            "ack" -> inbound.lastAckSeq?.let(WsServerFrame::Ack)
                ?: WsServerFrame.Unknown(inbound.type)
            "error" -> inbound.error?.let(WsServerFrame::Error)
                ?: WsServerFrame.Unknown(inbound.type)
            "attachment.ready" -> {
                val mailKey = inbound.mailKey
                val attachmentId = inbound.attachmentId
                val blobId = inbound.blobId
                val fileName = inbound.fileName
                val contentType = inbound.contentType
                val downloadUrl = inbound.downloadUrl
                if (mailKey != null && attachmentId != null && blobId != null &&
                    fileName != null && contentType != null && downloadUrl != null
                ) {
                    WsServerFrame.AttachmentReady(
                        mailKey = mailKey,
                        attachmentId = attachmentId,
                        blobId = blobId,
                        fileName = fileName,
                        contentType = contentType,
                        sizeBytes = inbound.sizeBytes,
                        downloadUrl = downloadUrl,
                    )
                } else {
                    WsServerFrame.Unknown(inbound.type)
                }
            }
            "attachment.failed" -> {
                val mailKey = inbound.mailKey
                val attachmentId = inbound.attachmentId
                val commandId = inbound.commandId
                val error = inbound.error
                if (mailKey != null && attachmentId != null && commandId != null && error != null) {
                    WsServerFrame.AttachmentFailed(mailKey, attachmentId, commandId, error)
                } else {
                    WsServerFrame.Unknown(inbound.type)
                }
            }
            else -> WsServerFrame.Unknown(inbound.type)
        }
    }

    private companion object {
        const val PING_INTERVAL_SECONDS = 30L
    }
}
