package com.lagradost.cloudstream3.desktop.sandbox.mihon

import com.lagradost.common.platform.PlatformPaths
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MihonAppContainerHostTest {

    @Test
    fun `spawns MihonWorkerMain inside isolated Windows AppContainer and passes ping and memorySnapshot`() = runBlocking {
        assumeTrue(PlatformPaths.currentOS == PlatformPaths.OS.WINDOWS, "AppContainer tests only run on Windows")
        val host = MihonSandboxedHost(containerName = "Mihon.PluginWorker.Test.Sandbox.v1")
        try {
            host.start()
            assertTrue(host.isAlive(), "Mihon AppContainer worker should be alive after start")
            assertTrue(host.ping(), "Mihon worker should reply to ping over stdin/stdout")
            val snap = host.memorySnapshot()
            assertTrue(snap.heapMaxBytes > 0L, "Expected positive heap max from isolated Mihon JVM")
        } finally {
            host.close()
        }
    }

    @Test
    fun `executes extension File createTempFile against cache and TEMP inside live Windows AppContainer`() = runBlocking {
        assumeTrue(PlatformPaths.currentOS == PlatformPaths.OS.WINDOWS, "AppContainer tests only run on Windows")
        val tempJarDir = File(PlatformPaths.extensionsDir, "mihon-appcontainer-probe-${System.nanoTime()}").apply {
            mkdirs()
        }
        val sourceJar = File(tempJarDir, "synthetic-temp-ext.jar")
        try {
            buildTempProbingSourceJar(sourceJar)
            val host = MihonSandboxedHost(containerName = "Mihon.PluginWorker.Test.Sandbox.v1")
            try {
                host.start()
                val extDto = host.loadExtension(sourceJar, pkgNameHint = "test.appcontainer.tempprobe")
                val sourceId = extDto.sources.first().id
                val filters = host.getFilters(sourceId)
                assertEquals(3, filters.size, "Expected 3 probe filter headers from AppContainer worker")
                assertTrue(filters[0].name.contains("mhn1"), "Default createTempFile failed: ${filters[0].name}")
                assertTrue(
                    filters[0].name.replace('\\', '/').lowercase().contains("/mihon/tmp/"),
                    "Default java.io.tmpdir must point to mihon worker tmp dir, got: ${filters[0].name}",
                )
                assertTrue(filters[1].name.contains("mhn2"), "TEMP env createTempFile failed: ${filters[1].name}")
                assertTrue(
                    Regex("/mihon/profile_[^/]+/packages/mihon\\.pluginworker\\.test\\.sandbox\\.v1/ac/temp/").containsMatchIn(
                        filters[1].name.replace('\\', '/').lowercase(),
                    ),
                    "AppContainer TEMP env var must resolve under mihon sandbox LOCALAPPDATA, got: ${filters[1].name}",
                )
                assertTrue(filters[2].name.contains("mhn3"), "compat cache createTempFile failed: ${filters[2].name}")
                assertTrue(
                    filters[2].name.replace('\\', '/').lowercase().contains("/appdata/cache/"),
                    "Compat cache createTempFile must resolve under appdata/cache, got: ${filters[2].name}",
                )
            } finally {
                host.close()
            }
        } finally {
            tempJarDir.deleteRecursively()
        }
    }

    private fun buildTempProbingSourceJar(targetJar: File) {
        val pkgName = "test.appcontainer.tempprobe"
        val internalName = "test/appcontainer/tempprobe/TempProbeSource"
        val cw = ClassWriter(ClassWriter.COMPUTE_FRAMES or ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, internalName, null, "eu/kanade/tachiyomi/source/online/HttpSource", null)

        cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "eu/kanade/tachiyomi/source/online/HttpSource", "<init>", "()V", false)
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        for ((name, value) in listOf("getName" to "AppContainerTempProbe", "getLang" to "en", "getBaseUrl" to "http://127.0.0.1")) {
            cw.visitMethod(Opcodes.ACC_PUBLIC, name, "()Ljava/lang/String;", null, null).apply {
                visitCode()
                visitLdcInsn(value)
                visitInsn(Opcodes.ARETURN)
                visitMaxs(0, 0)
                visitEnd()
            }
        }
        cw.visitMethod(Opcodes.ACC_PUBLIC, "getSupportsLatest", "()Z", null, null).apply {
            visitCode()
            visitInsn(Opcodes.ICONST_0)
            visitInsn(Opcodes.IRETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        cw.visitMethod(Opcodes.ACC_PUBLIC, "getFilterList", "()Leu/kanade/tachiyomi/source/model/FilterList;", null, null).apply {
            visitCode()

            // f1 = File.createTempFile("mhn1", ".tmp")
            visitLdcInsn("mhn1")
            visitLdcInsn(".tmp")
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/io/File", "createTempFile", "(Ljava/lang/String;Ljava/lang/String;)Ljava/io/File;", false)
            visitVarInsn(Opcodes.ASTORE, 1)
            visitVarInsn(Opcodes.ALOAD, 1)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "delete", "()Z", false)
            visitInsn(Opcodes.POP)

            // f2 = File.createTempFile("mhn2", ".tmp", File(System.getenv("TEMP")))
            visitLdcInsn("mhn2")
            visitLdcInsn(".tmp")
            visitTypeInsn(Opcodes.NEW, "java/io/File")
            visitInsn(Opcodes.DUP)
            visitLdcInsn("TEMP")
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "getenv", "(Ljava/lang/String;)Ljava/lang/String;", false)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "java/io/File", "<init>", "(Ljava/lang/String;)V", false)
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/io/File", "createTempFile", "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;)Ljava/io/File;", false)
            visitVarInsn(Opcodes.ASTORE, 2)
            visitVarInsn(Opcodes.ALOAD, 2)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "delete", "()Z", false)
            visitInsn(Opcodes.POP)

            // cacheDir = File(System.getProperty("mihon.compat.dir"), "appdata/cache").apply { mkdirs() }
            visitTypeInsn(Opcodes.NEW, "java/io/File")
            visitInsn(Opcodes.DUP)
            visitLdcInsn("mihon.compat.dir")
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/lang/System", "getProperty", "(Ljava/lang/String;)Ljava/lang/String;", false)
            visitLdcInsn("appdata/cache")
            visitMethodInsn(Opcodes.INVOKESPECIAL, "java/io/File", "<init>", "(Ljava/lang/String;Ljava/lang/String;)V", false)
            visitVarInsn(Opcodes.ASTORE, 3)
            visitVarInsn(Opcodes.ALOAD, 3)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "mkdirs", "()Z", false)
            visitInsn(Opcodes.POP)

            // f3 = File.createTempFile("mhn3", ".tmp", cacheDir)
            visitLdcInsn("mhn3")
            visitLdcInsn(".tmp")
            visitVarInsn(Opcodes.ALOAD, 3)
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/io/File", "createTempFile", "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;)Ljava/io/File;", false)
            visitVarInsn(Opcodes.ASTORE, 4)
            visitVarInsn(Opcodes.ALOAD, 4)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "delete", "()Z", false)
            visitInsn(Opcodes.POP)

            // Return FilterList(Arrays.asList(Header(f1.path), Header(f2.path), Header(f3.path)))
            visitTypeInsn(Opcodes.NEW, "eu/kanade/tachiyomi/source/model/FilterList")
            visitInsn(Opcodes.DUP)
            visitInsn(Opcodes.ICONST_3)
            visitTypeInsn(Opcodes.ANEWARRAY, "eu/kanade/tachiyomi/source/model/Filter")
            for ((idx, slot) in listOf(0 to 1, 1 to 2, 2 to 4)) {
                visitInsn(Opcodes.DUP)
                visitIntInsn(Opcodes.BIPUSH, idx)
                visitTypeInsn(Opcodes.NEW, "eu/kanade/tachiyomi/source/model/Filter\$Header")
                visitInsn(Opcodes.DUP)
                visitVarInsn(Opcodes.ALOAD, slot)
                visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "getAbsolutePath", "()Ljava/lang/String;", false)
                visitMethodInsn(Opcodes.INVOKESPECIAL, "eu/kanade/tachiyomi/source/model/Filter\$Header", "<init>", "(Ljava/lang/String;)V", false)
                visitInsn(Opcodes.AASTORE)
            }
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Arrays", "asList", "([Ljava/lang/Object;)Ljava/util/List;", false)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "eu/kanade/tachiyomi/source/model/FilterList", "<init>", "(Ljava/util/List;)V", false)
            visitInsn(Opcodes.ARETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        cw.visitEnd()

        val manifestXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                package="$pkgName"
                android:versionCode="1"
                android:versionName="1.0">
                <application android:label="AppContainer Temp Probe">
                    <meta-data android:name="tachiyomi.extension.class" android:value="test.appcontainer.tempprobe.TempProbeSource" />
                </application>
            </manifest>
        """.trimIndent()

        ZipOutputStream(targetJar.outputStream().buffered()).use { zos ->
            zos.putNextEntry(ZipEntry("$internalName.class"))
            zos.write(cw.toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(manifestXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }
    }
}
