@file:OptIn(com.lagradost.cloudstream3.Prerelease::class, com.lagradost.cloudstream3.UnsafeSSL::class, androidx.compose.animation.ExperimentalAnimationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.lagradost.cloudstream3.desktop

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.arkivanov.decompose.DefaultComponentContext
import com.arkivanov.essenty.lifecycle.LifecycleRegistry
import com.arkivanov.essenty.lifecycle.destroy
import com.arkivanov.essenty.lifecycle.resume
import com.lagradost.cloudstream3.desktop.init.AppReadyState
import com.lagradost.cloudstream3.desktop.init.initCoil
import com.lagradost.cloudstream3.desktop.init.initCrashHandler
import com.lagradost.cloudstream3.desktop.init.showFatalCrashDialog
import com.lagradost.cloudstream3.desktop.init.initNetwork
import com.lagradost.cloudstream3.desktop.init.initPlugins
import com.lagradost.cloudstream3.desktop.init.initProviders
import com.lagradost.cloudstream3.desktop.ui.components.DesktopAwtInputModeEffect
import com.lagradost.cloudstream3.desktop.ui.components.desktopTrackInputMode
import com.lagradost.cloudstream3.desktop.init.initProxy
import com.lagradost.cloudstream3.desktop.init.initSecurity
import com.lagradost.cloudstream3.desktop.platform.DesktopPlatformWindow
import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.init.launchAutoUpdater
import com.lagradost.cloudstream3.desktop.init.launchPeriodicPluginUpdater
import com.lagradost.cloudstream3.desktop.init.rememberFullscreenHelper
import com.lagradost.cloudstream3.desktop.init.setupWindowBackgroundAndListeners
import com.lagradost.cloudstream3.desktop.player.ShaderManager
import com.lagradost.cloudstream3.desktop.ui.CloudstreamApp
import com.lagradost.cloudstream3.desktop.ui.LocalFullscreenController

import com.lagradost.cloudstream3.desktop.ui.navigation.DefaultRootComponent
import com.lagradost.cloudstream3.desktop.ui.navigation.toConfig
import com.lagradost.cloudstream3.desktop.ui.screens.dev.DevStudioState
import com.lagradost.cloudstream3.desktop.ui.screens.dev.DevStudioView
import com.lagradost.common.logging.AppLogger
import com.lagradost.common.platform.PlatformPaths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Toolkit
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

internal data class SmokeTestOptions(
    val enabled: Boolean,
    val dataDir: String?,
    val timeoutMs: Long,
    val requireMpv: Boolean,
    val useDefaultDataDir: Boolean = false,
)

internal fun parseSmokeTestOptions(args: Array<String>): SmokeTestOptions {
    val enabled = args.any { it.equals("--smoke-test", ignoreCase = true) } ||
        System.getProperty("cloudstream.smoke.test")?.equals("true", ignoreCase = true) == true
    var dataDir: String? = null
    var timeoutMs = 30_000L
    var requireMpv = System.getProperty("cloudstream.requireMpv")?.equals("true", ignoreCase = true) == true
    var useDefaultDataDir = false

    var index = 0
    while (index < args.size) {
        val arg = args[index]
        when {
            arg.startsWith("--smoke-data-dir=", ignoreCase = true) -> {
                dataDir = arg.substringAfter('=', "").trim().takeIf { it.isNotEmpty() }
            }
            arg.equals("--smoke-data-dir", ignoreCase = true) && index + 1 < args.size -> {
                index++
                dataDir = args[index].trim().takeIf { it.isNotEmpty() }
            }
            arg.startsWith("--smoke-timeout-ms=", ignoreCase = true) -> {
                timeoutMs = arg.substringAfter('=', "").trim().toLongOrNull()?.coerceIn(5_000L, 120_000L) ?: timeoutMs
            }
            arg.equals("--smoke-timeout-ms", ignoreCase = true) && index + 1 < args.size -> {
                index++
                timeoutMs = args[index].trim().toLongOrNull()?.coerceIn(5_000L, 120_000L) ?: timeoutMs
            }
            arg.equals("--require-mpv", ignoreCase = true) -> {
                requireMpv = true
            }
            arg.equals("--smoke-portable", ignoreCase = true) -> {
                useDefaultDataDir = true
            }
        }
        index++
    }

    if (enabled && dataDir == null && !useDefaultDataDir) {
        dataDir = System.getProperty("cloudstream.data.dir")?.trim()?.takeIf { it.isNotEmpty() }
            ?: Files.createTempDirectory("cs3-smoke-data-").toFile().absolutePath
    }

    return SmokeTestOptions(
        enabled = enabled,
        dataDir = dataDir,
        timeoutMs = timeoutMs,
        requireMpv = requireMpv,
        useDefaultDataDir = useDefaultDataDir,
    )
}

/**
 * Single unified entry point for CloudStream Desktop Client.
 */
fun main(args: Array<String> = emptyArray()) {
    val smokeOptions = parseSmokeTestOptions(args)
    com.lagradost.cloudstream3.desktop.ui.components.LinuxRuntimeSetupState.isEnabled = !smokeOptions.enabled
    val smokeCompleted = AtomicBoolean(false)
    if (smokeOptions.enabled) {
        smokeOptions.dataDir?.let { System.setProperty("cloudstream.data.dir", it) }
        Thread {
            try {
                Thread.sleep(smokeOptions.timeoutMs)
                if (!smokeCompleted.get()) {
                    System.err.println("[SMOKE_TEST_FAIL] Timed out after ${smokeOptions.timeoutMs}ms waiting for startup readiness.")
                    System.err.flush()
                    AppLogger.e("SmokeTest", "Timed out after ${smokeOptions.timeoutMs}ms waiting for startup readiness.")
                    runCatching { com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.close() }
                    runCatching { com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost.closeIfInitialized() }
                    exitProcess(1)
                }
            } catch (_: InterruptedException) {
            }
        }.apply {
            name = "smoke-test-watchdog"
            isDaemon = true
            start()
        }
    }

    // Enforce a single running instance per data directory before touching logs, storage, or native bridges.
    com.lagradost.cloudstream3.desktop.init.SingleInstanceGuard.acquireOrExit(PlatformPaths.appDataDir)

    // Archive previous session logs BEFORE Logback initializes and opens app.log for the new run.
    com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.checkPreviousSession()
    DesktopPlayerNativeHost.current.initPlatformEarly()
    initCrashHandler()
    DesktopPlatformWindow.backend.initEnvironment()

    // Disable Java's global URLConnection jar caching to prevent permanent file locks on Windows
    try {
        java.net.URLConnection.setDefaultUseCaches("jar", false)
    } catch (e: Throwable) { AppLogger.d("Main", "Startup pre-init note: ${e.message}") }

    // Clean up any staged pending_delete files from previous sessions
    try {
        val extDir = PlatformPaths.extensionsDir
        if (extDir.exists()) {
            extDir.walkTopDown().filter { it.isFile && it.name.endsWith(".pending_delete") }.forEach { marker ->
                val targetFile = java.io.File(marker.parentFile, marker.name.removeSuffix(".pending_delete"))
                if (targetFile.exists()) targetFile.delete()
                marker.delete()
            }
            extDir.walkTopDown().filter { it.isFile && it.name.endsWith(".uninstalled") }.forEach { marker ->
                val baseName = marker.name.removeSuffix(".uninstalled")
                val targetFile = java.io.File(marker.parentFile, baseName)
                if (targetFile.exists()) targetFile.delete()
                marker.delete()
            }
            extDir.walkTopDown().filter {
                it.isFile && (
                    it.name.endsWith(".tmp", ignoreCase = true) ||
                    it.name.contains(".pending_delete", ignoreCase = true) ||
                    it.name.endsWith("-jvm.jar", ignoreCase = true) ||
                    it.name.endsWith("-secure.jar", ignoreCase = true) ||
                    it.name.endsWith(".dex", ignoreCase = true) ||
                    it.name.endsWith(".d2j_failed", ignoreCase = true)
                )
            }.forEach { legacy ->
                legacy.delete()
            }
        }
    } catch (e: Throwable) { AppLogger.d("Main", "Startup pre-init note: ${e.message}") }

    // Clean up any completed/outdated update installers to prevent disk bloat
    try {
        com.lagradost.cloudstream3.desktop.updates.UnifiedUpdateManager.cleanCompletedInstallers()
    } catch (e: Throwable) { AppLogger.d("Main", "Startup pre-init note: ${e.message}") }

    val safeModeSentinel = java.io.File(PlatformPaths.appDataDir, ".safe_mode")
    val isSafeModeRequested = args.any { it.equals("--safe-mode", ignoreCase = true) || it.equals("--safe", ignoreCase = true) } ||
        System.getProperty("cloudstream.safe") != null ||
        safeModeSentinel.exists()

    if (isSafeModeRequested) {
        com.lagradost.cloudstream3.desktop.init.SafeModeState.enable()
        try {
            safeModeSentinel.delete()
        } catch (e: Throwable) { AppLogger.d("Main", "Startup pre-init note: ${e.message}") }
        AppLogger.w("Running in SAFE MODE: 3rd-party plugins and non-essential startup routines bypassed.")
    }

    val isDevMode = args.any { it.equals("--dev", ignoreCase = true) || it.equals("--dev-logger", ignoreCase = true) } ||
        System.getProperty("cloudstream.dev") != null

    AppLogger.i("Launching CloudStream Desktop Client...")
    AppLogger.i("Platform: ${PlatformPaths.currentOS}")
    AppLogger.i("App data directory: ${PlatformPaths.appDataDir.absolutePath}")
    if (com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.hasCrashDetected) {
        com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.seedPreviousCrashIntoLogBuffer()
    }

    if (isDevMode) {
        AppLogger.i("Dev Mode enabled via startup arguments.")
        DevStudioState.open(detached = true)
    }

    if (!isSafeModeRequested) {
        ShaderManager.extractBundledShaders()
        com.lagradost.cloudstream3.desktop.ui.theme.CustomFontManager.extractBundledFonts()
    }
    if (!smokeOptions.enabled) {
        com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.init()
    }

    // Initialize SQLite Database, Profiles, AppearanceConfig & MetadataConfig synchronously before Compose starts
    runCatching {
        com.lagradost.common.storage.DesktopDataStore.init()
        com.lagradost.cloudstream3.desktop.profile.ProfileManager.init()
        com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.reloadFromDataStore()
        com.lagradost.cloudstream3.desktop.metadata.MetadataConfig.reloadFromDataStore()
    }.onFailure { t ->
        AppLogger.e("Critical pre-startup initialization failure; auto-engaging Safe Mode.", t)
        com.lagradost.cloudstream3.desktop.init.SafeModeState.enable("Pre-startup storage initialization failure: ${t.message ?: t.javaClass.simpleName}")
    }

    // Pre-warm theme presets, search indexes, custom font cache, and sandboxed JVM worker on background thread
    kotlinx.coroutines.CoroutineScope(Dispatchers.IO).launch {
        if (!isSafeModeRequested && shouldWarmupCs3Sandbox()) {
            runCatching { com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.warmup() }
        }
        com.lagradost.cloudstream3.desktop.ui.theme.CustomFontManager.getAvailableFonts()
        com.lagradost.cloudstream3.desktop.ui.theme.BuiltInPresets.presets.size
        com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSearchIndex.searchIndex.size
    }

    Runtime.getRuntime().addShutdownHook(
        Thread {
            val progressFlushed = runBlocking {
                withTimeoutOrNull(2_000L) {
                    com.lagradost.cloudstream3.desktop.ui.screens.manga.MangaLibraryStore.flushReaderProgress()
                }
            }
            if (progressFlushed == null) AppLogger.w("Timed out flushing reader progress during shutdown.")
            com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.markCleanShutdown()
            com.lagradost.cloudstream3.desktop.network.NetworkMonitor.stop()
            runCatching { com.lagradost.cloudstream3.desktop.player.SubtitleExtractionService.clearActiveTracks() }
            runCatching { com.lagradost.player.impl.proxy.LocalStreamProxy.stop() }
            runCatching { com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.close() }
            runCatching { com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost.closeIfInitialized() }
            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.shutdown()
            runCatching { DesktopPlayerNativeHost.current.shutdownOverlayWarmup() }
        },
    )

    try {
        application {
            val unifiedWindowExceptionHandler = remember {
                androidx.compose.ui.window.WindowExceptionHandlerFactory { window ->
                    androidx.compose.ui.window.WindowExceptionHandler { throwable ->
                        runCatching {
                            window.isVisible = false
                            window.dispose()
                        }
                        if (smokeOptions.enabled) {
                            smokeCompleted.set(true)
                            System.err.println("[SMOKE_TEST_FAIL] Unhandled window exception: ${throwable.stackTraceToString()}")
                            System.err.flush()
                            exitProcess(4)
                        }
                        showFatalCrashDialog(Thread.currentThread(), throwable)
                    }
                }
            }
            CompositionLocalProvider(
                androidx.compose.ui.window.LocalWindowExceptionHandlerFactory provides unifiedWindowExceptionHandler,
            ) {
        initCoil()
        if (!smokeOptions.enabled && !com.lagradost.cloudstream3.desktop.init.SafeModeState.isSafeMode.value) {
            launchPeriodicPluginUpdater()
        }

        val screenSize = Toolkit.getDefaultToolkit().screenSize
        val windowWidth = (screenSize.width * 0.7).toInt().coerceAtLeast(1000).dp
        val windowHeight = (screenSize.height * 0.7).toInt().coerceAtLeast(700).dp
        val state = rememberWindowState(
            width = windowWidth,
            height = windowHeight,
            position = WindowPosition.Aligned(Alignment.Center),
            placement = WindowPlacement.Maximized,
        )

        val fullscreenHelper = rememberFullscreenHelper()
        val isDevOpen by DevStudioState.isOpen.collectAsState()
        val isDevDetached by DevStudioState.isDetachedWindow.collectAsState()

        val isPipMode by com.lagradost.cloudstream3.desktop.ui.PipState.isPipMode.collectAsState()
        val buttonShapes = com.lagradost.cloudstream3.desktop.ui.theme.rememberDesktopButtonShapes()
        val profileShapes = com.lagradost.cloudstream3.desktop.ui.theme.rememberDesktopProfileShapes()
        val downloadTasks by com.lagradost.cloudstream3.desktop.downloader.DesktopDownloadManager.tasks.collectAsState()
        var closeConfirmCount by remember { mutableStateOf<Int?>(null) }
        var pausingDownloadsForClose by remember { mutableStateOf(false) }
        val closeScope = rememberCoroutineScope()
        val quitApp = {
            com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.markCleanShutdown()
            com.lagradost.cloudstream3.desktop.network.NetworkMonitor.stop()
            runCatching { com.lagradost.cloudstream3.desktop.player.SubtitleExtractionService.clearActiveTracks() }
            runCatching { com.lagradost.player.impl.proxy.LocalStreamProxy.stop() }
            runCatching { com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.close() }
            runCatching { com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost.closeIfInitialized() }
            com.lagradost.cloudstream3.desktop.discord.DiscordRpcManager.shutdown()
            runCatching { DesktopPlayerNativeHost.current.shutdownOverlayWarmup() }
            exitApplication()
        }

        val pauseAndClose: () -> Unit = {
            if (!pausingDownloadsForClose) {
                pausingDownloadsForClose = true
                closeScope.launch {
                    try {
                        com.lagradost.cloudstream3.desktop.downloader.DesktopDownloadManager.pauseAllAndPersist()
                        closeConfirmCount = null
                        quitApp()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        AppLogger.e("Failed to save downloads before closing", e)
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
                            .showError("Could not save download progress. Please try closing again.")
                    } finally {
                        pausingDownloadsForClose = false
                    }
                }
            }
        }

        Window(
            onCloseRequest = close@{
                if (pausingDownloadsForClose || closeConfirmCount != null) return@close
                val activeDownloads = downloadTasks.count {
                    it.status == com.lagradost.cloudstream3.desktop.downloader.DownloadStatus.DOWNLOADING ||
                        it.status == com.lagradost.cloudstream3.desktop.downloader.DownloadStatus.QUEUED
                }
                if (activeDownloads > 0) {
                    closeConfirmCount = activeDownloads
                } else {
                    pauseAndClose()
                }
            },
            title = "CloudStream - Unofficial Desktop Client (Alpha)",
            state = state,
            icon = painterResource("app_icon_small.png"),
            onKeyEvent = fullscreenHelper.onKeyEvent,
        ) {
            LaunchedEffect(isPipMode) {
                DesktopPlatformWindow.backend.setNativePipMode(window, isPipMode)
                if (DesktopPlayerNativeHost.current.isOverlayBridgeAvailable) {
                    runCatching {
                        com.lagradost.cloudstream3.desktop.player.webview.NativePlayerBridge.executeScript(
                            "if(window.setPipUi) window.setPipUi($isPipMode);",
                        )
                    }
                }
            }

            window.minimumSize = if (isPipMode) java.awt.Dimension(280, 180) else java.awt.Dimension(980, 640)
            fullscreenHelper.attachToWindow(window)
            setupWindowBackgroundAndListeners(fullscreenHelper.controller)
            LaunchedEffect(window) {
                com.lagradost.cloudstream3.desktop.ui.components.installLinuxExtendedMouseButtons()
            }
            com.lagradost.cloudstream3.desktop.ui.components.DesktopHandCursorEffect(window)
            CompositionLocalProvider(
                com.lagradost.cloudstream3.desktop.ui.LocalWindowState provides state,
                LocalFullscreenController provides fullscreenHelper.controller,
                com.lagradost.cloudstream3.desktop.ui.LocalComposeWindow provides window,
                com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes provides buttonShapes,
                com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopProfileShapes provides profileShapes,
            ) {
                var isAppReady by remember { mutableStateOf(false) }

                if (smokeOptions.enabled) {
                    LaunchedEffect(isAppReady) {
                        if (!isAppReady) return@LaunchedEffect
                        // Ensure at least one Compose frame renders CloudstreamApp cleanly before shutdown.
                        androidx.compose.runtime.withFrameNanos { }
                        kotlinx.coroutines.withContext(Dispatchers.IO) {
                            runCatching { com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.close() }
                            runCatching { com.lagradost.cloudstream3.desktop.sandbox.mihon.MihonSandboxedHost.instance.close() }
                        }
                        if (!com.lagradost.common.storage.DesktopDataStore.isPreCacheLoaded ||
                            com.lagradost.cloudstream3.desktop.init.SafeModeState.isSafeMode.value
                        ) {
                            smokeCompleted.set(true)
                            System.err.println("[SMOKE_TEST_FAIL] Safe Mode engaged or storage uninitialized during smoke test.")
                            System.err.flush()
                            exitApplication()
                            exitProcess(2)
                        }
                        if (smokeOptions.requireMpv && !com.lagradost.cloudstream3.desktop.player.MpvLibrary.isAvailable) {
                            smokeCompleted.set(true)
                            System.err.println("[SMOKE_TEST_FAIL] --require-mpv requested but MpvLibrary is unavailable.")
                            System.err.flush()
                            exitApplication()
                            exitProcess(3)
                        }
                        smokeCompleted.set(true)
                        com.lagradost.cloudstream3.desktop.init.CrashRecoveryManager.markCleanShutdown()
                        println("[SMOKE_TEST_OK] Startup & shell smoke test passed.")
                        System.out.flush()
                        exitApplication()
                        exitProcess(0)
                    }
                }

                LaunchedEffect(Unit) {
                    val startupJob = launch(Dispatchers.IO) {
                        try {
                            kotlinx.coroutines.withTimeout(60_000L) {
                                AppReadyState.updateProgress(0.15f, "Initializing runtime...")
                                val proxyJob = async { runCatching { initProxy() } }

                                // Strict dependency: Security (DataStore, Conscrypt) must init first
                                runCatching { initSecurity() }.onFailure { AppLogger.e("Security init failure", it) }
                                AppReadyState.updateProgress(0.35f, "Loading storage & security...")

                                // Pre-warm sandboxed AppContainer worker concurrently with network & providers
                                val sandboxWarmupJob = async {
                                    if (com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.isEnabled() && shouldWarmupCs3Sandbox()) {
                                        runCatching { com.lagradost.cloudstream3.desktop.sandbox.SandboxedPluginManager.warmup() }
                                            .onFailure { AppLogger.w("Sandbox warmup error: ${it.message}") }
                                    }
                                }

                                // Providers, Repository, and APIHolder initialize immediately
                                val providersJob = async { runCatching { initProviders() } }
                                val repoJob = async { runCatching { com.lagradost.cloudstream3.desktop.repo.DesktopRepositoryManager.initialize() } }
                                val apiJob = async { runCatching { com.lagradost.cloudstream3.APIHolder.initAll() } }

                                // Active extension checks & initialization require initialized network/DNS first
                                val networkJob = async {
                                    runCatching { initNetwork() }.onFailure { AppLogger.e("Network init failure", it) }
                                    AppReadyState.updateProgress(0.60f, "Connecting network...")
                                }
                                val pluginsJob = async {
                                    providersJob.await()
                                    repoJob.await()
                                    apiJob.await()
                                    networkJob.await()
                                    sandboxWarmupJob.await()
                                    AppReadyState.updateProgress(0.75f, "Checking active extension updates...")
                                    runCatching { initPlugins() }.onFailure { AppLogger.e("Plugin init failure", it) }
                                }

                                // Wait for both network and active plugin before unveiling the UI
                                networkJob.await()
                                pluginsJob.await()
                                proxyJob.await()
                                AppReadyState.updateProgress(0.95f, "Finalizing UI...")
                            }
                        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                            AppLogger.w("Application startup timed out after 60s grace period; unveiling UI directly without engaging Safe Mode.")


                        } catch (t: Throwable) {
                            AppLogger.e("Application startup encountered critical error; engaging Safe Mode.", t)
                            com.lagradost.cloudstream3.desktop.init.SafeModeState.enable("Startup error: ${t.message ?: t.javaClass.simpleName}")
                            com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showError("Startup error: Safe Mode enabled.")
                        } finally {
                            // UI splash dismissal is guaranteed, ensuring the user is never stuck on startup screen
                            kotlinx.coroutines.withContext(Dispatchers.Main) {
                                // Initialize SettingsSession before flipping isAppReady so its SnapshotMutableStates
                                // exist in a committed snapshot before CloudstreamApp begins composing.
                                runCatching {
                                    Class.forName("com.lagradost.cloudstream3.desktop.ui.screens.settings.SettingsSession")
                                }
                                AppReadyState.markReady()
                                isAppReady = true
                            }
                        }

                        // Pre-warm appearance config and player overlay in background
                        try {
                            Class.forName("com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig")
                        } catch (e: Throwable) { AppLogger.d("Main", "Startup pre-init note: ${e.message}") }
                        if (!smokeOptions.enabled) {
                            runCatching { DesktopPlayerNativeHost.current.warmupOverlay() }
                        }
                    }

                    // If offline at boot, alert user that offline mode is active
                    val initiallyOnline = com.lagradost.cloudstream3.desktop.network.NetworkMonitor.isOnline.value
                    if (!initiallyOnline) {
                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showInfo("Offline Mode: Local library and downloaded content available.")
                    }

                    // Background updater: wait until startupJob finishes completely and defer non-urgent checks
                    // using an isolated SupervisorJob to prevent any background glitch from bubbling into the UI.
                    val backgroundMaintenanceScope = kotlinx.coroutines.CoroutineScope(
                        kotlinx.coroutines.SupervisorJob() + Dispatchers.IO + kotlinx.coroutines.CoroutineExceptionHandler { _, throwable ->
                            AppLogger.e("Background maintenance routine failure", throwable)
                        }
                    )
                    if (!smokeOptions.enabled) {
                        backgroundMaintenanceScope.launch {
                            startupJob.join()



                            kotlinx.coroutines.delay(4_000L)
                            if (!com.lagradost.cloudstream3.desktop.init.SafeModeState.isSafeMode.value) {
                                runCatching {
                                    com.lagradost.cloudstream3.desktop.backup.DesktopBackupEngine.createDailyAutoBackupIfDue()
                                }.onFailure { err ->
                                    AppLogger.w("Daily auto-backup skipped: ${err.message}")
                                }
                            }

                            kotlinx.coroutines.delay(40_000L)

                            if (initiallyOnline && !com.lagradost.cloudstream3.desktop.init.SafeModeState.isSafeMode.value) {
                                launchAutoUpdater()
                                com.lagradost.cloudstream3.desktop.updates.UnifiedUpdateManager.checkAllUpdates()
                                com.lagradost.cloudstream3.desktop.AppUpdater.checkForUpdates()
                            }

                            // Reactive connection listener: instantly sync as soon as internet is restored
                            var wasOffline = !initiallyOnline
                            com.lagradost.cloudstream3.desktop.network.NetworkMonitor.isOnline.collect { online ->
                                if (online) {
                                    if (wasOffline) {
                                        com.lagradost.cloudstream3.desktop.ui.components.AppToastManager.showSuccess("Internet connection restored. Synchronizing online content...")
                                        wasOffline = false
                                        launchAutoUpdater()
                                        com.lagradost.cloudstream3.desktop.updates.UnifiedUpdateManager.checkAllUpdates()
                                        com.lagradost.cloudstream3.desktop.AppUpdater.checkForUpdates()
                                    }
                                } else {
                                    wasOffline = true
                                }
                            }
                        }
                    }
                }

                DesktopAwtInputModeEffect()
                com.lagradost.cloudstream3.desktop.ui.components.MiddleClickAutoscroll {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                        .desktopTrackInputMode(),
                ) {
                    Crossfade<Boolean>(
                        targetState = isAppReady,
                        animationSpec = tween(500),
                    ) { ready ->
                        if (ready) {
                            val (root, rootLifecycle) = remember {
                                val lifecycle = LifecycleRegistry()
                                lifecycle.resume() // Start it immediately
                                val initialConfig = com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig.defaultLandingScreen.value.toConfig()
                                Pair(DefaultRootComponent(DefaultComponentContext(lifecycle), initialConfiguration = initialConfig), lifecycle)
                            }

                            DisposableEffect(rootLifecycle) {
                                onDispose {
                                    rootLifecycle.destroy()
                                }
                            }

                            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                                CloudstreamApp(rootComponent = root)

                                val isSafeMode by com.lagradost.cloudstream3.desktop.init.SafeModeState.isSafeMode.collectAsState()
                                if (isSafeMode) {
                                    com.lagradost.cloudstream3.desktop.ui.components.SafeModeRecoveryBanner(
                                        onOpenExtensions = {
                                            root.bringToFront(com.lagradost.cloudstream3.desktop.ui.navigation.Config.Extensions(initialTab = 1))
                                            com.lagradost.cloudstream3.desktop.init.SafeModeState.disable()
                                        },
                                        onDismiss = {
                                            com.lagradost.cloudstream3.desktop.init.SafeModeState.disable()
                                        },
                                        modifier = Modifier.align(Alignment.TopCenter),
                                    )
                                }

                                com.lagradost.cloudstream3.desktop.ui.dialogs.EmbeddedVerificationHost()
                                com.lagradost.cloudstream3.desktop.ui.screens.ShadowUiHost()
                                com.lagradost.cloudstream3.desktop.ui.components.WebView2SetupDialog()
                                com.lagradost.cloudstream3.desktop.ui.screens.dev.VisualFocusOverlayHud(modifier = Modifier.fillMaxSize())

                                // In-app Docked Dev Studio Overlay
                                if (isDevOpen && !isDevDetached) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .fillMaxHeight(0.50f)
                                            .align(Alignment.BottomCenter),
                                    ) {
                                        DevStudioView(isDetached = false)
                                    }
                                }
                            }
                        } else {
                            com.lagradost.cloudstream3.desktop.ui.components.AppStartupSplashScreen()
                        }
                    }

                    closeConfirmCount?.let { count ->
                        com.lagradost.cloudstream3.desktop.ui.components.CloudstreamAlertDialog(
                            show = true,
                            onDismissRequest = { if (!pausingDownloadsForClose) closeConfirmCount = null },
                            title = { androidx.compose.material3.Text("Downloads are still running") },
                            text = {
                                androidx.compose.material3.Text(
                                    "$count download${if (count == 1) " is" else "s are"} still running. " +
                                        "Closing the app pauses ${if (count == 1) "it" else "them"}. " +
                                        "You can resume later from Downloads.",
                                )
                            },
                            confirmButton = {
                                com.lagradost.cloudstream3.desktop.ui.components.DesktopButton(
                                    enabled = !pausingDownloadsForClose,
                                    onClick = pauseAndClose,
                                ) {
                                    androidx.compose.material3.Text(if (pausingDownloadsForClose) "Pausing…" else "Pause and Close")
                                }
                            },
                            dismissButton = {
                                com.lagradost.cloudstream3.desktop.ui.components.DesktopTextButton(
                                    enabled = !pausingDownloadsForClose,
                                    onClick = { closeConfirmCount = null },
                                ) {
                                    androidx.compose.material3.Text("Keep Downloading")
                                }
                            },
                        )
                    }
                }
                }
            }
        }

        // Secondary Standalone Floating Window for Dev Studio
        if (isDevOpen && isDevDetached) {
            val devWindowState = rememberWindowState(
                width = 1100.dp,
                height = 700.dp,
                position = WindowPosition.Aligned(Alignment.Center),
            )
            Window(
                onCloseRequest = { DevStudioState.close() },
                title = "CloudStream Dev Studio & Live LogCat",
                state = devWindowState,
                icon = painterResource("app_icon_small.png"),
            ) {
                CompositionLocalProvider(
                    com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes provides buttonShapes,
                    com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopProfileShapes provides profileShapes,
                ) {
                    DevStudioView(
                        isDetached = true,
                        onClose = { DevStudioState.close() },
                    )
                }
            }
        }
            }
        }
    } catch (t: Throwable) {
    AppLogger.e("Fatal unhandled exception in Compose application", t)
    if (smokeOptions.enabled) {
        smokeCompleted.set(true)
        System.err.println("[SMOKE_TEST_FAIL] Fatal unhandled exception: ${t.stackTraceToString()}")
        System.err.flush()
        exitProcess(4)
    }
    showFatalCrashDialog(Thread.currentThread(), t)
}
if (smokeOptions.enabled) {
    exitProcess(0)
}
}

private fun shouldWarmupCs3Sandbox(): Boolean {
    val hasActiveExtensions = com.lagradost.cloudstream3.desktop.repo.ProfileExtensionStore
        .getActiveExtensionFiles()
        .any { !com.lagradost.cloudstream3.desktop.init.isQuarantined(it) }
    if (hasActiveExtensions) return true
    val clonedSitesRaw = com.lagradost.common.storage.DesktopDataStore.getKey<String>(
        com.lagradost.cloudstream3.desktop.core.preference.PreferenceKeys.USER_PROVIDER_API,
    ) ?: com.lagradost.common.storage.DesktopDataStore.getKey<String>("user_custom_sites")
    return !clonedSitesRaw.isNullOrBlank() && clonedSitesRaw.trim() != "[]"
}
