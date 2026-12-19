package com.lagradost.cloudstream3.desktop.player

import java.util.Locale

internal data class MpvStreamLogClassification(
    val reason: String,
    val isImmediateHardwareReset: Boolean = false,
)

/**
 * Classifies mpv log lines into structured stream/playback failure reasons while
 * guarding against false HTTP or format errors triggered by container demuxer
 * diagnostics (e.g. `[mkv] Expected element ... not found`), numeric seek byte
 * offsets, or video-output warnings (e.g. `[vo/gpu] ... unsupported`).
 */
internal object MpvStreamLogClassifier {
    private val NETWORK_LOG_PREFIXES = setOf(
        "ffmpeg",
        "ffmpeg/demuxer",
        "stream",
        "http",
        "https",
        "hls",
        "dash",
        "lavf",
        "cache",
        "tcp",
        "tls",
    )

    private val FORMAT_LOG_PREFIXES = setOf(
        "ffmpeg",
        "ffmpeg/demuxer",
        "demuxer",
        "lavf",
        "stream",
        "hls",
        "dash",
        "cplayer",
    )

    private data class HttpStatusRule(
        val code: Int,
        val statusPhrase: String,
        val contextPhrase: String,
        val label: String,
        val codeRegex: Regex = Regex(
            """(?:https?(?:\s+error)?|server\s+returned|status(?:\s+code)?|response(?:\s+code)?|code)\s*:?\s*$code\b"""
        ),
        val extraPhrase: String? = null,
        val barePhraseRegex: Regex? = null,
    )

    private val HTTP_STATUS_RULES = listOf(
        HttpStatusRule(
            code = 403,
            statusPhrase = "403 forbidden",
            contextPhrase = "forbidden",
            label = "HTTP 403 Forbidden",
            barePhraseRegex = Regex("""\bforbidden\b"""),
        ),
        HttpStatusRule(
            code = 404,
            statusPhrase = "404 not found",
            contextPhrase = "not found",
            label = "HTTP 404 Not Found",
        ),
        HttpStatusRule(
            code = 401,
            statusPhrase = "401 unauthorized",
            contextPhrase = "unauthorized",
            label = "HTTP 401 Unauthorized",
            barePhraseRegex = Regex("""\bunauthorized\b"""),
        ),
        HttpStatusRule(
            code = 429,
            statusPhrase = "429 too many requests",
            contextPhrase = "too many requests",
            label = "HTTP 429 Rate Limited",
            extraPhrase = "rate limit",
            barePhraseRegex = Regex("""\btoo many requests\b"""),
        ),
        HttpStatusRule(
            code = 502,
            statusPhrase = "502 bad gateway",
            contextPhrase = "bad gateway",
            label = "HTTP 502 Bad Gateway",
            barePhraseRegex = Regex("""\bbad gateway\b"""),
        ),
        HttpStatusRule(
            code = 503,
            statusPhrase = "503 service unavailable",
            contextPhrase = "service unavailable",
            label = "HTTP 503 Service Unavailable",
            barePhraseRegex = Regex("""\bservice unavailable\b"""),
        ),
        HttpStatusRule(
            code = 500,
            statusPhrase = "500 internal server error",
            contextPhrase = "internal server error",
            label = "HTTP 500 Server Error",
            extraPhrase = "5xx server error",
            barePhraseRegex = Regex("""\binternal server error\b"""),
        ),
    )

    private val TLS_SSL_REGEX = Regex("""\b(?:tls|ssl)\b""")

    private fun isNetworkPrefix(normalizedPrefix: String): Boolean {
        if (normalizedPrefix in NETWORK_LOG_PREFIXES) return true
        return normalizedPrefix.startsWith("ffmpeg/http") ||
            normalizedPrefix.startsWith("stream/")
    }

    private fun matchesHttpStatus(lower: String, rule: HttpStatusRule): Boolean {
        if (lower.contains(rule.statusPhrase)) return true
        if (rule.extraPhrase != null && lower.contains(rule.extraPhrase)) return true
        if (rule.codeRegex.containsMatchIn(lower)) return true
        val hasHttpHeaderContext = lower.startsWith("http:") ||
            lower.startsWith("https:") ||
            lower.contains("http error") ||
            lower.contains("server returned")
        if (hasHttpHeaderContext && lower.contains(rule.contextPhrase)) return true
        if (rule.barePhraseRegex != null && rule.barePhraseRegex.containsMatchIn(lower)) return true
        return false
    }

    fun classify(prefix: String, text: String): MpvStreamLogClassification? {
        val p = prefix.trim().lowercase(Locale.US)
        val lower = text.trim().lowercase(Locale.US)
        if (lower.isEmpty()) return null

        if (lower.contains("dxgi_error_device_removed") || lower.contains("0x887a0005")) {
            return MpvStreamLogClassification(
                reason = "GPU Decoder Device Reset (Corrupted/Encrypted Bitstream)",
                isImmediateHardwareReset = true,
            )
        }
        if (lower.contains("cabac_init_idc overflow") || (lower.contains("slice type") && lower.contains("too large"))) {
            return MpvStreamLogClassification("Encrypted Stream Bitstream Error")
        }

        if (isNetworkPrefix(p)) {
            for (rule in HTTP_STATUS_RULES) {
                if (matchesHttpStatus(lower, rule)) {
                    return MpvStreamLogClassification(rule.label)
                }
            }
            when {
                lower.contains("timed out") || lower.contains("timeout") ->
                    return MpvStreamLogClassification("Connection Timed Out")
                lower.contains("certificate") || TLS_SSL_REGEX.containsMatchIn(lower) ->
                    return MpvStreamLogClassification("SSL/TLS Handshake Error")
                lower.contains("connection refused") ->
                    return MpvStreamLogClassification("Connection Refused")
                lower.contains("could not resolve") || lower.contains("name resolution") ->
                    return MpvStreamLogClassification("DNS / Host Resolution Failed")
            }
        }

        if (p in FORMAT_LOG_PREFIXES) {
            val isFormatFailure = lower.contains("invalid data") ||
                lower.contains("unsupported format") ||
                lower.contains("unsupported stream") ||
                lower.contains("unsupported protocol") ||
                lower.contains("protocol not found") ||
                (p != "ffmpeg" && lower.contains("unsupported"))
            if (isFormatFailure) {
                return MpvStreamLogClassification("Unsupported Stream Format")
            }
        }

        return null
    }
}
