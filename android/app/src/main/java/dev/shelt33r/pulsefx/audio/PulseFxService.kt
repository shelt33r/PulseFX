package dev.shelt33r.pulsefx.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.shelt33r.pulsefx.MainActivity
import dev.shelt33r.pulsefx.PulseFXApplication
import dev.shelt33r.pulsefx.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * Foreground service keeping PulseFX active across the entire device.
 */
class PulseFxService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        if (!startForegroundCompat(buildNotification(modeLabel = "Standard", statusLabel = "Active"))) {
            stopSelf()
            return
        }

        val app = application as PulseFXApplication
        scope.launch {
            combine(
                app.fxController.processingMode,
                app.fxController.dspSettings,
                app.deviceDetector.activeDevice,
                app.fxController.isAutoBypassedForPulseDsp
            ) { mode, settings, device, autoBypassPulseDsp ->
                val modeStr = if (mode == ProcessingMode.FULL_COREDSP) "CoreDSP" else "Standard"
                val statusStr = when {
                    autoBypassPulseDsp -> "PulseDSP Auto-Bypass · ${device.displayName}"
                    settings.globalBypass -> "BYPASS · ${device.displayName}"
                    settings.isZeroCpuBypass -> "Zero-CPU · ${device.displayName}"
                    else -> "ON · ${device.displayName}"
                }
                modeStr to statusStr
            }.collect { (modeStr, statusStr) ->
                runCatching {
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildNotification(modeStr, statusStr))
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as PulseFXApplication
        when (intent?.action) {
            ACTION_TOGGLE_BYPASS -> {
                app.fxController.toggleGlobalBypass()
            }
            ACTION_START_PROJECTION -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
                @Suppress("DEPRECATION")
                val data = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && data != null) {
                    val startedFg = runCatching {
                        startForeground(
                            NOTIFICATION_ID,
                            buildNotification(modeLabel = "CoreDSP", statusLabel = "Starting capture..."),
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or
                                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                        )
                    }.isSuccess
                    if (!startedFg) {
                        app.fxController.showBanner("MediaProjection foreground service denied")
                        return START_NOT_STICKY
                    }
                    val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                    val projection = try {
                        mpm.getMediaProjection(resultCode, data)
                    } catch (_: Throwable) {
                        null
                    }
                    if (projection != null) {
                        app.fxController.onMediaProjectionReady(projection)
                    } else {
                        app.fxController.showBanner("MediaProjection failed")
                    }
                }
            }
            ACTION_STOP -> {
                app.fxController.stopEngine()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                app.fxController.ensureStarted()
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun startForegroundCompat(notification: Notification): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        true
    } catch (_: Exception) {
        false
    }

    private fun buildNotification(modeLabel: String, statusLabel: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val bypassIntent = Intent(this, PulseFxService::class.java).apply {
            action = ACTION_TOGGLE_BYPASS
        }
        val bypassPending = PendingIntent.getService(
            this,
            1,
            bypassIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, PulseFxService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            2,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_pulsefx)
            .setContentTitle("PulseFX · $modeLabel")
            .setContentText(statusLabel)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openPending)
            .addAction(0, "A/B Bypass", bypassPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "PulseFX Audio Engine",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent status for PulseFX system-wide audio processor"
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    companion object {
        private const val CHANNEL_ID = "pulsefx_engine_channel"
        private const val NOTIFICATION_ID = 4201
        const val ACTION_START = "dev.shelt33r.pulsefx.ACTION_START"
        const val ACTION_START_PROJECTION = "dev.shelt33r.pulsefx.ACTION_START_PROJECTION"
        const val ACTION_TOGGLE_BYPASS = "dev.shelt33r.pulsefx.ACTION_TOGGLE_BYPASS"
        const val ACTION_STOP = "dev.shelt33r.pulsefx.ACTION_STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"

        fun start(context: Context) {
            val intent = Intent(context, PulseFxService::class.java).apply {
                action = ACTION_START
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Throwable) {
            }
        }

        fun startWithProjection(context: Context, resultCode: Int, data: Intent) {
            val intent = Intent(context, PulseFxService::class.java).apply {
                action = ACTION_START_PROJECTION
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_RESULT_DATA, data)
            }
            try {
                ContextCompat.startForegroundService(context, intent)
            } catch (_: Throwable) {
            }
        }
    }
}
