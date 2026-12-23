package com.lagradost.runtime.loader.stubs

import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.runtime.loader.ExtensionLoader
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.ConcurrentHashMap

/**
 * Bytecode-injected security stub that intercepts and enforces filesystem access boundaries
 * for CloudStream Desktop plugins. Restricts plugins to their isolated storage directory
 * unless explicitly granted by the user.
 */
object PluginFileSecurityStub {
    private const val TAG = "PluginFileSecurity"

    // Thread-safe map of user-granted paths: pluginName -> Set<File>
    private val grantedPaths = ConcurrentHashMap<String, MutableSet<File>>()

    // Allow tests or custom environments to override the base directory
    @Volatile
    var customBaseDir: File? = null

    fun grantAllowedPath(pluginName: String, path: File) {
        grantedPaths.computeIfAbsent(pluginName) { ConcurrentHashMap.newKeySet() }
            .add(path.canonicalFile)
        AppLogger.i("$TAG: Granted path '${path.canonicalPath}' to plugin '$pluginName'")
    }

    fun revokeAllowedPath(pluginName: String, path: File) {
        grantedPaths[pluginName]?.remove(path.canonicalFile)
        AppLogger.i("$TAG: Revoked path '${path.canonicalPath}' from plugin '$pluginName'")
    }

    fun clearGrantedPaths(pluginName: String? = null) {
        if (pluginName != null) {
            grantedPaths.remove(pluginName)
        } else {
            grantedPaths.clear()
        }
    }

    fun getStorageRootForPlugin(pluginName: String): File {
        val base = customBaseDir ?: PlatformPaths.appDataDir
        val safePluginDirName = pluginName
            .replace(Regex("[^a-zA-Z0-9._-]"), "_")
            .replace(Regex("\\.{2,}"), "_")
            .trim('.', '_', ' ')
            .ifBlank { "UnknownPlugin" }
        val extensionsRoot = File(base, "Extensions").canonicalFile
        val root = File(extensionsRoot, "$safePluginDirName/storage").canonicalFile
        require(isPathInside(root, extensionsRoot)) {
            "Plugin Security: Invalid plugin storage path for '$pluginName'"
        }
        if (!root.exists()) {
            root.mkdirs()
        }
        return root
    }

    /**
     * Checks whether [target] canonical path lies inside [jailRoot] directory.
     */
    private fun isPathInside(target: File, jailRoot: File): Boolean {
        var curr: File? = target
        while (curr != null) {
            if (curr == jailRoot) return true
            curr = curr.parentFile
        }
        return false
    }

    /**
     * Validates that [rawPath] points inside the calling plugin's storage directory
     * or a user-granted path. Relative paths are automatically resolved against
     * the plugin's storage root. Returns the validated canonical/absolute path.
     */
    @JvmStatic
    fun checkPath(rawPath: String): String {
        val pluginName = ExtensionLoader.getCallingPluginName() ?: "UnknownPlugin"
        val storageRoot = getStorageRootForPlugin(pluginName)

        val rawFile = File(rawPath)
        val target = if (rawFile.isAbsolute) {
            rawFile.canonicalFile
        } else {
            File(storageRoot, rawPath).canonicalFile
        }

        // Check if inside default plugin storage
        if (isPathInside(target, storageRoot)) {
            return target.absolutePath
        }

        // Check if inside any explicitly granted paths for this plugin
        val pluginGrants = grantedPaths[pluginName]
        if (pluginGrants != null) {
            for (granted in pluginGrants) {
                if (isPathInside(target, granted)) {
                    return target.absolutePath
                }
            }
        }

        // If the plugin accesses the global app files or cache directory (e.g. via Context.filesDir or Context.cacheDir),
        // transparently isolate and redirect into this plugin's dedicated storage folder.
        val base = customBaseDir ?: PlatformPaths.appDataDir
        val globalFilesDir = File(base, "files").canonicalFile
        val globalCacheDir = File(base, "cache").canonicalFile

        if (isPathInside(target, globalFilesDir)) {
            val relPath = try {
                target.relativeTo(globalFilesDir).path
            } catch (_: Throwable) {
                target.name
            }
            val isolatedTarget = if (relPath.isEmpty()) {
                File(storageRoot, "files").canonicalFile
            } else {
                File(storageRoot, "files/$relPath").canonicalFile
            }
            if (relPath.isEmpty() || !isolatedTarget.name.contains('.')) {
                isolatedTarget.mkdirs()
            } else {
                isolatedTarget.parentFile?.mkdirs()
            }
            AppLogger.d("$TAG: Isolated access from global filesDir to plugin storage for '$pluginName': '$target' -> '$isolatedTarget'")
            return isolatedTarget.absolutePath
        }

        if (isPathInside(target, globalCacheDir)) {
            val relPath = try {
                target.relativeTo(globalCacheDir).path
            } catch (_: Throwable) {
                target.name
            }
            val isolatedTarget = if (relPath.isEmpty()) {
                File(storageRoot, "cache").canonicalFile
            } else {
                File(storageRoot, "cache/$relPath").canonicalFile
            }
            if (relPath.isEmpty() || !isolatedTarget.name.contains('.')) {
                isolatedTarget.mkdirs()
            } else {
                isolatedTarget.parentFile?.mkdirs()
            }
            AppLogger.d("$TAG: Isolated access from global cacheDir to plugin storage for '$pluginName': '$target' -> '$isolatedTarget'")
            return isolatedTarget.absolutePath
        }

        AppLogger.w("$TAG: Blocked unauthorized file access to '$rawPath' (resolved: '$target') by plugin '$pluginName'")
        throw SecurityException(
            "Plugin File Security: Access to '$rawPath' (resolved: '$target') is blocked. " +
                "Plugin '$pluginName' is restricted to its storage directory '$storageRoot'.",
        )
    }

    /**
     * Validates an existing [File] object before stream creation or filesystem inspection.
     */
    @JvmStatic
    fun checkFile(file: File): File {
        val verifiedPath = checkPath(file.path)
        return File(verifiedPath)
    }

    /**
     * Validates a parent-child path combination.
     */
    @JvmStatic
    fun checkParentChild(parent: String, child: String): String {
        return checkPath(File(parent, child).path)
    }

    /**
     * Validates a File parent and String child combination.
     */
    @JvmStatic
    fun checkFileChild(parent: File, child: String): File {
        val combined = File(parent, child)
        return File(checkPath(combined.path))
    }

    @JvmStatic
    fun checkFileChildPath(parent: File, child: String): String {
        return checkPath(File(parent, child).path)
    }

    /**
     * Validates a URI before File creation.
     */
    @JvmStatic
    fun checkUri(uri: URI): URI {
        val file = File(uri)
        checkPath(file.path)
        return uri
    }

    /**
     * Intercepts java.nio.file.Paths.get and Path.of.
     */
    @JvmStatic
    fun getPath(first: String, vararg more: String): Path {
        val rawPath = if (more.isEmpty()) {
            first
        } else {
            Paths.get(first, *more).toString()
        }
        val safePath = checkPath(rawPath)
        return Paths.get(safePath)
    }

    private fun resolveTempDir(directory: File?): Path {
        if (directory != null) {
            return Paths.get(checkPath(directory.path))
        }
        val pluginName = ExtensionLoader.getCallingPluginName() ?: "UnknownPlugin"
        val defaultTmp = if (customBaseDir == null && System.getProperty("cloudstream.sandbox.worker") == "true") {
            val sysTmp = System.getProperty("java.io.tmpdir")
            if (!sysTmp.isNullOrBlank()) File(sysTmp) else File(getStorageRootForPlugin(pluginName), "tmp")
        } else {
            File(getStorageRootForPlugin(pluginName), "tmp")
        }
        if (!defaultTmp.exists()) {
            defaultTmp.mkdirs()
        }
        return defaultTmp.toPath()
    }

    @JvmStatic
    fun createTempFile(prefix: String, suffix: String?): File = createTempFile(prefix, suffix, null)

    @JvmStatic
    fun createTempFile(prefix: String, suffix: String?, directory: File?): File {
        if (prefix.length < 3) {
            throw IllegalArgumentException("Prefix string \"$prefix\" too short: length must be at least 3")
        }
        val effectiveSuffix = suffix ?: ".tmp"
        val dirPath = resolveTempDir(directory)
        return try {
            Files.createTempFile(dirPath, prefix, effectiveSuffix).toFile()
        } catch (e: InvalidPathException) {
            throw IllegalArgumentException("Invalid temp file prefix or suffix", e)
        }
    }

    @JvmStatic
    fun createTempFileKt(prefix: String, suffix: String?, directory: File?): File =
        createTempFile(prefix, suffix, directory)

    @JvmStatic
    fun createTempFileKtDefault(
        prefix: String?,
        suffix: String?,
        directory: File?,
        mask: Int,
        marker: Any?,
    ): File {
        val p = if ((mask and 1) != 0) "tmp" else (prefix ?: "")
        val s = if ((mask and 2) != 0) null else suffix
        val d = if ((mask and 4) != 0) null else directory
        return createTempFile(p, s, d)
    }

    @JvmStatic
    fun createTempDirKt(prefix: String, suffix: String?, directory: File?): File {
        if (prefix.length < 3) {
            throw IllegalArgumentException("Prefix string \"$prefix\" too short: length must be at least 3")
        }
        val dirPath = resolveTempDir(directory)
        return try {
            Files.createTempDirectory(dirPath, prefix).toFile()
        } catch (e: InvalidPathException) {
            throw IllegalArgumentException("Invalid temp directory prefix", e)
        }
    }

    @JvmStatic
    fun createTempDirKtDefault(
        prefix: String?,
        suffix: String?,
        directory: File?,
        mask: Int,
        marker: Any?,
    ): File {
        val p = if ((mask and 1) != 0) "tmp" else (prefix ?: "")
        val s = if ((mask and 2) != 0) null else suffix
        val d = if ((mask and 4) != 0) null else directory
        return createTempDirKt(p, s, d)
    }
}
