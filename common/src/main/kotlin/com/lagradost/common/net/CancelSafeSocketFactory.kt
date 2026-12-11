package com.lagradost.common.net

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.channels.ClosedChannelException
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel
import javax.net.SocketFactory

/**
 * SocketFactory whose sockets perform timed connects via non-blocking [SocketChannel] + [Selector]
 * instead of JDK NioSocketImpl's concurrent `closesocket()` / `WSAPoll()` race.
 *
 * Inside Windows AppContainer (strict handle checking enabled), cancelling or timing out an active
 * `NioSocketImpl.connect` from another thread (e.g. OkHttp `callTimeout` watchdog) otherwise raises
 * `EXCEPTION_INVALID_HANDLE (0xc0000008)` in `ntdll.dll`.
 */
object CancelSafeSocketFactory : SocketFactory() {
    override fun createSocket(): Socket = CancelSafeSocket()

    override fun createSocket(host: String, port: Int): Socket =
        createConnected(InetSocketAddress(host, port), local = null)

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        createConnected(InetSocketAddress(host, port), InetSocketAddress(localHost, localPort))

    override fun createSocket(host: InetAddress, port: Int): Socket =
        createConnected(InetSocketAddress(host, port), local = null)

    override fun createSocket(
        address: InetAddress,
        port: Int,
        localAddress: InetAddress,
        localPort: Int,
    ): Socket = createConnected(InetSocketAddress(address, port), InetSocketAddress(localAddress, localPort))

    private fun createConnected(remote: SocketAddress, local: SocketAddress?): Socket {
        val socket = CancelSafeSocket()
        try {
            if (local != null) {
                socket.bind(local)
            }
            socket.connect(remote)
            return socket
        } catch (t: Throwable) {
            runCatching { socket.close() }
            throw t
        }
    }

    private class CancelSafeSocket : Socket() {
        private val channel: SocketChannel = SocketChannel.open()
        private val closeLock = Any()

        @Volatile
        private var activeSelector: Selector? = null

        @Volatile
        private var isClosedFlag = false

        @Volatile
        private var pendingSoTimeoutMs: Int = 0

        @Volatile
        private var pendingTcpNoDelay: Boolean? = null

        @Volatile
        private var pendingKeepAlive: Boolean? = null

        @Volatile
        private var pendingReuseAddress: Boolean? = null

        @Volatile
        private var pendingReceiveBufferSize: Int? = null

        @Volatile
        private var pendingSendBufferSize: Int? = null

        @Volatile
        private var pendingTrafficClass: Int? = null

        @Volatile
        private var pendingOobInline: Boolean? = null

        private var pendingLingerOn: Boolean? = null
        private var pendingLingerSeconds: Int = 0

        private fun delegate(): Socket = channel.socket()

        override fun bind(bindpoint: SocketAddress?) {
            synchronized(closeLock) {
                if (isClosedFlag) throw SocketException("Socket is closed")
                channel.bind(bindpoint)
            }
        }

        override fun connect(endpoint: SocketAddress) {
            connect(endpoint, 0)
        }

        override fun connect(endpoint: SocketAddress, timeout: Int) {
            require(timeout >= 0) { "connect: timeout can't be negative" }
            if (isClosedFlag) throw SocketException("Socket is closed")
            if (endpoint is InetSocketAddress && endpoint.isUnresolved) {
                throw UnknownHostException(endpoint.hostString)
            }

            try {
                channel.configureBlocking(false)
                val selector = Selector.open()
                activeSelector = selector
                try {
                    if (isClosedFlag) throw SocketException("Socket closed")
                    val connectedNow = channel.connect(endpoint)
                    if (!connectedNow) {
                        val key = channel.register(selector, SelectionKey.OP_CONNECT)
                        val deadlineNs = if (timeout > 0) {
                            System.nanoTime() + timeout.toLong() * 1_000_000L
                        } else {
                            Long.MAX_VALUE
                        }
                        while (!isClosedFlag) {
                            val selectTimeoutMs = if (timeout > 0) {
                                val remainingMs = (deadlineNs - System.nanoTime() + 999_999L) / 1_000_000L
                                if (remainingMs <= 0L) {
                                    throw SocketTimeoutException("Connect timed out")
                                }
                                remainingMs
                            } else {
                                0L
                            }
                            selector.select(selectTimeoutMs)
                            if (isClosedFlag || !channel.isOpen) {
                                throw SocketException("Socket closed")
                            }
                            if (key.isConnectable && channel.finishConnect()) {
                                break
                            }
                        }
                        if (isClosedFlag) throw SocketException("Socket closed")
                    }
                } finally {
                    activeSelector = null
                    runCatching { selector.close() }
                }

                // Selector must be closed before restoring blocking mode so its SelectionKey is deregistered.
                if (isClosedFlag) throw SocketException("Socket closed")
                channel.configureBlocking(true)
                applyPendingSocketOptions()
            } catch (e: ClosedChannelException) {
                runCatching { close() }
                throw SocketException("Socket closed").apply { initCause(e) }
            } catch (t: Throwable) {
                runCatching { close() }
                if (isClosedFlag && t is IOException && t !is SocketTimeoutException) {
                    throw SocketException("Socket closed").apply { initCause(t) }
                }
                throw t
            }
        }

        private fun applyPendingSocketOptions() {
            val sock = delegate()
            if (pendingSoTimeoutMs > 0) sock.soTimeout = pendingSoTimeoutMs
            pendingTcpNoDelay?.let { sock.tcpNoDelay = it }
            pendingKeepAlive?.let { sock.keepAlive = it }
            pendingReuseAddress?.let { sock.reuseAddress = it }
            pendingReceiveBufferSize?.let { sock.receiveBufferSize = it }
            pendingSendBufferSize?.let { sock.sendBufferSize = it }
            pendingTrafficClass?.let { sock.trafficClass = it }
            pendingOobInline?.let { sock.oobInline = it }
            pendingLingerOn?.let { sock.setSoLinger(it, pendingLingerSeconds) }
        }

        override fun close() {
            synchronized(closeLock) {
                if (isClosedFlag) return
                isClosedFlag = true
                activeSelector?.wakeup()
                channel.close()
            }
        }

        override fun getChannel(): SocketChannel = channel
        override fun isClosed(): Boolean = isClosedFlag || !channel.isOpen
        override fun isConnected(): Boolean = channel.isConnected
        override fun isBound(): Boolean = delegate().isBound
        override fun getInetAddress(): InetAddress? = delegate().inetAddress
        override fun getLocalAddress(): InetAddress = delegate().localAddress
        override fun getPort(): Int = delegate().port
        override fun getLocalPort(): Int = delegate().localPort
        override fun getRemoteSocketAddress(): SocketAddress? = delegate().remoteSocketAddress
        override fun getLocalSocketAddress(): SocketAddress? = delegate().localSocketAddress
        override fun getInputStream(): InputStream = delegate().getInputStream()
        override fun getOutputStream(): OutputStream = delegate().getOutputStream()

        override fun setSoTimeout(timeout: Int) {
            pendingSoTimeoutMs = timeout
            if (channel.isConnected) delegate().soTimeout = timeout
        }

        override fun getSoTimeout(): Int = if (channel.isConnected) delegate().soTimeout else pendingSoTimeoutMs

        override fun setTcpNoDelay(on: Boolean) {
            pendingTcpNoDelay = on
            delegate().tcpNoDelay = on
        }

        override fun getTcpNoDelay(): Boolean = delegate().tcpNoDelay

        override fun setKeepAlive(on: Boolean) {
            pendingKeepAlive = on
            delegate().keepAlive = on
        }

        override fun getKeepAlive(): Boolean = delegate().keepAlive

        override fun setReuseAddress(on: Boolean) {
            pendingReuseAddress = on
            delegate().reuseAddress = on
        }

        override fun getReuseAddress(): Boolean = delegate().reuseAddress

        override fun setSoLinger(on: Boolean, linger: Int) {
            pendingLingerOn = on
            pendingLingerSeconds = linger
            delegate().setSoLinger(on, linger)
        }

        override fun getSoLinger(): Int = delegate().soLinger

        override fun setSendBufferSize(size: Int) {
            pendingSendBufferSize = size
            delegate().sendBufferSize = size
        }

        override fun getSendBufferSize(): Int = delegate().sendBufferSize

        override fun setReceiveBufferSize(size: Int) {
            pendingReceiveBufferSize = size
            delegate().receiveBufferSize = size
        }

        override fun getReceiveBufferSize(): Int = delegate().receiveBufferSize

        override fun setTrafficClass(tc: Int) {
            pendingTrafficClass = tc
            delegate().trafficClass = tc
        }

        override fun getTrafficClass(): Int = delegate().trafficClass

        override fun setOOBInline(on: Boolean) {
            pendingOobInline = on
            delegate().oobInline = on
        }

        override fun getOOBInline(): Boolean = delegate().oobInline

        override fun sendUrgentData(data: Int) = delegate().sendUrgentData(data)
        override fun shutdownInput() = delegate().shutdownInput()
        override fun shutdownOutput() = delegate().shutdownOutput()
        override fun isInputShutdown(): Boolean = delegate().isInputShutdown
        override fun isOutputShutdown(): Boolean = delegate().isOutputShutdown
        override fun setPerformancePreferences(connectionTime: Int, latency: Int, bandwidth: Int) =
            delegate().setPerformancePreferences(connectionTime, latency, bandwidth)

        override fun toString(): String = "CancelSafeSocket[${delegate()}]"
    }
}
