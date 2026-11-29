package com.lagradost.cloudstream3.desktop.utils

import com.lagradost.cloudstream3.AnimeLoadResponse
import com.lagradost.cloudstream3.Episode
import com.lagradost.cloudstream3.LoadResponse
import com.lagradost.cloudstream3.TvSeriesLoadResponse
import com.lagradost.cloudstream3.utils.ExtractorLink
import java.net.URI
import java.util.Locale

/**
 * Filters unplayable archive downloads (e.g. .zip/.rar/.7z packs) and multi-episode season
 * pack entries so they cannot pollute episode lists, auto-play queues, or tracker sync counts.
 */
object ArchivePackFilter {

    private val URL_REGEX = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)

    private val ARCHIVE_PATH_EXTENSION_REGEX = Regex(
        """(?i)\.(?:zip|rar|7z|tar(?:\.gz|\.bz2)?|tgz|iso)(?:$|[?&#])""",
    )

    private val ARCHIVE_TEXT_EXTENSION_REGEX = Regex(
        """(?i)(?:^|[\s/\\(\[\"'=;,])[^\s/\\"'()\[\]]+\.(?:zip|rar|7z|tar(?:\.gz|\.bz2)?|tgz|iso)(?=$|[\s\]\)\"'&?,;])""",
    )

    private val EXPLICIT_ARCHIVE_TAG_REGEX = Regex(
        """(?i)(?:\[\s*(?:zip|rar|7z|archive|batch|season\s*pack)\s*\]|\(\s*(?:zip|rar|7z|archive|batch|season\s*pack)\s*\)|\b(?:zip|rar|7z)\s*(?:file|pack|batch|archive|download|link)s?\b|\b(?:complete|full|all[\s._-]*episodes?)[\s._-]*(?:season[\s._-]*(?:\d+[\s._-]*)?)?(?:zip|rar|7z|pack|batch)\b|\bseason[\s._-]*(?:\d+[\s._-]*)?(?:zip|rar|7z|pack|batch)\b|(?:480p|540p|720p|1080p|1440p|2160p|4k|uhd|web-?dl|webrip|blu-?ray|x264|x265|hevc)[\s._\-–|•/]+(?:zip|rar|7z)(?=$|[\s\-–|•\]\)])|[-–|•/]\s*(?:zip|rar|7z)(?=$|[\s\-–|•\]\)]))""",
    )

    private val SEASON_MARKER_REGEX = Regex(
        """(?i)(?:^|[\s._\-\[(|])(?:S\d{1,2}(?:[\s._-]*[-–][\s._-]*S?\d{1,2})?|Season[\s._-]?\d{1,2})(?=$|[\s._\-\])|,])""",
    )

    private val RELEASE_TECH_TAG_REGEX = Regex(
        """(?i)(?:^|[\s._\-\[(|])(?:480p|540p|720p|1080p|1440p|2160p|4k|uhd|web-?dl|webrip|blu-?ray|bdrip|brrip|hdrip|dvdrip|x264|x265|h\.?264|h\.?265|hevc|av1|ddp?\d|aac\d|atmos)(?=$|[\s._\-\])|,])""",
    )

    private val SINGLE_EPISODE_TOKEN_REGEX = Regex(
        """(?i)(?:^|[\s._\-\[(|])(?:S\d{1,2}[\s._-]?E\d{1,4}|\d{1,2}x\d{1,4}|Ep?[\s._-]?\d{1,4}|Episode[\s._-]?\d{1,4})(?=$|[\s._\-\])|,])""",
    )

    private val ANIME_TRAILING_EP_NUMBER_REGEX = Regex(
        """(?i)(?:\s[-–]\s|\s\[)(\d{1,4})(?:v\d)?(?=$|[\s\])\[])""",
    )

    private val EPISODE_RANGE_REGEX = Regex(
        """(?i)(?:^|[\s._\-\[(|])(?:E(?:p(?:isode)?)?s?[\s._-]?)?(\d{1,3})\s*[-–~]\s*(?:E(?:p(?:isode)?)?s?[\s._-]?)?(\d{1,3})(?=$|[\s._\-\])|,])""",
    )

    fun isArchiveOrSeasonPackEpisode(ep: Episode): Boolean {
        if (containsArchiveReference(ep.data)) return true
        if (containsArchiveReference(ep.name)) return true
        if (containsArchiveReference(ep.description)) return true
        if (hasExplicitArchiveOrPackTag(ep.name)) return true
        if (hasExplicitArchiveOrPackTag(ep.description)) return true
        if (isSceneSeasonPackName(ep.name)) return true
        if (hasMultiEpisodePackRange(ep.name)) return true
        return false
    }

    fun filterPlayableEpisodes(episodes: List<Episode>): List<Episode> {
        if (episodes.isEmpty()) return episodes
        return episodes.filterNot(::isArchiveOrSeasonPackEpisode)
    }

    fun sanitizeLoadResponse(response: LoadResponse): LoadResponse {
        when (response) {
            is TvSeriesLoadResponse -> {
                val filtered = filterPlayableEpisodes(response.episodes)
                if (filtered.size != response.episodes.size) {
                    response.episodes = filtered.toMutableList()
                }
            }
            is AnimeLoadResponse -> {
                val changed = response.episodes.values.any { eps ->
                    eps.any(::isArchiveOrSeasonPackEpisode)
                }
                if (changed) {
                    response.episodes = response.episodes.mapValues { (_, eps) ->
                        filterPlayableEpisodes(eps)
                    }.toMutableMap()
                }
            }
        }
        return response
    }

    fun isArchiveLink(link: ExtractorLink): Boolean {
        if (containsArchiveUrlPath(link.url)) return true
        val cleanedUrl = link.url.trim().substringBefore("|")
        if (containsArchiveReference(cleanedUrl)) return true
        if (hasArchiveFileOrTagInText(link.name)) return true
        return false
    }

    internal fun containsArchiveReference(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        val unescaped = raw.replace("\\/", "/")

        val matchedUrlRanges = mutableListOf<IntRange>()
        for (match in URL_REGEX.findAll(unescaped)) {
            val candidateUrl = match.value.trimEnd('"', '\'', ',', ')', ']')
            if (containsArchiveUrlPath(candidateUrl)) return true
            matchedUrlRanges.add(match.range)
        }

        val textWithoutUrls = if (matchedUrlRanges.isEmpty()) {
            unescaped
        } else {
            buildString(unescaped.length) {
                var cursor = 0
                for (range in matchedUrlRanges) {
                    if (cursor < range.first) append(unescaped, cursor, range.first)
                    append(' ')
                    cursor = range.last + 1
                }
                if (cursor < unescaped.length) append(unescaped, cursor, unescaped.length)
            }
        }

        return ARCHIVE_TEXT_EXTENSION_REGEX.containsMatchIn(textWithoutUrls)
    }

    private fun containsArchiveUrlPath(rawUrl: String): Boolean {
        val trimmed = rawUrl.trim().substringBefore("|")
        if (trimmed.isBlank()) return false

        val normalized = if (trimmed.contains("://")) {
            trimmed
        } else if (!trimmed.contains(" ") && trimmed.contains(".")) {
            return ARCHIVE_PATH_EXTENSION_REGEX.containsMatchIn(trimmed.substringBefore("?").substringBefore("#"))
        } else {
            return false
        }

        val uri = runCatching { URI(normalized) }.getOrNull() ?: return false
        val path = uri.path.orEmpty()
        if (path.isNotBlank() && ARCHIVE_PATH_EXTENSION_REGEX.containsMatchIn(path)) {
            return true
        }
        val query = uri.rawQuery.orEmpty()
        if (query.isNotBlank()) {
            val queryValues = query.split('&').mapNotNull { param ->
                val eq = param.indexOf('=')
                if (eq >= 0) param.substring(eq + 1) else null
            }
            if (queryValues.any { v ->
                    val decoded = runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)
                    ARCHIVE_TEXT_EXTENSION_REGEX.containsMatchIn(decoded)
                }
            ) {
                return true
            }
        }
        return false
    }

    private fun hasArchiveFileOrTagInText(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        if (ARCHIVE_TEXT_EXTENSION_REGEX.containsMatchIn(text)) return true
        return Regex("""(?i)(?:\[\s*(?:zip|rar|7z|archive)\s*\]|\(\s*(?:zip|rar|7z|archive)\s*\))""").containsMatchIn(text)
    }

    private fun hasExplicitArchiveOrPackTag(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return EXPLICIT_ARCHIVE_TAG_REGEX.containsMatchIn(text)
    }

    private fun isSceneSeasonPackName(name: String?): Boolean {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isBlank()) return false
        if (!SEASON_MARKER_REGEX.containsMatchIn(trimmed)) return false
        if (!RELEASE_TECH_TAG_REGEX.containsMatchIn(trimmed)) return false
        if (SINGLE_EPISODE_TOKEN_REGEX.containsMatchIn(trimmed)) return false

        val hasAnimeEpNum = ANIME_TRAILING_EP_NUMBER_REGEX.findAll(trimmed).any { match ->
            val num = match.groupValues[1].toIntOrNull()
            // Avoid mistaking release years like 2022 or quality 1080/720 for episode numbers
            num != null && num !in setOf(480, 540, 720, 1080, 1440, 2160) && num !in 1900..2099
        }
        return !hasAnimeEpNum
    }

    private fun hasMultiEpisodePackRange(name: String?): Boolean {
        val trimmed = name?.trim().orEmpty()
        if (trimmed.isBlank()) return false
        val hasPackOrReleaseContext = RELEASE_TECH_TAG_REGEX.containsMatchIn(trimmed) ||
            trimmed.contains("batch", ignoreCase = true) ||
            trimmed.contains("pack", ignoreCase = true) ||
            trimmed.lowercase(Locale.US).let { it.contains("all episodes") || it.contains("complete") }
        if (!hasPackOrReleaseContext) return false

        return EPISODE_RANGE_REGEX.findAll(trimmed).any { match ->
            val start = match.groupValues[1].toIntOrNull() ?: return@any false
            val end = match.groupValues[2].toIntOrNull() ?: return@any false
            // Allow double-length 2-part episodes (e.g. E01-E02), block 3+ episode range packs
            end > start && (end - start) >= 2 && start in 1..200 && end <= 2000
        }
    }
}
