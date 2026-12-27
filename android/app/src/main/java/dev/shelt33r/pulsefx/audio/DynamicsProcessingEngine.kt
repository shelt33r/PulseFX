package dev.shelt33r.pulsefx.audio

import android.media.audiofx.DynamicsProcessing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

data class StandardModeDiagnostics(
    val globalAttached: Boolean = false,
    val attachedSessions: List<Int> = emptyList(),
    val enabled: Boolean = false,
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

    private val _diagnostics = MutableStateFlow(StandardModeDiagnostics())
    val diagnostics: StateFlow<StandardModeDiagnostics> = _diagnostics.asStateFlow()

    fun start(initialSettings: DSPSettings, activeSessionIds: Set<Int> = emptySet()) {
        lastSettings = initialSettings
        isActive = true
        syncSessions(activeSessionIds)
    }

    fun stop() {
        isActive = false
        val allKeys = effects.keys.toList()
        allKeys.forEach { detachSession(it) }
        _diagnostics.value = StandardModeDiagnostics()
    }

    fun syncSessions(openAppSessions: Set<Int>) {
        if (!isActive) return
        val targets = DynamicsProcessingMapper.selectTargetSessions(openAppSessions)
        val toDetach = effects.keys.filter { it !in targets }
        toDetach.forEach { detachSession(it) }
        targets.forEach { attachSession(it) }
        publishDiagnostics(null)
    }

    fun attachSession(sessionId: Int) {
        if (!isActive || sessionId < 0) return
        if (effects.containsKey(sessionId)) {
            effects[sessionId]?.let { applyToInstance(it, lastSettings) }
            return
        }
        var dp: DynamicsProcessing? = null
        try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                CHANNEL_COUNT,
                true,   // preEqInUse (10-band BiquadEQ)
                DynamicsProcessingMapper.BAND_COUNT,
                true,   // mbcInUse (broadband compressor)
                1,
                false,  // postEqInUse
                0,
                true    // limiterInUse (-0.5 dB Anti-Clip Limiter)
            )
                .setPreferredFrameDuration(FRAME_DURATION_MS)
                .build()

            dp = DynamicsProcessing(PRIORITY, sessionId, config)
            applyToInstance(dp, lastSettings)
            effects[sessionId] = dp
            publishDiagnostics(null)
        } catch (t: Throwable) {
            try {
                dp?.release()
            } catch (_: Throwable) {
            }
            publishDiagnostics("Session $sessionId: ${t.message ?: t.javaClass.simpleName}")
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
        if (effects.isEmpty()) {
            attachSession(0)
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
        val anyEnabled = effects.values.any {
            try {
                it.enabled
            } catch (_: Throwable) {
                false
            }
        }
        _diagnostics.value = StandardModeDiagnostics(
            globalAttached = effects.containsKey(0),
            attachedSessions = ids,
            enabled = anyEnabled,
            lastError = error
        )
    }

    companion object {
        private const val CHANNEL_COUNT = 2
        private const val PRIORITY = 100
        private const val FRAME_DURATION_MS = 10.0f
    }
}
