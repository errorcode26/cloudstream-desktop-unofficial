package com.lagradost.common.net

import org.junit.jupiter.api.Test
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlin.concurrent.thread
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CancelSafeSocketFactoryTest {

    @Test
    fun `connect throws UnknownHostException for unresolved host`() {
        val socket = CancelSafeSocketFactory.createSocket()
        socket.use {
            assertFailsWith<UnknownHostException> {
                it.connect(InetSocketAddress.createUnresolved("nonexistent.invalid", 443), 200)
            }
        }
    }

    @Test
    fun `connect throws IllegalArgumentException for negative timeout`() {
        val socket = CancelSafeSocketFactory.createSocket()
        socket.use {
            assertFailsWith<IllegalArgumentException> {
                it.connect(InetSocketAddress("192.0.2.1", 443), -1)
            }
        }
    }

    @Test
    fun `connect throws SocketTimeoutException when endpoint is unreachable`() {
        val socket = CancelSafeSocketFactory.createSocket()
        socket.use {
            assertFailsWith<SocketTimeoutException> {
                it.connect(InetSocketAddress("192.0.2.1", 443), 150)
            }
        }
    }

    @Test
    fun `concurrent close cancels pending connect cleanly across iterations`() {
        repeat(10) {
            val socket = CancelSafeSocketFactory.createSocket()
            val closer = thread(isDaemon = true) {
                Thread.sleep(40)
                socket.close()
            }
            val ex = assertFailsWith<IOException> {
                socket.connect(InetSocketAddress("192.0.2.1", 443), 5_000)
            }
            assertTrue(
                ex is SocketException || ex is SocketTimeoutException,
                "Unexpected exception type on cancelled connect: ${ex.javaClass.name}: ${ex.message}",
            )
            closer.join(2_000)
            assertTrue(socket.isClosed)
        }
    }

    @Test
    fun `loopback echo and mid-read close complete without errors`() {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            val acceptedReady = java.util.concurrent.CountDownLatch(1)
            var acceptedSocket: java.net.Socket? = null
            val serverThread = thread(isDaemon = true) {
                server.accept().use { client ->
                    acceptedSocket = client
                    val buf = ByteArray(4)
                    val read = client.getInputStream().read(buf)
                    assertEquals(4, read)
                    client.getOutputStream().write(buf)
                    client.getOutputStream().flush()
                    acceptedReady.countDown()
                    Thread.sleep(500)
                }
            }

            CancelSafeSocketFactory.createSocket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", server.localPort), 2_000)
                sock.soTimeout = 3_000
                sock.getOutputStream().write("ping".toByteArray())
                sock.getOutputStream().flush()

                val reply = ByteArray(4)
                val n = sock.getInputStream().read(reply)
                assertEquals(4, n)
                assertEquals("ping", String(reply))

                acceptedReady.await()
                val closer = thread(isDaemon = true) {
                    Thread.sleep(40)
                    sock.close()
                }
                assertFailsWith<IOException> {
                    sock.getInputStream().read()
                }
                closer.join(2_000)
            }
            runCatching { acceptedSocket?.close() }
            serverThread.join(2_000)
        }
    }
}
