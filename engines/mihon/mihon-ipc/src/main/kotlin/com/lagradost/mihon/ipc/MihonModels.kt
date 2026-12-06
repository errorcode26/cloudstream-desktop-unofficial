package com.lagradost.mihon.ipc

import kotlinx.serialization.Serializable

@Serializable
data class MihonSourceDto(
    val id: Long,
    val name: String,
    val lang: String,
    val baseUrl: String = "",
    val supportsLatest: Boolean = false,
    val isConfigurable: Boolean = false,
    val hasFilters: Boolean = false,
    val pkgName: String = "",
)

@Serializable
data class MihonExtensionDto(
    val pkgName: String,
    val name: String,
    val versionName: String,
    val versionCode: Int,
    val lang: String,
    val isNsfw: Boolean = false,
    val libVersion: String = "",
    val sources: List<MihonSourceDto> = emptyList(),
)

@Serializable
data class MihonMangaDto(
    val url: String,
    val title: String,
    val artist: String? = null,
    val author: String? = null,
    val description: String? = null,
    val genre: String? = null,
    val status: Int = 0,
    val thumbnailUrl: String? = null,
    val updateStrategy: String = "ALWAYS_UPDATE",
    val initialized: Boolean = false,
    val sourceId: Long = 0L,
    val memoJson: String = "{}",
)

@Serializable
data class MihonMangasPageDto(
    val mangas: List<MihonMangaDto>,
    val hasNextPage: Boolean = false,
)

@Serializable
data class MihonChapterDto(
    val url: String,
    val name: String,
    val dateUpload: Long = 0L,
    val chapterNumber: Float = -1f,
    val scanlator: String? = null,
    val memoJson: String = "{}",
)

@Serializable
data class MihonPageDto(
    val index: Int,
    val url: String = "",
    val imageUrl: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

@Serializable
data class MihonImageBytesDto(
    val base64Data: String,
    val contentType: String = "image/jpeg",
    val width: Int? = null,
    val height: Int? = null,
)

@Serializable
data class MihonFilterDto(
    val index: Int,
    val type: String,
    val name: String,
    val values: List<String> = emptyList(),
    val stateString: String? = null,
    val stateInt: Int? = null,
    val stateBoolean: Boolean? = null,
    val sortIndex: Int? = null,
    val sortAscending: Boolean? = null,
    val children: List<MihonFilterDto> = emptyList(),
)

@Serializable
data class MihonPreferenceSchemaDto(
    val sourceId: Long,
    val key: String,
    val type: String,
    val title: String,
    val summary: String? = null,
    val defaultValue: String? = null,
    val currentValue: String? = null,
    val entries: List<String> = emptyList(),
    val entryValues: List<String> = emptyList(),
)

@Serializable
data class MihonCookieDto(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val expiresAt: Long? = null,
    val secure: Boolean = false,
    val httpOnly: Boolean = false,
    val hostOnly: Boolean = true,
)

@Serializable
data class MihonMemorySnapshotDto(
    val heapUsedBytes: Long = 0L,
    val heapMaxBytes: Long = 0L,
    val nonHeapUsedBytes: Long = 0L,
    val metaspaceUsedBytes: Long = 0L,
    val metaspaceMaxBytes: Long = 0L,
    val loadedExtensions: Int = 0,
    val loadedSources: Int = 0,
)

@Serializable
data class MihonRepoExtensionDto(
    val name: String,
    val pkgName: String,
    val versionName: String,
    val versionCode: Int,
    val lang: String,
    val isNsfw: Boolean = false,
    val apkUrl: String,
    val jarUrl: String? = null,
    val iconUrl: String? = null,
    val repoUrl: String = "",
    val sources: List<MihonSourceDto> = emptyList(),
)

@Serializable
data class MihonRepoCatalogDto(
    val repoUrl: String,
    val name: String,
    val badgeLabel: String = "",
    val signingKey: String = "",
    val website: String = "",
    val iconUrl: String? = null,
    val extensions: List<MihonRepoExtensionDto> = emptyList(),
)
