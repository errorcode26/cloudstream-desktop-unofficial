package com.lagradost.cloudstream3.desktop.ui

import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Enforces UI layout & pill architecture invariants across all Compose files under desktop-app.
 * Prevents reintroducing unguarded wrapping pills, raw AlertDialogs, raw VerticalScrollbars,
 * or variable-height / squeezed extension cards.
 */
class ComposeUiLayoutInvariantAuditTest {

    private fun resolveUiRoot(): File {
        val candidates = listOf(
            File("src/main/kotlin/com/lagradost/cloudstream3/desktop/ui"),
            File("desktop-app/src/main/kotlin/com/lagradost/cloudstream3/desktop/ui"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: error("Could not locate desktop-app UI source directory from ${File(".").absolutePath}")
    }

    private fun stripCommentsPreservingLines(source: String): String {
        val out = StringBuilder(source.length)
        var i = 0
        var inString = false
        var inTripleQuote = false
        var inChar = false
        var inBlockComment = false
        var inLineComment = false

        while (i < source.length) {
            val c = source[i]
            val next = if (i + 1 < source.length) source[i + 1] else '\u0000'

            when {
                inBlockComment -> {
                    if (c == '*' && next == '/') {
                        inBlockComment = false
                        out.append("  ")
                        i += 2
                    } else {
                        out.append(if (c == '\n') '\n' else ' ')
                        i++
                    }
                }
                inLineComment -> {
                    if (c == '\n') {
                        inLineComment = false
                        out.append('\n')
                    } else {
                        out.append(' ')
                    }
                    i++
                }
                inTripleQuote -> {
                    out.append(c)
                    if (c == '"' && next == '"' && i + 2 < source.length && source[i + 2] == '"') {
                        out.append("\"\"")
                        inTripleQuote = false
                        i += 3
                    } else {
                        i++
                    }
                }
                inString -> {
                    out.append(c)
                    if (c == '\\' && i + 1 < source.length) {
                        out.append(next)
                        i += 2
                    } else {
                        if (c == '"') inString = false
                        i++
                    }
                }
                inChar -> {
                    out.append(c)
                    if (c == '\\' && i + 1 < source.length) {
                        out.append(next)
                        i += 2
                    } else {
                        if (c == '\'') inChar = false
                        i++
                    }
                }
                c == '/' && next == '*' -> {
                    inBlockComment = true
                    out.append("  ")
                    i += 2
                }
                c == '/' && next == '/' -> {
                    inLineComment = true
                    out.append("  ")
                    i += 2
                }
                c == '"' && next == '"' && i + 2 < source.length && source[i + 2] == '"' -> {
                    inTripleQuote = true
                    out.append("\"\"\"")
                    i += 3
                }
                c == '"' -> {
                    inString = true
                    out.append(c)
                    i++
                }
                c == '\'' -> {
                    inChar = true
                    out.append(c)
                    i++
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private fun lineNumberAt(text: String, offset: Int): Int {
        var line = 1
        for (idx in 0 until offset.coerceAtMost(text.length)) {
            if (text[idx] == '\n') line++
        }
        return line
    }

    private fun extractCallSite(
        code: String,
        callStartOffset: Int,
        parenOpenOffset: Int,
    ): Pair<String, String>? {
        var depth = 0
        var i = parenOpenOffset
        var parenClose = -1
        var inString = false
        while (i < code.length) {
            val c = code[i]
            if (inString) {
                if (c == '\\' && i + 1 < code.length) {
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            if (c == '"') {
                inString = true
                i++
                continue
            }
            if (c == '(') depth++
            else if (c == ')') {
                depth--
                if (depth == 0) {
                    parenClose = i
                    break
                }
            }
            i++
        }
        if (parenClose < 0) return null

        var bodyStart = parenClose + 1
        while (bodyStart < code.length && code[bodyStart].isWhitespace()) bodyStart++
        if (bodyStart >= code.length || code[bodyStart] != '{') {
            return code.substring(callStartOffset, parenClose + 1) to ""
        }

        var braceDepth = 0
        var j = bodyStart
        var bodyClose = -1
        while (j < code.length) {
            val c = code[j]
            if (inString) {
                if (c == '\\' && j + 1 < code.length) {
                    j += 2
                    continue
                }
                if (c == '"') inString = false
                j++
                continue
            }
            if (c == '"') {
                inString = true
                j++
                continue
            }
            if (c == '{') braceDepth++
            else if (c == '}') {
                braceDepth--
                if (braceDepth == 0) {
                    bodyClose = j
                    break
                }
            }
            j++
        }
        if (bodyClose < 0) return null
        return code.substring(callStartOffset, parenClose + 1) to code.substring(bodyStart, bodyClose + 1)
    }

    @Test
    fun `no raw AlertDialog or Dialog outside CloudstreamDialogs`() {
        val uiRoot = resolveUiRoot()
        val rawAlertDialogRegex = Regex("""(?<![A-Za-z0-9_])AlertDialog\s*\(""")
        val rawWindowDialogRegex = Regex("""(?<![A-Za-z0-9_.])Dialog\s*\(""")
        val violations = mutableListOf<String>()

        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "CloudstreamDialogs.kt" }
            .forEach { file ->
                val rel = file.relativeTo(uiRoot).path
                val clean = stripCommentsPreservingLines(file.readText())
                rawAlertDialogRegex.findAll(clean).forEach { m ->
                    violations += "$rel:${lineNumberAt(clean, m.range.first)} uses raw AlertDialog()"
                }
                rawWindowDialogRegex.findAll(clean).forEach { m ->
                    violations += "$rel:${lineNumberAt(clean, m.range.first)} uses raw Dialog()"
                }
                if (clean.contains("androidx.compose.material3.AlertDialog") ||
                    clean.contains("androidx.compose.ui.window.Dialog")
                ) {
                    violations += "$rel imports forbidden raw dialog API"
                }
            }

        assertTrue(
            violations.isEmpty(),
            "Forbidden raw dialogs found (use CloudstreamAlertDialog / CloudstreamCustomDialog):\n" +
                violations.joinToString("\n"),
        )
    }

    @Test
    fun `no raw VerticalScrollbar outside shared scrollbar components`() {
        val uiRoot = resolveUiRoot()
        val rawScrollbarRegex = Regex("""(?<![A-Za-z0-9_])VerticalScrollbar\s*\(""")
        val violations = mutableListOf<String>()

        uiRoot.walkTopDown()
            .filter {
                it.isFile &&
                    it.extension == "kt" &&
                    it.name !in setOf("CloudstreamScrollbars.kt", "DesktopUiComponents.kt")
            }
            .forEach { file ->
                val rel = file.relativeTo(uiRoot).path
                val clean = stripCommentsPreservingLines(file.readText())
                rawScrollbarRegex.findAll(clean).forEach { m ->
                    violations += "$rel:${lineNumberAt(clean, m.range.first)} uses raw VerticalScrollbar()"
                }
            }

        assertTrue(
            violations.isEmpty(),
            "Use DesktopVerticalScrollbar instead of raw VerticalScrollbar:\n" +
                violations.joinToString("\n"),
        )
    }

    @Test
    fun `all inline pill and badge Surface containers lock softWrap and maxLines or use DesktopBadgePill`() {
        val uiRoot = resolveUiRoot()
        val surfaceRegex = Regex("""(?<![A-Za-z0-9_])Surface\s*\(""")
        val pillShapeRegex = Regex("""shape\s*=\s*(RoundedCornerShape\s*\(|CircleShape|chipShape|pillShape|switcherShapes\.compact)""")
        val pillTextStyleRegex = Regex("""MaterialTheme\.typography\.label(Small|Medium)|fontSize\s*=\s*(8(\.\d+)?|9(\.\d+)?|10(\.\d+)?|11(\.\d+)?|12(\.\d+)?)\.sp""")
        val smallPaddingRegex = Regex("""vertical\s*=\s*[0-6](\.\d+)?\.dp""")
        val multilineTooltipStartRegex = Regex("""tooltip\s*=\s*\{\s*$""")

        val violations = mutableListOf<String>()

        uiRoot.walkTopDown()
            .filter { it.isFile && it.extension == "kt" && it.name != "DesktopPillComponents.kt" }
            .forEach { file ->
                val rel = file.relativeTo(uiRoot).path
                val clean = stripCommentsPreservingLines(file.readText())
                surfaceRegex.findAll(clean).forEach { m ->
                    val prefixWindow = clean.substring((m.range.first - 60).coerceAtLeast(0), m.range.first)
                    if (multilineTooltipStartRegex.containsMatchIn(prefixWindow)) return@forEach

                    val openParen = clean.indexOf('(', m.range.first)
                    val (header, body) = extractCallSite(clean, m.range.first, openParen) ?: return@forEach
                    if (body.isEmpty()) return@forEach

                    val looksLikeContainer = Regex("""\bColumn\s*[({]""").containsMatchIn(body) ||
                        body.contains("LazyColumn") ||
                        body.contains("LazyVerticalGrid") ||
                        body.contains("LazyRow") ||
                        body.contains("HorizontalDivider") ||
                        body.contains("VerticalScrollbar") ||
                        body.contains("OutlinedTextField") ||
                        body.contains("BasicTextField") ||
                        body.contains("Slider(") ||
                        body.contains("DesktopSwitch(") ||
                        header.contains("fillMaxWidth()") ||
                        body.contains("fillMaxWidth()") ||
                        body.contains("weight(")

                    if (looksLikeContainer) return@forEach

                    val isPillShaped = pillShapeRegex.containsMatchIn(header)
                    val hasText = body.contains("Text(")
                    val hasPillText = pillTextStyleRegex.containsMatchIn(body)
                    val hasSmallPadding = smallPaddingRegex.containsMatchIn(body) || header.contains("padding(")

                    if (isPillShaped && hasText && hasPillText && hasSmallPadding) {
                        val hasMaxLinesOne = Regex("""maxLines\s*=\s*1\b""").containsMatchIn(body)
                        val hasSoftWrapFalse = Regex("""softWrap\s*=\s*false\b""").containsMatchIn(body)
                        if (!hasMaxLinesOne || !hasSoftWrapFalse) {
                            violations += "$rel:${lineNumberAt(clean, m.range.first)} inline pill Surface misses DesktopBadgePill or maxLines=1 + softWrap=false"
                        }
                    }
                }
            }

        assertTrue(
            violations.isEmpty(),
            "Found inline pill/badge Surfaces without single-line protection:\n" +
                violations.joinToString("\n"),
        )
    }

    @Test
    fun `extension and addon cards enforce shared primitives and bounded card heights`() {
        val uiRoot = resolveUiRoot()

        val settingsAddons = File(uiRoot, "screens/settings/SettingsAddons.kt").readText()
        assertTrue(
            settingsAddons.contains("DesktopTitleBadgeRow") &&
                settingsAddons.contains("DesktopBadgePill") &&
                settingsAddons.contains("DesktopChipFlowRow"),
            "SettingsAddons must use DesktopTitleBadgeRow, DesktopBadgePill, and DesktopChipFlowRow.",
        )
        assertTrue(
            settingsAddons.contains(".height(cardHeight)"),
            "AddonItemCard must enforce deterministic fixed card height so grid rows stay level.",
        )
        assertTrue(
            settingsAddons.contains("coerceAtLeast(420f)"),
            "SettingsAddons grid must maintain at least 420.dp minimum column width.",
        )

        val templates = File(uiRoot, "screens/extensions/ExtensionPageTemplates.kt").readText()
        assertTrue(
            templates.contains("minColumnWidth.coerceAtLeast(300.dp)"),
            "ExtensionAdaptiveGrid must enforce a minimum column floor.",
        )
        assertTrue(
            templates.contains(".height(minHeight)") && templates.contains("DesktopBadgePill("),
            "RepoDirectoryCard must use fixed height and DesktopBadgePill.",
        )

        val extensionCard = File(uiRoot, "components/ExtensionCard.kt").readText()
        assertTrue(
            extensionCard.contains("DesktopBadgePill") && extensionCard.contains("DesktopChipFlowRow"),
            "ExtensionCard must use DesktopBadgePill and DesktopChipFlowRow.",
        )

        val updatesModal = File(uiRoot, "components/PluginUpdatesModal.kt").readText()
        assertTrue(
            updatesModal.contains("DesktopTitleBadgeRow") && updatesModal.contains("DesktopBadgePill"),
            "PluginUpdateGridCard must use DesktopTitleBadgeRow and DesktopBadgePill.",
        )

        val streamLinkCard = File(uiRoot, "screens/links/StreamLinkCard.kt").readText()
        assertTrue(
            streamLinkCard.contains("DesktopBadgePill") && streamLinkCard.contains("DesktopChipFlowRow"),
            "StreamLinkCard must use DesktopBadgePill and DesktopChipFlowRow.",
        )

        val sharedPills = File(uiRoot, "components/DesktopPillComponents.kt").readText()
        assertTrue(
            sharedPills.contains("maxLines = 1") &&
                sharedPills.contains("softWrap = false") &&
                sharedPills.contains("overflow = TextOverflow.Ellipsis") &&
                sharedPills.contains("Modifier.weight(1f, fill = false)"),
            "DesktopPillComponents shared primitives must keep maxLines=1, softWrap=false, ellipsis, and weighted title row.",
        )
    }
}
