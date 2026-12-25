package com.lagradost.cloudstream3.desktop.player

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MpvStreamLogClassifierTest {

    @Test
    fun `demuxer element missing and seek offsets are never misclassified as HTTP 404 or 500`() {
        assertNull(MpvStreamLogClassifier.classify("mkv", "Expected element 0x1254c367 not found"))
        assertNull(MpvStreamLogClassifier.classify("ffmpeg", "Seek failed (to 6923131890, size 0)"))
        assertNull(MpvStreamLogClassifier.classify("ffmpeg", "Seek failed (to 500404, size 0)"))
        assertNull(MpvStreamLogClassifier.classify("ffmpeg", "Seek failed (to 404, size 0)"))
        assertNull(MpvStreamLogClassifier.classify("ffmpeg", "mov,mp4,m4a,3gp,3g2,mj2: moov atom not found"))
    }

    @Test
    fun `video output and hwdec warnings are never misclassified as unsupported stream format`() {
        assertNull(MpvStreamLogClassifier.classify("vo/gpu", "Tone mapping curve unsupported by vo_gpu, falling back."))
        assertNull(MpvStreamLogClassifier.classify("ffmpeg/video", "h264: Device does not support the VK_KHR_video_decode_queue extension!"))
        assertNull(MpvStreamLogClassifier.classify("ffmpeg/video", "h264: timeout waiting for 403 hardware frame"))
    }

    @Test
    fun `genuine HTTP network and demux format errors classify accurately`() {
        assertEquals(
            "HTTP 404 Not Found",
            MpvStreamLogClassifier.classify("ffmpeg", "http: HTTP error 404 Not Found")?.reason,
        )
        assertEquals(
            "HTTP 404 Not Found",
            MpvStreamLogClassifier.classify("ffmpeg", "https: Server returned 404 Not Found")?.reason,
        )
        assertEquals(
            "HTTP 429 Rate Limited",
            MpvStreamLogClassifier.classify("ffmpeg", "https: HTTP error 429 Too Many Requests")?.reason,
        )
        assertEquals(
            "HTTP 403 Forbidden",
            MpvStreamLogClassifier.classify("ffmpeg", "Server returned 403 Forbidden (access denied)")?.reason,
        )
        assertEquals(
            "HTTP 500 Server Error",
            MpvStreamLogClassifier.classify("ffmpeg", "Server returned 5XX Server Error")?.reason,
        )
        assertEquals(
            "HTTP 503 Service Unavailable",
            MpvStreamLogClassifier.classify("ffmpeg/demuxer", "http: HTTP error 503 Service Unavailable")?.reason,
        )
        assertEquals(
            "Connection Timed Out",
            MpvStreamLogClassifier.classify("ffmpeg", "tcp: Connection timed out")?.reason,
        )
        assertEquals(
            "SSL/TLS Handshake Error",
            MpvStreamLogClassifier.classify("ffmpeg", "tls: Error in the pull function.")?.reason,
        )
        assertEquals(
            "Unsupported Stream Format",
            MpvStreamLogClassifier.classify("lavf", "Invalid data found when processing input")?.reason,
        )
    }

    @Test
    fun `hardware dxgi reset requests immediate failure notification`() {
        val result = MpvStreamLogClassifier.classify("ffmpeg/video", "DXGI_ERROR_DEVICE_REMOVED while decoding frame")
        assertEquals("GPU Decoder Device Reset (Corrupted/Encrypted Bitstream)", result?.reason)
        assertTrue(result?.isImmediateHardwareReset == true)

        val benignHttp = MpvStreamLogClassifier.classify("ffmpeg", "http: HTTP error 429 Too Many Requests")
        assertFalse(benignHttp?.isImmediateHardwareReset == true)
    }
}
