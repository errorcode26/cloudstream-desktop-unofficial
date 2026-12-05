package com.lagradost.mihon.runtime

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.zip.GZIPOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalSerializationApi::class)
class MihonRepoClientTest {

    @TempDir
    lateinit var tempDir: Path

    @AfterEach
    fun tearDown() {
        MihonEngine.shutdown()
    }

    @Test
    fun `parses gzipped protobuf index repo catalog cleanly`() = runBlocking {
        MihonEngine.initialize(tempDir.resolve("compat").toFile())
        val server = MockWebServer()
        server.start()
        try {
            val store = MihonRepoClient.ProtoExtensionStore(
                name = "Test Proto Repo",
                badgeLabel = "PROTO",
                signingKey = "sha256:abcd",
                contact = MihonRepoClient.ProtoContact(website = "https://example.invalid"),
                extensionList = MihonRepoClient.ProtoExtensionList(
                    extensions = listOf(
                        MihonRepoClient.ProtoExtension(
                            name = "Sample Comic Source",
                            packageName = "com.example.sample",
                            resources = MihonRepoClient.ProtoResources(
                                apkUrl = "https://example.invalid/sample.apk",
                                iconUrl = "https://example.invalid/sample.png",
                                jarUrl = "https://example.invalid/sample.jar",
                            ),
                            extensionLib = "1.5",
                            versionCode = 12L,
                            versionName = "1.5.12",
                            contentWarning = MihonRepoClient.ProtoContentWarning.SAFE,
                            sources = listOf(
                                MihonRepoClient.ProtoSource(
                                    id = 42L,
                                    name = "Sample Source",
                                    language = "en",
                                    homeUrl = "https://example.invalid",
                                ),
                            ),
                        ),
                    ),
                ),
            )
            val protoBytes = Injekt.get<ProtoBuf>().encodeToByteArray(store)
            val gzBytes = ByteArrayOutputStream().use { bos ->
                GZIPOutputStream(bos).use { it.write(protoBytes) }
                bos.toByteArray()
            }
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(Buffer().write(gzBytes))
                    .build(),
            )

            val catalog = MihonRepoClient.fetchCatalog(server.url("/index.pb").toString())
            assertEquals("Test Proto Repo", catalog.name)
            assertEquals(1, catalog.extensions.size)
            assertEquals("com.example.sample", catalog.extensions.first().pkgName)
            assertEquals("https://example.invalid/sample.jar", catalog.extensions.first().jarUrl)
            assertEquals(42L, catalog.extensions.first().sources.first().id)
        } finally {
            server.close()
        }
    }

    @Test
    fun `parses legacy index min json repo catalog cleanly`() = runBlocking {
        MihonEngine.initialize(tempDir.resolve("compat").toFile())
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body(
                        """
                        [
                          {
                            "name": "Ext: Legacy Sample",
                            "pkg": "com.example.legacy",
                            "apk": "legacy-v1.apk",
                            "lang": "en",
                            "version": "1.4.2",
                            "code": 2,
                            "nsfw": 0,
                            "sources": [
                              { "id": 99, "lang": "en", "name": "Legacy", "baseUrl": "https://legacy.invalid" }
                            ]
                          }
                        ]
                        """.trimIndent(),
                    )
                    .build(),
            )
            server.enqueue(
                MockResponse.Builder()
                    .code(200)
                    .body("""{"meta":{"name":"Legacy Repo","shortName":"LEG","website":"https://legacy.invalid"}}""")
                    .build(),
            )

            val catalog = MihonRepoClient.fetchCatalog(server.url("/index.min.json").toString())
            assertEquals("Legacy Repo", catalog.name)
            assertEquals(1, catalog.extensions.size)
            val ext = catalog.extensions.first()
            assertEquals("com.example.legacy", ext.pkgName)
            assertTrue(ext.apkUrl.endsWith("/apk/legacy-v1.apk"))
            assertEquals(99L, ext.sources.first().id)
        } finally {
            server.close()
        }
    }
}
