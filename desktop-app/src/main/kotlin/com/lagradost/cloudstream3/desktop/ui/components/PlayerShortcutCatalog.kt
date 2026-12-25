package com.lagradost.cloudstream3.desktop.ui.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeDown
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Analytics
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.ui.graphics.vector.ImageVector

data class PlayerShortcutItem(
    val keys: List<String>,
    val description: String,
    val icon: ImageVector? = null,
)

data class PlayerShortcutCategory(
    val title: String,
    val icon: ImageVector,
    val shortcuts: List<PlayerShortcutItem>,
)

/** Single source of player keybindings for the F1 settings screen and the in-player shortcuts modal. */
object PlayerShortcutCatalog {
    val sections: List<PlayerShortcutCategory> = listOf(
        PlayerShortcutCategory(
            title = "Playback & Speed",
            icon = Icons.Default.PlayCircle,
            shortcuts = listOf(
                PlayerShortcutItem(listOf("Space"), "Play / Pause", Icons.Default.PlayArrow),
                PlayerShortcutItem(listOf("K"), "Play / Pause", Icons.Default.PlayArrow),
                PlayerShortcutItem(listOf("+", "]"), "Speed up (+0.25x)", Icons.Default.Speed),
                PlayerShortcutItem(listOf("-", "["), "Slow down (-0.25x)", Icons.Default.Speed),
                PlayerShortcutItem(listOf("Backspace"), "Reset speed to 1.0x", Icons.Default.RestartAlt),
                PlayerShortcutItem(listOf("F"), "Toggle fullscreen", Icons.Default.Fullscreen),
                PlayerShortcutItem(listOf("Double Click"), "Toggle fullscreen", Icons.Default.Fullscreen),
                PlayerShortcutItem(listOf("Hold right side"), "2x playback speed while held", Icons.Default.Speed),
                PlayerShortcutItem(listOf("Hold left side"), "0.5x playback speed while held", Icons.Default.Speed),
                PlayerShortcutItem(listOf("Esc"), "Exit player", Icons.Default.Close),
                PlayerShortcutItem(listOf("Q"), "Exit player", Icons.Default.Close),
                PlayerShortcutItem(listOf("F1"), "Show keyboard shortcuts"),
            ),
        ),
        PlayerShortcutCategory(
            title = "Navigation & Seeking",
            icon = Icons.Default.FastForward,
            shortcuts = listOf(
                PlayerShortcutItem(listOf("←"), "Seek backward (default 10 seconds)", Icons.Default.FastRewind),
                PlayerShortcutItem(listOf("→"), "Seek forward (default 10 seconds)", Icons.Default.FastForward),
                PlayerShortcutItem(listOf("J"), "Seek backward (default 10 seconds)", Icons.Default.FastRewind),
                PlayerShortcutItem(listOf("L"), "Seek forward (default 10 seconds)", Icons.Default.FastForward),
                PlayerShortcutItem(listOf("Shift", "←"), "Micro-seek backward 2 seconds", Icons.Default.FastRewind),
                PlayerShortcutItem(listOf("Shift", "→"), "Micro-seek forward 2 seconds", Icons.Default.FastForward),
                PlayerShortcutItem(listOf("Ctrl", "→"), "Skip 85 seconds (OP / intro)", Icons.Default.FastForward),
                PlayerShortcutItem(listOf("0 – 9"), "Jump to 0% – 90%", Icons.Default.PlayArrow),
                PlayerShortcutItem(listOf("N"), "Next episode", Icons.Default.SkipNext),
                PlayerShortcutItem(listOf("P"), "Toggle picture-in-picture"),
                PlayerShortcutItem(listOf("S"), "Skip intro / outro when the skip button is shown", Icons.Default.SkipNext),
                PlayerShortcutItem(listOf("Shift", "S"), "Take screenshot", Icons.Default.CameraAlt),
                PlayerShortcutItem(listOf("Mouse 4"), "Thumb back: seek backward (configured interval)", Icons.Default.Mouse),
                PlayerShortcutItem(listOf("Mouse 5"), "Thumb forward: seek forward (configured interval)", Icons.Default.Mouse),
                PlayerShortcutItem(listOf("Shift", "D"), "Toggle playback stats", Icons.Default.Analytics),
                PlayerShortcutItem(listOf("Shift", "I"), "Toggle playback stats", Icons.Default.Analytics),
            ),
        ),
        PlayerShortcutCategory(
            title = "Audio & Volume",
            icon = Icons.AutoMirrored.Filled.VolumeUp,
            shortcuts = listOf(
                PlayerShortcutItem(listOf("↑"), "Volume up (+5%)", Icons.AutoMirrored.Filled.VolumeUp),
                PlayerShortcutItem(listOf("↓"), "Volume down (-5%)", Icons.AutoMirrored.Filled.VolumeDown),
                PlayerShortcutItem(listOf("M"), "Mute / unmute", Icons.AutoMirrored.Filled.VolumeOff),
                PlayerShortcutItem(listOf("A"), "Toggle audio-only mode", Icons.AutoMirrored.Filled.VolumeUp),
            ),
        ),
        PlayerShortcutCategory(
            title = "Subtitles & Sync",
            icon = Icons.Default.Subtitles,
            shortcuts = listOf(
                PlayerShortcutItem(listOf("C"), "Cycle subtitle track", Icons.Default.Subtitles),
                PlayerShortcutItem(listOf("V"), "Toggle subtitles on / off", Icons.Default.Subtitles),
                PlayerShortcutItem(listOf("Z"), "Subtitle delay -100 ms", Icons.Default.Subtitles),
                PlayerShortcutItem(listOf("X"), "Subtitle delay +100 ms", Icons.Default.Subtitles),
            ),
        ),
    )
}
