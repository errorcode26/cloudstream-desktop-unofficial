@file:Suppress("ktlint:standard:property-naming")

package com.lagradost.cloudstream3.desktop.player

import com.lagradost.common.logging.AppLogger
import com.sun.jna.Library
import com.sun.jna.Pointer
import com.sun.jna.Structure

interface MpvLibrary : Library {
    fun mpv_create(): Pointer?
    fun mpv_initialize(handle: Pointer): Int
    fun mpv_set_option_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property_string(ctx: Pointer, name: String): Pointer?
    fun mpv_set_property_string(ctx: Pointer, name: String, data: String): Int
    fun mpv_get_property(ctx: Pointer, name: String, format: Int, data: Pointer): Int
    fun mpv_command_string(ctx: Pointer, args: String): Int
    fun mpv_command(ctx: Pointer, args: Array<String?>): Int
    fun mpv_observe_property(ctx: Pointer, reply_userdata: Long, name: String, format: Int): Int
    fun mpv_wait_event(ctx: Pointer, timeout: Double): Pointer?
    fun mpv_wakeup(ctx: Pointer)
    fun mpv_request_log_messages(ctx: Pointer, min_level: String): Int
    fun mpv_free(data: Pointer)
    fun mpv_terminate_destroy(handle: Pointer)

    @Suppress("ktlint:standard:property-naming")
    @Structure.FieldOrder("event_id", "error", "reply_userdata", "data")
    open class MpvEvent(p: Pointer? = null) : Structure(p) {
        @JvmField var event_id: Int = 0

        @JvmField var error: Int = 0

        @JvmField var reply_userdata: Long = 0

        @JvmField var data: Pointer? = null
        init {
            p?.let { read() }
        }
    }

    @Structure.FieldOrder("name", "format", "data")
    open class MpvEventProperty(p: Pointer? = null) : Structure(p) {
        @JvmField var name: String? = null

        @JvmField var format: Int = 0

        @JvmField var data: Pointer? = null
        init {
            p?.let { read() }
        }
    }

    @Structure.FieldOrder("reason", "error", "playlist_entry_id", "playlist_insert_id", "playlist_insert_num_entries")
    open class MpvEventEndFile(p: Pointer? = null) : Structure(p) {
        @JvmField var reason: Int = 0

        @JvmField var error: Int = 0

        @JvmField var playlist_entry_id: Long = 0

        @JvmField var playlist_insert_id: Long = 0

        @JvmField var playlist_insert_num_entries: Int = 0
        init {
            p?.let { read() }
        }
    }

    @Structure.FieldOrder("prefix", "level", "text", "log_level")
    open class MpvEventLogMessage(p: Pointer? = null) : Structure(p) {
        @JvmField var prefix: String? = null

        @JvmField var level: String? = null

        @JvmField var text: String? = null

        @JvmField var log_level: Int = 0
        init {
            p?.let { read() }
        }
    }

    companion object {
        fun getPropertyString(ctx: Pointer, name: String): String? {
            return try {
                val lib = instanceOrNull ?: return null
                val ptr = lib.mpv_get_property_string(ctx, name) ?: return null
                val str = ptr.getString(0)
                lib.mpv_free(ptr)
                str
            } catch (t: Throwable) {
                null
            }
        }

        fun getPropertyDouble(ctx: Pointer, name: String, fallback: Double = -1.0): Double {
            return try {
                val str = getPropertyString(ctx, name) ?: return fallback
                str.replace(",", ".").toDoubleOrNull() ?: fallback
            } catch (t: Throwable) {
                AppLogger.e("DEBUG_MPV: getPropertyDouble failed for $name: ${t.stackTraceToString()}")
                fallback
            }
        }

        private fun osResourceFolder(): String = when (com.lagradost.common.platform.PlatformPaths.currentOS) {
            com.lagradost.common.platform.PlatformPaths.OS.WINDOWS -> "windows"
            com.lagradost.common.platform.PlatformPaths.OS.MACOS -> "macos"
            com.lagradost.common.platform.PlatformPaths.OS.LINUX -> "linux"
            else -> "windows"
        }

        private fun libraryFileNames(): List<String> = when (com.lagradost.common.platform.PlatformPaths.currentOS) {
            com.lagradost.common.platform.PlatformPaths.OS.WINDOWS -> listOf("libmpv-2.dll", "mpv-2.dll", "mpv-1.dll")
            com.lagradost.common.platform.PlatformPaths.OS.MACOS -> listOf("libmpv.dylib", "libmpv.2.dylib")
            else -> listOf("libmpv.so.2", "libmpv.so.1", "libmpv.so")
        }

        fun candidateSearchDirs(): List<java.io.File> {
            val osDir = osResourceFolder()
            val resDir = System.getProperty("compose.application.resources.dir")
            val userDir = System.getProperty("user.dir")
            return listOfNotNull(
                resDir?.let { java.io.File(it, "$osDir/mpv") },
                resDir?.let { java.io.File(it, "mpv") },
                java.io.File("appResources/$osDir/mpv"),
                java.io.File("desktop-app/appResources/$osDir/mpv"),
                java.io.File("appResources/mpv"),
                java.io.File("desktop-app/appResources/mpv"),
                java.io.File("desktop-app/mpv"),
                java.io.File("mpv"),
                userDir?.let { java.io.File(it, "desktop-app/appResources/$osDir/mpv") },
                userDir?.let { java.io.File(it, "appResources/$osDir/mpv") },
            ).filter { it.isDirectory }.distinctBy { it.absolutePath }
        }

        fun findLibraryFile(): java.io.File? {
            val names = libraryFileNames()
            for (dir in candidateSearchDirs()) {
                for (name in names) {
                    val f = java.io.File(dir, name)
                    if (f.isFile && f.exists()) return f.absoluteFile
                }
            }
            return null
        }

        private val loadLock = Any()

        @Volatile
        private var cachedInstance: MpvLibrary? = null

        @Volatile
        var lastLoadError: String? = null
            private set

        @Volatile
        var loadedLibraryName: String? = null
            private set

        private fun libraryTargetNames(): List<String> = when (com.lagradost.common.platform.PlatformPaths.currentOS) {
            com.lagradost.common.platform.PlatformPaths.OS.LINUX -> listOf("libmpv.so.2", "libmpv.so.1", "mpv", "libmpv")
            com.lagradost.common.platform.PlatformPaths.OS.MACOS -> listOf("libmpv.2.dylib", "libmpv.dylib", "mpv", "libmpv")
            else -> listOf("libmpv-2", "mpv-2", "mpv-1", "mpv", "libmpv", "mpv-3.dll")
        }

        private fun cleanJnaLoadError(raw: String?): String {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return "Unavailable"
            val resPathIdx = trimmed.indexOf(" in resource path (")
            val concise = if (resPathIdx >= 0) {
                trimmed.substring(0, resPathIdx)
            } else {
                trimmed
            }
            return concise.replace('\n', ' ').replace(Regex("\\s+"), " ").take(220)
        }

        private fun attemptLoad(
            candidateDirs: List<java.io.File>,
            targets: List<String>,
            names: List<String>,
            errors: MutableList<String>,
        ): MpvLibrary? {
            for (dir in candidateDirs) {
                for (name in names) {
                    val f = java.io.File(dir, name)
                    if (f.isFile && f.exists()) {
                        try {
                            val loaded = com.sun.jna.Native.load(f.absolutePath, MpvLibrary::class.java) as MpvLibrary
                            loadedLibraryName = f.absolutePath
                            lastLoadError = null
                            AppLogger.i("Player:MPV", "Successfully loaded native mpv library directly: ${f.absolutePath}")
                            return loaded
                        } catch (e: Throwable) {
                            val msg = "${f.name}: ${cleanJnaLoadError(e.message ?: e.javaClass.simpleName)}"
                            errors += msg
                            AppLogger.d("Player:MPV", "Direct load error for $msg")
                        }
                    }
                }
            }

            // Fallback to JNA target name resolution
            for (target in targets) {
                try {
                    val loaded = com.sun.jna.Native.load(target, MpvLibrary::class.java) as MpvLibrary
                    loadedLibraryName = target
                    lastLoadError = null
                    AppLogger.i("Player:MPV", "Successfully loaded native mpv library: $target")
                    return loaded
                } catch (e: UnsatisfiedLinkError) {
                    val msg = "$target: ${cleanJnaLoadError(e.message ?: "UnsatisfiedLinkError")}"
                    errors += msg
                    AppLogger.d("Player:MPV", "Failed to load native mpv library $msg")
                } catch (e: IllegalArgumentException) {
                    AppLogger.d("Player:MPV", "Illegal arg for native mpv library $target: ${e.message}")
                } catch (e: Throwable) {
                    val msg = "$target: ${cleanJnaLoadError(e.message ?: e.javaClass.simpleName)}"
                    errors += msg
                    AppLogger.d("Player:MPV", "Error loading native mpv library $msg")
                }
            }
            return null
        }

        private fun loadOrGetInstance(): MpvLibrary? {
            cachedInstance?.let { return it }
            val result = synchronized(loadLock) {
                cachedInstance?.let { return it }

                val candidateDirs = candidateSearchDirs()
                val targets = libraryTargetNames()

                for (dir in candidateDirs) {
                    for (target in targets) {
                        try {
                            com.sun.jna.NativeLibrary.addSearchPath(target, dir.absolutePath)
                        } catch (_: Throwable) {}
                    }
                }

                val errors = mutableListOf<String>()
                val names = libraryFileNames()
                var loaded = attemptLoad(candidateDirs, targets, names, errors)
                if (loaded == null &&
                    com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current
                        .tryRecoverMpvDependencies(candidateDirs)
                ) {
                    errors.clear()
                    loaded = attemptLoad(candidateDirs, targets, names, errors)
                }

                if (loaded == null) {
                    val primaryErr = errors.firstOrNull {
                        it.contains("cannot open shared object", ignoreCase = true)
                    } ?: errors.firstOrNull() ?: "No matching libmpv library found in bundled paths or system directories."
                    lastLoadError = primaryErr
                } else {
                    cachedInstance = loaded
                }
                loaded
            }
            if (result != null) {
                runCatching {
                    com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current.onBeforeMpvInit()
                }
            }
            return result
        }

        val instanceOrNull: MpvLibrary?
            get() = loadOrGetInstance()

        val isAvailable: Boolean
            get() = instanceOrNull != null

        fun probeFailureDetails(): String {
            val err = lastLoadError
            com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current
                .diagnoseMpvLoadError(err)
                ?.let { return it }
            return when (com.lagradost.common.platform.PlatformPaths.currentOS) {
                com.lagradost.common.platform.PlatformPaths.OS.LINUX -> buildString {
                    append("Missing MPV library (libmpv.so.2) — install libmpv2 / mpv-libs / mpv")
                    if (!err.isNullOrBlank()) {
                        append(" (").append(err).append(')')
                    }
                }
                else -> buildString {
                    append("MPV library not found")
                    if (!err.isNullOrBlank()) {
                        append(": ").append(err)
                    }
                }
            }
        }

        val INSTANCE: MpvLibrary
            get() = instanceOrNull ?: throw RuntimeException(
                "Failed to load native MPV library (${
                    com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current
                        .diagnoseMpvLoadError(lastLoadError)
                        ?: lastLoadError
                        ?: "unavailable"
                }).",
            )
    }
}
