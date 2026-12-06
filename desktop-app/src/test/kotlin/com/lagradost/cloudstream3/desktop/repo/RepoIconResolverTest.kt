package com.lagradost.cloudstream3.desktop.repo

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RepoIconResolverTest {

    @Test
    fun `resolveCandidates prioritizes explicit iconUrl and adds github owner avatar for raw github repos`() {
        val candidates = RepoIconResolver.resolveCandidates(
            primaryIconUrl = "https://cdn.example/repo-logo.png",
            repoUrl = "https://raw.githubusercontent.com/sample-org/cs-repo/main/repo.json",
        )
        assertEquals("https://cdn.example/repo-logo.png", candidates.first())
        assertTrue(candidates.contains("https://github.com/sample-org.png?size=128"))
        assertFalse(candidates.any { it.contains("raw.githubusercontent.com/favicon") })
    }

    @Test
    fun `resolveCandidates derives sibling icon paths and github io owner avatar for mihon repos`() {
        val candidates = RepoIconResolver.resolveCandidates(
            primaryIconUrl = null,
            repoUrl = "https://manga-team.github.io/extensions/index.min.json",
            websiteUrl = "https://manga-team.github.io/extensions",
        )
        assertEquals("https://manga-team.github.io/extensions/icon.png", candidates.first())
        assertTrue(candidates.contains("https://manga-team.github.io/extensions/favicon.png"))
        assertTrue(candidates.contains("https://github.com/manga-team.png?size=128"))
        assertTrue(candidates.contains("https://manga-team.github.io/favicon.ico"))
    }
}
