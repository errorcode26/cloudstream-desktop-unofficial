package com.lagradost.cloudstream3.desktop.init

import java.io.Closeable
import java.io.File
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlin.system.exitProcess

/**
 * Prevents multiple app instances from running concurrently against the same data directory.
 * Uses an OS-backed FileLock so crashes never leave stale locks behind.
 */
object SingleInstanceGuard {
    private const val LOCK_FILE_NAME = ".instance.lock"
    private const val PID_FILE_NAME = ".instance.pid"
    private val heldLockFiles = mutableSetOf<File>()

    class Handle internal constructor(
        private val channel: FileChannel,
        private val lock: FileLock,
        val lockFile: File,
    ) : Closeable {
        private var closed = false

        override fun close() {
            synchronized(SingleInstanceGuard) {
                if (closed) return
                closed = true
                runCatching { Files.deleteIfExists(pidFile(lockFile).toPath()) }
                runCatching {
                    if (lock.isValid) lock.release()
                }
                runCatching { channel.close() }
                heldLockFiles.remove(lockFile)
            }
        }
    }

    @Volatile
    private var activeHandle: Handle? = null

    @Volatile
    private var shutdownHookRegistered = false

    @Synchronized
    fun tryAcquire(dataDir: File): Handle? {
        dataDir.mkdirs()
        val lockFile = File(dataDir, LOCK_FILE_NAME).canonicalFile
        // Closing a second channel to the same file can release process-owned locks on Unix.
        if (lockFile in heldLockFiles) return null
        val channel = FileChannel.open(
            lockFile.toPath(),
            StandardOpenOption.CREATE,
            StandardOpenOption.WRITE,
        )
        val lock = try {
            channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        } catch (t: Throwable) {
            runCatching { channel.close() }
            throw t
        }
        if (lock == null) {
            runCatching { channel.close() }
            return null
        }

        heldLockFiles.add(lockFile)
        // Windows prevents other processes from reading an exclusively locked file.
        // Keep the diagnostic PID in a separate file for the lifetime of the lock.
        runCatching {
            Files.writeString(pidFile(lockFile).toPath(), "${ProcessHandle.current().pid()}\n", StandardCharsets.UTF_8)
        }
        return Handle(channel = channel, lock = lock, lockFile = lockFile)
    }

    fun acquireOrExit(dataDir: File) {
        if (activeHandle != null) return
        val handle = try {
            tryAcquire(dataDir)
        } catch (t: Throwable) {
            System.err.println("SingleInstanceGuard: Lock probe skipped (${t.message ?: t.javaClass.simpleName}).")
            return
        }
        if (handle == null) {
            val pid = readLockOwnerPid(File(dataDir, LOCK_FILE_NAME))
            val pidDetail = pid?.let { " (PID $it)" }.orEmpty()
            System.err.println(
                "CloudStream Desktop is already running$pidDetail for data dir '${dataDir.absolutePath}'. Exiting.",
            )
            System.err.flush()
            exitProcess(0)
        }
        activeHandle = handle
        if (!shutdownHookRegistered) {
            shutdownHookRegistered = true
            Runtime.getRuntime().addShutdownHook(
                Thread({ release() }, "cs3-instance-lock-release"),
            )
        }
    }

    fun release() {
        val handle = activeHandle ?: return
        activeHandle = null
        handle.close()
    }

    private fun pidFile(lockFile: File): File = File(lockFile.parentFile, PID_FILE_NAME)

    internal fun readLockOwnerPid(lockFile: File): Long? = runCatching {
        Files.readString(pidFile(lockFile).toPath(), StandardCharsets.UTF_8).trim().toLongOrNull()
    }.getOrNull()
}
