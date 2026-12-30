package dev.shelt33r.pulsefx.media

import android.service.notification.NotificationListenerService
import dev.shelt33r.pulsefx.PulseFXApplication
import dev.shelt33r.pulsefx.audio.PulseFxService

/**
 * Required by Android to query active media sessions via MediaSessionManager.getActiveSessions()
 * for Per-App Auto-Bypass, Per-App Pitch Shift, and now-playing info.
 * Also acts as a reliable autostart trigger when system_server rebinds the listener after reboot
 * or app update (even when OEM ROMs delay or suppress BOOT_COMPLETED).
 */
class PulseNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        super.onListenerConnected()
        val app = application as? PulseFXApplication ?: return
        app.mediaObserver.start()
        if (app.uiPreferences.startOnBoot.value) {
            app.fxController.ensureStarted()
            PulseFxService.start(app)
        }
    }
}
