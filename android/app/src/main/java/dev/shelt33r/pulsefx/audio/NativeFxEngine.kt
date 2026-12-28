package dev.shelt33r.pulsefx.audio

import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

/**
 * Safe JNI wrapper around the native C++17 CoreDSP pipeline (libpulsefx_native.so).
 */
class NativeFxEngine {

    private val handleLock = ReentrantReadWriteLock()
    @Volatile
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
        handleLock.read {
            if (handle != 0L) nativeSetSampleRate(handle, sampleRate)
        }
    }

    fun resetDsp() {
        handleLock.read {
            if (handle != 0L) nativeResetDsp(handle)
        }
    }

    fun triggerSafeRamp() {
        handleLock.read {
            if (handle != 0L) nativeTriggerSafeRamp(handle)
        }
    }

    fun processInPlace(interleavedStereo: FloatArray, frames: Int) {
        if (frames <= 0 || frames > interleavedStereo.size / 2) return
        handleLock.read {
            if (handle != 0L) {
                nativeProcessInPlace(handle, interleavedStereo, frames)
            }
        }
    }

    fun applySettings(settings: DSPSettings) {
        handleLock.read {
            val h = handle
            if (h == 0L) return
            nativeSetGlobalBypass(h, settings.globalBypass)
            nativeSetPreampDb(h, settings.preampDb)
            nativeSetCompressorBypass(h, settings.compressorBypass)
            nativeSetCompressorPreset(h, settings.compressorPreset.rawValue)
            nativeSetCompressorParams(
                h,
                settings.compressorThresholdDb,
                settings.compressorRatio,
                settings.compressorAttackMs,
                settings.compressorReleaseMs,
                settings.compressorMix
            )
            nativeSetCompressorMakeupDb(h, settings.compressorMakeupDb)
            nativeSetCompressorSidechainHpfHz(h, settings.compressorSidechainHpfHz)
            nativeSetCompressorOutputDb(h, settings.compressorOutputDb)
            nativeSetPostEqOutputDb(h, settings.postEqOutputDb)
            nativeSetEqBypass(h, settings.eqBypass)
            settings.eqBands.forEachIndexed { idx, gain ->
                nativeSetEqBand(h, idx, gain)
            }
            nativeSetLimiterEnabled(h, settings.limiterEnabled)
            nativeSetStereoWidth(h, settings.stereoWidth)
        }
    }

    fun getCompressorGainReductionDb(): Float =
        handleLock.read { if (handle != 0L) nativeGetCompressorGrDb(handle) else 0f }

    fun isZeroCpuBypass(): Boolean =
        handleLock.read { if (handle != 0L) nativeIsZeroCpuBypass(handle) else true }

    fun release() {
        val toDestroy = handleLock.write {
            val h = handle
            handle = 0L
            h
        }
        if (toDestroy != 0L) {
            nativeDestroy(toDestroy)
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
