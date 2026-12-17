package com.lagradost.cloudstream3.desktop.player

import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Assumptions
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertTrue

/**
 * Integration test — requires libmpv-2.dll to be present.
 * Run manually with: ./gradlew :desktop-app:nativeTest
 * Excluded from the standard non-native test run via @Tag("native").
 */
@Tag("native")
class MpvEventTest {
    @Test
    fun testMpvEventLoopAndJnaMapping() {
        val requireMpv = System.getenv("CI")?.equals("true", ignoreCase = true) == true ||
            System.getProperty("cloudstream.requireMpv")?.equals("true", ignoreCase = true) == true

        if (!MpvLibrary.isAvailable) {
            if (requireMpv) {
                fail<Unit>("libmpv-2.dll must be available when CI=true or -Dcloudstream.requireMpv=true")
            } else {
                Assumptions.assumeTrue(false, "libmpv-2.dll not present locally; pass -Dcloudstream.requireMpv=true to require")
            }
        }

        val lib = MpvLibrary.INSTANCE
        com.lagradost.cloudstream3.desktop.platform.player.DesktopPlayerNativeHost.current.onBeforeMpvInit()
        val mpv = lib.mpv_create()
        if (mpv == null) {
            throw RuntimeException("mpv_create failed! Returning null.")
        }

        try {
            MpvLibrary.INSTANCE.mpv_set_option_string(mpv, "vo", "null")
            MpvLibrary.INSTANCE.mpv_set_option_string(mpv, "ao", "null")
            MpvLibrary.INSTANCE.mpv_set_option_string(mpv, "config", "no")

            val initRes = MpvLibrary.INSTANCE.mpv_initialize(mpv)
            assertTrue(initRes >= 0, "mpv_initialize failed")

            // 1 is MPV_FORMAT_STRING
            MpvLibrary.INSTANCE.mpv_observe_property(mpv, 42L, "volume", 1)

            // Change the volume to trigger an event
            MpvLibrary.INSTANCE.mpv_set_property_string(mpv, "volume", "50.0")

            var foundVolumeEvent = false
            for (i in 0..10) {
                val eventPtr = MpvLibrary.INSTANCE.mpv_wait_event(mpv, 1.0)
                if (eventPtr == null) break

                val event = MpvLibrary.MpvEvent(eventPtr)

                // MPV_EVENT_PROPERTY_CHANGE = 22
                if (event.event_id == 22 && event.reply_userdata == 42L) {
                    val propPtr = event.data
                    if (propPtr != null) {
                        val prop = MpvLibrary.MpvEventProperty(propPtr)
                        if (prop.name == "volume") {
                            foundVolumeEvent = true
                            // Data is char** for MPV_FORMAT_STRING
                            if (prop.format == 1 && prop.data != null) {
                                val stringPtr = prop.data!!.getPointer(0)
                                stringPtr.getString(0)
                            }
                        }
                    }
                }
            }

            assertTrue(foundVolumeEvent, "Failed to catch MPV_EVENT_PROPERTY_CHANGE for volume")
        } finally {
            MpvLibrary.INSTANCE.mpv_terminate_destroy(mpv)
        }
    }
}
