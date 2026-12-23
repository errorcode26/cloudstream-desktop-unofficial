package com.lagradost.cloudstream3.desktop.player

import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

/**
 * Validates the player-ui web resources (HTML, CSS, JavaScript) at build time.
 * Prevents syntax regressions, unmatched brackets, or missing IPC exports from breaking the runtime WebView2 player.
 */
class PlayerUiValidationTest {

    private fun loadResource(relativePath: String): String {
        // Try file system first (running from project root or module dir)
        val candidates = listOf(
            File("desktop-app/src/main/resources/player-ui/$relativePath"),
            File("src/main/resources/player-ui/$relativePath"),
            File("../desktop-app/src/main/resources/player-ui/$relativePath"),
        )
        for (f in candidates) {
            if (f.exists() && f.isFile) {
                return f.readText(Charsets.UTF_8)
            }
        }
        // Fallback to classpath
        val stream = javaClass.getResourceAsStream("/player-ui/$relativePath")
        assertNotNull(stream, "Resource /player-ui/$relativePath not found on filesystem or classpath")
        return stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
    }

    @Test
    fun testPlayerHtmlIntegrity() {
        val html = loadResource("player.html")
        assertTrue(html.isNotBlank(), "player.html must not be empty")

        // Mandatory placeholders for runtime injection
        assertTrue(html.contains("/* CSS_INJECT */"), "player.html must contain /* CSS_INJECT */ placeholder")
        assertTrue(html.contains("/* JS_INJECT */"), "player.html must contain /* JS_INJECT */ placeholder")

        // Error telemetry trap in <head>
        assertTrue(html.contains("window.addEventListener('error'"), "player.html must include <head> error telemetry trap")
        assertTrue(html.contains("client_error"), "player.html error trap must post client_error to WebView2 host")

        // Mandatory DOM anchors
        assertTrue(html.contains("id=\"linkProbingOverlay\""), "player.html must declare #linkProbingOverlay")
        assertTrue(html.contains("id=\"probingTopBackBtn\""), "player.html must declare #probingTopBackBtn")
        kotlin.test.assertFalse(
            html.contains("id=\"probingCloseBtn\""),
            "player.html must not keep removed #probingCloseBtn cancel button",
        )
        assertTrue(html.contains("id=\"linkProbingContent\""), "player.html must declare #linkProbingContent")
        assertTrue(html.contains("id=\"linkProbingList\""), "player.html must declare #linkProbingList")
        assertTrue(html.contains("id=\"nextEpPreviewPlaceholder\""), "player.html must declare #nextEpPreviewPlaceholder")
        assertTrue(html.contains("id=\"videoEndedThumbPlaceholder\""), "player.html must declare #videoEndedThumbPlaceholder")
        kotlin.test.assertFalse(
            html.contains("id=\"nextEpPreviewThumb\" class=\"next-ep-preview-thumb\" src=\"\""),
            "nextEpPreviewThumb must not ship with empty src=\"\" causing broken image icons",
        )
        kotlin.test.assertFalse(
            html.contains("id=\"videoEndedThumb\" class=\"video-ended-thumb\" src=\"\""),
            "videoEndedThumb must not ship with empty src=\"\" causing broken image icons",
        )
    }

    @Test
    fun testNativeShortcutCatalogIsRenderedFromSharedSettings() {
        val catalog = com.lagradost.cloudstream3.desktop.player.webview.PlayerWebViewPage.renderShortcutsHtml()
        assertTrue(loadResource("player.html").contains("<!-- SHORTCUTS_INJECT -->"))
        assertTrue(catalog.contains("Playback &amp; Speed"))
        assertTrue(catalog.contains("F1"))
        assertTrue(catalog.contains("Show keyboard shortcuts"))
        assertTrue(catalog.contains("Seek backward (default 10 seconds)"))
    }

    @Test
    fun testPlayerCssIntegrity() {
        val css = loadResource("player.css")
        assertTrue(css.isNotBlank(), "player.css must not be empty")
        assertTrue(css.contains("#linkProbingOverlay"), "player.css must style #linkProbingOverlay")
        assertTrue(!css.contains("text-shadow"), "player.css must not contain any text-shadow declarations")

        fun ruleBlock(selectorPrefix: String): String {
            val match = Regex("""(?m)^[ \t]*${Regex.escape(selectorPrefix)}""").find(css)
            assertNotNull(match, "player.css missing selector block: $selectorPrefix")
            val braceOpen = css.indexOf('{', match.range.first)
            val braceClose = css.indexOf('}', braceOpen + 1)
            assertTrue(braceOpen >= 0 && braceClose > braceOpen, "Unclosed rule block for $selectorPrefix")
            return css.substring(braceOpen + 1, braceClose)
        }

        val subtitleBlock = ruleBlock("#linkProbingSubtitle {")
        assertTrue(subtitleBlock.contains("text-wrap: balance;"), "#linkProbingSubtitle must balance wrapped titles")
        assertTrue(!subtitleBlock.contains("backdrop-filter"), "#linkProbingSubtitle must not use backdrop-filter")
        assertTrue(!subtitleBlock.contains("box-shadow"), "#linkProbingSubtitle must not use box-shadow")
        assertTrue(css.contains("#linkProbingSubtitle .probing-ep-code"), "player.css must style .probing-ep-code prefix")

        val probingTopBackBtn = ruleBlock(".probing-top-back-btn {")
        assertTrue(probingTopBackBtn.contains("position: absolute;"), ".probing-top-back-btn must anchor in the overlay corner")
        assertTrue(probingTopBackBtn.contains("left: var(--hud-edge-x);"), ".probing-top-back-btn must align with HUD left edge")

        val bakedBackdropRule = ruleBlock("#linkProbingBackdrop.is-baked,")
        assertTrue(bakedBackdropRule.contains("filter: none;"), "#linkProbingBackdrop.is-baked must skip duplicate CSS blur")
        assertTrue(bakedBackdropRule.contains("transform: none;"), "#linkProbingBackdrop.is-baked must skip duplicate CSS scale")
        val bakedGradientRule = ruleBlock("#linkProbingOverlay.has-baked-backdrop #linkProbingGradient {")
        assertTrue(bakedGradientRule.contains("opacity: 0;"), "#linkProbingOverlay.has-baked-backdrop must suppress duplicate CSS gradient")

        val probingActions = ruleBlock(".link-probing-actions {")
        assertTrue(probingActions.contains("display: inline-flex;"), ".link-probing-actions must center remaining action pill cleanly")
        assertTrue(probingActions.contains("justify-content: center;"), ".link-probing-actions must center its single action button")

        val probingBtnBase = ruleBlock(".probing-btn,")
        assertTrue(
            probingBtnBase.contains("min(var(--cs-btn-radius-medium, 10px), 10px)"),
            "Probing buttons must use compact 10px-capped radius",
        )
        assertTrue(probingBtnBase.contains("height: 36px;"), "Probing buttons must enforce uniform 36px height")
        assertTrue(probingBtnBase.contains("padding: 0 16px;"), "Probing buttons must share horizontal padding")

        val probingClose = ruleBlock(".probing-btn.close,")
        assertTrue(!probingClose.contains("padding:"), ".probing-btn.close must not override probing button padding")
        listOf(
            ".probing-btn.play,",
            ".probing-btn.close,",
            ".ctrl-capsule-btn {",
            ".episodes-center-btn {",
            ".back-btn svg {",
            ".icon-btn svg {",
            ".pip-icon-btn svg {",
            ".pip-ctrl-btn svg {",
            ".audio-tab-btn.active {",
            ".audio-play-pause-btn {",
            ".skip-pill-btn {",
            """body[data-player-theme="horizon_cinema"] #playPauseBtn svg {""",
            """body[data-player-theme="horizon_cinema"] #skipForwardBtn svg {""",
        ).forEach { selector ->
            val block = ruleBlock(selector)
            assertTrue(!block.contains("backdrop-filter"), "$selector must not use backdrop-filter")
            assertTrue(!block.contains("drop-shadow"), "$selector must not use drop-shadow")
            val nonNoneShadow = Regex("""box-shadow\s*:(?!\s*none\b)""").containsMatchIn(block)
            assertTrue(!nonNoneShadow, "$selector must not declare a non-none box-shadow")
        }
    }

    @Test
    fun testPlayerJsExportsAndContracts() {
        val js = loadResource("player.js")
        val html = loadResource("player.html")
        assertTrue(js.isNotBlank(), "player.js must not be empty")

        // Critical global exports used by Kotlin and C++
        assertTrue(js.contains("window.playerUpdate"), "player.js must export window.playerUpdate")
        assertTrue(js.contains("window.__cs3MouseSideSeek"), "player.js must export window.__cs3MouseSideSeek")
        assertTrue(js.contains("window.__syncCursorState"), "player.js must export window.__syncCursorState")
        assertTrue(js.contains("'cursor_state'"), "player.js must post cursor_state updates to native Linux bridge")

        // Critical message types handled by player.js
        assertTrue(js.contains("'playback_ready'"), "player.js must accept playback readiness")
        assertTrue(js.contains("send('presentation_ready')"), "player.js must acknowledge presentation readiness")
        assertTrue(js.contains("'metadata_update'"), "player.js must handle 'metadata_update' message type")
        assertTrue(js.contains("'state_update'"), "player.js must handle 'state_update' message type")

        // Graphic badge rendering, fallback, pause brand ratings & hold-speed regressions
        assertTrue(js.contains("window.__handleBadgeImgError"), "player.js must export __handleBadgeImgError")
        assertTrue(js.contains("window.renderTechTagsHtml"), "player.js must export renderTechTagsHtml")
        assertTrue(html.contains("id=\"pauseInfoBrandRatings\""), "player.html must declare #pauseInfoBrandRatings")
        assertTrue(html.contains("id=\"chaptersBtn\""), "player.html must declare #chaptersBtn")
        assertTrue(html.contains("id=\"subsBackBtn\""), "player.html must declare #subsBackBtn")
        assertTrue(html.contains("id=\"settingsBackBtn\""), "player.html must declare #settingsBackBtn")
        kotlin.test.assertFalse(
            js.contains("holdSpeedMapping[parseInt("),
            "player.js must not index holdSpeedMapping with slider float value",
        )
        val css = loadResource("player.css")
        assertTrue(
            !css.contains("body.keyboard-seeking .seek-tooltip {\n            opacity: 1") &&
                !css.contains("body.keyboard-seeking .seek-tooltip {\r\n            opacity: 1"),
            "player.css must not force .seek-tooltip visible alongside #seekingTimeBadge during keyboard seek",
        )
        assertTrue(
            html.contains("probing-wave-layer-a") &&
                html.contains("probing-wave-layer-b") &&
                html.contains("probing-wave-fill-inner"),
            "player.html must isolate silk wave SVGs into composited layer wrappers",
        )
        assertTrue(
            css.contains("contain: strict;") &&
                !css.contains(".is-discovering .probing-silk-") &&
                !css.contains(".is-buffering .probing-silk-"),
            "player.css must keep silk wave durations constant across probing phases to avoid phase jumps",
        )
        assertTrue(
            css.contains("body.keyboard-seeking.hidden-controls #bottomBar") &&
                css.contains(".next-ep-thumb-placeholder"),
            "player.css must elevate the hidden-controls keyboard-seek bar and style episode thumb placeholders",
        )
        assertTrue(
            js.contains("function applyEpisodeThumbWithFallback("),
            "player.js must centralize episode thumbnail error fallback handling",
        )
        assertTrue(
            js.contains("function syncProbingEpisodeSubtitle("),
            "player.js must centralize probing episode subtitle formatting",
        )
    }

    @Test
    fun testPlayerJsBracketAndScopeBalancing() {
        val js = loadResource("player.js")
        val errors = validateJavaScriptBrackets(js, "player.js")
        assertTrue(errors.isEmpty(), "player.js bracket balance errors:\n" + errors.joinToString("\n"))
    }

    private fun checkNodeAvailableOrFail(): Boolean {
        val nodeAvailable = runCatching {
            val process = ProcessBuilder("node", "-v").start()
            process.waitFor() == 0
        }.getOrDefault(false)
        val requireNode = System.getenv("CI")?.equals("true", ignoreCase = true) == true ||
            System.getProperty("cloudstream.requireNode")?.equals("true", ignoreCase = true) == true
        if (!nodeAvailable) {
            if (requireNode) {
                fail("Node.js must be installed and available on PATH when CI=true or -Dcloudstream.requireNode=true")
            }
            Assumptions.assumeTrue(false, "Node.js not installed locally; pass -Dcloudstream.requireNode=true to require")
        }
        return true
    }

    @Test
    fun testPlayerJsNodeSyntaxCheckIfAvailable() {
        checkNodeAvailableOrFail()
        val candidateFiles = listOf(
            File("desktop-app/src/main/resources/player-ui/player.js"),
            File("src/main/resources/player-ui/player.js"),
            File("../desktop-app/src/main/resources/player-ui/player.js"),
        )
        val file = candidateFiles.firstOrNull { it.exists() }
        assertNotNull(file, "player.js not found for node check")
        val pb = ProcessBuilder("node", "--check", file.absolutePath)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().readText()
        val exitCode = proc.waitFor()
        kotlin.test.assertEquals(0, exitCode, "node --check player.js failed:\n$output")
    }

    @Test
    fun testPlayerJsRuntimeV8ExecutionIfAvailable() {
        checkNodeAvailableOrFail()
        val candidateFiles = listOf(
            File("desktop-app/src/test/resources/player-test/run_player_dom_test.js"),
            File("src/test/resources/player-test/run_player_dom_test.js"),
            File("../desktop-app/src/test/resources/player-test/run_player_dom_test.js"),
        )
        val scriptFile = candidateFiles.firstOrNull { it.exists() }
        assertNotNull(scriptFile, "run_player_dom_test.js runner script not found")
        val pb = ProcessBuilder("node", scriptFile.absolutePath)
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().readText()
        val exitCode = proc.waitFor()
        kotlin.test.assertEquals(0, exitCode, "player.js V8 execution test failed:\n$output")
    }

    private data class Bracket(val char: Char, val line: Int, val col: Int)

    private fun validateJavaScriptBrackets(source: String, filename: String): List<String> {
        val errors = mutableListOf<String>()
        val stack = ArrayDeque<Bracket>()

        var line = 1
        var col = 0
        var i = 0
        val len = source.length

        var prevNonWs = ';'
        var prevWord = ""
        var curWord = StringBuilder()

        val regexPreceders = setOf('(', '[', '{', ',', ';', ':', '?', '!', '=', '&', '|', '^', '~', '+', '-', '*', '%', '<', '>')
        val regexKeywords = setOf("return", "typeof", "instanceof", "case", "throw", "void", "delete", "do", "else", "in", "of")

        while (i < len) {
            val c = source[i]
            if (c == '\n') {
                if (curWord.isNotEmpty()) {
                    prevWord = curWord.toString()
                    curWord.clear()
                }
                line++
                col = 0
                i++
                continue
            }
            col++

            // If we are currently inside a template literal string (backtick mode)
            if (stack.lastOrNull()?.char == '`') {
                if (c == '\\') {
                    i += 2
                    col++
                    continue
                }
                if (c == '`') {
                    // Template literal closed
                    stack.removeLast()
                    prevNonWs = '`'
                    prevWord = ""
                    i++
                    continue
                }
                if (c == '$' && i + 1 < len && source[i + 1] == '{') {
                    // Start of interpolation expression inside template literal
                    val interpLine = line
                    val interpCol = col
                    i += 2
                    col++
                    stack.addLast(Bracket('$', interpLine, interpCol))
                    prevNonWs = '{'
                    prevWord = ""
                    continue
                }
                // Any other character inside template literal is literal text
                i++
                continue
            }

            // Normal JavaScript code mode:

            // Handle comments and regex literals starting with '/'
            if (c == '/') {
                if (i + 1 < len && source[i + 1] == '/') {
                    // Line comment
                    i += 2
                    while (i < len && source[i] != '\n') {
                        i++
                    }
                    continue
                }
                if (i + 1 < len && source[i + 1] == '*') {
                    // Block comment
                    i += 2
                    while (i + 1 < len && !(source[i] == '*' && source[i + 1] == '/')) {
                        if (source[i] == '\n') {
                            line++
                            col = 0
                        } else {
                            col++
                        }
                        i++
                    }
                    i += 2
                    col += 2
                    continue
                }

                // Check if this '/' is a regular expression literal
                val isRegex = prevNonWs in regexPreceders || prevWord in regexKeywords
                if (isRegex) {
                    i++ // consume opening '/'
                    col++
                    var inCharClass = false
                    while (i < len) {
                        val rc = source[i]
                        if (rc == '\\') {
                            i += 2
                            col += 2
                            continue
                        }
                        if (rc == '[') {
                            inCharClass = true
                        } else if (rc == ']') {
                            inCharClass = false
                        } else if (rc == '/' && !inCharClass) {
                            i++ // consume closing '/'
                            col++
                            // consume regex flags (g, i, m, s, u, y)
                            while (i < len && source[i].isLetter()) {
                                i++
                                col++
                            }
                            break
                        }
                        if (rc == '\n') {
                            line++
                            col = 0
                            i++
                            break
                        }
                        i++
                        col++
                    }
                    prevNonWs = '/'
                    prevWord = ""
                    continue
                }
            }

            // Skip string literals: single or double quote
            if (c == '\'' || c == '"') {
                val quote = c
                i++
                while (i < len) {
                    val sc = source[i]
                    if (sc == '\\') {
                        i += 2
                        col += 2
                        continue
                    }
                    if (sc == quote) {
                        i++
                        col++
                        break
                    }
                    if (sc == '\n') {
                        line++
                        col = 0
                    } else {
                        col++
                    }
                    i++
                }
                prevNonWs = quote
                prevWord = ""
                continue
            }

            // Start of template literal
            if (c == '`') {
                stack.addLast(Bracket('`', line, col))
                prevNonWs = '`'
                prevWord = ""
                i++
                continue
            }

            // Word token tracking for keyword detection
            if (c.isLetterOrDigit() || c == '_' || c == '$') {
                curWord.append(c)
                prevNonWs = c
            } else {
                if (curWord.isNotEmpty()) {
                    prevWord = curWord.toString()
                    curWord.clear()
                }
                if (!c.isWhitespace()) {
                    prevNonWs = c
                }
            }

            // Bracket matching
            when (c) {
                '{', '(', '[' -> {
                    stack.addLast(Bracket(c, line, col))
                }
                '}' -> {
                    if (stack.isEmpty()) {
                        errors.add("$filename:$line:$col - Unexpected closing brace '}' with no matching opening brace")
                    } else {
                        val top = stack.removeLast()
                        // If top was '$', it matches this '}', returning us to template literal mode
                        if (top.char != '{' && top.char != '$') {
                            errors.add("$filename:$line:$col - Mismatched '}' for opening '${top.char}' at line ${top.line}:${top.col}")
                        }
                    }
                }
                ')' -> {
                    if (stack.isEmpty()) {
                        errors.add("$filename:$line:$col - Unexpected closing parenthesis ')' with no matching opening parenthesis")
                    } else {
                        val top = stack.removeLast()
                        if (top.char != '(') {
                            errors.add("$filename:$line:$col - Mismatched ')' for opening '${top.char}' at line ${top.line}:${top.col}")
                        }
                    }
                }
                ']' -> {
                    if (stack.isEmpty()) {
                        errors.add("$filename:$line:$col - Unexpected closing bracket ']' with no matching opening bracket")
                    } else {
                        val top = stack.removeLast()
                        if (top.char != '[') {
                            errors.add("$filename:$line:$col - Mismatched ']' for opening '${top.char}' at line ${top.line}:${top.col}")
                        }
                    }
                }
            }
            i++
        }

        while (stack.isNotEmpty()) {
            val unclosed = stack.removeLast()
            errors.add("$filename:${unclosed.line}:${unclosed.col} - Unclosed bracket '${unclosed.char}'")
        }

        return errors
    }
}
