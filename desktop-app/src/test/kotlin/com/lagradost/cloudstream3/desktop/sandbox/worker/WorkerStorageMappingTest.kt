package com.lagradost.cloudstream3.desktop.sandbox.worker

import android.content.Context
import com.lagradost.common.platform.PlatformPaths
import com.lagradost.runtime.loader.stubs.PluginFileSecurityStub
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WorkerStorageMappingTest {

    private val createdDirs = mutableListOf<File>()
    private var prevDataDir: String? = null
    private var prevWorkerFlag: String? = null
    private var prevCustomBaseDir: File? = null

    @BeforeTest
    fun setUp() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        prevWorkerFlag = System.getProperty("cloudstream.sandbox.worker")
        prevCustomBaseDir = PluginFileSecurityStub.customBaseDir
    }

    @AfterTest
    fun tearDown() {
        PluginFileSecurityStub.customBaseDir = prevCustomBaseDir
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        if (prevWorkerFlag != null) {
            System.setProperty("cloudstream.sandbox.worker", prevWorkerFlag)
        } else {
            System.clearProperty("cloudstream.sandbox.worker")
        }
        createdDirs.forEach { it.deleteRecursively() }
        createdDirs.clear()
    }

    @Test
    fun `worker base dir routes Context and PluginFileSecurityStub into writable Sandbox cs3`() {
        val tempRoot = Files.createTempDirectory("cs3_worker_map_").toFile().also { createdDirs.add(it) }
        System.setProperty("cloudstream.data.dir", tempRoot.absolutePath)
        System.setProperty("cloudstream.sandbox.worker", "true")

        val expectedSandboxHome = File(PlatformPaths.sandboxDir, "cs3").canonicalFile
        assertEquals(expectedSandboxHome, Context.getDefaultBaseDir().canonicalFile)

        PluginFileSecurityStub.customBaseDir = expectedSandboxHome
        val storageRoot = PluginFileSecurityStub.getStorageRootForPlugin("TestScraper")
        assertTrue(storageRoot.canonicalPath.startsWith(expectedSandboxHome.canonicalPath))
        assertEquals(File(expectedSandboxHome, "Extensions/TestScraper/storage").canonicalPath, storageRoot.canonicalPath)

        val expectedUnknownRoot = PluginFileSecurityStub.getStorageRootForPlugin("UnknownPlugin")
        val redirectedGlobalFile = PluginFileSecurityStub.checkPath(File(expectedSandboxHome, "files/cache.json").absolutePath)
        assertEquals(File(expectedUnknownRoot, "files/cache.json").canonicalPath, File(redirectedGlobalFile).canonicalPath)
    }
}
