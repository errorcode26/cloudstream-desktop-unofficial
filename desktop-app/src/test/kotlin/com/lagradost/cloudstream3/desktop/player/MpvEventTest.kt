package com.lagradost.cloudstream3.desktop.player

import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Integration test — requires libmpv-2.dll to be present.
 * Run manually with: ./gradlew :desktop-app:nativeTest
 * Excluded from the standard non-native test run via @Tag("native").
 */
@Tag("native")
class MpvEventTest {
    @Test
    fun `rejected HTTP seek cannot finish the current video`() {
        Assumptions.assumeTrue(MpvLibrary.isAvailable)
        val rate = 16_000
        val seconds = 120
        val audioSize = rate * seconds * 2
        val media = ByteBuffer.allocate(44 + audioSize).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray()); putInt(36 + audioSize); put("WAVE".toByteArray())
            put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(1)
            putInt(rate); putInt(rate * 2); putShort(2); putShort(16)
            put("data".toByteArray()); putInt(audioSize)
        }.array()
        val denySeek = AtomicBoolean(false)
        val rejectedSeek = CountDownLatch(1)
        val workers = Executors.newCachedThreadPool()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.executor = workers
        server.createContext("/audio.wav") { exchange ->
            try {
                val range = exchange.requestHeaders.getFirst("Range")
                val start = range?.substringAfter("bytes=")?.substringBefore('-')?.toIntOrNull() ?: 0
                if (denySeek.get() && start > 0) {
                    exchange.sendResponseHeaders(403, -1)
                    rejectedSeek.countDown()
                } else {
                    exchange.responseHeaders.add("Content-Type", "audio/wav")
                    exchange.responseHeaders.add("Accept-Ranges", "bytes")
                    if (range != null) exchange.responseHeaders.add("Content-Range", "bytes $start-${media.size - 1}/${media.size}")
                    exchange.sendResponseHeaders(if (range != null) 206 else 200, (media.size - start).toLong())
                    exchange.responseBody.use { it.write(media, start, media.size - start) }
                }
            } catch (_: java.io.IOException) {
                // A seek closes the previous HTTP connection.
            } finally {
                exchange.close()
            }
        }
        server.start()

        val lib = MpvLibrary.INSTANCE
        com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current.onBeforeMpvInit()
        val handle = requireNotNull(lib.mpv_create())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val state = PlayerState().apply { _isAudioMode.value = true }
        val ready = CountDownLatch(1)
        val finished = AtomicBoolean(false)
        val genuineFinish = CountDownLatch(1)
        val failed = CountDownLatch(1)
        val failureReason = java.util.concurrent.atomic.AtomicReference<String?>()
        val loop = MpvEventLoop(
            scope, state, MpvTrackManager(state),
            onPlaybackReady = { ready.countDown() }, onPlaybackError = { failureReason.set(it); failed.countDown() },
            onFinished = { finished.set(true); genuineFinish.countDown() }, onPositionChange = { _, _ -> }, onEventLoopReady = null,
            isLiveProvider = { false }, isPausedFlow = MutableStateFlow(false), volumeFlow = MutableStateFlow(100.0),
            speedFlow = MutableStateFlow(1.0), isDestroyed = AtomicBoolean(false),
        )
        try {
            mapOf("vo" to "null", "ao" to "null", "config" to "no", "keep-open" to "yes",
                "cache" to "yes", "cache-secs" to "6", "demuxer-max-bytes" to "512000",
                "demuxer-max-back-bytes" to "64000", "cache-pause-initial" to "yes",
                "cache-pause-wait" to "5").forEach { (name, value) -> lib.mpv_set_option_string(handle, name, value) }
            assertTrue(lib.mpv_initialize(handle) >= 0)
            lib.mpv_request_log_messages(handle, "info")
            loop.notifyLoadFile()
            loop.start(handle)
            lib.mpv_command_string(handle, "loadfile http://127.0.0.1:${server.address.port}/audio.wav")
            assertTrue(ready.await(12, TimeUnit.SECONDS), "Expected the HTTP audio stream to start")
            denySeek.set(true)
            loop.notifySeek()
            lib.mpv_command_string(handle, "seek 90 absolute exact")
            assertTrue(rejectedSeek.await(10, TimeUnit.SECONDS), "Expected an uncached byte-range seek")
            assertTrue(failed.await(4, TimeUnit.SECONDS), "Expected a recoverable seek failure")
            assertFalse(finished.get(), "A rejected seek must never dispatch playback completion")
            assertTrue(state.positionMs.value < 10_000L,
                "A failed seek must preserve the last playable position (pos=${state.positionMs.value})")
            assertTrue(failureReason.get()?.startsWith("Seek failed:") == true)
            assertFalse(com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerErrorDiagnostics.isFatalPlaybackError(failureReason.get().orEmpty()))

            // The player reconnects by reloading the failed demuxer. A recovered
            // stream must still deliver a normal end-of-file notification.
            denySeek.set(false)
            lib.mpv_set_property_string(handle, "speed", "4")
            lib.mpv_set_property_string(handle, "start", "117")
            loop.notifyLoadFile()
            lib.mpv_command_string(handle, "loadfile http://127.0.0.1:${server.address.port}/audio.wav replace")
            lib.mpv_set_property_string(handle, "pause", "no")
            assertTrue(genuineFinish.await(15, TimeUnit.SECONDS),
                "Expected a genuine EOF after recovered playback (pos=${MpvLibrary.getPropertyString(handle, "time-pos")}, " +
                    "eof=${MpvLibrary.getPropertyString(handle, "eof-reached")}, pause=${MpvLibrary.getPropertyString(handle, "pause")})")
        } finally {
            runBlocking { loop.cancelAndDetachJob()?.join() }
            scope.cancel()
            lib.mpv_terminate_destroy(handle)
            server.stop(0)
            workers.shutdownNow()
        }
    }

    @Test
    fun testMpvEventLoopAndJnaMapping() {
        val requireMpv = System.getenv("CI")?.equals("true", ignoreCase = true) == true ||
            System.getProperty("cloudstream.requireMpv")?.equals("true", ignoreCase = true) == true

        if (!MpvLibrary.isAvailable) {
            if (requireMpv) {
                fail<Unit>("libmpv-2.dll must be available when CI=true or -Dcloudstream.requireMpv=true")
            } else {
                Assumptions.assumeTrue(false, "libmpv-2.dll not present locally; pass -Dcloudstream.requireMpv=true to require")
            }
        }

        val lib = MpvLibrary.INSTANCE
        com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current.onBeforeMpvInit()
        val mpv = lib.mpv_create()
        if (mpv == null) {
            throw RuntimeException("mpv_create failed! Returning null.")
        }

        try {
            MpvLibrary.INSTANCE.mpv_set_option_string(mpv, "vo", "null")
            MpvLibrary.INSTANCE.mpv_set_option_string(mpv, "ao", "null")
            MpvLibrary.INSTANCE.mpv_set_option_string(mpv, "config", "no")

            val initRes = MpvLibrary.INSTANCE.mpv_initialize(mpv)
            assertTrue(initRes >= 0, "mpv_initialize failed")

            // 1 is MPV_FORMAT_STRING
            MpvLibrary.INSTANCE.mpv_observe_property(mpv, 42L, "volume", 1)

            // Change the volume to trigger an event
            MpvLibrary.INSTANCE.mpv_set_property_string(mpv, "volume", "50.0")

            var foundVolumeEvent = false
            for (i in 0..10) {
                val eventPtr = MpvLibrary.INSTANCE.mpv_wait_event(mpv, 1.0)
                if (eventPtr == null) break

                val event = MpvLibrary.MpvEvent(eventPtr)

                // MPV_EVENT_PROPERTY_CHANGE = 22
                if (event.event_id == 22 && event.reply_userdata == 42L) {
                    val propPtr = event.data
                    if (propPtr != null) {
                        val prop = MpvLibrary.MpvEventProperty(propPtr)
                        if (prop.name == "volume") {
                            foundVolumeEvent = true
                            // Data is char** for MPV_FORMAT_STRING
                            if (prop.format == 1 && prop.data != null) {
                                val stringPtr = prop.data!!.getPointer(0)
                                stringPtr.getString(0)
                            }
                        }
                    }
                }
            }

            assertTrue(foundVolumeEvent, "Failed to catch MPV_EVENT_PROPERTY_CHANGE for volume")
        } finally {
            MpvLibrary.INSTANCE.mpv_terminate_destroy(mpv)
        }
    }
}
