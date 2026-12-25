package com.lagradost.cloudstream3.desktop.network

import com.lagradost.common.logging.AppLogger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.net.InetSocketAddress
import java.net.Socket

object NetworkMonitor {
    private val _isOnline = MutableStateFlow(true)
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    private val _isChecking = MutableStateFlow(false)
    val isChecking: StateFlow<Boolean> = _isChecking.asStateFlow()

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val started = java.util.concurrent.atomic.AtomicBoolean(false)
    private var monitorJob: Job? = null

    fun initialize() {
        if (!started.compareAndSet(false, true)) return
        monitorJob = scope.launch {
            checkConnectivity()
            while (isActive) {
                delay(if (_isOnline.value) 60_000L else 10_000L)
                checkConnectivity()
            }
        }
    }

    fun stop() {
        started.set(false)
        monitorJob?.cancel()
        monitorJob = null
    }

    suspend fun checkConnectivity(): Boolean = withContext(Dispatchers.IO) {
        _isChecking.value = true
        var measuredRttMs = 0L
        val online = try {
            val probe1Start = System.nanoTime()
            if (testSocket("1.1.1.1", 53)) {
                measuredRttMs = (System.nanoTime() - probe1Start) / 1_000_000L
                true
            } else {
                val probe2Start = System.nanoTime()
                if (testSocket("8.8.8.8", 53)) {
                    measuredRttMs = (System.nanoTime() - probe2Start) / 1_000_000L
                    true
                } else {
                    val httpStart = System.nanoTime()
                    val ok = testHttp()
                    measuredRttMs = (System.nanoTime() - httpStart) / 1_000_000L
                    ok
                }
            }
        } catch (_: Exception) {
            false
        } finally {
            _isChecking.value = false
        }

        if (_isOnline.value != online) {
            _isOnline.value = online
            AppLogger.i("Network state changed: isOnline = $online")
        }
        NetworkHealthMonitor.recordProbeResult(online, measuredRttMs)
        online
    }

    private fun testSocket(host: String, port: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), 1500)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun testHttp(): Boolean {
        var conn: java.net.HttpURLConnection? = null
        return try {
            val url = java.net.URI("https://www.cloudflare.com/cdn-cgi/trace").toURL()
            conn = (url.openConnection() as java.net.HttpURLConnection).apply {
                connectTimeout = 2000
                readTimeout = 2000
                requestMethod = "HEAD"
                instanceFollowRedirects = true
            }
            conn.responseCode in 200..399
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }
}
