package com.lagradost.cloudstream3.desktop.explore.viewmodel

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

internal object PickerSearchThrottle {
    const val INTERVAL_MILLIS = 4_000L
    private val mutex = Mutex()
    private var lastStart: TimeSource.Monotonic.ValueTimeMark? = null

    suspend fun awaitStart() = mutex.withLock {
        val elapsed = lastStart?.elapsedNow()
        if (elapsed != null) delay(INTERVAL_MILLIS.milliseconds - elapsed)
        lastStart = TimeSource.Monotonic.markNow()
    }
}
