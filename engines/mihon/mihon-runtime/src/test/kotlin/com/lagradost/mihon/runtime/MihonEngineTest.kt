package com.lagradost.mihon.runtime

import com.lagradost.mihon.ipc.MihonCookieDto
import com.lagradost.mihon.ipc.MihonFilterDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import eu.kanade.tachiyomi.network.JavaScriptEngine
import eu.kanade.tachiyomi.network.NetworkHelper
import eu.kanade.tachiyomi.network.interceptor.ChallengeSolveResult
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.objectweb.asm.ClassReader
import org.objectweb.asm.ClassWriter
import org.objectweb.asm.Opcodes
import org.objectweb.asm.tree.ClassNode
import org.objectweb.asm.tree.MethodInsnNode
import suwayomi.tachidesk.manga.impl.util.BytecodeEditor
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MihonEngineTest {

    @TempDir
    lateinit var tempDir: Path

    @AfterEach
    fun tearDown() {
        MihonEngine.shutdown()
    }

    @Test
    fun `initializes Koin Injekt and QuickJs GraalJS evaluation cleanly`() = runBlocking {
        MihonEngine.initialize(tempDir.resolve("compat").toFile())
        val js = Injekt.get<JavaScriptEngine>()
        val result = js.evaluate<String>("['mihon', 'engine'].join('-')")
        assertEquals("mihon-engine", result)
        val networkHelper = Injekt.get<NetworkHelper>()
        assertFalse(networkHelper.client.fastFallback, "OkHttp fastFallback must be disabled for Windows AppContainer safety")
    }

    @Test
    fun `bytecode editor rewrites SimpleDateFormat to compat implementation inside jar`() {
        val sampleJar = createSampleSourceJar(
            pkgName = "test.synthetic.source",
            sourceClassFqcn = "test.synthetic.source.SyntheticMangaSource",
            includeManifest = false,
        )
        BytecodeEditor.fixAndroidClasses(sampleJar.toPath())

        // Inspect rewritten class bytes inside jar for replacement class descriptor
        val classEntryBytes = java.util.zip.ZipFile(sampleJar).use { zip ->
            val entry = zip.getEntry("test/synthetic/source/SyntheticMangaSource.class")
            assertNotNull(entry)
            zip.getInputStream(entry).readBytes()
        }
        val ascii = String(classEntryBytes, Charsets.ISO_8859_1)
        assertTrue(ascii.contains("xyz/nulldev/androidcompat/replace/java/text/SimpleDateFormat"))
    }

    @Test
    fun `bytecode editor rewrites File createTempFile calls and MihonEngine transforms prebuilt jar extensions`() = runBlocking {
        val compatRoot = tempDir.resolve("compat-temp").toFile()
        MihonEngine.initialize(compatRoot)

        val pkgName = "test.synthetic.tempprobe"
        val classInternal = "test/synthetic/tempprobe/TempProbeSource"
        val cw = ClassWriter(ClassWriter.COMPUTE_FRAMES or ClassWriter.COMPUTE_MAXS)
        cw.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, classInternal, null, "eu/kanade/tachiyomi/source/online/HttpSource", null)

        cw.visitMethod(Opcodes.ACC_PUBLIC, "<init>", "()V", null, null).apply {
            visitCode()
            visitVarInsn(Opcodes.ALOAD, 0)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "eu/kanade/tachiyomi/source/online/HttpSource", "<init>", "()V", false)
            visitInsn(Opcodes.RETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        for ((name, value) in listOf("getName" to "TempProbe", "getLang" to "en", "getBaseUrl" to "http://127.0.0.1")) {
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
            visitTypeInsn(Opcodes.NEW, "java/io/File")
            visitInsn(Opcodes.DUP)
            visitLdcInsn(compatRoot.resolve("ext-cache").apply { mkdirs() }.absolutePath)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "java/io/File", "<init>", "(Ljava/lang/String;)V", false)
            visitVarInsn(Opcodes.ASTORE, 1)

            visitLdcInsn("filters")
            visitLdcInsn(".tmp")
            visitVarInsn(Opcodes.ALOAD, 1)
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/io/File", "createTempFile", "(Ljava/lang/String;Ljava/lang/String;Ljava/io/File;)Ljava/io/File;", false)
            visitVarInsn(Opcodes.ASTORE, 2)

            visitVarInsn(Opcodes.ALOAD, 2)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "delete", "()Z", false)
            visitInsn(Opcodes.POP)

            visitTypeInsn(Opcodes.NEW, "eu/kanade/tachiyomi/source/model/FilterList")
            visitInsn(Opcodes.DUP)
            visitTypeInsn(Opcodes.NEW, "eu/kanade/tachiyomi/source/model/Filter\$Header")
            visitInsn(Opcodes.DUP)
            visitVarInsn(Opcodes.ALOAD, 2)
            visitMethodInsn(Opcodes.INVOKEVIRTUAL, "java/io/File", "getName", "()Ljava/lang/String;", false)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "eu/kanade/tachiyomi/source/model/Filter\$Header", "<init>", "(Ljava/lang/String;)V", false)
            visitMethodInsn(Opcodes.INVOKESTATIC, "java/util/Collections", "singletonList", "(Ljava/lang/Object;)Ljava/util/List;", false)
            visitMethodInsn(Opcodes.INVOKESPECIAL, "eu/kanade/tachiyomi/source/model/FilterList", "<init>", "(Ljava/util/List;)V", false)
            visitInsn(Opcodes.ARETURN)
            visitMaxs(0, 0)
            visitEnd()
        }
        cw.visitEnd()

        val sourceJar = tempDir.resolve("prebuilt-temp-ext.jar").toFile()
        val manifestXml = """
            <?xml version="1.0" encoding="utf-8"?>
            <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                package="$pkgName"
                android:versionCode="1"
                android:versionName="1.0">
                <application android:label="Temp Probe Extension">
                    <meta-data android:name="tachiyomi.extension.class" android:value="test.synthetic.tempprobe.TempProbeSource" />
                </application>
            </manifest>
        """.trimIndent()
        ZipOutputStream(sourceJar.outputStream().buffered()).use { zos ->
            zos.putNextEntry(ZipEntry("$classInternal.class"))
            zos.write(cw.toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
            zos.write(manifestXml.toByteArray(Charsets.UTF_8))
            zos.closeEntry()
        }

        val dto = MihonEngine.loadExtension(sourceJar)
        val filters = MihonEngine.getFilters(dto.sources.first().id)
        assertTrue(filters.single().name.startsWith("filters"))

        // Source JAR remains untransformed while compatTranslatedDir holds the rewritten copy
        val transformedJar = compatRoot.resolve("translated-jars/$pkgName/$pkgName.jar")
        assertTrue(transformedJar.isFile)
        java.util.zip.ZipFile(transformedJar).use { zip ->
            assertNotNull(zip.getEntry("META-INF/mihoncompat.version"))
            val entryBytes = zip.getInputStream(zip.getEntry("$classInternal.class")).readBytes()
            val node = ClassNode()
            ClassReader(entryBytes).accept(node, 0)
            val filterCalls = node.methods.first { it.name == "getFilterList" }
                .instructions.toArray().filterIsInstance<MethodInsnNode>()
            assertTrue(filterCalls.any { it.owner == "xyz/nulldev/androidcompat/replace/java/io/TempFileCompat" && it.name == "createTempFile" })
            assertTrue(filterCalls.none { it.owner == "java/io/File" && it.name == "createTempFile" })
        }
    }

    @Test
    fun `loads jar extension handles MockWebServer catalog chapters pages images filters prefs and challenge solve`() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            var challengeSolvedCount = 0

            MihonEngine.initialize(
                compatRootDir = tempDir.resolve("compat").toFile(),
                cloudflareBridge = { _, host, _ ->
                    challengeSolvedCount++
                    ChallengeSolveResult(
                        cookies = listOf(
                            MihonCookieDto(
                                name = "cf_clearance",
                                value = "verified-token",
                                domain = host,
                                hostOnly = true,
                            ),
                        ),
                        userAgent = "TestCompatAgent/1.0",
                    )
                },
            )

            // Queue responses for popular, search, challenge -> details, chapters, pages, image
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        <html><body>
                          <div class="card"><a href="/manga/1" title="Sample Manga"><img src="/thumb1.png"/></a></div>
                          <a class="next" href="/popular/2">Next</a>
                        </body></html>
                        """.trimIndent(),
                    )
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        <html><body>
                          <div class="card"><a href="/manga/2" title="Filtered Result"><img src="/thumb2.png"/></a></div>
                        </body></html>
                        """.trimIndent(),
                    )
                    .build(),
            )
            // Simulate challenge gate before details
            server.enqueue(
                MockResponse.Builder()
                    .code(403)
                    .addHeader("Server", "cloudflare")
                    .body("Challenge required")
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        <html><body>
                          <h1 class="title">Sample Manga</h1>
                          <div class="author">Author Name</div>
                          <div class="desc">Synopsis line</div>
                        </body></html>
                        """.trimIndent(),
                    )
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        <html><body>
                          <ul class="chapters">
                            <li><a href="/chapter/10" data-date="2025-01-15">Chapter 10</a></li>
                          </ul>
                        </body></html>
                        """.trimIndent(),
                    )
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        <html><body>
                          <div class="pages"><img data-src="$baseUrl/page/1.png"/></div>
                        </body></html>
                        """.trimIndent(),
                    )
                    .build(),
            )
            val pngStub = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .addHeader("Content-Type", "image/png")
                    .body(okio.Buffer().write(pngStub))
                    .build(),
            )

            val jarFile = createSampleSourceJar(
                pkgName = "test.synthetic.source",
                sourceClassFqcn = "test.synthetic.source.SyntheticMangaSource",
                includeManifest = true,
            )

            val extDto = MihonEngine.loadExtension(jarFile)
            assertEquals("test.synthetic.source", extDto.pkgName)
            assertEquals(1, extDto.sources.size)
            val source = extDto.sources.first()
            assertTrue(source.isConfigurable)

            // Configure baseUrl via ConfigurableSource preferences
            val prefs = MihonEngine.getPreferences(source.id)
            assertEquals("base_url_override", prefs.firstOrNull()?.key)
            assertTrue(MihonEngine.setPreference(source.id, "base_url_override", MihonProtocolSerializer.encode(baseUrl)))

            // Filters check
            val filters = MihonEngine.getFilters(source.id)
            assertTrue(filters.any { it.type == "text" && it.name == "Author" })

            // Popular
            val popular = MihonEngine.getPopularManga(source.id, 1)
            assertTrue(popular.hasNextPage)
            assertEquals(1, popular.mangas.size)
            assertEquals("Sample Manga", popular.mangas.first().title)

            // Search with filter
            val searchFilters = listOf(MihonFilterDto(index = 0, type = "text", name = "Author", stateString = "A"))
            val search = MihonEngine.getSearchManga(source.id, "filtered", 1, searchFilters)
            assertFalse(search.hasNextPage)
            assertEquals("Filtered Result", search.mangas.first().title)

            // Manga details + Chapter list concurrently (triggers 403 -> CloudflareInterceptor -> bridge -> cookie retry -> 200,
            // while per-manga mutex serializes concurrent getMangaUpdate calls cleanly)
            val mangaStub = popular.mangas.first()
            assertTrue(mangaStub.memoJson.contains("seriesSlug"))
            val (details, chapters) = coroutineScope {
                val detailsCall = async { MihonEngine.getMangaDetails(source.id, mangaStub) }
                val chapterCall = async { MihonEngine.getChapterList(source.id, mangaStub) }
                detailsCall.await() to chapterCall.await()
            }
            assertEquals(1, challengeSolvedCount)
            assertEquals("Author Name", details.author)
            assertEquals("Synopsis line", details.description)
            assertEquals(1, chapters.size)
            assertTrue(chapters.first().memoJson.contains("mangaSlug"))
            assertEquals("Chapter 10", chapters.first().name)
            assertTrue(chapters.first().dateUpload > 0L)

            // Pages & image bytes
            val pages = MihonEngine.getPageList(source.id, chapters.first())
            assertEquals(1, pages.size)
            assertEquals("$baseUrl/page/1.png", pages.first().imageUrl)

            val img = MihonEngine.fetchImage(source.id, pages.first().imageUrl!!)
            assertEquals("image/png", img.contentType)
            assertEquals(pngStub.toList(), Base64.getDecoder().decode(img.base64Data).toList())

            // ClassLoader cleanup releases file handle
            assertTrue(MihonEngine.unloadExtension(extDto.pkgName))
            assertTrue(Files.deleteIfExists(jarFile.toPath()))
        } finally {
            server.close()
        }
    }

    private fun createSampleSourceJar(
        pkgName: String,
        sourceClassFqcn: String,
        includeManifest: Boolean,
    ): File {
        val jarFile = tempDir.resolve("synthetic-ext-${System.nanoTime()}.jar").toFile()
        val classPrefix = sourceClassFqcn.replace('.', '/')
        val outerPath = "$classPrefix.class"
        val classLoader = Thread.currentThread().contextClassLoader
        val outerBytes = classLoader.getResourceAsStream(outerPath)?.use { it.readBytes() }
            ?: error("Missing compiled test class $outerPath on test classpath")

        ZipOutputStream(jarFile.outputStream().buffered()).use { zos ->
            listOf(outerPath, "$classPrefix\$AuthorFilter.class", "$classPrefix\$preferences\$2.class").forEach { entryName ->
                val bytes = classLoader.getResourceAsStream(entryName)?.use { it.readBytes() }
                if (bytes != null) {
                    zos.putNextEntry(ZipEntry(entryName))
                    zos.write(bytes)
                    zos.closeEntry()
                }
            }
            // Also sweep any anonymous synthetic nested classes generated for delegates/lambdas
            val pkgDirUrl = classLoader.getResource(pkgName.replace('.', '/'))
            if (pkgDirUrl != null && pkgDirUrl.protocol == "file") {
                File(pkgDirUrl.toURI()).listFiles()?.forEach { f ->
                    if (f.name.startsWith("${sourceClassFqcn.substringAfterLast('.')}$") && f.extension == "class") {
                        val rel = "${pkgName.replace('.', '/')}/${f.name}"
                        if (rel != "$classPrefix\$AuthorFilter.class" && rel != "$classPrefix\$preferences\$2.class") {
                            zos.putNextEntry(ZipEntry(rel))
                            zos.write(f.readBytes())
                            zos.closeEntry()
                        }
                    }
                }
            }

            if (includeManifest) {
                val manifestXml = """
                    <?xml version="1.0" encoding="utf-8"?>
                    <manifest xmlns:android="http://schemas.android.com/apk/res/android"
                        package="$pkgName"
                        android:versionCode="1"
                        android:versionName="1.0">
                        <application android:label="Synthetic Test Extension">
                            <meta-data android:name="tachiyomi.extension.class" android:value=".$sourceClassFqcn" />
                        </application>
                    </manifest>
                """.trimIndent().replace(".$sourceClassFqcn", sourceClassFqcn)
                zos.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zos.write(manifestXml.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return jarFile
    }
}
