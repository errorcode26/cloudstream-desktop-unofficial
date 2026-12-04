package com.lagradost.cloudstream3.desktop.player.webview

import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.util.concurrent.Executor
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WebViewSessionLifecycleTest {
    private val queued = ArrayDeque<Runnable>()
    private val calls = mutableListOf<String>()
    private val lifecycle = WebViewSessionLifecycle(
        executor = Executor { queued.addLast(it) },
        initialize = { host, _, _ -> calls.add("open $host"); host },
        destroy = { calls.add("close") },
    )

    @Test
    fun `closing invalidates the old owner immediately and serializes new native creation`() = runBlocking {
        val old = lifecycle.Session()
        val first = old.open(1L, 800, 600)
        queued.removeFirst().run()
        assertEquals(1L, first.await())

        old.close()
        assertFalse(old.isCurrent())
        old.ifCurrent { calls.add("stale work") }
        assertEquals(listOf("open 1"), calls)

        val next = lifecycle.Session()
        val second = next.open(2L, 800, 600)
        old.close()
        assertFalse(next.isCurrent())
        next.ifCurrent { calls.add("premature work") }
        assertFalse(second.isCompleted)
        queued.removeFirst().run()
        queued.removeFirst().run()
        assertEquals(2L, second.await())
        assertTrue(next.isCurrent())
        assertEquals(listOf("open 1", "close", "open 2"), calls)
    }

    @Test
    fun `a closed pending session never initializes the native bridge`() = runBlocking {
        val cancelled = lifecycle.Session()
        val pending = cancelled.open(1L, 800, 600)
        cancelled.close()
        val next = lifecycle.Session().open(2L, 800, 600)
        while (queued.isNotEmpty()) queued.removeFirst().run()
        assertEquals(0L, pending.await())
        assertEquals(2L, next.await())
        assertEquals(listOf("open 2"), calls)
    }

    @Test
    fun `another caller cannot take over an active window`() = runBlocking {
        val owner = lifecycle.Session()
        owner.open(1L, 800, 600)
        val competing = lifecycle.Session()
        assertEquals(0L, competing.open(2L, 800, 600).await())
        competing.close()
        queued.removeFirst().run()
        assertTrue(owner.isCurrent())
    }
}
