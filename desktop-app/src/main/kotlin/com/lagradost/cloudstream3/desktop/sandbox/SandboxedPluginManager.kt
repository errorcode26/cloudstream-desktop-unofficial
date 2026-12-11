package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.desktop.sandbox.host.SandboxedPluginHost
import com.lagradost.cloudstream3.desktop.sandbox.proxy.SandboxedMainApiProxy
import com.lagradost.common.logging.AppLogger
import java.io.Closeable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Singleton supervisor managing the lifecycle of the low-privilege sandboxed JVM host.
 */
class SandboxedDummyPlugin(jarPath: String) : com.lagradost.cloudstream3.plugins.Plugin() {
    init {
        this.filename = jarPath
    }
}

object SandboxedPluginManager : Closeable {

    init {
        initSandboxInterceptor()
    }

    fun initSandboxInterceptor() {
        if (!isEnabled()) return
        com.lagradost.runtime.loader.ExtensionLoader.sandboxLoadInterceptor = { jarFile, forceRetry ->
            val proxies = kotlinx.coroutines.runBlocking {
                loadPlugin(jarFile, forceRetry = forceRetry)
            }
            val dummy = SandboxedDummyPlugin(jarFile.absolutePath)
            val canonical = try { jarFile.canonicalPath } catch (e: Throwable) {
                AppLogger.d("SandboxedPluginManager", "Canonical path fallback for ${jarFile.name}: ${e.message}")
                jarFile.absolutePath
            }
            com.lagradost.runtime.loader.ExtensionLoader.plugins[canonical] = dummy
            com.lagradost.runtime.loader.ExtensionLoader.plugins[jarFile.absolutePath] = dummy
            dummy
        }
        com.lagradost.runtime.loader.ExtensionLoader.sandboxUnloadInterceptor = { jarFile ->
            kotlinx.coroutines.runBlocking {
                try {
                    unloadPlugin(jarFile)
                } catch (e: Throwable) {
                    AppLogger.d("SandboxedPluginManager", "Sandbox unload interceptor fallback for ${jarFile.name}: ${e.message}")
                }
            }
        }
        AppLogger.i("SandboxedPluginManager", "Universal Sandbox Load & Unload Interceptors installed on ExtensionLoader.")
    }

    private val registeredProxies = ConcurrentHashMap<String, MutableList<SandboxedMainApiProxy>>()

    private val hostLock = Any()
    @Volatile
    private var activeHost: SandboxedPluginHost? = null

    fun isSupported(): Boolean =
        com.lagradost.cloudstream3.desktop.platform.sandbox.DesktopSandboxBackends.default.isSupported

    /**
     * AppContainer sandboxing is mandatory on supported platforms. The former
     * sandbox toggle preference has been removed; non-Windows builds keep
     * in-process loading because AppContainer does not exist there.
     */
    fun isEnabled(): Boolean = isSupported()

    suspend fun warmup() {
        if (!isEnabled()) return
        getHost().start()
    }

    fun setPrimaryPlugins(jarFiles: Collection<File>) {
        if (!isEnabled()) return
        getHost().setPrimaryPlugins(jarFiles)
    }

    fun getHost(): SandboxedPluginHost {
        return activeHost ?: synchronized(hostLock) {
            activeHost ?: SandboxedPluginHost().also { activeHost = it }
        }
    }

    internal suspend fun captureWorkerMemory() = activeHost?.captureWorkerMemory()

    fun isPluginLoadedInWorker(jarFile: File): Boolean =
        activeHost?.isJarLoadedInWorker(jarFile) == true

    fun isProviderResident(api: MainAPI): Boolean {
        if (api is com.lagradost.cloudstream3.desktop.data.providers.LazyPluginProvider) return false
        val src = api.sourcePlugin
        if (src.isNullOrBlank() || src == "built-in") return true
        if (!isEnabled()) {
            return com.lagradost.runtime.loader.ExtensionLoader.isPluginLoaded(src)
        }
        val host = activeHost ?: return false
        return host.isProviderResident(api.name, src)
    }

    fun lookupProvidersForJar(jarFile: File): List<String> =
        activeHost?.lookupProvidersForJar(jarFile).orEmpty()

    suspend fun loadPlugin(jarFile: File, forceRetry: Boolean = false): List<MainAPI> {
        return com.lagradost.cloudstream3.desktop.repo.PluginUpdateEngine.activateWithRollback(
            archive = jarFile,
            unloadCandidate = { unloadPlugin(jarFile) },
        ) { loadPluginOnce(jarFile, forceRetry) }
    }

    private suspend fun loadPluginOnce(jarFile: File, forceRetry: Boolean): List<MainAPI> {
        val host = getHost()

        val allMetadata = try {
            host.loadPlugin(jarFile, forceRetry = forceRetry)
        } catch (e: com.lagradost.cloudstream3.desktop.sandbox.host.PluginLoadFailureException) {
            throw e
        } catch (e: Throwable) {
            AppLogger.e("SandboxedPluginManager", "Failed to load plugin in sandbox: ${jarFile.name} (${e.message})", e)
            throw SecurityException("AppContainer plugin sandbox failed for '${jarFile.name}': ${e.message}", e)
        }
        if (allMetadata == null) {
            AppLogger.e("SandboxedPluginManager", "Plugin sandbox rejected '${jarFile.name}'. Fallback to in-process execution is permanently disabled.")
            throw SecurityException("AppContainer plugin sandbox rejected '${jarFile.name}'. In-process execution is permanently forbidden.")

        }

        try {
            val manifest = com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.readPluginManifest(jarFile)
            val internalName = manifest?.get("internalName")?.toString()?.takeIf { it.isNotBlank() }
                ?: manifest?.get("name")?.toString()?.takeIf { it.isNotBlank() }
                ?: jarFile.nameWithoutExtension.removeSuffix("-jvm").removeSuffix("-secure")
            com.lagradost.runtime.loader.ExtensionLoader.scanAllXmlPreferences(jarFile, internalName)
        } catch (e: Throwable) {
            AppLogger.d("SandboxedPluginManager", "Failed scanning XML preferences for ${jarFile.name}: ${e.message}")
        }

        val canonicalPath = try { jarFile.canonicalPath } catch (e: Throwable) {
            AppLogger.d("SandboxedPluginManager", "Canonical path fallback for ${jarFile.name}: ${e.message}")
            jarFile.absolutePath
        }

        // Find providers corresponding to this jar
        val matchingMeta = allMetadata.filter { meta ->
            meta.sourcePlugin == jarFile.absolutePath || meta.sourcePlugin == canonicalPath
        }.ifEmpty {
            val existingNames = APIHolder.allProviders.map { it.name }.toSet()
            allMetadata.filter { it.name !in existingNames }
        }

        val proxies = matchingMeta.map { meta ->
            SandboxedMainApiProxy(
                metadata = meta.copy(sourcePlugin = jarFile.absolutePath),
                host = host
            )
        }

        synchronized(APIHolder.allProviders) {
            proxies.forEach { proxy ->
                APIHolder.allProviders.removeAll { it.name == proxy.name }
                APIHolder.allProviders.add(proxy)
                APIHolder.addPluginMapping(proxy)
            }
        }
        com.lagradost.runtime.loader.ExtensionLoader.registerMasterProviders(proxies)
        com.lagradost.runtime.loader.ExtensionLoader.filterActiveProviders()

        registeredProxies[canonicalPath] = proxies.toMutableList()
        val dummy = SandboxedDummyPlugin(jarFile.absolutePath)
        com.lagradost.runtime.loader.ExtensionLoader.plugins[canonicalPath] = dummy
        com.lagradost.runtime.loader.ExtensionLoader.plugins[jarFile.absolutePath] = dummy
        AppLogger.i("SandboxedPluginManager", "Loaded ${proxies.size} sandboxed provider(s) for ${jarFile.name}")
        return proxies
    }

    suspend fun unloadPlugin(jarFile: File) {
        val canonicalPath = try { jarFile.canonicalPath } catch (e: Throwable) {
            AppLogger.d("SandboxedPluginManager", "Canonical path fallback on unload for ${jarFile.name}: ${e.message}")
            jarFile.absolutePath
        }
        val paths = setOf(jarFile.absolutePath, canonicalPath)

        val removedProxies = (registeredProxies.remove(canonicalPath) ?: emptyList()) +
            (registeredProxies.remove(jarFile.absolutePath) ?: emptyList())
        val namesToRemove = removedProxies.map { it.name }.toSet()
        synchronized(APIHolder.allProviders) {
            APIHolder.allProviders.removeIf { it.name in namesToRemove || it.sourcePlugin in paths }
            removedProxies.forEach { proxy ->
                APIHolder.removePluginMapping(proxy)
            }
        }
        com.lagradost.runtime.loader.ExtensionLoader.unregisterMasterProviders(namesToRemove, paths)
        com.lagradost.runtime.loader.ExtensionLoader.filterActiveProviders()

        paths.forEach { path ->
            com.lagradost.runtime.loader.ExtensionLoader.plugins.remove(path)

        }

        activeHost?.unloadPlugin(jarFile)
        AppLogger.i("SandboxedPluginManager", "Unloaded sandboxed plugin: ${jarFile.name}")
    }

    suspend fun syncSettings(settings: Map<String, String>, removedKeys: Collection<String> = emptyList()) {
        if (!isEnabled()) return
        val host = activeHost ?: return
        try {
            host.syncSettings(settings, removedKeys)
        } catch (e: Throwable) {
            AppLogger.d("SandboxedPluginManager", "Failed to sync settings: ${e.message}")
        }
    }

    suspend fun syncClonedSites(clonedSitesJson: String) {
        if (!isEnabled()) return
        val host = getHost()
        try {
            val updatedMetadata = host.syncClonedSites(clonedSitesJson) ?: return
            synchronized(APIHolder.allProviders) {
                val existingClones = APIHolder.allProviders.filter { !it.canBeOverridden }
                existingClones.forEach { clone ->
                    APIHolder.allProviders.remove(clone)
                    APIHolder.removePluginMapping(clone)
                }

                val clonedMetas = updatedMetadata.filter { !it.canBeOverridden }
                clonedMetas.forEach { meta ->
                    val proxy = com.lagradost.cloudstream3.desktop.sandbox.proxy.SandboxedMainApiProxy(metadata = meta, host = host)
                    APIHolder.allProviders.add(proxy)
                    APIHolder.addPluginMapping(proxy)
                }
            }
            AppLogger.i("SandboxedPluginManager", "Synchronized cloned sites with worker (${APIHolder.allProviders.count { !it.canBeOverridden }} clones active)")
        } catch (e: Throwable) {
            AppLogger.w("SandboxedPluginManager", "Failed to sync cloned sites: ${e.message}")
        }
    }

    override fun close() {
        synchronized(hostLock) {
            activeHost?.close()
            activeHost = null
            registeredProxies.clear()
        }
    }
}
