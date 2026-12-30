package dev.shelt33r.pulsefx.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.AudioEffect
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.LinkedHashMap

/**
 * Listens for system-wide ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION /
 * ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION broadcasts and AudioPlaybackCallback events
 * so DynamicsProcessing can attach cleanly without duplicating effects or staying active while idle.
 */
class AudioSessionTracker(private val context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val lock = Any()
    private val sessionsMap = LinkedHashMap<Int, String>()
    private val pulseDspSessions = LinkedHashSet<Int>()
    private var registered = false
    private var pendingRecheckRunnable: Runnable? = null

    private val _activeSessions = MutableStateFlow<Map<Int, String>>(emptyMap())
    val activeSessions: StateFlow<Map<Int, String>> = _activeSessions.asStateFlow()

    private val _isPulseDspSessionActive = MutableStateFlow(false)
    val isPulseDspSessionActive: StateFlow<Boolean> = _isPulseDspSessionActive.asStateFlow()

    private val _isPlaybackActive = MutableStateFlow(false)
    val isPlaybackActive: StateFlow<Boolean> = _isPlaybackActive.asStateFlow()

    var onSessionsChanged: ((Set<Int>) -> Unit)? = null
    var onPlaybackActiveChanged: ((Boolean) -> Unit)? = null

    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            updatePlaybackActive(configs)
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent == null) return
            val sessionId = intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioManager.ERROR)
            if (sessionId <= 0 || sessionId == AudioManager.ERROR) return
            val pkg = intent.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: "unknown"
            if (pkg == appContext.packageName) return

            if (pkg == PULSEDSP_PACKAGE) {
                val pulseChanged = synchronized(lock) {
                    when (intent.action) {
                        AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> pulseDspSessions.add(sessionId)
                        AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> pulseDspSessions.remove(sessionId)
                        else -> false
                    }
                }
                if (pulseChanged) {
                    _isPulseDspSessionActive.value = synchronized(lock) { pulseDspSessions.isNotEmpty() }
                }
                return
            }

            if (pkg in EXCLUDED_PACKAGES) return

            val changed = synchronized(lock) {
                when (intent.action) {
                    AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                        val isNew = sessionsMap[sessionId] != pkg
                        sessionsMap[sessionId] = pkg
                        while (sessionsMap.size > DynamicsProcessingMapper.MAX_TRACKED_SESSIONS) {
                            val oldestKey = sessionsMap.keys.firstOrNull() ?: break
                            sessionsMap.remove(oldestKey)
                        }
                        isNew
                    }
                    AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                        sessionsMap.remove(sessionId) != null
                    }
                    else -> false
                }
            }

            if (changed) {
                val snapshot = synchronized(lock) { sessionsMap.toMap() }
                _activeSessions.value = snapshot
                onSessionsChanged?.invoke(snapshot.keys)
            }
            updatePlaybackActive(runCatching { audioManager.activePlaybackConfigurations }.getOrNull())
        }
    }

    private fun updatePlaybackActive(configs: List<AudioPlaybackConfiguration>?) {
        val musicActive = safeIsMusicActive()
        val hasMediaConfig = configs?.any { cfg ->
            runCatching { isMediaLikeUsage(cfg.audioAttributes.usage) }.getOrDefault(false)
        } == true

        if (configs != null && configs.isEmpty() && !musicActive) {
            var pulseCleared = false
            val clearedSnapshot = synchronized(lock) {
                if (pulseDspSessions.isNotEmpty()) {
                    pulseDspSessions.clear()
                    pulseCleared = true
                }
                if (sessionsMap.isNotEmpty()) {
                    sessionsMap.clear()
                    emptyMap<Int, String>()
                } else {
                    null
                }
            }
            if (pulseCleared) {
                _isPulseDspSessionActive.value = false
            }
            if (clearedSnapshot != null) {
                _activeSessions.value = clearedSnapshot
                onSessionsChanged?.invoke(emptySet())
            }
        }

        val active = musicActive || hasMediaConfig
        if (hasMediaConfig && !musicActive) {
            pendingRecheckRunnable?.let { mainHandler.removeCallbacks(it) }
            val recheck = Runnable {
                pendingRecheckRunnable = null
                val nowMusicActive = safeIsMusicActive()
                if (!nowMusicActive && _isPlaybackActive.value) {
                    _isPlaybackActive.value = false
                    onPlaybackActiveChanged?.invoke(false)
                }
            }
            pendingRecheckRunnable = recheck
            mainHandler.postDelayed(recheck, PLAYBACK_RECHECK_DELAY_MS)
        } else {
            pendingRecheckRunnable?.let { mainHandler.removeCallbacks(it) }
            pendingRecheckRunnable = null
        }

        if (_isPlaybackActive.value != active) {
            _isPlaybackActive.value = active
            onPlaybackActiveChanged?.invoke(active)
        }
    }

    private fun isMediaLikeUsage(usage: Int): Boolean =
        usage == AudioAttributes.USAGE_MEDIA ||
            usage == AudioAttributes.USAGE_GAME ||
            usage == AudioAttributes.USAGE_UNKNOWN ||
            usage == AudioAttributes.USAGE_ASSISTANT

    private fun safeIsMusicActive(): Boolean = try {
        audioManager.isMusicActive
    } catch (_: Throwable) {
        false
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
            audioManager.registerAudioPlaybackCallback(playbackCallback, mainHandler)
            registered = true
            updatePlaybackActive(runCatching { audioManager.activePlaybackConfigurations }.getOrNull())
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        if (!registered) return
        pendingRecheckRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRecheckRunnable = null
        try {
            appContext.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
        try {
            audioManager.unregisterAudioPlaybackCallback(playbackCallback)
        } catch (_: Throwable) {
        }
        synchronized(lock) {
            pulseDspSessions.clear()
        }
        _isPulseDspSessionActive.value = false
        _isPlaybackActive.value = false
        registered = false
    }

    fun currentSessionIds(): Set<Int> = synchronized(lock) { sessionsMap.keys.toSet() }

    fun hasSessionForPackage(packageName: String?): Boolean {
        if (packageName.isNullOrBlank()) return false
        return synchronized(lock) { sessionsMap.values.any { it == packageName } }
    }

    companion object {
        const val PULSEDSP_PACKAGE = "dev.shelt33r.pulsedsp"
        private const val PLAYBACK_RECHECK_DELAY_MS = 200L

        private val EXCLUDED_PACKAGES = setOf(
            PULSEDSP_PACKAGE,
            "com.android.musicfx",
            "com.dolby.daxservice",
            "com.sec.android.app.soundalive",
            "com.miui.misound",
            "com.oneplus.sound.tuner",
            "com.motorola.dolby.dolbyui"
        )
    }
}
