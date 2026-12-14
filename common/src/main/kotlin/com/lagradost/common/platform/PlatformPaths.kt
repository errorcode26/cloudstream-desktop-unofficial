package com.lagradost.common.platform

import java.io.File

/**
 * Cross-platform path resolution for the CloudStream Desktop client.
 *
 * Replaces all direct `System.getenv("APPDATA")` calls with proper
 * OS-aware paths that work on Windows, macOS, and Linux.
 *
 * Directory layout per OS:
 *   Windows: %APPDATA%/CloudStreamDesktop/
 *   macOS:   ~/Library/Application Support/CloudStreamDesktop/
 *   Linux:   ~/.local/share/CloudStreamDesktop/
 */
object PlatformPaths {
    enum class OS { WINDOWS, MACOS, LINUX, UNKNOWN }
    enum class Flavor { PORTABLE, INNO_SETUP, MSI }

    val currentOS: OS by lazy {
        val osName = System.getProperty("os.name").lowercase()
        when {
            osName.contains("win") -> OS.WINDOWS
            osName.contains("mac") -> OS.MACOS
            osName.contains("nix") || osName.contains("nux") || osName.contains("aix") -> OS.LINUX
            else -> OS.UNKNOWN
        }
    }

    internal fun resolvePackagedAppRoot(jvmHome: String? = System.getProperty("java.home")): File? = try {
        if (!jvmHome.isNullOrBlank()) {
            val jvmDir = File(jvmHome)
            if (jvmDir.name.equals("runtime", ignoreCase = true)) {
                val parent = jvmDir.parentFile
                // Linux jpackage places the bundled runtime under <appRoot>/lib/runtime.
                if (parent != null && parent.name.equals("lib", ignoreCase = true)) {
                    parent.parentFile ?: parent
                } else {
                    parent
                }
            } else {
                null
            }
        } else {
            null
        }
    } catch (_: Throwable) {
        null
    }

    /** True if running as a self-contained portable application. */
    val isPortable: Boolean by lazy {
        val customDirProp = System.getProperty("cloudstream.data.dir")
        if (!customDirProp.isNullOrBlank()) return@lazy false

        val candidateDirs = listOfNotNull(
            resolvePackagedAppRoot(),
            File(System.getProperty("user.dir")),
        )

        candidateDirs.any { File(it, "portable.txt").exists() || File(it, ".portable").exists() }
    }

    /** Detects whether the current runtime was installed via Inno Setup (EXE), MSI, or is Portable. */
    val installationFlavor: Flavor by lazy {
        if (isPortable) return@lazy Flavor.PORTABLE

        val appRoot = resolvePackagedAppRoot()
        val candidateDirs = listOfNotNull(
            appRoot,
            File(System.getProperty("user.dir")),
        )

        val hasInnoUninstaller = candidateDirs.any {
            File(it, "unins000.exe").exists() || File(it, "unins001.exe").exists()
        }

        if (hasInnoUninstaller) {
            Flavor.INNO_SETUP
        } else if (appRoot != null) {
            Flavor.MSI
        } else {
            Flavor.INNO_SETUP
        }
    }

    /** The base application data directory, OS-aware. */
    val appDataDir: File
        get() {
            val customDirProp = System.getProperty("cloudstream.data.dir")
            if (!customDirProp.isNullOrBlank()) {
                return File(customDirProp).also { it.mkdirs() }
            }
            if (System.getProperty("cloudstream.test.isolated") == "true") {
                throw IllegalStateException(
                    "Refusing defaultAppDataDir fallback while cloudstream.test.isolated=true; set cloudstream.data.dir.",
                )
            }
            return defaultAppDataDir
        }

    internal fun resolveLinuxBaseDataDir(
        xdgDataHome: String? = System.getenv("XDG_DATA_HOME"),
        userHome: String = System.getProperty("user.home").orEmpty(),
    ): File {
        val trimmedXdg = xdgDataHome?.trim()?.takeIf { it.isNotEmpty() }
        if (trimmedXdg != null) {
            val xdgDir = File(trimmedXdg)
            if (xdgDir.isAbsolute) return xdgDir
        }
        return File(userHome, ".local/share")
    }

    private val defaultAppDataDir: File by lazy {
        if (isPortable) {
            val candidateDirs = listOfNotNull(
                resolvePackagedAppRoot(),
                File(System.getProperty("user.dir")),
            )

            for (dir in candidateDirs) {
                if (File(dir, "portable.txt").exists() || File(dir, ".portable").exists()) {
                    return@lazy File(dir, "CloudStreamData").also { it.mkdirs() }
                }
            }
        }

        val basePath =
            when (currentOS) {
                OS.WINDOWS -> {
                    val appData = System.getenv("APPDATA")
                    if (!appData.isNullOrEmpty()) appData else System.getProperty("user.home")
                }
                OS.MACOS -> System.getProperty("user.home") + "/Library/Application Support"
                OS.LINUX -> resolveLinuxBaseDataDir().absolutePath
                OS.UNKNOWN -> System.getProperty("user.home")
            }
        File(basePath, "CloudStreamDesktop").also { it.mkdirs() }
    }

    /** Directory for persistent data store (bookmarks, history, preferences). */
    val dataDir: File
        get() = File(appDataDir, "data").also { if (!it.exists()) it.mkdirs() }

    /** Directory for SharedPreferences JSON files. */
    val sharedPrefsDir: File
        get() = File(appDataDir, "shared_prefs").also { it.mkdirs() }

    /** Directory for isolated AppContainer sandbox runtime, temp files, and worker data. */
    val sandboxDir: File
        get() = File(appDataDir, "Sandbox").also { it.mkdirs() }

    /** Directory for installed extensions/plugins. */
    val extensionsDir: File
        get() = File(appDataDir, "Extensions").also { it.mkdirs() }

    /** Directory for cache files. */
    val cacheDir: File
        get() = File(appDataDir, "cache").also { it.mkdirs() }

    /** Directory for transpiled plugin JVM bytecode, security-patched jars, and translation markers. */
    val pluginCacheDir: File
        get() = File(cacheDir, "plugins").also { it.mkdirs() }

    /** Directory for log files. */
    val logsDir: File
        get() = File(appDataDir, "logs").also { it.mkdirs() }

    /** Directory for extracted MPV shaders. */
    val shadersDir: File
        get() = File(appDataDir, "shaders").also { it.mkdirs() }

    /** Directory for user-provided custom fonts. */
    val fontsDir: File
        get() = File(appDataDir, "fonts").also { it.mkdirs() }

    /** Directory for automatic and manual data/config backups. */
    val backupsDir: File
        get() = File(appDataDir, "backups").also { it.mkdirs() }

    /** Directory for video player screenshots. */
    val screenshotsDir: File
        get() {
            val customPath = com.lagradost.common.storage.DesktopDataStore.getKey<String>("player_screenshot_dir")
            if (!customPath.isNullOrBlank()) {
                val f = File(customPath)
                if (f.exists() || f.mkdirs()) return f
            }
            if (System.getProperty("cloudstream.test.isolated") == "true") {
                return File(appDataDir, "screenshots").also { it.mkdirs() }
            }
            val userHome = System.getProperty("user.home") ?: ""
            val picturesDir = File(userHome, "Pictures")
            val targetDir = if (picturesDir.exists() && picturesDir.isDirectory) {
                File(picturesDir, "CloudStream")
            } else {
                File(appDataDir, "screenshots")
            }
            return targetDir.also { it.mkdirs() }
        }
}
