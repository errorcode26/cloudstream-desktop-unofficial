package com.lagradost.cloudstream3.desktop.explore.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import com.fasterxml.jackson.databind.JsonNode
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.desktop.explore.models.ExploreItem
import com.lagradost.cloudstream3.desktop.metadata.stremio.StremioAddonClient
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbEnrichmentService
import com.lagradost.cloudstream3.desktop.ui.screens.details.TmdbRateLimiter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

private val imdbTitleId = Regex("tt[0-9]+")

@Composable
internal fun rememberPickerRating(item: ExploreItem, searching: Boolean): Double? {
    val supplied = item.rating.validRating()
    val tmdbId = item.tmdbId ?: item.id.takeIf { it.startsWith("tmdb:") }?.substringAfterLast(':')?.toIntOrNull()
    val imdbId = listOfNotNull(item.imdbId, item.id).firstOrNull(imdbTitleId::matches)
    val searchingState = rememberUpdatedState(searching)
    val resolved = produceState<Double?>(null, item.type, tmdbId, imdbId, supplied) {
        value = supplied
        if (supplied != null || (imdbId == null && tmdbId == null)) return@produceState
        snapshotFlow { searchingState.value }.first { !it }
        value = fetchPickerRating(item.type, imdbId, tmdbId)
    }
    return supplied ?: resolved.value
}

private suspend fun fetchPickerRating(type: String, imdbId: String?, tmdbId: Int?): Double? {
    try {
        if (imdbId != null) {
            StremioAddonClient.getMeta(imdbId, type)?.imdbRating?.toDoubleOrNull().validRating()?.let { return it }
        }
        val apiKey = TmdbEnrichmentService.TMDB_API_KEY
        if (apiKey.isBlank()) return null
        val endpoint = if (type.equals("movie", ignoreCase = true)) "movie" else "tv"
        TmdbRateLimiter.acquire()
        val details = if (tmdbId != null && tmdbId > 0) {
            app.get(
                "https://api.themoviedb.org/3/$endpoint/$tmdbId",
                params = mapOf("api_key" to apiKey),
                timeout = 5_000L,
            ).parsedSafe<JsonNode>()
        } else if (imdbId != null) {
            app.get(
                "https://api.themoviedb.org/3/find/$imdbId",
                params = mapOf("api_key" to apiKey, "external_source" to "imdb_id"),
                timeout = 5_000L,
            ).parsedSafe<JsonNode>()?.get("${endpoint}_results")?.takeIf { it.size() == 1 }?.get(0)
        } else null
        return details?.get("vote_average")?.asDouble().validRating()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    }
}

private fun Double?.validRating(): Double? = this?.takeIf { it.isFinite() && it > 0.0 && it <= 10.0 }
