package dev.shelt33r.pulsefx.media

import android.service.notification.NotificationListenerService

/**
 * Required by Android to query active media sessions via MediaSessionManager.getActiveSessions()
 * so PulseFX can generate its static blurred backdrop from the currently playing track's artwork.
 */
class PulseNotificationListener : NotificationListenerService()
