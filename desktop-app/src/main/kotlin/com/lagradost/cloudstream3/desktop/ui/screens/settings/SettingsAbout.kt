package com.lagradost.cloudstream3.desktop.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.lagradost.cloudstream3.desktop.AppConfig
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.cloudstream3.desktop.ui.components.BrandIcons
import com.lagradost.cloudstream3.desktop.ui.components.DISCORD_INVITE_URL
import com.lagradost.cloudstream3.desktop.ui.components.DesktopButton
import com.lagradost.cloudstream3.desktop.ui.components.DesktopOutlinedButton
import com.lagradost.cloudstream3.desktop.ui.components.LocalDesktopTheme
import com.lagradost.cloudstream3.desktop.ui.components.collectIsKeyboardFocusedAsState
import com.lagradost.cloudstream3.desktop.ui.components.copyDiagnosticLogsToClipboard
import com.lagradost.cloudstream3.desktop.ui.components.copyLastCrashReportToClipboard
import com.lagradost.cloudstream3.desktop.ui.components.desktopInteractiveFocus
import com.lagradost.cloudstream3.desktop.ui.components.openLogsFolder
import com.lagradost.cloudstream3.desktop.ui.theme.LocalDesktopButtonShapes
import com.lagradost.cloudstream3.desktop.utils.ExternalLinkHandler
import com.lagradost.cloudstream3.desktop.utils.appScope
import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI

private val DiscordBlurple = Color(0xFF5865F2)
private val WideGridBreakpoint = 720.dp

private enum class AttributionCategory(val title: String) {
    UPSTREAM("Upstream & Compatibility"),
    TOOLS("Playback, Runtimes & Libraries"),
    ASSETS("Shaders, Fonts & Artwork"),
}

private data class AttributionEntry(
    val name: String,
    val role: String,
    val license: String,
    val url: String? = null,
)

private data class LegalDocumentSection(
    val heading: String,
    val paragraphs: List<String>,
)

private val upstreamAttributions = listOf(
    AttributionEntry(
        name = "CloudStream-3",
        role = "Upstream Android project and core :library extension contracts (MainAPI, extractors, metaproviders).",
        license = "GPL-3.0",
        url = "https://github.com/recloudstream/cloudstream",
    ),
    AttributionEntry(
        name = "Mihon",
        role = "Source and network extension ABI compatibility layer (eu.kanade.tachiyomi.* in :mihon-runtime).",
        license = "MPL-2.0",
        url = "https://github.com/mihonapp/mihon",
    ),
    AttributionEntry(
        name = "Tachiyomi & TachiyomiSY",
        role = "DoH preset structure, disk path sanitization, and RxJava-to-coroutine compatibility helpers.",
        license = "Apache-2.0 / MPL-2.0",
        url = "https://github.com/tachiyomiorg/tachiyomi",
    ),
    AttributionEntry(
        name = "Suwayomi-Server & AndroidCompat",
        role = "Desktop android-jar stub target, AndroidCompat shims, and bytecode/HTTP compatibility helpers.",
        license = "Apache-2.0 / MPL-2.0",
        url = "https://github.com/Suwayomi/Suwayomi-Server",
    ),
    AttributionEntry(
        name = "Stremio Addon SDK",
        role = "Open HTTP/JSON manifest protocol specification implemented by the native Stremio addon client.",
        license = "MIT / Open Spec",
        url = "https://github.com/Stremio/stremio-addon-sdk",
    ),
    AttributionEntry(
        name = "Nuvio (NuvioMedia)",
        role = "UI/UX layout concepts and media browsing design inspiration.",
        license = "GPL-3.0",
        url = "https://github.com/NuvioMedia",
    ),
)

private val toolAttributions = listOf(
    AttributionEntry(
        name = "mpv & shinchiro/mpv-winbuild-cmake",
        role = "Native hardware-accelerated media playback engine (libmpv) embedded in the desktop window.",
        license = "GPLv2+ / GPLv3",
        url = "https://mpv.io/",
    ),
    AttributionEntry(
        name = "Microsoft Edge WebView2 SDK & ANTLR",
        role = "Native C++ transparent browser overlay bridge for the player UI (ANTLR runtime BSD-3-Clause).",
        license = "MS SDK / BSD-3",
        url = "https://developer.microsoft.com/en-us/microsoft-edge/webview2/",
    ),
    AttributionEntry(
        name = "Compose Multiplatform, Haze & Decompose",
        role = "Desktop UI framework (Skiko / Material3), real-time frosted blur effects, and navigation lifecycle.",
        license = "Apache-2.0",
        url = "https://www.jetbrains.com/lp/compose-multiplatform/",
    ),
    AttributionEntry(
        name = "Dex2jar, ObjectWeb ASM & apk-parser",
        role = "Dalvik-to-JVM bytecode translation, static ASM verification, and APK manifest inspection.",
        license = "Apache-2.0 / BSD-3",
        url = "https://github.com/ThexXTURBOXx/dex2jar",
    ),
    AttributionEntry(
        name = "Mozilla Rhino, GraalJS & Duktape API",
        role = "Embedded JavaScript evaluation runtimes and Square Duktape Java stub bridge for extensions.",
        license = "MPL-2.0 / UPL-1.0",
        url = "https://github.com/mozilla/rhino",
    ),
    AttributionEntry(
        name = "OkHttp, NiceHttp, Ktor & Coil 3",
        role = "HTTP/2 & DoH networking, local HTTP stream/subtitle proxy, and async image & SVG rendering.",
        license = "Apache-2.0 / MIT",
        url = "https://square.github.io/okhttp/",
    ),
    AttributionEntry(
        name = "SQLDelight, JNA, Conscrypt & Bouncy Castle",
        role = "Multi-profile SQLite persistence, native libmpv/Win32 bindings, and TLS/cryptographic providers.",
        license = "Apache-2.0 / MIT",
        url = "https://github.com/cashapp/sqldelight",
    ),
    AttributionEntry(
        name = "NewPipeExtractor, Jsoup & Ksoup",
        role = "Core media extractor utilities and HTML DOM parsing across :library and extension runtimes.",
        license = "GPL-3.0 / MIT",
        url = "https://github.com/TeamNewPipe/NewPipeExtractor",
    ),
    AttributionEntry(
        name = "yt-dlp & TorrServer",
        role = "Optional user-managed companion binaries for stream resolution and torrent playback.",
        license = "Unlicense / GPL-3.0",
        url = "https://github.com/yt-dlp/yt-dlp",
    ),
    AttributionEntry(
        name = "AOSP & AndroidX Compatibility Shims",
        role = "Adapted Android framework shims (Uri, MimeUtils, Base64, SupportSQLite, XML helpers).",
        license = "Apache-2.0",
    ),
)

private val assetAttributions = listOf(
    AttributionEntry(
        name = "Anime4K Shaders (bloc97, v4.0)",
        role = "Bundled real-time GLSL restoration and upscaling shaders in resources/shaders/.",
        license = "MIT",
        url = "https://github.com/bloc97/Anime4K",
    ),
    AttributionEntry(
        name = "Bundled UI Fonts",
        role = "DM Sans, Inter, Manrope, Nunito, Outfit, Plus Jakarta Sans, Poppins (SIL OFL 1.1) and Roboto (Apache-2.0).",
        license = "SIL OFL 1.1 / Apache-2.0",
    ),
    AttributionEntry(
        name = "Metadata Badge Artwork Pack",
        role = "Bundled metadata and rating badge icon themes (Copyright 2026 farizmohd70).",
        license = "MIT",
    ),
    AttributionEntry(
        name = "DiceBear Avatars & Public Metadata APIs",
        role = "Optional user-triggered integrations with TMDB, AniList, Kitsu, MAL, SIMKL, TVmaze, AniSkip, IntroDB, DiceBear, and FlagCDN.",
        license = "CC0 / CC BY 4.0",
        url = "https://www.dicebear.com/licenses/",
    ),
)

private val legalDocumentSections = listOf(
    LegalDocumentSection(
        heading = "1. Content-Neutral Media Shell & Runtime",
        paragraphs = listOf(
            "CloudStream Desktop is distributed strictly as an empty, media-neutral desktop application shell and local plugin runtime environment. The software contains no pre-bundled media sources, streaming links, or remote content feeds.",
            "The authors, maintainers, and contributors do not host, store, index, cache, scrape, or transmit any audio/video streams or copyrighted materials, nor do they operate any media hosting infrastructure or delivery networks.",
        ),
    ),
    LegalDocumentSection(
        heading = "2. Sole User Responsibility & Third-Party Extensions",
        paragraphs = listOf(
            "All extensions (.cs3 / .jar / .apk), addon manifests, and repository URLs are installed, configured, and executed solely at the initiative and discretion of the end user. The project maintainers claim no affiliation with, ownership of, or control over any third-party extensions, external repositories, addon servers, or remote web endpoints.",
            "End users are solely and independently responsible for ensuring that their use of this software and any third-party extensions or addons complies with all applicable local, national, and international laws, copyright rules, and terms of service.",
        ),
    ),
    LegalDocumentSection(
        heading = "3. Copyright Infringement & Intellectual Property Inquiries",
        paragraphs = listOf(
            "Because CloudStream Desktop neither hosts nor distributes media content or third-party extension packages, the project maintainers have no technical or legal ability to remove, modify, or restrict access to content hosted on external servers.",
            "Any copyright infringement claims, DMCA notices, or intellectual property inquiries must be directed to the respective third-party hosts, domain operators, addon hosts, or extension authors originating the material.",
        ),
    ),
    LegalDocumentSection(
        heading = "4. Third-Party Metadata & Tracker Integrations",
        paragraphs = listOf(
            "CloudStream Desktop includes optional metadata enrichment and watch-progress tracking clients (such as TMDB, AniList, MyAnimeList, and SIMKL) that only activate when configured with user-entered or build-configured credentials and user-initiated actions or opt-in sync settings. Runtime metadata and links supplied by user-installed extensions or addons remain controlled exclusively by those extensions.",
            "All external metadata, tracking, and OAuth/API interactions are governed independently by each service provider's terms of service, rate limits, and privacy policies.",
        ),
    ),
    LegalDocumentSection(
        heading = "5. Independence & No Upstream Affiliation",
        paragraphs = listOf(
            "This repository is an independent, unaffiliated desktop fork inspired by and implementing core interfaces from CloudStream-3 (android-reference/ tracking recloudstream/cloudstream). It is not maintained, endorsed, sponsored, or supported by the upstream CloudStream team.",
        ),
    ),
    LegalDocumentSection(
        heading = "6. Nominative Fair Use & Trademarks",
        paragraphs = listOf(
            "All product names, registered trademarks, service marks, logos, brand names, and rating symbols referenced in the application or documentation remain the property of their respective owners. Any reference to third-party marks or APIs is strictly nominative and descriptive, implying no endorsement, sponsorship, partnership, or commercial affiliation.",
        ),
    ),
    LegalDocumentSection(
        heading = "7. Disclaimer of Warranty & Limitation of Liability",
        paragraphs = listOf(
            "This software is provided under the GNU General Public License v3.0 \"AS IS\", without warranty of any kind, express or implied, including but not limited to implied warranties of merchantability, fitness for a particular purpose, or non-infringement.",
            "Under no circumstances shall the authors, maintainers, or contributors be liable for any direct, indirect, incidental, special, exemplary, or consequential damages, data loss, legal liability, or system instability arising from the installation, configuration, use, or misuse of this software.",
        ),
    ),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsAbout() {
    val scope = rememberCoroutineScope()
    var copiedDiagnostics by remember { mutableStateOf(false) }
    var copiedLegal by remember { mutableStateOf(false) }
    var copyingLogs by remember { mutableStateOf(false) }
    var openingFolder by remember { mutableStateOf(false) }
    var selectedAttributionCategory by remember { mutableStateOf(AttributionCategory.UPSTREAM) }

    LaunchedEffect(copiedDiagnostics) {
        if (copiedDiagnostics) {
            delay(2500L)
            copiedDiagnostics = false
        }
    }

    LaunchedEffect(copiedLegal) {
        if (copiedLegal) {
            delay(2500L)
            copiedLegal = false
        }
    }

    fun copyText(text: String, successMessage: String, failureMessage: String, onSuccess: () -> Unit) {
        scope.launch {
            val copied = withContext(Dispatchers.IO) {
                ExternalLinkHandler.copyToClipboard(text)
            }
            if (copied) {
                onSuccess()
                AppToastManager.showSuccess(successMessage)
            } else {
                AppToastManager.showError(failureMessage)
            }
        }
    }

    fun copyLogs(savedCrash: Boolean) {
        if (copyingLogs) return
        copyingLogs = true
        scope.launch {
            try {
                val copied = if (savedCrash) copyLastCrashReportToClipboard() else copyDiagnosticLogsToClipboard()
                if (copied) {
                    AppToastManager.showSuccess(
                        if (savedCrash) "Crash report copied to clipboard" else "Diagnostic logs copied to clipboard",
                    )
                } else {
                    AppToastManager.showError(
                        if (savedCrash) "Could not copy a saved crash report" else "Failed to copy diagnostic logs",
                    )
                }
            } finally {
                copyingLogs = false
            }
        }
    }

    val desktopRepoUrl = "https://github.com/${AppConfig.GITHUB_REPO}"
    val osDisplay = remember {
        val osName = System.getProperty("os.name", "Desktop")?.trim().orEmpty().ifBlank { "Desktop" }
        val osArch = System.getProperty("os.arch", "")?.trim().orEmpty()
        if (osArch.isNotBlank()) "$osName ($osArch)" else osName
    }
    val javaDisplay = remember { "Java ${System.getProperty("java.version", "JVM")}" }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        // 1. Hero Identity
        Column(modifier = Modifier.fillMaxWidth().highlightAndScrollIfRequested("About")) {
            AboutSectionHeader(title = "About CloudStream Desktop")
            AboutThemedSurface {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = Color(0xFF070B17),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
                        modifier = Modifier.size(68.dp),
                    ) {
                        Image(
                            painter = painterResource("app_icon.png"),
                            contentDescription = "CloudStream Desktop Logo",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "CloudStream Desktop",
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            val channel = remember { AppConfig.releaseChannel() }
                            AboutBadgePill(
                                text = "UNOFFICIAL DESKTOP CLIENT • ${channel.label}",
                                containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                                borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                            )
                        }

                        Text(
                            text = "Independent desktop client built with Compose Multiplatform, SQLDelight, libmpv, and WebView2, powered by the upstream CloudStream extension engine.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        val channel = remember { AppConfig.releaseChannel() }
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            AboutRuntimeChip(text = "v${AppConfig.APP_VERSION} (${channel.label})")
                            AboutRuntimeChip(text = javaDisplay)
                            AboutRuntimeChip(text = osDisplay)
                            AboutRuntimeChip(text = "GNU GPLv3")
                        }
                    }
                }
            }
        }

        // 2. Repositories: Clear separation between Unofficial Desktop Repo and Official Upstream
        Column(modifier = Modifier.fillMaxWidth()) {
            AboutSectionHeader(
                title = "Source Repositories & Upstream Core",
                subtitleHint = "Desktop UI & player issues belong on the Desktop repo — not upstream Android",
            )

            AboutResponsiveTwoColumn(
                spacing = 14.dp,
                first = { itemModifier ->
                    AboutRepositoryCard(
                        modifier = itemModifier,
                        title = "Desktop Source Code",
                        repoSlug = AppConfig.GITHUB_REPO,
                        ownershipBadge = "THIS APP • DESKTOP",
                        badgeContainerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.85f),
                        badgeContentColor = MaterialTheme.colorScheme.onErrorContainer,
                        badgeBorderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.35f),
                        description = "Unofficial desktop fork source code, alpha releases, native playback layer, and desktop-specific bug tracker.",
                        footerNote = "Report desktop bugs & view releases here",
                        ctaLabel = "Open Desktop GitHub",
                        ctaColor = MaterialTheme.colorScheme.primary,
                        cardBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                        onClick = { openUrl(desktopRepoUrl) },
                    )
                },
                second = { itemModifier ->
                    AboutRepositoryCard(
                        modifier = itemModifier,
                        title = "Upstream Android Project",
                        repoSlug = "recloudstream/cloudstream",
                        ownershipBadge = "OFFICIAL UPSTREAM",
                        badgeContainerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                        badgeContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        badgeBorderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f),
                        description = "Official Android project whose shared core contracts (:library) power extension compatibility. Not affiliated — do not open desktop issues upstream.",
                        footerNote = "Upstream Android app & core engine",
                        ctaLabel = "Open Upstream GitHub",
                        ctaColor = MaterialTheme.colorScheme.secondary,
                        cardBorderColor = null,
                        onClick = { openUrl("https://github.com/recloudstream/cloudstream") },
                    )
                },
            )

            Spacer(modifier = Modifier.height(10.dp))

            AboutExternalLinkStrip(
                icon = Icons.Outlined.Extension,
                title = "Wiki & Extension Docs",
                badgeText = "UPSTREAM DOCS",
                subtitle = "recloudstream.github.io/csdocs — Plugin authoring guides & extension API documentation",
                ctaText = "Open Docs",
                onClick = { openUrl("https://recloudstream.github.io/csdocs/") },
            )
        }

        // 3. Community Discord (Consolidated Single Entry)
        Column(modifier = Modifier.fillMaxWidth()) {
            AboutSectionHeader(title = "Community & Support")
            AboutThemedSurface(borderOverride = DiscordBlurple.copy(alpha = 0.42f)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = DiscordBlurple.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, DiscordBlurple.copy(alpha = 0.38f)),
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = BrandIcons.Discord,
                                contentDescription = "Discord",
                                tint = DiscordBlurple,
                                modifier = Modifier.size(26.dp),
                            )
                        }
                    }

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Desktop Community Discord",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            AboutBadgePill(
                                text = "SUPPORT & BUG REPORTS",
                                containerColor = DiscordBlurple.copy(alpha = 0.16f),
                                contentColor = MaterialTheme.colorScheme.onSurface,
                                borderColor = DiscordBlurple.copy(alpha = 0.4f),
                            )
                        }
                        Text(
                            text = "Single community hub for desktop troubleshooting, alpha build announcements, and reporting bugs with diagnostic logs below.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    DesktopButton(
                        onClick = { openUrl(DISCORD_INVITE_URL) },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = DiscordBlurple,
                            contentColor = Color.White,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = BrandIcons.Discord,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Join Discord", fontWeight = FontWeight.SemiBold)
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }

        // 4. Diagnostics & Logs (Dedicated Action Grid)
        Column(modifier = Modifier.fillMaxWidth()) {
            AboutSectionHeader(
                title = "Diagnostics & Logs",
                subtitleHint = "Include system summary and logs when reporting desktop bugs",
            )
            AboutThemedSurface {
                val diagnosticItems = listOf(
                    AboutDiagnosticSpec(
                        icon = if (copiedDiagnostics) Icons.Default.Check else Icons.Default.Info,
                        title = "Copy System Summary",
                        subtitle = "App version, OS architecture, JVM runtime & desktop repo",
                        trailingLabel = if (copiedDiagnostics) "Copied" else "Copy",
                        onClick = {
                            val summary = buildString {
                                appendLine("CloudStream Desktop Diagnostic Report")
                                appendLine("Version: ${AppConfig.APP_VERSION}")
                                appendLine("OS: ${System.getProperty("os.name")} (${System.getProperty("os.arch")})")
                                appendLine("Java Runtime: ${System.getProperty("java.version")} (${System.getProperty("java.vendor")})")
                                appendLine("Repository: $desktopRepoUrl")
                            }
                            copyText(
                                text = summary,
                                successMessage = "System summary copied to clipboard",
                                failureMessage = "Failed to copy system summary",
                            ) {
                                copiedDiagnostics = true
                            }
                        },
                    ),
                    AboutDiagnosticSpec(
                        icon = Icons.Default.Description,
                        title = "Copy Full Diagnostic Logs",
                        subtitle = "Recent application log buffer and engine traces",
                        trailingLabel = if (copyingLogs) "Working..." else "Copy",
                        onClick = { copyLogs(savedCrash = false) },
                    ),
                    AboutDiagnosticSpec(
                        icon = Icons.Default.BugReport,
                        title = "Copy Last Crash Report",
                        subtitle = "Redacted crash report and previous session logs",
                        trailingLabel = if (copyingLogs) "Working..." else "Copy",
                        onClick = { copyLogs(savedCrash = true) },
                    ),
                    AboutDiagnosticSpec(
                        icon = Icons.Default.FolderOpen,
                        title = "Open Logs Folder",
                        subtitle = "Open the directory containing app.log and crash reports",
                        trailingLabel = "Open",
                        onClick = {
                            if (openingFolder) return@AboutDiagnosticSpec
                            openingFolder = true
                            scope.launch {
                                try {
                                    val opened = withContext(Dispatchers.IO) { openLogsFolder() }
                                    if (opened) {
                                        AppToastManager.showInfo("Opened logs folder")
                                    } else {
                                        AppToastManager.showError("Failed to open logs folder")
                                    }
                                } finally {
                                    openingFolder = false
                                }
                            }
                        },
                    ),
                )

                Column(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                    AboutResponsivePairGrid(items = diagnosticItems, spacing = 10.dp) { item, mod ->
                        AboutDiagnosticTile(spec = item, modifier = mod)
                    }
                }
            }
        }

        // 5. Attributions & Tools Used
        Column(modifier = Modifier.fillMaxWidth()) {
            AboutSectionHeader(
                title = "Attributions & Tools Used",
                subtitleHint = "Open-source upstream layers, playback engines, shaders & bundled assets",
            )
            AboutThemedSurface {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val activeList = when (selectedAttributionCategory) {
                        AttributionCategory.UPSTREAM -> upstreamAttributions
                        AttributionCategory.TOOLS -> toolAttributions
                        AttributionCategory.ASSETS -> assetAttributions
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AttributionCategory.entries.forEach { category ->
                            val count = when (category) {
                                AttributionCategory.UPSTREAM -> upstreamAttributions.size
                                AttributionCategory.TOOLS -> toolAttributions.size
                                AttributionCategory.ASSETS -> assetAttributions.size
                            }
                            AboutCategoryTabChip(
                                label = "${category.title} ($count)",
                                selected = selectedAttributionCategory == category,
                                onClick = { selectedAttributionCategory = category },
                            )
                        }
                    }

                    AboutResponsivePairGrid(items = activeList, spacing = 10.dp) { entry, mod ->
                        AboutAttributionCard(
                            entry = entry,
                            modifier = mod,
                            onOpenUrl = { url -> openUrl(url) },
                        )
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "Complete component notices and derivative terms are maintained in repository docs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 12.dp),
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DesktopOutlinedButton(
                                onClick = { openUrl("$desktopRepoUrl/blob/main/ATTRIBUTIONS.md") },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("ATTRIBUTIONS.md", fontSize = 12.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                            }
                            DesktopOutlinedButton(
                                onClick = { openUrl("$desktopRepoUrl/blob/main/THIRD_PARTY_LICENSES.md") },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("THIRD_PARTY_LICENSES.md", fontSize = 12.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                            }
                        }
                    }
                }
            }
        }

        // 6. Document-Style Legal Notice & Disclaimer (mirrors LEGAL.md)
        Column(modifier = Modifier.fillMaxWidth()) {
            AboutSectionHeader(title = "Legal Notice & Disclaimer")
            AboutThemedSurface {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f).padding(end = 16.dp),
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                                modifier = Modifier.size(40.dp),
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Default.Gavel,
                                        contentDescription = "Legal Notice",
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }

                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        text = "Legal Notice & Disclaimer",
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    AboutRuntimeChip(text = "LEGAL.md")
                                    AboutRuntimeChip(text = "GNU GPL v3.0")
                                }
                                Text(
                                    text = "Terms, boundaries, and disclaimers governing CloudStream Desktop",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DesktopOutlinedButton(
                                onClick = { openUrl("$desktopRepoUrl/blob/main/LEGAL.md") },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Text("Open LEGAL.md", fontSize = 12.sp)
                                Spacer(modifier = Modifier.width(6.dp))
                                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                            }
                            DesktopOutlinedButton(
                                onClick = {
                                    val fullLegalDocument = buildString {
                                        appendLine("# Legal Notice & Disclaimer")
                                        appendLine()
                                        appendLine("This document sets out the legal terms, boundaries, and disclaimers governing CloudStream Desktop (${AppConfig.GITHUB_REPO}).")
                                        appendLine()
                                        legalDocumentSections.forEach { section ->
                                            appendLine("## ${section.heading}")
                                            section.paragraphs.forEach { para ->
                                                appendLine(para)
                                                appendLine()
                                            }
                                        }
                                    }.trimEnd()
                                    copyText(
                                        text = fullLegalDocument,
                                        successMessage = "Legal document copied to clipboard",
                                        failureMessage = "Failed to copy legal document",
                                    ) {
                                        copiedLegal = true
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            ) {
                                Icon(
                                    imageVector = if (copiedLegal) Icons.Default.Check else Icons.Default.ContentCopy,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (copiedLegal) "Copied" else "Copy Document", fontSize = 12.sp)
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                    Column(
                        modifier = Modifier.widthIn(max = 920.dp).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Accent-bordered document preamble matching LEGAL.md
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f))
                                .height(IntrinsicSize.Min),
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(3.dp)
                                    .fillMaxHeight()
                                    .background(MaterialTheme.colorScheme.primary),
                            )
                            Text(
                                text = "This document sets out the legal terms, boundaries, and disclaimers governing CloudStream Desktop (${AppConfig.GITHUB_REPO}).",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            )
                        }

                        legalDocumentSections.forEachIndexed { index, section ->
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    text = section.heading,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                section.paragraphs.forEach { paragraph ->
                                    Text(
                                        text = paragraph,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        lineHeight = 20.sp,
                                    )
                                }
                            }

                            if (index < legalDocumentSections.lastIndex) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class AboutDiagnosticSpec(
    val icon: ImageVector,
    val title: String,
    val subtitle: String,
    val trailingLabel: String,
    val onClick: () -> Unit,
)

@Composable
private fun AboutSectionHeader(
    title: String,
    subtitleHint: String? = null,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 4.dp, bottom = 10.dp)
            .highlightAndScrollIfRequested(title),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.SemiBold,
        )
        if (subtitleHint != null) {
            Text(
                text = subtitleHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun AboutThemedSurface(
    modifier: Modifier = Modifier,
    borderOverride: Color? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val theme = LocalDesktopTheme.current
    val isLightMode = theme.isLightMode
    val amoledMode = theme.isAmoled
    val containerColor = when {
        isLightMode -> theme.SurfaceCard
        amoledMode -> Color.Black
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = theme.cardOpacity)
    }
    val borderColor = borderOverride ?: when {
        isLightMode -> theme.Divider
        amoledMode -> Color.White.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = if (isLightMode) 1.dp else 0.dp,
        modifier = modifier.fillMaxWidth(),
        content = { Column(modifier = Modifier.fillMaxWidth(), content = content) },
    )
}

@Composable
private fun AboutBadgePill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    borderColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.45.sp,
            color = contentColor,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }
}

@Composable
private fun AboutRuntimeChip(
    text: String,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun AboutRepositoryCard(
    title: String,
    repoSlug: String,
    ownershipBadge: String,
    badgeContainerColor: Color,
    badgeContentColor: Color,
    badgeBorderColor: Color,
    description: String,
    footerNote: String,
    ctaLabel: String,
    ctaColor: Color,
    cardBorderColor: Color?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val cardShape = RoundedCornerShape(16.dp)

    val baseColor = when {
        theme.isLightMode -> theme.SurfaceCard
        theme.isAmoled -> Color.Black
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = theme.cardOpacity)
    }
    val containerColor = if (isHovered || isFocused) {
        if (theme.isAmoled) Color(0xFF0A0A0A) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = (theme.cardOpacity + 0.14f).coerceAtMost(1f))
    } else {
        baseColor
    }
    val borderColor = cardBorderColor ?: when {
        theme.isLightMode -> theme.Divider
        theme.isAmoled -> Color.White.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    }

    Surface(
        shape = cardShape,
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = if (theme.isLightMode) 1.dp else 0.dp,
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = cardShape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(18.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
                            modifier = Modifier.size(44.dp),
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = BrandIcons.GitHub,
                                    contentDescription = "GitHub",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = repoSlug,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    AboutBadgePill(
                        text = ownershipBadge,
                        containerColor = badgeContainerColor,
                        contentColor = badgeContentColor,
                        borderColor = badgeBorderColor,
                    )
                }

                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 19.sp,
                )
            }

            Column(modifier = Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = footerNote,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(end = 10.dp),
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Text(
                            text = ctaLabel,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = ctaColor,
                        )
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = null,
                            tint = ctaColor,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutExternalLinkStrip(
    icon: ImageVector,
    title: String,
    badgeText: String,
    subtitle: String,
    ctaText: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalDesktopTheme.current
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val stripShape = RoundedCornerShape(14.dp)

    val containerColor = when {
        isHovered || isFocused ->
            if (theme.isAmoled) Color(0xFF0A0A0A) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = (theme.cardOpacity + 0.12f).coerceAtMost(1f))
        theme.isLightMode -> theme.SurfaceCard
        theme.isAmoled -> Color.Black
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = theme.cardOpacity)
    }

    Surface(
        shape = stripShape,
        color = containerColor,
        border = BorderStroke(
            1.dp,
            if (theme.isAmoled) Color.White.copy(alpha = 0.12f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        ),
        modifier = modifier
            .fillMaxWidth()
            .clip(stripShape)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = stripShape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        AboutBadgePill(
                            text = badgeText,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.85f),
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            borderColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f),
                        )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = ctaText,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.secondary,
                )
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
    }
}

@Composable
private fun AboutDiagnosticTile(
    spec: AboutDiagnosticSpec,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val tileShape = RoundedCornerShape(12.dp)

    Surface(
        shape = tileShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isHovered || isFocused) 0.38f else 0.22f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isHovered || isFocused) 0.65f else 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(tileShape)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = tileShape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = spec.onClick),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.weight(1f).padding(end = 10.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(9.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                    modifier = Modifier.size(36.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = spec.icon,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = spec.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = spec.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Text(
                text = spec.trailingLabel,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

@Composable
private fun AboutCategoryTabChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val chipShape = LocalDesktopButtonShapes.current.compact

    Surface(
        shape = chipShape,
        color = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.25f),
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
        ),
        modifier = modifier
            .clip(chipShape)
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = chipShape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null, onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

@Composable
private fun AboutAttributionCard(
    entry: AttributionEntry,
    onOpenUrl: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cardShape = RoundedCornerShape(11.dp)
    val interactionSource = remember { MutableInteractionSource() }
    val isHovered by interactionSource.collectIsHoveredAsState()
    val isFocused by interactionSource.collectIsKeyboardFocusedAsState()
    val clickableModifier = if (entry.url != null) {
        Modifier
            .desktopInteractiveFocus(interactionSource = interactionSource, shape = cardShape)
            .hoverable(interactionSource)
            .clickable(interactionSource = interactionSource, indication = null) { onOpenUrl(entry.url) }
    } else {
        Modifier
    }

    Surface(
        shape = cardShape,
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isHovered || isFocused) 0.36f else 0.2f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (isHovered || isFocused) 0.6f else 0.35f)),
        modifier = modifier
            .fillMaxWidth()
            .clip(cardShape)
            .then(clickableModifier),
    ) {
        Row(
            modifier = Modifier.fillMaxSize().padding(13.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = entry.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (entry.url != null) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                            contentDescription = "Open ${entry.name}",
                            tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
                Text(
                    text = entry.role,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    lineHeight = 18.sp,
                )
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
            ) {
                Text(
                    text = entry.license,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                )
            }
        }
    }
}

@Composable
private fun AboutResponsiveTwoColumn(
    spacing: Dp,
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        if (maxWidth >= WideGridBreakpoint) {
            Row(
                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                first(Modifier.weight(1f).fillMaxHeight())
                second(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                first(Modifier.fillMaxWidth())
                second(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun <T> AboutResponsivePairGrid(
    items: List<T>,
    spacing: Dp,
    modifier: Modifier = Modifier,
    itemContent: @Composable (T, Modifier) -> Unit,
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        if (maxWidth >= WideGridBreakpoint) {
            Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                items.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        itemContent(pair[0], Modifier.weight(1f).fillMaxHeight())
                        if (pair.size > 1) {
                            itemContent(pair[1], Modifier.weight(1f).fillMaxHeight())
                        } else {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(spacing)) {
                items.forEach { item ->
                    itemContent(item, Modifier.fillMaxWidth())
                }
            }
        }
    }
}

private fun openUrl(url: String) {
    appScope.launch(Dispatchers.IO) {
        try {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            } else {
                AppToastManager.showError("Desktop browser action is unavailable on this platform")
            }
        } catch (e: Exception) {
            AppLogger.e("Error opening link $url", e)
            AppToastManager.showError("Failed to open link")
        }
    }
}

@Composable
fun SettingsAboutScreen() {
    SettingsScrollablePage {
        SettingsAbout()
    }
}
