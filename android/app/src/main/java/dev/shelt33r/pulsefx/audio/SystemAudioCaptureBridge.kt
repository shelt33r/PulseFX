package dev.shelt33r.pulsefx.audio

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.projection.MediaProjection
import android.os.Build
import android.os.Process
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

enum class CaptureSourceType {
    NONE,
    PLAYBACK_CAPTURE
}

data class CaptureBridgeState(
    val running: Boolean = false,
    val suspendedForCall: Boolean = false,
    val idleStandby: Boolean = false,
    val isAudioActive: Boolean = false,
    val outputSuppressed: Boolean = false,
    val ownAudioSessionId: Int = 0,
    val source: CaptureSourceType = CaptureSourceType.NONE,
    val sampleRate: Int = 48000,
    val bufferMs: Double = 0.0,
    val lastError: String? = null
)

/**
 * Mode 2 — Full CoreDSP Mode audio bridge (no Oboe).
 * Captures Float32 stereo PCM via AudioPlaybackCapture (excluding PulseFX's own UID),
 * processes in-place through native C++17 DSPPipeline, and renders via native Android AudioTrack
 * with ALLOW_CAPTURE_BY_NONE to prevent feedback loops.
 */
class SystemAudioCaptureBridge(
    private val context: Context,
    private val nativeEngine: NativeFxEngine
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val running = AtomicBoolean(false)
    private val outputSuppressed = AtomicBoolean(true)
    private var captureThread: Thread? = null

    @Volatile
    var ownAudioSessionId: Int = 0
        private set

    private var lastSampleRate: Int = 48000
    private var lastMediaProjection: MediaProjection? = null
    @Volatile
    private var activeRecord: AudioRecord? = null
    @Volatile
    private var activeTrack: AudioTrack? = null
    private var lastExcludePulseDsp: Boolean = true
    private var suspendedForCall = false

    private val _state = MutableStateFlow(CaptureBridgeState())
    val state: StateFlow<CaptureBridgeState> = _state.asStateFlow()

    fun setOutputSuppressed(suppressed: Boolean) {
        outputSuppressed.set(suppressed)
        _state.value = _state.value.copy(outputSuppressed = suppressed)
    }

    @SuppressLint("MissingPermission")
    fun start(
        sampleRate: Int = 48000,
        mediaProjection: MediaProjection? = null,
        excludePulseDsp: Boolean = true
    ): Boolean {
        lastSampleRate = sampleRate
        lastExcludePulseDsp = excludePulseDsp
        if (mediaProjection != null) {
            if (lastMediaProjection != null && lastMediaProjection !== mediaProjection) {
                runCatching { lastMediaProjection?.stop() }
            }
            lastMediaProjection = mediaProjection
        }
        suspendedForCall = false

        if (running.get()) return true
        if (!nativeEngine.isAvailable) {
            _state.value = CaptureBridgeState(lastError = "Native libpulsefx_native.so unavailable")
            return false
        }

        val hasRecordAudio = ContextCompat.checkSelfPermission(
            appContext,
            android.Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasRecordAudio) {
            _state.value = CaptureBridgeState(lastError = "RECORD_AUDIO permission not granted")
            return false
        }

        val proj = mediaProjection ?: lastMediaProjection
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q || proj == null) {
            _state.value = CaptureBridgeState(
                lastError = "AudioPlaybackCapture (MediaProjection, API 29+) required"
            )
            return false
        }

        val encoding = AudioFormat.ENCODING_PCM_FLOAT
        val inChannelMask = AudioFormat.CHANNEL_IN_STEREO
        val outChannelMask = AudioFormat.CHANNEL_OUT_STEREO

        val minInBuf = AudioRecord.getMinBufferSize(sampleRate, inChannelMask, encoding)
        val minOutBuf = AudioTrack.getMinBufferSize(sampleRate, outChannelMask, encoding)
        if (minInBuf <= 0 || minOutBuf <= 0) {
            _state.value = CaptureBridgeState(lastError = "Unsupported Float32 audio format")
            return false
        }

        val chunkBytes = FRAMES_PER_CHUNK * 2 * 4
        val inBufferBytes = maxOf(minInBuf * 2, chunkBytes * 2)
        val outBufferBytes = maxOf(minOutBuf, chunkBytes * 2)

        val audioRecord: AudioRecord
        val audioTrack: AudioTrack
        var localRecord: AudioRecord? = null
        var localTrack: AudioTrack? = null
        try {
            val captureConfigBuilder = AudioPlaybackCaptureConfiguration.Builder(proj)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .excludeUid(Process.myUid())
            if (excludePulseDsp) {
                val pulseDspUid = runCatching {
                    appContext.packageManager.getApplicationInfo(AudioSessionTracker.PULSEDSP_PACKAGE, 0).uid
                }.getOrNull()
                if (pulseDspUid != null && pulseDspUid > 0 && pulseDspUid != Process.myUid()) {
                    captureConfigBuilder.excludeUid(pulseDspUid)
                }
            }
            val captureConfig = captureConfigBuilder.build()

            val inFormat = AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(sampleRate)
                .setChannelMask(inChannelMask)
                .build()

            localRecord = AudioRecord.Builder()
                .setAudioFormat(inFormat)
                .setAudioPlaybackCaptureConfig(captureConfig)
                .setBufferSizeInBytes(inBufferBytes)
                .build()

            val outAttrsBuilder = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                outAttrsBuilder.setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_NONE)
            }

            val outFormat = AudioFormat.Builder()
                .setEncoding(encoding)
                .setSampleRate(sampleRate)
                .setChannelMask(outChannelMask)
                .build()

            localTrack = AudioTrack.Builder()
                .setAudioAttributes(outAttrsBuilder.build())
                .setAudioFormat(outFormat)
                .setBufferSizeInBytes(outBufferBytes)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .build()
            audioRecord = localRecord
            audioTrack = localTrack
        } catch (t: Throwable) {
            runCatching { localRecord?.release() }
            runCatching { localTrack?.release() }
            _state.value = CaptureBridgeState(lastError = t.message ?: "Failed to initialize AudioRecord/AudioTrack")
            return false
        }

        if (audioRecord.state != AudioRecord.STATE_INITIALIZED || audioTrack.state != AudioTrack.STATE_INITIALIZED) {
            try {
                audioRecord.release()
            } catch (_: Throwable) {
            }
            try {
                audioTrack.release()
            } catch (_: Throwable) {
            }
            _state.value = CaptureBridgeState(lastError = "AudioRecord/AudioTrack failed to initialize")
            return false
        }

        nativeEngine.setSampleRate(sampleRate.toDouble())
        nativeEngine.resetDsp()

        ownAudioSessionId = audioTrack.audioSessionId
        val actualBufferMs = (audioTrack.bufferSizeInFrames.toDouble() / sampleRate.toDouble()) * 1000.0
        val initiallySuppressed = outputSuppressed.get()
        running.set(true)
        _state.value = CaptureBridgeState(
            running = true,
            source = CaptureSourceType.PLAYBACK_CAPTURE,
            sampleRate = sampleRate,
            bufferMs = actualBufferMs,
            isAudioActive = !initiallySuppressed,
            outputSuppressed = initiallySuppressed,
            ownAudioSessionId = ownAudioSessionId,
            lastError = null
        )

        activeRecord = audioRecord
        activeTrack = audioTrack
        captureThread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
            val pcm = FloatArray(FRAMES_PER_CHUNK * 2)
            var silentFramesAccum = 0L
            var inStandby = false
            var trackPlaying = false
            val silenceStandbyThresholdFrames = sampleRate * 2L

            try {
                if (!outputSuppressed.get()) {
                    audioTrack.play()
                    trackPlaying = true
                }
                audioRecord.startRecording()

                while (running.get()) {
                    if (outputSuppressed.get()) {
                        if (trackPlaying) {
                            try {
                                audioTrack.pause()
                                audioTrack.flush()
                            } catch (_: Throwable) {
                            }
                            nativeEngine.resetDsp()
                            trackPlaying = false
                        }
                        if (_state.value.isAudioActive || !_state.value.outputSuppressed) {
                            _state.value = _state.value.copy(isAudioActive = false, outputSuppressed = true)
                        }
                        try {
                            Thread.sleep(STANDBY_SLEEP_MS)
                        } catch (_: InterruptedException) {
                            break
                        }
                        continue
                    }

                    val readFloats = audioRecord.read(pcm, 0, pcm.size, AudioRecord.READ_BLOCKING)
                    if (readFloats > 0) {
                        val frames = readFloats / 2
                        if (frames <= 0) continue

                        var peak = 0f
                        for (i in 0 until readFloats) {
                            val v = abs(pcm[i])
                            if (v > peak) peak = v
                        }

                        if (peak < SILENCE_THRESHOLD && !safeIsMusicActive()) {
                            silentFramesAccum += frames
                            if (!inStandby && silentFramesAccum >= silenceStandbyThresholdFrames) {
                                inStandby = true
                                if (trackPlaying) {
                                    audioTrack.pause()
                                    audioTrack.flush()
                                    trackPlaying = false
                                }
                                nativeEngine.resetDsp()
                                _state.value = _state.value.copy(idleStandby = true, isAudioActive = false)
                            }
                            if (inStandby) {
                                try {
                                    Thread.sleep(STANDBY_SLEEP_MS)
                                } catch (_: InterruptedException) {
                                    break
                                }
                                continue
                            }
                        } else {
                            silentFramesAccum = 0L
                            if (inStandby) {
                                inStandby = false
                                _state.value = _state.value.copy(idleStandby = false, isAudioActive = true)
                            }
                            if (!trackPlaying) {
                                nativeEngine.triggerSafeRamp()
                                audioTrack.play()
                                trackPlaying = true
                                _state.value = _state.value.copy(isAudioActive = true, outputSuppressed = false)
                            }
                        }

                        nativeEngine.processInPlace(pcm, frames)
                        audioTrack.write(pcm, 0, readFloats, AudioTrack.WRITE_BLOCKING)
                    } else if (readFloats < 0) {
                        _state.value = _state.value.copy(lastError = "AudioRecord read error: $readFloats")
                        break
                    }
                }
            } catch (t: Throwable) {
                if (running.get()) {
                    _state.value = _state.value.copy(lastError = t.message ?: "Capture loop error")
                }
            } finally {
                try {
                    audioRecord.stop()
                } catch (_: Throwable) {
                }
                try {
                    audioRecord.release()
                } catch (_: Throwable) {
                }
                try {
                    audioTrack.pause()
                    audioTrack.flush()
                    audioTrack.stop()
                } catch (_: Throwable) {
                }
                try {
                    audioTrack.release()
                } catch (_: Throwable) {
                }
                activeRecord = null
                activeTrack = null
                ownAudioSessionId = 0
                nativeEngine.resetDsp()
            }
        }, "PulseFX-CoreDSP").apply { start() }

        return true
    }

    fun suspendForCall() {
        if (!running.get() || suspendedForCall) return
        suspendedForCall = true
        stopInternal()
        _state.value = CaptureBridgeState(
            running = false,
            suspendedForCall = true,
            isAudioActive = false,
            source = CaptureSourceType.NONE
        )
    }

    fun resumeAfterCall(): Boolean {
        if (!suspendedForCall) return running.get()
        suspendedForCall = false
        return start(lastSampleRate, lastMediaProjection, lastExcludePulseDsp)
    }

    fun stop() {
        suspendedForCall = false
        stopInternal()
        runCatching { lastMediaProjection?.stop() }
        lastMediaProjection = null
        _state.value = CaptureBridgeState(running = false, isAudioActive = false, source = CaptureSourceType.NONE)
    }

    private fun stopInternal() {
        running.set(false)
        runCatching { activeRecord?.stop() }
        runCatching { activeTrack?.stop() }
        captureThread?.let { t ->
            t.interrupt()
            try {
                t.join(500)
            } catch (_: InterruptedException) {
            }
        }
        captureThread = null
        activeRecord = null
        activeTrack = null
        ownAudioSessionId = 0
        nativeEngine.resetDsp()
    }

    private fun safeIsMusicActive(): Boolean = try {
        audioManager.isMusicActive
    } catch (_: Throwable) {
        false
    }

    companion object {
        private const val FRAMES_PER_CHUNK = 256
        private const val SILENCE_THRESHOLD = 1e-6f
        private const val STANDBY_SLEEP_MS = 100L
    }
}
