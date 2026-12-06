package com.lagradost.cloudstream3.desktop.repo.mihon

import com.lagradost.mihon.ipc.MihonSourceDto
import kotlinx.serialization.Serializable

@Serializable
data class MihonSavedRepoEntry(
    val repoUrl: String = "",
    val name: String = "",
    val badgeLabel: String = "",
    val signingKey: String = "",
    val website: String = "",
    val iconUrl: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
)

@Serializable
data class MihonCasBlobRecord(
    val sha256: String = "",
    val pkgName: String = "",
    val name: String = "",
    val versionName: String = "",
    val versionCode: Int = 0,
    val archiveExtension: String = "jar",
    val sourceUrl: String = "",
    val fileSize: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
)

@Serializable
data class MihonInstalledExtensionEntry(
    val pkgName: String = "",
    val name: String = "",
    val versionName: String = "",
    val versionCode: Int = 0,
    val lang: String = "",
    val isNsfw: Boolean = false,
    val repoUrl: String = "",
    val repoName: String = "",
    val downloadUrl: String = "",
    val iconUrl: String? = null,
    val sha256: String = "",
    val archiveExtension: String = "jar",
    val sources: List<MihonSourceDto> = emptyList(),
    val installedAt: Long = System.currentTimeMillis(),
)
