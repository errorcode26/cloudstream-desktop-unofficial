package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager
import com.lagradost.cloudstream3.desktop.stremio.ManagedStremioAddon
import com.lagradost.cloudstream3.desktop.stremio.StremioAddonManager
import com.lagradost.cloudstream3.desktop.torrent.DesktopTorrentEngine
import com.lagradost.cloudstream3.desktop.ui.badges.BadgeManager
import com.lagradost.cloudstream3.desktop.ui.badges.StreamTechTagExtractor
import com.lagradost.cloudstream3.desktop.ui.screens.links.extractCleanServer
import com.lagradost.cloudstream3.desktop.utils.ImageUtils
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import java.util.Locale

internal class PlayerSourcePayloadCache {
    private var cached: CachedSources? = null
    private var cachedFailures: List<FailedLinkPayload> = emptyList()

    fun sourceRows(links: List<ExtractorLink>, providerName: String?, badgeStyle: String): List<LinkPayload> {
        if (links.isEmpty()) {
            cached = null
            return emptyList()
        }
        val icons = DesktopRepositoryManager.remotePluginIcons.value
        val addons = StremioAddonManager.addons.value
        val previous = cached
        if (previous != null &&
            previous.providerName == providerName && previous.badgeStyle == badgeStyle &&
            previous.icons === icons && previous.addons === addons &&
            previous.inputs.size == links.size && links.indices.all { previous.inputs[it].matches(links[it]) } &&
            previous.logoUris.all { (url, uri) -> resolveLogoUri(url) == uri }
        ) {
            return previous.rows
        }

        val fallbackLogo = DesktopRepositoryManager.getPluginIcon(providerName)
        val logosBySource = HashMap<String, String?>()
        val logoUris = HashMap<String, String>()
        val tagsByName = HashMap<String, List<TechTagPayload>>()
        val badgeUris = HashMap<String, String?>()
        val inputs = links.map(::SourceInput)
        val rows = inputs.mapIndexed { index, input ->
            val target = input.source.trim().ifBlank { extractCleanServer(input.name, "").ifBlank { providerName.orEmpty() } }
            val rawLogo = target.takeIf(String::isNotBlank)?.let {
                logosBySource.getOrPut(it) {
                    DesktopRepositoryManager.getPluginIcon(it)
                        ?: addons.firstOrNull { addon ->
                            addon.name.equals(it, ignoreCase = true) ||
                                it.contains(addon.name, ignoreCase = true) ||
                                addon.name.contains(it, ignoreCase = true)
                        }?.logoUrl
                        ?: fallbackLogo
                }
            }
            val tags = tagsByName.getOrPut(input.name) {
                StreamTechTagExtractor.extract(input.name).map { tag ->
                    TechTagPayload(
                        text = tag.text,
                        type = tag.type.name.lowercase(Locale.ROOT),
                        badgeFile = tag.badgeFile,
                        badgeUrl = tag.badgeFile?.let { file ->
                            badgeUris.getOrPut(file) { BadgeManager.getBadgeUri(file, badgeStyle) }
                        },
                    )
                }
            }
            LinkPayload(
                index = index,
                name = input.name,
                quality = input.quality,
                isM3u8 = input.type == ExtractorLinkType.M3U8,
                isDash = input.type == ExtractorLinkType.DASH,
                url = input.url,
                isTorrent = DesktopTorrentEngine.isTorrentLink(links[index]),
                source = input.source,
                size = declaredSize(input.name),
                logoUrl = rawLogo?.takeIf(String::isNotBlank)?.let { logoUris.getOrPut(it) { resolveLogoUri(it) } },
                techTags = tags,
            )
        }
        cached = CachedSources(providerName, badgeStyle, icons, addons, inputs, logoUris, rows)
        return rows
    }

    fun failures(rows: List<LinkPayload>, failedLinks: Map<Int, String>): List<FailedLinkPayload> {
        var position = 0
        if (cachedFailures.size == failedLinks.size && failedLinks.all { (index, reason) ->
                val previous = cachedFailures[position++]
                previous.index == index && previous.reason == reason && previous.url == rows.getOrNull(index)?.url
            }
        ) {
            return cachedFailures
        }
        return failedLinks.map { (index, reason) ->
            FailedLinkPayload(index, reason, rows.getOrNull(index)?.url)
        }.also { cachedFailures = it }
    }

    private data class CachedSources(
        val providerName: String?,
        val badgeStyle: String,
        val icons: Map<String, String>,
        val addons: List<ManagedStremioAddon>,
        val inputs: List<SourceInput>,
        val logoUris: Map<String, String>,
        val rows: List<LinkPayload>,
    )

    private class SourceInput(link: ExtractorLink) {
        val source = link.source
        val name = link.name
        val url = link.url
        val quality = link.quality
        val type = link.type
        val extractorData = link.extractorData

        fun matches(link: ExtractorLink): Boolean =
            source == link.source && name == link.name && url == link.url && quality == link.quality &&
                type == link.type && extractorData == link.extractorData
    }
}

private val linkSizePattern = Regex("""(?i)\[\s*(\d+(?:\.\d+)?\s*(?:GB|MB|GiB|MiB))\s*\]|\((\d+(?:\.\d+)?\s*(?:GB|MB|GiB|MiB))\)|\b(\d+(?:\.\d+)?\s*(?:GB|MB|GiB|MiB))\b""")
private val sizeNumberPattern = Regex("""[^\d.]""")

private fun declaredSize(name: String): String? = linkSizePattern.find(name)?.let { match ->
    val size = match.groupValues[1].ifBlank { match.groupValues[2].ifBlank { match.groupValues[3] } }.trim()
    size.takeIf { (it.replace(sizeNumberPattern, "").toDoubleOrNull() ?: 0.0) > 0.0 }
}

private fun resolveLogoUri(url: String): String = ImageUtils.getCachedDiskFileUri(url) ?: url
