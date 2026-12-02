package com.lagradost.cloudstream3.desktop.player

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.player.impl.proxy.LocalStreamProxyState
import com.sun.jna.Pointer
import java.net.URI

/**
 * Manages extraction, disambiguation, language matching, and state updates
 * for native MPV audio, video, and subtitle tracks and chapters.
 */
internal class MpvTrackManager(
    private val playerState: PlayerState?,
    private val libProvider: () -> MpvLibrary? = { MpvLibrary.instanceOrNull },
    private val statsJsonEmitter: (String) -> Unit = { json -> NativePlayerBridge.safePostMessage(json) },
) {
    companion object {
        private val statsObjectMapper = jacksonObjectMapper()

        internal fun sanitizeStreamProtocol(rawPath: String?): String? {
            val trimmed = rawPath?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed == "N/A") return null
            if (!trimmed.contains("://")) return "Local File"
            return try {
                val uri = URI(trimmed)
                val scheme = uri.scheme?.lowercase().orEmpty()
                val host = uri.host?.lowercase().orEmpty()
                when {
                    scheme == "file" -> "Local File"
                    host == "127.0.0.1" || host == "localhost" || host == "::1" -> "Local Proxy"
                    scheme.isNotEmpty() && host.isNotEmpty() -> "${scheme.uppercase()} · $host"
                    scheme.isNotEmpty() -> scheme.uppercase()
                    else -> null
                }
            } catch (_: Throwable) {
                trimmed.substringBefore("://").takeIf { it.isNotBlank() }?.uppercase()
            }
        }
    }
    private val lib: MpvLibrary? by lazy(libProvider)

    var hasAutoSwitchedAudio = false
    var hasAutoSwitchedSub = false

    fun reset() {
        hasAutoSwitchedAudio = false
        hasAutoSwitchedSub = false
    }

    fun pollTracksAndChapters(h: Pointer) {
        val trackCountStr = MpvLibrary.getPropertyString(h, "track-list/count")
        val trackCount = trackCountStr?.toIntOrNull() ?: 0

        val audioTracks = mutableListOf<PlayerState.VideoTrack>()
        val subTracks = mutableListOf<PlayerState.VideoTrack>()
        val videoTracks = mutableListOf<PlayerState.VideoTrack>()
        val audioSearchInfo = mutableListOf<Triple<Int, Boolean, String>>()
        val subSearchInfo = mutableListOf<Triple<Int, Boolean, String>>()

        for (i in 0 until trackCount) {
            val id = MpvLibrary.getPropertyString(h, "track-list/$i/id")?.toIntOrNull() ?: continue
            val type = MpvLibrary.getPropertyString(h, "track-list/$i/type") ?: continue
            val lang = MpvLibrary.getPropertyString(h, "track-list/$i/lang")
            val title = MpvLibrary.getPropertyString(h, "track-list/$i/title")
            val codec = MpvLibrary.getPropertyString(h, "track-list/$i/codec")
            val isForced = MpvLibrary.getPropertyString(h, "track-list/$i/forced") == "yes"
            val isDefault = MpvLibrary.getPropertyString(h, "track-list/$i/default") == "yes"
            val isOriginal = MpvLibrary.getPropertyString(h, "track-list/$i/original") == "yes"
            val isExternal = MpvLibrary.getPropertyString(h, "track-list/$i/external") == "yes"
            val channels = MpvLibrary.getPropertyString(h, "track-list/$i/audio-channels")
                ?: MpvLibrary.getPropertyString(h, "track-list/$i/demux-channel-count")
            val selected = MpvLibrary.getPropertyString(h, "track-list/$i/selected") == "yes"

            val name = cleanTrackDisplayName(
                type = type,
                id = id,
                rawTitle = title,
                rawLang = lang,
                codec = codec,
                isForced = isForced,
                isDefault = isDefault,
                isExternal = isExternal,
                channels = channels,
            )
            if (type == "audio") {
                audioTracks.add(PlayerState.VideoTrack(id, name, selected))
                audioSearchInfo.add(Triple(id, selected, "${lang.orEmpty()} ${title.orEmpty()} $name ${if (isOriginal) "original" else ""}"))
            } else if (type == "sub") {
                subTracks.add(PlayerState.VideoTrack(id, name, selected))
                subSearchInfo.add(Triple(id, selected, "${lang.orEmpty()} ${title.orEmpty()} $name"))
            } else if (type == "video") {
                val res = MpvLibrary.getPropertyString(h, "track-list/$i/demux-h") ?: ""
                val fpsVal = MpvLibrary.getPropertyString(h, "track-list/$i/demux-fps")?.toDoubleOrNull() ?: 0.0
                val finalName = if (res.isNotEmpty()) {
                    if (fpsVal > 30.0) "${res}p ${fpsVal.toInt()}fps" else "${res}p"
                } else {
                    name
                }
                videoTracks.add(PlayerState.VideoTrack(id, finalName, selected))
            }
        }

        // Disambiguate duplicate names
        val subNameCounts = subTracks.groupingBy { it.name }.eachCount()
        val subDupTracker = mutableMapOf<String, Int>()
        val disambiguatedSubTracks = subTracks.map { track ->
            if ((subNameCounts[track.name] ?: 0) > 1) {
                val idx = (subDupTracker[track.name] ?: 0) + 1
                subDupTracker[track.name] = idx
                track.copy(name = "${track.name} #$idx")
            } else {
                track
            }
        }

        val audioNameCounts = audioTracks.groupingBy { it.name }.eachCount()
        val audioDupTracker = mutableMapOf<String, Int>()
        val disambiguatedAudioTracks = audioTracks.map { track ->
            if ((audioNameCounts[track.name] ?: 0) > 1) {
                val idx = (audioDupTracker[track.name] ?: 0) + 1
                audioDupTracker[track.name] = idx
                track.copy(name = "${track.name} #$idx")
            } else {
                track
            }
        }

        playerState?._audioTracks?.value = disambiguatedAudioTracks
        playerState?._subtitleTracks?.value = disambiguatedSubTracks
        playerState?._videoTracks?.value = videoTracks

        val vFormat = MpvLibrary.getPropertyString(h, "video-format")
        val hasVideo = videoTracks.isNotEmpty() || (vFormat?.isNotBlank() == true && !vFormat.equals("none", ignoreCase = true))
        val isAudioOnly = trackCount > 0 && !hasVideo
        if (isAudioOnly) {
            playerState?._isAudioOnlyStream?.value = true
        } else if (trackCount > 0 && hasVideo) {
            playerState?._isAudioOnlyStream?.value = false
        }

        // Auto audio track selection based on priority
        if (!hasAutoSwitchedAudio && audioSearchInfo.isNotEmpty()) {
            val candidateLangs = LanguagePriorityHelper.getOrderedAudioLanguages()
            for (langCode in candidateLangs) {
                val target = audioSearchInfo.firstOrNull { (_, _, meta) ->
                    LanguageMatcher.matchesAudioTrack(null, null, meta, langCode)
                }
                if (target != null) {
                    if (!target.second) {
                        AppLogger.i("DesktopMpvEngine", "Auto-switching audio track to id=${target.first} for priority lang=$langCode")
                        lib?.mpv_set_property_string(h, "aid", target.first.toString())
                    }
                    hasAutoSwitchedAudio = true
                    break
                }
            }
        }

        // Auto subtitle track selection based on priority
        val subEnabled = DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SUB_ENABLED)
            ?: (DesktopDataStore.getKey<String>(PlayerConfig.PREF_PREFERRED_SUB_LANG) != "off")

        if (!subEnabled) {
            if (!hasAutoSwitchedSub) {
                val currentSid = MpvLibrary.getPropertyString(h, "sid")
                if (currentSid != null && currentSid != "no") {
                    lib?.mpv_set_property_string(h, "sid", "no")
                }
                hasAutoSwitchedSub = true
            }
        } else if (!hasAutoSwitchedSub && !(playerState?.hasUserManuallyChangedSub ?: false) && subSearchInfo.isNotEmpty()) {
            val candidateLangs = LanguagePriorityHelper.getOrderedSubtitleLanguages()
            for (langCode in candidateLangs) {
                val target = subSearchInfo.firstOrNull { (_, _, meta) ->
                    LanguageMatcher.matchesSubtitleTrack(null, null, meta, langCode)
                }
                if (target != null) {
                    if (!target.second) {
                        AppLogger.i("DesktopMpvEngine", "Auto-switching subtitle track to id=${target.first} for priority lang=$langCode")
                        lib?.mpv_set_property_string(h, "sid", target.first.toString())
                        lib?.mpv_set_property_string(h, "sub-visibility", "yes")
                    }
                    hasAutoSwitchedSub = true
                    break
                }
            }
        }

        // Lazy audio track fallback
        val lazyAudios = LocalStreamProxyState.lazyAudioTracks.value
        if (trackCount > 0 && audioTracks.isEmpty() && lazyAudios.isNotEmpty()) {
            val currentActiveUrl = playerState?.activeLazyAudioTrackUrl?.value
            val targetTrack = if (currentActiveUrl != null) {
                lazyAudios.find { it.url == currentActiveUrl } ?: lazyAudios.first()
            } else {
                val candidateLangs = LanguagePriorityHelper.getOrderedAudioLanguages()
                val matchedAudio = candidateLangs.firstNotNullOfOrNull { candidateCode ->
                    val keywords = LanguageMatcher.getKeywordsForCode(candidateCode)
                    lazyAudios.firstOrNull { audio ->
                        val combined = "${audio.language} ${audio.name}".lowercase()
                        keywords.any { kw -> combined.contains(kw) }
                    }
                }
                matchedAudio ?: lazyAudios.first()
            }
            AppLogger.i("DesktopMpvEngine", "Auto-attaching audio track: ${targetTrack.name}")
            playerState?.loadLazyAudioTrack(PlayerState.LazyTrack(targetTrack.url, targetTrack.name, targetTrack.language, targetTrack.bitrate))
        }

        val w = MpvLibrary.getPropertyString(h, "width") ?: "0"
        val hw = MpvLibrary.getPropertyString(h, "height") ?: "0"
        if (w != "0" && hw != "0") {
            playerState?._resolution?.value = "${w}x$hw"
        }

        val fs = MpvLibrary.getPropertyString(h, "file-size")?.toLongOrNull() ?: 0L
        if (fs > 0L) {
            playerState?._fileSize?.value = fs
        }

        // Poll Chapters
        val chapterCount = MpvLibrary.getPropertyString(h, "chapter-list/count")?.toIntOrNull() ?: 0
        if (chapterCount > 0) {
            val chapters = mutableListOf<PlayerState.Chapter>()
            for (c in 0 until chapterCount) {
                val chTitle = MpvLibrary.getPropertyString(h, "chapter-list/$c/title") ?: "Chapter ${c + 1}"
                val chTime = MpvLibrary.getPropertyString(h, "chapter-list/$c/time")?.toDoubleOrNull() ?: 0.0
                chapters.add(PlayerState.Chapter(index = c, title = chTitle, timeMs = (chTime * 1000).toLong()))
            }
            playerState?.updateChaptersFromPlayer(chapters)
            val currentChapter = MpvLibrary.getPropertyString(h, "chapter")?.toIntOrNull() ?: -1
            playerState?._currentChapterIndex?.value = currentChapter
        } else {
            playerState?.updateChaptersFromPlayer(emptyList())
            playerState?._currentChapterIndex?.value = -1
        }
    }

    fun pollVideoStats(h: Pointer, ps: PlayerState) {
        if (!ps._showStats.value) return
        val vCodec = MpvLibrary.getPropertyString(h, "video-codec")
        val aCodec = MpvLibrary.getPropertyString(h, "audio-codec")
        val hwdec = MpvLibrary.getPropertyString(h, "hwdec-current")
        val voDrop = MpvLibrary.getPropertyString(h, "vo-drop-frame-count")?.toLongOrNull() ?: 0L
        val decDrop = MpvLibrary.getPropertyString(h, "decoder-frame-drop-count")?.toLongOrNull()
            ?: MpvLibrary.getPropertyString(h, "frame-drop-count")?.toLongOrNull()
            ?: 0L
        val containerFps = MpvLibrary.getPropertyString(h, "container-fps")?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
        val vfFps = MpvLibrary.getPropertyString(h, "estimated-vf-fps")?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
        val displayFps = MpvLibrary.getPropertyString(h, "display-fps")?.replace(',', '.')?.toDoubleOrNull() ?: 0.0
        val w = MpvLibrary.getPropertyString(h, "video-params/w")?.toIntOrNull()
            ?: MpvLibrary.getPropertyString(h, "width")?.toIntOrNull()
            ?: 0
        val hw = MpvLibrary.getPropertyString(h, "video-params/h")?.toIntOrNull()
            ?: MpvLibrary.getPropertyString(h, "height")?.toIntOrNull()
            ?: 0
        val scaledW = MpvLibrary.getPropertyString(h, "video-out-params/dw")?.replace(',', '.')?.toDoubleOrNull()?.toInt()
            ?: MpvLibrary.getPropertyString(h, "dwidth")?.toIntOrNull()
            ?: MpvLibrary.getPropertyString(h, "osd-width")?.toIntOrNull()
            ?: 0
        val scaledH = MpvLibrary.getPropertyString(h, "video-out-params/dh")?.replace(',', '.')?.toDoubleOrNull()?.toInt()
            ?: MpvLibrary.getPropertyString(h, "dheight")?.toIntOrNull()
            ?: MpvLibrary.getPropertyString(h, "osd-height")?.toIntOrNull()
            ?: 0
        val vBitrate = MpvLibrary.getPropertyString(h, "video-bitrate")?.replace(',', '.')?.toDoubleOrNull()?.toLong() ?: 0L
        val aBitrate = MpvLibrary.getPropertyString(h, "audio-bitrate")?.replace(',', '.')?.toDoubleOrNull()?.toLong() ?: 0L
        val fileSize = MpvLibrary.getPropertyString(h, "file-size")?.toLongOrNull() ?: ps._fileSize.value

        ps._videoCodec.value = vCodec ?: "Unknown"
        ps._audioCodec.value = aCodec ?: "Unknown"
        ps._hwdecCurrent.value = hwdec ?: "Unknown"
        ps._droppedFrames.value = decDrop + voDrop
        ps._fps.value = if (vfFps > 0.0) vfFps else containerFps
        ps._resolution.value = "${w}x$hw"
        ps._videoBitrate.value = vBitrate
        ps._audioBitrate.value = aBitrate
        if (fileSize > 0L) {
            ps._fileSize.value = fileSize
        }

        val sid = MpvLibrary.getPropertyString(h, "sid")
        val hasActiveSub = !sid.isNullOrBlank() && sid != "no"
        val activeShader = ps._activeShader.value.takeIf { it.isNotBlank() && it != "None" }
            ?: MpvLibrary.getPropertyString(h, "glsl-shaders")?.takeIf { it.isNotBlank() }

        val payload = NerdStatsUpdatePayload(
            fileFormat = MpvLibrary.getPropertyString(h, "file-format"),
            fileSizeBytes = fileSize,
            streamProtocol = sanitizeStreamProtocol(MpvLibrary.getPropertyString(h, "path")),
            demuxerCacheDurationSec = MpvLibrary.getPropertyString(h, "demuxer-cache-duration")?.replace(',', '.')?.toDoubleOrNull(),
            demuxerCacheBytes = MpvLibrary.getPropertyString(h, "demuxer-cache-state/fw-bytes")?.toLongOrNull(),
            cacheSpeedBytesPerSec = MpvLibrary.getPropertyString(h, "cache-speed")?.replace(',', '.')?.toDoubleOrNull(),
            pausedForCache = MpvLibrary.getPropertyString(h, "paused-for-cache") == "yes",
            playbackSpeed = MpvLibrary.getPropertyString(h, "speed")?.replace(',', '.')?.toDoubleOrNull() ?: 1.0,
            videoCodec = vCodec,
            videoFormat = MpvLibrary.getPropertyString(h, "video-format"),
            pixelFormat = MpvLibrary.getPropertyString(h, "video-params/pixelformat"),
            videoWidth = w,
            videoHeight = hw,
            scaledWidth = scaledW,
            scaledHeight = scaledH,
            aspectName = MpvLibrary.getPropertyString(h, "video-params/aspect-name"),
            containerFps = containerFps,
            vfFps = vfFps,
            displayFps = displayFps,
            decoderDroppedFrames = decDrop,
            voDroppedFrames = voDrop,
            videoBitrateBps = vBitrate,
            hwdec = hwdec,
            currentVo = MpvLibrary.getPropertyString(h, "current-vo"),
            gpuApi = MpvLibrary.getPropertyString(h, "gpu-api"),
            colorMatrix = MpvLibrary.getPropertyString(h, "video-params/colormatrix"),
            colorPrimaries = MpvLibrary.getPropertyString(h, "video-params/primaries"),
            colorGamma = MpvLibrary.getPropertyString(h, "video-params/gamma"),
            colorLevels = MpvLibrary.getPropertyString(h, "video-params/colorlevels"),
            videoSync = MpvLibrary.getPropertyString(h, "video-sync"),
            interpolation = MpvLibrary.getPropertyString(h, "interpolation") == "yes",
            deband = MpvLibrary.getPropertyString(h, "deband") == "yes",
            activeShader = activeShader,
            audioCodec = aCodec,
            audioChannels = MpvLibrary.getPropertyString(h, "audio-params/channels")
                ?: MpvLibrary.getPropertyString(h, "audio-out-params/channels"),
            audioChannelCount = MpvLibrary.getPropertyString(h, "audio-params/channel-count")?.toIntOrNull()
                ?: MpvLibrary.getPropertyString(h, "audio-out-params/channel-count")?.toIntOrNull()
                ?: 0,
            audioOutChannels = MpvLibrary.getPropertyString(h, "audio-out-params/channels"),
            audioSampleRateHz = MpvLibrary.getPropertyString(h, "audio-params/samplerate")?.toIntOrNull()
                ?: MpvLibrary.getPropertyString(h, "audio-out-params/samplerate")?.toIntOrNull()
                ?: 0,
            audioFormat = MpvLibrary.getPropertyString(h, "audio-params/format"),
            audioBitrateBps = aBitrate,
            currentAo = MpvLibrary.getPropertyString(h, "current-ao"),
            avSyncSec = MpvLibrary.getPropertyString(h, "avsync")?.replace(',', '.')?.toDoubleOrNull() ?: 0.0,
            audioDelaySec = MpvLibrary.getPropertyString(h, "audio-delay")?.replace(',', '.')?.toDoubleOrNull() ?: 0.0,
            subCodec = if (hasActiveSub) MpvLibrary.getPropertyString(h, "current-tracks/sub/codec") else null,
            subDelaySec = if (hasActiveSub) (MpvLibrary.getPropertyString(h, "sub-delay")?.replace(',', '.')?.toDoubleOrNull() ?: 0.0) else 0.0,
        )

        runCatching {
            statsJsonEmitter(statsObjectMapper.writeValueAsString(payload))
        }
    }
}
