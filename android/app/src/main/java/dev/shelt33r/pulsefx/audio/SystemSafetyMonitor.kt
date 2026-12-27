package dev.shelt33r.pulsefx.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Executors

/**
 * Monitors system safety & power state:
 * - Active voice/VoIP call mode (MODE_IN_CALL / MODE_IN_COMMUNICATION / MODE_RINGTONE / MODE_CALL_SCREENING)
 * - Screen interactive state (ACTION_SCREEN_OFF / ACTION_SCREEN_ON) for Zero-Overhead UI/polling
 * - Becoming noisy (ACTION_AUDIO_BECOMING_NOISY) when headphones disconnect
 */
class SystemSafetyMonitor(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as PowerManager
    private val executor = Executors.newSingleThreadExecutor()

    private val _isInCallOrComm = MutableStateFlow(isCallMode(audioManager.mode))
    val isInCallOrComm: StateFlow<Boolean> = _isInCallOrComm.asStateFlow()

    private val _isScreenInteractive = MutableStateFlow(powerManager.isInteractive)
    val isScreenInteractive: StateFlow<Boolean> = _isScreenInteractive.asStateFlow()

    var onBecomingNoisy: (() -> Unit)? = null

    private var registered = false
    private var modeListener: AudioManager.OnModeChangedListener? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> _isScreenInteractive.value = false
                Intent.ACTION_SCREEN_ON -> {
                    _isScreenInteractive.value = true
                    refreshCallMode()
                }
                AudioManager.ACTION_AUDIO_BECOMING_NOISY -> {
                    onBecomingNoisy?.invoke()
                }
            }
        }
    }

    fun start() {
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                systemReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            registered = true
        } catch (_: Throwable) {
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val listener = AudioManager.OnModeChangedListener { mode ->
                _isInCallOrComm.value = isCallMode(mode)
            }
            modeListener = listener
            try {
                audioManager.addOnModeChangedListener(executor, listener)
            } catch (_: Throwable) {
            }
        }
        refreshCallMode()
    }

    fun refreshCallMode() {
        _isInCallOrComm.value = isCallMode(audioManager.mode)
    }

    fun isMusicActive(): Boolean = try {
        audioManager.isMusicActive
    } catch (_: Throwable) {
        false
    }

    fun stop() {
        if (registered) {
            try {
                appContext.unregisterReceiver(systemReceiver)
            } catch (_: Throwable) {
            }
            registered = false
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            modeListener?.let {
                try {
                    audioManager.removeOnModeChangedListener(it)
                } catch (_: Throwable) {
                }
            }
            modeListener = null
        }
    }

    fun release() {
        stop()
        executor.shutdownNow()
    }

    private fun isCallMode(mode: Int): Boolean {
        if (mode == AudioManager.MODE_IN_CALL ||
            mode == AudioManager.MODE_IN_COMMUNICATION ||
            mode == AudioManager.MODE_RINGTONE
        ) {
            return true
        }
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            mode == AudioManager.MODE_CALL_SCREENING
    }
}
