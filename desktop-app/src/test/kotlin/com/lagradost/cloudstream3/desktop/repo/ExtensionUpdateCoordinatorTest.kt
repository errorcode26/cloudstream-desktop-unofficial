package com.lagradost.cloudstream3.desktop.repo

import com.lagradost.cloudstream3.desktop.sandbox.host.PluginLoadFailureException
import com.lagradost.cloudstream3.desktop.ui.components.AppToastManager
import com.lagradost.common.storage.DesktopDataStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExtensionUpdateCoordinatorTest {

    private lateinit var tempDir: File
    private var prevDataDir: String? = null

    @BeforeEach
    fun setup() {
        prevDataDir = System.getProperty("cloudstream.data.dir")
        tempDir = Files.createTempDirectory("ext_coord_test_").toFile()
        System.setProperty("cloudstream.data.dir", tempDir.absolutePath)
        DesktopDataStore.resetForTesting()
        DesktopDataStore.init()
        ExtensionUpdateCoordinator.clearAllForTesting()
        ExtensionUpdateCoordinator.timeMillisProvider = System::currentTimeMillis
        AppToastManager.clearHistory()
    }

    @AfterEach
    fun teardown() {
        ExtensionUpdateCoordinator.clearAllForTesting()
        ExtensionUpdateCoordinator.timeMillisProvider = System::currentTimeMillis
        AppToastManager.clearHistory()
        DesktopDataStore.resetForTesting()
        if (prevDataDir != null) {
            System.setProperty("cloudstream.data.dir", prevDataDir)
        } else {
            System.clearProperty("cloudstream.data.dir")
        }
        tempDir.deleteRecursively()
    }

    @Test
    fun `failure taxonomy distinguishes deterministic bytecode or catalog errors from transient IO errors`() {
        assertEquals(FailureCategory.TRANSIENT, ExtensionRetryUtils.classifyFailure(IOException("Connection reset")))
        assertEquals(
            FailureCategory.DETERMINISTIC,
            ExtensionRetryUtils.classifyFailure(IllegalArgumentException("Downloaded version disagrees with the update catalog")),
        )
        assertEquals(
            FailureCategory.DETERMINISTIC,
            ExtensionRetryUtils.classifyFailure(ZipException("invalid END header")),
        )
        assertEquals(
            FailureCategory.DETERMINISTIC,
            ExtensionRetryUtils.classifyFailure(PluginLoadFailureException(File(tempDir, "a.jar"), "VerifyError in foo", isPermanent = true)),
        )
        assertEquals(
            FailureCategory.TRANSIENT,
            ExtensionRetryUtils.classifyFailure(PluginLoadFailureException(File(tempDir, "a.jar"), "IPC timeout", isPermanent = false)),
        )
    }

    @Test
    fun `rejection ledger stops deterministic update loops until new revision or force retry`() {
        val ledgerKey = ExtensionUpdateCoordinator.casLedgerKey(0, "TestPlugin")
        val v2Fp = ExtensionUpdateCoordinator.buildFingerprint(version = 2, fileHash = "abc", appVersion = "1.0", transformerVersion = "3")

        assertFalse(ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, v2Fp, force = false))

        ExtensionUpdateCoordinator.recordFailure(
            ledgerKey = ledgerKey,
            fingerprint = v2Fp,
            error = IllegalArgumentException("Downloaded version disagrees with the update catalog"),
        )

        // Same broken fingerprint is skipped in automatic background checks (no loop)
        assertTrue(ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, v2Fp, force = false))
        // Manual forced retry bypasses rejection
        assertFalse(ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, v2Fp, force = true))

        // New fixed remote version / hash resets eligibility automatically
        val v3Fp = ExtensionUpdateCoordinator.buildFingerprint(version = 3, fileHash = "def", appVersion = "1.0", transformerVersion = "3")
        assertFalse(ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, v3Fp, force = false))
    }

    @Test
    fun `transient failures apply bounded cooldown backoff rather than blocking permanently`() {
        val fakeClock = AtomicLong(1_000_000L)
        ExtensionUpdateCoordinator.timeMillisProvider = { fakeClock.get() }
        val ledgerKey = ExtensionUpdateCoordinator.casLedgerKey(0, "FlakyPlugin")
        val fp = ExtensionUpdateCoordinator.buildFingerprint(version = 4, fileHash = "h4")

        ExtensionUpdateCoordinator.recordFailure(ledgerKey, fp, IOException("HTTP 503"))
        assertTrue(ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, fp, force = false))

        // After 6 minutes (> 5m base cooldown), retry is permitted
        fakeClock.addAndGet(6L * 60L * 1000L)
        assertFalse(ExtensionUpdateCoordinator.shouldSkipAutoUpdate(ledgerKey, fp, force = false))
    }

    @Test
    fun `active update flight notifies waiting callers with toast and avoids self deadlock`() = runBlocking {
        val jarFile = File(tempDir, "sample.jar").apply { writeText("x") }
        val jarKey = ExtensionUpdateCoordinator.jarLookupKey(jarFile)
        val providerKey = ExtensionUpdateCoordinator.providerLookupKey("SampleProvider")

        val flightEntered = CompletableDeferred<Unit>()
        val releaseFlight = CompletableDeferred<Unit>()
        val toastWaitCount = AtomicInteger(0)

        val updateJob = async(Dispatchers.Default) {
            ExtensionUpdateCoordinator.runUpdateFlight(
                primaryKey = ExtensionUpdateCoordinator.internalLookupKey("SampleInternal"),
                aliases = listOf(jarKey, providerKey),
                displayName = "Sample Ext",
                fromVersion = 1,
                toVersion = 2,
                driveWarmupPill = false,
            ) {
                flightEntered.complete(Unit)
                // Re-entrant check inside the updater coroutine itself must return immediately without self-deadlock
                val selfWaited = ExtensionUpdateCoordinator.awaitIfUpdating(listOf(providerKey))
                assertFalse(selfWaited)
                releaseFlight.await()
                true
            }
        }

        flightEntered.await()

        val waiterEntered = CompletableDeferred<Unit>()
        val waitJob = async(Dispatchers.Default) {
            ExtensionUpdateCoordinator.awaitIfUpdating(listOf(providerKey)) { flight ->
                toastWaitCount.incrementAndGet()
                assertEquals("Sample Ext", flight.displayName)
                waiterEntered.complete(Unit)
            }
        }

        waiterEntered.await()
        releaseFlight.complete(Unit)
        assertTrue(waitJob.await())
        assertTrue(updateJob.await())
        assertEquals(1, toastWaitCount.get())
    }
}
