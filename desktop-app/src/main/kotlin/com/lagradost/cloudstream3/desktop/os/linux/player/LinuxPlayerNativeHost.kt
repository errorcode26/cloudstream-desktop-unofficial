package com.lagradost.cloudstream3.desktop.os.linux.player

import com.lagradost.cloudstream3.desktop.platform.player.MpvGlRenderBridge
import com.lagradost.cloudstream3.desktop.platform.player.PlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.PlayerRuntimeDependency
import com.lagradost.cloudstream3.desktop.platform.player.PlayerRuntimeDiagnostics
import com.lagradost.cloudstream3.desktop.platform.player.TrickplayRenderSurface
import com.lagradost.cloudstream3.desktop.player.MpvLibrary
import com.lagradost.common.logging.AppLogger
import java.io.File

internal object LinuxPlayerNativeHost : PlayerNativeHost {
    override val glRenderBridge: MpvGlRenderBridge = LinuxMpvGlBridge
    private class LinuxX11TrickplaySurface : TrickplayRenderSurface {
        @Volatile
        private var trickplayWindowId: Long = 0L

        override fun configureMpv(setOption: (key: String, value: String) -> Unit) {
            if (!nativeBridgeLoaded) {
                loadNativeLibraries()
            }
            val xid = if (nativeBridgeLoaded) {
                runCatching { nativeCreateTrickplayWindow() }.getOrDefault(0L)
            } else {
                0L
            }
            trickplayWindowId = xid
            if (xid != 0L) {
                setOption("wid", xid.toString())
                setOption("vo", "x11")
            } else {
                // Headless/no-X11 fallback: never use vo=gpu/gpu-api=auto because libmpv DRM cleanup can close(0).
                setOption("vo", "null")
            }
            setOption("hwdec", "no")
            setOption("force-window", "no")
        }

        override fun close() {
            val xid = trickplayWindowId
            trickplayWindowId = 0L
            if (xid != 0L && nativeBridgeLoaded) {
                runCatching { nativeDestroyTrickplayWindow(xid) }
            }
        }
    }

    @Volatile
    private var nativeBridgeLoaded = false

    @Volatile
    private var lastBridgeError: String? = null

    override val isOverlayBridgeAvailable: Boolean
        get() = nativeBridgeLoaded

    override val overlayBridgeError: String?
        get() {
            val runtimeDiag = if (nativeBridgeLoaded) {
                runCatching { nativeGetOverlayDiagnostic().takeIf { it.isNotBlank() } }.getOrNull()
            } else {
                null
            }
            return runtimeDiag ?: lastBridgeError
        }

    @JvmStatic
    private external fun nativeEnsureMpvLocale()

    @JvmStatic
    private external fun nativeInitGtkEarly()

    @JvmStatic
    private external fun nativeWarmupOverlay()

    @JvmStatic
    private external fun nativeShutdownOverlayWarmup()

    @JvmStatic
    private external fun nativeOnMpvCommandReply(replyUserdata: Long)

    @JvmStatic
    private external fun nativeIsGtkReady(): Boolean

    @JvmStatic
    private external fun nativeGetGtkDiagnostic(): String

    @JvmStatic
    private external fun nativeGetOverlayDiagnostic(): String

    @JvmStatic
    private external fun nativeSetMpvLibraryPath(path: String)

    @JvmStatic
    private external fun nativeRememberXErrorHandler()

    @JvmStatic
    private external fun nativeRestoreXErrorHandler()

    @JvmStatic
    private external fun nativeCreateTrickplayWindow(): Long

    @JvmStatic
    private external fun nativeDestroyTrickplayWindow(windowId: Long)

    @JvmStatic
    private external fun nativeHidePlaybackWindow()

    @JvmStatic
    private external fun nativeBeginWindowMoveResize(ownerXid: Long, direction: Int)

    @JvmStatic
    private external fun nativeApplyDarkBackground(ownerXid: Long)

    @JvmStatic
    private external fun nativeCreateOverlayShield(
        ownerXid: Long,
        relX: Int,
        relY: Int,
        width: Int,
        height: Int,
        argbPixels: IntArray,
    ): Long

    @JvmStatic
    private external fun nativeDestroyOverlayShield(shieldHandle: Long)

    @JvmStatic
    private external fun nativeProbeH264Decoder(): String

    internal fun buildH264CodecInstallHint(osReleaseText: String?): String {
        val lower = osReleaseText?.lowercase().orEmpty()
        return when {
            lower.contains("fedora") || lower.contains("rhel") || lower.contains("centos") ->
                "Fedora: sudo dnf install --allowerasing openh264 (or RPM Fusion libavcodec-freeworld / ffmpeg-libs)"
            lower.contains("ubuntu") || lower.contains("debian") ->
                "Ubuntu/Debian: sudo apt install -y ffmpeg libmpv2"
            lower.contains("arch") ->
                "Arch: sudo pacman -S ffmpeg mpv"
            else ->
                "Fedora: sudo dnf install --allowerasing openh264 | Ubuntu/Debian: sudo apt install -y ffmpeg | Arch: sudo pacman -S ffmpeg"
        }
    }

    internal fun parseH264CodecProbeResult(
        probeResult: String,
        osReleaseText: String? = null,
    ): PlayerRuntimeDependency? {
        val status = probeResult.trim()
        if (status.isEmpty() || status == "unavailable") return null
        val installHint = buildH264CodecInstallHint(osReleaseText)
        return when {
            status.startsWith("ready:") -> PlayerRuntimeDependency(
                name = "Video Codec Support (H.264)",
                isAvailable = true,
                detail = "Active decoder (${status.removePrefix("ready:").ifBlank { "h264" }})",
            )
            status.startsWith("stub:") -> PlayerRuntimeDependency(
                name = "Video Codec Support (H.264)",
                isAvailable = false,
                detail = "Stubbed OpenH264 library (${status.removePrefix("stub:")}) cannot decode H.264 video (audio-only black screen).",
                installHint = installHint,
            )
            status.startsWith("failed:") || status == "missing" -> PlayerRuntimeDependency(
                name = "Video Codec Support (H.264)",
                isAvailable = false,
                detail = "No working H.264 decoder found in system FFmpeg/libavcodec ($status).",
                installHint = installHint,
            )
            else -> null
        }
    }

    override fun initPlatformEarly() {
        loadNativeLibraries(logStatus = false)
        if (nativeBridgeLoaded) {
            runCatching { nativeInitGtkEarly() }
            runCatching { nativeEnsureMpvLocale() }
        } else {
            lastBridgeError?.let { AppLogger.e("LinuxPlayerNativeHost", it) }
        }
    }

    override fun loadNativeLibraries() {
        loadNativeLibraries(logStatus = true)
    }

    private fun loadNativeLibraries(logStatus: Boolean) {
        if (nativeBridgeLoaded) return
        try {
            val resourcesDir = System.getProperty("compose.application.resources.dir")
            val bundledBridge = resourcesDir?.let { File(it, "jni/libplayer_bridge.so") }
            if (bundledBridge?.isFile == true) {
                System.load(bundledBridge.absolutePath)
            } else {
                System.loadLibrary("player_bridge")
            }
            nativeBridgeLoaded = true
            lastBridgeError = null
            if (logStatus) {
                AppLogger.i("Successfully loaded player_bridge native library")
            }
        } catch (e: Throwable) {
            nativeBridgeLoaded = false
            val errMsg = e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName
            lastBridgeError = buildString {
                append("Failed to load player overlay bridge (libplayer_bridge.so): ")
                append(errMsg)
                append(" (requires libwebkit2gtk-4.1, GTK 3, libXcomposite)")
            }
            if (logStatus) {
                AppLogger.e("LinuxPlayerNativeHost", lastBridgeError!!, e)
            }
        }
    }

    override fun inspectRuntimeDiagnostics(): PlayerRuntimeDiagnostics {
        loadNativeLibraries(logStatus = false)

        val mpvAvailable = MpvLibrary.isAvailable
        val mpvDep = PlayerRuntimeDependency(
            name = "MPV Engine (libmpv)",
            isAvailable = mpvAvailable,
            detail = if (mpvAvailable) {
                "Loaded (${MpvLibrary.loadedLibraryName ?: "system"})"
            } else {
                MpvLibrary.lastLoadError ?: "libmpv.so.2 / libmpv not found"
            },
            installHint = if (mpvAvailable) null else {
                "Ubuntu/Debian: sudo apt install -y libmpv2 | Fedora: sudo dnf install mpv-libs | Arch: sudo pacman -S mpv"
            },
        )

        val bridgeDep = PlayerRuntimeDependency(
            name = "Player UI Overlay Bridge (WebKitGTK / GTK3 / XComposite)",
            isAvailable = nativeBridgeLoaded,
            detail = if (nativeBridgeLoaded) {
                "Loaded libplayer_bridge.so"
            } else {
                lastBridgeError ?: "libplayer_bridge.so unavailable"
            },
            installHint = if (nativeBridgeLoaded) null else {
                "Ubuntu/Debian: sudo apt install -y libwebkit2gtk-4.1-0 libgtk-3-0 libxcomposite1 | Fedora: sudo dnf install webkit2gtk4.1 gtk3 libXcomposite | Arch: sudo pacman -S webkit2gtk-4.1 gtk3 libxcomposite"
            },
        )

        val displayEnv = System.getenv("DISPLAY")?.takeIf { it.isNotBlank() }
        val waylandEnv = System.getenv("WAYLAND_DISPLAY")?.takeIf { it.isNotBlank() }
        val sessionType = System.getenv("XDG_SESSION_TYPE")?.takeIf { it.isNotBlank() }
        val envDesc = "DISPLAY=${displayEnv ?: "<unset>"}, WAYLAND_DISPLAY=${waylandEnv ?: "<unset>"}, XDG_SESSION_TYPE=${sessionType ?: "<unset>"}"

        val gtkReady = if (nativeBridgeLoaded) {
            runCatching { nativeIsGtkReady() }.getOrDefault(false)
        } else {
            !displayEnv.isNullOrBlank()
        }
        val gtkDetail = if (nativeBridgeLoaded) {
            runCatching { nativeGetGtkDiagnostic() }.getOrElse { envDesc }
        } else {
            envDesc
        }
        val displayDep = PlayerRuntimeDependency(
            name = "Display Server / GTK X11 Backend",
            isAvailable = gtkReady,
            detail = "$gtkDetail ($envDesc)",
            installHint = if (gtkReady) null else {
                "Ensure an X11 or XWayland DISPLAY is active (e.g. XWayland on Wayland desktops or Xvfb in headless environments)."
            },
        )

        val deps = buildList {
            add(mpvDep)
            add(bridgeDep)
            add(displayDep)
            if (mpvAvailable && nativeBridgeLoaded) {
                val probeRaw = runCatching { nativeProbeH264Decoder() }.getOrDefault("unavailable")
                val osRelease = runCatching { File("/etc/os-release").takeIf { it.isFile }?.readText() }.getOrNull()
                parseH264CodecProbeResult(probeRaw, osRelease)?.let { add(it) }
            }
        }
        val missingNames = deps.filterNot { it.isAvailable }.joinToString(", ") { it.name }
        val summary = if (missingNames.isEmpty()) {
            "Linux player runtime OK ($envDesc, libmpv=${MpvLibrary.loadedLibraryName ?: "ok"})"
        } else {
            "Linux player missing dependencies: $missingNames ($envDesc)"
        }
        return PlayerRuntimeDiagnostics(summary = summary, dependencies = deps)
    }

    override fun onBeforeMpvInit() {
        if (!nativeBridgeLoaded) {
            loadNativeLibraries(logStatus = false)
        }
        if (nativeBridgeLoaded) {
            // libmpv rejects mpv_create() if GTK/desktop initialization changed C LC_NUMERIC away from "C".
            runCatching { nativeEnsureMpvLocale() }
            MpvLibrary.loadedLibraryName?.takeIf { it.isNotBlank() }?.let { libName ->
                runCatching { nativeSetMpvLibraryPath(libName) }
            }
            runCatching { nativeRememberXErrorHandler() }
        }
    }

    override fun onAfterMpvInit() {
        if (nativeBridgeLoaded) {
            runCatching { nativeRestoreXErrorHandler() }
        }
    }

    override fun onMpvDestroyed() {
        if (nativeBridgeLoaded) {
            runCatching { nativeRestoreXErrorHandler() }
        }
    }

    override fun warmupOverlay() {
        if (java.awt.GraphicsEnvironment.isHeadless()) return
        if (com.lagradost.cloudstream3.desktop.ui.screens.player.isLinuxComposeGlPlayerEnabled()) return
        if (!nativeBridgeLoaded) {
            loadNativeLibraries(logStatus = false)
        }
        if (nativeBridgeLoaded) {
            runCatching { nativeWarmupOverlay() }
        }
    }

    override fun shutdownOverlayWarmup() {
        if (nativeBridgeLoaded) {
            runCatching { nativeShutdownOverlayWarmup() }
        }
    }

    override fun onMpvCommandReply(replyUserdata: Long) {
        if (nativeBridgeLoaded) {
            runCatching { nativeOnMpvCommandReply(replyUserdata) }
        }
    }

    override fun hidePlaybackWindow(windowHandle: Long) {
        if (nativeBridgeLoaded) {
            runCatching { nativeHidePlaybackWindow() }
        }
    }

    fun beginWindowMoveResize(ownerXid: Long, direction: Int) {
        if (nativeBridgeLoaded && ownerXid != 0L) {
            runCatching { nativeBeginWindowMoveResize(ownerXid, direction) }
                .onFailure { AppLogger.w("LinuxPlayerNativeHost", "Window move/resize failed: ${it.message}") }
        }
    }

    fun applyDarkWindowBackground(ownerXid: Long) {
        if (ownerXid == 0L) return
        if (!nativeBridgeLoaded) {
            loadNativeLibraries(logStatus = false)
        }
        if (nativeBridgeLoaded) {
            runCatching { nativeApplyDarkBackground(ownerXid) }
        }
    }

    fun createOverlayShield(
        ownerXid: Long,
        relX: Int,
        relY: Int,
        width: Int,
        height: Int,
        argbPixels: IntArray,
    ): Long {
        if (!nativeBridgeLoaded) {
            loadNativeLibraries(logStatus = false)
        }
        if (!nativeBridgeLoaded || ownerXid == 0L || width <= 0 || height <= 0) return 0L
        return runCatching {
            nativeCreateOverlayShield(ownerXid, relX, relY, width, height, argbPixels)
        }.getOrDefault(0L)
    }

    fun destroyOverlayShield(shieldHandle: Long) {
        if (nativeBridgeLoaded && shieldHandle != 0L) {
            runCatching { nativeDestroyOverlayShield(shieldHandle) }
        }
    }

    override fun createTrickplaySurface(): TrickplayRenderSurface = LinuxX11TrickplaySurface()
}
