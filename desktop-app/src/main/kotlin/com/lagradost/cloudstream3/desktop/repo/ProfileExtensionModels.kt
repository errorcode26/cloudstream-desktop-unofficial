package com.lagradost.cloudstream3.desktop.repo

import java.io.File

/**
 * Global immutable metadata for a content-addressed extension archive stored at `extensions/.cas/<sha256>.jar`.
 */
data class CasBlobRecord(
    val sha256: String = "",
    val internalName: String = "",
    val name: String = "",
    val version: Int = 0,
    val sourceUrl: String = "",
    val repoUrl: String = "",
    val repoName: String = "",
    val fileSize: Long = 0L,
    val tvTypes: List<String> = emptyList(),
    val language: String? = null,
    val iconUrl: String? = null,
    val description: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/**
 * Per-profile ownership pointer referencing an immutable CAS archive by SHA-256.
 */
data class ProfileExtensionEntry(
    val internalName: String = "",
    val name: String = "",
    val version: Int = 0,
    val repoName: String = "",
    val repoUrl: String = "",
    val sourceUrl: String = "",
    val sha256: String = "",
    val tvTypes: List<String> = emptyList(),
    val language: String? = null,
    val iconUrl: String? = null,
    val description: String? = null,
    val fileSize: Long = 0L,
    val installedAt: Long = System.currentTimeMillis(),
)

/**
 * Descriptor for a currently mounted runtime extension JAR used when computing profile-switch diffs.
 */
data class LoadedExtensionDescriptor(
    val file: File,
    val sha256: String,
    val internalName: String,
)

/**
 * Symmetric-difference plan for transitioning runtime state from currently active profile A to target profile B.
 */
data class ProfileSwitchDiff(
    val keepHot: List<ProfileExtensionEntry>,
    val unloadConflicts: List<LoadedExtensionDescriptor>,
    val deactivateExtras: List<LoadedExtensionDescriptor>,
    val mountMissing: List<ProfileExtensionEntry>,
)

/**
 * Result of installing or reusing a CAS-backed extension for a specific profile.
 */
data class CasInstallResult(
    val entry: ProfileExtensionEntry,
    val jarFile: File,
    val reusedExistingBlob: Boolean,
)

/**
 * Result of running reference-counted garbage collection across all profiles' CAS manifests.
 */
data class CasGcReport(
    val activeReferenceCounts: Map<String, Int>,
    val deletedHashes: List<String>,
    val skippedLockedHashes: List<String>,
)
