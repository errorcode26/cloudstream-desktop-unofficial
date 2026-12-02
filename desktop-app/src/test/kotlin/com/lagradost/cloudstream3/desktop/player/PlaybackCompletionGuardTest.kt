package com.lagradost.cloudstream3.desktop.player

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PlaybackCompletionGuardTest {

    @Test
    fun `rejects short decoy clip even when played to EOF`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = null, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 0L..12L) {
            guard.recordTick(posSec = sec, durSec = 12L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertFalse(guard.isDurationValidForPersistence(12L))
        assertFalse(guard.isDurationValidForCompletion(12L))
        assertFalse(guard.canMarkCompleted(posSec = 12L, durSec = 12L, completionThreshold = 0.85f))
    }

    @Test
    fun `allows legitimate short-form anime when metadata confirms short duration`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 3, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 0L..160L) {
            guard.recordTick(posSec = sec, durSec = 175L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.isDurationValidForCompletion(175L))
        assertTrue(guard.canMarkCompleted(posSec = 160L, durSec = 175L, completionThreshold = 0.85f))
    }

    @Test
    fun `rejects truncated stream far shorter than expected metadata runtime`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // 5-minute truncated playlist claiming 100% completion on a 24-minute episode
        for (sec in 0L..295L) {
            guard.recordTick(posSec = sec, durSec = 300L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertFalse(guard.isDurationValidForCompletion(300L))
        assertFalse(guard.canMarkCompleted(posSec = 295L, durSec = 300L, completionThreshold = 0.85f))
    }

    @Test
    fun `rejects scrub-to-end without genuine watched coverage`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // Play first 5 seconds
        for (sec in 0L..5L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        // Scrub straight to 21:40 (1300s) and watch 10s
        for (sec in 1300L..1310L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertFalse(guard.canMarkCompleted(posSec = 1310L, durSec = 1440L, completionThreshold = 0.85f))
        val clamped = guard.clampPersistablePosition(posSec = 1310L, durSec = 1440L, completionThreshold = 0.85f)
        assertTrue(clamped < (1440L * 0.85f).toLong())
        assertEquals(1152L, clamped)
    }

    @Test
    fun `allows genuine viewing even with OP and ED skipped`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // Skip OP cleanly to 90s, then watch through 1320s (83% unique coverage)
        guard.recordTick(posSec = 0L, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
        fakeNow += 1000L
        for (sec in 90L..1320L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 1320L, durSec = 1440L, completionThreshold = 0.85f))
    }

    @Test
    fun `allows completion when resumed from substantial verified prior progress`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 950L, priorDurationSec = 1440L)

        for (sec in 950L..1260L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 1260L, durSec = 1440L, completionThreshold = 0.85f))
    }

    @Test
    fun `blocks completion if stream errored without healthy recovery`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 0L..1260L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        guard.markError()

        assertFalse(guard.canMarkCompleted(posSec = 1260L, durSec = 1440L, completionThreshold = 0.85f))
        assertFalse(guard.canAutoTrackCompleted(posSec = 1260L, durSec = 1440L, completionThreshold = 0.80f))
    }

    @Test
    fun `auto track allows skipped viewing past threshold after minimum active playback`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // Scrub near 80% (1152s) and actively play 12 seconds
        for (sec in 1152L..1164L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canAutoTrackCompleted(posSec = 1164L, durSec = 1440L, completionThreshold = 0.80f))
    }

    @Test
    fun `auto track rejects instant scrub without minimum active playback`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 1152L..1154L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertFalse(guard.canAutoTrackCompleted(posSec = 1154L, durSec = 1440L, completionThreshold = 0.80f))
    }

    @Test
    fun `allows next episode 80 percent completion across resumed 40 percent prior watch without clamping`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        // Session 1 stopped at 40% (576s / 1440s); session 2 resumes and watches to 80.2% (1155s)
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 576L, priorDurationSec = 1440L)

        for (sec in 576L..1155L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 1155L, durSec = 1440L, completionThreshold = 0.80f))
        assertEquals(1440L, guard.clampPersistablePosition(posSec = 1155L, durSec = 1440L, completionThreshold = 0.80f))
    }

    @Test
    fun `allows completion on short final resume segment from 76 percent past 80 percent`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 1094L, priorDurationSec = 1440L)

        // User watches only 62s in the final session to cross 80% before clicking Next Episode
        for (sec in 1094L..1156L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 1156L, durSec = 1440L, completionThreshold = 0.80f))
    }

    @Test
    fun `rejects scrub to 80 percent even when resuming prior partial progress`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 576L, priorDurationSec = 1440L)

        for (sec in 576L..580L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        // Jump immediately to 1180s and watch 5s
        for (sec in 1180L..1185L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertFalse(guard.canMarkCompleted(posSec = 1185L, durSec = 1440L, completionThreshold = 0.80f))
    }

    @Test
    fun `allows completion at genuine EOF after substantial viewing with skipped segments`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // Watch 180s -> scrub past recap/filler -> watch 300s to genuine EOF (~33% unique coverage < 45%)
        for (sec in 0L..180L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        for (sec in 1130L..1430L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertFalse(guard.canMarkCompleted(posSec = 1430L, durSec = 1440L, completionThreshold = 0.85f, atEof = false))
        assertTrue(guard.canMarkCompleted(posSec = 1430L, durSec = 1440L, completionThreshold = 0.85f, atEof = true))
        assertEquals(1440L, guard.clampPersistablePosition(posSec = 1430L, durSec = 1440L, completionThreshold = 0.85f, atEof = true))
    }

    @Test
    fun `completes on verified engine EOF after scrubbing to the end of an unseen episode`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 51, priorPositionSec = 0L, priorDurationSec = 0L)

        // A few seconds at the start, a scrub to ~99%, then the final stretch to a real EOF at 3028s/3033s
        for (sec in 0L..5L) {
            guard.recordTick(posSec = sec, durSec = 3033L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        for (sec in 2998L..3028L) {
            guard.recordTick(posSec = sec, durSec = 3033L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 3028L, durSec = 3033L, completionThreshold = 0.80f, atEof = true))
        assertEquals(3033L, guard.clampPersistablePosition(posSec = 3028L, durSec = 3033L, completionThreshold = 0.80f, atEof = true))

        // Without the engine confirming an EOF, the same position is still an unverified seek
        assertFalse(guard.canMarkCompleted(posSec = 3028L, durSec = 3033L, completionThreshold = 0.80f, atEof = false))
    }

    @Test
    fun `verified EOF needs no credited playback to persist completion`() {
        val guard = PlaybackCompletionGuard(clockMs = { 1000L })
        guard.reset(isMovie = false, expectedDurationMinutes = 51, priorPositionSec = 0L, priorDurationSec = 0L)

        // Seek straight to the final frames: EOF lands before a single tick can be credited
        guard.recordTick(posSec = 3028L, durSec = 3033L, isPaused = false, isBuffering = false, isPlayingPhase = true)

        assertEquals(0L, guard.activeWatchedSeconds())
        assertTrue(guard.hasMinimumActivePlayback(3033L, atEof = true))
        assertTrue(guard.canMarkCompleted(posSec = 3028L, durSec = 3033L, completionThreshold = 0.80f, atEof = true))
        assertFalse(guard.hasMinimumActivePlayback(3033L))
    }

    @Test
    fun `verified EOF still rejects after an unresolved stream error`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 51, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 2998L..3028L) {
            guard.recordTick(posSec = sec, durSec = 3033L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        guard.markError()

        assertFalse(guard.canMarkCompleted(posSec = 3028L, durSec = 3033L, completionThreshold = 0.80f, atEof = true))
    }

    @Test
    fun `verified EOF still rejects decoy clips and truncated streams`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // 5-minute truncated playlist of a 24-minute episode, run to its own EOF
        for (sec in 0L..295L) {
            guard.recordTick(posSec = sec, durSec = 300L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertFalse(guard.canMarkCompleted(posSec = 295L, durSec = 300L, completionThreshold = 0.80f, atEof = true))
    }

    @Test
    fun `accepts playback ticks at 4x speed`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 10, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 0L..540L step 4L) {
            guard.recordTick(posSec = sec, durSec = 600L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 540L, durSec = 600L, completionThreshold = 0.85f))
    }

    @Test
    fun `allows EOF completion across mirror switch duration drift and short final resume`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        // Prior mirror was 1440s stopped at 1420s; new mirror without bumper is 1350s resumed at 1338s -> EOF at 1348s
        guard.reset(isMovie = false, expectedDurationMinutes = null, priorPositionSec = 1338L, priorDurationSec = 1440L)

        for (sec in 1338L..1348L) {
            guard.recordTick(posSec = sec, durSec = 1350L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 1348L, durSec = 1350L, completionThreshold = 0.85f, atEof = true))
    }

    @Test
    fun `clearError restores completion eligibility after failover recovery`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 0L..1260L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        guard.markError()
        assertFalse(guard.canMarkCompleted(posSec = 1260L, durSec = 1440L, completionThreshold = 0.85f))

        guard.clearError()
        assertTrue(guard.canMarkCompleted(posSec = 1260L, durSec = 1440L, completionThreshold = 0.85f))
    }

    @Test
    fun `allows resumed episode reaching genuine EOF in 75 to 79 percent window`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        // Session 1 watched to 60% (864s); session 2 resumes and hits real EOF at 78% (1123s) on padded timeline
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 864L, priorDurationSec = 1440L)

        for (sec in 864L..1123L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(guard.canMarkCompleted(posSec = 1123L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))
        assertEquals(1440L, guard.clampPersistablePosition(posSec = 1123L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))

        // Unseen session scrubbing to 78% with < 40% active watch must still reject
        val unseen = PlaybackCompletionGuard(clockMs = { fakeNow })
        unseen.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)
        for (sec in 1100L..1123L) {
            unseen.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        assertFalse(unseen.canMarkCompleted(posSec = 1123L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))
    }

    @Test
    fun `allows near-end next-episode transition after skipped segments without clamping to 75 percent`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // Skips OP/recap, watches 60s (< 45% coverage), and Up Next triggers 15s before EOF (99%)
        for (sec in 1365L..1425L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(
            guard.canMarkCompleted(
                posSec = 1425L,
                durSec = 1440L,
                completionThreshold = 0.80f,
                allowNearEndNextTransition = true,
            ),
        )
        assertEquals(
            1440L,
            guard.clampPersistablePosition(
                posSec = 1425L,
                durSec = 1440L,
                completionThreshold = 0.80f,
                allowNearEndNextTransition = true,
            ),
        )

        // Accidental < 5s scrub+Next must still reject
        val accidental = PlaybackCompletionGuard(clockMs = { fakeNow })
        accidental.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)
        for (sec in 1420L..1423L) {
            accidental.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        assertFalse(
            accidental.canMarkCompleted(
                posSec = 1423L,
                durSec = 1440L,
                completionThreshold = 0.80f,
                allowNearEndNextTransition = true,
            ),
        )
    }

    @Test
    fun `auto track allows genuine EOF at 86 percent even when configured threshold is 90 percent`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        for (sec in 0L..1240L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        // Mid-playback respects 90% threshold, while verified EOF completes both local history and auto-track at 86%
        assertFalse(guard.canAutoTrackCompleted(posSec = 1240L, durSec = 1440L, completionThreshold = 0.90f, atEof = false))
        assertTrue(guard.canMarkCompleted(posSec = 1240L, durSec = 1440L, completionThreshold = 0.85f, atEof = true))
        assertTrue(guard.canAutoTrackCompleted(posSec = 1240L, durSec = 1440L, completionThreshold = 0.90f, atEof = true))
    }

    @Test
    fun `auto track allows padded EOF at 78 percent when local history completes and still rejects unseen edge clicks`() {
        var fakeNow = 1000L
        val resumed = PlaybackCompletionGuard(clockMs = { fakeNow })
        resumed.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 864L, priorDurationSec = 1440L)
        for (sec in 864L..1123L) {
            resumed.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        assertTrue(resumed.canMarkCompleted(posSec = 1123L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))
        assertTrue(resumed.canAutoTrackCompleted(posSec = 1123L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))

        val unseenSubstantial = PlaybackCompletionGuard(clockMs = { fakeNow })
        unseenSubstantial.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)
        for (sec in 0L..200L) {
            unseenSubstantial.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        for (sec in 730L..1123L) {
            unseenSubstantial.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        assertTrue(unseenSubstantial.canMarkCompleted(posSec = 1123L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))
        assertTrue(unseenSubstantial.canAutoTrackCompleted(posSec = 1123L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))

        // Unseen 2-second edge click straight to EOF must still not auto-sync remote trackers
        val edgeClick = PlaybackCompletionGuard(clockMs = { fakeNow })
        edgeClick.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)
        for (sec in 1437L..1439L) {
            edgeClick.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        assertFalse(edgeClick.canAutoTrackCompleted(posSec = 1439L, durSec = 1440L, completionThreshold = 0.80f, atEof = true))
    }

    @Test
    fun `auto track allows trailing pre-roll next-episode transition matching local completion`() {
        var fakeNow = 1000L
        val guard = PlaybackCompletionGuard(clockMs = { fakeNow })
        guard.reset(isMovie = false, expectedDurationMinutes = 24, priorPositionSec = 0L, priorDurationSec = 0L)

        // Watch 60s near the end and click Next Episode at 87.5% (1260/1440s) with 90% auto-sync configured
        for (sec in 1200L..1260L) {
            guard.recordTick(posSec = sec, durSec = 1440L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }

        assertTrue(
            guard.canMarkCompleted(
                posSec = 1260L,
                durSec = 1440L,
                completionThreshold = 0.85f,
                allowNearEndNextTransition = true,
            ),
        )
        assertTrue(
            guard.canAutoTrackCompleted(
                posSec = 1260L,
                durSec = 1440L,
                completionThreshold = 0.90f,
                allowNearEndNextTransition = true,
            ),
        )

        // Pre-roll trailing 30s window on a short padded stream (92/120 = 76.7%, 28s remaining)
        val trailing = PlaybackCompletionGuard(clockMs = { fakeNow })
        trailing.reset(isMovie = false, expectedDurationMinutes = 2, priorPositionSec = 0L, priorDurationSec = 0L)
        for (sec in 72L..92L) {
            trailing.recordTick(posSec = sec, durSec = 120L, isPaused = false, isBuffering = false, isPlayingPhase = true)
            fakeNow += 1000L
        }
        assertTrue(trailing.canMarkCompleted(posSec = 92L, durSec = 120L, completionThreshold = 0.85f, allowNearEndNextTransition = true))
        assertTrue(trailing.canAutoTrackCompleted(posSec = 92L, durSec = 120L, completionThreshold = 0.90f, allowNearEndNextTransition = true))
    }
}
