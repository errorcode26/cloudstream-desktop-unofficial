package com.lagradost.cloudstream3.desktop.player

import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MpvPlaybackEndTrackerTest {
    @Test
    fun `failed seek with a synthetic duration position preserves the last playable time`() {
        val tracker = MpvPlaybackEndTracker()
        val duration = 2241.92
        tracker.playbackRestarted(11.0, duration, false)
        tracker.recordPosition(12.0, duration, false)
        tracker.seekStarted()

        assertFalse(tracker.recordPosition(duration, duration, false))
        assertFalse(tracker.playbackRestarted(duration, duration, true))
        tracker.recordReadFailure("Stream read or seek failed", 100L)

        assertFalse(tracker.canFinish(duration, 850L))
        assertEquals(12.0, tracker.confirmedPositionSec)
    }

    @Test
    fun `failed seek restores the previous position even after a synthetic restart`() {
        val tracker = MpvPlaybackEndTracker()
        tracker.playbackRestarted(12.0, 120.0, false)
        tracker.seekStarted(12.0)
        assertTrue(tracker.playbackRestarted(90.0, 120.0, false))
        assertTrue(tracker.recordPosition(90.1, 120.0, false))

        tracker.seekFailed()
        assertEquals(12.0, tracker.confirmedPositionSec)
        assertFalse(tracker.playbackRestarted(90.5, 120.0, false))
        assertFalse(tracker.recordPosition(91.0, 120.0, false))
        assertFalse(tracker.canFinish(120.0, 1000L))

        tracker.reset()
        assertTrue(tracker.playbackRestarted(12.0, 120.0, false))
    }

    @Test
    fun `seek error before the seek event retains the requested origin`() {
        val tracker = MpvPlaybackEndTracker()
        tracker.playbackRestarted(90.0, 120.0, false)
        tracker.seekFailed(12.0)
        tracker.seekStarted()

        assertEquals(12.0, tracker.confirmedPositionSec)
        assertFalse(tracker.playbackRestarted(90.0, 120.0, false))
    }

    @Test
    fun `even a late seek failure cannot complete the episode before restart`() {
        val tracker = MpvPlaybackEndTracker()
        tracker.playbackRestarted(1700.0, 2000.0, false)
        tracker.recordPosition(1701.0, 2000.0, false)
        tracker.seekStarted()
        assertFalse(tracker.playbackRestarted(2000.0, 2000.0, false))
        assertFalse(tracker.canFinish(2000.0, 1000L))
        assertEquals(1701.0, tracker.confirmedPositionSec)
    }

    @Test
    fun `normal playback after a near-end seek can finish and recover from an earlier error`() {
        val tracker = MpvPlaybackEndTracker()
        tracker.playbackRestarted(12.0, 600.0, false)
        tracker.recordReadFailure("Stream read or seek failed", 100L)
        tracker.seekStarted()
        assertTrue(tracker.playbackRestarted(590.0, 600.0, false))
        assertFalse(tracker.canFinish(600.0, 200L))
        assertTrue(tracker.recordPosition(598.0, 600.0, false))
        assertTrue(tracker.recordPosition(599.8, 600.0, false))
        assertTrue(tracker.canFinish(600.0, 1000L))
    }

    @Test
    fun `a read failure immediately before EOF is not completion`() {
        val tracker = MpvPlaybackEndTracker()
        tracker.playbackRestarted(590.0, 600.0, false)
        tracker.recordPosition(599.0, 600.0, false)
        tracker.recordReadFailure("Stream read or seek failed", 100L)
        assertFalse(tracker.canFinish(600.0, 850L))
        assertTrue(MpvEventLoop.isReadFailure("ffmpeg", "Seek failed (to 5655, size 0)"))
        assertTrue(MpvEventLoop.isReadFailure("mkv", "Corrupt file detected. Trying to resync"))
        assertFalse(MpvEventLoop.isReadFailure("ffmpeg/video", "Failed setup for format vulkan"))
    }

    @Test
    fun `valid Eof with padded duration can still complete`() {
        val tracker = MpvPlaybackEndTracker()
        tracker.playbackRestarted(1000.0, 1440.0, false)
        tracker.recordPosition(1200.0, 1440.0, false)
        assertFalse(tracker.recordPosition(1440.0, 1440.0, true))
        assertTrue(tracker.canFinish(1440.0, 1000L))
    }

    @Test
    fun `read failure draining cached buffer before true end cannot finish early`() {
        val tracker = MpvPlaybackEndTracker()
        tracker.playbackRestarted(1000.0, 1440.0, false)
        tracker.recordPosition(1120.0, 1440.0, false)
        tracker.recordReadFailure("Stream read or seek failed", 1_000L)

        // Draining 30s of demuxer cache to 78% still must fail completion.
        assertFalse(tracker.canFinish(1440.0, 31_000L))

        // True end within final 5s past the immediate failure window can still complete.
        tracker.recordPosition(1439.5, 1440.0, false)
        assertTrue(tracker.canFinish(1440.0, 31_000L))

        assertTrue(MpvEventLoop.isReadFailure("ffmpeg", "Connection refused"))
        assertTrue(MpvEventLoop.isReadFailure("stream", "Broken pipe"))
    }
}
