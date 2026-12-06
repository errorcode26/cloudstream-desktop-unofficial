package com.lagradost.cloudstream3.desktop

import java.util.Locale

enum class ReleaseChannel(
    val label: String,
    val badgeText: String,
    val channelSummary: String,
) {
    DEV(
        label = "DEV",
        badgeText = "LOCAL DEV BUILD",
        channelSummary = "Local Dev Build",
    ),
    PRE_ALPHA(
        label = "PRE-ALPHA",
        badgeText = "PRE-ALPHA TESTERS",
        channelSummary = "Pre-Alpha / Experimental",
    ),
    ALPHA(
        label = "ALPHA",
        badgeText = "ALPHA TESTERS ONLY",
        channelSummary = "Alpha / Experimental",
    ),
    BETA(
        label = "BETA",
        badgeText = "BETA PREVIEW",
        channelSummary = "Beta Preview",
    ),
    RC(
        label = "RC",
        badgeText = "RELEASE CANDIDATE",
        channelSummary = "Release Candidate",
    ),
    STABLE(
        label = "RELEASE",
        badgeText = "STABLE RELEASE",
        channelSummary = "Stable Release",
    ),
}

object AppConfig {
    val APP_VERSION: String by lazy {
        val sysProp = System.getProperty("cloudstream.version")?.trim()?.takeIf { it.isNotBlank() && it != "null" }
        if (sysProp != null) return@lazy sysProp

        try {
            AppConfig::class.java.getResourceAsStream("/version.properties")?.use { stream ->
                val props = java.util.Properties()
                props.load(stream)
                props.getProperty("app.version")?.trim()?.takeIf { it.isNotBlank() }
            } ?: "0.0.0-dev"
        } catch (_: Throwable) {
            "0.0.0-dev"
        }
    }

    const val GITHUB_REPO = "errorcode26/cloudstream-desktop-unofficial"

    private val PRE_RELEASE_STAGE_RANK = mapOf(
        "dev" to 0,
        "prealpha" to 1,
        "alpha" to 2,
        "beta" to 3,
        "rc" to 4,
    )

    private val PRE_RELEASE_TOKEN_REGEX = Regex("[a-z]+|[0-9]+")

    fun normalizeVersion(version: String): String {
        return version.trim().removePrefix("v").removePrefix("V").substringBefore('+')
    }

    fun isDevBuild(version: String = APP_VERSION): Boolean {
        val normalized = normalizeVersion(version).lowercase(Locale.ROOT)
        return normalized.startsWith("0.0.0") || normalized.contains("dev")
    }

    fun releaseChannel(version: String = APP_VERSION): ReleaseChannel {
        if (isDevBuild(version)) return ReleaseChannel.DEV
        val normalized = normalizeVersion(version).lowercase(Locale.ROOT)
        val preRelease = normalized.substringAfter('-', "")
        if (preRelease.isNotEmpty()) {
            return when {
                preRelease.contains("pre-alpha") || preRelease.contains("pre_alpha") -> ReleaseChannel.PRE_ALPHA
                preRelease.contains("alpha") -> ReleaseChannel.ALPHA
                preRelease.contains("beta") -> ReleaseChannel.BETA
                preRelease == "rc" || preRelease.startsWith("rc.") || preRelease.startsWith("rc-") || preRelease.contains(".rc") -> ReleaseChannel.RC
                else -> ReleaseChannel.ALPHA
            }
        }
        val major = normalized.substringBefore('.').filter { it.isDigit() }.toIntOrNull() ?: 0
        return if (major >= 1) ReleaseChannel.STABLE else ReleaseChannel.ALPHA
    }

    fun compareSemVer(v1: String, v2: String): Int {
        val norm1 = normalizeVersion(v1)
        val norm2 = normalizeVersion(v2)

        val core1 = norm1.substringBefore('-')
        val core2 = norm2.substringBefore('-')
        val parts1 = core1.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val parts2 = core2.split(".").map { it.filter { c -> c.isDigit() }.toIntOrNull() ?: 0 }
        val length = maxOf(parts1.size, parts2.size)
        for (i in 0 until length) {
            val p1 = parts1.getOrElse(i) { 0 }
            val p2 = parts2.getOrElse(i) { 0 }
            if (p1 != p2) return p1.compareTo(p2)
        }

        val pre1 = norm1.substringAfter('-', "").trim()
        val pre2 = norm2.substringAfter('-', "").trim()
        if (pre1.isEmpty() && pre2.isEmpty()) return 0
        if (pre1.isEmpty()) return 1
        if (pre2.isEmpty()) return -1

        val tokens1 = tokenizePreRelease(pre1)
        val tokens2 = tokenizePreRelease(pre2)
        val minSize = minOf(tokens1.size, tokens2.size)
        for (i in 0 until minSize) {
            val t1 = tokens1[i]
            val t2 = tokens2[i]
            if (t1 == t2) continue

            val n1 = t1.toIntOrNull()
            val n2 = t2.toIntOrNull()
            if (n1 != null && n2 != null) return n1.compareTo(n2)
            if (n1 != null) return -1
            if (n2 != null) return 1

            val rank1 = PRE_RELEASE_STAGE_RANK[t1]
            val rank2 = PRE_RELEASE_STAGE_RANK[t2]
            if (rank1 != null && rank2 != null && rank1 != rank2) {
                return rank1.compareTo(rank2)
            }
            return t1.compareTo(t2)
        }
        return tokens1.size.compareTo(tokens2.size)
    }

    private fun tokenizePreRelease(preRelease: String): List<String> {
        val canonical = preRelease.lowercase(Locale.ROOT)
            .replace("pre-alpha", "prealpha")
            .replace("pre_alpha", "prealpha")
        return PRE_RELEASE_TOKEN_REGEX.findAll(canonical).map { it.value }.toList()
    }
}
