package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

internal data class VideoEndedPrompt(
    val hasNextEpisode: Boolean,
    val autoPlayEnabled: Boolean,
)

@Stable
internal class ComposePlayerEffectState {
    var toastMessage by mutableStateOf<String?>(null)
    var videoEndedPrompt by mutableStateOf<VideoEndedPrompt?>(null)
    var sleepTimerMode by mutableStateOf("off")
    var inactivityPromptVisible by mutableStateOf(false)
}
