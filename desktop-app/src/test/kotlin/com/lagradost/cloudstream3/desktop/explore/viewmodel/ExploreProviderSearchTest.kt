package com.lagradost.cloudstream3.desktop.explore.viewmodel

import com.lagradost.cloudstream3.MainAPI
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class ExploreProviderSearchTest {
    private fun provider(label: String): MainAPI = object : MainAPI() {
        override var name = label
    }

    @Test
    fun `ready providers publish results before cold providers load and run once`() = runTest {
        val first = provider("Ready")
        val second = provider("Cold")
        val available = mutableListOf(first)
        val allowColdLoad = CompletableDeferred<Unit>()
        val results = mutableListOf<String>()
        val search = launch {
            searchAvailableProviders(
                ready = { available.toList() },
                loadRemaining = { onAvailable ->
                    allowColdLoad.await()
                    available.add(second)
                    onAvailable()
                    onAvailable()
                },
                providerKey = { it.name },
                searchSemaphore = Semaphore(1),
                search = { it.name },
            ).collect { result ->
                results.add(result)
                if (result == first.name) {
                    assertEquals(listOf(first), available)
                    allowColdLoad.complete(Unit)
                }
            }
        }
        search.join()
        assertEquals(listOf(first.name, second.name), results)
    }

    @Test
    fun `cancelling a search drops waiting cold loads`() = runTest {
        val first = provider("Ready")
        val startNext = CompletableDeferred<Unit>()
        var loadedNext = false
        val result = searchAvailableProviders(
            ready = { listOf(first) },
            loadRemaining = {
                startNext.await()
                loadedNext = true
            },
            providerKey = { it.name },
            searchSemaphore = Semaphore(1),
            search = { it.name },
        ).first()

        startNext.complete(Unit)
        assertEquals(first.name, result)
        assertFalse(loadedNext)
    }
}
