package dev.j3pf.outlookbridge.domain.rules

import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.MailItem
import dev.j3pf.outlookbridge.domain.model.MailSnapshotCursor
import java.net.URI
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToLong

sealed interface UrlValidationResult {
    data class Valid(
        val httpBaseUrl: String,
        val wsBaseUrl: String,
    ) : UrlValidationResult {
        fun httpUrl(path: String): String = joinPath(httpBaseUrl, path)
        fun webSocketUrl(path: String): String = joinPath(wsBaseUrl, path)
        fun healthUrl(): String = httpUrl("/v1/healthz")
        fun eventsUrl(sinceSeq: Long = 0L, limit: Int = 500): String =
            httpUrl("/v1/mobile/events?sinceSeq=$sinceSeq&limit=$limit")
        fun calendarUrl(includeDeleted: Boolean = false): String =
            httpUrl("/v1/mobile/calendar?includeDeleted=$includeDeleted")
        fun ackUrl(): String = httpUrl("/v1/mobile/ack")
        fun mobileWebSocketUrl(): String = webSocketUrl("/v1/mobile/ws")
        fun mailsUrl(
            includeDeleted: Boolean = false,
            limit: Int = 500,
            before: String? = null,
            beforeSeq: Long? = null,
        ): String {
            val query = mutableListOf("includeDeleted=$includeDeleted", "limit=$limit")
            before?.let { query += "before=${encodeQueryComponent(it)}" }
            beforeSeq?.let { query += "beforeSeq=$it" }
            return httpUrl("/v1/mobile/mails?${query.joinToString("&")}")
        }
        fun mailReadUrl(mailKey: String): String =
            httpUrl("/v1/mobile/mails/${encodePathSegment(mailKey)}/read")
        fun attachmentRequestUrl(mailKey: String, attachmentId: String): String =
            httpUrl("/v1/mobile/mails/${encodePathSegment(mailKey)}/attachments/${encodePathSegment(attachmentId)}/request")
        fun attachmentStatusUrl(mailKey: String, attachmentId: String): String =
            httpUrl("/v1/mobile/mails/${encodePathSegment(mailKey)}/attachments/${encodePathSegment(attachmentId)}/status")
        fun blobUrl(blobId: String): String = httpUrl("/v1/mobile/blobs/${encodePathSegment(blobId)}")

        private fun joinPath(base: String, path: String): String {
            val cleanBase = base.trimEnd('/')
            val cleanPath = if (path.startsWith('/')) path else "/$path"
            return "$cleanBase$cleanPath"
        }
    }

    data class Invalid(
        val reason: String,
        val errorCode: UrlValidationError? = null,
    ) : UrlValidationResult
}

enum class UrlValidationError {
    BLANK,
    MALFORMED,
    MISSING_SCHEME,
    MISSING_HOST,
    INVALID_PORT,
    PUBLIC_HTTP_FORBIDDEN,
    UNSUPPORTED_SCHEME,
}

object RelayUrlValidator {
    private val loopbackHosts = setOf("localhost", "127.0.0.1", "::1", "[::1]")

    fun normalizeAndValidate(rawUrl: String): UrlValidationResult {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Relay URL cannot be blank.", UrlValidationError.BLANK)
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return UrlValidationResult.Invalid("Relay URL is malformed.", UrlValidationError.MALFORMED)
        }

        val scheme = uri.scheme?.lowercase()
            ?: return UrlValidationResult.Invalid(
                "Relay URL must include a scheme (https://, or http:// for loopback).",
                UrlValidationError.MISSING_SCHEME,
            )
        val host = uri.host?.lowercase()
            ?: return UrlValidationResult.Invalid("Relay URL must include a host.", UrlValidationError.MISSING_HOST)
        if (uri.port != -1 && uri.port !in 1..65535) {
            return UrlValidationResult.Invalid(
                "Relay URL port must be between 1 and 65535.",
                UrlValidationError.INVALID_PORT,
            )
        }

        val wsScheme = when (scheme) {
            "https" -> "wss"
            "http" -> {
                if (host !in loopbackHosts) {
                    return UrlValidationResult.Invalid(
                        "Public connections must use https://; http:// is permitted only for loopback testing.",
                        UrlValidationError.PUBLIC_HTTP_FORBIDDEN,
                    )
                }
                "ws"
            }
            else -> return UrlValidationResult.Invalid(
                "Unsupported URL scheme: $scheme",
                UrlValidationError.UNSUPPORTED_SCHEME,
            )
        }

        val portPart = if (uri.port != -1) ":${uri.port}" else ""
        val pathPart = uri.rawPath?.trimEnd('/').orEmpty()
        val authorityHost = if (':' in host && !host.startsWith("[")) "[$host]" else host

        val httpBase = "$scheme://$authorityHost$portPart$pathPart"
        val wsBase = "$wsScheme://$authorityHost$portPart$pathPart"
        return UrlValidationResult.Valid(httpBaseUrl = httpBase, wsBaseUrl = wsBase)
    }
}

data class HistoryGapEvaluation(
    val gapDetected: Boolean,
    val detail: String?,
)

object CursorPaginationRules {
    fun nextSinceSeq(currentSinceSeq: Long, page: EventsPage): Long {
        val lastReturnedSeq = page.events.lastOrNull()?.seq
        return if (lastReturnedSeq != null && lastReturnedSeq > currentSinceSeq) {
            lastReturnedSeq
        } else {
            currentSinceSeq
        }
    }

    fun evaluateHistoryGap(
        localLastSeq: Long,
        firstReturnedSeq: Long?,
        serverLastSeq: Long?,
    ): HistoryGapEvaluation {
        if (localLastSeq <= 0L) {
            return HistoryGapEvaluation(gapDetected = false, detail = null)
        }
        if (firstReturnedSeq != null && firstReturnedSeq > localLastSeq + 1L) {
            return HistoryGapEvaluation(
                gapDetected = true,
                detail = "Retained Relay history starts at seq $firstReturnedSeq while local cursor was $localLastSeq.",
            )
        }
        if (firstReturnedSeq == null && serverLastSeq != null && serverLastSeq > localLastSeq) {
            return HistoryGapEvaluation(
                gapDetected = true,
                detail = "Relay lastSeq ($serverLastSeq) is ahead of local cursor ($localLastSeq) with no retained events returned.",
            )
        }
        return HistoryGapEvaluation(gapDetected = false, detail = null)
    }
}

object BackoffPolicy {
    private const val BASE_DELAY_MS = 1_000L
    private const val MAX_DELAY_MS = 60_000L

    fun nextDelayMillis(
        attempt: Int,
        jitterRatio: Double = 0.2,
        randomUnit: Double = Math.random(),
    ): Long {
        val safeAttempt = attempt.coerceIn(0, 16)
        val rawDelay = (BASE_DELAY_MS * 2.0.pow(safeAttempt)).roundToLong()
        val capped = min(rawDelay, MAX_DELAY_MS)
        val clampedRatio = jitterRatio.coerceIn(0.0, 0.5)
        val clampedRandom = randomUnit.coerceIn(0.0, 1.0)
        val jitterFactor = 1.0 - clampedRatio + (clampedRandom * 2.0 * clampedRatio)
        return (capped * jitterFactor).roundToLong().coerceIn(500L, MAX_DELAY_MS)
    }
}

object NotificationIdGenerator {
    fun forMailKey(mailKey: String): Int = hashToNotificationId(mailKey)

    fun forMailEvent(mailKey: String): Int = forMailKey(mailKey)
}

object DeterministicNotificationId {
    const val SERVICE_NOTIFICATION_ID = 1001
    const val CALENDAR_SYNC_NOTIFICATION_ID = 1002
    const val CONNECTION_ALERT_NOTIFICATION_ID = 1003

    fun fromEventId(eventId: String): Int = hashToNotificationId(eventId)
}

private fun hashToNotificationId(value: String): Int {
    val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
    val raw = ((digest[0].toInt() and 0x7F) shl 24) or
        ((digest[1].toInt() and 0xFF) shl 16) or
        ((digest[2].toInt() and 0xFF) shl 8) or
        (digest[3].toInt() and 0xFF)
    return (raw % 1_000_000_000) + 10_000
}

object MailSnapshotPaginationRules {
    fun nextCursor(items: List<MailItem>, limit: Int = 500): MailSnapshotCursor? {
        if (limit !in 1..1000 || items.size < limit) return null
        val last = items.lastOrNull() ?: return null
        return MailSnapshotCursor(before = last.receivedTime, beforeSeq = last.updatedSeq)
    }
}

private fun encodePathSegment(value: String): String = buildString {
    val hex = "0123456789ABCDEF"
    value.toByteArray(Charsets.UTF_8).forEach { byte ->
        val current = byte.toInt() and 0xFF
        val unreserved = current in 'A'.code..'Z'.code ||
            current in 'a'.code..'z'.code ||
            current in '0'.code..'9'.code ||
            current == '-'.code || current == '.'.code || current == '_'.code || current == '~'.code
        if (unreserved) {
            append(current.toChar())
        } else {
            append('%').append(hex[current ushr 4]).append(hex[current and 0x0F])
        }
    }
}

private fun encodeQueryComponent(value: String): String =
    java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

object RelayTimestampParser {
    fun parseInstantOrNull(
        raw: String,
        interpretZAsLocalWallClock: Boolean = false,
        localZone: ZoneId = ZoneId.systemDefault(),
    ): Instant? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        if (interpretZAsLocalWallClock && trimmed.endsWith("Z", ignoreCase = true)) {
            val withoutZ = trimmed.dropLast(1)
            runCatching {
                return LocalDateTime.parse(withoutZ).atZone(localZone).toInstant()
            }
        }
        return runCatching { Instant.parse(trimmed) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(trimmed).toInstant() }.getOrNull()
    }
}
