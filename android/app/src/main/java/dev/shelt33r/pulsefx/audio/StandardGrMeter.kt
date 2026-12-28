package dev.shelt33r.pulsefx.audio

import android.content.Context
import android.content.pm.PackageManager
import android.media.audiofx.Visualizer
import androidx.core.content.ContextCompat

/**
 * Zero-Overhead live Gain Reduction estimator for Standard Mode (DynamicsProcessing).
 * Attaches Android's Visualizer in MEASUREMENT_MODE_PEAK_RMS ONLY while the GR meter
 * is visibly polling on screen, and releases immediately when paused/hidden/bypassed.
 */
class StandardGrMeter(context: Context) {

    private val appContext = context.applicationContext
    private var visualizer: Visualizer? = null
    private var attachedSessionId: Int = -1
    private val measurement = Visualizer.MeasurementPeakRms()

    @Synchronized
    fun setActive(active: Boolean, sessionId: Int = 0) {
        if (!active) {
            release()
            return
        }
        val hasRecordAudio = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasRecordAudio) {
            release()
            return
        }

        val targetSession = sessionId.coerceAtLeast(0)
        if (visualizer != null && attachedSessionId == targetSession) {
            return
        }
        release()

        var localVisualizer: Visualizer? = null
        try {
            val v = Visualizer(targetSession)
            localVisualizer = v
            v.captureSize = Visualizer.getCaptureSizeRange()[0]
            v.measurementMode = Visualizer.MEASUREMENT_MODE_PEAK_RMS
            v.enabled = true
            visualizer = v
            attachedSessionId = targetSession
        } catch (_: Throwable) {
            // Device/OEM may restrict Visualizer on session 0; fail silently with 0 dB.
            runCatching { localVisualizer?.release() }
            release()
        }
    }

    @Synchronized
    fun sampleGainReductionDb(settings: DSPSettings): Float {
        val v = visualizer ?: return 0f
        return try {
            if (!v.enabled) return 0f
            val status = v.getMeasurementPeakRms(measurement)
            if (status != Visualizer.SUCCESS) {
                return 0f
            }
            // Visualizer reports mPeak and mRms in mB (millibels = dB * 100).
            val peakDb = if (measurement.mPeak <= -9600) -96f else measurement.mPeak / 100f
            val rmsDb = if (measurement.mRms <= -9600) -96f else measurement.mRms / 100f
            DynamicsProcessingMapper.estimateGainReductionDb(peakDb, rmsDb, settings)
        } catch (_: Throwable) {
            0f
        }
    }

    @Synchronized
    fun release() {
        visualizer?.let { v ->
            try {
                v.enabled = false
            } catch (_: Throwable) {
            }
            try {
                v.release()
            } catch (_: Throwable) {
            }
        }
        visualizer = null
        attachedSessionId = -1
    }
}
