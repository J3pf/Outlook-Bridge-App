package dev.j3pf.outlookbridge.data.network

import dev.j3pf.outlookbridge.data.network.dto.AckRequestDto
import dev.j3pf.outlookbridge.data.network.dto.AckResponseDto
import dev.j3pf.outlookbridge.data.network.dto.AttachmentRequestResponseDto
import dev.j3pf.outlookbridge.data.network.dto.AttachmentStatusResponseDto
import dev.j3pf.outlookbridge.data.network.dto.CalendarSnapshotDto
import dev.j3pf.outlookbridge.data.network.dto.EventsPageDto
import dev.j3pf.outlookbridge.data.network.dto.HealthResponseDto
import dev.j3pf.outlookbridge.data.network.dto.MailSnapshotResponseDto
import dev.j3pf.outlookbridge.data.network.dto.MarkReadRequestDto
import dev.j3pf.outlookbridge.data.network.dto.MarkReadResponseDto
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.AttachmentRequestResult
import dev.j3pf.outlookbridge.domain.model.AttachmentStatusResult
import dev.j3pf.outlookbridge.domain.model.DownloadedBlob
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.MailSnapshotPage
import dev.j3pf.outlookbridge.domain.model.MarkReadResult
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.ports.RelayApiClient
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.rules.RelayUrlValidator
import dev.j3pf.outlookbridge.domain.rules.UrlValidationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.net.URLDecoder
import java.time.OffsetDateTime

internal val relayNetworkJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

class OkHttpRelayApiClient(
    private val client: OkHttpClient = OkHttpClient(),
) : RelayApiClient {
    override suspend fun checkHealth(baseUrl: String): RelayCallResult<HealthStatus> = request(
        baseUrl = baseUrl,
        endpoint = { it.healthUrl() },
        decode = { relayNetworkJson.decodeFromString<HealthResponseDto>(it).toDomain() },
    )

    override suspend fun fetchEvents(
        baseUrl: String,
        token: String,
        sinceSeq: Long,
        limit: Int,
    ): RelayCallResult<EventsPage> {
        if (sinceSeq < 0L || limit !in 1..1000) {
            return RelayCallResult.Failure(RelayError.BadRequest("Event request parameters are invalid."))
        }
        return request(
            baseUrl = baseUrl,
            token = token,
            endpoint = { it.eventsUrl(sinceSeq, limit) },
            decode = { relayNetworkJson.decodeFromString<EventsPageDto>(it).toDomain(relayNetworkJson) },
        )
    }

    override suspend fun fetchCalendarSnapshot(
        baseUrl: String,
        token: String,
        includeDeleted: Boolean,
    ): RelayCallResult<CalendarSnapshot> = request(
        baseUrl = baseUrl,
        token = token,
        endpoint = { it.calendarUrl(includeDeleted) },
        decode = { relayNetworkJson.decodeFromString<CalendarSnapshotDto>(it).toDomain() },
    )

    override suspend fun postAck(
        baseUrl: String,
        token: String,
        deviceId: String,
        lastAckSeq: Long,
    ): RelayCallResult<AckReceipt> {
        if (deviceId.length !in 1..300 || lastAckSeq < 0L) {
            return RelayCallResult.Failure(RelayError.BadRequest("Acknowledgement parameters are invalid."))
        }
        return request(
            baseUrl = baseUrl,
            token = token,
            endpoint = { it.ackUrl() },
            method = "POST",
            body = relayNetworkJson.encodeToString(
                AckRequestDto(deviceId, platform = "android", lastAckSeq = lastAckSeq),
            ),
            decode = { relayNetworkJson.decodeFromString<AckResponseDto>(it).toDomain() },
        )
    }

    override suspend fun fetchMails(
        baseUrl: String,
        token: String,
        includeDeleted: Boolean,
        limit: Int,
        before: String?,
        beforeSeq: Long?,
    ): RelayCallResult<MailSnapshotPage> {
        if (limit !in 1..1000 ||
            (beforeSeq != null && (beforeSeq <= 0L || beforeSeq > MAX_SAFE_INTEGER || before == null)) ||
            (before != null && runCatching { OffsetDateTime.parse(before) }.isFailure)
        ) {
            return RelayCallResult.Failure(RelayError.BadRequest("Mail snapshot request parameters are invalid."))
        }
        return request(
            baseUrl = baseUrl,
            token = token,
            endpoint = { it.mailsUrl(includeDeleted, limit, before, beforeSeq) },
            decode = { relayNetworkJson.decodeFromString<MailSnapshotResponseDto>(it).toDomain() },
        )
    }

    override suspend fun markMailRead(
        baseUrl: String,
        token: String,
        mailKey: String,
        read: Boolean,
    ): RelayCallResult<MarkReadResult> = request(
        baseUrl = baseUrl,
        token = token,
        endpoint = { it.mailReadUrl(mailKey) },
        method = "POST",
        body = relayNetworkJson.encodeToString(MarkReadRequestDto(read)),
        decode = { relayNetworkJson.decodeFromString<MarkReadResponseDto>(it).toDomain() },
    )

    override suspend fun requestAttachment(
        baseUrl: String,
        token: String,
        mailKey: String,
        attachmentId: String,
    ): RelayCallResult<AttachmentRequestResult> = request(
        baseUrl = baseUrl,
        token = token,
        endpoint = { it.attachmentRequestUrl(mailKey, attachmentId) },
        method = "POST",
        body = "{}",
        decode = { relayNetworkJson.decodeFromString<AttachmentRequestResponseDto>(it).toDomain() },
    )

    override suspend fun fetchAttachmentStatus(
        baseUrl: String,
        token: String,
        mailKey: String,
        attachmentId: String,
    ): RelayCallResult<AttachmentStatusResult> = request(
        baseUrl = baseUrl,
        token = token,
        endpoint = { it.attachmentStatusUrl(mailKey, attachmentId) },
        decode = { relayNetworkJson.decodeFromString<AttachmentStatusResponseDto>(it).toDomain() },
    )

    override suspend fun downloadBlob(
        baseUrl: String,
        token: String,
        blobId: String,
        destinationFile: File,
    ): RelayCallResult<DownloadedBlob> {
        val request = when (val prepared = prepareRequest(baseUrl, { it.blobUrl(blobId) }, token, "GET", null)) {
            is RelayCallResult.Failure -> return prepared
            is RelayCallResult.Success -> prepared.value
        }
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext RelayCallResult.Failure(responseError(response.code))
                    }
                    val body = response.body
                        ?: return@withContext RelayCallResult.Failure(
                            RelayError.MalformedPayload("Relay blob response had no body."),
                        )
                    destinationFile.parentFile?.let { parent ->
                        if (!parent.exists() && !parent.mkdirs()) {
                            throw IOException("Destination directory could not be created.")
                        }
                    }
                    body.byteStream().use { input ->
                        destinationFile.outputStream().buffered().use { output -> input.copyTo(output) }
                    }
                    val contentLength = body.contentLength().takeIf { it >= 0L }
                        ?: response.header("Content-Length")?.toLongOrNull()
                    RelayCallResult.Success(
                        DownloadedBlob(
                            file = destinationFile,
                            contentType = body.contentType()?.toString() ?: response.header("Content-Type"),
                            contentLength = contentLength,
                            fileName = response.header("Content-Disposition").contentDispositionFileName(),
                        ),
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                RelayCallResult.Failure(RelayError.NetworkFailure("Could not download the Relay attachment."))
            } catch (_: Exception) {
                RelayCallResult.Failure(RelayError.NetworkFailure("Relay attachment download failed."))
            }
        }
    }

    private suspend fun <T> request(
        baseUrl: String,
        endpoint: (UrlValidationResult.Valid) -> String,
        token: String? = null,
        method: String = "GET",
        body: String? = null,
        decode: (String) -> T,
    ): RelayCallResult<T> {
        val request = when (val prepared = prepareRequest(baseUrl, endpoint, token, method, body)) {
            is RelayCallResult.Failure -> return prepared
            is RelayCallResult.Success -> prepared.value
        }
        return withContext(Dispatchers.IO) {
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        return@withContext RelayCallResult.Failure(responseError(response.code))
                    }
                    val responseBody = response.body?.string().orEmpty()
                    try {
                        RelayCallResult.Success(decode(responseBody))
                    } catch (_: Exception) {
                        RelayCallResult.Failure(RelayError.MalformedPayload("Relay response was not valid JSON."))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IOException) {
                RelayCallResult.Failure(RelayError.NetworkFailure("Could not reach the Relay."))
            } catch (_: Exception) {
                RelayCallResult.Failure(RelayError.NetworkFailure("Relay request failed."))
            }
        }
    }

    private fun prepareRequest(
        baseUrl: String,
        endpoint: (UrlValidationResult.Valid) -> String,
        token: String?,
        method: String,
        body: String?,
    ): RelayCallResult<Request> {
        val validUrl = when (val result = RelayUrlValidator.normalizeAndValidate(baseUrl)) {
            is UrlValidationResult.Valid -> result
            is UrlValidationResult.Invalid -> {
                return RelayCallResult.Failure(RelayError.InsecureTransport(result.reason))
            }
        }
        return try {
            val builder = Request.Builder().url(endpoint(validUrl))
            if (token != null) builder.header("Authorization", "Bearer $token")
            if (body != null) {
                builder.header("Content-Type", JSON_MEDIA_TYPE.toString())
                    .method(method, body.toRequestBody(JSON_MEDIA_TYPE))
            } else {
                builder.method(method, null)
            }
            RelayCallResult.Success(builder.build())
        } catch (_: Exception) {
            RelayCallResult.Failure(RelayError.NetworkFailure("Relay request could not be prepared."))
        }
    }

    private fun responseError(code: Int): RelayError = when (code) {
        401 -> RelayError.Unauthorized("Relay rejected the mobile token.")
        400 -> RelayError.BadRequest("Relay rejected the request.")
        404 -> RelayError.NotFound("Relay endpoint was not found.")
        in 500..599 -> RelayError.ServerError(code, "Relay server error (HTTP $code).")
        else -> RelayError.NetworkFailure("Relay request failed (HTTP $code).")
    }

    private fun String?.contentDispositionFileName(): String? {
        if (this == null) return null
        val encoded = Regex("filename\\*\\s*=\\s*(?:UTF-8'')?([^;]+)", RegexOption.IGNORE_CASE)
            .find(this)?.groupValues?.getOrNull(1)?.trim()?.trim('"', '\'')
        if (encoded != null) {
            return runCatching {
                URLDecoder.decode(encoded.replace("+", "%2B"), "UTF-8")
            }.getOrNull() ?: encoded
        }
        return Regex("filename\\s*=\\s*(?:\"([^\"]*)\"|([^;]*))", RegexOption.IGNORE_CASE)
            .find(this)?.let { match ->
                (match.groups[1]?.value ?: match.groups[2]?.value)?.trim()?.trim('"')
            }
    }

    private companion object {
        const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
