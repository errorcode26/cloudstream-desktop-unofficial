package com.lagradost.cloudstream3.desktop.player.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.player.PlayerConfig
import com.lagradost.cloudstream3.desktop.player.ShaderManager
import com.lagradost.cloudstream3.desktop.ui.screens.player.PlayerState
import com.lagradost.common.storage.DesktopDataStore
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private val TEXT_COLORS = listOf("#FFFFFF", "#FFFF00", "#00FFFF", "#FF9900", "#FF5555", "#55FF55")
private val BORDER_COLORS = listOf("#000000", "#FFFFFF", "#FFFF00", "#00FFFF", "#FF9900", "#FF5555", "#55FF55")
private val PAUSE_INFO_MODES = listOf(
    "delay_5s" to "5 Seconds Idle (Recommended)",
    "delay_10s" to "10 Seconds Idle",
    "delay_20s" to "20 Seconds Idle",
    "immediate" to "Immediately on Pause",
    "off" to "Disabled (Always Clean Frame)",
)

@Composable
internal fun SubtitleAppearanceModal(
    hazeState: HazeState,
    subtitleDelayMs: Long,
    onSetSubDelay: (Long) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
    playerState: PlayerState?,
) {
    var activeTab by remember { mutableStateOf(0) } // 0=Style, 1=Timing
    var overrideStyles by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_ENABLE_SUB_OVERRIDE) ?: true) }
    var removeCC by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SUB_REMOVE_CAPTIONS) ?: false) }
    var removeBloat by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SUB_REMOVE_BLOAT) ?: true) }
    var uppercase by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_SUB_UPPERCASE) ?: false) }
    var fontSize by remember { mutableStateOf((DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_SIZE) ?: "45").toFloatOrNull() ?: 45f) }
    var textColor by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_COLOR) ?: "#FFFFFF") }
    var bold by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_BOLD) == "yes") }
    var italic by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_ITALIC) == "yes") }
    var borderColor by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_BORDER_COLOR) ?: "#000000") }
    var borderSize by remember { mutableStateOf((DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_BORDER_SIZE) ?: "3").toFloatOrNull() ?: 3f) }
    var shadowOffset by remember { mutableStateOf((DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_SHADOW_OFFSET) ?: "0").toFloatOrNull() ?: 0f) }
    var shadowBlur by remember { mutableStateOf((DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_BLUR) ?: "0").toFloatOrNull() ?: 0f) }
    var bgKey by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_BG) ?: "#00000000") }
    var pos by remember { mutableStateOf((DesktopDataStore.getKey<String>(PlayerConfig.PREF_SUB_POS) ?: "100").toFloatOrNull() ?: 100f) }
    val scope = rememberCoroutineScope()

    fun saveStr(key: String, value: String) {
        scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(key, value) }
    }
    fun saveBool(key: String, value: Boolean) {
        scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(key, value) }
    }

    Box(
        modifier = Modifier
            .widthIn(min = 480.dp, max = 560.dp)
            .heightIn(max = 620.dp)
            .playerGlass(hazeState, RoundedCornerShape(18.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ModalHeaderWithBack(title = "Subtitles", onBack = onBack, onClose = onClose)
            SettingsTabRow(tabs = listOf("Style", "Timing"), selected = activeTab, onSelect = { activeTab = it })

            if (activeTab == 0) {
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Live preview card
                    val previewBg = when {
                        bgKey.contains("80000000") -> Color(0x80000000)
                        bgKey.equals("#FF000000", ignoreCase = true) -> Color.Black
                        else -> Color.Transparent
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(78.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF1A1E28))
                            .border(1.dp, ComposePlayerTokens.BorderSubtle, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (uppercase) "THE QUICK BROWN FOX JUMPS" else "The quick brown fox jumps",
                            color = parseHexColor(textColor, Color.White),
                            fontSize = (fontSize * 0.42f).coerceIn(12f, 28f).sp,
                            fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                            fontStyle = if (italic) FontStyle.Italic else FontStyle.Normal,
                            modifier = Modifier.background(previewBg, RoundedCornerShape(4.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }

                    SettingsCard("Processing & Overrides") {
                        SettingsSwitchRow("Override Embedded Styles", "Forces custom styles over ASS subtitles", overrideStyles) {
                            overrideStyles = it; saveBool(PlayerConfig.PREF_ENABLE_SUB_OVERRIDE, it)
                        }
                        SettingsSwitchRow("Remove Closed Captions (CC/SDH)", "Filters [MUSIC] and speaker tags", removeCC) {
                            removeCC = it; saveBool(PlayerConfig.PREF_SUB_REMOVE_CAPTIONS, it)
                        }
                        SettingsSwitchRow("Remove Promotional Bloat", "Strips ads, URLs, and watermarks", removeBloat) {
                            removeBloat = it; saveBool(PlayerConfig.PREF_SUB_REMOVE_BLOAT, it)
                        }
                        SettingsSwitchRow("Uppercase All Subtitles", null, uppercase) {
                            uppercase = it; saveBool(PlayerConfig.PREF_SUB_UPPERCASE, it)
                        }
                    }
                    SettingsCard("Typography") {
                        SettingsSliderRow("Font Size", "${fontSize.roundToInt()}px", fontSize, 20f..100f) {
                            fontSize = it; saveStr(PlayerConfig.PREF_SUB_SIZE, it.roundToInt().toString())
                        }
                        ColorDotRow("Text Color", TEXT_COLORS, textColor) {
                            textColor = it; saveStr(PlayerConfig.PREF_SUB_COLOR, it)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            PlayerGlassPill("Bold", RoundedCornerShape(8.dp), active = bold, onClick = {
                                bold = !bold; saveStr(PlayerConfig.PREF_SUB_BOLD, if (bold) "yes" else "no")
                            })
                            PlayerGlassPill("Italic", RoundedCornerShape(8.dp), active = italic, onClick = {
                                italic = !italic; saveStr(PlayerConfig.PREF_SUB_ITALIC, if (italic) "yes" else "no")
                            })
                        }
                    }
                    SettingsCard("Border, Shadow & Position") {
                        ColorDotRow("Border Color", BORDER_COLORS, borderColor) {
                            borderColor = it; saveStr(PlayerConfig.PREF_SUB_BORDER_COLOR, it)
                        }
                        SettingsSliderRow("Border Size", "${borderSize.roundToInt()}px", borderSize, 0f..10f) {
                            borderSize = it; saveStr(PlayerConfig.PREF_SUB_BORDER_SIZE, it.roundToInt().toString())
                        }
                        SettingsSliderRow("Shadow Offset", "${shadowOffset.roundToInt()}px", shadowOffset, 0f..10f) {
                            shadowOffset = it; saveStr(PlayerConfig.PREF_SUB_SHADOW_OFFSET, it.roundToInt().toString())
                        }
                        SettingsSliderRow("Shadow Blur", "${shadowBlur.roundToInt()}px", shadowBlur, 0f..10f) {
                            shadowBlur = it; saveStr(PlayerConfig.PREF_SUB_BLUR, it.roundToInt().toString())
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("#00000000" to "None", "#80000000" to "Semi", "#FF000000" to "Solid").forEach { (k, label) ->
                                PlayerGlassPill(label, RoundedCornerShape(8.dp), active = bgKey.equals(k, ignoreCase = true), onClick = {
                                    bgKey = k; saveStr(PlayerConfig.PREF_SUB_BG, k)
                                })
                            }
                        }
                        SettingsSliderRow("Vertical Position", "${pos.roundToInt()}%", pos, 0f..100f) {
                            pos = it; saveStr(PlayerConfig.PREF_SUB_POS, it.roundToInt().toString())
                        }
                    }
                    PlayerGlassPill("Reset Subtitle Styles to Default", RoundedCornerShape(10.dp), onClick = {
                        fontSize = 45f; textColor = "#FFFFFF"; bold = false; italic = false
                        borderColor = "#000000"; borderSize = 3f; shadowOffset = 0f; shadowBlur = 0f
                        bgKey = "#00000000"; pos = 100f
                        saveStr(PlayerConfig.PREF_SUB_SIZE, "45"); saveStr(PlayerConfig.PREF_SUB_COLOR, "#FFFFFF")
                        saveStr(PlayerConfig.PREF_SUB_BOLD, "no"); saveStr(PlayerConfig.PREF_SUB_ITALIC, "no")
                        saveStr(PlayerConfig.PREF_SUB_BORDER_COLOR, "#000000"); saveStr(PlayerConfig.PREF_SUB_BORDER_SIZE, "3")
                        saveStr(PlayerConfig.PREF_SUB_SHADOW_OFFSET, "0"); saveStr(PlayerConfig.PREF_SUB_BLUR, "0")
                        saveStr(PlayerConfig.PREF_SUB_BG, "#00000000"); saveStr(PlayerConfig.PREF_SUB_POS, "100")
                        playerState?.showToast("Subtitle styles reset")
                    }, modifier = Modifier.fillMaxWidth())
                }
            } else {
                SettingsCard("Subtitle Timing") {
                    Text("Hotkeys: Z / X (±100ms)", color = Color.White.copy(alpha = 0.55f), fontSize = 11.5.sp)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PlayerGlassPill("−.5s", RoundedCornerShape(8.dp), onClick = { onSetSubDelay(subtitleDelayMs - 500L) })
                        PlayerGlassPill("−", RoundedCornerShape(8.dp), onClick = { onSetSubDelay(subtitleDelayMs - 100L) })
                        Text("${subtitleDelayMs}ms", color = Color.White, fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 8.dp))
                        PlayerGlassPill("+", RoundedCornerShape(8.dp), onClick = { onSetSubDelay(subtitleDelayMs + 100L) })
                        PlayerGlassPill("+.5s", RoundedCornerShape(8.dp), onClick = { onSetSubDelay(subtitleDelayMs + 500L) })
                        PlayerGlassPill("Reset", RoundedCornerShape(8.dp), onClick = { onSetSubDelay(0L) })
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlaybackSettingsModal(
    hazeState: HazeState,
    hwdecCurrent: String,
    isInterpolationEnabled: Boolean,
    showStats: Boolean,
    showClock: Boolean,
    showEndTime: Boolean,
    showServerQuality: Boolean,
    playerTheme: String = "modern_default",
    pauseInfoMode: String,
    pauseShowCast: Boolean,
    activeShader: String,
    onShowClockChange: (Boolean) -> Unit,
    onShowEndTimeChange: (Boolean) -> Unit,
    onShowServerQualityChange: (Boolean) -> Unit,
    onPlayerThemeChange: (String) -> Unit = {},
    onPauseInfoModeChange: (String) -> Unit,
    onPauseShowCastChange: (Boolean) -> Unit,
    onToggleInterpolation: (Boolean) -> Unit,
    onToggleStats: (Boolean) -> Unit,
    onSetHwdec: (String) -> Unit,
    onSetAspect: (String) -> Unit,
    onSetCrop: (String) -> Unit,
    onSetShader: (String) -> Unit,
    onSetMpvProp: (String, String) -> Unit,
    onAudioFiltersChanged: () -> Unit,
    onClose: () -> Unit,
) {
    var tab by remember { mutableStateOf(0) } // 0=General, 1=Video, 2=Audio, 3=Shaders
    var autoPlay by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUTO_PLAY) ?: true) }
    var sharpness by remember { mutableStateOf("spline36") }
    var hdrTone by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_HDR_TONE_MAPPING) ?: "spline") }
    var hdrPeak by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_HDR_COMPUTE_PEAK) ?: true) }
    var deband by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_DEBAND_QUALITY) ?: "off") }
    var dither by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_DITHERING) ?: "fruit") }
    var audioNorm by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUDIO_NORMALIZATION) ?: false) }
    var audioNormStr by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_AUDIO_NORM_STRENGTH) ?: "Medium") }
    var volMax by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUDIO_VOLUME_MAX) ?: false) }
    var eqPreset by remember { mutableStateOf(DesktopDataStore.getKey<String>(PlayerConfig.PREF_AUDIO_EQ_PRESET) ?: "Flat") }
    var spatial by remember { mutableStateOf(DesktopDataStore.getKey<Boolean>(PlayerConfig.PREF_AUDIO_SPATIAL) ?: false) }
    var audioDelay by remember { mutableStateOf(DesktopDataStore.getKey<Float>(PlayerConfig.PREF_AUDIO_DELAY) ?: 0f) }
    val shaders = remember { runCatching { ShaderManager.getAvailableShaders() }.getOrDefault(emptyList()) }
    val scope = rememberCoroutineScope()

    Box(
        modifier = Modifier
            .widthIn(min = 540.dp, max = 640.dp)
            .heightIn(max = 620.dp)
            .playerGlass(hazeState, RoundedCornerShape(18.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ModalHeader(title = "Playback Settings", subtitle = "Configure video rendering, audio processing, and player behavior", onClose = onClose)
            SettingsTabRow(tabs = listOf("General", "Video", "Audio", "Custom Filters"), selected = tab, onSelect = { tab = it })

            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when (tab) {
                    0 -> {
                        SettingsCard("Playback Automation") {
                            SettingsSwitchRow("Auto Next Episode", "Automatically queue next episode on finish", autoPlay) {
                                autoPlay = it; scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUTO_PLAY, it) }
                            }
                        }
                        SettingsCard("Display & HUD") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Column {
                                    Text("Player Style", color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                                    Text("Choose your preferred control layout", color = Color.White.copy(alpha = 0.52f), fontSize = 11.sp)
                                }
                                ChipSelectorRow(
                                    items = listOf("modern_default" to "Standard", "horizon_cinema" to "Horizon Cinema"),
                                    activeKey = playerTheme,
                                    onSelect = onPlayerThemeChange,
                                )
                            }
                            SettingsSwitchRow("Show End Time", "Display estimated time when video ends", showEndTime, onShowEndTimeChange)
                            SettingsSwitchRow("Show Current Clock", "Show system clock in top player bar", showClock, onShowClockChange)
                            SettingsSwitchRow("Show Server & Quality", "Show active source under title", showServerQuality, onShowServerQualityChange)
                        }
                        SettingsCard("Pause Metadata Overlay") {
                            PAUSE_INFO_MODES.forEach { (key, label) ->
                                TrackOptionRow(label = label, selected = pauseInfoMode == key, onClick = { onPauseInfoModeChange(key) })
                            }
                            SettingsSwitchRow("Show Starring Cast", "Display lead actors on pause", pauseShowCast, onPauseShowCastChange)
                        }
                    }
                    1 -> {
                        SettingsCard("Aspect Ratio & Crop") {
                            ChipSelectorRow(listOf("original" to "Original", "fill" to "Fill", "16:9" to "16:9", "4:3" to "4:3", "stretch" to "Stretch"), null) { onSetAspect(it) }
                            Text("Crop Black Bars", color = Color.White.copy(alpha = 0.7f), fontSize = 11.5.sp)
                            ChipSelectorRow(listOf("off" to "Off", "auto" to "Auto", "1.85" to "1.85:1", "2.00" to "2.00:1", "2.35" to "2.35:1", "2.39" to "2.39:1"), null) { onSetCrop(it) }
                        }
                        SettingsCard("Picture Quality & GPU") {
                            ChipSelectorRow(listOf("spline36" to "Sharp (Best)", "lanczos" to "Sharp", "bicubic" to "Smooth", "bilinear" to "Fast"), sharpness) {
                                sharpness = it; onSetMpvProp("scale", it)
                            }
                            Text("Hardware Decoding ($hwdecCurrent)", color = Color.White.copy(alpha = 0.7f), fontSize = 11.5.sp)
                            ChipSelectorRow(listOf("auto-safe" to "Auto", "vaapi-copy" to "VA-API Copy", "nvdec-copy" to "NVDEC Copy", "no" to "Software"), hwdecCurrent, onSetHwdec)
                            SettingsSwitchRow("Smooth Video (60fps)", "Display-resample interpolation", isInterpolationEnabled, onToggleInterpolation)
                            SettingsSwitchRow("Show Stats Overlay", "Shift+I telemetry HUD", showStats, onToggleStats)
                        }
                        SettingsCard("HDR & Gradient Smoothing") {
                            ChipSelectorRow(listOf("auto" to "Auto", "spline" to "Balanced", "bt.2446a" to "Standard", "mobius" to "Soft", "clip" to "Precise"), hdrTone) {
                                hdrTone = it; onSetMpvProp("tone-mapping", it)
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_HDR_TONE_MAPPING, it) }
                            }
                            SettingsSwitchRow("Auto Brightness (HDR Peak)", "Adjusts tone-mapping per scene", hdrPeak) {
                                hdrPeak = it; onSetMpvProp("hdr-compute-peak", if (it) "yes" else "no")
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_HDR_COMPUTE_PEAK, it) }
                            }
                            ChipSelectorRow(listOf("off" to "Deband Off", "light" to "Light", "medium" to "Medium", "strong" to "Strong"), deband) {
                                deband = it
                                onSetMpvProp("deband", if (it == "off") "no" else "yes")
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_DEBAND_QUALITY, it) }
                            }
                            ChipSelectorRow(listOf("fruit" to "Fruit Dither", "ordered" to "Ordered", "no" to "Dither Off"), dither) {
                                dither = it; onSetMpvProp("dither", it)
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_DITHERING, it) }
                            }
                        }
                    }
                    2 -> {
                        SettingsCard("Volume & Loudness") {
                            SettingsSwitchRow("Volume Leveling", "Boost whispers and compress peaks", audioNorm) {
                                audioNorm = it
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUDIO_NORMALIZATION, it); onAudioFiltersChanged() }
                            }
                            ChipSelectorRow(listOf("Low" to "Low", "Medium" to "Medium", "Aggressive" to "High"), audioNormStr) {
                                audioNormStr = it
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUDIO_NORM_STRENGTH, it); onAudioFiltersChanged() }
                            }
                            SettingsSwitchRow("Volume Overdrive", "Allow master boost up to 200%", volMax) {
                                volMax = it; scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUDIO_VOLUME_MAX, it) }
                            }
                        }
                        SettingsCard("Sound Profile") {
                            ChipSelectorRow(listOf("Flat" to "Flat", "Bass Boost" to "Bass", "Vocal Boost" to "Vocal", "Cinematic" to "Cinema"), eqPreset) {
                                eqPreset = it
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUDIO_EQ_PRESET, it); onAudioFiltersChanged() }
                            }
                            SettingsSwitchRow("Surround Sound Effect", "Virtual stereo widening", spatial) {
                                spatial = it
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUDIO_SPATIAL, it); onAudioFiltersChanged() }
                            }
                            SettingsSliderRow("Audio Sync", String.format(Locale.US, "%+.2fs", audioDelay), audioDelay, -1f..1f) {
                                audioDelay = it; onSetMpvProp("audio-delay", String.format(Locale.US, "%.3f", it))
                                scope.launch(Dispatchers.IO) { DesktopDataStore.setKey(PlayerConfig.PREF_AUDIO_DELAY, it) }
                            }
                        }
                    }
                    3 -> {
                        SettingsCard("Custom GLSL Shaders") {
                            TrackOptionRow("None (Default)", activeShader == "None", onClick = { onSetShader("None") })
                            shaders.forEach { s ->
                                TrackOptionRow(s, activeShader == s, onClick = { onSetShader(s) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun PauseInfoSettingsModal(
    hazeState: HazeState,
    pauseInfoMode: String,
    pauseShowCast: Boolean,
    onModeChange: (String) -> Unit,
    onShowCastChange: (Boolean) -> Unit,
    onClose: () -> Unit,
) {
    Box(
        modifier = Modifier
            .widthIn(min = 380.dp, max = 460.dp)
            .playerGlass(hazeState, RoundedCornerShape(18.dp), panel = true)
            .clickable(enabled = false) {}
            .padding(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ModalHeader("Pause Metadata Overlay", "Choose when title, synopsis, and cast appear on pause", onClose)
            PAUSE_INFO_MODES.forEach { (key, label) ->
                TrackOptionRow(label = label, selected = pauseInfoMode == key, onClick = { onModeChange(key) })
            }
            SettingsSwitchRow("Show Starring Cast", "Display lead actors alongside synopsis", pauseShowCast, onShowCastChange)
        }
    }
}

@Composable
internal fun SettingsTabRow(tabs: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color.White.copy(alpha = 0.05f))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEachIndexed { idx, label ->
            val active = idx == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.25f) else Color.Transparent)
                    .clickable { onSelect(idx) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(label, color = if (active) Color.White else Color.White.copy(alpha = 0.65f), fontSize = 12.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White.copy(alpha = 0.03f))
            .border(1.dp, ComposePlayerTokens.BorderSubtle, RoundedCornerShape(12.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title.uppercase(), color = Color.White.copy(alpha = 0.55f), fontSize = 10.5.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp)
        content()
    }
}

@Composable
private fun SettingsSwitchRow(label: String, sublabel: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
            if (!sublabel.isNullOrBlank()) {
                Text(sublabel, color = Color.White.copy(alpha = 0.52f), fontSize = 11.sp)
            }
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SettingsSliderRow(label: String, badge: String, value: Float, range: ClosedFloatingPointRange<Float>, onChange: (Float) -> Unit) {
    Column {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, color = Color.White, fontSize = 12.sp)
            Text(badge, color = Color.White.copy(alpha = 0.78f), fontSize = 11.sp, fontFamily = FontFamily.Monospace)
        }
        Slider(value = value.coerceIn(range.start, range.endInclusive), onValueChange = onChange, valueRange = range)
    }
}

@Composable
private fun ChipSelectorRow(items: List<Pair<String, String>>, activeKey: String?, onSelect: (String) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items.forEach { (key, label) ->
            PlayerGlassPill(label = label, shape = RoundedCornerShape(8.dp), active = activeKey == key, onClick = { onSelect(key) })
        }
    }
}

@Composable
private fun ColorDotRow(label: String, hexes: List<String>, activeHex: String, onSelect: (String) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Color.White, fontSize = 12.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            hexes.forEach { hex ->
                val active = activeHex.equals(hex, ignoreCase = true)
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(parseHexColor(hex, Color.White))
                        .border(if (active) 2.5.dp else 1.dp, if (active) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.25f), CircleShape)
                        .clickable { onSelect(hex) },
                )
            }
        }
    }
}

private fun parseHexColor(hex: String, fallback: Color): Color = runCatching {
    val clean = hex.removePrefix("#")
    when (clean.length) {
        6 -> Color(0xFF000000L or clean.toLong(16))
        8 -> Color(clean.toLong(16))
        else -> fallback
    }
}.getOrDefault(fallback)
