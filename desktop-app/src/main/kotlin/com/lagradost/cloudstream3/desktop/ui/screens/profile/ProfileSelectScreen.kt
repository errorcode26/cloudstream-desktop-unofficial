package com.lagradost.cloudstream3.desktop.ui.screens.profile

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.profile.Profile
import com.lagradost.cloudstream3.desktop.profile.ProfileAvatar
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopNavigationTransitions
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.FocusLayerBoundary
import com.lagradost.cloudstream3.desktop.ui.components.ProfilePinDialogHost
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.desktopFocusRing
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.handleEscapeKey
import com.lagradost.cloudstream3.desktop.ui.components.rememberProfileViewModel
import com.lagradost.cloudstream3.desktop.ui.screens.profile.contract.ProfileUiEffect
import com.lagradost.cloudstream3.desktop.ui.screens.profile.contract.ProfileUiEvent

@Composable
fun ProfileSelectScreen(
    viewModel: ProfileViewModel = rememberProfileViewModel(),
    onNavigateHome: () -> Unit,
) {
    val uiState by viewModel.uiState.collectAsState()
    val navigateHome by rememberUpdatedState(onNavigateHome)

    LaunchedEffect(viewModel) {
        viewModel.effectFlow.collect { effect ->
            when (effect) {
                is ProfileUiEffect.NavigateHome -> navigateHome()
            }
        }
    }

    ProfilePinDialogHost(viewModel, uiState)

    val reducedMotion = DesktopNavigationTransitions.rememberReducedMotion()
    AnimatedContent(
        targetState = Pair(uiState.isCreatingNew, uiState.editingProfile?.id),
        transitionSpec = {
            val enteringEditor = targetState.first || targetState.second != null
            DesktopNavigationTransitions.focusCanvasTransform(
                entering = enteringEditor,
                reducedMotion = reducedMotion,
            )
        },
        label = "profile_select_editor_transition",
    ) { (isCreating, editingProfileId) ->
        val targetIsEditing = isCreating || editingProfileId != null
        val currentIsEditing = uiState.isCreatingNew || uiState.editingProfile != null
        FocusLayerBoundary(
            active = (targetIsEditing == currentIsEditing),
            restoreFocus = false,
            modifier = Modifier.fillMaxSize(),
        ) {
        if (targetIsEditing) {
            val editViewModel = remember(isCreating, editingProfileId) {
                ProfileEditViewModel(
                    profileId = if (isCreating) null else editingProfileId,
                    switchOnSaveWhenCreated = false,
                )
            }
            DisposableEffect(editViewModel) {
                onDispose { editViewModel.dispose() }
            }
            ProfileEditScreen(
                viewModel = editViewModel,
                onBack = { viewModel.onEvent(ProfileUiEvent.OnDismissEdit) },
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .handleEscapeKey(enabled = uiState.isManageMode) {
                        viewModel.onEvent(ProfileUiEvent.OnToggleManageMode(false))
                    },
                contentAlignment = Alignment.Center,
            ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 900.dp)
                    .padding(horizontal = 32.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = if (uiState.isManageMode) "Manage Profiles" else "Who's Watching?",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.ExtraBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    letterSpacing = 0.5.sp,
                )
                Spacer(modifier = Modifier.height(8.dp))
                Text(
                    text = if (uiState.isManageMode) "Click any profile to customize its name, colors, picture, or PIN." else "Select a profile to continue watching your movies and series.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(40.dp))

                // Profiles Grid with ample unconstrained space
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(28.dp),
                    contentPadding = PaddingValues(12.dp),
                ) {
                    items(uiState.profiles, key = { it.id }) { profile ->
                        ProfileCardItem(
                            profile = profile,
                            isManageMode = uiState.isManageMode,
                            isActive = profile.id == uiState.activeProfile.id,
                            onClick = {
                                if (uiState.isManageMode) {
                                    viewModel.onEvent(ProfileUiEvent.OnOpenEdit(profile))
                                } else {
                                    viewModel.onEvent(ProfileUiEvent.OnSelectProfile(profile.id))
                                }
                            },
                        )
                    }

                    // Add Profile Card
                    if (uiState.profiles.size < 8) {
                        item {
                            AddProfileCardItem(onClick = { viewModel.onEvent(ProfileUiEvent.OnOpenCreate) })
                        }
                    }
                }

                Spacer(modifier = Modifier.height(44.dp))

                // Bottom Actions
                if (uiState.isManageMode) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)),
                        modifier = Modifier.padding(bottom = 16.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Column {
                                Text(
                                    "Auto Sign-In on Launch",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    "Automatically sign in to active profile at startup without prompting",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = uiState.autoSignIn,
                                onCheckedChange = { checked ->
                                    viewModel.onEvent(ProfileUiEvent.OnToggleAutoSignIn(checked))
                                },
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    if (uiState.isManageMode) {
                        DesktopButton(
                            onClick = { viewModel.onEvent(ProfileUiEvent.OnToggleManageMode(false)) },
                            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 12.dp),
                        ) {
                            Text("Done", fontWeight = FontWeight.Bold)
                        }
                    } else {
                        DesktopOutlinedButton(
                            onClick = { viewModel.onEvent(ProfileUiEvent.OnToggleManageMode(true)) },
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                            ),
                            border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
                                brush = Brush.linearGradient(listOf(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.2f))),
                            ),
                            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Manage Profiles", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
        }
        }
    }
}

@Composable
private fun ProfileCardItem(
    profile: Profile,
    isManageMode: Boolean,
    isActive: Boolean,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isActiveVisual = isHovered || isFocused

    val scale by animateFloatAsState(
        targetValue = if (isActiveVisual) 1.06f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    )

    val borderColor by animateColorAsState(
        targetValue = when {
            isActiveVisual -> MaterialTheme.colorScheme.primary
            isActive -> MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)
            else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
        },
        animationSpec = spring(stiffness = Spring.StiffnessLow),
    )

    Column(
        modifier = Modifier
            .width(130.dp)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = CircleShape, showRing = false)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(110.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .desktopFocusRing(isFocused = isFocused, shape = CircleShape)
                .border(if (isActiveVisual || isActive) 2.5.dp else 1.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            ProfileAvatar(
                profile = profile,
                size = 110.dp,
                shape = CircleShape,
                fontSize = 44.sp,
            )

            // PIN Lock Indicator
            if (profile.hasPin && !isManageMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(24.dp)
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.65f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Lock, contentDescription = "Locked", tint = Color.White, modifier = Modifier.size(13.dp))
                }
            }

            // Kids Mode Indicator
            if (profile.isKids && !isManageMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                ) {
                    Text("KIDS", fontSize = 9.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }

            // Manage Mode Pencil Overlay
            if (isManageMode) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                        .background(Color.Black.copy(alpha = 0.55f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.Edit, contentDescription = "Edit", tint = Color.White, modifier = Modifier.size(32.dp))
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Profile Name with unconstrained visible height
        Text(
            text = profile.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (isHovered || isActive) FontWeight.Bold else FontWeight.SemiBold,
            color = if (isHovered) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )

        if (isActive && !isManageMode) {
            Spacer(modifier = Modifier.height(3.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF4CAF50)))
                Text(
                    "Active",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF4CAF50),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}

@Composable
private fun AddProfileCardItem(
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val isActiveVisual = isHovered || isFocused

    val scale by animateFloatAsState(
        targetValue = if (isActiveVisual) 1.06f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
    )

    Column(
        modifier = Modifier
            .width(130.dp)
            .hoverable(interactionSource)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = CircleShape, showRing = false)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(110.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .desktopFocusRing(isFocused = isFocused, shape = CircleShape)
                .clip(CircleShape)
                .background(
                    if (isActiveVisual) {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f)
                    },
                )
                .border(
                    1.dp,
                    if (isActiveVisual) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f),
                    CircleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = "Add Profile",
                modifier = Modifier.size(36.dp),
                tint = if (isActiveVisual) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        Text(
            text = "Add Profile",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = if (isActiveVisual) FontWeight.Bold else FontWeight.Medium,
            color = if (isActiveVisual) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
