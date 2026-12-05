package com.lagradost.mihon.runtime

import android.app.Application
import androidx.preference.CheckBoxPreference
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import androidx.preference.TwoStatePreference
import com.lagradost.mihon.ipc.MihonPreferenceSchemaDto
import com.lagradost.mihon.ipc.MihonProtocolSerializer
import eu.kanade.tachiyomi.source.ConfigurableSource
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get

object MihonPreferenceMapper {
    fun buildScreen(source: ConfigurableSource): PreferenceScreen {
        val app = Injekt.get<Application>()
        val screen = PreferenceScreen(app)
        screen.sharedPreferences = source.getSourcePreferences()
        source.setupPreferenceScreen(screen)
        return screen
    }

    fun readSchemas(source: ConfigurableSource): List<MihonPreferenceSchemaDto> {
        val screen = buildScreen(source)
        return screen.preferences.mapNotNull { pref -> toDto(source.id, pref) }
    }

    private fun toDto(
        sourceId: Long,
        pref: Preference,
    ): MihonPreferenceSchemaDto? {
        val key = pref.key?.takeIf { it.isNotBlank() } ?: return null
        val title = pref.title?.toString()?.takeIf { it.isNotBlank() } ?: key
        val summary = pref.summary?.toString()
        val currentRaw = runCatching { pref.getCurrentValue() }.getOrNull()
        return when (pref) {
            is SwitchPreferenceCompat, is CheckBoxPreference, is TwoStatePreference -> MihonPreferenceSchemaDto(
                sourceId = sourceId,
                key = key,
                type = "switch",
                title = title,
                summary = summary,
                defaultValue = (pref.defaultValue as? Boolean)?.toString() ?: "false",
                currentValue = (currentRaw as? Boolean)?.toString() ?: "false",
            )
            is ListPreference -> MihonPreferenceSchemaDto(
                sourceId = sourceId,
                key = key,
                type = "list",
                title = title,
                summary = summary,
                defaultValue = pref.defaultValue?.toString(),
                currentValue = currentRaw?.toString(),
                entries = pref.entries?.map { it.toString() }.orEmpty(),
                entryValues = pref.entryValues?.map { it.toString() }.orEmpty(),
            )
            is MultiSelectListPreference -> {
                @Suppress("UNCHECKED_CAST")
                val currentSet = (currentRaw as? Set<String>)?.toList().orEmpty()
                @Suppress("UNCHECKED_CAST")
                val defaultSet = (pref.defaultValue as? Set<String>)?.toList().orEmpty()
                MihonPreferenceSchemaDto(
                    sourceId = sourceId,
                    key = key,
                    type = "multi_select",
                    title = title,
                    summary = summary,
                    defaultValue = MihonProtocolSerializer.encode(defaultSet),
                    currentValue = MihonProtocolSerializer.encode(currentSet),
                    entries = pref.entries?.map { it.toString() }.orEmpty(),
                    entryValues = pref.entryValues?.map { it.toString() }.orEmpty(),
                )
            }
            is EditTextPreference -> MihonPreferenceSchemaDto(
                sourceId = sourceId,
                key = key,
                type = "text",
                title = title,
                summary = summary,
                defaultValue = pref.defaultValue?.toString() ?: "",
                currentValue = currentRaw?.toString() ?: "",
            )
            else -> null
        }
    }

    fun applyPreference(
        source: ConfigurableSource,
        key: String,
        valueJson: String,
    ): Boolean {
        val screen = buildScreen(source)
        val pref = screen.preferences.firstOrNull { it.key == key } ?: return false
        val typedValue: Any = when (pref) {
            is TwoStatePreference -> MihonProtocolSerializer.decode<Boolean>(valueJson)
            is MultiSelectListPreference -> MihonProtocolSerializer.decode<List<String>>(valueJson).toSet()
            else -> runCatching { MihonProtocolSerializer.decode<String>(valueJson) }.getOrElse { valueJson }
        }
        val accepted = pref.callChangeListener(typedValue)
        if (accepted) {
            pref.saveNewValue(typedValue)
        }
        return accepted
    }
}
