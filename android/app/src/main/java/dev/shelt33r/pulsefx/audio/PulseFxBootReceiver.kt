package dev.shelt33r.pulsefx.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import dev.shelt33r.pulsefx.PulseFXApplication
import dev.shelt33r.pulsefx.ui.theme.UiPreferencesManager

/**
 * Restores PulseFX audio processing (CoreDSP Module / Standard Mode) automatically
 * after device reboot or app update when enabled in Settings.
 */
class PulseFxBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in ALLOWED_ACTIONS) {
            return
        }
        val appContext = context.applicationContext
        val app = appContext as? PulseFXApplication
        val prefs = app?.uiPreferences ?: UiPreferencesManager(appContext)
        if (!prefs.startOnBoot.value) return

        val serviceIntent = Intent(appContext, PulseFxService::class.java).apply {
            this.action = PulseFxService.ACTION_START
        }
        val startedFgs = try {
            ContextCompat.startForegroundService(appContext, serviceIntent)
            true
        } catch (t: Throwable) {
            Log.w("PulseFX", "Boot startForegroundService blocked ($action): ${t.message}")
            false
        }
        // Fallback for Android 12–15 when background FGS start from BOOT_COMPLETED is denied.
        if (!startedFgs) {
            app?.fxController?.ensureStarted()
        }
    }

    private companion object {
        val ALLOWED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON"
        )
    }
}
