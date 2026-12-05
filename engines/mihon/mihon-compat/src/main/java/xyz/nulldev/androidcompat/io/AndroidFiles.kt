package xyz.nulldev.androidcompat.io

import xyz.nulldev.androidcompat.config.MihonCompatConfig
import java.io.File

/**
 * Android file constants scoped to the sandboxed worker configuration.
 */
class AndroidFiles {
    val dataDir: File get() = registerFile(MihonCompatConfig.dataDirPath)
    val filesDir: File get() = registerFile(MihonCompatConfig.filesDirPath)
    val noBackupFilesDir: File get() = registerFile(MihonCompatConfig.noBackupFilesDirPath)
    val externalFilesDirs: List<File> get() = MihonCompatConfig.externalFilesDirsPaths.map { registerFile(it) }
    val obbDirs: List<File> get() = MihonCompatConfig.obbDirsPaths.map { registerFile(it) }
    val cacheDir: File get() = registerFile(MihonCompatConfig.cacheDirPath)
    val codeCacheDir: File get() = registerFile(MihonCompatConfig.codeCacheDirPath)
    val externalCacheDirs: List<File> get() = MihonCompatConfig.externalCacheDirsPaths.map { registerFile(it) }
    val externalMediaDirs: List<File> get() = MihonCompatConfig.externalMediaDirsPaths.map { registerFile(it) }
    val rootDir: File get() = MihonCompatConfig.appDataRoot
    val externalStorageDir: File get() = MihonCompatConfig.externalStorageRoot
    val downloadCacheDir: File get() = registerFile(MihonCompatConfig.downloadCacheDirPath)
    val databasesDir: File get() = registerFile(MihonCompatConfig.databasesDirPath)
    val prefsDir: File get() = registerFile(MihonCompatConfig.prefsDirPath)
    val packagesDir: File get() = registerFile(MihonCompatConfig.packageDirPath)

    fun registerFile(file: String): File =
        File(file).apply {
            mkdirs()
        }
}
