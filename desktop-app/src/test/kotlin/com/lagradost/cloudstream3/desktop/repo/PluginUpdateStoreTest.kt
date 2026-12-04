package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.runtime.loader.PluginDexTranspiler
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginUpdateStoreTest {
    @TempDir
    lateinit var temp: File

    private val extensions get() = File(temp, "extensions")
    private val updates get() = File(temp, "updates")
    private val cache get() = File(temp, "cache").apply { mkdirs() }
    private val preparedCache get() = File(PluginDexTranspiler.preparedUpdateCache(File(extensions, "repo/sample.cs3"), cache), "sample-jvm.jar")

    private fun newSession() = PluginUpdateStore(extensions, updates, cache)

    private fun installPrevious(): File {
        val archive = File(extensions, "repo/sample.cs3")
        archive.parentFile.mkdirs()
        archive.writeText("previous archive")
        preparedCache.parentFile.mkdirs()
        preparedCache.writeText("previous bytecode")
        return archive
    }

    private suspend fun stage(store: PluginUpdateStore, archive: File): PluginUpdateStore.Preparation =
        store.prepare(archive, "revision-2", force = false, download = { candidate, _ ->
            candidate.apply { writeText("new archive") }
        }, verify = { _, isolatedCache ->
            File(isolatedCache, "sample-jvm.jar").apply { writeText("new bytecode") }
        })

    @Test
    fun `failed download leaves the installed archive and cache intact`() = runBlocking {
        val previous = installPrevious()
        assertFailsWith<IOException> {
            newSession().prepare(previous, "revision-2", false, { _, _ -> null }) { _, _ ->
                error("Verification must wait for a download")
            }
        }
        newSession().applyPending()
        assertEquals("previous archive", previous.readText())
        assertEquals("previous bytecode", preparedCache.readText())
    }

    @Test
    fun `verification failure keeps working files and blocks the same automatic retry`() = runBlocking {
        val previous = installPrevious()
        val store = newSession()
        assertFailsWith<IOException> {
            store.prepare(previous, "revision-2", false, { file, _ -> file.apply { writeText("candidate") } }) { _, isolated ->
                File(isolated, "sample-jvm.jar").writeText("incomplete")
                throw IllegalArgumentException("Invalid bytecode")
            }
        }
        assertEquals(PluginUpdateStore.Preparation.REJECTED, stage(newSession(), previous))
        assertEquals("previous archive", previous.readText())
        assertEquals("previous bytecode", preparedCache.readText())
    }

    @Test
    fun `manual retry can replace a damaged staged candidate`() = runBlocking {
        val previous = installPrevious()
        stage(newSession(), previous)
        val slot = updates.listFiles().orEmpty().single()
        val directory = slot.listFiles().orEmpty().single { it.isDirectory }
        File(directory, previous.name).writeText("corrupt")

        val store = newSession()
        store.applyPending()
        assertEquals("previous archive", previous.readText())
        assertEquals(PluginUpdateStore.Preparation.STAGED, store.prepare(previous, "revision-2", true, { archive, _ ->
            archive.apply { writeText("corrected archive") }
        }, { archive, _ -> archive }))
        newSession().applyPending()
        assertEquals("corrected archive", previous.readText())
    }

    @Test
    fun `same-named extensions from different repositories use separate prepared bytecode`() = runBlocking {
        val first = installPrevious()
        val second = File(extensions, "other-repo/sample.cs3").apply {
            parentFile.mkdirs()
            writeText("other archive")
        }
        val store = newSession()
        stage(store, first)
        store.prepare(second, "revision-2", false, { archive, _ ->
            archive.apply { writeText("other update") }
        }, { _, isolated -> File(isolated, "sample-jvm.jar").apply { writeText("other bytecode") } })

        newSession().applyPending()
        assertEquals("new bytecode", preparedCache.readText())
        val otherCache = PluginDexTranspiler.preparedUpdateCache(second, cache)
        assertEquals("other bytecode", File(otherCache, "sample-jvm.jar").readText())
    }

    @Test
    fun `a session already using the extension keeps it and the next startup installs it`() = runBlocking {
        val previous = installPrevious()
        val store = newSession()
        assertEquals(PluginUpdateStore.Preparation.STAGED, stage(store, previous))
        assertEquals("previous archive", store.activate(previous, {}) { previous.readText() })
        store.applyPending()
        assertEquals("previous archive", previous.readText())
        newSession().applyPending()
        assertEquals("new archive", previous.readText())
        assertEquals("new bytecode", preparedCache.readText())
    }

    @Test
    fun `failed first initialization restores the previous archive and prepared cache`() = runBlocking {
        val previous = installPrevious()
        stage(newSession(), previous)
        val store = newSession()
        store.applyPending()
        var unloaded = false
        var reported = false
        val loaded = store.activate(previous, { unloaded = true }, onRolledBack = { reported = true }) {
            previous.readText().also { if (it == "new archive") throw IllegalStateException("Initialization failed") }
        }
        assertTrue(unloaded)
        assertTrue(reported)
        assertEquals("previous archive", loaded)
        assertEquals("previous bytecode", preparedCache.readText())
    }

    @Test
    fun `startup rolls back an interrupted swap using the durable backup`() = runBlocking {
        val previous = installPrevious()
        stage(newSession(), previous)
        newSession().applyPending()
        val journal = File(updates.listFiles().orEmpty().single(), "update.json")
        val ready = journal.readText()
        assertTrue(ready.contains("\"phase\":\"READY\""))
        journal.writeText(ready.replace("\"phase\":\"READY\"", "\"phase\":\"SWAPPING\""))

        newSession().applyPending()
        assertEquals("previous archive", previous.readText())
        assertEquals("previous bytecode", preparedCache.readText())
        assertFalse(journal.exists())
    }

    @Test
    fun `an interrupted first activation rolls back and pauses automatic retries`() = runBlocking {
        val previous = installPrevious()
        stage(newSession(), previous)
        newSession().applyPending()
        val journal = File(updates.listFiles().orEmpty().single(), "update.json")
        journal.writeText(journal.readText().replace("\"phase\":\"READY\"", "\"phase\":\"ACTIVATING\""))

        val recovered = newSession()
        recovered.applyPending()
        assertEquals("previous archive", previous.readText())
        assertEquals("previous bytecode", preparedCache.readText())
        assertEquals(PluginUpdateStore.Preparation.REJECTED, stage(recovered, previous))
    }

    @Test
    fun `successful first activation commits the version and clears the backup`() = runBlocking {
        val previous = installPrevious()
        stage(newSession(), previous)
        val store = newSession()
        store.applyPending()
        var confirmed = false
        assertEquals("new archive", store.activate(previous, {}, onActivated = { confirmed = true }) { previous.readText() })
        assertTrue(confirmed)
        newSession().applyPending()
        assertEquals("new archive", previous.readText())
        assertTrue(updates.listFiles().orEmpty().single().listFiles().orEmpty().isEmpty())
    }
}
