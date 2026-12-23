package com.lagradost.runtime.permission

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.module.kotlin.jacksonObjectMapper
import java.util.concurrent.ConcurrentHashMap
import java.util.prefs.Preferences

/**
 * Clean management interface for inspecting and modifying plugin security permissions.
 */
interface PluginPermissionHandler {
    fun hasPermission(pluginId: String, permission: PluginPermission): Boolean
    fun hasPermission(pluginId: String, permissionName: String): Boolean
    fun grantPermission(pluginId: String, permission: PluginPermission)
    fun grantPermission(pluginId: String, permissionName: String)
    fun revokePermission(pluginId: String, permission: PluginPermission)
    fun getGrantedPermissions(pluginId: String): Set<PluginPermission>
}

/**
 * Singleton implementation of PluginPermissionHandler backed by thread-safe persistent preferences.
 */
object PluginPermissionAPI : PluginPermissionHandler {
    private val mapper = jacksonObjectMapper()
    private val prefs = Preferences.userRoot().node("cloudstream_desktop_permissions")

    override fun hasPermission(pluginId: String, permission: PluginPermission): Boolean {
        val grantedMap = getGrantedMap()
        val pluginPermissions = grantedMap[pluginId] ?: return false
        return pluginPermissions.contains(permission.id) || pluginPermissions.contains(permission.displayName)
    }

    override fun hasPermission(pluginId: String, permissionName: String): Boolean {
        val perm = PluginPermission.fromIdOrName(permissionName)
        if (perm != null) {
            return hasPermission(pluginId, perm)
        }
        // Custom or legacy string permissions not in the enum: exact match only.
        val grantedMap = getGrantedMap()
        val pluginPermissions = grantedMap[pluginId] ?: return false
        return pluginPermissions.contains(permissionName)
    }

    override fun grantPermission(pluginId: String, permission: PluginPermission) {
        grantPermissionInternal(pluginId, permission.id)
        println("[Security API] Granted permission '${permission.displayName}' to plugin $pluginId")
    }

    override fun grantPermission(pluginId: String, permissionName: String) {
        val perm = PluginPermission.fromIdOrName(permissionName)
        if (perm != null) {
            grantPermission(pluginId, perm)
        } else {
            grantPermissionInternal(pluginId, permissionName)
            println("[Security API] Granted legacy permission '$permissionName' to plugin $pluginId")
        }
    }

    @Synchronized
    override fun revokePermission(pluginId: String, permission: PluginPermission) {
        val grantedMap = getGrantedMap()
        val pluginPermissions = grantedMap[pluginId] ?: return
        if (pluginPermissions.removeAll { it == permission.id || it == permission.displayName }) {
            grantedMap[pluginId] = pluginPermissions
            saveGrantedMap(grantedMap)
            println("[Security API] Revoked permission '${permission.displayName}' from plugin $pluginId")
        }
    }

    override fun getGrantedPermissions(pluginId: String): Set<PluginPermission> {
        val grantedMap = getGrantedMap()
        val rawList = grantedMap[pluginId] ?: return emptySet()
        return rawList.mapNotNull { PluginPermission.fromIdOrName(it) }.toSet()
    }

    @Synchronized
    private fun grantPermissionInternal(pluginId: String, permString: String) {
        val grantedMap = getGrantedMap()
        val pluginPermissions = grantedMap[pluginId] ?: mutableListOf()
        if (!pluginPermissions.contains(permString)) {
            pluginPermissions.add(permString)
            grantedMap[pluginId] = pluginPermissions
            saveGrantedMap(grantedMap)
        }
    }

    private fun getGrantedMap(): ConcurrentHashMap<String, MutableList<String>> {
        val json = prefs.get("granted", "{}")
        return try {
            mapper.readValue(json, object : TypeReference<ConcurrentHashMap<String, MutableList<String>>>() {})
        } catch (e: Exception) {
            ConcurrentHashMap()
        }
    }

    private fun saveGrantedMap(map: ConcurrentHashMap<String, MutableList<String>>) {
        try {
            prefs.put("granted", mapper.writeValueAsString(map))
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }
}
