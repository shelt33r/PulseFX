package dev.shelt33r.pulsefx.audio

import android.media.audiofx.DynamicsProcessing
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Mutes individual source app audio sessions during Full CoreDSP AudioPlaybackCapture
 * to prevent audio doubling (raw + captured/processed output playing simultaneously).
 * Never attaches to Global Session 0 or PulseFX's own AudioTrack session ID.
 */
class SessionMuter {

    private val mutedEffects = ConcurrentHashMap<Int, DynamicsProcessing>()

    private val _mutedSessionIds = MutableStateFlow<Set<Int>>(emptySet())
    val mutedSessionIds: StateFlow<Set<Int>> = _mutedSessionIds.asStateFlow()

    fun hasMutedSessions(): Boolean = mutedEffects.isNotEmpty()

    fun syncSessions(openAppSessions: Set<Int>, ownSessionId: Int = 0) {
        val targets = DynamicsProcessingMapper.selectMuteTargetSessions(openAppSessions, ownSessionId)
        val toDetach = mutedEffects.keys.filter { it !in targets }
        toDetach.forEach { detachSession(it) }
        targets.forEach { sessionId ->
            if (!mutedEffects.containsKey(sessionId)) {
                attachMute(sessionId)
            }
        }
        _mutedSessionIds.value = mutedEffects.keys.toSet()
    }

    fun stop() {
        val allKeys = mutedEffects.keys.toList()
        allKeys.forEach { detachSession(it) }
        _mutedSessionIds.value = emptySet()
    }

    private fun attachMute(sessionId: Int) {
        var dp: DynamicsProcessing? = null
        try {
            val config = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                CHANNEL_COUNT,
                false,  // preEqInUse
                0,
                false,  // mbcInUse
                0,
                false,  // postEqInUse
                0,
                false   // limiterInUse
            ).build()
            dp = DynamicsProcessing(PRIORITY, sessionId, config)
            dp.setInputGainAllChannelsTo(MUTE_GAIN_DB)
            dp.enabled = true
            mutedEffects[sessionId] = dp
        } catch (_: Throwable) {
            try {
                dp?.release()
            } catch (_: Throwable) {
            }
        }
    }

    private fun detachSession(sessionId: Int) {
        val dp = mutedEffects.remove(sessionId) ?: return
        try {
            dp.enabled = false
            dp.release()
        } catch (_: Throwable) {
        }
    }

    companion object {
        private const val CHANNEL_COUNT = 2
        private const val PRIORITY = 1000
        private const val MUTE_GAIN_DB = -100.0f
    }
}
