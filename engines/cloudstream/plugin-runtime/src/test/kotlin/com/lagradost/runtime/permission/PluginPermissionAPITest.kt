package com.lagradost.runtime.permission

import org.junit.jupiter.api.Test
import java.util.prefs.Preferences
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PluginPermissionAPITest {

    @Test
    fun `Network Sockets permission does not grant unknown names`() {
        val prefs = Preferences.userRoot().node("cloudstream_desktop_permissions")
        val original = prefs.get("granted", null)
        val pluginId = "test-permission-api-unknown-name"
        try {
            PluginPermissionAPI.grantPermission(pluginId, PluginPermission.NETWORK_SOCKETS)

            assertTrue(PluginPermissionAPI.hasPermission(pluginId, PluginPermission.NETWORK_SOCKETS))
            // Class names are not permissions.
            assertFalse(PluginPermissionAPI.hasPermission(pluginId, "java.lang.Thread"))
            assertFalse(PluginPermissionAPI.hasPermission(pluginId, "com.lagradost.common.logging.AppLogger"))
        } finally {
            if (original == null) prefs.remove("granted") else prefs.put("granted", original)
        }
    }

    @Test
    fun `legacy display name socket grant cannot authorize a host class`() {
        val prefs = Preferences.userRoot().node("cloudstream_desktop_permissions")
        val original = prefs.get("granted", null)
        try {
            prefs.put("granted", """{"review-legacy":["Network Sockets"]}""")
            assertTrue(PluginPermissionAPI.hasPermission("review-legacy", PluginPermission.NETWORK_SOCKETS))
            assertFalse(PluginPermissionAPI.hasPermission("review-legacy", "com.lagradost.common.logging.AppLogger"))
            assertFalse(PluginPermissionAPI.hasPermission("review-legacy", "java.lang.Runtime"))
        } finally {
            if (original == null) prefs.remove("granted") else prefs.put("granted", original)
        }
    }

    @Test
    fun `revoke removes both stored forms of a socket grant`() {
        val prefs = Preferences.userRoot().node("cloudstream_desktop_permissions")
        val original = prefs.get("granted", null)
        try {
            prefs.put("granted", """{"review-dual-grant":["network_sockets","Network Sockets","Network Sockets"]}""")
            PluginPermissionAPI.revokePermission("review-dual-grant", PluginPermission.NETWORK_SOCKETS)
            assertFalse(PluginPermissionAPI.hasPermission("review-dual-grant", PluginPermission.NETWORK_SOCKETS))
        } finally {
            if (original == null) prefs.remove("granted") else prefs.put("granted", original)
        }
    }
}
