package com.lagradost.cloudstream3.desktop.repo

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.fasterxml.jackson.module.kotlin.readValue
import com.lagradost.cloudstream3.desktop.sandbox.host.PluginLoadFailureException
import com.lagradost.common.logging.AppLogger
import com.lagradost.runtime.loader.PluginDexTranspiler
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

internal class PluginUpdateStore(
    private val extensions: File,
    private val root: File,
    private val cache: File,
) {
    enum class Preparation { STAGED, ALREADY_STAGED, WAITING_FOR_ACTIVATION, REJECTED }

    private enum class Phase { STAGED, SWAPPING, READY, ACTIVATING }

    private data class Record(
        val repository: String,
        val archive: String,
        val previousHash: String,
        val candidateHash: String,
        val revision: String,
        val candidateDirectory: String,
        val artifact: String?,
        val artifactHash: String? = null,
        val phase: Phase = Phase.STAGED,
    )

    private val mapper = jacksonObjectMapper()
    private val locks = Array(16) { Mutex() }
    private val preparationMutex = Mutex()
    private val requestedThisSession = ConcurrentHashMap.newKeySet<String>()

    suspend fun prepare(
        installed: File,
        revision: String,
        force: Boolean,
        download: suspend (archive: File, cache: File) -> File?,
        verify: (archive: File, cache: File) -> File,
    ): Preparation {
        val archive = installed.canonicalFile
        val slot = slotFor(archive) ?: throw IOException("Invalid installed extension path")
        return preparationMutex.withLock {
            val old = readRecord(slot)
            if (old != null && old.phase != Phase.STAGED) return@withLock Preparation.WAITING_FOR_ACTIVATION
            val rejected = File(slot, "rejected")
            if (!force && rejected.isFile && rejected.readText() == revision) return@withLock Preparation.REJECTED
            if (!force && old?.revision == revision) return@withLock Preparation.ALREADY_STAGED

            val originalHash = PluginFileUtils.rawSha256(archive)
            Files.createDirectories(slot.toPath())
            val directory = Files.createTempDirectory(slot.toPath(), "candidate-").toFile()
            val newArchive = File(directory, archive.name)
            val isolatedCache = File(directory, "cache")
            var published = false
            try {
                Files.createDirectories(isolatedCache.toPath())
                val downloaded = download(newArchive, isolatedCache) ?: throw IOException("Download failed")
                check(downloaded.canonicalFile == newArchive.canonicalFile) { "Update was not staged at the requested path" }
                val artifact = try {
                    verify(downloaded, isolatedCache).canonicalFile
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    if (isDeterministicFailure(e)) writeText(rejected, revision)
                    throw IOException("Transpile or verification failed: ${e.message ?: e.javaClass.simpleName}", e)
                }
                check(artifact == downloaded.canonicalFile || artifact.parentFile == isolatedCache.canonicalFile) {
                    "Prepared bytecode escaped the update directory"
                }
                val record = Record(
                    repository = archive.parentFile.name,
                    archive = archive.name,
                    previousHash = originalHash,
                    candidateHash = PluginFileUtils.rawSha256(downloaded),
                    revision = revision,
                    candidateDirectory = directory.name,
                    artifact = artifact.name.takeIf { artifact != downloaded.canonicalFile },
                    artifactHash = artifact.takeIf { it != downloaded.canonicalFile }?.let(PluginFileUtils::rawSha256),
                )
                lockFor(slot).withLock {
                    check(readRecord(slot) == old && PluginFileUtils.rawSha256(archive) == originalHash) {
                        "Installed extension changed during preparation"
                    }
                    writeRecord(slot, record)
                    published = true
                    Files.deleteIfExists(rejected.toPath())
                    old?.let { removeCandidate(slot, it) }
                }
                Preparation.STAGED
            } finally {
                if (!published) directory.deleteRecursively()
            }
        }
    }

    suspend fun applyPending(): Unit = preparationMutex.withLock {
        root.listFiles()?.filter { it.isDirectory }?.forEach { slot ->
            try {
                if (slot.canonicalFile.parentFile != root.canonicalFile) return@forEach
                lockFor(slot).withLock slotLock@{
                    val record = readRecord(slot)
                    slot.listFiles()?.filter {
                        it.name.matches(Regex("candidate-[0-9]+")) && it.name != record?.candidateDirectory &&
                            it.canonicalFile.parentFile == slot.canonicalFile
                    }?.forEach { it.deleteRecursively() }
                    if (record == null) return@slotLock
                    val installed = installedFile(slot, record) ?: return@slotLock
                    if (isUninstalled(installed)) {
                        finish(slot, record)
                        return@slotLock
                    }
                    when (record.phase) {
                        Phase.STAGED -> if (slot.name !in requestedThisSession) install(slot, record, installed)
                        Phase.SWAPPING, Phase.ACTIVATING -> {
                            restore(slot, record, installed, reject = record.phase == Phase.ACTIVATING)
                            AppLogger.w("Restored previous extension after an interrupted update: ${installed.name}")
                        }
                        Phase.READY -> if (!installed.isFile) finish(slot, record)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLogger.e("Could not complete or recover a staged extension update", e)
            }
        }
    }

    suspend fun <T> activate(
        archive: File,
        unloadCandidate: suspend () -> Unit,
        onActivated: () -> Unit = {},
        onRolledBack: () -> Unit = {},
        load: suspend () -> T,
    ): T {
        val slot = slotFor(archive) ?: return load()
        return lockFor(slot).withLock {
            requestedThisSession.add(slot.name)
            val record = readRecord(slot)
            when (record?.phase) {
                null, Phase.STAGED -> load()
                Phase.SWAPPING, Phase.ACTIVATING -> {
                    restore(slot, record, archive, reject = record.phase == Phase.ACTIVATING)
                    load()
                }
                Phase.READY -> withContext(NonCancellable) {
                    if (PluginFileUtils.rawSha256(archive) != record.candidateHash) {
                        // An explicit install or removal superseded this transaction.
                        val installedCache = PluginDexTranspiler.preparedUpdateCache(archive, cache)
                        cacheFiles(archive, installedCache).forEach { Files.deleteIfExists(it.toPath()) }
                        finish(slot, record)
                        return@withContext load()
                    }
                    writeRecord(slot, record.copy(phase = Phase.ACTIVATING))
                    val loaded = try {
                        load()
                    } catch (failure: Exception) {
                        AppLogger.w("Extension update failed to initialize: ${archive.name}")
                        unloadCandidate()
                        restore(slot, record, archive, reject = isDeterministicFailure(failure))
                        return@withContext load().also { onRolledBack() }
                    } catch (failure: LinkageError) {
                        unloadCandidate()
                        restore(slot, record, archive, reject = true)
                        return@withContext load().also { onRolledBack() }
                    }
                    try {
                        finish(slot, record)
                        onActivated()
                    } catch (e: Exception) {
                        AppLogger.e("Could not record extension update activation", e)
                    }
                    loaded
                }
            }
        }
    }

    private fun install(slot: File, record: Record, installed: File) {
        val directory = candidateDirectory(slot, record)
        val candidate = File(directory, record.archive)
        if (!installed.isFile || PluginFileUtils.rawSha256(installed) != record.previousHash) {
            finish(slot, record)
            return
        }
        check(PluginFileUtils.rawSha256(candidate) == record.candidateHash) { "Prepared archive checksum changed" }
        val preparedArtifact = record.artifact?.let {
            val stem = installed.nameWithoutExtension
            check(it == "$stem-jvm.jar" || it == "$stem-secure.jar") { "Invalid prepared artifact name" }
            File(directory, "cache/$it").also { file ->
                check(PluginFileUtils.rawSha256(file) == record.artifactHash) { "Prepared bytecode checksum changed" }
            }
        }
        val backup = File(slot, "backup")
        check(backup.deleteRecursively()) { "Could not reset the staged extension backup" }
        val backupCache = File(backup, "cache")
        val backupMarkers = File(backup, "markers")
        Files.createDirectories(backupCache.toPath())
        Files.createDirectories(backupMarkers.toPath())
        copyAtomically(installed, File(backup, "archive"))
        val installedCache = PluginDexTranspiler.preparedUpdateCache(installed, cache)
        cacheFiles(installed, installedCache).forEach { copyAtomically(it, File(backupCache, it.name)) }
        localMarkers(installed).filter(File::isFile).forEach { copyAtomically(it, File(backupMarkers, it.name)) }
        writeRecord(slot, record.copy(phase = Phase.SWAPPING))
        try {
            copyAtomically(candidate, installed)
            cacheFiles(installed, installedCache).forEach { Files.deleteIfExists(it.toPath()) }
            localMarkers(installed).forEach { Files.deleteIfExists(it.toPath()) }
            preparedArtifact?.let { copyAtomically(it, File(installedCache, it.name)) }
            writeRecord(slot, record.copy(phase = Phase.READY))
        } catch (e: Exception) {
            try {
                restore(slot, record, installed)
            } catch (rollbackFailure: Exception) {
                e.addSuppressed(rollbackFailure)
            }
            throw e
        }
    }

    private fun restore(slot: File, record: Record, installed: File, reject: Boolean = false) {
        val backup = File(slot, "backup")
        val source = File(backup, "archive")
        check(PluginFileUtils.rawSha256(source) == record.previousHash) { "Previous extension backup checksum changed" }
        copyAtomically(source, installed)
        val installedCache = PluginDexTranspiler.preparedUpdateCache(installed, cache)
        cacheFiles(installed, installedCache).forEach { Files.deleteIfExists(it.toPath()) }
        val previousArtifacts = File(backup, "cache").listFiles().orEmpty()
        previousArtifacts.forEach { copyAtomically(it, File(installedCache, it.name)) }
        if (previousArtifacts.isEmpty()) installedCache.delete()
        localMarkers(installed).forEach { Files.deleteIfExists(it.toPath()) }
        File(backup, "markers").listFiles().orEmpty().forEach { copyAtomically(it, File(installed.parentFile, it.name)) }
        if (reject) writeText(File(slot, "rejected"), record.revision)
        finish(slot, record)
    }

    private fun finish(slot: File, record: Record) {
        Files.deleteIfExists(File(slot, "update.json").toPath())
        File(slot, "backup").deleteRecursively()
        removeCandidate(slot, record)
    }

    private fun removeCandidate(slot: File, record: Record) {
        candidateDirectory(slot, record).deleteRecursively()
    }

    private fun candidateDirectory(slot: File, record: Record): File {
        check(record.candidateDirectory.matches(Regex("candidate-[0-9]+"))) { "Invalid update directory" }
        return File(slot, record.candidateDirectory).canonicalFile.also { check(it.parentFile == slot.canonicalFile) }
    }

    private fun cacheFiles(installed: File, installedCache: File): List<File> =
        PluginFileUtils.cacheArtifactsForStem(installed.nameWithoutExtension, installedCache)

    private fun localMarkers(archive: File): List<File> = listOf(
        "${archive.name}.load_failed", "${archive.nameWithoutExtension}.load_failed",
        "${archive.nameWithoutExtension}.d2j_failed",
    ).map { File(archive.parentFile, it) }

    private fun isUninstalled(archive: File): Boolean =
        File(archive.parentFile, "${archive.name}.uninstalled").exists() ||
            File(archive.parentFile, "${archive.nameWithoutExtension}.uninstalled").exists()

    private fun installedFile(slot: File, record: Record): File? {
        val installed = File(File(extensions, record.repository), record.archive).canonicalFile
        return installed.takeIf { slotFor(it)?.canonicalFile == slot.canonicalFile }
    }

    private fun slotFor(archive: File): File? {
        val canonical = archive.canonicalFile
        val repository = canonical.parentFile ?: return null
        if (repository.parentFile != extensions.canonicalFile || canonical.extension !in setOf("cs3", "jar")) return null
        val identity = "${repository.name}/${canonical.name}".toByteArray()
        val key = MessageDigest.getInstance("SHA-256").digest(identity).toHexString()
        return File(root, key)
    }

    private fun lockFor(slot: File): Mutex = locks[(slot.name.hashCode() and Int.MAX_VALUE) % locks.size]
    private fun readRecord(slot: File): Record? =
        File(slot, "update.json").takeIf(File::isFile)?.let { mapper.readValue(it) }

    private fun writeRecord(slot: File, record: Record) =
        writeText(File(slot, "update.json"), mapper.writeValueAsString(record))

    private fun writeText(target: File, text: String) = replaceAtomically(target) { it.writeText(text) }

    private fun copyAtomically(source: File, target: File) = replaceAtomically(target) {
        Files.copy(source.toPath(), it.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
    }

    private fun replaceAtomically(target: File, write: (File) -> Unit) {
        Files.createDirectories(target.parentFile.toPath())
        val temp = Files.createTempFile(target.parentFile.toPath(), ".extension-update-", ".tmp").toFile()
        try {
            write(temp)
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp.toPath())
        }
    }

    private fun isDeterministicFailure(failure: Exception): Boolean {
        if (failure is PluginLoadFailureException) return failure.isPermanent
        return generateSequence<Throwable>(failure) { it.cause }.take(16)
            .none { it is IOException && it !is java.util.zip.ZipException }
    }
}
