package dev.shelt33r.pulsefx

import dev.shelt33r.pulsefx.audio.DSPSettings
import dev.shelt33r.pulsefx.audio.DynamicsProcessingMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicsProcessingMapperTest {

    @Test
    fun zeroCpuBypassDisablesDynamicsProcessing() {
        val flat = DSPSettings()
        val spec = DynamicsProcessingMapper.map(flat)
        assertTrue(spec.shouldBypass)
    }

    @Test
    fun mapsTenBandEqMbcAndLimiterAccurately() {
        val settings = DSPSettings(
            preampDb = -3.0f,
            eqBypass = false,
            eqBands = listOf(5f, 4f, 2f, 0f, -1f, 0f, 1f, 2f, 3f, 4f),
            compressorBypass = false,
            compressorThresholdDb = -18f,
            compressorRatio = 5.0f,
            compressorAttackMs = 10f,
            compressorReleaseMs = 120f,
            compressorMakeupDb = 4.0f,
            compressorOutputDb = -2.0f,
            compressorMix = 0.5f,
            postEqOutputDb = 1.5f,
            limiterEnabled = true
        )

        val spec = DynamicsProcessingMapper.map(settings)
        assertFalse(spec.shouldBypass)
        assertEquals(-3.0f, spec.inputGainDb, 0.001f)
        assertTrue(spec.preEqEnabled)
        assertEquals(10, spec.eqBands.size)
        assertEquals(45f, spec.eqBands[0].cutoffFreqHz, 0.01f)
        assertEquals(20000f, spec.eqBands[9].cutoffFreqHz, 0.01f)
        assertEquals(5.0f, spec.eqBands[0].gainDb, 0.001f)
        assertEquals(4.0f, spec.eqBands[9].gainDb, 0.001f)

        // Effective ratio: 1 + (5 - 1) * 0.5 = 3.0
        assertTrue(spec.mbcEnabled)
        assertEquals(3.0f, spec.mbcBand.ratio, 0.001f)
        assertEquals(-18f, spec.mbcBand.thresholdDb, 0.001f)
        // Effective makeup: (4 + (-2)) * 0.5 = 1.0
        assertEquals(1.0f, spec.mbcBand.postGainDb, 0.001f)

        assertTrue(spec.limiter.enabled)
        assertEquals(-0.5f, spec.limiter.thresholdDb, 0.001f)
        assertEquals(10.0f, spec.limiter.ratio, 0.001f)
        assertEquals(1.5f, spec.limiter.postGainDb, 0.001f)
    }

    @Test
    fun selectTargetSessionsIsMutuallyExclusive() {
        // No app sessions -> Global Session 0
        assertEquals(setOf(0), DynamicsProcessingMapper.selectTargetSessions(emptySet()))

        // App sessions present -> ONLY app sessions (never Global Session 0)
        val appSessions = DynamicsProcessingMapper.selectTargetSessions(setOf(101, 205))
        assertEquals(setOf(101, 205), appSessions)
        assertFalse(0 in appSessions)

        // Caps at MAX_TRACKED_SESSIONS
        val many = (1..30).toSet()
        assertEquals(
            DynamicsProcessingMapper.MAX_TRACKED_SESSIONS,
            DynamicsProcessingMapper.selectTargetSessions(many).size
        )
    }

    @Test
    fun autoBypassForPulseDspTriggersOnSessionOrActiveMedia() {
        assertTrue(
            DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                autoBypassEnabled = true,
                pulseDspSessionActive = true,
                nowPlayingPackage = null,
                nowPlayingIsPlaying = false
            )
        )
        assertTrue(
            DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                autoBypassEnabled = true,
                pulseDspSessionActive = false,
                nowPlayingPackage = "dev.shelt33r.pulsedsp",
                nowPlayingIsPlaying = true
            )
        )
        assertFalse(
            DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                autoBypassEnabled = true,
                pulseDspSessionActive = false,
                nowPlayingPackage = "dev.shelt33r.pulsedsp",
                nowPlayingIsPlaying = false
            )
        )
        assertFalse(
            DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                autoBypassEnabled = true,
                pulseDspSessionActive = false,
                nowPlayingPackage = "com.spotify.music",
                nowPlayingIsPlaying = true
            )
        )
        assertFalse(
            DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                autoBypassEnabled = false,
                pulseDspSessionActive = true,
                nowPlayingPackage = "dev.shelt33r.pulsedsp",
                nowPlayingIsPlaying = true
            )
        )
        assertTrue(
            DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                autoBypassEnabled = true,
                pulseDspSessionActive = false,
                nowPlayingPackage = "com.spotify.music",
                nowPlayingIsPlaying = true,
                pulseDspMediaPlaying = true
            )
        )
    }

    @Test
    fun selectMuteTargetSessionsNeverReturnsZeroOrOwnSession() {
        assertTrue(DynamicsProcessingMapper.selectMuteTargetSessions(emptySet()).isEmpty())
        assertTrue(DynamicsProcessingMapper.selectMuteTargetSessions(setOf(-1, 0)).isEmpty())

        val filtered = DynamicsProcessingMapper.selectMuteTargetSessions(
            openAppSessions = setOf(-5, 0, 101, 202, 303),
            ownSessionId = 202
        )
        assertEquals(setOf(101, 303), filtered)
        assertFalse(0 in filtered)
        assertFalse(202 in filtered)

        val many = (1..30).toSet()
        assertEquals(
            DynamicsProcessingMapper.MAX_TRACKED_SESSIONS,
            DynamicsProcessingMapper.selectMuteTargetSessions(many).size
        )
    }

    @Test
    fun estimatesGainReductionForStandardModeAndDefaultThresholdIsMinus20() {
        val defaults = DSPSettings()
        assertEquals(-20.0f, defaults.compressorThresholdDb, 0.001f)

        val active = defaults.copy(
            compressorBypass = false,
            compressorRatio = 4.0f,
            compressorMix = 1.0f
        )

        // Below threshold -> 0 dB
        assertEquals(0f, DynamicsProcessingMapper.estimateGainReductionDb(-35f, -40f, active), 0.001f)

        // Above -20 dB threshold -> negative GR
        val gr = DynamicsProcessingMapper.estimateGainReductionDb(-8f, -12f, active)
        assertTrue("Expected negative GR above threshold, got $gr", gr < -4.0f)

        // Mix == 0 -> 0 dB
        val dry = active.copy(compressorMix = 0f)
        assertEquals(0f, DynamicsProcessingMapper.estimateGainReductionDb(-8f, -12f, dry), 0.001f)
    }
}
