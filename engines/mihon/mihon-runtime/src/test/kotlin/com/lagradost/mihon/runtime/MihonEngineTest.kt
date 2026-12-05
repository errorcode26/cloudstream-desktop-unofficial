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
