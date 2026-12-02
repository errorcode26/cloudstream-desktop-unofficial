package com.lagradost.cloudstream3.desktop.sandbox

import com.lagradost.cloudstream3.desktop.sandbox.host.solveForWorker
import com.lagradost.cloudstream3.desktop.sandbox.host.verificationTarget
import com.lagradost.cloudstream3.network.VerificationSingleFlight
import kotlinx.coroutines.runBlocking
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SandboxVerificationTest {
    private val target = "https://video.example.invalid:8443/watch/1".toHttpUrl()

    @Test
    fun `target is taken from the URL and must agree with the claimed hostname`() {
        assertEquals(target, verificationTarget(target.toString(), target.host.uppercase()))
        assertNull(verificationTarget(target.toString(), "other.example.invalid"))
        assertNull(verificationTarget("https://user@video.example.invalid/", target.host))
        assertNull(verificationTarget(null, target.host))
        assertNull(verificationTarget(target.toString(), null))
    }

    @Test
    fun `only live clearance applicable to the verified URL crosses the bridge`() = runBlocking {
        val clearance = Cookie.Builder().name("cf_clearance").value("allowed").hostOnlyDomain(target.host)
            .secure().httpOnly().path("/watch").build()
        val candidates = listOf(
            clearance,
            Cookie.parse(target, "session=private; HttpOnly")!!,
            Cookie.parse(target, "cf_clearance=wrong-path; Path=/account")!!,
            Cookie.parse(target, "cf_clearance=expired; Max-Age=0")!!,
            Cookie.Builder().name("cf_clearance").value("wrong-host").hostOnlyDomain("example.invalid").build(),
        )
        val headers = mapOf("User-Agent" to "test")
        val response = solveForWorker(10, target, headers, { url, host, received ->
            assertEquals(target.toString(), url)
            assertEquals(target.host, host)
            assertEquals(headers, received)
            true
        }, { url ->
            assertEquals(target, url)
            candidates
        }, { "verified-agent" })
        assertTrue(response.success)
        assertEquals("verified-agent", response.userAgent)
        val cookie = response.cookies!!.single()
        assertEquals("allowed", cookie.value)
        assertEquals("/watch", cookie.path)
        assertTrue(cookie.hostOnly && cookie.secure && cookie.httpOnly)
        assertNull(cookie.expiresAt)
    }

    @Test
    fun `failure skips cookie lookup and success without matching clearance returns no credentials`() = runBlocking {
        val failed = solveForWorker(11, target, emptyMap(), { _, _, _ -> false },
            { error("Cookie lookup after failed solve") }, { error("User-agent lookup after failed solve") })
        val missing = solveForWorker(12, target, emptyMap(), { _, _, _ -> true },
            { listOf(Cookie.parse(target, "session=private")!!) }, { error("No clearance available") })
        for (response in listOf(failed, missing)) {
            assertFalse(response.success)
            assertNull(response.cookies)
            assertNull(response.userAgent)
        }
    }

    @Test
    fun `a second origin cannot inherit an active verification`() {
        val sessions = VerificationSingleFlight()
        val otherPort = target.newBuilder().port(443).build()
        assertTrue(sessions.run(target) {
            assertFalse(sessions.run(otherPort) { error("Opened a second dialog") })
            true
        })
        assertTrue(sessions.run(otherPort) { true })
    }
}
