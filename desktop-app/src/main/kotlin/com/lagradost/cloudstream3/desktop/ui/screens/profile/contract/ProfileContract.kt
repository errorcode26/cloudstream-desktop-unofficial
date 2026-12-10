package com.lagradost.cloudstream3.desktop.ui.screens.profile.contract

import com.lagradost.cloudstream3.desktop.profile.Profile
import com.lagradost.cloudstream3.desktop.ui.base.UiEffect
import com.lagradost.cloudstream3.desktop.ui.base.UiEvent
import com.lagradost.cloudstream3.desktop.ui.base.UiState

data class ProfilePinPrompt(
    val profileId: Int,
    val profileName: String,
    val pinLength: Int,
    val failedAttempts: Int = 0,
    val errorMessage: String? = null,
    val isAccepted: Boolean = false,
)

data class ProfileUiState(
    val profiles: List<Profile> = emptyList(),
    val activeProfile: Profile = Profile(),
    val isManageMode: Boolean = false,
    val editingProfile: Profile? = null,
    val isCreatingNew: Boolean = false,
    val pinPrompt: ProfilePinPrompt? = null,
    val isSwitchingProfile: Boolean = false,
    val autoSignIn: Boolean = false,
) : UiState

sealed interface ProfileUiEvent : UiEvent {
    data class OnToggleManageMode(val isManage: Boolean) : ProfileUiEvent
    data class OnToggleAutoSignIn(val enabled: Boolean) : ProfileUiEvent
    data class OnSelectProfile(val profileId: Int) : ProfileUiEvent
    data object OnDismissPinPrompt : ProfileUiEvent
    class OnVerifyPin(val profileId: Int, val pin: String) : ProfileUiEvent
    data class OnPinPromptFinished(val profileId: Int) : ProfileUiEvent
    data class OnOpenEdit(val profile: Profile) : ProfileUiEvent
    object OnOpenCreate : ProfileUiEvent
    object OnDismissEdit : ProfileUiEvent
}

sealed interface ProfileUiEffect : UiEffect {
    object NavigateHome : ProfileUiEffect
}
