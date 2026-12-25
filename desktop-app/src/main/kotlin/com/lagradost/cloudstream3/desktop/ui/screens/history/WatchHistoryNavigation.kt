package com.lagradost.cloudstream3.desktop.ui.screens.history

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.lagradost.cloudstream3.desktop.data.history.WatchHistorySource
import com.lagradost.cloudstream3.desktop.data.history.WatchHistorySourceResolver
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.navigation.Config
import com.lagradost.common.storage.WatchHistory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun rememberWatchHistoryNavigation(
    onNavigate: (Config) -> Unit,
    onMissingSource: (WatchHistory) -> Unit,
): WatchHistoryNavigation {
    val scope = rememberCoroutineScope()
    val navigate by rememberUpdatedState(onNavigate)
    val relink by rememberUpdatedState(onMissingSource)
    return remember(scope) { WatchHistoryNavigation(scope, { navigate(it) }, { relink(it) }) }
}

internal class WatchHistoryNavigation(
    private val scope: CoroutineScope,
    private val navigate: (Config) -> Unit,
    private val relink: (WatchHistory) -> Unit,
) {
    private val resolver = WatchHistorySourceResolver()
    private val missingSources = mutableStateMapOf<Pair<String, String>, Boolean>()
    private var pending by mutableStateOf<Pair<String, String>?>(null)
    private var openJob: Job? = null

    fun isMissing(history: WatchHistory): Boolean = missingSources[history.apiName to history.showUrl] == true

    fun isLoading(history: WatchHistory): Boolean = pending == (history.apiName to history.showUrl)

    fun open(history: WatchHistory, autoPlay: Boolean) {
        val key = history.apiName to history.showUrl
        if (pending == key && openJob?.isActive == true) return
        openJob?.cancel()
        pending = key
        openJob = scope.launch {
            try {
                val source = withContext(Dispatchers.IO) { resolver.resolve(history) }
                when (source) {
                    is WatchHistorySource.Ready -> {
                        missingSources.remove(key)
                        navigate(Config.Details(
                            providerName = source.provider.name,
                            url = history.showUrl,
                            preloadedName = history.showName,
                            preloadedPoster = history.posterUrl,
                            autoPlay = autoPlay,
                            targetSeason = history.season,
                            targetEpisodeId = history.episodeId,
                        ))
                    }
                    WatchHistorySource.Missing -> {
                        missingSources[key] = true
                        relink(history)
                    }
                    WatchHistorySource.Unavailable -> {
                        missingSources.remove(key)
                        AppToastManager.showWarning("Could not open the saved source. Try again.")
                    }
                }
            } finally {
                if (pending == key) {
                    pending = null
                }
            }
        }
    }
}
