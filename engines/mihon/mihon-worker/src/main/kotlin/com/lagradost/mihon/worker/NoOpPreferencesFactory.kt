package com.lagradost.mihon.worker

import java.util.prefs.AbstractPreferences
import java.util.prefs.Preferences
import java.util.prefs.PreferencesFactory

class NoOpPreferencesFactory : PreferencesFactory {
    private val root = NoOpPreferences(null, "")

    override fun systemRoot(): Preferences = root

    override fun userRoot(): Preferences = root

    private class NoOpPreferences(
        parent: AbstractPreferences?,
        name: String,
    ) : AbstractPreferences(parent, name) {
        private val map = HashMap<String, String>()

        override fun putSpi(key: String, value: String) {
            map[key] = value
        }

        override fun getSpi(key: String): String? = map[key]

        override fun removeSpi(key: String) {
            map.remove(key)
        }

        override fun removeNodeSpi() {
            map.clear()
        }

        override fun keysSpi(): Array<String> = map.keys.toTypedArray()

        override fun childrenNamesSpi(): Array<String> = emptyArray()

        override fun childSpi(name: String): AbstractPreferences = NoOpPreferences(this, name)

        override fun syncSpi() {}

        override fun flushSpi() {}
    }
}
