package com.lagradost.cloudstream3.desktop.player

import com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost
import com.lagradost.cloudstream3.desktop.platform.player.TrickplayRenderSurface
import com.lagradost.common.logging.AppLogger
import com.sun.jna.Pointer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Base64
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean

class DesktopTrickplayEngine(private val scope: CoroutineScope) {
    private var shadowHandle: Pointer? = null
    private var headlessSurface: TrickplayRenderSurface? = null
    private var eventJob: Job? = null
    private val isRunning = AtomicBoolean(false)
    private val isFileLoaded = AtomicBoolean(false)
    private val previewFailed = AtomicBoolean(false)
    private val seekSignal = Channel<Unit>(Channel.CONFLATED)
    private val engineLock = Mutex()
    @Volatile
    private var pendingUrl: String? = null
    @Volatile
    private var pendingHeaders: Map<String, String>? = null
    private val stoppedPermanently = AtomicBoolean(false)
    private val lruCache = object : LinkedHashMap<Long, String>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, String>?): Boolean {
            return size > 64
        }
    }

    /**
     * Records the stream target so the shadow libmpv instance is only spawned
     * on the first seekbar hover thumbnail request.
     */
    fun configureLazy(url: String, headers: Map<String, String>? = null) {
        if (url.isBlank() || stoppedPermanently.get()) return
        pendingUrl = url
        pendingHeaders = headers
    }

    fun start(url: String, headers: Map<String, String>? = null) {
        if (url.isBlank()) return
        pendingUrl = url
        pendingHeaders = headers
        stoppedPermanently.set(false)
        stopInternal(resetStopped = false)
        previewFailed.set(false)

        val lib = MpvLibrary.instanceOrNull
        if (lib == null) {
            AppLogger.d("DesktopTrickplayEngine", "Native MPV library not available, skipping trickplay shadow engine.")
            return
        }
        runCatching { DesktopPlayerNativeHost.current.onBeforeMpvInit() }
        val handle = try {
            lib.mpv_create()
        } catch (e: Throwable) {
            AppLogger.e("DesktopTrickplayEngine", "Failed to create shadow MPV instance: ${e.message}")
            null
        } ?: return

        try {
            val surface = DesktopPlayerNativeHost.current.createTrickplaySurface()
            headlessSurface = surface
            surface.configureMpv { key, value -> lib.mpv_set_option_string(handle, key, value) }

            lib.mpv_set_option_string(handle, "ao", "null")
            lib.mpv_set_option_string(handle, "audio", "no")
            lib.mpv_set_option_string(handle, "sub", "no")
            lib.mpv_set_option_string(handle, "pause", "yes")
            lib.mpv_set_option_string(handle, "keep-open", "yes")
            lib.mpv_set_option_string(handle, "idle", "yes")
            lib.mpv_set_option_string(handle, "load-scripts", "no")
            lib.mpv_set_option_string(handle, "ytdl", "no")
            lib.mpv_set_option_string(handle, "cache", "yes")
            lib.mpv_set_option_string(handle, "cache-secs", "10")
            lib.mpv_set_option_string(handle, "demuxer-readahead-secs", "10")
            lib.mpv_set_option_string(handle, "cache-pause", "no")
            lib.mpv_set_option_string(handle, "demuxer-max-bytes", "33554432") // 32MiB
            lib.mpv_set_option_string(handle, "vd-lavc-threads", "1")
            lib.mpv_set_option_string(handle, "vf", "scale=240:-2")
            lib.mpv_set_option_string(handle, "screenshot-format", "jpg")
            lib.mpv_set_option_string(handle, "screenshot-jpeg-quality", "72")
            lib.mpv_set_option_string(handle, "hr-seek", "no")

            val initCode = lib.mpv_initialize(handle)
            if (initCode < 0) {
                AppLogger.e("DesktopTrickplayEngine", "Failed to initialize shadow MPV instance: code $initCode")
                runCatching { lib.mpv_terminate_destroy(handle) }
                runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
                headlessSurface?.let { s -> headlessSurface = null; runCatching { s.close() } }
                return
            }
            runCatching { DesktopPlayerNativeHost.current.onAfterMpvInit() }

            headers?.forEach { (k, v) ->
                if (k.equals("user-agent", ignoreCase = true)) {
                    lib.mpv_set_property_string(handle, "user-agent", v)
                } else if (k.equals("referer", ignoreCase = true) || k.equals("referrer", ignoreCase = true)) {
                    lib.mpv_set_property_string(handle, "referrer", v)
                }
            }
            val headerList = headers?.entries?.joinToString(",") { "${it.key}: ${it.value.replace(",", "\\,")}" }
            if (!headerList.isNullOrBlank()) {
                lib.mpv_set_property_string(handle, "http-header-fields", headerList)
            }

            shadowHandle = handle
            isRunning.set(true)
            isFileLoaded.set(false)

            // Start event listener loop
            eventJob = scope.launch(Dispatchers.IO) {
                while (isRunning.get()) {
                    val eventPtr = lib.mpv_wait_event(handle, 0.2) ?: continue
                    val event = MpvLibrary.MpvEvent(eventPtr)
                    when (event.event_id) {
                        8 -> { // MPV_EVENT_FILE_LOADED
                            isFileLoaded.set(true)
                            AppLogger.i("DesktopTrickplayEngine", "Shadow MPV stream loaded successfully")
                        }
                        21 -> { // MPV_EVENT_PLAYBACK_RESTART
                            seekSignal.trySend(Unit)
                        }
                        7 -> { // MPV_EVENT_END_FILE
                            val endFilePtr = event.data
                            val reason = if (endFilePtr != null) MpvLibrary.MpvEventEndFile(endFilePtr).reason else -1
                            AppLogger.w("DesktopTrickplayEngine", "Shadow MPV end file event (reason=$reason)")
                            if (reason == 0 || reason == 4) {
                                previewFailed.set(true)
                                isFileLoaded.set(false)
                                seekSignal.trySend(Unit)
                            }
                        }
                    }
                }
            }

            val safeUrl = url.replace("\\", "/")
            val loadRes = lib.mpv_command(handle, arrayOf("loadfile", safeUrl, "replace", null))
            AppLogger.i("DesktopTrickplayEngine", "Shadow MPV loading stream (res=$loadRes): $safeUrl")
        } catch (e: Throwable) {
            AppLogger.e("DesktopTrickplayEngine", "Exception starting shadow MPV: ${e.message}", e)
            isRunning.set(false)
            shadowHandle = null
            val job = eventJob
            eventJob = null
            job?.cancel()
            seekSignal.trySend(Unit)
            runCatching { lib.mpv_wakeup(handle) }
            runCatching { runBlocking { withTimeoutOrNull(1000L) { job?.join() } } }
            runCatching { lib.mpv_terminate_destroy(handle) }
            runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
            headlessSurface?.let { s -> headlessSurface = null; runCatching { s.close() } }
        }
    }

    fun isStarted(): Boolean = isRunning.get()

    suspend fun requestThumbnail(timeMs: Long): String? = withContext(Dispatchers.IO) {
        if (stoppedPermanently.get() || previewFailed.get()) return@withContext null
        val bucket = (timeMs / 2000L) * 2000L

        synchronized(lruCache) {
            lruCache[bucket]?.let { return@withContext it }
        }

        // Pointer hover events can arrive much faster than a network seek. Drop
        // intermediate requests instead of queuing obsolete CDN range requests.
        if (!engineLock.tryLock()) return@withContext null
        try {
            if (stoppedPermanently.get() || previewFailed.get()) return@withContext null

            if (!isRunning.get()) {
                val url = pendingUrl ?: return@withContext null
                val headers = pendingHeaders
                startWithoutStop(url, headers)
                if (!isRunning.get()) return@withContext null
            }

            // Re-check cache under lock
            synchronized(lruCache) {
                lruCache[bucket]?.let { return@withContext it }
            }

            val handle = shadowHandle ?: return@withContext null
            val lib = MpvLibrary.instanceOrNull ?: return@withContext null

            // Await file load if initial probe is still settling
            if (!isFileLoaded.get()) {
                val waitStart = System.currentTimeMillis()
                while (!isFileLoaded.get() && isRunning.get() && !previewFailed.get() && System.currentTimeMillis() - waitStart < 3500) {
                    delay(50)
                }
                if (!isFileLoaded.get()) {
                    AppLogger.w("DesktopTrickplayEngine", "Shadow MPV file not yet loaded after timeout, skipping seek")
                    return@withContext null
                }
            }

            val timeSec = (bucket / 1000.0).toString()
            val tempFile = try {
                File.createTempFile("cs3_thumb_", ".jpg")
            } catch (e: Throwable) {
                AppLogger.e("DesktopTrickplayEngine", "Failed to create temp file: ${e.message}")
                return@withContext null
            }
            val tempPath = tempFile.absolutePath.replace("\\", "/")

            try {
                // Drain any stale restart events from initial load or prior seeks
                while (seekSignal.tryReceive().isSuccess) {}

                // Seek to keyframe
                val seekCmd = "seek $timeSec absolute+keyframes"
                lib.mpv_command_string(handle, seekCmd)

                // Await decoder restart with a 2000ms timeout; never capture or cache unseeked frames
                val restarted = withTimeoutOrNull(2000) {
                    seekSignal.receive()
                }
                if (restarted == null) {
                    AppLogger.w("DesktopTrickplayEngine", "Shadow MPV seek timed out at ${timeSec}s, skipping capture")
                    return@withContext null
                }

                if (!isRunning.get() || previewFailed.get()) return@withContext null

                val actualPosSec = MpvLibrary.getPropertyDouble(handle, "time-pos", -1.0)
                if (actualPosSec >= 0.0 && kotlin.math.abs(actualPosSec - (bucket / 1000.0)) > 10.0) {
                    if (MpvLibrary.getPropertyString(handle, "eof-reached") == "yes") previewFailed.set(true)
                    AppLogger.w("DesktopTrickplayEngine", "Shadow MPV position mismatch (${actualPosSec}s vs ${timeSec}s), skipping capture")
                    return@withContext null
                }

                // Capture snapshot via argv to avoid command-string injection/quoting issues
                val snapRes = lib.mpv_command(handle, arrayOf("screenshot-to-file", tempPath, "video", null))
                if (snapRes < 0) {
                    AppLogger.w("DesktopTrickplayEngine", "screenshot-to-file returned error: $snapRes")
                }

                // Wait up to 800ms for the frame file to land on disk
                val fileStart = System.currentTimeMillis()
                while (isRunning.get() && (!tempFile.exists() || tempFile.length() == 0L) && (System.currentTimeMillis() - fileStart < 800)) {
                    delay(25)
                }

                if (tempFile.exists() && tempFile.length() > 0L) {
                    val bytes = tempFile.readBytes()
                    val base64 = "data:image/jpeg;base64," + Base64.getEncoder().encodeToString(bytes)
                    synchronized(lruCache) {
                        lruCache[bucket] = base64
                    }
                    AppLogger.i("DesktopTrickplayEngine", "Captured real frame at ${timeSec}s (${bytes.size} bytes)")
                    return@withContext base64
                } else {
                    AppLogger.w("DesktopTrickplayEngine", "Frame file not created or empty for ${timeSec}s: $tempPath")
                }
            } catch (e: Throwable) {
                AppLogger.e("DesktopTrickplayEngine", "Error capturing thumbnail at ${timeSec}s: ${e.message}")
            } finally {
                if (tempFile.exists()) {
                    tempFile.delete()
                }
            }
            null
        } finally {
            engineLock.unlock()
        }
    }

    private fun startWithoutStop(url: String, headers: Map<String, String>? = null) {
        if (url.isBlank() || stoppedPermanently.get()) return
        previewFailed.set(false)

        val lib = MpvLibrary.instanceOrNull ?: return
        runCatching { DesktopPlayerNativeHost.current.onBeforeMpvInit() }
        val handle = try {
            lib.mpv_create()
        } catch (e: Throwable) {
            AppLogger.e("DesktopTrickplayEngine", "Failed to create lazy shadow MPV instance: ${e.message}")
            null
        } ?: return

        try {
            val surface = DesktopPlayerNativeHost.current.createTrickplaySurface()
            headlessSurface = surface
            surface.configureMpv { key, value -> lib.mpv_set_option_string(handle, key, value) }

            lib.mpv_set_option_string(handle, "ao", "null")
            lib.mpv_set_option_string(handle, "audio", "no")
            lib.mpv_set_option_string(handle, "sub", "no")
            lib.mpv_set_option_string(handle, "pause", "yes")
            lib.mpv_set_option_string(handle, "keep-open", "yes")
            lib.mpv_set_option_string(handle, "idle", "yes")
            lib.mpv_set_option_string(handle, "load-scripts", "no")
            lib.mpv_set_option_string(handle, "ytdl", "no")
            lib.mpv_set_option_string(handle, "cache", "yes")
            lib.mpv_set_option_string(handle, "cache-secs", "6")
            lib.mpv_set_option_string(handle, "demuxer-readahead-secs", "6")
            lib.mpv_set_option_string(handle, "cache-pause", "no")
            lib.mpv_set_option_string(handle, "demuxer-max-bytes", "16777216") // 16MiB
            lib.mpv_set_option_string(handle, "vd-lavc-threads", "1")
            lib.mpv_set_option_string(handle, "vf", "scale=240:-2")
            lib.mpv_set_option_string(handle, "screenshot-format", "jpg")
            lib.mpv_set_option_string(handle, "screenshot-jpeg-quality", "72")
            lib.mpv_set_option_string(handle, "hr-seek", "no")

            val initCode = lib.mpv_initialize(handle)
            if (initCode < 0) {
                runCatching { lib.mpv_terminate_destroy(handle) }
                runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
                headlessSurface?.let { s -> headlessSurface = null; runCatching { s.close() } }
                return
            }
            runCatching { DesktopPlayerNativeHost.current.onAfterMpvInit() }

            headers?.forEach { (k, v) ->
                if (k.equals("user-agent", ignoreCase = true)) {
                    lib.mpv_set_property_string(handle, "user-agent", v)
                } else if (k.equals("referer", ignoreCase = true) || k.equals("referrer", ignoreCase = true)) {
                    lib.mpv_set_property_string(handle, "referrer", v)
                }
            }
            val headerList = headers?.entries?.joinToString(",") { "${it.key}: ${it.value.replace(",", "\\,")}" }
            if (!headerList.isNullOrBlank()) {
                lib.mpv_set_property_string(handle, "http-header-fields", headerList)
            }

            shadowHandle = handle
            isRunning.set(true)
            isFileLoaded.set(false)
            eventJob = scope.launch(Dispatchers.IO) {
                while (isRunning.get()) {
                    val eventPtr = lib.mpv_wait_event(handle, 0.2) ?: continue
                    val event = MpvLibrary.MpvEvent(eventPtr)
                    when (event.event_id) {
                        8 -> {
                            isFileLoaded.set(true)
                            AppLogger.i("DesktopTrickplayEngine", "Shadow MPV stream loaded successfully")
                        }
                        21 -> seekSignal.trySend(Unit)
                        7 -> {
                            val endFilePtr = event.data
                            val reason = if (endFilePtr != null) MpvLibrary.MpvEventEndFile(endFilePtr).reason else -1
                            if (reason == 0 || reason == 4) {
                                previewFailed.set(true)
                                isFileLoaded.set(false)
                                seekSignal.trySend(Unit)
                            }
                        }
                    }
                }
            }
            val safeUrl = url.replace("\\", "/")
            val loadRes = lib.mpv_command(handle, arrayOf("loadfile", safeUrl, "replace", null))
            AppLogger.i("DesktopTrickplayEngine", "Lazy shadow MPV loading stream (res=$loadRes)")
        } catch (e: Throwable) {
            AppLogger.e("DesktopTrickplayEngine", "Exception starting lazy shadow MPV: ${e.message}", e)
            isRunning.set(false)
            shadowHandle = null
            val job = eventJob
            eventJob = null
            job?.cancel()
            seekSignal.trySend(Unit)
            runCatching { lib.mpv_wakeup(handle) }
            runCatching { runBlocking { withTimeoutOrNull(1000L) { job?.join() } } }
            runCatching { lib.mpv_terminate_destroy(handle) }
            runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
            headlessSurface?.let { s -> headlessSurface = null; runCatching { s.close() } }
        }
    }

    fun stop() {
        stoppedPermanently.set(true)
        pendingUrl = null
        pendingHeaders = null
        stopInternal(resetStopped = false)
    }

    private fun stopInternal(resetStopped: Boolean) {
        if (resetStopped) stoppedPermanently.set(false)
        isRunning.set(false)
        isFileLoaded.set(false)
        val job = eventJob
        eventJob = null
        job?.cancel()
        seekSignal.trySend(Unit)
        val handle = shadowHandle
        shadowHandle = null
        val surface = headlessSurface
        headlessSurface = null
        if (handle != null) {
            runCatching { MpvLibrary.instanceOrNull?.mpv_wakeup(handle) }
            runCatching {
                runBlocking {
                    withTimeoutOrNull(1500L) {
                        job?.join()
                        engineLock.withLock {}
                    }
                }
            }
            try {
                MpvLibrary.instanceOrNull?.mpv_terminate_destroy(handle)
                AppLogger.i("DesktopTrickplayEngine", "Shadow MPV instance terminated cleanly")
            } catch (e: Throwable) {
                AppLogger.e("DesktopTrickplayEngine", "Error terminating shadow MPV: ${e.message}")
            } finally {
                runCatching { DesktopPlayerNativeHost.current.onMpvDestroyed() }
            }
        }
        surface?.close()
        synchronized(lruCache) {
            lruCache.clear()
        }
    }
}
