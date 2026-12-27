package dev.shelt33r.pulsefx.media

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SystemNowPlaying(
    val title: String? = null,
    val artist: String? = null,
    val packageName: String? = null,
    val isPlaying: Boolean = false,
    val artwork: Bitmap? = null,
    val artworkKey: String? = null,
    val hasNotificationAccess: Boolean = false
)

/**
 * Reads active system media playback metadata and artwork via MediaSessionManager
 * to drive PulseFX's static blurred backdrop (falls back to a soft gradient when paused or missing).
 */
class SystemMediaObserver(context: Context) {

    private val appContext = context.applicationContext
    private val mediaSessionManager =
        appContext.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val listenerComponent = ComponentName(appContext, PulseNotificationListener::class.java)

    private var activeController: MediaController? = null
    private var started = false

    private val _nowPlaying = MutableStateFlow(SystemNowPlaying(hasNotificationAccess = hasNotificationListenerAccess()))
    val nowPlaying: StateFlow<SystemNowPlaying> = _nowPlaying.asStateFlow()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        bindBestController(controllers ?: emptyList())
    }

    private val controllerCallback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) {
            publishFromController(activeController)
        }

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            publishFromController(activeController)
        }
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
        } catch (_: SecurityException) {
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = false)
        }
    }

    fun refresh() {
        val hasAccess = hasNotificationListenerAccess()
        if (!hasAccess) {
            detachController()
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = false)
            return
        }
        try {
            val sessions = mediaSessionManager.getActiveSessions(listenerComponent)
            bindBestController(sessions)
        } catch (_: SecurityException) {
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
        detachController()
    }

    private fun bindBestController(controllers: List<MediaController>) {
        val best = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        } ?: controllers.firstOrNull()

        if (best?.sessionToken != activeController?.sessionToken) {
            detachController()
            activeController = best
            activeController?.registerCallback(controllerCallback)
        }
        publishFromController(best)
    }

    private fun detachController() {
        activeController?.let {
            try {
                it.unregisterCallback(controllerCallback)
            } catch (_: Throwable) {
            }
        }
        activeController = null
    }

    private fun publishFromController(controller: MediaController?) {
        val hasAccess = hasNotificationListenerAccess()
        if (controller == null) {
            _nowPlaying.value = SystemNowPlaying(hasNotificationAccess = hasAccess)
            return
        }

        val playing = controller.playbackState?.state == PlaybackState.STATE_PLAYING
        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
        val pkg = controller.packageName

        val bitmap = if (playing) {
            meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
        } else {
            null
        }
        val key = if (bitmap != null) "${pkg}_${title}_${artist}" else null

        _nowPlaying.value = SystemNowPlaying(
            title = title,
            artist = artist,
            packageName = pkg,
            isPlaying = playing,
            artwork = bitmap,
            artworkKey = key,
            hasNotificationAccess = hasAccess
        )
    }
}
