package dev.j3pf.outlookbridge.data.network

import dev.j3pf.outlookbridge.data.network.dto.AckRequestDto
import dev.j3pf.outlookbridge.data.network.dto.AckResponseDto
import dev.j3pf.outlookbridge.data.network.dto.CalendarSnapshotDto
import dev.j3pf.outlookbridge.data.network.dto.EventsPageDto
import dev.j3pf.outlookbridge.data.network.dto.HealthResponseDto
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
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
import java.io.IOException

internal val relayNetworkJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

class OkHttpRelayApiClient(
    private val client: OkHttpClient = OkHttpClient(),
) : RelayApiClient {
    override suspend fun checkHealth(baseUrl: String): RelayCallResult<HealthStatus> = request(
        baseUrl = baseUrl,
        path = "/v1/healthz",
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
            path = "/v1/mobile/events?sinceSeq=$sinceSeq&limit=$limit",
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
        path = "/v1/mobile/calendar?includeDeleted=$includeDeleted",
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
            path = "/v1/mobile/ack",
            method = "POST",
            body = relayNetworkJson.encodeToString(
                AckRequestDto(deviceId, platform = "android", lastAckSeq = lastAckSeq),
            ),
            decode = { relayNetworkJson.decodeFromString<AckResponseDto>(it).toDomain() },
        )
    }

    private suspend fun <T> request(
        baseUrl: String,
        path: String,
        token: String? = null,
        method: String = "GET",
        body: String? = null,
        decode: (String) -> T,
    ): RelayCallResult<T> {
        val validUrl = when (val result = RelayUrlValidator.normalizeAndValidate(baseUrl)) {
            is UrlValidationResult.Valid -> result
            is UrlValidationResult.Invalid -> {
                return RelayCallResult.Failure(RelayError.InsecureTransport(result.reason))
            }
        }
        val request = try {
            val builder = Request.Builder().url(validUrl.httpUrl(path))
            if (token != null) builder.header("Authorization", "Bearer $token")
            if (body != null) {
                builder.header("Content-Type", JSON_MEDIA_TYPE.toString())
                    .method(method, body.toRequestBody(JSON_MEDIA_TYPE))
            } else {
                builder.method(method, null)
            }
            builder.build()
        } catch (_: Exception) {
            return RelayCallResult.Failure(RelayError.NetworkFailure("Relay request could not be prepared."))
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

    private fun responseError(code: Int): RelayError = when (code) {
        401 -> RelayError.Unauthorized("Relay rejected the mobile token.")
        400 -> RelayError.BadRequest("Relay rejected the request.")
        404 -> RelayError.NotFound("Relay endpoint was not found.")
        in 500..599 -> RelayError.ServerError(code, "Relay server error (HTTP $code).")
        else -> RelayError.NetworkFailure("Relay request failed (HTTP $code).")
    }

    private companion object {
        val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
