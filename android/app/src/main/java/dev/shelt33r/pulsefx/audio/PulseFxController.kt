package dev.shelt33r.pulsefx.audio

import android.content.Context
import android.media.AudioManager
import dev.shelt33r.pulsefx.media.SystemMediaObserver
import dev.shelt33r.pulsefx.profiles.AudioDeviceDetector
import dev.shelt33r.pulsefx.profiles.AudioDeviceRouter
import dev.shelt33r.pulsefx.profiles.ConnectedAudioDevice
import dev.shelt33r.pulsefx.profiles.ProfileManager
import dev.shelt33r.pulsefx.ui.theme.UiPreferencesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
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
    val attachedSessionIds: List<Int> = emptyList(),
    val effectEnabled: Boolean = false,
    val hasControl: Boolean = false,
    val pitchStatus: String = "Off",
    val hardwareSampleRate: Double = 48000.0,
    val actualBufferMs: Double = 0.0,
    val lastError: String? = null
)

/**
 * Clean 2-mode zero-root runtime orchestrator:
 * - STANDARD_DYNAMICS: Android DynamicsProcessing (API 28+, no module required).
 * - FULL_COREDSP: System-wide C++17 CoreDSP AudioFlinger module (`libpulsefx_effect.so`, Global Session 0).
 */
class PulseFxController(
    context: Context,
    private val uiPreferences: UiPreferencesManager,
    private val profileManager: ProfileManager,
    private val deviceDetector: AudioDeviceDetector,
    private val mediaObserver: SystemMediaObserver
) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val nativeModuleEngine = NativeModuleEngine()
    val dynamicsEngine = DynamicsProcessingEngine()
    val sessionTracker = AudioSessionTracker(appContext)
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

    private val _isAutoBypassedForApp = MutableStateFlow(false)
    val isAutoBypassedForApp: StateFlow<Boolean> = _isAutoBypassedForApp.asStateFlow()

    val isNativeModuleInstalled: StateFlow<Boolean> = nativeModuleEngine.isInstalled
    val isScreenInteractive: StateFlow<Boolean> = safetyMonitor.isScreenInteractive

    private var started = false
    private var lastDevice: ConnectedAudioDevice? = null
    private var standardIdleJob: Job? = null
    private var grMeterActive = false
    private var lastNowPlayingPackage: String? = null
    private val pitchSyncTick = MutableStateFlow(0)

    init {
        dynamicsEngine.setVariant(uiPreferences.dynamicsVariant.value)
        scope.launch {
            uiPreferences.dynamicsVariant.collect { variant ->
                dynamicsEngine.setVariant(variant)
                refreshDiagnostics()
            }
        }

        sessionTracker.onSessionsChanged = {
            if (_processingMode.value == ProcessingMode.STANDARD_DYNAMICS) {
                val targets = resolvedStandardTargetSessions()
                dynamicsEngine.syncSessions(targets)
                if (grMeterActive) {
                    standardGrMeter.setActive(true, targets.firstOrNull() ?: 0)
                }
            }
            refreshDiagnostics()
        }

        sessionTracker.onPlaybackActiveChanged = { active ->
            handlePlaybackStateChanged(active || mediaObserver.nowPlaying.value.isPlaying)
        }

        safetyMonitor.onBecomingNoisy = {
            if (_processingMode.value == ProcessingMode.FULL_COREDSP) {
                nativeModuleEngine.requestAntiClickFade()
            }
        }

        scope.launch {
            safetyMonitor.isInCallOrComm.collect {
                if (started) refreshDiagnostics()
            }
        }

        // Track active media playback so Standard Mode idles cleanly without polling.
        scope.launch {
            mediaObserver.nowPlaying.collect { np ->
                val pkgChanged = lastNowPlayingPackage != np.packageName
                lastNowPlayingPackage = np.packageName
                handlePlaybackStateChanged(np.isPlaying || sessionTracker.isPlaybackActive.value)
                if (started && pkgChanged && _processingMode.value == ProcessingMode.STANDARD_DYNAMICS) {
                    val targets = resolvedStandardTargetSessions()
                    dynamicsEngine.syncSessions(targets)
                    if (grMeterActive) {
                        standardGrMeter.setActive(true, targets.firstOrNull() ?: 0)
                    }
                    refreshDiagnostics()
                }
            }
        }

        // Auto-bypass PulseFX while PulseDSP player or a user-selected bypassed app is playing.
        scope.launch {
            combine(
                uiPreferences.autoBypassPulseDsp,
                uiPreferences.bypassedPackages,
                sessionTracker.isPulseDspSessionActive,
                mediaObserver.isPulseDspPlaying,
                mediaObserver.nowPlaying
            ) { enabled, bypassedPkgs, sessionActive, pulseDspMediaPlaying, nowPlaying ->
                val pulseDspBypass = DynamicsProcessingMapper.shouldAutoBypassForPulseDsp(
                    autoBypassEnabled = enabled,
                    pulseDspSessionActive = if (nowPlaying.hasNotificationAccess) false else sessionActive,
                    nowPlayingPackage = nowPlaying.packageName,
                    nowPlayingIsPlaying = nowPlaying.isPlaying,
                    pulseDspMediaPlaying = pulseDspMediaPlaying
                )
                val appBypass = nowPlaying.isPlaying &&
                    !nowPlaying.packageName.isNullOrBlank() &&
                    bypassedPkgs.contains(nowPlaying.packageName)
                pulseDspBypass to appBypass
            }.collect { (pulseDspBypass, appBypass) ->
                if (_isAutoBypassedForPulseDsp.value != pulseDspBypass ||
                    _isAutoBypassedForApp.value != appBypass
                ) {
                    _isAutoBypassedForPulseDsp.value = pulseDspBypass
                    _isAutoBypassedForApp.value = appBypass
                    applyEffectiveSettings(_dspSettings.value)
                    refreshDiagnostics()
                }
            }
        }

        // Per-app Pitch Shift (Full CoreDSP only): primary per-session AudioEffect + safe Global Session 0 fallback.
        scope.launch {
            combine(
                _processingMode,
                uiPreferences.pitchEnabledPackages,
                uiPreferences.pitchSemitones,
                uiPreferences.pitchGlobalFallback,
                combine(
                    sessionTracker.activeSessions,
                    mediaObserver.playingPackages,
                    _dspSettings,
                    _isAutoBypassedForPulseDsp,
                    _isAutoBypassedForApp
                ) { sessions, playingPkgs, dsp, pulseBypass, appBypass ->
                    PitchRuntimeState(sessions, playingPkgs, dsp.globalBypass || pulseBypass || appBypass)
                }
            ) { mode, pitchPkgs, semitones, allowFallback, runtime ->
                computePitchCommand(mode, pitchPkgs, semitones, allowFallback, runtime)
            }.combine(pitchSyncTick) { cmd, _ -> cmd }.collect { cmd ->
                if (started) {
                    nativeModuleEngine.syncPitch(
                        targetSessions = cmd.targetSessions,
                        semitones = cmd.sessionSemitones,
                        globalFallbackSemitones = cmd.globalFallbackSemitones,
                        reasonIfIdle = cmd.reasonIfIdle
                    )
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
                    if (_processingMode.value == ProcessingMode.FULL_COREDSP) {
                        nativeModuleEngine.requestAntiClickFade()
                    }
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
        nativeModuleEngine.refreshModuleAvailability()

        val eff = effectiveSettings(_dspSettings.value)
        val isPlayingNow = sessionTracker.isPlaybackActive.value ||
            mediaObserver.nowPlaying.value.isPlaying ||
            safetyMonitor.isMusicActive()

        when (_processingMode.value) {
            ProcessingMode.STANDARD_DYNAMICS -> {
                dynamicsEngine.start(
                    eff,
                    resolvedStandardTargetSessions(),
                    startIdle = !isPlayingNow
                )
            }
            ProcessingMode.FULL_COREDSP -> {
                val ok = nativeModuleEngine.start(eff)
                if (!ok) {
                    _processingMode.value = ProcessingMode.STANDARD_DYNAMICS
                    uiPreferences.setProcessingMode(ProcessingMode.STANDARD_DYNAMICS)
                    dynamicsEngine.start(
                        eff,
                        resolvedStandardTargetSessions(),
                        startIdle = !isPlayingNow
                    )
                    showBanner(nativeModuleEngine.diagnostics.value.lastError ?: "CoreDSP Module unavailable — fallback to Standard")
                } else {
                    pitchSyncTick.value += 1
                }
            }
        }
        refreshDiagnostics()
    }

    fun stopEngine() {
        started = false
        standardIdleJob?.cancel()
        standardIdleJob = null
        standardGrMeter.release()
        nativeModuleEngine.stop()
        dynamicsEngine.stop()
        sessionTracker.stop()
        mediaObserver.stop()
        safetyMonitor.stop()
        deviceDetector.stop()
        refreshDiagnostics()
    }

    fun refreshModuleStatus(): Boolean {
        val available = nativeModuleEngine.refreshModuleAvailability()
        refreshDiagnostics()
        return available
    }

    fun setProcessingMode(mode: ProcessingMode) {
        if (_processingMode.value == mode && started) return
        if (mode == ProcessingMode.FULL_COREDSP) {
            dynamicsEngine.stop()
            standardGrMeter.setActive(false)
            val ok = nativeModuleEngine.start(effectiveSettings(_dspSettings.value))
            if (!ok) {
                val err = nativeModuleEngine.diagnostics.value.lastError ?: "CoreDSP Module not installed"
                showBanner(err)
                val isPlayingNow = sessionTracker.isPlaybackActive.value ||
                    mediaObserver.nowPlaying.value.isPlaying ||
                    safetyMonitor.isMusicActive()
                dynamicsEngine.start(
                    effectiveSettings(_dspSettings.value),
                    resolvedStandardTargetSessions(),
                    startIdle = !isPlayingNow
                )
                _processingMode.value = ProcessingMode.STANDARD_DYNAMICS
                uiPreferences.setProcessingMode(ProcessingMode.STANDARD_DYNAMICS)
            } else {
                _processingMode.value = ProcessingMode.FULL_COREDSP
                uiPreferences.setProcessingMode(ProcessingMode.FULL_COREDSP)
                pitchSyncTick.value += 1
                showBanner("Full CoreDSP active (Global Session 0)")
            }
        } else {
            nativeModuleEngine.stop()
            val isPlayingNow = sessionTracker.isPlaybackActive.value ||
                mediaObserver.nowPlaying.value.isPlaying ||
                safetyMonitor.isMusicActive()
            dynamicsEngine.start(
                effectiveSettings(_dspSettings.value),
                resolvedStandardTargetSessions(),
                startIdle = !isPlayingNow
            )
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
        if (_processingMode.value == ProcessingMode.STANDARD_DYNAMICS && safetyMonitor.isMusicActive()) {
            standardIdleJob?.cancel()
            standardIdleJob = null
            dynamicsEngine.setIdleStandby(false)
        }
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
        if (_processingMode.value == ProcessingMode.STANDARD_DYNAMICS && safetyMonitor.isMusicActive()) {
            standardIdleJob?.cancel()
            standardIdleJob = null
            dynamicsEngine.setIdleStandby(false)
        }
        if (_processingMode.value == ProcessingMode.FULL_COREDSP) {
            nativeModuleEngine.requestAntiClickFade()
        }
        applyEffectiveSettings(next)
        if (announce) {
            showBanner("Profile: ${profile.name}")
        }
        refreshDiagnostics()
    }

    private fun effectiveSettings(settings: DSPSettings): DSPSettings =
        if (_isAutoBypassedForPulseDsp.value || _isAutoBypassedForApp.value) {
            settings.copy(globalBypass = true)
        } else {
            settings
        }

    private fun applyEffectiveSettings(settings: DSPSettings) {
        val eff = effectiveSettings(settings)
        when (_processingMode.value) {
            ProcessingMode.STANDARD_DYNAMICS -> dynamicsEngine.applySettings(eff)
            ProcessingMode.FULL_COREDSP -> nativeModuleEngine.applySettings(eff)
        }
    }

    fun setGrMeterActive(active: Boolean) {
        grMeterActive = active
        if (active && _processingMode.value == ProcessingMode.STANDARD_DYNAMICS) {
            val targetSession = resolvedStandardTargetSessions().firstOrNull() ?: 0
            standardGrMeter.setActive(true, targetSession)
        } else {
            standardGrMeter.setActive(false)
        }
    }

    private fun resolvedStandardTargetSessions(): Set<Int> {
        val sessions = sessionTracker.currentSessionIds()
        val nowPlaying = mediaObserver.nowPlaying.value
        val pkg = nowPlaying.packageName
        if (nowPlaying.isPlaying &&
            !pkg.isNullOrBlank() &&
            pkg != AudioSessionTracker.PULSEDSP_PACKAGE &&
            !sessionTracker.hasSessionForPackage(pkg)
        ) {
            return emptySet()
        }
        return sessions
    }

    fun getCompressorGainReductionDb(): Float {
        val s = effectiveSettings(_dspSettings.value)
        if (s.globalBypass || s.compressorBypass) return 0f
        return if (_processingMode.value == ProcessingMode.FULL_COREDSP) {
            nativeModuleEngine.getCompressorGainReductionDb()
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
        val autoBypass = _isAutoBypassedForPulseDsp.value || _isAutoBypassedForApp.value
        val mode = _processingMode.value
        if (mode == ProcessingMode.FULL_COREDSP) {
            val md = nativeModuleEngine.diagnostics.value
            _diagnostics.value = EngineDiagnostics(
                mode = mode,
                isRunning = started && md.attached && md.enabled,
                isZeroCpuBypass = s.globalBypass || md.isZeroCpuBypass,
                isAutoBypassedForPulseDsp = autoBypass,
                isSuspendedForCall = safetyMonitor.isInCallOrComm.value,
                isIdleStandby = false,
                globalSessionAttached = md.attached,
                attachedSessionCount = if (md.attached) 1 else 0,
                attachedSessionIds = if (md.attached) listOf(0) else emptyList(),
                effectEnabled = md.enabled,
                hasControl = md.attached && md.enabled,
                pitchStatus = md.pitchStatus,
                hardwareSampleRate = md.sampleRate.toDouble(),
                actualBufferMs = 0.0,
                lastError = md.lastError
            )
        } else {
            val dp = dynamicsEngine.diagnostics.value
            _diagnostics.value = EngineDiagnostics(
                mode = mode,
                isRunning = started && (dp.attachedSessions.isNotEmpty() || dp.isIdleStandby || s.globalBypass || s.isZeroCpuBypass),
                isZeroCpuBypass = s.globalBypass || s.isZeroCpuBypass,
                isAutoBypassedForPulseDsp = autoBypass,
                isSuspendedForCall = safetyMonitor.isInCallOrComm.value,
                isIdleStandby = dp.isIdleStandby,
                globalSessionAttached = dp.globalAttached,
                attachedSessionCount = dp.attachedSessions.size,
                attachedSessionIds = dp.attachedSessions,
                effectEnabled = dp.enabled,
                hasControl = dp.hasControl,
                hardwareSampleRate = queryOutputSampleRate().toDouble(),
                actualBufferMs = 10.0,
                lastError = dp.lastError
            )
        }
    }

    private fun handlePlaybackStateChanged(active: Boolean) {
        _isAudioActive.value = active
        if (_processingMode.value != ProcessingMode.STANDARD_DYNAMICS) return

        if (active) {
            standardIdleJob?.cancel()
            standardIdleJob = null
            dynamicsEngine.setIdleStandby(false)
            refreshDiagnostics()
        } else if (started && standardIdleJob == null) {
            standardIdleJob = scope.launch {
                delay(STANDARD_IDLE_GRACE_MS)
                standardIdleJob = null
                if (started &&
                    _processingMode.value == ProcessingMode.STANDARD_DYNAMICS &&
                    !sessionTracker.isPlaybackActive.value &&
                    !mediaObserver.nowPlaying.value.isPlaying
                ) {
                    dynamicsEngine.setIdleStandby(true)
                    refreshDiagnostics()
                }
            }
        }
    }

    private fun queryOutputSampleRate(): Int {
        val sr = audioManager.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
        return if (sr != null && sr in 8000..192000) sr else 48000
    }

    fun release() {
        stopEngine()
        scope.cancel()
    }

    private fun computePitchCommand(
        mode: ProcessingMode,
        pitchPkgs: Set<String>,
        semitones: Float,
        allowFallback: Boolean,
        runtime: PitchRuntimeState
    ): PitchCommand = when {
        mode != ProcessingMode.FULL_COREDSP -> PitchCommand(emptySet(), 0f, 0f, "Off (Standard mode)")
        runtime.bypassed -> PitchCommand(emptySet(), 0f, 0f, "Bypassed")
        pitchPkgs.isEmpty() -> PitchCommand(emptySet(), 0f, 0f, "Off (no apps)")
        kotlin.math.abs(semitones) < 0.01f -> PitchCommand(emptySet(), 0f, 0f, "Off (0.0 st)")
        else -> {
            val targetSessions = runtime.sessions
                .filterValues { pkg -> pkg in pitchPkgs }
                .keys
            when {
                targetSessions.isNotEmpty() ->
                    PitchCommand(targetSessions, semitones, 0f, "Waiting")
                !allowFallback ->
                    PitchCommand(emptySet(), 0f, 0f, "Waiting (no session, fallback off)")
                runtime.playingPackages.none { it in pitchPkgs } ->
                    PitchCommand(emptySet(), 0f, 0f, "Idle (target app not playing)")
                runtime.playingPackages.any { it !in pitchPkgs } ->
                    PitchCommand(emptySet(), 0f, 0f, "Paused (other app playing)")
                else ->
                    PitchCommand(emptySet(), semitones, semitones, "Global fallback")
            }
        }
    }

    private data class PitchCommand(
        val targetSessions: Set<Int>,
        val sessionSemitones: Float,
        val globalFallbackSemitones: Float,
        val reasonIfIdle: String
    )

    private data class PitchRuntimeState(
        val sessions: Map<Int, String>,
        val playingPackages: Set<String>,
        val bypassed: Boolean
    )

    private companion object {
        const val STANDARD_IDLE_GRACE_MS = 12_000L
    }
}
