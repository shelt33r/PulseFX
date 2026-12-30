package dev.shelt33r.pulsefx.audio

import kotlin.math.abs

data class EqBandSpec(
    val index: Int,
    val cutoffFreqHz: Float,
    val gainDb: Float,
    val enabled: Boolean
)

data class MbcBandSpec(
    val enabled: Boolean,
    val cutoffFreqHz: Float,
    val attackTimeMs: Float,
    val releaseTimeMs: Float,
    val ratio: Float,
    val thresholdDb: Float,
    val kneeWidthDb: Float,
    val noiseGateThresholdDb: Float,
    val expanderRatio: Float,
    val preGainDb: Float,
    val postGainDb: Float
)

data class LimiterSpec(
    val enabled: Boolean,
    val linkGroup: Int,
    val attackTimeMs: Float,
    val releaseTimeMs: Float,
    val ratio: Float,
    val thresholdDb: Float,
    val postGainDb: Float
)

data class DynamicsProcessingSpec(
    val shouldBypass: Boolean,
    val inputGainDb: Float,
    val preEqEnabled: Boolean,
    val eqBands: List<EqBandSpec>,
    val mbcEnabled: Boolean,
    val mbcBand: MbcBandSpec,
    val limiter: LimiterSpec
)

/**
 * Pure-Kotlin mapper from CoreDSP DSPSettings to Android DynamicsProcessing specifications
 * and session selection logic (mutually exclusive: active app sessions OR global session 0, never both).
 */
object DynamicsProcessingMapper {

    const val BAND_COUNT = 10
    const val SAFETY_LIMITER_CEILING_DB = -0.5f
    const val MAX_TRACKED_SESSIONS = 16

    // Upper cutoff frequencies separating the 10 ISO octave bands (32..16k Hz)
    val EQ_CUTOFF_FREQS_HZ: FloatArray = floatArrayOf(
        45f, 90f, 177f, 354f, 707f, 1414f, 2828f, 5657f, 11314f, 20000f
    )

    fun map(settings: DSPSettings, enforceSafetyLimiter: Boolean = false): DynamicsProcessingSpec {
        val shouldBypass = settings.globalBypass || (settings.isZeroCpuBypass && !enforceSafetyLimiter)
        val inputGain = safeClamp(settings.effectivePreampDb, -12f, 12f)

        val preEqEnabled = !settings.eqBypass && !settings.isEqFlat
        val eqBands = List(BAND_COUNT) { i ->
            val raw = settings.eqBands.getOrElse(i) { 0f }
            val gain = if (settings.eqBypass) 0f else safeClamp(raw, -12f, 12f)
            EqBandSpec(
                index = i,
                cutoffFreqHz = EQ_CUTOFF_FREQS_HZ[i],
                gainDb = gain,
                enabled = !settings.eqBypass
            )
        }

        val mix = safeClamp(settings.compressorMix, 0f, 1f)
        val compEnabled = !settings.compressorBypass && mix > 0.01f
        val effRatio = 1f + (safeClamp(settings.compressorRatio, 1f, 20f) - 1f) * mix
        val effMakeup = (safeClamp(settings.compressorMakeupDb, -12f, 24f) +
            safeClamp(settings.compressorOutputDb, -18f, 12f)) * mix

        val mbcBand = MbcBandSpec(
            enabled = compEnabled,
            cutoffFreqHz = 20000f,
            attackTimeMs = safeClamp(settings.compressorAttackMs, 1f, 100f),
            releaseTimeMs = safeClamp(settings.compressorReleaseMs, 10f, 500f),
            ratio = safeClamp(effRatio, 1f, 20f),
            thresholdDb = safeClamp(settings.compressorThresholdDb, -40f, 0f),
            kneeWidthDb = 5.0f,
            noiseGateThresholdDb = -90f,
            expanderRatio = 1.0f,
            preGainDb = 0f,
            postGainDb = safeClamp(effMakeup, -18f, 24f)
        )

        val postGain = safeClamp(settings.postEqOutputDb, -18f, 12f)
        val limiterActive = settings.limiterEnabled || enforceSafetyLimiter
        val limiter = LimiterSpec(
            enabled = limiterActive || abs(postGain) >= 0.05f,
            linkGroup = 0,
            attackTimeMs = 1.0f,
            releaseTimeMs = 60.0f,
            ratio = if (limiterActive) 10.0f else 1.0f,
            thresholdDb = if (limiterActive) SAFETY_LIMITER_CEILING_DB else 0.0f,
            postGainDb = postGain
        )

        return DynamicsProcessingSpec(
            shouldBypass = shouldBypass,
            inputGainDb = inputGain,
            preEqEnabled = preEqEnabled,
            eqBands = eqBands,
            mbcEnabled = compEnabled,
            mbcBand = mbcBand,
            limiter = limiter
        )
    }

    /**
     * Prevents double-processing: if any individual app audio session is open,
     * attach ONLY to those sessions and detach Global Session 0.
     * Otherwise fall back to Global Session 0.
     */
    fun selectTargetSessions(openAppSessions: Set<Int>): Set<Int> {
        val valid = openAppSessions.filter { it > 0 }.sorted().take(MAX_TRACKED_SESSIONS).toSet()
        return valid.ifEmpty { setOf(0) }
    }

    /**
     * Returns individual app audio sessions to mute during Full CoreDSP capture.
     * NEVER returns 0 (Global Session 0) or PulseFX's own AudioTrack session ID.
     */
    fun selectMuteTargetSessions(openAppSessions: Set<Int>, ownSessionId: Int = 0): Set<Int> {
        return openAppSessions
            .filter { it > 0 && it != ownSessionId }
            .sorted()
            .take(MAX_TRACKED_SESSIONS)
            .toSet()
    }

    /**
     * Returns true when PulseFX should automatically enter Zero-CPU Bypass
     * to avoid double processing while the PulseDSP player is active.
     */
    fun shouldAutoBypassForPulseDsp(
        autoBypassEnabled: Boolean,
        pulseDspSessionActive: Boolean,
        nowPlayingPackage: String?,
        nowPlayingIsPlaying: Boolean,
        pulseDspMediaPlaying: Boolean = false
    ): Boolean {
        if (!autoBypassEnabled) return false
        return pulseDspSessionActive ||
            pulseDspMediaPlaying ||
            (nowPlayingIsPlaying && nowPlayingPackage == AudioSessionTracker.PULSEDSP_PACKAGE)
    }

    /**
     * Estimates compressor gain reduction (dB <= 0.0f) for Standard Mode using measured
     * Peak/RMS levels in dBFS, mirroring CoreDSP Compressor soft-knee math.
     */
    fun estimateGainReductionDb(peakDb: Float, rmsDb: Float, settings: DSPSettings): Float {
        if (settings.globalBypass || settings.compressorBypass || settings.compressorMix <= 0.01f) {
            return 0f
        }
        val safePeak = if (peakDb.isFinite()) peakDb else -96f
        val safeRms = if (rmsDb.isFinite()) rmsDb else -96f
        val preamp = if (settings.preampDb.isFinite()) settings.preampDb.coerceIn(-12f, 12f) else 0f
        val detectorDb = (0.65f * safePeak + 0.35f * safeRms + preamp).coerceAtLeast(-96f)

        val thresh = settings.compressorThresholdDb.coerceIn(-40f, 0f)
        val ratio = settings.compressorRatio.coerceIn(1f, 20f)
        val knee = 5.0f
        val halfKnee = knee * 0.5f
        val invRatioMinusOne = (1f / ratio) - 1f
        val overDb = detectorDb - thresh

        val rawGrDb = when {
            overDb <= -halfKnee -> 0f
            overDb >= halfKnee -> overDb * invRatioMinusOne
            else -> {
                val x = overDb + halfKnee
                invRatioMinusOne * (x * x) / (2f * knee)
            }
        }
        val mix = settings.compressorMix.coerceIn(0f, 1f)
        return (rawGrDb * mix).coerceIn(-24f, 0f)
    }

    private fun safeClamp(value: Float, minVal: Float, maxVal: Float): Float =
        if (value.isFinite()) value.coerceIn(minVal, maxVal) else 0f
}
