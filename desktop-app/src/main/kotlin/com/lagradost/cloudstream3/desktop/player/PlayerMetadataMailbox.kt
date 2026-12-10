package com.lagradost.cloudstream3.desktop.player

/** One snapshot in WebView and one replaceable snapshot waiting for its acknowledgement. */
internal class PlayerMetadataMailbox<T>(private val send: PlayerMetadataMailbox<T>.(Long, T) -> Unit) {
    private var nextId = 0L
    private var inFlight: Long? = null
    private var pending: T? = null
    private var closed = false

    @Synchronized
    fun offer(snapshot: T) {
        if (closed) return
        if (inFlight == null) dispatch(snapshot) else pending = snapshot
    }

    @Synchronized
    fun acknowledge(id: Long) {
        if (id != inFlight) return
        inFlight = null
        val snapshot = pending
        pending = null
        if (snapshot != null) dispatch(snapshot)
    }

    @Synchronized
    fun close() {
        closed = true
        inFlight = null
        pending = null
    }

    private fun dispatch(snapshot: T) {
        val id = ++nextId
        inFlight = id
        try {
            send(id, snapshot)
        } catch (failure: Throwable) {
            inFlight = null
            throw failure
        }
    }
}
