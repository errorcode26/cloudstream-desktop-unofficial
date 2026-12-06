package com.lagradost.mihon.runtime

import com.lagradost.mihon.ipc.MihonRepoCatalogDto
import com.lagradost.mihon.ipc.MihonRepoExtensionDto
import com.lagradost.mihon.ipc.MihonSourceDto
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.awaitSuccess
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNames
import kotlinx.serialization.json.okio.decodeFromBufferedSource
import kotlinx.serialization.protobuf.ProtoBuf
import kotlinx.serialization.protobuf.ProtoNumber
import okio.BufferedSource
import okio.buffer
import okio.gzip
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

@OptIn(ExperimentalSerializationApi::class)
object MihonRepoClient {
    @Serializable
    internal data class ProtoExtensionStore(
        @ProtoNumber(1) val name: String,
        @ProtoNumber(2) val badgeLabel: String = "",
        @ProtoNumber(3) val signingKey: String = "",
        @ProtoNumber(4) val contact: ProtoContact = ProtoContact(),
        @ProtoNumber(101) val extensionList: ProtoExtensionList? = null,
        @ProtoNumber(102) val extensionListUrl: String? = null,
    )

    @Serializable
    internal data class ProtoContact(
        @ProtoNumber(1) val website: String = "",
        @ProtoNumber(2) val discord: String? = null,
    )

    @Serializable
    internal data class ProtoExtensionList(
        @ProtoNumber(1) val extensions: List<ProtoExtension> = emptyList(),
    )

    @Serializable
    internal data class ProtoExtension(
        @ProtoNumber(1) val name: String,
        @ProtoNumber(2) val packageName: String,
        @ProtoNumber(3) val resources: ProtoResources,
        @ProtoNumber(4) val extensionLib: String = "",
        @ProtoNumber(5) val versionCode: Long = 0L,
        @ProtoNumber(6) val versionName: String = "",
        @ProtoNumber(7) val contentWarning: ProtoContentWarning = ProtoContentWarning.SAFE,
        @ProtoNumber(8) val sources: List<ProtoSource> = emptyList(),
    )

    @Serializable
    internal data class ProtoResources(
        @ProtoNumber(1) val apkUrl: String,
        @ProtoNumber(2) val iconUrl: String = "",
        @ProtoNumber(501) val jarUrl: String? = null,
    )

    @Serializable
    internal data class ProtoSource(
        @ProtoNumber(1) val id: Long,
        @ProtoNumber(2) val name: String,
        @ProtoNumber(3) val language: String,
        @ProtoNumber(4) val homeUrl: String = "",
        @ProtoNumber(5) val mirrorUrls: List<String> = emptyList(),
        @ProtoNumber(7) val message: String? = null,
    )

    @Serializable
    internal enum class ProtoContentWarning {
        @ProtoNumber(0)
        @JsonNames("CONTENT_WARNING_UNSPECIFIED")
        UNSPECIFIED,

        @ProtoNumber(1)
        @JsonNames("CONTENT_WARNING_SAFE")
        SAFE,

        @ProtoNumber(2)
        @JsonNames("CONTENT_WARNING_MIXED")
        MIXED,

        @ProtoNumber(3)
        @JsonNames("CONTENT_WARNING_NSFW")
        NSFW,
    }

    @Serializable
    internal data class LegacyRepoMeta(
        @SerialName("index_v2") val indexV2: String? = null,
        val meta: MetaInfo = MetaInfo(),
    ) {
        @Serializable
        data class MetaInfo(
            val name: String = "",
            val shortName: String? = null,
            val website: String = "",
            val signingKeyFingerprint: String = "",
            val icon: String? = null,
            val iconUrl: String? = null,
        )
    }

    @Serializable
    internal data class LegacyExtension(
        val name: String,
        val pkg: String,
        val apk: String,
        val lang: String,
        val version: String,
        val code: Long,
        val nsfw: Int = 0,
        val sources: List<LegacySource>? = null,
    ) {
        @Serializable
        data class LegacySource(
            val id: Long,
            val lang: String,
            val name: String,
            val baseUrl: String = "",
        )
    }

    suspend fun fetchCatalog(
        repoUrl: String,
        depth: Int = 0,
    ): MihonRepoCatalogDto {
        require(depth <= 3) { "Too many repository index redirects for $repoUrl" }
        val network = Injekt.get<NetworkHelper>()
        val json = Injekt.get<Json>()
        val protoBuf = Injekt.get<ProtoBuf>()

        val response = network.client.newCall(GET(repoUrl)).awaitSuccess()
        response.use { resp ->
            resp.body.source().decompressIfGzipped().use { source ->
                val firstByte = runCatching { source.peek().readByte().toInt() and 0xFF }.getOrNull()
                return when (firstByte) {
                    // Legacy array index.min.json ("[...")
                    0x5B -> {
                        val baseUrl = repoUrl.removeSuffix("/index.min.json").trimEnd('/')
                        val legacyItems = json.decodeFromBufferedSource<List<LegacyExtension>>(source)
                        val meta = runCatching {
                            network.client.newCall(GET("$baseUrl/repo.json")).awaitSuccess().use { mResp ->
                                mResp.body.source().use { mSrc -> json.decodeFromBufferedSource<LegacyRepoMeta>(mSrc) }
                            }
                        }.getOrNull()
                        if (meta?.indexV2 != null) {
                            return fetchCatalog(meta.indexV2, depth + 1)
                        }
                        val resolvedIcon = meta?.meta?.let { resolveMetaIcon(it.iconUrl ?: it.icon, baseUrl) }
                        MihonRepoCatalogDto(
                            repoUrl = repoUrl,
                            name = meta?.meta?.name?.takeIf { it.isNotBlank() } ?: baseUrl,
                            badgeLabel = meta?.meta?.shortName ?: "",
                            signingKey = meta?.meta?.signingKeyFingerprint ?: "",
                            website = meta?.meta?.website ?: "",
                            iconUrl = resolvedIcon,
                            extensions = legacyItems.map { it.toDto(repoUrl, baseUrl) },
                        )
                    }
                    // JSON object ("{..."): either legacy repo.json or ProtoExtensionStore JSON
                    0x7B -> {
                        val rawBytes = source.readByteArray()
                        val rawText = rawBytes.toString(Charsets.UTF_8)
                        val parsedLegacy = runCatching {
                            val repo = json.decodeFromString<LegacyRepoMeta>(rawText)
                            if (repo.indexV2 != null) {
                                return fetchCatalog(repo.indexV2, depth + 1)
                            }
                            repo.takeIf { it.meta.name.isNotBlank() }
                        }.getOrNull()
                        if (parsedLegacy != null) {
                            val baseUrl = repoUrl.removeSuffix("/repo.json").trimEnd('/')
                            val legacyItems = network.client.newCall(GET("$baseUrl/index.min.json")).awaitSuccess().use { extResp ->
                                extResp.body.source().use { extSrc ->
                                    json.decodeFromBufferedSource<List<LegacyExtension>>(extSrc)
                                }
                            }
                            val resolvedIcon = resolveMetaIcon(parsedLegacy.meta.iconUrl ?: parsedLegacy.meta.icon, baseUrl)
                            return MihonRepoCatalogDto(
                                repoUrl = repoUrl,
                                name = parsedLegacy.meta.name,
                                badgeLabel = parsedLegacy.meta.shortName ?: "",
                                signingKey = parsedLegacy.meta.signingKeyFingerprint,
                                website = parsedLegacy.meta.website,
                                iconUrl = resolvedIcon,
                                extensions = legacyItems.map { it.toDto(repoUrl, baseUrl) },
                            )
                        }
                        val store = json.decodeFromString<ProtoExtensionStore>(rawText)
                        resolveProtoStore(store, repoUrl, network, json, protoBuf)
                    }
                    // Protobuf binary (index.pb)
                    else -> {
                        val store = protoBuf.decodeFromByteArray<ProtoExtensionStore>(source.readByteArray())
                        resolveProtoStore(store, repoUrl, network, json, protoBuf)
                    }
                }
            }
        }
    }

    private suspend fun resolveProtoStore(
        store: ProtoExtensionStore,
        repoUrl: String,
        network: NetworkHelper,
        json: Json,
        protoBuf: ProtoBuf,
    ): MihonRepoCatalogDto {
        val list = if (store.extensionListUrl != null) {
            network.client.newCall(GET(store.extensionListUrl)).awaitSuccess().use { resp ->
                resp.body.source().decompressIfGzipped().use { src ->
                    val lead = runCatching { src.peek().readByte().toInt() and 0xFF }.getOrNull()
                    if (lead == 0x7B) {
                        json.decodeFromBufferedSource<ProtoExtensionList>(src)
                    } else {
                        protoBuf.decodeFromByteArray<ProtoExtensionList>(src.readByteArray())
                    }
                }
            }
        } else {
            store.extensionList ?: ProtoExtensionList()
        }

        val resolvedExtensions = list.extensions.map { ext ->
            val langs = ext.sources.map { it.language }.toSet()
            val lang = if (langs.size == 1) langs.first() else "all"
            val isNsfw = ext.contentWarning == ProtoContentWarning.MIXED ||
                ext.contentWarning == ProtoContentWarning.NSFW
            MihonRepoExtensionDto(
                name = ext.name,
                pkgName = ext.packageName,
                versionName = ext.versionName,
                versionCode = ext.versionCode.toInt(),
                lang = lang,
                isNsfw = isNsfw,
                apkUrl = ext.resources.apkUrl,
                jarUrl = ext.resources.jarUrl,
                iconUrl = ext.resources.iconUrl.ifBlank { null },
                repoUrl = repoUrl,
                sources = ext.sources.map { src ->
                    MihonSourceDto(
                        id = src.id,
                        name = src.name,
                        lang = src.language,
                        baseUrl = src.homeUrl,
                        pkgName = ext.packageName,
                    )
                },
            )
        }

        return MihonRepoCatalogDto(
            repoUrl = repoUrl,
            name = store.name,
            badgeLabel = store.badgeLabel,
            signingKey = store.signingKey,
            website = store.contact.website,
            extensions = resolvedExtensions,
        )
    }

    private fun LegacyExtension.toDto(
        repoUrl: String,
        baseUrl: String,
    ): MihonRepoExtensionDto =
        MihonRepoExtensionDto(
            name = name.substringAfter(": ").trim().ifBlank { name },
            pkgName = pkg,
            versionName = version,
            versionCode = code.toInt(),
            lang = lang,
            isNsfw = nsfw == 1,
            apkUrl = "$baseUrl/apk/$apk",
            jarUrl = null,
            iconUrl = "$baseUrl/icon/$pkg.png",
            repoUrl = repoUrl,
            sources = sources.orEmpty().map { src ->
                MihonSourceDto(
                    id = src.id,
                    name = src.name,
                    lang = src.lang,
                    baseUrl = src.baseUrl,
                    pkgName = pkg,
                )
            },
        )

    private fun resolveMetaIcon(raw: String?, baseUrl: String): String? {
        val candidate = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return if (candidate.startsWith("http://", ignoreCase = true) || candidate.startsWith("https://", ignoreCase = true)) {
            candidate
        } else {
            "${baseUrl.trimEnd('/')}/${candidate.trimStart('/')}"
        }
    }

    private fun BufferedSource.decompressIfGzipped(): BufferedSource {
        val isGzip = runCatching {
            peek().readShort().toInt() == 0x1F8B
        }.getOrDefault(false)
        return if (isGzip) gzip().buffer() else this
    }
}
