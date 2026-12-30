package dev.shelt33r.pulsefx.audio

import android.media.audiofx.AudioEffect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.reflect.Constructor
import java.lang.reflect.Method
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

data class NativeModuleDiagnostics(
    val moduleInstalled: Boolean = false,
    val attached: Boolean = false,
    val enabled: Boolean = false,
    val sampleRate: Float = 48000f,
    val isZeroCpuBypass: Boolean = true,
    val apiVersion: Int = 0,
    val pitchStatus: String = "Off",
    val lastError: String? = null
)

/**
 * Zero-Root runtime client for the system-wide PulseFX CoreDSP AudioFlinger effect
 * (`libpulsefx_effect.so`). Uses only standard Android [AudioEffect] APIs on
 * Global Session 0 — no libsu, Shizuku, MediaProjection, AudioRecord/AudioTrack,
 * or SessionMuter required at runtime.
 */
class NativeModuleEngine {

    private var effect: AudioEffect? = null
    private val pitchEffects = LinkedHashMap<Int, AudioEffect>()
    private var setParameterMethod: Method? = null
    private var getParameterMethod: Method? = null
    private var lastGlobalPitchSemitones: Float = 0f
    private var lastSessionPitchSemitones: Float = 0f

    private val _diagnostics = MutableStateFlow(NativeModuleDiagnostics())
    val diagnostics: StateFlow<NativeModuleDiagnostics> = _diagnostics.asStateFlow()

    private val _isInstalled = MutableStateFlow(false)
    val isInstalled: StateFlow<Boolean> = _isInstalled.asStateFlow()

    val isAttached: Boolean
        get() = effect != null

    fun refreshModuleAvailability(): Boolean {
        val found = runCatching {
            AudioEffect.queryEffects()?.any { it.uuid == EFFECT_UUID } == true
        }.getOrDefault(false)
        _isInstalled.value = found
        _diagnostics.value = _diagnostics.value.copy(moduleInstalled = found)
        return found
    }

    fun start(settings: DSPSettings): Boolean {
        if (!refreshModuleAvailability()) {
            _diagnostics.value = NativeModuleDiagnostics(
                moduleInstalled = false,
                attached = false,
                enabled = false,
                lastError = "CoreDSP module not installed"
            )
            return false
        }

        if (effect == null) {
            val created = createGlobalEffect()
            if (created == null) {
                _diagnostics.value = NativeModuleDiagnostics(
                    moduleInstalled = true,
                    attached = false,
                    enabled = false,
                    lastError = "Failed to attach AudioEffect on Global Session 0"
                )
                return false
            }
            effect = created
        }

        applySettings(settings)

        val enableOk = runCatching {
            effect?.enabled = !settings.globalBypass
        }.isSuccess

        val sampleRate = queryFloatParam(PARAM_GET_SAMPLE_RATE, 48000f)
        val zeroCpu = queryIntParam(PARAM_GET_ZERO_CPU_BYPASS, if (settings.isZeroCpuBypass) 1 else 0) != 0
        val apiVer = queryIntParam(PARAM_GET_API_VERSION, 0)

        _diagnostics.value = NativeModuleDiagnostics(
            moduleInstalled = true,
            attached = effect != null,
            enabled = enableOk && !settings.globalBypass,
            sampleRate = sampleRate,
            isZeroCpuBypass = zeroCpu || settings.globalBypass,
            apiVersion = apiVer,
            lastError = if (enableOk) null else "Failed to enable CoreDSP module"
        )
        return effect != null
    }

    fun stop() {
        releaseAllPitchEffects()
        lastGlobalPitchSemitones = 0f
        lastSessionPitchSemitones = 0f
        val fx = effect
        effect = null
        if (fx != null) {
            runCatching { fx.enabled = false }
            runCatching { fx.release() }
        }
        _diagnostics.value = _diagnostics.value.copy(
            attached = false,
            enabled = false
        )
    }

    /**
     * Applies per-session pitch shifting (primary) and optional Global Session 0 fallback.
     * Per-session instances bypass EQ/compressor/limiter/etc. so only PitchShifter runs,
     * avoiding double processing with the global Session 0 instance.
     */
    fun syncPitch(
        targetSessions: Set<Int>,
        semitones: Float,
        globalFallbackSemitones: Float,
        reasonIfIdle: String = "Off"
    ) {
        val safeGlobal = if (kotlin.math.abs(globalFallbackSemitones) < 0.01f) 0f else globalFallbackSemitones.coerceIn(-12f, 12f)
        val safeSession = if (kotlin.math.abs(semitones) < 0.01f) 0f else semitones.coerceIn(-12f, 12f)

        var globalStatus: String? = null
        if (effect != null && (safeGlobal != lastGlobalPitchSemitones || (safeGlobal != 0f && lastGlobalPitchSemitones == 0f))) {
            val ok = setFloatParam(PARAM_PITCH_SEMITONES, safeGlobal)
            if (ok) {
                lastGlobalPitchSemitones = safeGlobal
                if (safeGlobal != 0f) {
                    globalStatus = "Global (${formatSt(safeGlobal)})"
                }
            } else {
                lastGlobalPitchSemitones = 0f
                if (safeGlobal != 0f) {
                    globalStatus = "ERR: module rejected 0x0014 (update module)"
                }
            }
        } else if (effect != null && safeGlobal != 0f) {
            globalStatus = "Global (${formatSt(safeGlobal)})"
        }

        if (safeSession == 0f || targetSessions.isEmpty()) {
            releaseAllPitchEffects()
            lastSessionPitchSemitones = 0f
            _diagnostics.value = _diagnostics.value.copy(
                pitchStatus = globalStatus ?: reasonIfIdle
            )
            return
        }

        val validTargets = targetSessions.filter { it > 0 }.toSet()
        val toRemove = pitchEffects.keys.filter { it !in validTargets }
        toRemove.forEach { sessionId ->
            pitchEffects.remove(sessionId)?.let { fx ->
                runCatching { fx.enabled = false }
                runCatching { fx.release() }
            }
        }

        var rejectedParam = false
        var attachFailed = false
        for (sessionId in validTargets) {
            val existing = pitchEffects[sessionId]
            if (existing != null) {
                if (safeSession != lastSessionPitchSemitones) {
                    val ok = setFloatParamOn(existing, PARAM_PITCH_SEMITONES, safeSession)
                    if (!ok) rejectedParam = true
                }
            } else {
                val created = createEffect(sessionId)
                if (created == null) {
                    attachFailed = true
                    continue
                }
                val paramOk = configurePitchOnlyInstance(created, safeSession)
                if (!paramOk) {
                    rejectedParam = true
                    runCatching { created.enabled = false }
                    runCatching { created.release() }
                    continue
                }
                runCatching { created.enabled = true }
                pitchEffects[sessionId] = created
            }
        }

        val status = when {
            pitchEffects.isNotEmpty() -> {
                lastSessionPitchSemitones = safeSession
                "Session ${pitchEffects.keys.sorted().joinToString(",")} (${formatSt(safeSession)})"
            }
            rejectedParam -> {
                lastSessionPitchSemitones = 0f
                "ERR: module rejected 0x0014 (update module)"
            }
            attachFailed -> {
                lastSessionPitchSemitones = 0f
                "ERR: session attach failed"
            }
            else -> {
                lastSessionPitchSemitones = 0f
                reasonIfIdle
            }
        }
        _diagnostics.value = _diagnostics.value.copy(pitchStatus = status)
    }

    private fun formatSt(v: Float): String = String.format(java.util.Locale.US, "%+.1f st", v)

    private fun configurePitchOnlyInstance(fx: AudioEffect, semitones: Float): Boolean {
        setIntParamOn(fx, PARAM_GLOBAL_BYPASS, 0)
        setFloatParamOn(fx, PARAM_PREAMP_DB, 0f)
        setIntParamOn(fx, PARAM_COMP_BYPASS, 1)
        setIntParamOn(fx, PARAM_EQ_BYPASS, 1)
        setFloatParamOn(fx, PARAM_POST_EQ_OUTPUT_DB, 0f)
        setFloatParamOn(fx, PARAM_STEREO_WIDTH, 1f)
        setFloatParamOn(fx, PARAM_BASS_MONO_HZ, 0f)
        setFloatParamOn(fx, PARAM_BALANCE_DB, 0f)
        setFloatParamOn(fx, PARAM_CROSSFEED, 0f)
        setIntParamOn(fx, PARAM_AUTO_GAIN_MATCH, 0)
        setIntParamOn(fx, PARAM_LIMITER_ENABLED, 0)
        return setFloatParamOn(fx, PARAM_PITCH_SEMITONES, semitones)
    }

    private fun releaseAllPitchEffects() {
        pitchEffects.values.forEach { fx ->
            runCatching { fx.enabled = false }
            runCatching { fx.release() }
        }
        pitchEffects.clear()
    }

    fun applySettings(settings: DSPSettings) {
        val fx = effect ?: return
        setIntParam(PARAM_GLOBAL_BYPASS, if (settings.globalBypass) 1 else 0)
        setFloatParam(PARAM_PREAMP_DB, settings.effectivePreampDb)
        setIntParam(PARAM_COMP_PRESET, settings.compressorPreset.rawValue)
        setFloatArrayParam(
            PARAM_COMP_PARAMS,
            floatArrayOf(
                settings.compressorThresholdDb,
                settings.compressorRatio,
                settings.compressorAttackMs,
                settings.compressorReleaseMs,
                settings.compressorMix
            )
        )
        setFloatParam(PARAM_COMP_MAKEUP_DB, settings.compressorMakeupDb)
        setFloatParam(PARAM_COMP_SIDECHAIN_HPF_HZ, settings.compressorSidechainHpfHz)
        setFloatParam(PARAM_COMP_OUTPUT_DB, settings.compressorOutputDb)
        setIntParam(PARAM_COMP_BYPASS, if (settings.compressorBypass) 1 else 0)
        setIntParam(PARAM_EQ_BYPASS, if (settings.eqBypass) 1 else 0)
        val eqArr = FloatArray(10) { idx -> settings.eqBands.getOrElse(idx) { 0f } }
        setFloatArrayParam(PARAM_EQ_ALL_BANDS, eqArr)
        setFloatParam(PARAM_POST_EQ_OUTPUT_DB, settings.postEqOutputDb)
        setFloatParam(PARAM_STEREO_WIDTH, settings.stereoWidth)
        setFloatParam(PARAM_BASS_MONO_HZ, settings.bassMonoHz)
        setFloatParam(PARAM_BALANCE_DB, settings.balanceDb)
        setFloatParam(PARAM_CROSSFEED, settings.crossfeedLevel)
        setIntParam(PARAM_AUTO_GAIN_MATCH, if (settings.autoGainMatch) 1 else 0)
        setIntParam(PARAM_LIMITER_ENABLED, if (settings.limiterEnabled) 1 else 0)

        runCatching { fx.enabled = !settings.globalBypass }

        val zeroCpu = queryIntParam(PARAM_GET_ZERO_CPU_BYPASS, if (settings.isZeroCpuBypass) 1 else 0) != 0
        _diagnostics.value = _diagnostics.value.copy(
            enabled = !settings.globalBypass,
            isZeroCpuBypass = settings.globalBypass || zeroCpu
        )
    }

    fun requestAntiClickFade() {
        if (effect == null) return
        setIntParam(PARAM_REQUEST_FADE, 1)
    }

    fun getCompressorGainReductionDb(): Float {
        if (effect == null) return 0f
        return queryFloatParam(PARAM_GET_COMP_GR_DB, 0f).coerceIn(-36f, 0f)
    }

    private fun createGlobalEffect(): AudioEffect? = createEffect(GLOBAL_SESSION_ID)

    private fun createEffect(sessionId: Int): AudioEffect? = runCatching {
        val ctor: Constructor<AudioEffect> = AudioEffect::class.java.getDeclaredConstructor(
            UUID::class.java,
            UUID::class.java,
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType
        )
        ctor.isAccessible = true

        if (setParameterMethod == null) {
            setParameterMethod = AudioEffect::class.java.getMethod(
                "setParameter",
                ByteArray::class.java,
                ByteArray::class.java
            )
        }
        if (getParameterMethod == null) {
            getParameterMethod = AudioEffect::class.java.getMethod(
                "getParameter",
                ByteArray::class.java,
                ByteArray::class.java
            )
        }

        ctor.newInstance(EFFECT_TYPE_UUID, EFFECT_UUID, 0, sessionId)
    }.getOrNull()

    private fun setIntParam(paramId: Int, value: Int): Boolean {
        val fx = effect ?: return false
        return setIntParamOn(fx, paramId, value)
    }

    private fun setIntParamOn(fx: AudioEffect, paramId: Int, value: Int): Boolean {
        val method = setParameterMethod ?: return false
        val p = intToLeBytes(paramId)
        val v = intToLeBytes(value)
        return runCatching {
            val res = method.invoke(fx, p, v) as? Int ?: AudioEffect.ERROR
            res >= 0
        }.getOrDefault(false)
    }

    private fun setFloatParam(paramId: Int, value: Float): Boolean {
        val fx = effect ?: return false
        return setFloatParamOn(fx, paramId, value)
    }

    private fun setFloatParamOn(fx: AudioEffect, paramId: Int, value: Float): Boolean {
        val method = setParameterMethod ?: return false
        val p = intToLeBytes(paramId)
        val v = floatToLeBytes(value)
        return runCatching {
            val res = method.invoke(fx, p, v) as? Int ?: AudioEffect.ERROR
            res >= 0
        }.getOrDefault(false)
    }

    private fun setFloatArrayParam(paramId: Int, values: FloatArray): Boolean {
        val fx = effect ?: return false
        val method = setParameterMethod ?: return false
        val p = intToLeBytes(paramId)
        val bb = ByteBuffer.allocate(values.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        values.forEach { bb.putFloat(it) }
        return runCatching {
            val res = method.invoke(fx, p, bb.array()) as? Int ?: AudioEffect.ERROR
            res >= 0
        }.getOrDefault(false)
    }

    private fun queryIntParam(paramId: Int, fallback: Int): Int {
        val fx = effect ?: return fallback
        val method = getParameterMethod ?: return fallback
        val p = intToLeBytes(paramId)
        val v = ByteArray(4)
        return runCatching {
            val res = method.invoke(fx, p, v) as? Int ?: AudioEffect.ERROR
            if (res >= 4) {
                ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN).int
            } else {
                fallback
            }
        }.getOrDefault(fallback)
    }

    private fun queryFloatParam(paramId: Int, fallback: Float): Float {
        val fx = effect ?: return fallback
        val method = getParameterMethod ?: return fallback
        val p = intToLeBytes(paramId)
        val v = ByteArray(4)
        return runCatching {
            val res = method.invoke(fx, p, v) as? Int ?: AudioEffect.ERROR
            if (res >= 4) {
                val f = ByteBuffer.wrap(v).order(ByteOrder.LITTLE_ENDIAN).float
                if (f.isFinite()) f else fallback
            } else {
                fallback
            }
        }.getOrDefault(fallback)
    }

    private fun intToLeBytes(value: Int): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(value).array()

    private fun floatToLeBytes(value: Float): ByteArray =
        ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(value).array()

    companion object {
        const val GLOBAL_SESSION_ID = 0

        val EFFECT_TYPE_UUID: UUID = UUID.fromString("a6f07e40-8b2d-11ef-9a21-0242ac120002")
        val EFFECT_UUID: UUID = UUID.fromString("b8e4c190-8b2d-11ef-9a21-0242ac120002")

        private const val PARAM_GLOBAL_BYPASS = 0x0001
        private const val PARAM_PREAMP_DB = 0x0002
        private const val PARAM_COMP_BYPASS = 0x0003
        private const val PARAM_COMP_PRESET = 0x0004
        private const val PARAM_COMP_PARAMS = 0x0005
        private const val PARAM_COMP_MAKEUP_DB = 0x0006
        private const val PARAM_COMP_SIDECHAIN_HPF_HZ = 0x0007
        private const val PARAM_COMP_OUTPUT_DB = 0x0008
        private const val PARAM_EQ_BYPASS = 0x0009
        private const val PARAM_EQ_ALL_BANDS = 0x000B
        private const val PARAM_POST_EQ_OUTPUT_DB = 0x000C
        private const val PARAM_STEREO_WIDTH = 0x000D
        private const val PARAM_LIMITER_ENABLED = 0x000E
        private const val PARAM_REQUEST_FADE = 0x000F
        private const val PARAM_BASS_MONO_HZ = 0x0010
        private const val PARAM_BALANCE_DB = 0x0011
        private const val PARAM_CROSSFEED = 0x0012
        private const val PARAM_AUTO_GAIN_MATCH = 0x0013
        private const val PARAM_PITCH_SEMITONES = 0x0014

        private const val PARAM_GET_COMP_GR_DB = 0x0100
        private const val PARAM_GET_SAMPLE_RATE = 0x0101
        private const val PARAM_GET_ZERO_CPU_BYPASS = 0x0102
        private const val PARAM_GET_API_VERSION = 0x0103
    }
}
