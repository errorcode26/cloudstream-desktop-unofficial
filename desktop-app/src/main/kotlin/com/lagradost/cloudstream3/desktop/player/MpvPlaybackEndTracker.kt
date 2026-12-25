package com.lagradost.cloudstream3.desktop.player

/** Evidence of decoded playback, independent of mpv's synthetic time-pos at EOF. */
internal class MpvPlaybackEndTracker {
    var confirmedPositionSec: Double? = null
        private set
    var awaitingRestart: Boolean = true
        private set
    private var restartObserved = false
    private var positionBeforeSeek: Double? = null
    private var failedSeek = false
    private var restartPositionSec: Double? = null
    private var progressedAfterRestart = false
    private var readFailureAtMs: Long? = null
    var readFailureReason: String? = null
        private set

    fun reset() {
        confirmedPositionSec = null
        positionBeforeSeek = null
        failedSeek = false
        awaitingRestart = true
        restartObserved = false
        restartPositionSec = null
        progressedAfterRestart = false
        readFailureAtMs = null
        readFailureReason = null
    }

    fun seekStarted(requestedOrigin: Double? = null) {
        if (failedSeek) return
        if (!awaitingRestart || positionBeforeSeek == null) {
            positionBeforeSeek = requestedOrigin ?: confirmedPositionSec
        }
        awaitingRestart = true
        restartObserved = false
        restartPositionSec = null
        progressedAfterRestart = false
    }

    fun seekFailed(requestedOrigin: Double? = null) {
        confirmedPositionSec = positionBeforeSeek ?: requestedOrigin ?: confirmedPositionSec
        failedSeek = true
        awaitingRestart = true
        restartObserved = false
        progressedAfterRestart = false
    }

    fun playbackRestarted(positionSec: Double, durationSec: Double, atEof: Boolean): Boolean {
        if (failedSeek) return false
        restartObserved = !atEof
        return recordPosition(positionSec, durationSec, atEof)
    }

    fun recordPosition(positionSec: Double, durationSec: Double, atEof: Boolean): Boolean {
        if (!restartObserved || atEof || !positionSec.isFinite() || positionSec < 0.0) return false

        // keep-open can set time-pos to the declared duration when a failed
        // byte-range seek reaches an incomplete or corrupted stream's EOF.
        if (durationSec > 0.0 && positionSec >= durationSec - 0.25 &&
            (confirmedPositionSec ?: 0.0) < durationSec - 3.0) return false

        if (awaitingRestart) {
            awaitingRestart = false
            restartPositionSec = positionSec
            readFailureAtMs = null
            readFailureReason = null
        }
        if (restartPositionSec?.let { positionSec > it + 0.05 } == true) progressedAfterRestart = true
        // Retain the pre-seek position while mpv settles the first samples after restart.
        // A failed demuxer seek can publish a new time-pos before its error arrives.
        if (restartPositionSec?.let { positionSec > it + 0.75 } == true) {
            positionBeforeSeek = null
        }
        confirmedPositionSec = positionSec
        return true
    }

    fun recordReadFailure(reason: String, nowMs: Long) {
        readFailureAtMs = nowMs
        readFailureReason = reason
    }

    fun canFinish(durationSec: Double, nowMs: Long): Boolean {
        val position = confirmedPositionSec ?: return false
        if (awaitingRestart || !progressedAfterRestart || durationSec < 60.0) return false
        if (readFailureAtMs?.let { nowMs - it <= 5_000L } == true) return false
        // If a stream read failure occurred while demuxer-cache was still draining
        // (e.g. 15-60s cached ahead), do not treat an early buffer-drain EOF as finished.
        if (readFailureAtMs?.let { nowMs - it <= 120_000L } == true && position < durationSec - 5.0) return false

        // Some providers report an inflated duration. Accept a genuine EOF on a
        // shorter playable timeline, using the confirmed position as evidence.
        return position >= durationSec * 0.75
    }
}
