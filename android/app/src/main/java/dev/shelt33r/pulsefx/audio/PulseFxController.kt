package dev.shelt33r.pulsefx.audio

import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjection
import android.os.Build
import androidx.core.content.ContextCompat
import dev.shelt33r.pulsefx.media.SystemMediaObserver
import dev.shelt33r.pulsefx.privileged.PrivilegeManager
import dev.shelt33r.pulsefx.profiles.AudioDeviceDetector
import dev.shelt33r.pulsefx.profiles.AudioDeviceRouter
import dev.shelt33r.pulsefx.profiles.ConnectedAudioDevice
import dev.shelt33r.pulsefx.profiles.ProfileManager
import dev.shelt33r.pulsefx.ui.theme.UiPreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

data class EngineDiagnostics(
    val mode: ProcessingMode = ProcessingMode.STANDARD_DYNAMICS,
    val isRunning: Boolean = false,
    val isZeroCpuBypass: Boolean = true,
    val isAutoBypassedForPulseDsp: Boolean = false,
    val isSuspendedForCall: Boolean = false,
    val isIdleStandby: Boolean = false,
    val globalSessionAttached: Boolean = false,
    val attachedSessionCount: Int = 0,
    val hardwareSampleRate: Double = 48000.0,
    val actualBufferMs: Double = 0.0,
    val captureSource: CaptureSourceType = CaptureSourceType.NONE,
    val lastError: String? = null
)

/**
 * Central orchestrator binding Standard Mode (DynamicsProcessing API 28+),
 * Full CoreDSP Mode (native C++17 DSPPipeline + Google Oboe), smart device profiles,
 * hearing protection, call/noisy safety, permission revocation fallback, and Zero-Overhead gating.
 */
class PulseFxController(
    context: Context,
    private val uiPreferences: UiPreferencesManager,
    private val profileManager: ProfileManager,
    private val deviceDetector: AudioDeviceDetector,
    val privilegeManager: PrivilegeManager,
    private val mediaObserver: SystemMediaObserver
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val nativeEngine = NativeFxEngine()
    val dynamicsEngine = DynamicsProcessingEngine()
    private val sessionMuter = SessionMuter()
    val sessionTracker = AudioSessionTracker(appContext)
    val captureBridge = SystemAudioCaptureBridge(appContext, nativeEngine)
    val safetyMonitor = SystemSafetyMonitor(appContext)
    private val standardGrMeter = StandardGrMeter(appContext)

    private val _dspSettings = MutableStateFlow(DSPSettings.load(appContext))
    val dspSettings: StateFlow<DSPSettings> = _dspSettings.asStateFlow()

    private val _processingMode = MutableStateFlow(uiPreferences.processingMode.value)
    val processingMode: StateFlow<ProcessingMode> = _processingMode.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _diagnostics = MutableStateFlow(EngineDiagnostics())
    val diagnostics: StateFlow<EngineDiagnostics> = _diagnostics.asStateFlow()

    private val _isAudioActive = MutableStateFlow(false)
    val isAudioActive: StateFlow<Boolean> = _isAudioActive.asStateFlow()

    private val _isAutoBypassedForPulseDsp = MutableStateFlow(false)
    val isAutoBypassedForPulseDsp: StateFlow<Boolean> = _isAutoBypassedForPulseDsp.asStateFlow()

    val isScreenInteractive: StateFlow<Boolean> = safetyMonitor.isScreenInteractive

    private var started = false
    private var lastDevice: ConnectedAudioDevice? = null
    private var pendingFullCoreDsp = false

    var onRequestMediaProjection: (() -> Unit)? = null

    init {
        privilegeManager.onPrivilegeReady = {
            if (pendingFullCoreDsp) {
                pendingFullCoreDsp = false
                setProcessingMode(ProcessingMode.FULL_COREDSP)
            }
        }

        sessionTracker.onSessionsChanged = { sessions ->
            if (_processingMode.value == ProcessingMode.STANDARD_DYNAMICS) {
                dynamicsEngine.syncSessions(sessions)
            } else {
                syncCoreDspMutingAndOutput()
            }
            refreshDiagnostics()
        }

        safetyMonitor.onBecomingNoisy = {
            nativeEngine.triggerSafeRamp()
            if (_processingMode.value == ProcessingMode.FULL_COREDSP) {
                nativeEngine.resetDsp()
            }
        }

        // Suspend Full CoreDSP audio capture cleanly during phone/VoIP calls.
        scope.launch {
            safetyMonitor.isInCallOrComm.collect { inCall ->
                if (!started || _processingMode.value != ProcessingMode.FULL_COREDSP) return@collect
                if (inCall) {
                    sessionMuter.stop()
                    captureBridge.suspendForCall()
                } else {
                    captureBridge.resumeAfterCall()
                    syncCoreDspMutingAndOutput()
                }
                refreshDiagnostics()
            }
        }

        // If privileged Shizuku/Root bridge is revoked while in Full CoreDSP Mode, fall back gracefully.
        scope.launch {
            privilegeManager.status.collect { status ->
                if (!started || _processingMode.value != ProcessingMode.FULL_COREDSP) return@collect
                val cap = captureBridge.state.value
                if (cap.running &&
                    !status.bridgeConnected &&
                    !status.capturePermissionsGranted &&
                    cap.source != CaptureSourceType.PLAYBACK_CAPTURE
                ) {
                    sessionMuter.stop()
                    captureBridge.stop()
                    dynamicsEngine.start(effectiveSettings(_dspSettings.value), sessionTracker.currentSessionIds())
                    _processingMode.value = ProcessingMode.STANDARD_DYNAMICS
                    uiPreferences.setProcessingMode(ProcessingMode.STANDARD_DYNAMICS)
                    showBanner("Privilege lost — switched to Standard Mode")
                    refreshDiagnostics()
                }
            }
        }

        scope.launch {
            captureBridge.state.collect { cap ->
                _isAudioActive.value = if (_processingMode.value == ProcessingMode.FULL_COREDSP) {
                    cap.isAudioActive && !cap.idleStandby && !cap.suspendedForCall
                } else {
                    safetyMonitor.isMusicActive()
                }
                refreshDiagnostics()
            }
        }

        // Track active media playback so UI / Standard Mode know when audio is playing.
        scope.launch {
            mediaObserver.nowPlaying.collect { np ->
                if (_processingMode.value == ProcessingMode.STANDARD_DYNAMICS) {
                    _isAudioActive.value = np.isPlaying || safetyMonitor.isMusicActive()
                }
            }
        }

        // Auto-bypass PulseFX while PulseDSP player is playing to prevent double processing.
        scope.launch {
            combine(
                uiPreferences.autoBypassPulseDsp,
                sessionTracker.isPulseDspSessionActive,
                mediaObserver.isPulseDspPlaying,
                mediaObserver.nowPlaying
            ) { enabled, sessionActive, pulseDspMediaPlaying, nowPlaying ->
                DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                    autoBypassEnabled = enabled,
                    pulseDspSessionActive = sessionActive,
                    nowPlayingPackage = nowPlaying.packageName,
                    nowPlayingIsPlaying = nowPlaying.isPlaying,
                    pulseDspMediaPlaying = pulseDspMediaPlaying
                )
            }.collect { shouldBypass ->
                if (_isAutoBypassedForPulseDsp.value != shouldBypass) {
                    _isAutoBypassedForPulseDsp.value = shouldBypass
                    applyEffectiveSettings(_dspSettings.value)
                    syncCoreDspMutingAndOutput()
                    refreshDiagnostics()
                }
            }
        }

        // Smart device routing + click-free ramp + speaker-to-headphones hearing protection.
        scope.launch {
            deviceDetector.activeDevice.collect { device ->
                val prev = lastDevice
                lastDevice = device
                if (prev != null && prev.key != device.key) {
                    nativeEngine.triggerSafeRamp()
                    val bound = if (uiPreferences.autoSwitchProfiles.value) {
                        profileManager.profileForDevice(device.key)
                    } else {
                        null
                    }
                    if (bound != null && bound.id != profileManager.activeProfileId.value) {
                        applyProfile(bound.id, announce = true)
                    } else {
                        val protected = AudioDeviceRouter.applyHearingProtection(
                            previous = prev,
                            next = device,
                            current = _dspSettings.value,
                            hasBoundProfileForNext = bound != null
                        )
                        if (protected != _dspSettings.value) {
                            updateDspSettings { protected }
                            showBanner("Hearing protection enabled")
                        }
                    }
                }
            }
        }
    }

    fun ensureStarted() {
        if (started) return
        started = true
        safetyMonitor.start()
        deviceDetector.start()
        sessionTracker.start()
        mediaObserver.start()
        val eff = effectiveSettings(_dspSettings.value)
        nativeEngine.applySettings(eff)
        when (_processingMode.value) {
            ProcessingMode.STANDARD_DYNAMICS -> {
                dynamicsEngine.start(eff, sessionTracker.currentSessionIds())
            }
            ProcessingMode.FULL_COREDSP -> {
                val ok = captureBridge.start(excludePulseDsp = uiPreferences.autoBypassPulseDsp.value)
                if (!ok) {
                    sessionMuter.stop()
                    _processingMode.value = ProcessingMode.STANDARD_DYNAMICS
                    uiPreferences.setProcessingMode(ProcessingMode.STANDARD_DYNAMICS)
                    dynamicsEngine.start(eff, sessionTracker.currentSessionIds())
                    showBanner(captureBridge.state.value.lastError ?: "Fallback to Standard Mode")
                } else {
                    syncCoreDspMutingAndOutput()
                }
            }
        }
        refreshDiagnostics()
    }

    fun stopEngine() {
        started = false
        standardGrMeter.release()
        sessionMuter.stop()
        captureBridge.stop()
        dynamicsEngine.stop()
        sessionTracker.stop()
        mediaObserver.stop()
        safetyMonitor.stop()
        deviceDetector.stop()
        refreshDiagnostics()
    }

    fun onMediaProjectionReady(projection: MediaProjection) {
        pendingFullCoreDsp = false
        setProcessingMode(ProcessingMode.FULL_COREDSP, mediaProjection = projection)
    }

    fun setProcessingMode(mode: ProcessingMode, mediaProjection: MediaProjection? = null) {
        if (_processingMode.value == mode && started && mediaProjection == null) return
        if (mode == ProcessingMode.FULL_COREDSP) {
            if (mediaProjection == null) {
                privilegeManager.refreshState()
                val priv = privilegeManager.status.value
                when {
                    priv.rootAvailable && !priv.bridgeConnected -> {
                        pendingFullCoreDsp = true
                        privilegeManager.bindRootService()
                        showBanner("Подключение Magisk RootService...")
                        return
                    }
                    priv.shizukuRunning && !priv.shizukuPermissionGranted -> {
                        pendingFullCoreDsp = true
                        privilegeManager.requestShizukuPermission()
                        showBanner("Запрос разрешения Shizuku...")
                        return
                    }
                    priv.shizukuRunning && priv.shizukuPermissionGranted && !priv.bridgeConnected -> {
                        pendingFullCoreDsp = true
                        privilegeManager.bindShizukuService()
                        showBanner("Подключение Shizuku UserService...")
                        return
                    }
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && onRequestMediaProjection != null -> {
                        showBanner("Подтвердите захват аудио для Full CoreDSP")
                        onRequestMediaProjection?.invoke()
                        return
                    }
                }
            }

            dynamicsEngine.stop()
            val ok = captureBridge.start(
                mediaProjection = mediaProjection,
                excludePulseDsp = uiPreferences.autoBypassPulseDsp.value
            )
            if (!ok) {
                sessionMuter.stop()
                val err = captureBridge.state.value.lastError ?: "Full CoreDSP unavailable"
                showBanner(err)
                dynamicsEngine.start(effectiveSettings(_dspSettings.value), sessionTracker.currentSessionIds())
                _processingMode.value = ProcessingMode.STANDARD_DYNAMICS
                uiPreferences.setProcessingMode(ProcessingMode.STANDARD_DYNAMICS)
            } else {
                _processingMode.value = ProcessingMode.FULL_COREDSP
                uiPreferences.setProcessingMode(ProcessingMode.FULL_COREDSP)
                syncCoreDspMutingAndOutput()
                showBanner("Full CoreDSP Mode active")
            }
        } else {
            pendingFullCoreDsp = false
            sessionMuter.stop()
            captureBridge.stop()
            dynamicsEngine.start(effectiveSettings(_dspSettings.value), sessionTracker.currentSessionIds())
            _processingMode.value = ProcessingMode.STANDARD_DYNAMICS
            uiPreferences.setProcessingMode(ProcessingMode.STANDARD_DYNAMICS)
            showBanner("Standard DynamicsProcessing active")
        }
        refreshDiagnostics()
    }

    fun updateDspSettings(transform: (DSPSettings) -> DSPSettings) {
        val next = transform(_dspSettings.value)
        _dspSettings.value = next
        next.save(appContext)
        applyEffectiveSettings(next)
        refreshDiagnostics()
    }

    fun toggleGlobalBypass() {
        updateDspSettings { it.copy(globalBypass = !it.globalBypass) }
    }

    fun applyProfile(profileId: String, announce: Boolean = false) {
        val profile = profileManager.getProfileById(profileId) ?: return
        profileManager.setActiveProfileId(profile.id)
        val next = profile.settings.copy(globalBypass = false)
        _dspSettings.value = next
        next.save(appContext)
        nativeEngine.triggerSafeRamp()
        applyEffectiveSettings(next)
        if (announce) {
            showBanner("Profile: ${profile.name}")
        }
        refreshDiagnostics()
    }

    private fun effectiveSettings(settings: DSPSettings): DSPSettings =
        if (_isAutoBypassedForPulseDsp.value) settings.copy(globalBypass = true) else settings

    private fun applyEffectiveSettings(settings: DSPSettings) {
        val eff = effectiveSettings(settings)
        nativeEngine.applySettings(eff)
        if (_processingMode.value == ProcessingMode.STANDARD_DYNAMICS) {
            dynamicsEngine.applySettings(eff)
        } else {
            syncCoreDspMutingAndOutput()
        }
    }

    private fun syncCoreDspMutingAndOutput() {
        if (_processingMode.value != ProcessingMode.FULL_COREDSP || !captureBridge.state.value.running) {
            sessionMuter.stop()
            captureBridge.setOutputSuppressed(true)
            return
        }
        val eff = effectiveSettings(_dspSettings.value)
        val bypassed = eff.globalBypass || eff.isZeroCpuBypass || _isAutoBypassedForPulseDsp.value
        if (bypassed) {
            sessionMuter.stop()
            captureBridge.setOutputSuppressed(true)
        } else {
            sessionMuter.syncSessions(
                sessionTracker.currentSessionIds(),
                ownSessionId = captureBridge.ownAudioSessionId
            )
            captureBridge.setOutputSuppressed(!sessionMuter.hasMutedSessions())
        }
    }

    fun setGrMeterActive(active: Boolean) {
        if (active && _processingMode.value == ProcessingMode.STANDARD_DYNAMICS) {
            val targetSession = sessionTracker.currentSessionIds().firstOrNull() ?: 0
            standardGrMeter.setActive(true, targetSession)
        } else {
            standardGrMeter.setActive(false)
        }
    }

    fun getCompressorGainReductionDb(): Float {
        val s = effectiveSettings(_dspSettings.value)
        if (s.globalBypass || s.compressorBypass) return 0f
        return if (_processingMode.value == ProcessingMode.FULL_COREDSP) {
            nativeEngine.getCompressorGainReductionDb()
        } else {
            standardGrMeter.sampleGainReductionDb(s)
        }
    }

    fun showBanner(message: String) {
        _bannerMessage.value = message
    }

    fun clearBanner() {
        _bannerMessage.value = null
    }

    fun refreshDiagnostics() {
        val s = effectiveSettings(_dspSettings.value)
        val autoBypass = _isAutoBypassedForPulseDsp.value
        val mode = _processingMode.value
        if (mode == ProcessingMode.FULL_COREDSP) {
            val cap = captureBridge.state.value
            _diagnostics.value = EngineDiagnostics(
                mode = mode,
                isRunning = cap.running,
                isZeroCpuBypass = s.globalBypass || nativeEngine.isZeroCpuBypass(),
                isAutoBypassedForPulseDsp = autoBypass,
                isSuspendedForCall = cap.suspendedForCall,
                isIdleStandby = cap.idleStandby,
                globalSessionAttached = false,
                attachedSessionCount = sessionMuter.mutedSessionIds.value.size,
                hardwareSampleRate = cap.sampleRate.toDouble(),
                actualBufferMs = cap.bufferMs,
                captureSource = cap.source,
                lastError = cap.lastError
            )
        } else {
            val dp = dynamicsEngine.diagnostics.value
            _diagnostics.value = EngineDiagnostics(
                mode = mode,
                isRunning = started && dp.attachedSessions.isNotEmpty(),
                isZeroCpuBypass = s.globalBypass || s.isZeroCpuBypass,
                isAutoBypassedForPulseDsp = autoBypass,
                isSuspendedForCall = safetyMonitor.isInCallOrComm.value,
                isIdleStandby = false,
                globalSessionAttached = dp.globalAttached,
                attachedSessionCount = dp.attachedSessions.size,
                hardwareSampleRate = 48000.0,
                actualBufferMs = 10.0,
                captureSource = CaptureSourceType.NONE,
                lastError = dp.lastError
            )
        }
    }

    fun release() {
        stopEngine()
        standardGrMeter.release()
        safetyMonitor.release()
        deviceDetector.stop()
        onRequestMediaProjection = null
        scope.cancel()
        nativeEngine.release()
    }
}
