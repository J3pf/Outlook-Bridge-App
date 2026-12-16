package dev.j3pf.outlookbridge.sync

import dev.j3pf.outlookbridge.data.local.AttachmentCacheStore
import dev.j3pf.outlookbridge.domain.model.AttachmentRequestResult
import dev.j3pf.outlookbridge.domain.model.AttachmentStatusResult
import dev.j3pf.outlookbridge.domain.model.DownloadedBlob
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.WsServerFrame
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.RelayApiClient
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap

sealed interface AttachmentDownloadState {
    data object Idle : AttachmentDownloadState
    data object Loading : AttachmentDownloadState
    data object Pending : AttachmentDownloadState
    data class Ready(
        val file: File,
        val fileName: String,
        val contentType: String,
        val sizeBytes: Long,
    ) : AttachmentDownloadState
    data class Failed(val error: String) : AttachmentDownloadState
}

class AttachmentDownloadManager(
    private val apiClient: RelayApiClient,
    private val tokenStore: TokenStore,
    private val settingsStore: SettingsStore,
    private val localEventStore: LocalEventStore,
    private val attachmentCacheStore: AttachmentCacheStore,
    private val temporaryDirectory: File,
    private val pollDelaysMillis: List<Long> = DEFAULT_POLL_DELAYS_MS,
    private val delayBeforePoll: suspend (Long) -> Unit = { delay(it) },
) {
    private val states = ConcurrentHashMap<AttachmentKey, MutableStateFlow<AttachmentDownloadState>>()
    private val requestLocks = ConcurrentHashMap<AttachmentKey, Mutex>()
    private val pendingFrames = ConcurrentHashMap<AttachmentKey, CompletableDeferred<WsServerFrame>>()

    @Volatile
    private var webSocketConnected = false

    fun stateFor(mailKey: String, attachmentId: String): StateFlow<AttachmentDownloadState> =
        state(mailKey, attachmentId).asStateFlow()

    fun setWebSocketConnected(connected: Boolean) {
        webSocketConnected = connected
    }

    fun onAttachmentFrame(frame: WsServerFrame) {
        val key = when (frame) {
            is WsServerFrame.AttachmentReady -> AttachmentKey(frame.mailKey, frame.attachmentId)
            is WsServerFrame.AttachmentFailed -> AttachmentKey(frame.mailKey, frame.attachmentId)
            else -> return
        }
        pendingFrames[key]?.complete(frame)
    }

    suspend fun requestAndDownload(mailKey: String, attachment: MailAttachment): AttachmentDownloadState {
        val key = AttachmentKey(mailKey, attachment.attachmentId)
        return requestLocks.getOrPut(key) { Mutex() }.withLock {
            val state = state(key)
            state.value = AttachmentDownloadState.Loading
            try {
                val onDisk = attachmentCacheStore.resolveByMailAttachment(mailKey, attachment.attachmentId)
                    ?: attachment.blobId?.let { attachmentCacheStore.resolveByBlob(it, attachment.fileName) }
                if (onDisk != null) {
                    return@withLock readyFromDisk(key, attachment, onDisk)
                }

                val settings = settingsStore.getSettings()
                val token = tokenStore.getToken()
                if (settings.relayBaseUrl.isBlank() || token.isNullOrBlank()) {
                    return@withLock fail(key, "Relay URL or mobile token is not configured.")
                }

                if (attachment.cached && !attachment.blobId.isNullOrBlank()) {
                    return@withLock downloadReady(
                        key = key,
                        attachment = attachment,
                        baseUrl = settings.relayBaseUrl,
                        token = token,
                        blobId = attachment.blobId,
                        fileName = attachment.fileName,
                        contentType = attachment.contentType,
                        sizeBytes = attachment.sizeBytes,
                    )
                }

                val waiter = CompletableDeferred<WsServerFrame>()
                pendingFrames[key] = waiter
                try {
                    when (
                        val request = apiClient.requestAttachment(
                            settings.relayBaseUrl,
                            token,
                            mailKey,
                            attachment.attachmentId,
                        )
                    ) {
                        is RelayCallResult.Failure -> fail(key, request.error.message)
                        is RelayCallResult.Success -> when (val result = request.value) {
                            is AttachmentRequestResult.Ready -> downloadReady(
                                key,
                                attachment,
                                settings.relayBaseUrl,
                                token,
                                result.blobId,
                                result.fileName,
                                result.contentType,
                                result.sizeBytes,
                            )
                            is AttachmentRequestResult.Pending -> awaitPending(
                                key,
                                attachment,
                                settings.relayBaseUrl,
                                token,
                                waiter,
                            )
                        }
                    }
                } finally {
                    pendingFrames.remove(key, waiter)
                }
            } catch (cancelled: CancellationException) {
                state.value = AttachmentDownloadState.Idle
                throw cancelled
            } catch (error: Exception) {
                fail(key, error.message ?: "Attachment download failed.")
            }
        }
    }

    private suspend fun awaitPending(
        key: AttachmentKey,
        attachment: MailAttachment,
        baseUrl: String,
        token: String,
        waiter: CompletableDeferred<WsServerFrame>,
    ): AttachmentDownloadState {
        state(key).value = AttachmentDownloadState.Pending
        for (pollDelay in pollDelaysMillis) {
            val frame = if (webSocketConnected) {
                withTimeoutOrNull(pollDelay) { waiter.await() }
            } else {
                delayBeforePoll(pollDelay)
                waiter.takeIf { it.isCompleted }?.await()
            }
            if (frame != null) {
                when (frame) {
                    is WsServerFrame.AttachmentReady -> return downloadReady(
                        key,
                        attachment,
                        baseUrl,
                        token,
                        frame.blobId,
                        frame.fileName,
                        frame.contentType,
                        frame.sizeBytes,
                    )
                    is WsServerFrame.AttachmentFailed -> return fail(key, frame.error)
                    else -> Unit
                }
            }

            when (val result = apiClient.fetchAttachmentStatus(baseUrl, token, key.mailKey, key.attachmentId)) {
                is RelayCallResult.Failure -> {
                    if (result.error is RelayError.NotFound) return fail(key, result.error.message)
                }
                is RelayCallResult.Success -> when (val status = result.value) {
                    is AttachmentStatusResult.Ready -> return downloadReady(
                        key,
                        attachment,
                        baseUrl,
                        token,
                        status.blobId,
                        status.fileName,
                        status.contentType,
                        status.sizeBytes,
                    )
                    is AttachmentStatusResult.Failed -> return fail(key, status.error)
                    AttachmentStatusResult.Idle -> {
                        state(key).value = AttachmentDownloadState.Idle
                        return AttachmentDownloadState.Idle
                    }
                    is AttachmentStatusResult.Pending -> Unit
                }
            }
        }
        return fail(key, "Attachment is still pending. Tap to retry.")
    }

    private suspend fun downloadReady(
        key: AttachmentKey,
        attachment: MailAttachment,
        baseUrl: String,
        token: String,
        blobId: String,
        fileName: String,
        contentType: String,
        sizeBytes: Long?,
    ): AttachmentDownloadState {
        attachmentCacheStore.resolveByBlob(blobId, fileName)?.let { file ->
            return readyFromDisk(key, attachment.copy(fileName = fileName), file, contentType, sizeBytes, blobId)
        }
        attachmentCacheStore.resolveByMailAttachment(key.mailKey, key.attachmentId)?.let { file ->
            return readyFromDisk(key, attachment.copy(fileName = fileName), file, contentType, sizeBytes, blobId)
        }

        val temporary = File.createTempFile("relay-attachment-", ".download", temporaryDirectory)
        try {
            val downloaded = when (val result = apiClient.downloadBlob(baseUrl, token, blobId, temporary)) {
                is RelayCallResult.Success -> result.value
                is RelayCallResult.Failure -> return fail(key, result.error.message)
            }
            val resolvedFileName = downloaded.fileName?.takeIf(String::isNotBlank) ?: fileName
            val resolvedContentType = downloaded.contentType?.takeIf(String::isNotBlank) ?: contentType
            val cachedFile = attachmentCacheStore.store(
                input = downloaded.file.inputStream(),
                fileName = resolvedFileName,
                blobId = blobId,
                mailKey = key.mailKey,
                attachmentId = key.attachmentId,
            )
            val exactSize = downloaded.contentLength ?: sizeBytes ?: cachedFile.length()
            val updatedAttachment = attachment.copy(
                fileName = resolvedFileName,
                contentType = resolvedContentType,
                sizeBytes = exactSize,
                cached = true,
                blobId = blobId,
            )
            localEventStore.updateAttachmentState(key.mailKey, updatedAttachment)
            return AttachmentDownloadState.Ready(cachedFile, resolvedFileName, resolvedContentType, exactSize)
                .also { state(key).value = it }
        } finally {
            temporary.delete()
        }
    }

    private suspend fun readyFromDisk(
        key: AttachmentKey,
        attachment: MailAttachment,
        file: File,
        contentType: String = attachment.contentType,
        sizeBytes: Long? = attachment.sizeBytes,
        blobId: String? = attachment.blobId,
    ): AttachmentDownloadState.Ready {
        val exactSize = sizeBytes ?: file.length()
        val resolvedFileName = file.name.ifBlank { attachment.fileName }
        localEventStore.updateAttachmentState(
            key.mailKey,
            attachment.copy(
                fileName = resolvedFileName,
                sizeBytes = exactSize,
                cached = true,
                blobId = blobId,
            ),
        )
        return AttachmentDownloadState.Ready(file, resolvedFileName, contentType, exactSize)
            .also { state(key).value = it }
    }

    private fun fail(key: AttachmentKey, error: String): AttachmentDownloadState.Failed =
        AttachmentDownloadState.Failed(error).also { state(key).value = it }

    private fun state(mailKey: String, attachmentId: String) = state(AttachmentKey(mailKey, attachmentId))

    private fun state(key: AttachmentKey): MutableStateFlow<AttachmentDownloadState> =
        states.getOrPut(key) { MutableStateFlow(AttachmentDownloadState.Idle) }

    private data class AttachmentKey(val mailKey: String, val attachmentId: String)

    private companion object {
        val DEFAULT_POLL_DELAYS_MS = listOf(500L, 1_000L, 2_000L, 4_000L, 8_000L)
    }
}
