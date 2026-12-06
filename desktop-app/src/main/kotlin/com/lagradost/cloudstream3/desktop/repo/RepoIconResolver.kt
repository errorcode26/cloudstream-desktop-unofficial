package com.lagradost.cloudstream3.desktop.repo

import java.net.URI
import java.util.Locale

internal object RepoIconResolver {

    private val NON_WEBSITE_HOSTS = setOf(
        "raw.githubusercontent.com",
        "gist.githubusercontent.com",
        "api.github.com",
        "gitlab.com",
        "codeberg.org",
    )

    fun resolveCandidates(
        primaryIconUrl: String?,
        repoUrl: String,
        websiteUrl: String? = null,
    ): List<String> {
        val candidates = linkedSetOf<String>()

        primaryIconUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { candidates.add(it) }

        extractBaseFolder(repoUrl)?.let { baseFolder ->
            val host = runCatching { URI(repoUrl.trim()).host?.lowercase(Locale.US) }.getOrNull()
            if (host != null && host !in NON_WEBSITE_HOSTS) {
                candidates.add("$baseFolder/icon.png")
                candidates.add("$baseFolder/favicon.png")
            }
        }

        extractGitHubAvatarUrl(repoUrl)?.let { candidates.add(it) }
        websiteUrl?.let { extractGitHubAvatarUrl(it)?.let { avatar -> candidates.add(avatar) } }

        websiteUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { site ->
            extractOrigin(site)?.let { origin ->
                candidates.add("$origin/favicon.png")
                candidates.add("$origin/favicon.ico")
            }
        }

        extractOrigin(repoUrl)?.let { origin ->
            val host = runCatching { URI(repoUrl.trim()).host?.lowercase(Locale.US) }.getOrNull()
            if (host != null && host !in NON_WEBSITE_HOSTS) {
                candidates.add("$origin/favicon.png")
                candidates.add("$origin/favicon.ico")
            }
        }

        return candidates.filter { it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true) }
    }

    internal fun extractGitHubAvatarUrl(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.US) ?: return null
        val owner = when {
            host == "raw.githubusercontent.com" || host == "github.com" -> {
                uri.path?.trimStart('/')?.substringBefore('/')?.takeIf { it.isNotBlank() && it != "orgs" }
            }
            host.endsWith(".github.io") -> {
                host.removeSuffix(".github.io").takeIf { it.isNotBlank() && !it.contains('.') }
            }
            else -> null
        } ?: return null
        return "https://github.com/$owner.png?size=128"
    }

    private fun extractBaseFolder(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        val authority = uri.rawAuthority ?: return null
        val path = uri.rawPath?.trimEnd('/').orEmpty()
        val lastSlash = path.lastIndexOf('/')
        val parentPath = when {
            path.isEmpty() -> ""
            lastSlash > 0 && path.substring(lastSlash + 1).contains('.') -> path.substring(0, lastSlash)
            else -> path
        }
        return "$scheme://$authority$parentPath"
    }

    private fun extractOrigin(rawUrl: String): String? {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return null
        val authority = uri.rawAuthority ?: return null
        return "$scheme://$authority"
    }
}
