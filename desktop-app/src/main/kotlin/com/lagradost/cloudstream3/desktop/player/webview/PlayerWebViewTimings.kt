package com.lagradost.cloudstream3.desktop.player.webview

import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.TimeUnit

data class PlayerWebViewTiming(
    val readyAfterMillis: Long? = null,
    val closeCallMillis: Long? = null,
    val closeInProgressMillis: Long? = null,
)

internal object PlayerWebViewTimings {
    private val latest = AtomicReference<Session>()

    fun capture(): PlayerWebViewTiming? = latest.get()?.snapshot()

    class Session(private val now: () -> Long = System::nanoTime) {
        private var openedAt: Long? = null
        private var readyAt: Long? = null
        private var closingAt: Long? = null
        private var closedAt: Long? = null

        @Synchronized
        fun begin() {
            openedAt = now()
            readyAt = null
            closingAt = null
            closedAt = null
            latest.set(this)
        }

        @Synchronized
        fun ready() {
            if (openedAt != null && readyAt == null && closingAt == null) readyAt = now()
        }

        @Synchronized
        fun startClosing() {
            if (openedAt != null && closingAt == null) closingAt = now()
        }

        @Synchronized
        fun finishClosing() {
            if (closingAt != null && closedAt == null) closedAt = now()
        }

        @Synchronized
        fun snapshot(): PlayerWebViewTiming {
            val start = openedAt
            val ready = readyAt
            val closing = closingAt
            val closed = closedAt
            return PlayerWebViewTiming(
                readyAfterMillis = if (start != null && ready != null) TimeUnit.NANOSECONDS.toMillis(ready - start) else null,
                closeCallMillis = if (closing != null && closed != null) TimeUnit.NANOSECONDS.toMillis(closed - closing) else null,
                closeInProgressMillis = if (closing != null && closed == null) TimeUnit.NANOSECONDS.toMillis(now() - closing) else null,
            )
        }
    }
}
