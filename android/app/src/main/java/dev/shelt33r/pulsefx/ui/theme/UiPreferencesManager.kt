package dev.shelt33r.pulsefx.ui.theme

import android.content.Context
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
    ONEST("onest", "Onest", "Современный UI-гротеск под русский и латиницу"),
    NUNITO("nunito", "Nunito", "Округлый гротеск с полной кириллицей"),
    NUNITO_QUICKSAND("nunito_quicksand", "Nunito + Quicksand", "Латиница и цифры из Lune, кириллица Nunito"),
    GOOGLE_SANS_FLEX("google_sans_flex", "Google Sans Flex Plus", "Современный геометрический шрифт Google"),
    INTER("inter", "Inter", "Чёткий UI-гротеск в духе Apple SF Pro"),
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

    private val _backdropBlurEnabled = MutableStateFlow(
        prefs.getBoolean(KEY_BACKDROP_BLUR, true)
    )
    val backdropBlurEnabled: StateFlow<Boolean> = _backdropBlurEnabled.asStateFlow()

    private val _backdropDarkness = MutableStateFlow(
        prefs.getFloat(KEY_BACKDROP_DARKNESS, 1.15f).coerceIn(0f, 2.5f)
    )
    val backdropDarkness: StateFlow<Float> = _backdropDarkness.asStateFlow()

    private val _autoSwitchProfiles = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_SWITCH_PROFILES, true)
    )
    val autoSwitchProfiles: StateFlow<Boolean> = _autoSwitchProfiles.asStateFlow()

    private val _autoBypassPulseDsp = MutableStateFlow(
        prefs.getBoolean(KEY_AUTO_BYPASS_PULSEDSP, true)
    )
    val autoBypassPulseDsp: StateFlow<Boolean> = _autoBypassPulseDsp.asStateFlow()

    private val _processingMode = MutableStateFlow(
        ProcessingMode.fromRaw(prefs.getInt(KEY_PROCESSING_MODE, ProcessingMode.STANDARD_DYNAMICS.rawValue))
    )
    val processingMode: StateFlow<ProcessingMode> = _processingMode.asStateFlow()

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

    fun setBackdropBlurEnabled(enabled: Boolean) {
        if (_backdropBlurEnabled.value == enabled) return
        _backdropBlurEnabled.value = enabled
        prefs.edit().putBoolean(KEY_BACKDROP_BLUR, enabled).apply()
    }

    fun setBackdropDarkness(darkness: Float) {
        val clamped = darkness.coerceIn(0f, 2.5f)
        if (_backdropDarkness.value == clamped) return
        _backdropDarkness.value = clamped
        prefs.edit().putFloat(KEY_BACKDROP_DARKNESS, clamped).apply()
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

    fun setProcessingMode(mode: ProcessingMode) {
        if (_processingMode.value == mode) return
        _processingMode.value = mode
        prefs.edit().putInt(KEY_PROCESSING_MODE, mode.rawValue).apply()
    }

    private companion object {
        const val PREFS_NAME = "pulsefx_ui_prefs"
        const val KEY_FONT_OPTION = "app_font_option"
        const val KEY_LANGUAGE = "app_language"
        const val KEY_OLED_MODE = "oled_mode_enabled"
        const val KEY_BACKDROP_BLUR = "backdrop_blur_enabled"
        const val KEY_BACKDROP_DARKNESS = "backdrop_darkness"
        const val KEY_AUTO_SWITCH_PROFILES = "auto_switch_profiles"
        const val KEY_AUTO_BYPASS_PULSEDSP = "auto_bypass_pulsedsp"
        const val KEY_PROCESSING_MODE = "processing_mode"
    }
}
