package com.lagradost.cloudstream3.desktop.network

import okhttp3.Call
import okhttp3.EventListener
import okhttp3.Response
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * EventListener that closes unconsumed [Response] bodies when a [Call] finishes
 * and reports real transport milestones to [NetworkHealthMonitor].
 */
class LeakSafeEventListener : EventListener() {

    private val liveResponses = ConcurrentHashMap<Call, WeakReference<Response>>()
    private val trackedCalls = ConcurrentHashMap<Call, Long>()

    override fun callStart(call: Call) {
        val request = call.request()
        val url = request.url
        val path = url.encodedPath.lowercase(Locale.US)
        val accept = request.header("Accept")?.lowercase(Locale.US).orEmpty()
        val isBackgroundAsset = MEDIA_OR_IMAGE_EXTENSIONS.any { path.endsWith(it) } ||
            accept.startsWith("image/") ||
            accept.startsWith("video/") ||
            accept.startsWith("audio/") ||
            BACKGROUND_ASSET_PATH_SEGMENTS.any { path.contains(it) }
        val callId = NetworkHealthMonitor.startCallTracking(
            host = url.host,
            isBackgroundAsset = isBackgroundAsset,
        )
        if (callId >= 0L) {
            trackedCalls[call] = callId
        }
    }

    override fun responseHeadersStart(call: Call) {
        trackedCalls[call]?.let { NetworkHealthMonitor.markResponseHeadersStarted(it) }
    }

    override fun responseHeadersEnd(call: Call, response: Response) {
        liveResponses[call] = WeakReference(response)
    }

    override fun callEnd(call: Call) {
        trackedCalls.remove(call)?.let { NetworkHealthMonitor.finishCallTracking(it, failed = false) }
        closeIfLeaked(call)
    }

    override fun callFailed(call: Call, ioe: IOException) {
        trackedCalls.remove(call)?.let { NetworkHealthMonitor.finishCallTracking(it, failed = true) }
        closeIfLeaked(call)
    }

    private fun closeIfLeaked(call: Call) {
        val ref = liveResponses.remove(call) ?: return
        val response = ref.get() ?: return
        try {
            response.body.close()
        } catch (_: Throwable) {
        }
    }

    companion object {
        private val MEDIA_OR_IMAGE_EXTENSIONS = listOf(
            ".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif", ".svg",
            ".mp4", ".m3u8", ".ts", ".mkv", ".webm", ".mp3", ".aac",
        )
        private val BACKGROUND_ASSET_PATH_SEGMENTS = listOf(
            "/t/p/", "/avatar", "/avatars/", "/favicon",
        )
        val FACTORY: Factory = Factory { LeakSafeEventListener() }
    }
}
