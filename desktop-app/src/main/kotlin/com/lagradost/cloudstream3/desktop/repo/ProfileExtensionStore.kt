package com.lagradost.cloudstream3.desktop.repo

import com.fasterxml.jackson.core.type.TypeReference
import com.lagradost.cloudstream3.desktop.profile.ProfileManager
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipFile

/**
 * Content-Addressed Storage (CAS), Reference-Counted Garbage Collection, and Set-Diff
 * coordinator for per-profile extensions and repositories.
 */
object ProfileExtensionStore {

    const val PROFILE_REPOS_KEY = "profile_repos_v1"
    const val PROFILE_EXTENSIONS_KEY = "profile_extensions_v1"
    const val PROFILE_QUARANTINED_KEY = "profile_quarantined_plugins_v1"
    const val CAS_INDEX_KEY = "cas_blob_index_v1"
    const val MIGRATION_DONE_KEY = "cas_profile_migration_v1_done"

    const val PREF_ACTIVE_PROVIDERS_LEGACY = "home_active_providers"
    const val PREF_SELECTED_PROVIDER_LEGACY = "preferred_provider_name"
    const val PREF_LAST_ACTIVE_PLUGIN_JAR_LEGACY = "last_active_plugin_jar"

    const val CAS_DIR_NAME = ".cas"

    private val mutex = Mutex()

    @Volatile
    internal var extensionsRootProvider: () -> File = { PluginFileUtils.getExtensionsDir() }

    @Volatile
    internal var cacheDirProvider: () -> File = { PlatformPaths.pluginCacheDir }

    @Volatile
    internal var allProfileIdsProvider: () -> List<Int> = {
        val loaded = ProfileManager.profiles.value.map { it.id }
        if (loaded.isNotEmpty()) loaded else listOf(DesktopDataStore.activeProfileId)
    }

    @Volatile
    internal var onUnloadBlobBeforeDelete: suspend (File) -> Unit = {}

    fun getCasDir(): File = File(extensionsRootProvider(), CAS_DIR_NAME).apply {
        if (!exists()) mkdirs()
    }

    fun casFileFor(sha256: String): File {
        val normalized = normalizeSha256(sha256)
        require(normalized.isNotBlank()) { "Cannot resolve CAS path for blank hash" }
        return File(getCasDir(), "$normalized.jar")
    }

    fun normalizeSha256(raw: String?): String {
        val stripped = raw?.trim()?.lowercase()?.removePrefix("sha256:")?.trim() ?: return ""
        return if (stripped.length == 64 && stripped.all { it in '0'..'9' || it in 'a'..'f' }) {
            stripped
        } else {
            ""
        }
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Checks whether an extension already exists in the shared CAS pool and passes integrity checks.
     * Matching prefers cryptographic [expectedHash], falling back to exact `(sourceUrl, version)` when positive.
     */
    fun findReusableBlob(
        expectedHash: String? = null,
        sourceUrl: String = "",
        version: Int = 0,
    ): CasBlobRecord? {
        val index = readCasIndex()
        val normalizedExpected = normalizeSha256(expectedHash)
        if (normalizedExpected.isNotBlank()) {
            val file = casFileFor(normalizedExpected)
            if (isValidCasArchive(file, normalizedExpected)) {
                return index[normalizedExpected] ?: synthesizeRecordFromArchive(file, normalizedExpected, sourceUrl, version)
            }
        }

        val cleanSourceUrl = normalizeSourceUrl(sourceUrl)
        if (cleanSourceUrl.isNotBlank() && version > 0) {
            val matched = index.values.firstOrNull { rec ->
                rec.version == version && normalizeSourceUrl(rec.sourceUrl) == cleanSourceUrl
            }
            if (matched != null) {
                val file = casFileFor(matched.sha256)
                if (isValidCasArchive(file, matched.sha256)) {
                    return matched
                }
            }
        }
        return null
    }

    /**
     * Reuses an existing verified CAS blob for [profileId] if present, returning null if a download is needed.
     */
    suspend fun tryReuseForProfile(
        profileId: Int = DesktopDataStore.activeProfileId,
        expectedHash: String? = null,
        sourceUrl: String = "",
        version: Int = 0,
        internalName: String,
        name: String,
        repoName: String,
        repoUrl: String = "",
        tvTypes: List<String> = emptyList(),
        language: String? = null,
        iconUrl: String? = null,
        description: String? = null,
    ): CasInstallResult? = mutex.withLock {
        val hit = findReusableBlob(expectedHash = expectedHash, sourceUrl = sourceUrl, version = version)
            ?: return@withLock null
        val casFile = casFileFor(hit.sha256)
        val entry = ProfileExtensionEntry(
            internalName = internalName.ifBlank { hit.internalName },
            name = name.ifBlank { hit.name },
            version = if (version > 0) version else hit.version,
            repoName = repoName.ifBlank { hit.repoName },
            repoUrl = repoUrl.ifBlank { hit.repoUrl },
            sourceUrl = normalizeSourceUrl(sourceUrl).ifBlank { hit.sourceUrl },
            sha256 = hit.sha256,
            tvTypes = tvTypes.ifEmpty { hit.tvTypes },
            language = language ?: hit.language,
            iconUrl = iconUrl ?: hit.iconUrl,
            description = description ?: hit.description,
            fileSize = casFile.length(),
        )
        upsertProfileExtensionLocked(profileId, entry)
        CasInstallResult(entry = entry, jarFile = casFile, reusedExistingBlob = true)
    }

    /**
     * Stores [stagedArchive] into the immutable CAS pool using atomic copy-on-write semantics and
     * binds the resulting entry to [profileId]. Reuses the existing blob if an identical hash already exists.
     */
    suspend fun commitStagedArchiveForProfile(
        stagedArchive: File,
        profileId: Int = DesktopDataStore.activeProfileId,
        internalName: String,
        name: String,
        version: Int,
        repoName: String,
        repoUrl: String = "",
        sourceUrl: String = "",
        tvTypes: List<String> = emptyList(),
        language: String? = null,
        iconUrl: String? = null,
        description: String? = null,
        expectedHash: String? = null,
        deleteStagedOnHit: Boolean = true,
        deferBlobSweep: Boolean = false,
    ): CasInstallResult = mutex.withLock {
        require(stagedArchive.isFile && stagedArchive.length() > 0L) {
            "Staged extension archive does not exist or is empty: ${stagedArchive.absolutePath}"
        }
        val actualHash = computeSha256(stagedArchive)
        val normalizedExpected = normalizeSha256(expectedHash)
        if (normalizedExpected.isNotBlank() && normalizedExpected != actualHash) {
            throw SecurityException("SHA-256 mismatch for '$name': expected=$normalizedExpected, actual=$actualHash")
        }
        require(isValidZipArchive(stagedArchive)) {
            "Staged extension archive '${stagedArchive.name}' is corrupted or not a valid ZIP/JAR"
        }

        val casFile = casFileFor(actualHash)
        casFile.parentFile?.mkdirs()

        val alreadyInCas = isValidCasArchive(casFile, actualHash)
        if (alreadyInCas) {
            if (deleteStagedOnHit && stagedArchive.canonicalFile != casFile.canonicalFile) {
                stagedArchive.delete()
            }
        } else {
            moveOrCopyAtomically(stagedArchive, casFile, keepSource = !deleteStagedOnHit)
        }

        val cleanSourceUrl = normalizeSourceUrl(sourceUrl)
        val index = readCasIndex().toMutableMap()
        index[actualHash] = CasBlobRecord(
            sha256 = actualHash,
            internalName = internalName,
            name = name,
            version = version,
            sourceUrl = cleanSourceUrl,
            repoUrl = repoUrl.trim(),
            repoName = repoName.trim(),
            fileSize = casFile.length(),
            tvTypes = tvTypes,
            language = language,
            iconUrl = iconUrl,
            description = description,
        )
        writeCasIndex(index)

        val previousEntries = getProfileExtensions(profileId)
        val previousForInternal = previousEntries.firstOrNull {
            it.internalName.equals(internalName, ignoreCase = true)
        }

        val entry = ProfileExtensionEntry(
            internalName = internalName,
            name = name,
            version = version,
            repoName = repoName.trim(),
            repoUrl = repoUrl.trim(),
            sourceUrl = cleanSourceUrl,
            sha256 = actualHash,
            tvTypes = tvTypes,
            language = language,
            iconUrl = iconUrl,
            description = description,
            fileSize = casFile.length(),
        )
        upsertProfileExtensionLocked(profileId, entry)

        if (!deferBlobSweep && previousForInternal != null && !previousForInternal.sha256.equals(actualHash, ignoreCase = true)) {
            sweepUnreferencedBlobsLocked()
        }

        CasInstallResult(
            entry = entry,
            jarFile = casFile,
            reusedExistingBlob = alreadyInCas,
        )
    }

    /**
     * Removes extension(s) matching [internalNames] from [profileId]'s manifest and runs RefCount GC.
     */
    suspend fun uninstallFromProfile(
        profileId: Int = DesktopDataStore.activeProfileId,
        internalNames: Collection<String>,
        filePaths: Collection<File> = emptyList(),
    ): CasGcReport = mutex.withLock {
        val current = getProfileExtensions(profileId)
        val targetNames = internalNames.map { it.lowercase().trim() }.filter { it.isNotBlank() }.toSet()
        val targetHashes = filePaths.mapNotNull { extractHashFromCasFile(it) }.toSet()

        val remaining = current.filterNot { entry ->
            entry.internalName.lowercase().trim() in targetNames ||
                entry.sha256.lowercase() in targetHashes
        }
        if (remaining.size != current.size) {
            writeProfileExtensionsLocked(profileId, remaining)
        }
        targetNames.forEach { name ->
            ExtensionUpdateCoordinator.clearRejection(ExtensionUpdateCoordinator.casLedgerKey(profileId, name))
        }
        sweepUnreferencedBlobsLocked()
    }

    suspend fun restoreProfileEntry(
        entry: ProfileExtensionEntry,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) = mutex.withLock {
        upsertProfileExtensionLocked(profileId, entry)
    }

    fun quarantineIdentityKey(jarFile: File): String? {
        extractHashFromCasFile(jarFile)?.let { return "cas:$it" }
        return runCatching { jarFile.canonicalPath.replace('\\', '/').lowercase() }.getOrNull()
    }

    fun getProfileQuarantinedMap(profileId: Int = DesktopDataStore.activeProfileId): Map<String, String> {
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_QUARANTINED_KEY, profileId) ?: return emptyMap()
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            PluginNetworkClient.mapper.readValue(raw, object : TypeReference<Map<String, String>>() {})
        }.getOrDefault(emptyMap())
    }

    fun markQuarantinedForProfile(
        jarFile: File,
        error: String,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) {
        val key = quarantineIdentityKey(jarFile) ?: return
        val map = getProfileQuarantinedMap(profileId).toMutableMap()
        map[key] = error.take(400)
        DesktopDataStore.setProfileKey(PROFILE_QUARANTINED_KEY, PluginNetworkClient.mapper.writeValueAsString(map), profileId)
    }

    fun clearQuarantineForProfile(
        jarFile: File,
        profileId: Int = DesktopDataStore.activeProfileId,
    ) {
        val key = quarantineIdentityKey(jarFile) ?: return
        val map = getProfileQuarantinedMap(profileId).toMutableMap()
        if (map.remove(key) != null) {
            DesktopDataStore.setProfileKey(PROFILE_QUARANTINED_KEY, PluginNetworkClient.mapper.writeValueAsString(map), profileId)
        }
    }

    fun isQuarantinedForProfile(
        jarFile: File,
        profileId: Int = DesktopDataStore.activeProfileId,
    ): Boolean {
        val key = quarantineIdentityKey(jarFile) ?: return false
        if (getProfileQuarantinedMap(profileId).containsKey(key)) return true
        // Only fall back to adjacent disk .load_failed markers for non-CAS legacy archives;
        // shared .cas files must stay isolated per profile.
        if (extractHashFromCasFile(jarFile) != null) return false
        val parent = jarFile.parentFile ?: return false
        return File(parent, "${jarFile.name}.load_failed").exists() ||
            File(parent, "${jarFile.nameWithoutExtension}.load_failed").exists() ||
            File(parent, "${jarFile.nameWithoutExtension}.d2j_failed").exists()
    }

    /**
     * Deletes all per-profile extension/repo metadata for [profileId] and runs RefCount GC.
     */
    suspend fun removeProfileDataAndSweep(profileId: Int): CasGcReport = mutex.withLock {
        DesktopDataStore.removeProfileKey(PROFILE_EXTENSIONS_KEY, profileId)
        DesktopDataStore.removeProfileKey(PROFILE_REPOS_KEY, profileId)
        DesktopDataStore.removeProfileKey(PROFILE_QUARANTINED_KEY, profileId)
        DesktopDataStore.clearTrustedPluginsForProfile(profileId)
        DesktopDataStore.removeProfileKey(PREF_ACTIVE_PROVIDERS_LEGACY, profileId)
        DesktopDataStore.removeProfileKey(PREF_SELECTED_PROVIDER_LEGACY, profileId)
        DesktopDataStore.removeProfileKey(PREF_LAST_ACTIVE_PLUGIN_JAR_LEGACY, profileId)
        sweepUnreferencedBlobsLocked()
    }

    suspend fun sweepUnreferencedBlobs(): CasGcReport = mutex.withLock {
        sweepUnreferencedBlobsLocked()
    }

    fun getProfileExtensions(profileId: Int = DesktopDataStore.activeProfileId): List<ProfileExtensionEntry> {
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_EXTENSIONS_KEY, profileId) ?: return emptyList()
        if (raw.isBlank()) return emptyList()
        return try {
            PluginNetworkClient.mapper.readValue(raw, object : TypeReference<List<ProfileExtensionEntry>>() {})
                .filter { normalizeSha256(it.sha256).isNotBlank() }
        } catch (e: Exception) {
            AppLogger.e("ProfileExtensionStore: Failed to read extensions for profile $profileId", e)
            emptyList()
        }
    }

    fun getActiveExtensionFiles(profileId: Int = DesktopDataStore.activeProfileId): List<File> {
        return getProfileExtensions(profileId)
            .map { casFileFor(it.sha256) }
            .filter { it.isFile && it.length() > 0L }
            .distinctBy { it.canonicalPath }
    }

    fun getEntryForJar(jarFile: File, profileId: Int = DesktopDataStore.activeProfileId): ProfileExtensionEntry? {
        val hash = extractHashFromCasFile(jarFile)
        val entries = getProfileExtensions(profileId)
        if (hash != null) {
            entries.firstOrNull { it.sha256.equals(hash, ignoreCase = true) }?.let { return it }
            readCasIndex()[hash]?.let { rec ->
                return ProfileExtensionEntry(
                    internalName = rec.internalName,
                    name = rec.name,
                    version = rec.version,
                    repoName = rec.repoName,
                    repoUrl = rec.repoUrl,
                    sourceUrl = rec.sourceUrl,
                    sha256 = rec.sha256,
                    tvTypes = rec.tvTypes,
                    language = rec.language,
                    iconUrl = rec.iconUrl,
                    description = rec.description,
                    fileSize = rec.fileSize,
                )
            }
        }
        return entries.firstOrNull { casFileFor(it.sha256).name.equals(jarFile.name, ignoreCase = true) }
    }

    fun getProfileRepositories(profileId: Int = DesktopDataStore.activeProfileId): List<RepositoryData>? {
        val raw = DesktopDataStore.getProfileKey<String>(PROFILE_REPOS_KEY, profileId) ?: return null
        if (raw.isBlank()) return emptyList()
        return try {
            PluginNetworkClient.mapper.readValue(raw, object : TypeReference<List<RepositoryData>>() {})
        } catch (e: Exception) {
            AppLogger.e("ProfileExtensionStore: Failed to read repositories for profile $profileId", e)
            emptyList()
        }
    }

    fun saveProfileRepositories(repos: List<RepositoryData>, profileId: Int = DesktopDataStore.activeProfileId) {
        val deduped = repos.distinctBy { it.url.trim().trimEnd('/') }
        val json = PluginNetworkClient.mapper.writeValueAsString(deduped)
        DesktopDataStore.setProfileKey(PROFILE_REPOS_KEY, json, profileId)
    }

    /**
     * Computes an exact symmetric-difference transition plan between currently mounted runtime JARs
     * and the target profile's installed entries, handling same-name version conflicts safely.
     */
    fun computeProfileSwitchDiff(
        loadedJars: Collection<LoadedExtensionDescriptor>,
        targetEntries: List<ProfileExtensionEntry>,
    ): ProfileSwitchDiff {
        val targetHashes = targetEntries.map { it.sha256.lowercase() }.toSet()
        val targetByInternal = targetEntries.associateBy { it.internalName.lowercase().trim() }

        val loadedByHash = mutableMapOf<String, LoadedExtensionDescriptor>()
        loadedJars.forEach { loaded ->
            loadedByHash[loaded.sha256.lowercase()] = loaded
        }

        val unloadConflicts = mutableListOf<LoadedExtensionDescriptor>()
        val deactivateExtras = mutableListOf<LoadedExtensionDescriptor>()

        loadedJars.forEach { loaded ->
            val hash = loaded.sha256.lowercase()
            if (hash !in targetHashes) {
                val targetConflict = targetByInternal[loaded.internalName.lowercase().trim()]
                if (targetConflict != null && !targetConflict.sha256.equals(hash, ignoreCase = true)) {
                    unloadConflicts.add(loaded)
                } else {
                    deactivateExtras.add(loaded)
                }
            }
        }

        val conflictingHashes = unloadConflicts.map { it.sha256.lowercase() }.toSet()
        val keepHot = mutableListOf<ProfileExtensionEntry>()
        val mountMissing = mutableListOf<ProfileExtensionEntry>()

        targetEntries.forEach { entry ->
            val hash = entry.sha256.lowercase()
            if (loadedByHash.containsKey(hash) && hash !in conflictingHashes) {
                keepHot.add(entry)
            } else {
                mountMissing.add(entry)
            }
        }

        return ProfileSwitchDiff(
            keepHot = keepHot,
            unloadConflicts = unloadConflicts,
            deactivateExtras = deactivateExtras,
            mountMissing = mountMissing,
        )
    }

    /**
     * Migrates legacy global `repos.json`, legacy per-repository extension JARs, trust registry, and active-provider
     * preferences into [targetProfileId] once, converting legacy JARs cleanly into CAS blobs.
     */
    suspend fun migrateLegacyGlobalStateIfNeeded(
        targetProfileId: Int = 0,
        legacyPreferencesTrusted: Collection<String> = emptyList(),
    ): Boolean = mutex.withLock {
        if (DesktopDataStore.getKey<Boolean>(MIGRATION_DONE_KEY) == true) {
            return@withLock false
        }

        val extDir = extensionsRootProvider()
        val repoFile = File(extDir, "repos.json")
        if (repoFile.isFile) {
            val existingProfileRepos = getProfileRepositories(targetProfileId)
            if (existingProfileRepos == null) {
                val legacyRepos = runCatching {
                    PluginNetworkClient.mapper.readValue(repoFile, object : TypeReference<List<RepositoryData>>() {})
                }.getOrDefault(emptyList())
                saveProfileRepositories(legacyRepos, targetProfileId)
            }
        } else if (getProfileRepositories(targetProfileId) == null) {
            saveProfileRepositories(emptyList(), targetProfileId)
        }

        val legacyJars = if (extDir.exists()) {
            extDir.walkTopDown()
                .filter { file ->
                    file.isFile &&
                        file.parentFile?.name != CAS_DIR_NAME &&
                        !isInsideSubdir(file, File(extDir, CAS_DIR_NAME)) &&
                        (file.extension == "jar" || file.extension == "cs3") &&
                        !file.name.endsWith("-jvm.jar") &&
                        !file.name.endsWith("-secure.jar")
                }
                .toList()
        } else {
            emptyList()
        }

        val cacheDir = cacheDirProvider()
        val migratedEntries = getProfileExtensions(targetProfileId).toMutableList()
        val index = readCasIndex().toMutableMap()

        for (legacyFile in legacyJars) {
            try {
                if (!isValidZipArchive(legacyFile)) continue
                val hash = computeSha256(legacyFile)
                val casFile = casFileFor(hash)
                casFile.parentFile?.mkdirs()

                val manifest = RepositoryStorage.readPluginManifest(legacyFile)
                val internalName = manifest?.get("internalName")?.toString()?.takeIf { it.isNotBlank() }
                    ?: legacyFile.nameWithoutExtension
                val displayName = manifest?.get("name")?.toString()?.takeIf { it.isNotBlank() }
                    ?: internalName
                val version = (manifest?.get("version") as? Number)?.toInt() ?: 1
                val repoName = legacyFile.parentFile?.name?.takeIf { it != extDir.name } ?: "Local"
                val description = manifest?.get("description")?.toString()
                val language = manifest?.get("language")?.toString()
                val iconUrl = manifest?.get("iconUrl")?.toString()
                val tvTypes = (manifest?.get("tvTypes") as? List<*>)?.mapNotNull { it?.toString() } ?: emptyList()

                if (!isValidCasArchive(casFile, hash)) {
                    moveOrCopyAtomically(legacyFile, casFile, keepSource = true)
                }

                migrateTranspiledCache(legacyFile, hash, cacheDir)

                index[hash] = CasBlobRecord(
                    sha256 = hash,
                    internalName = internalName,
                    name = displayName,
                    version = version,
                    sourceUrl = "",
                    repoUrl = "",
                    repoName = repoName,
                    fileSize = casFile.length(),
                    tvTypes = tvTypes,
                    language = language,
                    iconUrl = iconUrl,
                    description = description,
                )

                migratedEntries.removeAll { it.internalName.equals(internalName, ignoreCase = true) }
                migratedEntries.add(
                    ProfileExtensionEntry(
                        internalName = internalName,
                        name = displayName,
                        version = version,
                        repoName = repoName,
                        repoUrl = "",
                        sourceUrl = "",
                        sha256 = hash,
                        tvTypes = tvTypes,
                        language = language,
                        iconUrl = iconUrl,
                        description = description,
                        fileSize = casFile.length(),
                    )
                )

                if (casFile.isFile && computeSha256(casFile) == hash) {
                    legacyFile.delete()
                }
            } catch (e: Throwable) {
                AppLogger.w("ProfileExtensionStore: Failed migrating legacy plugin ${legacyFile.name}: ${e.message}")
            }
        }

        writeCasIndex(index)
        writeProfileExtensionsLocked(targetProfileId, migratedEntries)
        cleanupEmptyLegacyDirs(extDir)

        migrateProfileStringKeyIfPresent(PREF_ACTIVE_PROVIDERS_LEGACY, targetProfileId)
        migrateProfileStringKeyIfPresent(PREF_SELECTED_PROVIDER_LEGACY, targetProfileId)
        migrateProfileStringKeyIfPresent(PREF_LAST_ACTIVE_PLUGIN_JAR_LEGACY, targetProfileId)
        DesktopDataStore.migrateLegacyTrustedPlugins(targetProfileId, legacyPreferencesTrusted)

        DesktopDataStore.setKey(MIGRATION_DONE_KEY, true)
        true
    }

    fun extractHashFromCasFile(file: File): String? {
        val parent = file.parentFile ?: return null
        if (parent.name != CAS_DIR_NAME) return null
        return normalizeSha256(file.nameWithoutExtension).takeIf { it.isNotBlank() }
    }

    fun extractAllReferencedHashes(): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        val ids = allProfileIdsProvider().distinct()
        for (id in ids) {
            val entries = getProfileExtensions(id)
            val profileUniqueHashes = entries.map { it.sha256.lowercase() }.toSet()
            profileUniqueHashes.forEach { hash ->
                if (hash.isNotBlank()) {
                    counts[hash] = (counts[hash] ?: 0) + 1
                }
            }
        }
        return counts
    }

    private suspend fun sweepUnreferencedBlobsLocked(): CasGcReport {
        val refCounts = extractAllReferencedHashes()
        val casDir = getCasDir()
        val deleted = mutableListOf<String>()
        val skipped = mutableListOf<String>()
        val index = readCasIndex().toMutableMap()

        val files = casDir.listFiles()?.toList().orEmpty()
        for (file in files) {
            if (!file.isFile) continue
            val hash = normalizeSha256(file.nameWithoutExtension)
            if (hash.isBlank() || file.extension.lowercase() !in setOf("jar", "cs3")) continue

            val refs = refCounts[hash] ?: 0
            if (refs <= 0) {
                try {
                    onUnloadBlobBeforeDelete(file)
                } catch (t: Throwable) {
                    AppLogger.w("ProfileExtensionStore: Pre-delete unload failed for ${file.name}: ${t.message}")
                }
                deleteTranspiledCachesForHash(hash, casDir)
                val removed = file.delete()
                if (removed || !file.exists()) {
                    deleted.add(hash)
                    index.remove(hash)
                } else {
                    // Schedule deferred deletion on next startup if OS handle remained briefly open
                    runCatching { File(casDir, "${file.name}.pending_delete").createNewFile() }
                    skipped.add(hash)
                }
            }
        }

        if (deleted.isNotEmpty()) {
            writeCasIndex(index)
        }
        return CasGcReport(
            activeReferenceCounts = refCounts,
            deletedHashes = deleted,
            skippedLockedHashes = skipped,
        )
    }

    private fun deleteTranspiledCachesForHash(hash: String, casDir: File) {
        val cacheDir = cacheDirProvider()
        listOf(
            File(cacheDir, "$hash-jvm.jar"),
            File(cacheDir, "$hash-jvm.jar.tmp"),
            File(cacheDir, "$hash-secure.jar"),
            File(cacheDir, "$hash-secure.jar.tmp"),
            File(cacheDir, "$hash.d2j_failed"),
            File(casDir, "$hash-jvm.jar"),
            File(casDir, "$hash-secure.jar"),
            File(casDir, "$hash.d2j_failed"),
        ).forEach { target ->
            if (target.exists()) target.delete()
        }
    }

    private fun migrateTranspiledCache(legacyFile: File, hash: String, cacheDir: File) {
        val baseName = legacyFile.nameWithoutExtension.substringBefore("-jvm").substringBefore("-secure")
        val legacyDirs = listOfNotNull(cacheDir, legacyFile.parentFile).distinct()
        listOf("-jvm.jar", "-secure.jar").forEach { suffix ->
            val target = File(cacheDir, "$hash$suffix")
            if (!target.exists()) {
                val src = legacyDirs.asSequence()
                    .map { File(it, "$baseName$suffix") }
                    .firstOrNull { it.isFile && it.length() > 0L }
                if (src != null) {
                    runCatching {
                        target.parentFile?.mkdirs()
                        Files.copy(src.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    }
                }
            }
        }
    }

    private fun migrateProfileStringKeyIfPresent(key: String, targetProfileId: Int) {
        val profileKey = DesktopDataStore.getProfileKey(key, targetProfileId)
        if (DesktopDataStore.getKey(profileKey, Any::class.java) == null) {
            val legacy = DesktopDataStore.getKey(key, Any::class.java)
            if (legacy != null) {
                DesktopDataStore.setProfileKey(key, legacy, targetProfileId)
            }
        }
    }

    private fun upsertProfileExtensionLocked(profileId: Int, entry: ProfileExtensionEntry) {
        val current = getProfileExtensions(profileId).toMutableList()
        current.removeAll { it.internalName.equals(entry.internalName, ignoreCase = true) }
        current.add(entry)
        writeProfileExtensionsLocked(profileId, current)
    }

    private fun writeProfileExtensionsLocked(profileId: Int, entries: List<ProfileExtensionEntry>) {
        val json = PluginNetworkClient.mapper.writeValueAsString(entries)
        DesktopDataStore.setProfileKey(PROFILE_EXTENSIONS_KEY, json, profileId)
    }

    private fun readCasIndex(): Map<String, CasBlobRecord> {
        val raw = DesktopDataStore.getKey<String>(CAS_INDEX_KEY) ?: return emptyMap()
        if (raw.isBlank()) return emptyMap()
        return try {
            PluginNetworkClient.mapper.readValue(raw, object : TypeReference<Map<String, CasBlobRecord>>() {})
        } catch (e: Exception) {
            AppLogger.e("ProfileExtensionStore: Failed reading CAS index", e)
            emptyMap()
        }
    }

    private fun writeCasIndex(index: Map<String, CasBlobRecord>) {
        val json = PluginNetworkClient.mapper.writeValueAsString(index)
        DesktopDataStore.setKey(CAS_INDEX_KEY, json)
    }

    private fun synthesizeRecordFromArchive(
        file: File,
        sha256: String,
        sourceUrl: String,
        version: Int,
    ): CasBlobRecord {
        val manifest = RepositoryStorage.readPluginManifest(file)
        val internalName = manifest?.get("internalName")?.toString()?.takeIf { it.isNotBlank() } ?: file.nameWithoutExtension
        val name = manifest?.get("name")?.toString()?.takeIf { it.isNotBlank() } ?: internalName
        return CasBlobRecord(
            sha256 = sha256,
            internalName = internalName,
            name = name,
            version = (manifest?.get("version") as? Number)?.toInt() ?: version,
            sourceUrl = normalizeSourceUrl(sourceUrl),
            fileSize = file.length(),
        )
    }

    private fun isValidCasArchive(file: File, expectedSha256: String): Boolean {
        if (!file.isFile || file.length() <= 0L) return false
        return try {
            computeSha256(file).equals(expectedSha256, ignoreCase = true) && isValidZipArchive(file)
        } catch (_: Throwable) {
            false
        }
    }

    private fun isValidZipArchive(file: File): Boolean {
        return try {
            ZipFile(file).use { zip ->
                zip.entries().hasMoreElements()
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun moveOrCopyAtomically(source: File, target: File, keepSource: Boolean) {
        target.parentFile?.mkdirs()
        if (keepSource) {
            val temp = Files.createTempFile(target.parentFile.toPath(), ".cas-copy-", ".tmp").toFile()
            try {
                Files.copy(source.toPath(), temp.toPath(), StandardCopyOption.REPLACE_EXISTING)
                moveTempToTarget(temp, target)
            } finally {
                if (temp.exists()) temp.delete()
            }
        } else {
            moveTempToTarget(source, target)
        }
    }

    private fun moveTempToTarget(temp: File, target: File) {
        try {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(
                temp.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    private fun cleanupEmptyLegacyDirs(extDir: File) {
        if (!extDir.exists()) return
        extDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.name != CAS_DIR_NAME && child.listFiles().isNullOrEmpty()) {
                child.delete()
            }
        }
    }

    private fun isInsideSubdir(file: File, dir: File): Boolean {
        return try {
            file.canonicalPath.startsWith(dir.canonicalPath + File.separator)
        } catch (_: Throwable) {
            false
        }
    }

    fun normalizeSourceUrl(url: String?): String {
        return url?.trim()?.trimEnd('/') ?: ""
    }
}
