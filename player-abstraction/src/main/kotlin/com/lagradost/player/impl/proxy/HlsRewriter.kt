package com.lagradost.player.impl.proxy

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

/**
 * Pure parsing and rewriting engine for HLS (M3U8) manifests.
 * Handles variant discovery, URL resolution, and tag transformation.
 */
object HlsRewriter {
    internal enum class PlaylistKind { MASTER, OPEN_MEDIA, FINISHED_MEDIA }

    internal fun classifyPlaylist(content: String): PlaylistKind {
        var finished = false
        for (line in content.lineSequence()) {
            val tag = line.trim()
            if (tag.startsWith("#EXT-X-STREAM-INF:")) return PlaylistKind.MASTER
            if (tag == "#EXT-X-ENDLIST" || tag == "#EXT-X-PLAYLIST-TYPE:VOD") finished = true
        }
        return if (finished) PlaylistKind.FINISHED_MEDIA else PlaylistKind.OPEN_MEDIA
    }

    internal data class RewriteResult(
        val content: String,
        val kind: PlaylistKind,
        val bestVariantUrl: String?,
        val audioTracks: List<ProxyTrack>,
        val subtitleTracks: List<ProxyTrack>,
        val videoTracks: List<ProxyTrack>,
    )

    private val BW_REGEX = Regex("""BANDWIDTH=(\d+)""")
    private val RES_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val URI_REGEX = Regex("""URI="([^"]+)"""")
    private val NAME_REGEX = Regex("""NAME="([^"]+)"""")
    private val LANG_REGEX = Regex("""LANGUAGE="([^"]+)"""")
    private val AUDIO_GROUP_REGEX = Regex("""AUDIO="([^"]+)"""")
    private val GROUP_ID_REGEX = Regex("""GROUP-ID="([^"]+)"""")

    /**
     * Resolves relative URLs against a base URL, preserving query parameters where appropriate.
     */
    fun resolveUrl(base: String, uri: String): String {
        val rawResolved = if (uri.startsWith("http://", ignoreCase = true) || uri.startsWith("https://", ignoreCase = true)) {
            uri
        } else {
            val baseUrl = base.toHttpUrlOrNull()
            if (baseUrl != null) {
                baseUrl.resolve(uri)?.toString()
            } else {
                try {
                    URI(base).resolve(uri).toString()
                } catch (e: Exception) {
                    if (base.contains("/")) {
                        base.substringBeforeLast('/') + "/" + uri
                    } else {
                        uri
                    }
                }
            }
        } ?: uri

        val baseQuery = base.substringAfter('?', "")
        if (baseQuery.isEmpty()) {
            return rawResolved
        }

        // Only inherit query parameters if hosts match (or if one couldn't be parsed as an HttpUrl)
        val baseHost = base.toHttpUrlOrNull()?.host
        val resolvedHost = rawResolved.toHttpUrlOrNull()?.host
        if (baseHost != null && resolvedHost != null && !baseHost.equals(resolvedHost, ignoreCase = true)) {
            return rawResolved
        }

        val baseParams = baseQuery.split("&").filter { it.isNotEmpty() }
        val existingQuery = rawResolved.substringAfter('?', "")
        val existingKeys = if (existingQuery.isEmpty()) emptySet() else existingQuery.split("&").map { it.substringBefore('=') }.toSet()

        val missingParams = baseParams.filter { param ->
            val key = param.substringBefore('=')
            key !in existingKeys
        }

        if (missingParams.isEmpty()) {
            return rawResolved
        }

        val separator = if (rawResolved.contains("?")) "&" else "?"
        return rawResolved + separator + missingParams.joinToString("&")
    }

    /**
     * Rewrites an M3U8 manifest (Master or Media) to route chunks/variants through [LocalStreamProxy].
     */
    fun rewriteM3u8(
        content: String,
        baseUrl: String,
        sessionId: String,
        tracksListener: ProxyTracksListener? = LocalStreamProxyState,
    ): String {
        val result = rewritePlaylist(content, baseUrl, sessionId)
        when (result.kind) {
            PlaylistKind.MASTER -> tracksListener?.onTracksDiscovered(
                result.audioTracks,
                result.subtitleTracks,
                result.videoTracks,
            )
            PlaylistKind.OPEN_MEDIA -> tracksListener?.onLiveStreamDetected(true)
            PlaylistKind.FINISHED_MEDIA -> tracksListener?.onLiveStreamDetected(false)
        }
        return result.content
    }

    /**
     * Side-effect-free HLS manifest rewrite. Callers decide whether to publish discovered
     * tracks or prefetch the winning variant.
     */
    internal fun rewritePlaylist(
        content: String,
        baseUrl: String,
        sessionId: String,
    ): RewriteResult {
        val lines = content.split("\n")
        val kind = classifyPlaylist(content)

        if (kind == PlaylistKind.MASTER) {
            val lazyAudios = mutableListOf<ProxyTrack>()
            val lazySubs = mutableListOf<ProxyTrack>()
            val lazyVideoTracks = mutableListOf<ProxyTrack>()

            // Pass 1: Find best video variant and its preferred audio group.
            var maxScore = -1L
            var bestVariantUrl: String? = null
            var bestVariantAudioGroup: String? = null
            var currentVariantLine: String? = null
            val audioCandidates = mutableListOf<Triple<String, String?, String>>() // uri, groupId, rawLine

            for (line in lines) {
                val trim = line.trim()
                if (trim.startsWith("#EXT-X-STREAM-INF")) {
                    currentVariantLine = trim
                } else if (currentVariantLine != null && !trim.startsWith("#")) {
                    val bwMatch = BW_REGEX.find(currentVariantLine)
                    val resMatch = RES_REGEX.find(currentVariantLine)
                    val bw = bwMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val width = resMatch?.groupValues?.get(1)?.toIntOrNull() ?: 0
                    val height = resMatch?.groupValues?.get(2)?.toIntOrNull() ?: 0
                    val effectiveRes = if (height > 0) height else width
                    val score = effectiveRes.toLong() * 1_000_000L + bw
                    if (score > maxScore) {
                        maxScore = score
                        bestVariantUrl = resolveUrl(baseUrl, trim)
                        bestVariantAudioGroup = AUDIO_GROUP_REGEX.find(currentVariantLine)?.groupValues?.get(1)
                    }
                    currentVariantLine = null
                } else if (trim.startsWith("#EXT-X-MEDIA:TYPE=AUDIO")) {
                    val uri = URI_REGEX.find(trim)?.groupValues?.get(1)
                    if (uri != null) {
                        val groupId = GROUP_ID_REGEX.find(trim)?.groupValues?.get(1)
                        audioCandidates.add(Triple(uri, groupId, trim))
                    }
                }
            }

            // Pick best audio rendition, preferring the winning video variant's GROUP-ID when present.
            val scopedAudios = bestVariantAudioGroup?.let { targetGroup ->
                audioCandidates.filter { it.second == targetGroup }.ifEmpty { audioCandidates }
            } ?: audioCandidates

            val bestAudioUrl: String? = scopedAudios.firstOrNull { (_, _, raw) ->
                val lang = LANG_REGEX.find(raw)?.groupValues?.get(1)?.lowercase() ?: ""
                val name = NAME_REGEX.find(raw)?.groupValues?.get(1)?.lowercase() ?: ""
                val isEnglish = lang.startsWith("en") || name.contains("english") || name.contains("eng")
                val isAudioDescription = name.contains("description") || name.contains("commentary")
                isEnglish && !isAudioDescription
            }?.first
                ?: scopedAudios.firstOrNull { (_, _, raw) -> raw.contains("DEFAULT=YES", ignoreCase = true) }?.first
                ?: scopedAudios.firstOrNull()?.first

            val bestAudioGroupId: String? = bestAudioUrl?.let { targetUri ->
                scopedAudios.firstOrNull { it.first == targetUri }?.second
            }

            // Pass 2: Reconstruct playlist keeping only best video variant, DEFAULT audio variant, and ALL subtitles as lazy
            val rewritten = buildString {
                var pendingVariantLine: String? = null

                for (line in lines) {
                    val trim = line.trim()
                    if (trim.isEmpty()) continue

                    if (trim.startsWith("#EXT-X-MEDIA:TYPE=SUBTITLES")) {
                        // Strip ALL subtitles — FFmpeg aggressively probes every single one at startup!
                        val name = NAME_REGEX.find(trim)?.groupValues?.get(1) ?: "Unknown Sub"
                        val lang = LANG_REGEX.find(trim)?.groupValues?.get(1) ?: "unk"
                        val uriMatch = URI_REGEX.find(trim)
                        if (uriMatch != null) {
                            val absolute = resolveUrl(baseUrl, uriMatch.groupValues[1])
                            val proxied = LocalStreamProxy.buildProxyUrl(sessionId, absolute) + "&flatvtt=true"
                            lazySubs.add(ProxyTrack(proxied, name, lang))
                        }
                        continue
                    }

                    if (trim.startsWith("#EXT-X-MEDIA:TYPE=AUDIO")) {
                        val name = NAME_REGEX.find(trim)?.groupValues?.get(1) ?: "Unknown Audio"
                        val lang = LANG_REGEX.find(trim)?.groupValues?.get(1) ?: "unk"
                        val uriMatch = URI_REGEX.find(trim)

                        if (uriMatch != null) {
                            val uri = uriMatch.groupValues[1]
                            val absolute = resolveUrl(baseUrl, uri)
                            val proxied = LocalStreamProxy.buildProxyUrl(sessionId, absolute)
                            lazyAudios.add(ProxyTrack(proxied, name, lang))

                            // ONLY emit the single best/matched audio rendition into the master M3U8.
                            // This prevents FFmpeg from sequentially downloading and probing 15-20 audio playlists
                            // over HTTP at startup, reducing startup probe time from ~8-10s down to ~250ms!
                            val audioGroup = GROUP_ID_REGEX.find(trim)?.groupValues?.get(1)
                            val matchesWinningAudio = uri == bestAudioUrl && (bestAudioGroupId == null || audioGroup == bestAudioGroupId)
                            if (matchesWinningAudio) {
                                var newLine = trim.replace(URI_REGEX) { "URI=\"$proxied\"" }
                                if (!newLine.contains("DEFAULT=YES", ignoreCase = true)) {
                                    newLine = newLine.replace(Regex("""DEFAULT=[^,]+"""), "DEFAULT=YES")
                                    if (!newLine.contains("DEFAULT=YES", ignoreCase = true)) {
                                        newLine = newLine.replace("#EXT-X-MEDIA:TYPE=AUDIO,", "#EXT-X-MEDIA:TYPE=AUDIO,DEFAULT=YES,")
                                    }
                                }
                                if (!newLine.contains("AUTOSELECT=YES", ignoreCase = true)) {
                                    newLine = newLine.replace(Regex("""AUTOSELECT=[^,]+"""), "AUTOSELECT=YES")
                                    if (!newLine.contains("AUTOSELECT=YES", ignoreCase = true)) {
                                        newLine = newLine.replace("#EXT-X-MEDIA:TYPE=AUDIO,", "#EXT-X-MEDIA:TYPE=AUDIO,AUTOSELECT=YES,")
                                    }
                                }
                                appendLine(newLine)
                            }
                        }
                        continue
                    }

                    if (trim.startsWith("#")) {
                        if (trim.contains("URI=\"")) {
                            val uriRegex = Regex("""URI="([^"]+)"""")
                            val newLine = trim.replace(uriRegex) { result ->
                                val uri = result.groupValues[1]
                                val absolute = resolveUrl(baseUrl, uri)
                                val proxied = LocalStreamProxy.buildProxyUrl(sessionId, absolute)
                                "URI=\"$proxied\""
                            }
                            appendLine(newLine)
                        } else {
                            if (trim.startsWith("#EXT-X-STREAM-INF")) {
                                pendingVariantLine = trim
                            } else {
                                appendLine(trim)
                            }
                        }
                    } else {
                        // URL line
                        if (pendingVariantLine != null) {
                            val absolute = resolveUrl(baseUrl, trim)
                            val proxied = LocalStreamProxy.buildProxyUrl(sessionId, absolute)

                            // Keep ALL variants in the proxy M3U8 so MPV can natively and seamlessly switch them!
                            appendLine(pendingVariantLine)
                            appendLine(proxied)

                            // Expose to Compose UI so we can use `hls-bitrate` property
                            val bwMatch = BW_REGEX.find(pendingVariantLine)
                            val resMatch = RES_REGEX.find(pendingVariantLine)
                            val width = resMatch?.groupValues?.get(1)?.toIntOrNull()
                            val height = resMatch?.groupValues?.get(2)?.toIntOrNull()
                            val res = when {
                                height != null -> "${height}p"
                                width != null -> "${width}p"
                                else -> null
                            }
                            val bw = bwMatch?.groupValues?.get(1)?.toIntOrNull()
                            val bwLabel = if (bw != null) " ${bw / 1000}kbps" else ""
                            val name = when {
                                res != null -> "$res$bwLabel"
                                bw != null -> "${bw / 1000}kbps"
                                else -> "Variant"
                            }
                            lazyVideoTracks.add(ProxyTrack(proxied, name, "eng", bw))
                        } else {
                            val absolute = resolveUrl(baseUrl, trim)
                            val proxied = LocalStreamProxy.buildProxyUrl(sessionId, absolute, "stream")
                            appendLine(proxied)
                        }
                        pendingVariantLine = null
                    }
                }
            }

            return RewriteResult(
                content = rewritten,
                kind = kind,
                bestVariantUrl = bestVariantUrl,
                audioTracks = lazyAudios,
                subtitleTracks = lazySubs,
                videoTracks = lazyVideoTracks,
            )
        }

        // Process media (non-master) HLS playlists containing TS chunks.
        val rewritten = buildString {
            for (line in lines) {
                val trim = line.trim()
                if (trim.isEmpty()) continue

                if (trim.startsWith("#")) {
                    if (trim.contains("URI=\"")) {
                        val uriRegex = Regex("""URI="([^"]+)"""")
                        val newLine = trim.replace(uriRegex) { result ->
                            val uri = result.groupValues[1]
                            val absolute = resolveUrl(baseUrl, uri)
                            val proxied = LocalStreamProxy.buildProxyUrl(sessionId, absolute)
                            "URI=\"$proxied\""
                        }
                        appendLine(newLine)
                    } else {
                        appendLine(trim)
                    }
                } else {
                    val absolute = resolveUrl(baseUrl, trim)
                    // Proxy video/audio segments through OkHttp with format extension hint
                    // so FFmpeg's av_match_ext matches mpegts immediately without probing.
                    val extHint = when {
                        absolute.contains(".m4s", ignoreCase = true) || absolute.contains(".mp4", ignoreCase = true) -> "&_ext=.m4s"
                        absolute.contains(".aac", ignoreCase = true) -> "&_ext=.aac"
                        else -> "&_ext=.ts"
                    }
                    val proxied = if (LocalStreamProxy.hasInterceptor(sessionId)) {
                        LocalStreamProxy.buildProxyUrl(sessionId, absolute) + extHint
                    } else {
                        absolute
                    }
                    appendLine(proxied)
                }
            }

            val hasEndList = lines.any { it.trim() == "#EXT-X-ENDLIST" }
            val isLiveStream = kind == PlaylistKind.OPEN_MEDIA

            // Guarantee #EXT-X-ENDLIST for VOD episodes/movies so MPV knows the exact duration and enables full seeking
            if (!hasEndList && !isLiveStream) {
                appendLine("#EXT-X-ENDLIST")
            }
        }
        return RewriteResult(
            content = rewritten,
            kind = kind,
            bestVariantUrl = null,
            audioTracks = emptyList(),
            subtitleTracks = emptyList(),
            videoTracks = emptyList(),
        )
    }
}
