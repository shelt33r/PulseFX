package dev.shelt33r.pulsefx.audio

import android.media.audiofx.DynamicsProcessing
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class StandardModeDiagnostics(
    val globalAttached: Boolean = false,
    val attachedSessions: List<Int> = emptyList(),
    val enabled: Boolean = false,
    val hasControl: Boolean = false,
    val isIdleStandby: Boolean = false,
    val lastError: String? = null
)

/**
 * Mode 1 — Standard Mode (no Root/Shizuku required).
 * Uses mutually-exclusive single-pass routing via DynamicsProcessingMapper.selectTargetSessions:
 * attaches to open per-app sessions OR Global Session 0 (never both simultaneously) to prevent
 * double EQ/compression and OEM conflicts.
 */
class DynamicsProcessingEngine {

    private val effects = ConcurrentHashMap<Int, DynamicsProcessing>()
    private var lastSettings: DSPSettings = DSPSettings()
    private var isActive = false
    private var isIdleStandby = false
    private var lastOpenAppSessions: Set<Int> = emptySet()
    private var variant: DynamicsVariant = DynamicsVariant.FREQUENCY_RESOLUTION

    private val _diagnostics = MutableStateFlow(StandardModeDiagnostics())
    val diagnostics: StateFlow<StandardModeDiagnostics> = _diagnostics.asStateFlow()

    fun setVariant(newVariant: DynamicsVariant) {
        if (variant == newVariant) return
        variant = newVariant
        if (isActive && effects.isNotEmpty()) {
            releaseAllEffects()
            syncSessions(lastOpenAppSessions)
        }
    }

    fun start(
        initialSettings: DSPSettings,
        activeSessionIds: Set<Int> = emptySet(),
        startIdle: Boolean = false
    ) {
        lastSettings = initialSettings
        isActive = true
        isIdleStandby = startIdle
        lastOpenAppSessions = activeSessionIds
        syncSessions(activeSessionIds)
    }

    fun setIdleStandby(idle: Boolean) {
        if (isIdleStandby == idle) return
        isIdleStandby = idle
        if (idle) {
            releaseAllEffects()
            publishDiagnostics(null)
        } else if (isActive) {
            syncSessions(lastOpenAppSessions)
        }
    }

    fun stop() {
        isActive = false
        isIdleStandby = false
        releaseAllEffects()
        _diagnostics.value = StandardModeDiagnostics()
    }

    fun syncSessions(openAppSessions: Set<Int>) {
        lastOpenAppSessions = openAppSessions
        if (!isActive) return
        if (isIdleStandby || DynamicsProcessingMapper.map(lastSettings).shouldBypass) {
            releaseAllEffects()
            publishDiagnostics(null)
            return
        }
        val targets = DynamicsProcessingMapper.selectTargetSessions(openAppSessions)
        val toDetach = effects.keys.filter { it !in targets }
        toDetach.forEach { detachSession(it) }
        var lastError: String? = null
        targets.forEach { sessionId ->
            attachSession(sessionId)?.let { err -> lastError = err }
        }
        publishDiagnostics(lastError)
    }

    private fun releaseAllEffects() {
        val allKeys = effects.keys.toList()
        allKeys.forEach { detachSession(it) }
    }

    fun attachSession(sessionId: Int): String? {
        if (!isActive || isIdleStandby || sessionId < 0) return null
        if (effects.containsKey(sessionId)) {
            effects[sessionId]?.let { applyToInstance(it, lastSettings) }
            return null
        }
        var dp: DynamicsProcessing? = null
        try {
            val preferredVariant = if (variant == DynamicsVariant.FREQUENCY_RESOLUTION) {
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION
            } else {
                DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION
            }
            val candidates = if (preferredVariant == DynamicsProcessing.VARIANT_FAVOR_TIME_RESOLUTION) {
                listOf(
                    preferredVariant to true,
                    preferredVariant to false,
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION to true,
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION to false
                )
            } else {
                listOf(
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION to true,
                    DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION to false
                )
            }

            var created: DynamicsProcessing? = null
            var lastCreateError: Throwable? = null
            for ((candVariant, useFrameDuration) in candidates) {
                try {
                    val builder = DynamicsProcessing.Config.Builder(
                        candVariant,
                        CHANNEL_COUNT,
                        true,   // preEqInUse (10-band BiquadEQ)
                        DynamicsProcessingMapper.BAND_COUNT,
                        true,   // mbcInUse (broadband compressor)
                        1,
                        false,  // postEqInUse
                        0,
                        true    // limiterInUse (-0.5 dB Anti-Clip Limiter)
                    )
                    if (useFrameDuration) {
                        builder.setPreferredFrameDuration(FRAME_DURATION_MS)
                    }
                    created = DynamicsProcessing(PRIORITY, sessionId, builder.build())
                    break
                } catch (t: Throwable) {
                    lastCreateError = t
                }
            }
            dp = created ?: throw (lastCreateError ?: IllegalStateException("DynamicsProcessing init failed"))
            applyToInstance(dp, lastSettings)
            effects[sessionId] = dp
            publishDiagnostics(null)
            return null
        } catch (t: Throwable) {
            try {
                dp?.release()
            } catch (_: Throwable) {
            }
            val err = "Session $sessionId: ${t.message ?: t.javaClass.simpleName}"
            Log.e("PulseFX", "DynamicsProcessing attach failed: $err", t)
            publishDiagnostics(err)
            return err
        }
    }

    fun detachSession(sessionId: Int) {
        val dp = effects.remove(sessionId) ?: return
        try {
            dp.enabled = false
            dp.release()
        } catch (_: Throwable) {
        }
        publishDiagnostics(null)
    }

    fun applySettings(settings: DSPSettings) {
        lastSettings = settings
        if (!isActive) return
        if (isIdleStandby || DynamicsProcessingMapper.map(settings).shouldBypass) {
            releaseAllEffects()
            publishDiagnostics(null)
            return
        }
        if (effects.isEmpty()) {
            syncSessions(lastOpenAppSessions)
            return
        }
        var lastErr: String? = null
        effects.forEach { (sessionId, dp) ->
            try {
                applyToInstance(dp, settings)
            } catch (t: Throwable) {
                lastErr = "Session $sessionId: ${t.message}"
            }
        }
        publishDiagnostics(lastErr)
    }

    private fun applyToInstance(dp: DynamicsProcessing, settings: DSPSettings) {
        val spec = DynamicsProcessingMapper.map(settings)
        if (spec.shouldBypass) {
            dp.enabled = false
            return
        }

        dp.setInputGainAllChannelsTo(spec.inputGainDb)

        val preEq = DynamicsProcessing.Eq(true, spec.preEqEnabled, spec.eqBands.size)
        spec.eqBands.forEach { band ->
            preEq.setBand(band.index, DynamicsProcessing.EqBand(band.enabled, band.cutoffFreqHz, band.gainDb))
        }
        dp.setPreEqAllChannelsTo(preEq)

        val mbc = DynamicsProcessing.Mbc(true, spec.mbcEnabled, 1)
        val b = spec.mbcBand
        mbc.setBand(
            0,
            DynamicsProcessing.MbcBand(
                b.enabled,
                b.cutoffFreqHz,
                b.attackTimeMs,
                b.releaseTimeMs,
                b.ratio,
                b.thresholdDb,
                b.kneeWidthDb,
                b.noiseGateThresholdDb,
                b.expanderRatio,
                b.preGainDb,
                b.postGainDb
            )
        )
        dp.setMbcAllChannelsTo(mbc)

        val l = spec.limiter
        dp.setLimiterAllChannelsTo(
            DynamicsProcessing.Limiter(
                true,
                l.enabled,
                l.linkGroup,
                l.attackTimeMs,
                l.releaseTimeMs,
                l.ratio,
                l.thresholdDb,
                l.postGainDb
            )
        )

        dp.enabled = true
    }

    private fun publishDiagnostics(error: String?) {
        val ids = effects.keys.sorted()
        var anyEnabled = false
        var anyControl = false
        for (dp in effects.values) {
            if (!anyEnabled) {
                anyEnabled = runCatching { dp.enabled }.getOrDefault(false)
            }
            if (!anyControl) {
                anyControl = runCatching { dp.hasControl() }.getOrDefault(false)
            }
            if (anyEnabled && anyControl) break
        }
        _diagnostics.value = StandardModeDiagnostics(
            globalAttached = effects.containsKey(0),
            attachedSessions = ids,
            enabled = anyEnabled,
            hasControl = anyControl,
            isIdleStandby = isIdleStandby,
            lastError = error
        )
    }

    companion object {
        private const val CHANNEL_COUNT = 2
        private const val PRIORITY = 10000
        private const val FRAME_DURATION_MS = 10.0f
    }
}
