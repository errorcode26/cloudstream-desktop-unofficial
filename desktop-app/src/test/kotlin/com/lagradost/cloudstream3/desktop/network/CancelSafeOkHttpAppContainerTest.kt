package com.lagradost.cloudstream3.desktop.network

import com.lagradost.cloudstream3.desktop.os.windows.sandbox.WindowsAppContainerApi
import com.lagradost.cloudstream3.desktop.platform.sandbox.DesktopSandboxBackends
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxDirectoryGrant
import com.lagradost.cloudstream3.desktop.platform.sandbox.SandboxedWorkerLaunchSpec
import com.lagradost.common.net.CancelSafeSocketFactory
import com.lagradost.common.platform.PlatformPaths
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.BufferedSource
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CancelSafeOkHttpAppContainerTest {

    @Test
    fun `okhttp callTimeout cancellation during connect inside AppContainer exits cleanly without native handle crash`() {
        assumeTrue(
            PlatformPaths.currentOS == PlatformPaths.OS.WINDOWS && DesktopSandboxBackends.default.isSupported,
            "Windows AppContainer regression test requires Windows",
        )

        val runId = System.nanoTime()
        val containerName = "CloudStream.Worker.CancelSocketTest.$runId"
        val sandboxDir = File(System.getProperty("java.io.tmpdir"), "cs3_cancelsocket_$runId").apply { mkdirs() }
        val classpathFiles = listOf(
            CancelSafeOkHttpAppContainerProbe::class.java,
            CancelSafeSocketFactory::class.java,
            OkHttpClient::class.java,
            BufferedSource::class.java,
            kotlin.jvm.internal.Intrinsics::class.java,
        ).mapNotNull { cls ->
            runCatching { File(cls.protectionDomain.codeSource.location.toURI()) }.getOrNull()
        }.distinct()
        val classpath = classpathFiles.joinToString(File.pathSeparator) { it.absolutePath }
        val grants = buildList {
            add(SandboxDirectoryGrant(sandboxDir, readOnly = false, allowExecute = false))
            classpathFiles
                .mapNotNull { entry -> if (entry.isDirectory) entry else entry.parentFile }
                .distinct()
                .forEach { dir -> add(SandboxDirectoryGrant(dir, readOnly = true, allowExecute = true)) }
        }

        val spec = SandboxedWorkerLaunchSpec(
            containerName = containerName,
            displayName = "CS3 CancelSafeSocket Test",
            description = "Verifies OkHttp callTimeout cancellation in AppContainer exits cleanly",
            memoryLimitBytes = 512L * 1024L * 1024L,
            workingDir = sandboxDir,
            jvmArgs = listOf("-Djava.awt.headless=true", "-Xms16m", "-Xmx128m"),
            classpath = classpath,
            mainClass = CancelSafeOkHttpAppContainerProbe::class.java.name,
            grants = grants,
            grantClasspathParents = false,
            anchorClass = CancelSafeOkHttpAppContainerTest::class.java,
            logLabel = "Test:CancelSocket",
        )

        val proc = DesktopSandboxBackends.default.launch(spec)
        try {
            var stdout = ""
            var stderr = ""
            val outThread = Thread { stdout = proc.stdout.bufferedReader().readText() }.apply {
                isDaemon = true
                start()
            }
            val errThread = Thread { stderr = proc.stderr.bufferedReader().readText() }.apply {
                isDaemon = true
                start()
            }
            assertTrue(proc.waitFor(), "Sandboxed probe process did not exit")
            outThread.join(5_000)
            errThread.join(5_000)
            assertEquals(
                0,
                proc.exitValue(),
                "AppContainer process crashed or exited non-zero.\nStdout:\n$stdout\nStderr:\n$stderr",
            )
            assertTrue(
                stdout.contains("OKHTTP_CANCEL_SAFE_PASS"),
                "Expected pass marker in stdout.\nStdout:\n$stdout\nStderr:\n$stderr",
            )
        } finally {
            proc.close()
            WindowsAppContainerApi.deleteAppContainer(containerName)
            sandboxDir.deleteRecursively()
        }
    }
}

object CancelSafeOkHttpAppContainerProbe {
    @JvmStatic
    fun main(args: Array<String>) {
        val client = OkHttpClient.Builder()
            .fastFallback(false)
            .socketFactory(CancelSafeSocketFactory)
            .connectTimeout(12, TimeUnit.SECONDS)
            .callTimeout(250, TimeUnit.MILLISECONDS)
            .build()

        repeat(3) {
            val request = Request.Builder().url("https://192.0.2.1/probe").build()
            try {
                client.newCall(request).execute().close()
            } catch (_: IOException) {
            }
        }
        println("OKHTTP_CANCEL_SAFE_PASS")
    }
}
