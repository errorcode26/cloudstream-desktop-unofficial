package xyz.nulldev.androidcompat.config

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Worker-scoped configuration replacing external HOCON config files.
 * Must point strictly to sandbox-granted directories inside AppContainer.
 */
object MihonCompatConfig {
    @Volatile
    var rootDir: File = File(System.getProperty("java.io.tmpdir"), "mihon-compat")
        private set

    @Volatile
    var packageName: String = "eu.kanade.tachiyomi"

    @Volatile
    var debug: Boolean = false

    @Volatile
    var isDebuggable: Boolean = false

    val systemProperties = ConcurrentHashMap<String, String>()

    fun configureRootDir(dir: File) {
        rootDir = dir
        if (!dir.exists()) {
            dir.mkdirs()
        }
    }

    val appDataRoot: File get() = File(rootDir, "appdata").apply { mkdirs() }
    val externalStorageRoot: File get() = File(rootDir, "extappdata").apply { mkdirs() }
    val prefsSettingsDir: File get() = File(rootDir, "settings").apply { mkdirs() }

    val dataDirPath: String get() = File(appDataRoot, "data").absolutePath
    val filesDirPath: String get() = File(appDataRoot, "files").absolutePath
    val cacheDirPath: String get() = File(appDataRoot, "cache").absolutePath
    val codeCacheDirPath: String get() = File(appDataRoot, "code_cache").absolutePath
    val noBackupFilesDirPath: String get() = File(appDataRoot, "no_backup").absolutePath
    val databasesDirPath: String get() = File(appDataRoot, "databases").absolutePath
    val prefsDirPath: String get() = File(appDataRoot, "shared_prefs").absolutePath
    val externalFilesDirsPaths: List<String> get() = listOf(File(externalStorageRoot, "files").absolutePath)
    val obbDirsPaths: List<String> get() = listOf(File(externalStorageRoot, "obb").absolutePath)
    val externalCacheDirsPaths: List<String> get() = listOf(File(externalStorageRoot, "cache").absolutePath)
    val externalMediaDirsPaths: List<String> get() = listOf(File(externalStorageRoot, "media").absolutePath)
    val downloadCacheDirPath: String get() = File(externalStorageRoot, "downloadCache").absolutePath
    val packageDirPath: String get() = File(rootDir, "packages").absolutePath
}
