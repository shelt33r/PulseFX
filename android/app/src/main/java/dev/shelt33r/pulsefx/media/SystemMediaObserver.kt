package dev.shelt33r.pulsefx.media

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import dev.shelt33r.pulsefx.audio.AudioSessionTracker
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SystemNowPlaying(
    val title: String? = null,
    val artist: String? = null,
    val packageName: String? = null,
    val isPlaying: Boolean = false,
    val hasNotificationAccess: Boolean = false
)

/**
 * Reads active system media playback metadata via MediaSessionManager
 * to display now-playing info and reliably detect active PulseDSP playback
 * across all concurrent MediaControllers.
 */
class SystemMediaObserver(context: Context) {

    private val appContext = context.applicationContext
    private val mediaSessionManager =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val listenerComponent = ComponentName(appContext, PulseNotificationListener::class.java)

    private val lock = Any()
    private val tracked = LinkedHashMap<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()
    private var started = false

    private val _nowPlaying = MutableStateFlow(SystemNowPlaying(hasNotificationAccess = hasNotificationListenerAccess()))
    val nowPlaying: StateFlow<SystemNowPlaying> = _nowPlaying.asStateFlow()

    private val _isPulseDspPlaying = MutableStateFlow(false)
    val isPulseDspPlaying: StateFlow<Boolean> = _isPulseDspPlaying.asStateFlow()

    private val _playingPackages = MutableStateFlow<Set<String>>(emptySet())
    val playingPackages: StateFlow<Set<String>> = _playingPackages.asStateFlow()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindControllers(controllers ?: emptyList())
    }

    fun hasNotificationListenerAccess(): Boolean {
        val enabled = Settings.Secure.getString(
            appContext.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        return enabled.contains(appContext.packageName)
    }

    fun start() {
        val hasAccess = hasNotificationListenerAccess()
        if (!hasAccess) {
            detachAllControllers()
            _isPulseDspPlaying.value = false
            _playingPackages.value = emptySet()
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = false)
            return
        }
        if (started) {
            refresh()
            return
        }
        try {
            mediaSessionManager.addOnActiveSessionsChangedListener(sessionsListener, listenerComponent)
            started = true
            refresh()
        } catch (_: Throwable) {
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = false)
        }
    }

    fun refresh() {
        val hasAccess = hasNotificationListenerAccess()
        if (!hasAccess) {
            detachAllControllers()
            _isPulseDspPlaying.value = false
            _playingPackages.value = emptySet()
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = false)
            return
        }
        try {
            val sessions = mediaSessionManager.getActiveSessions(listenerComponent)
            bindControllers(sessions)
        } catch (_: Throwable) {
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = false)
        }
    }

    fun stop() {
        if (started) {
            try {
                mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (_: Throwable) {
            }
            started = false
        }
        detachAllControllers()
        _isPulseDspPlaying.value = false
        _playingPackages.value = emptySet()
    }

    private fun bindControllers(controllers: List<MediaController>) {
        synchronized(lock) {
            val activeTokens = controllers.map { it.sessionToken }.toSet()
            val toRemove = tracked.keys.filter { it !in activeTokens }
            toRemove.forEach { token ->
                val (ctrl, cb) = tracked.remove(token) ?: return@forEach
                try {
                    ctrl.unregisterCallback(cb)
                } catch (_: Throwable) {
                }
            }

            for (ctrl in controllers) {
                val token = ctrl.sessionToken
                if (token !in tracked) {
                    val cb = object : MediaController.Callback() {
                        override fun onPlaybackStateChanged(state: PlaybackState?) {
                            publishSnapshot()
                        }

                        override fun onMetadataChanged(metadata: MediaMetadata?) {
                            publishSnapshot()
                        }

                        override fun onSessionDestroyed() {
                            synchronized(lock) {
                                tracked.remove(token)
                            }
                            publishSnapshot()
                        }
                    }
                    try {
                        ctrl.registerCallback(cb)
                        tracked[token] = ctrl to cb
                    } catch (_: Throwable) {
                    }
                }
            }
        }
        publishSnapshot()
    }

    private fun detachAllControllers() {
        synchronized(lock) {
            tracked.values.forEach { (ctrl, cb) ->
                try {
                    ctrl.unregisterCallback(cb)
                } catch (_: Throwable) {
                }
            }
            tracked.clear()
        }
    }

    private fun publishSnapshot() {
        val controllers = synchronized(lock) { tracked.values.map { it.first } }
        val playingPkgs = controllers.mapNotNull { ctrl ->
            runCatching {
                if (isPlayingState(ctrl.playbackState?.state)) ctrl.packageName else null
            }.getOrNull()
        }.filter { it.isNotBlank() }.toSet()
        _playingPackages.value = playingPkgs
        _isPulseDspPlaying.value = AudioSessionTracker.PULSEDSP_PACKAGE in playingPkgs

        val best = controllers.firstOrNull { ctrl ->
            runCatching { isPlayingState(ctrl.playbackState?.state) }.getOrDefault(false)
        } ?: controllers.firstOrNull()
        publishFromController(best)
    }

    private fun isPlayingState(state: Int?): Boolean =
        state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING

    private fun publishFromController(controller: MediaController?) {
        val hasAccess = hasNotificationListenerAccess()
        if (controller == null) {
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = hasAccess)
            return
        }

        val playing = runCatching { isPlayingState(controller.playbackState?.state) }.getOrDefault(false)
        val meta = runCatching { controller.metadata }.getOrNull()
        val title = runCatching { meta?.getString(MediaMetadata.METADATA_KEY_TITLE) }.getOrNull()
        val artist = runCatching { meta?.getString(MediaMetadata.METADATA_KEY_ARTIST) }.getOrNull()
        val pkg = runCatching { controller.packageName }.getOrNull()

        _nowPlaying.value = SystemNowPlaying(
            title = title,
            artist = artist,
            packageName = pkg,
            isPlaying = playing,
            hasNotificationAccess = hasAccess
        )
    }
}
