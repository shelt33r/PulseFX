package dev.shelt33r.pulsefx.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.LinkedHashMap

/**
 * Listens for system-wide ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION and
 * ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION broadcasts so DynamicsProcessing
 * can attach cleanly without duplicating effects or colliding with OEM equalizers / PulseDSP.
 */
class AudioSessionTracker(private val context: Context) {

    private val appContext = context.applicationContext
    private val lock = Any()
    private val sessionsMap = LinkedHashMap<Int, String>()
    private val pulseDspSessions = LinkedHashSet<Int>()
    private var registered = false

    private val _activeSessions = MutableStateFlow<Map<Int, String>>(emptyMap())
    val activeSessions: StateFlow<Map<Int, String>> = _activeSessions.asStateFlow()

    private val _isPulseDspSessionActive = MutableStateFlow(false)
    val isPulseDspSessionActive: StateFlow<Boolean> = _isPulseDspSessionActive.asStateFlow()

    var onSessionsChanged: ((Set<Int>) -> Unit)? = null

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
        }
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
            registered = true
        } catch (_: Throwable) {
        }
    }

    fun stop() {
        if (!registered) return
        try {
            appContext.unregisterReceiver(receiver)
        } catch (_: Throwable) {
        }
        synchronized(lock) {
            pulseDspSessions.clear()
        }
        _isPulseDspSessionActive.value = false
        registered = false
    }

    fun currentSessionIds(): Set<Int> = synchronized(lock) { sessionsMap.keys.toSet() }

    companion object {
        const val PULSEDSP_PACKAGE = "dev.shelt33r.pulsedsp"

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
