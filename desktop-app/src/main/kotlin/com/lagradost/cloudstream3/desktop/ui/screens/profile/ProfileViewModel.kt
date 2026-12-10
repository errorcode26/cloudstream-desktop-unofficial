package com.lagradost.cloudstream3.desktop.ui.screens.profile

import com.lagradost.cloudstream3.desktop.profile.ProfileManager
import com.lagradost.cloudstream3.desktop.ui.base.BaseMviViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.profile.contract.ProfilePinPrompt
import com.lagradost.cloudstream3.desktop.ui.screens.profile.contract.ProfileUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.profile.contract.ProfileUiEvent
import com.lagradost.cloudstream3.desktop.ui.screens.profile.contract.ProfileUiState
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ProfileViewModel : BaseMviViewModel<ProfileUiState, ProfileUiEvent, ProfileUiEffect>(
    ProfileUiState(
        profiles = ProfileManager.profiles.value,
        activeProfile = ProfileManager.activeProfile.value,
        autoSignIn = ProfileManager.autoSignIn.value,
    ),
) {

    init {
        viewModelScope.launch {
            ProfileManager.profiles.collect { list ->
                updateState { copy(profiles = list) }
            }
        }
        viewModelScope.launch {
            ProfileManager.activeProfile.collect { active ->
                updateState { copy(activeProfile = active) }
            }
        }
        viewModelScope.launch {
            ProfileManager.autoSignIn.collect { auto ->
                updateState { copy(autoSignIn = auto) }
            }
        }
    }

    override fun handleEvent(event: ProfileUiEvent) {
        when (event) {
            is ProfileUiEvent.OnToggleManageMode -> {
                updateState { copy(isManageMode = event.isManage) }
            }
            is ProfileUiEvent.OnToggleAutoSignIn -> {
                ProfileManager.setAutoSignIn(event.enabled)
            }
            is ProfileUiEvent.OnSelectProfile -> selectProfile(event.profileId)
            ProfileUiEvent.OnDismissPinPrompt -> {
                updateState {
                    if (isSwitchingProfile || pinPrompt?.isAccepted == true) this else copy(pinPrompt = null)
                }
            }
            is ProfileUiEvent.OnVerifyPin -> {
                val state = uiState.value
                val prompt = state.pinPrompt ?: return
                if (prompt.profileId == event.profileId && !prompt.isAccepted && !state.isSwitchingProfile) {
                    switchProfile(prompt.profileId, event.pin)
                }
            }
            is ProfileUiEvent.OnPinPromptFinished -> {
                val prompt = uiState.value.pinPrompt ?: return
                if (prompt.profileId == event.profileId && prompt.isAccepted) {
                    updateState { copy(pinPrompt = null) }
                    sendEffect(ProfileUiEffect.NavigateHome)
                }
            }
            is ProfileUiEvent.OnOpenEdit -> {
                updateState { copy(editingProfile = event.profile, isCreatingNew = false) }
            }
            is ProfileUiEvent.OnOpenCreate -> {
                updateState { copy(editingProfile = null, isCreatingNew = true) }
            }
            is ProfileUiEvent.OnDismissEdit -> {
                updateState { copy(editingProfile = null, isCreatingNew = false) }
            }
        }
    }

    private fun selectProfile(profileId: Int) {
        val state = uiState.value
        if (state.isSwitchingProfile || state.pinPrompt != null) return
        val profile = ProfileManager.profiles.value.firstOrNull { it.id == profileId } ?: return
        if (profile.hasPin) {
            val length = profile.pinCode.orEmpty().trim().length.coerceIn(4, 6)
            updateState { copy(pinPrompt = ProfilePinPrompt(profile.id, profile.name, length)) }
        } else {
            switchProfile(profile.id)
        }
    }

    private fun switchProfile(profileId: Int, pin: String? = null) {
        updateState { copy(isSwitchingProfile = true) }
        viewModelScope.launch {
            val result = runCatching {
                withContext(Dispatchers.IO) { ProfileManager.switchProfile(profileId, pin) }
            }.onFailure {
                ensureActive()
                AppLogger.w("Failed to switch profiles", it)
            }
            val switched = result.getOrDefault(false)
            updateState {
                val prompt = pinPrompt?.let {
                    if (switched) it.copy(isAccepted = true)
                    else it.copy(
                        failedAttempts = it.failedAttempts + 1,
                        errorMessage = if (result.isFailure) "Unable to switch profiles. Try again." else "Incorrect PIN. Try again.",
                    )
                }
                copy(isSwitchingProfile = false, pinPrompt = prompt)
            }
            if (switched && pin == null) sendEffect(ProfileUiEffect.NavigateHome)
        }
    }
}
