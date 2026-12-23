package com.lagradost.cloudstream3.desktop.platform.browser

import com.lagradost.cloudstream3.desktop.utils.replaceFileAtomically
import okhttp3.Cookie
import org.junit.jupiter.api.Test
import java.io.File
import java.nio.file.Files
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FileCookieVaultTest {
    @Test
    fun `saving over an existing vault replaces it and keeps the old vault when replacement fails`() {
        val dir = Files.createTempDirectory("cs_vault_test_").toFile()
        try {
            val vaultFile = File(dir, "cookies.vault").apply { writeText("stale") }
            val vault = FileCookieVault(PosixOwnerOnlyCookieProtector) { vaultFile }
            val cookie = Cookie.Builder().name("session").value("secret").domain("example.com").path("/").build()
            vault.saveCookies(listOf(cookie))
            vault.flushNow()

            val reloaded = FileCookieVault(PosixOwnerOnlyCookieProtector) { vaultFile }
            val loaded = reloaded.initialize()
            assertEquals(1, loaded.size)
            assertEquals("secret", loaded.first().value)

            val savedContent = vaultFile.readBytes()
            assertFailsWith<Exception> {
                replaceFileAtomically(File(dir, "missing.tmp"), vaultFile)
            }
            assertTrue(savedContent.contentEquals(vaultFile.readBytes()), "Failed replacement must not delete the existing vault")
        } finally {
            dir.deleteRecursively()
        }
    }
}
