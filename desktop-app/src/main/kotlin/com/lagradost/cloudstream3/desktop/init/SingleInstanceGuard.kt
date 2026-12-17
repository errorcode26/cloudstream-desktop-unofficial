package com.lagradost.cloudstream3.desktop.init

import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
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

    class Handle internal constructor(
        private val channel: FileChannel,
        private val lock: FileLock,
        val lockFile: File,
    ) : Closeable {
        @Volatile
        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            runCatching {
                if (lock.isValid) lock.release()
            }
            runCatching { channel.close() }
        }
    }

    @Volatile
    private var activeHandle: Handle? = null

    @Volatile
    private var shutdownHookRegistered = false

    fun tryAcquire(dataDir: File): Handle? {
        dataDir.mkdirs()
        val lockFile = File(dataDir, LOCK_FILE_NAME)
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

        runCatching {
            channel.truncate(0L)
            val payload = "${ProcessHandle.current().pid()}\n".toByteArray(StandardCharsets.UTF_8)
            channel.write(ByteBuffer.wrap(payload))
            channel.force(true)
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

    internal fun readLockOwnerPid(lockFile: File): Long? = runCatching {
        if (!lockFile.isFile) return@runCatching null
        Files.readString(lockFile.toPath(), StandardCharsets.UTF_8).trim().toLongOrNull()
    }.getOrNull()
}
