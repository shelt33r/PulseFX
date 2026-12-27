package dev.shelt33r.pulsefx.audio

/**
 * Safe JNI wrapper around the native C++17 CoreDSP pipeline (libpulsefx_native.so).
 */
class NativeFxEngine {

    private var handle: Long = 0L
    val isAvailable: Boolean

    init {
        isAvailable = nativeLibraryLoaded
        if (isAvailable) {
            handle = try {
                nativeCreate()
            } catch (_: Throwable) {
                0L
            }
        }
    }

    fun setSampleRate(sampleRate: Double) {
        if (handle != 0L) nativeSetSampleRate(handle, sampleRate)
    }

    fun resetDsp() {
        if (handle != 0L) nativeResetDsp(handle)
    }

    fun triggerSafeRamp() {
        if (handle != 0L) nativeTriggerSafeRamp(handle)
    }

    fun processInPlace(interleavedStereo: FloatArray, frames: Int) {
        if (handle == 0L || frames <= 0) return
        nativeProcessInPlace(handle, interleavedStereo, frames)
    }

    fun applySettings(settings: DSPSettings) {
        if (handle == 0L) return
        nativeSetGlobalBypass(handle, settings.globalBypass)
        nativeSetPreampDb(handle, settings.preampDb)
        nativeSetCompressorBypass(handle, settings.compressorBypass)
        nativeSetCompressorPreset(handle, settings.compressorPreset.rawValue)
        nativeSetCompressorParams(
            handle,
            settings.compressorThresholdDb,
            settings.compressorRatio,
            settings.compressorAttackMs,
            settings.compressorReleaseMs,
            settings.compressorMix
        )
        nativeSetCompressorMakeupDb(handle, settings.compressorMakeupDb)
        nativeSetCompressorSidechainHpfHz(handle, settings.compressorSidechainHpfHz)
        nativeSetCompressorOutputDb(handle, settings.compressorOutputDb)
        nativeSetPostEqOutputDb(handle, settings.postEqOutputDb)
        nativeSetEqBypass(handle, settings.eqBypass)
        settings.eqBands.forEachIndexed { idx, gain ->
            nativeSetEqBand(handle, idx, gain)
        }
        nativeSetLimiterEnabled(handle, settings.limiterEnabled)
        nativeSetStereoWidth(handle, settings.stereoWidth)
    }

    fun getCompressorGainReductionDb(): Float =
        if (handle != 0L) nativeGetCompressorGrDb(handle) else 0f

    fun isZeroCpuBypass(): Boolean =
        if (handle != 0L) nativeIsZeroCpuBypass(handle) else true

    fun release() {
        if (handle != 0L) {
            nativeDestroy(handle)
            handle = 0L
        }
    }

    private external fun nativeCreate(): Long
    private external fun nativeDestroy(handle: Long)
    private external fun nativeSetSampleRate(handle: Long, sampleRate: Double)
    private external fun nativeResetDsp(handle: Long)
    private external fun nativeTriggerSafeRamp(handle: Long)
    private external fun nativeProcessInPlace(handle: Long, data: FloatArray, frames: Int)
    private external fun nativeSetGlobalBypass(handle: Long, bypass: Boolean)
    private external fun nativeSetPreampDb(handle: Long, gainDb: Float)
    private external fun nativeSetCompressorBypass(handle: Long, bypass: Boolean)
    private external fun nativeSetCompressorPreset(handle: Long, presetIndex: Int)
    private external fun nativeSetCompressorParams(
        handle: Long,
        thresholdDb: Float,
        ratio: Float,
        attackMs: Float,
        releaseMs: Float,
        mix: Float
    )
    private external fun nativeSetCompressorMakeupDb(handle: Long, makeupDb: Float)
    private external fun nativeSetCompressorSidechainHpfHz(handle: Long, hz: Float)
    private external fun nativeSetCompressorOutputDb(handle: Long, gainDb: Float)
    private external fun nativeSetPostEqOutputDb(handle: Long, gainDb: Float)
    private external fun nativeSetEqBypass(handle: Long, bypass: Boolean)
    private external fun nativeSetEqBand(handle: Long, bandIndex: Int, gainDb: Float)
    private external fun nativeSetLimiterEnabled(handle: Long, enabled: Boolean)
    private external fun nativeSetStereoWidth(handle: Long, width: Float)
    private external fun nativeGetCompressorGrDb(handle: Long): Float
    private external fun nativeIsZeroCpuBypass(handle: Long): Boolean

    companion object {
        private val nativeLibraryLoaded: Boolean = try {
            System.loadLibrary("pulsefx_native")
            true
        } catch (_: Throwable) {
            false
        }
    }
}
