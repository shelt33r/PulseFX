package dev.shelt33r.pulsefx.profiles

import android.content.Context
import dev.shelt33r.pulsefx.audio.BuiltInCompressorPreset
import dev.shelt33r.pulsefx.audio.DSPSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.util.UUID

data class AudioProfile(
    val id: String,
    val name: String,
    val settings: DSPSettings,
    val isBuiltIn: Boolean = false,
    val isAutoEq: Boolean = false
)

/**
 * Manages built-in, custom, and AutoEq presets, plus automatic device-to-preset bindings
 * and full JSON backup export/import.
 */
class ProfileManager(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _profiles = MutableStateFlow<List<AudioProfile>>(loadProfiles())
    val profiles: StateFlow<List<AudioProfile>> = _profiles.asStateFlow()

    private val _deviceBindings = MutableStateFlow<Map<String, String>>(loadBindings())
    val deviceBindings: StateFlow<Map<String, String>> = _deviceBindings.asStateFlow()

    private val _activeProfileId = MutableStateFlow<String?>(prefs.getString(KEY_ACTIVE_PROFILE_ID, "builtin_flat"))
    val activeProfileId: StateFlow<String?> = _activeProfileId.asStateFlow()

    fun getProfileById(id: String?): AudioProfile? =
        if (id == null) null else _profiles.value.firstOrNull { it.id == id }

    fun setActiveProfileId(id: String?) {
        _activeProfileId.value = id
        prefs.edit().putString(KEY_ACTIVE_PROFILE_ID, id).apply()
    }

    fun saveCustomProfile(name: String, settings: DSPSettings, isAutoEq: Boolean = false): AudioProfile {
        val cleanName = name.trim().ifBlank { "Preset ${_profiles.value.size + 1}" }
        val profile = AudioProfile(
            id = "custom_${UUID.randomUUID().toString().take(8)}",
            name = cleanName,
            settings = settings.copy(globalBypass = false),
            isBuiltIn = false,
            isAutoEq = isAutoEq
        )
        val updated = _profiles.value + profile
        _profiles.value = updated
        persistProfiles(updated)
        setActiveProfileId(profile.id)
        return profile
    }

    fun deleteProfile(id: String) {
        val target = _profiles.value.firstOrNull { it.id == id } ?: return
        if (target.isBuiltIn) return
        val updated = _profiles.value.filterNot { it.id == id }
        _profiles.value = updated
        persistProfiles(updated)

        val cleanedBindings = _deviceBindings.value.filterValues { it != id }
        if (cleanedBindings.size != _deviceBindings.value.size) {
            _deviceBindings.value = cleanedBindings
            persistBindings(cleanedBindings)
        }
        if (_activeProfileId.value == id) {
            setActiveProfileId("builtin_flat")
        }
    }

    fun bindProfileToDevice(deviceKey: String, profileId: String) {
        val updated = _deviceBindings.value.toMutableMap().apply {
            this[deviceKey] = profileId
        }
        _deviceBindings.value = updated
        persistBindings(updated)
    }

    fun unbindDevice(deviceKey: String) {
        val updated = _deviceBindings.value.toMutableMap().apply {
            remove(deviceKey)
        }
        _deviceBindings.value = updated
        persistBindings(updated)
    }

    fun profileForDevice(deviceKey: String): AudioProfile? {
        val boundId = _deviceBindings.value[deviceKey] ?: return null
        return getProfileById(boundId)
    }

    fun exportBackupJson(currentDsp: DSPSettings, languageCode: String, oledMode: Boolean): String {
        val root = JSONObject().apply {
            put("app", "PulseFX")
            put("schemaVersion", 1)
            put("exportedAt", Instant.now().toString())
            put("dspSettings", currentDsp.toJson())
            put("ui", JSONObject().apply {
                put("language", languageCode)
                put("oledMode", oledMode)
            })
            put("customProfiles", JSONArray().apply {
                _profiles.value.filter { !it.isBuiltIn }.forEach { profile ->
                    put(JSONObject().apply {
                        put("id", profile.id)
                        put("name", profile.name)
                        put("isAutoEq", profile.isAutoEq)
                        put("settings", profile.settings.toJson())
                    })
                }
            })
            put("deviceBindings", JSONObject().apply {
                _deviceBindings.value.forEach { (k, v) -> put(k, v) }
            })
        }
        return root.toString(2)
    }

    fun importBackupJson(rawJson: String): DSPSettings? {
        return try {
            val root = JSONObject(rawJson)
            val customArr = root.optJSONArray("customProfiles")
            val importedCustoms = mutableListOf<AudioProfile>()
            if (customArr != null) {
                for (i in 0 until customArr.length()) {
                    val obj = customArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { "custom_${UUID.randomUUID().toString().take(8)}" }
                    val name = obj.optString("name").ifBlank { "Imported ${i + 1}" }
                    val isAutoEq = obj.optBoolean("isAutoEq", false)
                    val sObj = obj.optJSONObject("settings") ?: continue
                    importedCustoms.add(
                        AudioProfile(
                            id = id,
                            name = name,
                            settings = DSPSettings.fromJson(sObj),
                            isBuiltIn = false,
                            isAutoEq = isAutoEq
                        )
                    )
                }
                val merged = builtInProfiles() + importedCustoms
                _profiles.value = merged
                persistProfiles(merged)
            }

            val bindObj = root.optJSONObject("deviceBindings")
            if (bindObj != null) {
                val map = mutableMapOf<String, String>()
                bindObj.keys().forEach { key ->
                    val value = bindObj.optString(key)
                    if (value.isNotBlank()) map[key] = value
                }
                _deviceBindings.value = map
                persistBindings(map)
            }

            val dspObj = root.optJSONObject("dspSettings")
            if (dspObj != null) DSPSettings.fromJson(dspObj) else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun loadProfiles(): List<AudioProfile> {
        val raw = prefs.getString(KEY_CUSTOM_PROFILES, null) ?: return builtInProfiles()
        val custom = mutableListOf<AudioProfile>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val id = obj.optString("id")
                if (id.isBlank()) continue
                val name = obj.optString("name").ifBlank { "Preset" }
                val isAutoEq = obj.optBoolean("isAutoEq", false)
                val settingsObj = obj.optJSONObject("settings") ?: continue
                custom.add(
                    AudioProfile(
                        id = id,
                        name = name,
                        settings = DSPSettings.fromJson(settingsObj),
                        isBuiltIn = false,
                        isAutoEq = isAutoEq
                    )
                )
            }
        } catch (_: Throwable) {
        }
        return builtInProfiles() + custom
    }

    private fun persistProfiles(all: List<AudioProfile>) {
        val arr = JSONArray()
        all.filter { !it.isBuiltIn }.forEach { profile ->
            arr.put(JSONObject().apply {
                put("id", profile.id)
                put("name", profile.name)
                put("isAutoEq", profile.isAutoEq)
                put("settings", profile.settings.toJson())
            })
        }
        prefs.edit().putString(KEY_CUSTOM_PROFILES, arr.toString()).apply()
    }

    private fun loadBindings(): Map<String, String> {
        val raw = prefs.getString(KEY_DEVICE_BINDINGS, null) ?: return emptyMap()
        return try {
            val obj = JSONObject(raw)
            val out = mutableMapOf<String, String>()
            obj.keys().forEach { k ->
                val v = obj.optString(k)
                if (v.isNotBlank()) out[k] = v
            }
            out
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    private fun persistBindings(bindings: Map<String, String>) {
        val obj = JSONObject()
        bindings.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_DEVICE_BINDINGS, obj.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "pulsefx_profiles_prefs"
        private const val KEY_CUSTOM_PROFILES = "custom_profiles_v1"
        private const val KEY_DEVICE_BINDINGS = "device_bindings_v1"
        private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"

        fun builtInProfiles(): List<AudioProfile> = listOf(
            AudioProfile(
                id = "builtin_flat",
                name = "Flat (Zero-CPU)",
                settings = DSPSettings(
                    compressorBypass = true,
                    eqBypass = false,
                    eqBands = List(10) { 0f },
                    stereoWidth = 1.0f,
                    limiterEnabled = false
                ),
                isBuiltIn = true
            ),
            AudioProfile(
                id = "builtin_studio",
                name = "Studio Punch",
                settings = DSPSettings(
                    compressorPreset = BuiltInCompressorPreset.ROUGH_RIDER_PUNCH,
                    compressorBypass = false,
                    eqBands = listOf(1.5f, 1.0f, 0f, -0.5f, 0f, 0.5f, 1.0f, 1.5f, 1.0f, 0.5f),
                    limiterEnabled = true
                ),
                isBuiltIn = true
            ),
            AudioProfile(
                id = "builtin_vocal",
                name = "Warm Vocal",
                settings = DSPSettings(
                    compressorPreset = BuiltInCompressorPreset.VOCAL_PRESS,
                    compressorBypass = false,
                    compressorThresholdDb = -18f,
                    compressorRatio = 3.5f,
                    compressorAttackMs = 8f,
                    compressorReleaseMs = 100f,
                    compressorMix = 0.85f,
                    eqBands = listOf(-2f, -1f, 0f, 1.5f, 3f, 3.5f, 2f, 0.5f, 0f, 0f),
                    limiterEnabled = true
                ),
                isBuiltIn = true
            ),
            AudioProfile(
                id = "builtin_bass",
                name = "Bass+",
                settings = DSPSettings(
                    preampDb = -2.5f,
                    compressorBypass = true,
                    eqBands = listOf(5f, 4f, 2.5f, 1f, 0f, 0f, 0f, 0f, 0f, 0f),
                    limiterEnabled = true
                ),
                isBuiltIn = true
            ),
            AudioProfile(
                id = "builtin_club",
                name = "Club",
                settings = DSPSettings(
                    preampDb = -2.0f,
                    compressorPreset = BuiltInCompressorPreset.WARM_GLUE,
                    compressorBypass = false,
                    eqBands = listOf(4f, 3f, 1f, 0f, -1f, 0f, 1.5f, 2.5f, 3f, 2f),
                    stereoWidth = 1.15f,
                    limiterEnabled = true
                ),
                isBuiltIn = true
            )
        )
    }
}
