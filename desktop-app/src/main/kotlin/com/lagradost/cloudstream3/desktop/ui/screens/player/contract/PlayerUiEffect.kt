package com.lagradost.cloudstream3.desktop.ui.screens.player.contract

import com.lagradost.cloudstream3.desktop.ui.base.UiEffect

sealed interface PlayerUiEffect : UiEffect {
    data class ShowToast(val message: String) : PlayerUiEffect
    data object ClosePlayer : PlayerUiEffect
    data class ShowError(val message: String) : PlayerUiEffect
    data class ShowVideoEnded(val hasNextEpisode: Boolean, val autoPlayEnabled: Boolean) : PlayerUiEffect
    data class SyncSleepTimer(val modeValue: String) : PlayerUiEffect
    data object CancelCountdown : PlayerUiEffect
    data object ShowInactivityPrompt : PlayerUiEffect
    data object HideInactivityPrompt : PlayerUiEffect
}
