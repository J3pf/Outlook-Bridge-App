package dev.j3pf.outlookbridge.domain.rules

import dev.j3pf.outlookbridge.domain.model.EventsPage
import java.net.URI
import java.security.MessageDigest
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

        private fun joinPath(base: String, path: String): String {
            val cleanBase = base.trimEnd('/')
            val cleanPath = if (path.startsWith('/')) path else "/$path"
            return "$cleanBase$cleanPath"
        }
    }

    data class Invalid(val reason: String) : UrlValidationResult
}

object RelayUrlValidator {
    private val loopbackHosts = setOf("localhost", "127.0.0.1", "::1", "[::1]")

    fun normalizeAndValidate(rawUrl: String): UrlValidationResult {
        val trimmed = rawUrl.trim().trimEnd('/')
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Invalid("Relay URL cannot be blank.")
        }
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return UrlValidationResult.Invalid("Relay URL is malformed.")
        }

        val scheme = uri.scheme?.lowercase()
            ?: return UrlValidationResult.Invalid("Relay URL must include https://.")
        val host = uri.host?.lowercase()
            ?: return UrlValidationResult.Invalid("Relay URL must include a host.")

        val wsScheme = when (scheme) {
            "https" -> "wss"
            "http" -> {
                if (host !in loopbackHosts) {
                    return UrlValidationResult.Invalid(
                        "Public connections must use https://; http:// is permitted only for loopback testing.",
                    )
                }
                "ws"
            }
            else -> return UrlValidationResult.Invalid("Unsupported URL scheme: $scheme")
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
        val lastEventSeq = page.events.maxOfOrNull { it.seq }
        return if (lastEventSeq != null && lastEventSeq > currentSinceSeq) {
            lastEventSeq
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
        val jitterFactor = 1.0 - clampedRatio + (clampedRandom * clampedRatio)
        return (capped * jitterFactor).roundToLong().coerceIn(BASE_DELAY_MS, MAX_DELAY_MS)
    }
}

object DeterministicNotificationId {
    const val SERVICE_NOTIFICATION_ID = 1001
    const val CALENDAR_SYNC_NOTIFICATION_ID = 1002

    fun fromEventId(eventId: String): Int {
        val digest = MessageDigest.getInstance("SHA-256").digest(eventId.toByteArray(Charsets.UTF_8))
        val raw = ((digest[0].toInt() and 0x7F) shl 24) or
            ((digest[1].toInt() and 0xFF) shl 16) or
            ((digest[2].toInt() and 0xFF) shl 8) or
            (digest[3].toInt() and 0xFF)
        val candidate = (raw % 1_000_000_000) + 10_000
        return if (candidate == SERVICE_NOTIFICATION_ID || candidate == CALENDAR_SYNC_NOTIFICATION_ID) {
            candidate + 100
        } else {
            candidate
        }
    }
}
