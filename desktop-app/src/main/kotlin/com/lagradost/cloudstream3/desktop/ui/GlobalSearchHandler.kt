package com.lagradost.cloudstream3.desktop.ui

import java.util.concurrent.CopyOnWriteArrayList

object GlobalSearchHandler {
    private val listeners = CopyOnWriteArrayList<() -> Unit>()

    fun register(listener: () -> Unit): () -> Unit {
        listeners.add(listener)
        return { listeners.remove(listener) }
    }

    fun trigger() {
        listeners.forEach { it.invoke() }
    }
}
