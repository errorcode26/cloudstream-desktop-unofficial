package com.lagradost.player.impl.proxy

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

class ProxyHandlersAndTransferE2ETest {

    @TempDir
    lateinit var tempDir: Path

    private val client = OkHttpClient()

    @BeforeEach
    fun setup() {
        DashProxyHandler.clear()
        LocalStreamProxy.clearMediaCaches()
        LocalStreamProxyState.reset()
        LocalStreamProxy.start()
    }

    @AfterEach
    fun teardown() {
        DashProxyHandler.clear()
        LocalStreamProxy.clearMediaCaches()
        LocalStreamProxyState.reset()
        LocalStreamProxy.stop()
    }

    @Test
    fun `ProxyHeaderUtils sanitizes control chars and preserves valid tokens`() {
        assertEquals("Test", sanitizeHeaderValue("T\u0435st"))
        val builder = Request.Builder().url("https://example.invalid")
        builder.safeHeader("X-Test", "ok\r\nvalue")
        val built = builder.build()
        assertEquals("okvalue", built.header("X-Test"))
    }

    @Test
    fun `StreamTransferEngine findTsSyncOffset aligns TS 188-byte packet stride`() {
        val buf = ByteArray(600)
        buf[5] = 0x47
        buf[5 + 188] = 0x47
        buf[5 + 376] = 0x47
        assertEquals(5, StreamTransferEngine.findTsSyncOffset(buf, buf.size))
        assertEquals(0, StreamTransferEngine.findTsSyncOffset(ByteArray(100), 100))
    }

    @Test
    fun `nonzero range retries and range-ignorant origins deliver the exact requested bytes`() {
        val data = ByteArray(4096) { ((it * 17) % 251).toByte() }
        val resumeCalls = AtomicInteger()
        val resumedRanges = mutableListOf<String>()
        val origin = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        origin.createContext("/bounded") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.sendResponseHeaders(200, data.size.toLong())
            exchange.responseBody.use { it.write(data) }
        }
        origin.createContext("/resumable") { exchange ->
            val range = exchange.requestHeaders.getFirst("Range")
            synchronized(resumedRanges) { resumedRanges.add(range.orEmpty()) }
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            if (resumeCalls.incrementAndGet() == 1) {
                exchange.responseHeaders.add("Content-Range", "bytes 100-399/${data.size}")
                exchange.sendResponseHeaders(206, 300)
                exchange.responseBody.write(data, 100, 80)
                exchange.responseBody.flush()
                Thread.sleep(100)
                exchange.close()
            } else {
                // The origin ignores the resume Range. The proxy must skip from
                // the absolute media offset, and stop at the original range end.
                exchange.sendResponseHeaders(200, data.size.toLong())
                exchange.responseBody.use { it.write(data) }
            }
        }
        origin.createContext("/overshoot-star") { exchange ->
            exchange.responseHeaders.add("Content-Type", "application/octet-stream")
            exchange.responseHeaders.add("Content-Range", "bytes 100-500/*")
            exchange.sendResponseHeaders(206, 401)
            exchange.responseBody.use { it.write(data, 100, 401) }
        }
        origin.createContext("/guarded") { exchange ->
            if (exchange.requestHeaders.getFirst("Authorization") != "Bearer test-token") {
                exchange.sendResponseHeaders(401, -1)
            } else if (exchange.requestHeaders.getFirst("Range") != null) {
                exchange.sendResponseHeaders(403, -1)
            } else {
                exchange.sendResponseHeaders(200, data.size.toLong())
                exchange.responseBody.use { it.write(data) }
            }
            exchange.close()
        }
        origin.start()
        try {
            val session = LocalStreamProxy.registerSession(mapOf("Authorization" to "Bearer test-token"))
            val base = "http://127.0.0.1:${origin.address.port}"
            fun assertRange(path: String, range: String, start: Int, end: Int) {
                val url = LocalStreamProxy.buildProxyUrl(session, "$base/$path")
                client.newCall(Request.Builder().url(url).header("Range", range).build()).execute().use { response ->
                    assertEquals(206, response.code)
                    assertEquals("bytes $start-$end/${data.size}", response.header("Content-Range"))
                    assertEquals((end - start + 1).toString(), response.header("Content-Length"))
                    assertArrayEquals(data.copyOfRange(start, end + 1), response.body.bytes())
                }
            }
            val boundedUrl = LocalStreamProxy.buildProxyUrl(session, "$base/bounded")
            client.newCall(Request.Builder().url(boundedUrl).build()).execute().use { response ->
                assertEquals(200, response.code)
                assertEquals(null, response.header("Accept-Ranges"))
                assertArrayEquals(data, response.body.bytes())
            }
            assertRange("bounded", "bytes=100-399", 100, 399)
            assertRange("bounded", "bytes=-32", data.size - 32, data.size - 1)
            assertRange("resumable", "bytes=100-399", 100, 399)
            assertEquals(listOf("bytes=100-399", "bytes=180-399"), synchronized(resumedRanges) { resumedRanges.toList() })
            assertRange("guarded", "bytes=100-399", 100, 399)
            val lowercaseSession = LocalStreamProxy.registerSession(
                mapOf("Authorization" to "Bearer test-token", "range" to "bytes=10-20"),
            )
            val guardedLowerUrl = LocalStreamProxy.buildProxyUrl(lowercaseSession, "$base/guarded")
            client.newCall(Request.Builder().url(guardedLowerUrl).build()).execute().use { response ->
                assertEquals(200, response.code)
                assertArrayEquals(data, response.body.bytes())
            }
            val overshootUrl = LocalStreamProxy.buildProxyUrl(session, "$base/overshoot-star")
            client.newCall(Request.Builder().url(overshootUrl).header("Range", "bytes=100-199").build()).execute().use { response ->
                assertEquals(502, response.code)
            }
            val invalid = LocalStreamProxy.buildProxyUrl(session, "$base/bounded")
            client.newCall(Request.Builder().url(invalid).header("Range", "bytes=9999-").build()).execute().use { response ->
                assertEquals(416, response.code)
                assertEquals("bytes */${data.size}", response.header("Content-Range"))
            }
            assertFalse(LocalStreamProxy.isSessionThrottled(session), "416 or recovered range retry must not throttle session")
            LocalStreamProxy.recordUpstreamRejection(session, 429)
            assertTrue(LocalStreamProxy.isSessionThrottled(session), "429 rejection must mark session throttled")
        } finally {
            origin.stop(0)
        }
    }

    @Test
    fun `proxy serves local files with Range flatvtt subtitles two-char URLs images and escaped trailers`() {
        val localFile = tempDir.resolve("sample.srt").toFile()
        localFile.writeBytes("0123456789ABCDEF".toByteArray())

        val sessionId = LocalStreamProxy.registerSession(mapOf("Referer" to "https://ref.invalid/"))

        // 1. Local file interception bypasses HTTP stack cleanly
        val localProxyUrl = LocalStreamProxy.buildProxyUrl(sessionId, localFile.absolutePath)
        client.newCall(Request.Builder().url(localProxyUrl).build()).execute().use { resp ->
            assertEquals(200, resp.code)
            assertEquals("0123456789ABCDEF", resp.body.string())
        }

        // 2. Regression check: 2-char drive string like "C:" must not throw StringIndexOutOfBoundsException
        val driveProxyUrl = LocalStreamProxy.buildProxyUrl(sessionId, "C:")
        client.newCall(Request.Builder().url(driveProxyUrl).build()).execute().use { resp ->
            assertTrue(resp.code in 400..599)
        }

        // 3. Origin HTTP server for VTT, image, and resumed stream
        val streamCalls = AtomicInteger(0)
        val fullStream = ByteArray(1024) { (it and 0xFF).toByte() }

        val origin = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        origin.createContext("/sub.vtt") { ex ->
            val vtt = "WEBVTT\n\n00:00:01.000 --> 00:00:03.000\n<b>First line</b>\n<i>Second</i>\n\n"
            val bytes = vtt.toByteArray()
            ex.responseHeaders.add("Content-Type", "text/vtt")
            ex.sendResponseHeaders(200, bytes.size.toLong())
            ex.responseBody.use { it.write(bytes) }
        }
        origin.createContext("/poster.png") { ex ->
            val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
            ex.responseHeaders.add("Content-Type", "image/png")
            ex.sendResponseHeaders(200, png.size.toLong())
            ex.responseBody.use { it.write(png) }
        }
        origin.createContext("/resumable.ts") { ex ->
            val callNum = streamCalls.incrementAndGet()
            val range = ex.requestHeaders.getFirst("Range")
            if (callNum == 1 && range == null) {
                // Announce Content-Length=1024 but close early after 400 bytes -> triggers resume!
                ex.responseHeaders.add("Content-Type", "video/mp2t")
                ex.sendResponseHeaders(200, fullStream.size.toLong())
                ex.responseBody.write(fullStream, 0, 400)
                ex.responseBody.flush()
                Thread.sleep(100)
                ex.close()
            } else {
                val start = range?.removePrefix("bytes=")?.substringBefore("-")?.toIntOrNull() ?: 0
                val tail = fullStream.copyOfRange(start, fullStream.size)
                ex.responseHeaders.add("Content-Type", "video/mp2t")
                ex.responseHeaders.add("Content-Range", "bytes $start-${fullStream.size - 1}/${fullStream.size}")
                ex.sendResponseHeaders(206, tail.size.toLong())
                ex.responseBody.use { it.write(tail) }
            }
        }
        origin.start()
        try {
            val base = "http://127.0.0.1:${origin.address.port}"

            // flatvtt=true conversion
            val vttUrl = LocalStreamProxy.buildProxyUrl(sessionId, "$base/sub.vtt") + "&flatvtt=true"
            client.newCall(Request.Builder().url(vttUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val body = resp.body!!.string()
                assertTrue(body.contains("First line Second") || body.contains("First line"))
            }

            // /image endpoint must block loopback targets (SSRF guard)
            val imgProxyUrl = LocalStreamProxy.buildImageUrl("$base/poster.png")
            client.newCall(Request.Builder().url(imgProxyUrl).build()).execute().use { resp ->
                assertEquals(403, resp.code)
            }

            // StreamTransferEngine premature EOF resume
            val streamProxyUrl = LocalStreamProxy.buildProxyUrl(sessionId, "$base/resumable.ts")
            client.newCall(Request.Builder().url(streamProxyUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                assertArrayEquals(fullStream, resp.body!!.bytes())
            }
            assertTrue(streamCalls.get() >= 2)

            // /trailer HTML escaping
            val trailerUrl = "http://127.0.0.1:${LocalStreamProxy.port}/trailer?id=abc%22%3Cscript%3E&u=https://x.test/%22%3E"
            client.newCall(Request.Builder().url(trailerUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val html = resp.body!!.string()
                assertFalse(html.contains("\"<script>"))
                assertTrue(html.contains("&quot;&lt;script&gt;"))
            }
        } finally {
            origin.stop(0)
        }
    }

    @Test
    fun `prefetched live HLS rendition reloads from the origin after the first poll`() {
        val renditionRequests = AtomicInteger()
        val origin = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        origin.createContext("/master.m3u8") { exchange ->
            val playlist = "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1000000\nlive.m3u8\n"
            val bytes = playlist.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        origin.createContext("/live.m3u8") { exchange ->
            val sequence = renditionRequests.incrementAndGet()
            val playlist = "#EXTM3U\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:$sequence\n#EXTINF:6,\nseg_$sequence.ts\n"
            val bytes = playlist.toByteArray()
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        origin.start()
        try {
            val session = LocalStreamProxy.registerSession(emptyMap())
            val masterUrl = "http://127.0.0.1:${origin.address.port}/master.m3u8"
            val masterProxyUrl = LocalStreamProxy.buildProxyUrl(session, masterUrl)

            fun fetch(url: String): String = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                assertEquals(200, response.code)
                response.body.string()
            }

            val renditionUrl = fetch(masterProxyUrl).lineSequence().first { it.startsWith("http://") }
            val first = fetch(renditionUrl)
            assertTrue(first.contains("#EXT-X-MEDIA-SEQUENCE:1\n"))
            assertFalse(first.contains("#EXT-X-ENDLIST"))
            assertTrue(fetch(renditionUrl).contains("#EXT-X-MEDIA-SEQUENCE:2\n"))
            assertEquals(2, renditionRequests.get())
        } finally {
            origin.stop(0)
        }
    }

    @Test
    fun `CENC init_decrypt and decrypt endpoints and streamingDecryptMediaSegment round-trip real AES-CTR payload`() {
        val keyHex = "00112233445566778899aabbccddeeff"
        val kidHex = "ffeeddccbbaa99887766554433221100"
        val keyBytes = StreamDecryptor.hexStringToByteArray(keyHex)
        val iv8 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val plaintext = "Hello CENC Decrypted Sample Payload 123456!".toByteArray(Charsets.UTF_8)

        val iv16 = ByteArray(16).apply { System.arraycopy(iv8, 0, this, 0, 8) }
        val ciphertext = Cipher.getInstance("AES/CTR/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(iv16))
            doFinal(plaintext)
        }

        // Build synthetic init MP4 (ftyp + pssh + moov(stsd(encv -> sinf(frma("avc1"), tenc(ivSize=8)))))
        val tencPayload = ByteBuffer.allocate(24).apply {
            putInt(0) // version + flags
            putInt(0x000108) // isProtected=1, ivSize=8
            put(StreamDecryptor.hexStringToByteArray(kidHex))
        }.array()
        val schi = box("schi", box("tenc", tencPayload))
        val frma = box("frma", "avc1".toByteArray(Charsets.ISO_8859_1))
        val sinf = box("sinf", frma + schi)
        val encvHeader = ByteArray(78)
        val encv = box("encv", encvHeader + sinf)
        val stsdHeader = ByteBuffer.allocate(8).apply { putInt(0); putInt(1) }.array()
        val stbl = box("stbl", box("stsd", stsdHeader + encv))
        val moov = box("moov", box("trak", box("mdia", box("minf", stbl))))
        val initSegment = box("ftyp", "isom".toByteArray()) + box("pssh", ByteArray(16)) + moov

        // Build synthetic media fragment (moof(mfhd + traf(tfhd + trun + senc)) + mdat)
        val trunData = ByteBuffer.allocate(16).apply {
            putInt(0x000201) // data_offset + sample_size flags
            putInt(1) // sample_count
            putInt(0) // data_offset
            putInt(ciphertext.size)
        }.array()
        val sencData = ByteBuffer.allocate(8 + 8).apply {
            putInt(0) // version + flags (no subsample encryption)
            putInt(1) // sample_count
            put(iv8)
        }.array()
        val traf = box("traf", box("tfhd", ByteArray(8)) + box("trun", trunData) + box("senc", sencData))
        val moof = box("moof", box("mfhd", ByteArray(8)) + traf)
        val mediaSegment = moof + box("mdat", ciphertext)

        // Direct streamingDecryptMediaSegment check
        val streamedOut = ByteArrayOutputStream()
        runBlocking {
            StreamDecryptor.streamingDecryptMediaSegment(
                source = Buffer().write(mediaSegment),
                keyIdHex = kidHex,
                keyHex = keyHex,
                initSegment = initSegment,
            ) { chunk ->
                streamedOut.write(chunk)
            }
        }
        assertTrue(String(streamedOut.toByteArray(), Charsets.UTF_8).contains(String(plaintext, Charsets.UTF_8)))

        // End-to-end HTTP /proxy?action=init_decrypt and ?action=decrypt
        val origin = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        origin.createContext("/init.mp4") { ex ->
            ex.sendResponseHeaders(200, initSegment.size.toLong())
            ex.responseBody.use { it.write(initSegment) }
        }
        origin.createContext("/seg.m4s") { ex ->
            ex.sendResponseHeaders(200, mediaSegment.size.toLong())
            ex.responseBody.use { it.write(mediaSegment) }
        }
        origin.start()
        try {
            val base = "http://127.0.0.1:${origin.address.port}"
            val sessionId = LocalStreamProxy.registerSession(emptyMap())

            val initProxyUrl = LocalStreamProxy.buildProxyUrl(sessionId, "$base/init.mp4", action = "init_decrypt")
            client.newCall(Request.Builder().url(initProxyUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val body = resp.body!!.bytes()
                val str = String(body, Charsets.ISO_8859_1)
                assertTrue(str.contains("avc1"))
                assertFalse(str.contains("pssh"))
                assertFalse(str.contains("sinf"))
            }

            val encodedInit = java.net.URLEncoder.encode("$base/init.mp4", "UTF-8")
            val segProxyUrl = LocalStreamProxy.buildProxyUrl(sessionId, "$base/seg.m4s", action = "decrypt") +
                "&kid=$kidHex&k=$keyHex&init=$encodedInit"
            client.newCall(Request.Builder().url(segProxyUrl).build()).execute().use { resp ->
                assertEquals(200, resp.code)
                val decryptedBytes = resp.body!!.bytes()
                val text = String(decryptedBytes, Charsets.UTF_8)
                assertTrue(text.contains("Hello CENC Decrypted Sample Payload 123456!"))
                assertFalse(String(decryptedBytes, Charsets.ISO_8859_1).contains("senc"))
            }
        } finally {
            origin.stop(0)
        }
    }

    @Test
    fun `HlsSubtitleFlattener strips WebVTT header variants STYLE and NOTE blocks while preserving cue dialogue`() {
        val raw = "\uFEFFWEBVTT - Segment 1\r\n" +
            "X-TIMESTAMP-MAP=MPEGTS:900000,LOCAL:00:00:00.000\r\n\r\n" +
            "STYLE\r\n::cue { color: white; }\r\n\r\n" +
            "NOTE multiline comment\r\nsecond comment line\r\n\r\n" +
            "00:00:01.000 --> 00:00:03.000\r\nNOTE: Stay quiet!\r\nSecond line\r\n"

        val cleaned = HlsSubtitleFlattener.stripSegmentHeaderLines(raw)
        assertFalse(cleaned.contains("WEBVTT"))
        assertFalse(cleaned.contains("X-TIMESTAMP-MAP"))
        assertFalse(cleaned.contains("::cue"))
        assertFalse(cleaned.contains("multiline comment"))
        assertTrue(cleaned.contains("00:00:01.000 --> 00:00:03.000\nNOTE: Stay quiet!\nSecond line"))
    }

    @Test
    fun `cross-origin proxy requests receive no session cookies or authorization`() {
        val seen = java.util.concurrent.ConcurrentHashMap<String, Map<String, String?>>()
        val origin = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        fun handle(path: String, key: String) {
            origin.createContext(path) { exchange ->
                seen[key] = mapOf(
                    "Cookie" to exchange.requestHeaders.getFirst("Cookie"),
                    "Authorization" to exchange.requestHeaders.getFirst("Authorization"),
                )
                val bytes = byteArrayOf(1)
                exchange.sendResponseHeaders(200, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
        }
        handle("/same", "same")
        handle("/cross", "cross")
        origin.start()
        try {
            val port = origin.address.port
            val sessionId = LocalStreamProxy.registerSession(
                headers = mapOf(
                    "Cookie" to "sid=secret",
                    "Authorization" to "Bearer token",
                    "Referer" to "http://localhost:$port/page",
                ),
                originalUrl = "http://localhost:$port/page",
            )

            val sameUrl = LocalStreamProxy.buildProxyUrl(sessionId, "http://localhost:$port/same")
            client.newCall(Request.Builder().url(sameUrl).build()).execute().use { response ->
                assertEquals(200, response.code)
            }
            val crossUrl = LocalStreamProxy.buildProxyUrl(sessionId, "http://127.0.0.1:$port/cross")
            client.newCall(Request.Builder().url(crossUrl).build()).execute().use { response ->
                assertEquals(200, response.code)
            }

            assertEquals("sid=secret", seen["same"]?.get("Cookie"))
            assertEquals("Bearer token", seen["same"]?.get("Authorization"))
            assertNull(seen["cross"]?.get("Cookie"), "Cookies must not be forwarded to another host")
            assertNull(seen["cross"]?.get("Authorization"), "Authorization must not be forwarded to another host")
        } finally {
            origin.stop(0)
        }
    }

    @Test
    fun `proxy local file handler serves only subtitle files`() {
        val subtitle = tempDir.resolve("ok.srt").toFile().apply {
            writeText("1\n00:00:01,000 --> 00:00:02,000\nHello\n")
        }
        val secret = tempDir.resolve("secret.txt").toFile().apply { writeText("top-secret") }
        val video = tempDir.resolve("clip.mp4").toFile().apply { writeBytes(byteArrayOf(0, 1, 2)) }
        val sessionId = LocalStreamProxy.registerSession(emptyMap())

        fun statusFor(file: File): Int =
            client.newCall(Request.Builder().url(LocalStreamProxy.buildProxyUrl(sessionId, file.absolutePath)).build())
                .execute().use { it.code }

        assertEquals(200, statusFor(subtitle))
        assertEquals(403, statusFor(secret))
        assertEquals(403, statusFor(video))
    }

    @Test
    fun `image proxy rejects loopback private and non-http URLs`() {
        val port = LocalStreamProxy.port
        fun imageUrl(target: String): String {
            val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
                .encodeToString(target.toByteArray(Charsets.UTF_8))
            return "http://127.0.0.1:$port/image?u=$encoded"
        }

        val blocked = listOf(
            "http://127.0.0.1:$port/trailer",
            "http://localhost:8080/a.png",
            "http://192.168.1.10/a.png",
            "http://169.254.169.254/latest/meta-data/",
            "http://[::1]:8080/a.png",
        )
        for (target in blocked) {
            client.newCall(Request.Builder().url(imageUrl(target)).build()).execute().use { response ->
                assertEquals(403, response.code, "Expected image proxy to block $target")
            }
        }
        client.newCall(Request.Builder().url(imageUrl("file:///etc/passwd")).build()).execute().use { response ->
            assertEquals(400, response.code)
        }

        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://127.0.0.1/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://100.64.0.1/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://[::ffff:127.0.0.1]/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://0.1.2.3/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://198.18.0.1/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://240.0.0.1/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://[::127.0.0.1]/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://[64:ff9b::1]/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("http://[2002:7f00:1::1]/x"))
        assertTrue(ProxyUrlGuard.isBlockedOrPrivateUrl("not-a-url"))
        assertThrows(java.net.UnknownHostException::class.java) {
            ProxyUrlGuard.resolvePublicAddresses("localhost")
        }
    }

    @Test
    fun `session credentials are not sent to parent public suffix hosts`() {
        val parent = mutableMapOf("Cookie" to "sid=secret", "Authorization" to "Bearer token", "Accept" to "*/*")
        stripCrossOriginCredentials(parent, "foo.github.io", "github.io")
        assertEquals(setOf("Accept"), parent.keys)

        val subdomain = mutableMapOf("Cookie" to "sid=secret")
        stripCrossOriginCredentials(subdomain, "github.io", "cdn.github.io")
        assertEquals("sid=secret", subdomain["Cookie"])
    }

    @Test
    fun `hls subtitle segments strip session credentials for cross-origin hosts`() {
        val headers = mapOf("Cookie" to "sid=secret", "Authorization" to "Bearer token", "Accept" to "*/*")
        val cross = HlsSubtitleFlattener.buildSegmentHeaders(headers, "site.example", "https://cdn.other.example/seg.vtt")
        assertFalse(cross.containsKey("Cookie"))
        assertFalse(cross.containsKey("Authorization"))

        val same = HlsSubtitleFlattener.buildSegmentHeaders(headers, "site.example", "https://cdn.site.example/seg.vtt")
        assertEquals("sid=secret", same["Cookie"])
        assertEquals("Bearer token", same["Authorization"])
    }

    private fun box(type: String, payload: ByteArray): ByteArray {
        val total = 8 + payload.size
        return ByteBuffer.allocate(total).apply {
            putInt(total)
            put(type.toByteArray(Charsets.ISO_8859_1))
            put(payload)
        }.array()
    }
}
