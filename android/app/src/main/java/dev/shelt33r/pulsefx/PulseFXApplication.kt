package dev.shelt33r.pulsefx

import android.app.Application
import dev.shelt33r.pulsefx.audio.PulseFxController
import dev.shelt33r.pulsefx.media.SystemMediaObserver
import dev.shelt33r.pulsefx.privileged.PrivilegeManager
import dev.shelt33r.pulsefx.profiles.AudioDeviceDetector
import dev.shelt33r.pulsefx.profiles.ProfileManager
import dev.shelt33r.pulsefx.ui.theme.UiPreferencesManager

class PulseFXApplication : Application() {

    lateinit var uiPreferences: UiPreferencesManager
        private set
    lateinit var privilegeManager: PrivilegeManager
        private set
    lateinit var deviceDetector: AudioDeviceDetector
        private set
    lateinit var profileManager: ProfileManager
        private set
    lateinit var mediaObserver: SystemMediaObserver
        private set
    lateinit var fxController: PulseFxController
        private set

    override fun onCreate() {
        super.onCreate()
        uiPreferences = UiPreferencesManager(this)
        privilegeManager = PrivilegeManager(this)
        deviceDetector = AudioDeviceDetector(this)
        profileManager = ProfileManager(this)
        mediaObserver = SystemMediaObserver(this)
        fxController = PulseFxController(
            context = this,
            uiPreferences = uiPreferences,
            profileManager = profileManager,
            deviceDetector = deviceDetector,
            privilegeManager = privilegeManager,
            mediaObserver = mediaObserver
        )
    }

    override fun onTerminate() {
        fxController.release()
        privilegeManager.release()
        mediaObserver.stop()
        super.onTerminate()
    }
}
