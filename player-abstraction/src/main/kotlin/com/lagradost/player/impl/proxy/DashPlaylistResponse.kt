package com.lagradost.player.impl.proxy

import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondBytes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Response

internal object DashPlaylistResponse {
    suspend fun respond(
        call: ApplicationCall,
        response: Response,
        session: LocalStreamProxy.ProxySession,
        port: Int,
        sessionId: String,
        url: String,
        representation: String?,
        clearKey: String?,
        tracksListener: ProxyTracksListener?,
    ) {
        val content = withContext(Dispatchers.IO) {
            response.use { it.body.source().readUtf8() }
        }
        val converter = NativeMpdConverter()
        val mpd = converter.parseManifest(content)
        session.mpdCache[url] = LocalStreamProxy.MpdCacheEntry(content, System.currentTimeMillis(), converter.isDynamicManifest(mpd))
        val playlist = if (representation == null) {
            converter.convertMasterPlaylist(mpd, port, sessionId, url, clearKey, tracksListener)
        } else {
            converter.convertMediaPlaylist(mpd, representation, port, sessionId, url, clearKey)
        }
        call.response.header("Content-Type", "application/vnd.apple.mpegurl")
        call.respondBytes(playlist.toByteArray(Charsets.UTF_8), status = HttpStatusCode.OK)
    }
}
