package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.AppConfig
import com.lagradost.cloudstream3.desktop.init.PluginWarmupState
import com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.common.storage.DesktopDataStore
import com.lagradost.common.storage.PluginUpdateRecord
import com.lagradost.runtime.loader.ExtensionLoader
import com.lagradost.runtime.loader.PluginBytecodeTransformer
import com.lagradost.runtime.loader.PluginDexTranspiler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicLong

internal object PluginUpdateEngine {
    data class CheckResult(val prepared: Int, val failures: List<PluginUpdateRecord>)
    private val _isAutoUpdating = MutableStateFlow(false)
    val isAutoUpdating: StateFlow<Boolean> = _isAutoUpdating.asStateFlow()

    private val lastAutoUpdateTime = AtomicLong(0L)
    private const val AUTO_UPDATE_COOLDOWN = 15 * 60 * 1000L
    private val autoUpdateMutex = Mutex()
    private var cachedStore: Pair<File, PluginUpdateStore>? = null

    @Synchronized
    private fun updateStore(): PluginUpdateStore {
        val dataDirectory = PlatformPaths.appDataDir.canonicalFile
        cachedStore?.let { (directory, store) -> if (directory == dataDirectory) return store }
        val store = PluginUpdateStore(
            PlatformPaths.extensionsDir,
            File(dataDirectory, "plugin-updates"),
            PlatformPaths.pluginCacheDir,
        )
        cachedStore = dataDirectory to store
        return store
    }

    suspend fun applyPendingUpdates() = updateStore().applyPending()

    suspend fun <T> activateWithRollback(
        archive: File,
        unloadCandidate: suspend () -> Unit,
        load: suspend () -> T,
    ): T = updateStore().activate(
        archive = archive,
        unloadCandidate = unloadCandidate,
        onActivated = {
            RepositoryStorage.readPluginManifest(archive)?.let { manifest ->
                val version = manifest["version"]?.toString()?.toIntOrNull() ?: 0
                val name = manifest["name"]?.toString() ?: archive.nameWithoutExtension
                DesktopDataStore.addUpdateHistory(
                    listOf(PluginUpdateRecord(name, version, null, System.currentTimeMillis(), true, null)),
                )
                DesktopDataStore.setUnreadUpdates(true)
            }
        },
        onRolledBack = { AppToastManager.showWarning("Extension update failed. Restored ${archive.nameWithoutExtension}.") },
        load = load,
    )

    fun loadLocalPlugin(archive: File, forceRetry: Boolean = false, bypassSecurity: Boolean = false) =
        runBlocking {
            activateWithRollback(archive, { ExtensionLoader.unloadPlugin(archive.absolutePath) }) {
                ExtensionLoader.loadAndInit(
                    archive,
                    forceBypassSecurity = bypassSecurity || SandboxedPluginManager.isEnabled(),
                    forceRetry = forceRetry,
                )
            }
        }

    fun rescanAndLoadNewPlugins(directory: File): Int =
        ExtensionLoader.rescanAndLoadNewPlugins(directory) { archive ->
            if (SandboxedPluginManager.isEnabled()) ExtensionLoader.loadAndInit(archive) else loadLocalPlugin(archive)
        }

    fun rescanAndLoadActiveProfilePlugins(): Int {
        var loaded = 0
        for (archive in ProfileExtensionStore.getActiveExtensionFiles()) {
            if (!ExtensionLoader.isPluginLoaded(archive.absolutePath)) {
                try {
                    if (SandboxedPluginManager.isEnabled()) ExtensionLoader.loadAndInit(archive) else loadLocalPlugin(archive)
                    loaded++
                } catch (e: Throwable) {
                    AppLogger.e("Failed loading active profile extension ${archive.name}", e)
                }
            }
        }
        return loaded
    }

    suspend fun autoUpdatePlugins(force: Boolean = false): CheckResult = withContext(Dispatchers.IO) {
        autoUpdateMutex.withLock {
            val now = System.currentTimeMillis()
            val last = lastAutoUpdateTime.get()
            if (!force && last > 0L && now - last < AUTO_UPDATE_COOLDOWN) return@withLock CheckResult(0, emptyList())
            lastAutoUpdateTime.set(now)
            _isAutoUpdating.value = true
            PluginWarmupState.setCheckingUpdates()
            var warmupTerminalSet = false
            try {
                var hotSwapped = 0
                var legacyStaged = 0
                var lastSuccessName = ""
                var lastSuccessVersion = 0
                val profileId = DesktopDataStore.activeProfileId
                val failures = mutableListOf<PluginUpdateRecord>()
                val casEntries = ProfileExtensionStore.getProfileExtensions(profileId)
                val casByInternal = casEntries.associateBy { it.internalName.lowercase().trim() }
                for (saved in RepositoryStorage.getSavedRepositories()) {
                    try {
                        val repo = ExtensionRetryUtils.retryOnTransientError(maxAttempts = 2) {
                            PluginNetworkClient.fetchRepository(saved.url)
                        } ?: continue
                        val repoDir = PluginFileUtils.resolveRepoDir(repo.name)
                        val remotePlugins = coroutineScope {
                            repo.pluginLists.map { url -> async { getPluginList(url) } }.awaitAll().flatten()
                        }.distinctBy { it.internalName }

                        for (remote in remotePlugins) {
                            val fingerprint = ExtensionUpdateCoordinator.buildFingerprint(
                                version = remote.version,
                                fileHash = remote.fileHash,
                                jarHash = remote.jarHash,
                                sourceUrl = remote.url,
                                appVersion = AppConfig.APP_VERSION,
                                transformerVersion = PluginBytecodeTransformer.CACHE_VERSION,
                            )
                            val ledgerKey = ExtensionUpdateCoordinator.casLedgerKey(profileId, remote.internalName)
                            val casEntry = casByInternal[remote.internalName.lowercase().trim()]
                            if (casEntry != null) {
                                val casFile = ProfileExtensionStore.casFileFor(casEntry.sha256)
                                if (casFile.isFile) {
                                    val manifest = RepositoryStorage.readPluginManifest(casFile)
                                    val version = manifest?.get("version")?.toString()?.toIntOrNull() ?: casEntry.version
                                    val failed = File(PlatformPaths.pluginCacheDir, "${casFile.nameWithoutExtension}.d2j_failed").exists()
                                    val needsRepair = manifest == null || failed ||
                                        !PluginFileUtils.validatePluginArchive(casFile, remote.internalName)
                                    if (remote.version > version || needsRepair) {
                                        if (ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, fingerprint, force)) {
                                            continue
                                        }
                                        if (force && failed) {
                                            PluginDexTranspiler.clearFailedMarker(casFile)
                                        }
                                        try {
                                            if (stageCasCowUpdate(
                                                    repoName = repo.name,
                                                    repoUrl = saved.url,
                                                    currentEntry = casEntry,
                                                    currentCasFile = casFile,
                                                    remote = remote,
                                                    force = force,
                                                    profileId = profileId,
                                                    needsRepair = needsRepair,
                                                    ledgerKey = ledgerKey,
                                                    fingerprint = fingerprint,
                                                )
                                            ) {
                                                hotSwapped++
                                                lastSuccessName = remote.name
                                                lastSuccessVersion = remote.version
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (t: Throwable) {
                                            ExtensionUpdateCoordinator.recordFailure(ledgerKey, fingerprint, t)
                                            AppLogger.w("Could not prepare CAS update for ${remote.internalName}: ${t.message}")
                                            failures.add(failedUpdate(remote, t))
                                        }
                                    }
                                    continue
                                }
                            }

                            if (repoDir == null) continue
                            val installed = listOf("jar", "cs3")
                                .map { File(repoDir, "${remote.internalName}.$it") }
                                .firstOrNull { it.isFile && it.canonicalFile.parentFile == repoDir }
                                ?: continue
                            val manifest = RepositoryStorage.readPluginManifest(installed)
                            val version = manifest?.get("version")?.toString()?.toIntOrNull() ?: 0
                            val failed = File(repoDir, "${installed.nameWithoutExtension}.d2j_failed").exists() ||
                                File(PluginDexTranspiler.runtimeCacheDirectory(installed), "${installed.nameWithoutExtension}.d2j_failed").exists()
                            val needsRepair = manifest == null || failed ||
                                !PluginFileUtils.validatePluginArchive(installed, remote.internalName)
                            if (remote.version <= version && !needsRepair) continue
                            try {
                                if (stage(repo.name, installed, remote, force) == PluginUpdateStore.Preparation.STAGED) {
                                    legacyStaged++
                                    lastSuccessName = remote.name
                                    lastSuccessVersion = remote.version
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (t: Throwable) {
                                AppLogger.w("Could not prepare extension update for ${installed.name}: ${t.message}")
                                failures.add(failedUpdate(remote, t))
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLogger.w("Could not check extension updates for repository '${saved.name}': ${e.message}")
                    }
                }
                if (hotSwapped > 0) {
                    runCatching { PluginCatalogSync.refreshIconsForActiveProfile() }
                    runCatching { ActiveProviderRepository.refreshProviders() }
                    AppToastManager.showInfo(
                        if (hotSwapped == 1) "Updated $lastSuccessName to v$lastSuccessVersion." else "Updated $hotSwapped extensions cleanly.",
                    )
                }
                if (legacyStaged > 0) {
                    AppToastManager.showInfo("Legacy extension updates prepared. Restart to apply them.")
                }
                if (failures.isNotEmpty()) {
                    DesktopDataStore.addUpdateHistory(failures)
                    DesktopDataStore.setUnreadUpdates(true)
                    val first = failures.first()
                    val extra = if (failures.size > 1) " (+${failures.size - 1} more)" else ""
                    PluginWarmupState.setUpdateFailed(first.pluginName)
                    warmupTerminalSet = true
                    AppToastManager.showError(
                        "Update failed for '${first.pluginName}'$extra: ${ExtensionRetryUtils.formatFailureMessage(first.errorMessage)}",
                    )
                } else if (hotSwapped > 0 || legacyStaged > 0) {
                    val label = if ((hotSwapped + legacyStaged) == 1) lastSuccessName else "${hotSwapped + legacyStaged} extensions"
                    PluginWarmupState.setUpdateSuccess(label, lastSuccessVersion)
                    warmupTerminalSet = true
                } else if (force) {
                    AppToastManager.showInfo("All CloudStream extensions are up to date.")
                }
                CheckResult(hotSwapped + legacyStaged, failures)
            } finally {
                if (!warmupTerminalSet) {
                    PluginWarmupState.reset()
                }
                _isAutoUpdating.value = false
            }
        }
    }

    suspend fun checkAndApplyActivePluginUpdate(activeJar: File): Boolean = withContext(Dispatchers.IO) {
        if (!activeJar.isFile) return@withContext false
        val profileId = DesktopDataStore.activeProfileId
        val entry = ProfileExtensionStore.getEntryForJar(activeJar, profileId)
        val manifest = RepositoryStorage.readPluginManifest(activeJar) ?: return@withContext false
        val version = manifest["version"]?.toString()?.toIntOrNull() ?: entry?.version ?: 0
        val identity = entry?.internalName ?: manifest["internalName"]?.toString() ?: activeJar.nameWithoutExtension
        val displayName = entry?.name ?: manifest["name"]?.toString() ?: identity
        val repo = RepositoryStorage.getSavedRepositories().firstOrNull {
            (entry != null && (it.url.equals(entry.repoUrl, ignoreCase = true) || it.name.equals(entry.repoName, ignoreCase = true))) ||
                PluginFileUtils.resolveRepoDir(it.name) == activeJar.canonicalFile.parentFile
        } ?: return@withContext false
        PluginWarmupState.setCheckingUpdates()
        var terminalStateSet = false

        try {
            if (!com.lagradost.cloudstream3.desktop.network.NetworkMonitor.isOnline.value) {
                return@withContext false
            }
            val remote = com.lagradost.cloudstream3.desktop.network.NetworkHealthMonitor.trackOperation(
                "Checking updates for $displayName",
            ) {
                ExtensionRetryUtils.retryOnTransientError(maxAttempts = 2) {
                    val outcome = withTimeoutOrNull(4_000L) {
                        val repository = RepositoryStorage.repoCache[repo.url]
                            ?: PluginNetworkClient.fetchRepository(repo.url)?.also { RepositoryStorage.repoCache[repo.url] = it }
                            ?: throw java.io.IOException("Could not reach repository '${repo.name}'")
                        val lists = repository.pluginLists.ifEmpty { listOf(RepositoryStorage.getPluginsJsonUrl(repo.url)) }
                        val match = lists.firstNotNullOfOrNull { url ->
                            getPluginList(url).firstOrNull { it.internalName.equals(identity, ignoreCase = true) }
                        }
                        Pair(true, match)
                    } ?: throw java.io.IOException("Update metadata check timed out")
                    outcome.second
                }
            } ?: return@withContext false
            if (remote.version <= version) return@withContext false

            val fingerprint = ExtensionUpdateCoordinator.buildFingerprint(
                version = remote.version,
                fileHash = remote.fileHash,
                jarHash = remote.jarHash,
                sourceUrl = remote.url,
                appVersion = AppConfig.APP_VERSION,
                transformerVersion = PluginBytecodeTransformer.CACHE_VERSION,
            )
            val ledgerKey = ExtensionUpdateCoordinator.casLedgerKey(profileId, identity)
            if (ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, fingerprint, force = false)) {
                return@withContext false
            }

            if (ProfileExtensionStore.extractHashFromCasFile(activeJar) != null && entry != null) {
                val updated = try {
                    stageCasCowUpdate(
                        repoName = repo.name,
                        repoUrl = repo.url,
                        currentEntry = entry,
                        currentCasFile = activeJar,
                        remote = remote,
                        force = false,
                        profileId = profileId,
                        needsRepair = false,
                        ledgerKey = ledgerKey,
                        fingerprint = fingerprint,
                    )
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    ExtensionUpdateCoordinator.recordFailure(ledgerKey, fingerprint, t)
                    throw t
                }
                if (updated) {
                    runCatching { PluginCatalogSync.refreshIconsForActiveProfile() }
                    runCatching { ActiveProviderRepository.refreshProviders() }
                    PluginWarmupState.setUpdateSuccess(displayName, remote.version)
                    terminalStateSet = true
                    AppToastManager.showInfo("$displayName updated to v${remote.version}.")
                }
                updated
            } else {
                PluginWarmupState.setUpdateInstalling(displayName, version, remote.version)
                val staged = stage(repo.name, activeJar, remote, force = false)
                if (staged == PluginUpdateStore.Preparation.STAGED) {
                    PluginWarmupState.setUpdateSuccess(displayName, remote.version)
                    terminalStateSet = true
                    AppToastManager.showInfo("$displayName update prepared. Restart to apply it.")
                }
                staged == PluginUpdateStore.Preparation.STAGED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            AppLogger.e("Could not prepare active extension update for '$displayName'", t)
            PluginWarmupState.setUpdateFailed(displayName)
            terminalStateSet = true
            AppToastManager.showError("Update check failed for '$displayName': ${ExtensionRetryUtils.formatFailureReason(t)}")
            false
        } finally {
            if (!terminalStateSet) {
                PluginWarmupState.reset()
            }
        }
    }

    private suspend fun getPluginList(url: String): List<SitePlugin> = try {
        PluginNetworkClient.fetchPlugins(url).takeIf { it.isNotEmpty() }?.also {
            RepositoryStorage.pluginsCache[url] = it
        } ?: PluginCatalogSync.getCachedPlugins(url)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        PluginCatalogSync.getCachedPlugins(url)
    }

    private suspend fun unloadPluginArchive(jarFile: File) {
        if (SandboxedPluginManager.isEnabled()) {
            SandboxedPluginManager.unloadPlugin(jarFile)
        } else {
            ExtensionLoader.unloadPlugin(jarFile.absolutePath)
        }
    }

    private suspend fun loadPluginArchiveWithRetry(jarFile: File) {
        ExtensionRetryUtils.retryOnTransientError(
            maxAttempts = 2,
            initialDelayMs = 350L,
            onRetry = { _, _ -> runCatching { unloadPluginArchive(jarFile) } },
        ) {
            if (SandboxedPluginManager.isEnabled()) {
                SandboxedPluginManager.loadPlugin(jarFile)
            } else {
                loadLocalPlugin(jarFile)
            }
        }
    }

    internal suspend fun swapCasExtensionWithRollback(
        profileId: Int,
        previousEntry: ProfileExtensionEntry,
        previousJar: File,
        candidateJar: File,
        pluginName: String,
        newVersion: Int,
        iconUrl: String? = null,
        isJarLoaded: suspend (File) -> Boolean = { jar ->
            if (SandboxedPluginManager.isEnabled()) {
                SandboxedPluginManager.isPluginLoadedInWorker(jar) || ExtensionLoader.isPluginLoaded(jar.absolutePath)
            } else {
                ExtensionLoader.isPluginLoaded(jar.absolutePath)
            }
        },
        unloadArchive: suspend (File) -> Unit = { jar -> unloadPluginArchive(jar) },
        loadArchive: suspend (File) -> Unit = { jar -> loadPluginArchiveWithRetry(jar) },
    ) {
        val wasPreviouslyLoaded = isJarLoaded(previousJar)
        if (wasPreviouslyLoaded) {
            unloadArchive(previousJar)
        }
        // Whitelist the newly committed CAS blob path before loading so filterActiveProviders() does not strip it.
        ExtensionLoader.setActiveProfileJars(ProfileExtensionStore.getActiveExtensionFiles(profileId))
        try {
            loadArchive(candidateJar)
            ExtensionLoader.filterActiveProviders()
            ProfileExtensionStore.clearQuarantineForProfile(candidateJar, profileId)
            DesktopDataStore.addUpdateHistory(
                listOf(PluginUpdateRecord(pluginName, newVersion, iconUrl, System.currentTimeMillis(), true, null)),
            )
            DesktopDataStore.setUnreadUpdates(true)
        } catch (e: CancellationException) {
            throw e
        } catch (loadErr: Throwable) {
            runCatching { unloadArchive(candidateJar) }
            ProfileExtensionStore.restoreProfileEntry(previousEntry, profileId)
            ExtensionLoader.setActiveProfileJars(ProfileExtensionStore.getActiveExtensionFiles(profileId))
            var restoredPrevious = true
            if (wasPreviouslyLoaded && previousJar.isFile) {
                restoredPrevious = runCatching { loadArchive(previousJar) }.isSuccess
            }
            ExtensionLoader.filterActiveProviders()
            ProfileExtensionStore.sweepUnreferencedBlobs()
            val reason = ExtensionRetryUtils.formatFailureReason(loadErr)
            if (restoredPrevious) {
                AppToastManager.showWarning("Update for '$pluginName' failed ($reason). Restored v${previousEntry.version}.")
            } else {
                AppToastManager.showError("Update for '$pluginName' failed ($reason) and previous version reload failed.")
            }
            throw loadErr
        }
        ProfileExtensionStore.sweepUnreferencedBlobs()
    }

    private suspend fun stageCasCowUpdate(
        repoName: String,
        repoUrl: String,
        currentEntry: ProfileExtensionEntry,
        currentCasFile: File,
        remote: SitePlugin,
        force: Boolean,
        profileId: Int = DesktopDataStore.activeProfileId,
        needsRepair: Boolean = false,
        ledgerKey: String = ExtensionUpdateCoordinator.casLedgerKey(profileId, remote.internalName),
        fingerprint: String = ExtensionUpdateCoordinator.buildFingerprint(
            version = remote.version,
            fileHash = remote.fileHash,
            jarHash = remote.jarHash,
            sourceUrl = remote.url,
            appVersion = AppConfig.APP_VERSION,
            transformerVersion = PluginBytecodeTransformer.CACHE_VERSION,
        ),
    ): Boolean {
        val providerAliases = if (SandboxedPluginManager.isEnabled()) {
            SandboxedPluginManager.lookupProvidersForJar(currentCasFile)
                .map(ExtensionUpdateCoordinator::providerLookupKey)
        } else {
            emptyList()
        }
        val aliases = buildList {
            add(ExtensionUpdateCoordinator.internalLookupKey(remote.internalName))
            add(ExtensionUpdateCoordinator.jarLookupKey(currentCasFile))
            addAll(providerAliases)
        }
        return ExtensionUpdateCoordinator.runUpdateFlight(
            primaryKey = ExtensionUpdateCoordinator.internalLookupKey(remote.internalName),
            aliases = aliases,
            displayName = remote.name,
            fromVersion = currentEntry.version,
            toVersion = remote.version,
            driveWarmupPill = true,
        ) {
            if (force) {
                AppToastManager.showInfo(
                    "Extension '${remote.name}' is being updated, please wait...",
                    durationMs = 4000L,
                )
            }
            val reused = ProfileExtensionStore.tryReuseForProfile(
                profileId = profileId,
                expectedHash = remote.fileHash,
                sourceUrl = remote.url,
                version = remote.version,
                internalName = remote.internalName,
                name = remote.name,
                repoName = repoName,
                repoUrl = repoUrl,
                tvTypes = remote.tvTypes ?: currentEntry.tvTypes,
                language = remote.language ?: currentEntry.language,
                iconUrl = remote.iconUrl ?: currentEntry.iconUrl,
                description = remote.description ?: currentEntry.description,
            )
            if (reused != null && !reused.entry.sha256.equals(currentEntry.sha256, ignoreCase = true)) {
                if (!force && ProfileExtensionStore.isQuarantinedForProfile(reused.jarFile, profileId)) {
                    throw IllegalStateException("Candidate v${remote.version} was previously quarantined in this profile")
                }
                swapCasExtensionWithRollback(
                    profileId = profileId,
                    previousEntry = currentEntry,
                    previousJar = currentCasFile,
                    candidateJar = reused.jarFile,
                    pluginName = remote.name,
                    newVersion = remote.version,
                    iconUrl = remote.iconUrl ?: currentEntry.iconUrl,
                )
                ExtensionUpdateCoordinator.clearRejection(ledgerKey)
                return@runUpdateFlight true
            }
            if (reused != null && !force && !needsRepair) return@runUpdateFlight false

            val tmpDir = File(PluginFileUtils.getExtensionsDir(), ".tmp").apply { mkdirs() }
            val stamp = System.nanoTime()
            val safeName = remote.internalName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val stagedFile = File(tmpDir, "update-$safeName-$stamp.jar")
            val stagedCacheDir = File(tmpDir, "cache-$safeName-$stamp").apply { mkdirs() }
            try {
                val downloaded = ExtensionRetryUtils.retryOnTransientError(maxAttempts = 2) {
                    if (stagedFile.exists()) stagedFile.delete()
                    PluginFileUtils.downloadPlugin(repoName, remote, stagedArchive = stagedFile)
                        ?: throw java.io.IOException("Failed to download update for '${remote.name}'")
                }
                val candidateVersion = RepositoryStorage.readPluginManifest(downloaded)
                    ?.get("version")?.toString()?.toIntOrNull()
                require(candidateVersion == remote.version) { "Downloaded version disagrees with the update catalog" }
                val transpiled = ExtensionLoader.transpileOrVerify(
                    jarFile = downloaded,
                    cacheDirectory = stagedCacheDir,
                    forceBypassSecurity = SandboxedPluginManager.isEnabled(),
                    verificationIdentity = currentCasFile,
                    persistTrust = false,
                )
                val result = ProfileExtensionStore.commitStagedArchiveForProfile(
                    stagedArchive = downloaded,
                    profileId = profileId,
                    internalName = remote.internalName,
                    name = remote.name,
                    version = remote.version,
                    repoName = repoName,
                    repoUrl = repoUrl,
                    sourceUrl = remote.url,
                    tvTypes = remote.tvTypes ?: emptyList(),
                    language = remote.language,
                    iconUrl = remote.iconUrl,
                    description = remote.description,
                    expectedHash = remote.fileHash,
                    deferBlobSweep = true,
                )
                mirrorTranspiledCacheToCasStem(downloaded, transpiled.jarToLoad, result.entry.sha256)
                if (!result.entry.sha256.equals(currentEntry.sha256, ignoreCase = true) || needsRepair) {
                    swapCasExtensionWithRollback(
                        profileId = profileId,
                        previousEntry = currentEntry,
                        previousJar = currentCasFile,
                        candidateJar = result.jarFile,
                        pluginName = remote.name,
                        newVersion = remote.version,
                        iconUrl = remote.iconUrl ?: currentEntry.iconUrl,
                    )
                }
                ExtensionUpdateCoordinator.clearRejection(ledgerKey)
                true
            } finally {
                if (stagedFile.exists()) stagedFile.delete()
                if (stagedCacheDir.exists()) stagedCacheDir.deleteRecursively()
                val preseededJvm = File(PlatformPaths.pluginCacheDir, "${stagedFile.nameWithoutExtension}-jvm.jar")
                if (preseededJvm.exists()) preseededJvm.delete()
            }
        }
    }

    private fun mirrorTranspiledCacheToCasStem(downloaded: File, transpiledJar: File, targetSha256: String) {
        val cacheDir = PlatformPaths.pluginCacheDir.apply { mkdirs() }
        val suffix = when {
            transpiledJar.name.endsWith("-secure.jar") -> "-secure.jar"
            transpiledJar.name.endsWith("-jvm.jar") -> "-jvm.jar"
            else -> null
        }
        val sourceArtifact = when {
            suffix != null && transpiledJar.isFile && transpiledJar.canonicalFile != downloaded.canonicalFile -> transpiledJar
            else -> File(cacheDir, "${downloaded.nameWithoutExtension}-jvm.jar").takeIf { it.isFile }
        } ?: return
        val destSuffix = suffix ?: "-jvm.jar"
        val destArtifact = File(cacheDir, "$targetSha256$destSuffix")
        if (!destArtifact.exists() || sourceArtifact.lastModified() >= destArtifact.lastModified()) {
            runCatching {
                val temp = File(cacheDir, ".mirror-$targetSha256-${System.nanoTime()}.tmp")
                java.nio.file.Files.copy(
                    sourceArtifact.toPath(),
                    temp.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
                try {
                    java.nio.file.Files.move(
                        temp.toPath(),
                        destArtifact.toPath(),
                        java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                } catch (_: Throwable) {
                    java.nio.file.Files.move(
                        temp.toPath(),
                        destArtifact.toPath(),
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    )
                }
            }
        }
    }

    private suspend fun stage(repo: String, installed: File, remote: SitePlugin, force: Boolean): PluginUpdateStore.Preparation {
        val revision = listOf(remote.version, remote.fileHash, remote.jarHash, AppConfig.APP_VERSION, PluginBytecodeTransformer.CACHE_VERSION)
            .joinToString(":")
        return updateStore().prepare(
            installed = installed,
            revision = revision,
            force = force,
            download = { archive, cache -> PluginFileUtils.downloadPlugin(repo, remote, archive, cache) },
            verify = { archive, cache ->
                val candidateVersion = RepositoryStorage.readPluginManifest(archive)
                    ?.get("version")?.toString()?.toIntOrNull()
                require(candidateVersion == remote.version) { "Downloaded version disagrees with the update catalog" }
                ExtensionLoader.transpileOrVerify(
                    jarFile = archive,
                    cacheDirectory = cache,
                    forceBypassSecurity = SandboxedPluginManager.isEnabled(),
                    verificationIdentity = installed,
                    persistTrust = false,
                ).jarToLoad
            },
        )
    }

    private fun failedUpdate(plugin: SitePlugin, error: Throwable) = PluginUpdateRecord(
        pluginName = plugin.name,
        version = plugin.version,
        iconUrl = plugin.iconUrl,
        timestamp = System.currentTimeMillis(),
        isSuccess = false,
        errorMessage = error.message ?: error.javaClass.simpleName,
    )
}
