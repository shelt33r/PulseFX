package dev.shelt33r.pulsefx.ui.theme

import android.content.Context
import dev.shelt33r.pulsefx.audio.DynamicsVariant
import dev.shelt33r.pulsefx.audio.ProcessingMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class AppLanguage(
    val code: String,
    val displayName: String
) {
    RU("ru", "Русский"),
    EN("en", "English");

    companion object {
        fun systemDefault(): AppLanguage {
            val sys = Locale.getDefault().language.lowercase(Locale.ROOT)
            return if (sys.startsWith("ru")) RU else EN
        }

        fun fromCode(code: String?): AppLanguage =
            entries.firstOrNull { it.code == code } ?: systemDefault()
    }
}

enum class PulseFontOption(
    val id: String,
    val title: String,
    val subtitle: String
) {
    NUNITO_QUICKSAND("nunito_quicksand", "Nunito + Quicksand", "Латиница и цифры из Lune, кириллица Nunito"),
    SYSTEM("system", "Системный", "Шрифт устройства по умолчанию");

    companion object {
        fun fromId(id: String?): PulseFontOption =
            entries.firstOrNull { it.id == id } ?: NUNITO_QUICKSAND
    }
}

class UiPreferencesManager(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _fontOption = MutableStateFlow(
        PulseFontOption.fromId(prefs.getString(KEY_FONT_OPTION, null))
    )
    val fontOption: StateFlow<PulseFontOption> = _fontOption.asStateFlow()

    private val _language = MutableStateFlow(
        AppLanguage.fromCode(prefs.getString(KEY_LANGUAGE, null))
    )
    val language: StateFlow<AppLanguage> = _language.asStateFlow()

    private val _oledModeEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_OLED_MODE, false)
    )
    val oledModeEnabled: StateFlow<Boolean> = _oledModeEnabled.asStateFlow()

    private val _autoSwitchProfiles = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_SWITCH_PROFILES, true)
    )
    val autoSwitchProfiles: StateFlow<Boolean> = _autoSwitchProfiles.asStateFlow()

    private val _autoBypassPulseDsp = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_BYPASS_PULSEDSP, true)
    )
    val autoBypassPulseDsp: StateFlow<Boolean> = _autoBypassPulseDsp.asStateFlow()

    private val _startOnBoot = MutableStateFlow(
        prefs.getBoolean(KEY_START_ON_BOOT, true)
    )
    val startOnBoot: StateFlow<Boolean> = _startOnBoot.asStateFlow()

    private val _bypassedPackages = MutableStateFlow(
        prefs.getStringSet(KEY_BYPASSED_PACKAGES, emptySet())?.toSet() ?: emptySet()
    )
    val bypassedPackages: StateFlow<Set<String>> = _bypassedPackages.asStateFlow()

    private val _pitchEnabledPackages = MutableStateFlow(
        prefs.getStringSet(KEY_PITCH_PACKAGES, emptySet())?.toSet() ?: emptySet()
    )
    val pitchEnabledPackages: StateFlow<Set<String>> = _pitchEnabledPackages.asStateFlow()

    private val _pitchSemitones = MutableStateFlow(
        prefs.getFloat(KEY_PITCH_SEMITONES, 0f).coerceIn(-12f, 12f)
    )
    val pitchSemitones: StateFlow<Float> = _pitchSemitones.asStateFlow()

    private val _pitchGlobalFallback = MutableStateFlow(
        prefs.getBoolean(KEY_PITCH_GLOBAL_FALLBACK, true)
    )
    val pitchGlobalFallback: StateFlow<Boolean> = _pitchGlobalFallback.asStateFlow()

    private val _processingMode = MutableStateFlow(
        ProcessingMode.fromRaw(prefs.getInt(KEY_PROCESSING_MODE, ProcessingMode.STANDARD_DYNAMICS.rawValue))
    )
    val processingMode: StateFlow<ProcessingMode> = _processingMode.asStateFlow()

    private val _dynamicsVariant = MutableStateFlow(
        DynamicsVariant.fromRaw(prefs.getInt(KEY_DYNAMICS_VARIANT, DynamicsVariant.FREQUENCY_RESOLUTION.rawValue))
    )
    val dynamicsVariant: StateFlow<DynamicsVariant> = _dynamicsVariant.asStateFlow()

    fun setFontOption(option: PulseFontOption) {
        if (_fontOption.value == option) return
        _fontOption.value = option
        prefs.edit().putString(KEY_FONT_OPTION, option.id).apply()
    }

    fun setLanguage(lang: AppLanguage) {
        if (_language.value == lang) return
        _language.value = lang
        prefs.edit().putString(KEY_LANGUAGE, lang.code).apply()
    }

    fun setOledModeEnabled(enabled: Boolean) {
        if (_oledModeEnabled.value == enabled) return
        _oledModeEnabled.value = enabled
        prefs.edit().putBoolean(KEY_OLED_MODE, enabled).apply()
    }

    fun setAutoSwitchProfiles(enabled: Boolean) {
        if (_autoSwitchProfiles.value == enabled) return
        _autoSwitchProfiles.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_SWITCH_PROFILES, enabled).apply()
    }

    fun setAutoBypassPulseDsp(enabled: Boolean) {
        if (_autoBypassPulseDsp.value == enabled) return
        _autoBypassPulseDsp.value = enabled
        prefs.edit().putBoolean(KEY_AUTO_BYPASS_PULSEDSP, enabled).apply()
    }

    fun setStartOnBoot(enabled: Boolean) {
        if (_startOnBoot.value == enabled) return
        _startOnBoot.value = enabled
        prefs.edit().putBoolean(KEY_START_ON_BOOT, enabled).apply()
    }

    fun addBypassedPackage(pkg: String) {
        val clean = pkg.trim()
        if (clean.isEmpty() || _bypassedPackages.value.contains(clean)) return
        val next = _bypassedPackages.value + clean
        _bypassedPackages.value = next
        prefs.edit().putStringSet(KEY_BYPASSED_PACKAGES, next).apply()
    }

    fun removeBypassedPackage(pkg: String) {
        if (!_bypassedPackages.value.contains(pkg)) return
        val next = _bypassedPackages.value - pkg
        _bypassedPackages.value = next
        prefs.edit().putStringSet(KEY_BYPASSED_PACKAGES, next).apply()
    }

    fun toggleBypassedPackage(pkg: String) {
        if (_bypassedPackages.value.contains(pkg)) {
            removeBypassedPackage(pkg)
        } else {
            addBypassedPackage(pkg)
        }
    }

    fun addPitchPackage(pkg: String) {
        val clean = pkg.trim()
        if (clean.isEmpty() || _pitchEnabledPackages.value.contains(clean)) return
        val next = _pitchEnabledPackages.value + clean
        _pitchEnabledPackages.value = next
        prefs.edit().putStringSet(KEY_PITCH_PACKAGES, next).apply()
    }

    fun removePitchPackage(pkg: String) {
        if (!_pitchEnabledPackages.value.contains(pkg)) return
        val next = _pitchEnabledPackages.value - pkg
        _pitchEnabledPackages.value = next
        prefs.edit().putStringSet(KEY_PITCH_PACKAGES, next).apply()
    }

    fun togglePitchPackage(pkg: String) {
        if (_pitchEnabledPackages.value.contains(pkg)) {
            removePitchPackage(pkg)
        } else {
            addPitchPackage(pkg)
        }
    }

    fun setPitchSemitones(semitones: Float) {
        val clamped = if (semitones.isFinite()) semitones.coerceIn(-12f, 12f) else 0f
        val snapped = if (kotlin.math.abs(clamped) < 0.05f) 0f else clamped
        if (_pitchSemitones.value == snapped) return
        _pitchSemitones.value = snapped
        prefs.edit().putFloat(KEY_PITCH_SEMITONES, snapped).apply()
    }

    fun setPitchGlobalFallback(enabled: Boolean) {
        if (_pitchGlobalFallback.value == enabled) return
        _pitchGlobalFallback.value = enabled
        prefs.edit().putBoolean(KEY_PITCH_GLOBAL_FALLBACK, enabled).apply()
    }

    fun setProcessingMode(mode: ProcessingMode) {
        if (_processingMode.value == mode) return
        _processingMode.value = mode
        prefs.edit().putInt(KEY_PROCESSING_MODE, mode.rawValue).apply()
    }

    fun setDynamicsVariant(variant: DynamicsVariant) {
        if (_dynamicsVariant.value == variant) return
        _dynamicsVariant.value = variant
        prefs.edit().putInt(KEY_DYNAMICS_VARIANT, variant.rawValue).apply()
    }

    private companion object {
        const val PREFS_NAME = "pulsefx_ui_prefs"
        const val KEY_FONT_OPTION = "app_font_option"
        const val KEY_LANGUAGE = "app_language"
        const val KEY_OLED_MODE = "oled_mode_enabled"
        const val KEY_AUTO_SWITCH_PROFILES = "auto_switch_profiles"
        const val KEY_AUTO_BYPASS_PULSEDSP = "auto_bypass_pulsedsp"
        const val KEY_START_ON_BOOT = "start_on_boot"
        const val KEY_BYPASSED_PACKAGES = "bypassed_packages"
        const val KEY_PITCH_PACKAGES = "pitch_enabled_packages"
        const val KEY_PITCH_SEMITONES = "pitch_semitones"
        const val KEY_PITCH_GLOBAL_FALLBACK = "pitch_global_fallback"
        const val KEY_PROCESSING_MODE = "processing_mode"
        const val KEY_DYNAMICS_VARIANT = "dynamics_variant"
    }
}
