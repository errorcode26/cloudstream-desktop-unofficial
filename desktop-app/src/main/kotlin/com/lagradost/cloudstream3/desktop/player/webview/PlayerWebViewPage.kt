package com.lagradost.cloudstream3.desktop.player.webview

import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import com.lagradost.cloudstream3.desktop.player.PlayerConfig
import com.lagradost.cloudstream3.desktop.player.ProbingArtwork
import com.lagradost.cloudstream3.desktop.ui.badges.BadgeManager
import com.lagradost.cloudstream3.desktop.ui.components.PlayerShortcutCatalog
import com.lagradost.cloudstream3.desktop.ui.theme.AppearanceConfig
import com.lagradost.cloudstream3.desktop.ui.theme.CustomFontManager
import com.lagradost.common.storage.DesktopDataStore
import java.io.File

internal object PlayerWebViewPage {
    private val mapper = jacksonObjectMapper()

    fun prepare(
        artwork: ProbingArtwork,
        subtitle: String,
        accentColor: String,
        accentRgb: String,
    ): File {
        val html = loadResource("player.html")
        val css = loadResource("player.css")
        val js = loadResource("player.js")
        val fonts = CustomFontManager.getDynamicFontFaceCss()
        val bootstrapScript = "window.__BADGES_BASE_URL__ = ${scriptJson(BadgeManager.getBadgesBaseUri())};\n" +
            "window.initialProbingArtwork = ${scriptJson(artwork)};\n"

        val safeAccent = sanitizeCssToken(accentColor, "#3B82F6")
        val safeAccentRgb = accentRgb.filter { it.isDigit() || it == ',' || it == ' ' }.ifBlank { "59, 130, 246" }
        val safeTheme = sanitizeCssToken(
            DesktopDataStore.getKey<String>(PlayerConfig.PREF_PLAYER_UI_THEME) ?: "modern_default",
            "modern_default",
        )
        val content = html
            .replace("/* CSS_INJECT */", if (fonts.isEmpty()) css else "$fonts\n$css")
            .replace("{{ACCENT_COLOR}}", escapeHtml(safeAccent))
            .replace("{{ACCENT_COLOR_RGB}}", escapeHtml(safeAccentRgb))
            .replace("{{INITIAL_TITLE}}", escapeHtml(artwork.title))
            .replace("{{INITIAL_LOGO_CLASS}}", if (artwork.logoCandidates.isEmpty()) "" else "logo-pending")
            .replace("{{INITIAL_SUBTITLE}}", escapeHtml(subtitle))
            .replace("{{INITIAL_SUBTITLE_STYLE}}", displayStyle(subtitle.isNotEmpty()))
            .replace("{{INITIAL_PLAYER_THEME}}", escapeHtml(safeTheme))
            .replace("{{INITIAL_BUTTON_SHAPE}}", escapeHtml(AppearanceConfig.buttonShapeStyle.value.name.lowercase()))
            .replace("{{INITIAL_ANTI_SPOILER}}", AppearanceConfig.antiSpoilerEnabled.value.toString())
            .replace("<!-- SHORTCUTS_INJECT -->", renderShortcutsHtml())
            .replace("/* JS_INJECT */", bootstrapScript + js)

        val userKey = System.getProperty("user.name")?.filter { it.isLetterOrDigit() || it == '_' || it == '-' }?.ifBlank { "default" } ?: "default"
        val directory = File(System.getProperty("java.io.tmpdir"), "CloudStreamWebView2-$userKey")
        directory.mkdirs()
        // Sweep orphaned temp pages older than 24h from prior crashes.
        runCatching {
            val cutoff = System.currentTimeMillis() - 86_400_000L
            directory.listFiles { f -> f.isFile && f.name.startsWith("cloudstream_controls_") && f.name.endsWith(".html") && f.lastModified() < cutoff }
                ?.forEach { it.delete() }
        }
        val page = File.createTempFile("cloudstream_controls_", ".html", directory)
        page.deleteOnExit()
        try {
            page.writeText(content, Charsets.UTF_8)
            return page
        } catch (e: Exception) {
            page.delete()
            throw e
        }
    }

    internal fun renderShortcutsHtml(): String = buildString {
        PlayerShortcutCatalog.sections.forEach { section ->
            append("<div class=\"shortcut-group\"><div class=\"shortcut-group-title\">")
            append(escapeHtml(section.title))
            append("</div>")
            section.shortcuts.forEach { shortcut ->
                append("<div class=\"shortcut-row\"><span>")
                append(escapeHtml(shortcut.description))
                append("</span><span class=\"shortcut-keys\">")
                shortcut.keys.forEach { key ->
                    append("<kbd class=\"kbd\">")
                    append(escapeHtml(key))
                    append("</kbd>")
                }
                append("</span></div>")
            }
            append("</div>")
        }
    }

    private fun loadResource(name: String): String = NativePlayerBridge.loadPlayerUiResource("/player-ui/$name")
        .also { check(it.isNotBlank()) { "Missing player UI resource $name" } }

    private fun sanitizeCssToken(value: String, fallback: String): String =
        value.trim().takeIf { it.isNotEmpty() && CSS_TOKEN_REGEX.matches(it) } ?: fallback

    private val CSS_TOKEN_REGEX = Regex("^[#a-zA-Z0-9_.,() %+-]{1,64}$")

    private fun escapeHtml(value: String): String = value.replace("&", "&amp;").replace("\"", "&quot;")
        .replace("<", "&lt;").replace(">", "&gt;")

    private fun scriptJson(value: Any?): String = mapper.writeValueAsString(value).replace("<", "\\u003c")

    private fun displayStyle(visible: Boolean): String = if (visible) "display: block;" else "display: none;"
}
