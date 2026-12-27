package dev.shelt33r.pulsefx.audio

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

enum class ProcessingMode(val rawValue: Int) {
    STANDARD_DYNAMICS(0),
    FULL_COREDSP(1);

    companion object {
        fun fromRaw(raw: Int): ProcessingMode =
            entries.firstOrNull { it.rawValue == raw } ?: STANDARD_DYNAMICS
    }
}

data class CompressorPresetParams(
    val thresholdDb: Float,
    val ratio: Float,
    val attackMs: Float,
    val releaseMs: Float,
    val mix: Float
)

enum class BuiltInCompressorPreset(val rawValue: Int, val title: String) {
    ROUGH_RIDER_PUNCH(0, "RoughRider Punch"),
    WARM_GLUE(1, "Warm Glue"),
    VOCAL_PRESS(2, "Vocal Press"),
    HEAVY_SMASH(3, "Heavy Smash");

    fun defaultParams(): CompressorPresetParams = when (this) {
        ROUGH_RIDER_PUNCH -> CompressorPresetParams(-20f, 2.0f, 50f, 80f, 0.50f)
        WARM_GLUE -> CompressorPresetParams(-14f, 2.5f, 20f, 140f, 0.80f)
        VOCAL_PRESS -> CompressorPresetParams(-18f, 3.5f, 8f, 100f, 0.90f)
        HEAVY_SMASH -> CompressorPresetParams(-22f, 7.0f, 3f, 60f, 0.90f)
    }

    companion object {
        fun fromRaw(raw: Int): BuiltInCompressorPreset =
            entries.firstOrNull { it.rawValue == raw } ?: ROUGH_RIDER_PUNCH
    }
}

data class DSPSettings(
    val preampDb: Float = 0.0f,
    val compressorPreset: BuiltInCompressorPreset = BuiltInCompressorPreset.ROUGH_RIDER_PUNCH,
    val compressorBypass: Boolean = true,
    val compressorThresholdDb: Float = -20.0f,
    val compressorRatio: Float = 2.0f,
    val compressorAttackMs: Float = 50.0f,
    val compressorReleaseMs: Float = 80.0f,
    val compressorMakeupDb: Float = 4.0f,
    val compressorSidechainHpfHz: Float = 160.0f,
    val compressorMix: Float = 0.50f,
    val compressorOutputDb: Float = 0.0f,
    val postEqOutputDb: Float = 0.0f,
    val eqBypass: Boolean = false,
    val eqBands: List<Float> = List(10) { 0.0f },
    val limiterEnabled: Boolean = false,
    val stereoWidth: Float = 1.00f,
    val globalBypass: Boolean = false
) {
    val isEqFlat: Boolean
        get() = eqBands.all { abs(it) < 0.05f }

    val isZeroCpuBypass: Boolean
        get() = compressorBypass &&
            (eqBypass || isEqFlat) &&
            abs(stereoWidth - 1.0f) < 0.005f &&
            !limiterEnabled &&
            abs(preampDb) < 0.01f &&
            abs(postEqOutputDb) < 0.01f

    fun toJson(): JSONObject = JSONObject().apply {
        put("preampDb", preampDb.toDouble())
        put("compressorPreset", compressorPreset.rawValue)
        put("compressorBypass", compressorBypass)
        put("compressorThresholdDb", compressorThresholdDb.toDouble())
        put("compressorRatio", compressorRatio.toDouble())
        put("compressorAttackMs", compressorAttackMs.toDouble())
        put("compressorReleaseMs", compressorReleaseMs.toDouble())
        put("compressorMakeupDb", compressorMakeupDb.toDouble())
        put("compressorSidechainHpfHz", compressorSidechainHpfHz.toDouble())
        put("compressorMix", compressorMix.toDouble())
        put("compressorOutputDb", compressorOutputDb.toDouble())
        put("postEqOutputDb", postEqOutputDb.toDouble())
        put("eqBypass", eqBypass)
        put("eqBands", JSONArray().apply { eqBands.forEach { put(it.toDouble()) } })
        put("limiterEnabled", limiterEnabled)
        put("stereoWidth", stereoWidth.toDouble())
        put("globalBypass", globalBypass)
    }

    fun save(context: Context) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, toJson().toString())
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "pulsefx_dsp_prefs"
        private const val KEY_JSON = "settings_v1"
        private const val KEY_THRESH_MIGRATED_V2 = "migrated_default_thresh_v2"

        val eqFrequencies: List<String> = listOf(
            "32", "64", "125", "250", "500", "1k", "2k", "4k", "8k", "16k"
        )

        val eqCenterFrequenciesHz: FloatArray = floatArrayOf(
            32f, 64f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f
        )

        fun fromJson(obj: JSONObject): DSPSettings {
            val preset = BuiltInCompressorPreset.fromRaw(obj.optInt("compressorPreset", 0))
            val defaults = preset.defaultParams()
            val bandsArr = obj.optJSONArray("eqBands")
            val bands = if (bandsArr != null && bandsArr.length() == 10) {
                List(10) { i ->
                    val v = bandsArr.optDouble(i, 0.0).toFloat()
                    if (v.isFinite()) v.coerceIn(-12f, 12f) else 0f
                }
            } else {
                List(10) { 0.0f }
            }
            return DSPSettings(
                preampDb = obj.optDouble("preampDb", 0.0).toFloat().let { if (it.isFinite()) it.coerceIn(-12f, 12f) else 0f },
                compressorPreset = preset,
                compressorBypass = obj.optBoolean("compressorBypass", true),
                compressorThresholdDb = obj.optDouble("compressorThresholdDb", defaults.thresholdDb.toDouble()).toFloat().coerceIn(-40f, 0f),
                compressorRatio = obj.optDouble("compressorRatio", defaults.ratio.toDouble()).toFloat().coerceIn(1f, 20f),
                compressorAttackMs = obj.optDouble("compressorAttackMs", defaults.attackMs.toDouble()).toFloat().coerceIn(1f, 100f),
                compressorReleaseMs = obj.optDouble("compressorReleaseMs", defaults.releaseMs.toDouble()).toFloat().coerceIn(10f, 500f),
                compressorMakeupDb = obj.optDouble("compressorMakeupDb", 4.0).toFloat().coerceIn(-12f, 24f),
                compressorSidechainHpfHz = obj.optDouble("compressorSidechainHpfHz", 160.0).toFloat().coerceIn(20f, 500f),
                compressorMix = obj.optDouble("compressorMix", defaults.mix.toDouble()).toFloat().coerceIn(0f, 1f),
                compressorOutputDb = obj.optDouble("compressorOutputDb", 0.0).toFloat().coerceIn(-18f, 12f),
                postEqOutputDb = obj.optDouble("postEqOutputDb", 0.0).toFloat().coerceIn(-18f, 12f),
                eqBypass = obj.optBoolean("eqBypass", false),
                eqBands = bands,
                limiterEnabled = obj.optBoolean("limiterEnabled", false),
                stereoWidth = obj.optDouble("stereoWidth", 1.0).toFloat().let { if (it.isFinite()) it.coerceIn(0f, 2f) else 1.0f },
                globalBypass = obj.optBoolean("globalBypass", false)
            )
        }

        fun load(context: Context): DSPSettings {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val raw = prefs.getString(KEY_JSON, null) ?: run {
                prefs.edit().putBoolean(KEY_THRESH_MIGRATED_V2, true).apply()
                return DSPSettings()
            }
            val loaded = try {
                fromJson(JSONObject(raw))
            } catch (_: Throwable) {
                DSPSettings()
            }
            if (!prefs.getBoolean(KEY_THRESH_MIGRATED_V2, false)) {
                val migrated = if (
                    loaded.compressorPreset == BuiltInCompressorPreset.ROUGH_RIDER_PUNCH &&
                    loaded.compressorThresholdDb in -16.5f..-15.0f
                ) {
                    loaded.copy(compressorThresholdDb = -20.0f)
                } else {
                    loaded
                }
                migrated.save(context)
                prefs.edit().putBoolean(KEY_THRESH_MIGRATED_V2, true).apply()
                return migrated
            }
            return loaded
        }
    }
}
