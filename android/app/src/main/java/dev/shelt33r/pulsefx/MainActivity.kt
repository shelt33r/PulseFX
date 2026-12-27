package dev.shelt33r.pulsefx

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.shelt33r.pulsefx.audio.PulseFxService
import dev.shelt33r.pulsefx.profiles.AutoEqParser
import dev.shelt33r.pulsefx.ui.screens.RootScreen
import dev.shelt33r.pulsefx.ui.theme.PulseFXTheme

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val app = application as PulseFXApplication
        app.deviceDetector.refresh()
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            PulseFxService.startWithProjection(this, result.resultCode, data)
        } else {
            (application as PulseFXApplication).fxController.showBanner("Audio capture permission denied")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.Q..Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }

        requestRuntimePermissions()
        PulseFxService.start(this)

        val app = application as PulseFXApplication
        app.fxController.onRequestMediaProjection = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            }
        }
        app.fxController.ensureStarted()

        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        }

        setContent {
            val fontOption by app.uiPreferences.fontOption.collectAsState()
            val language by app.uiPreferences.language.collectAsState()
            val oledMode by app.uiPreferences.oledModeEnabled.collectAsState()
            val lifecycleOwner = LocalLifecycleOwner.current

            DisposableEffect(lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_START -> {
                            if (app.fxController.isScreenInteractive.value) {
                                app.mediaObserver.start()
                            }
                            app.privilegeManager.refreshState()
                            app.deviceDetector.refresh()
                        }
                        Lifecycle.Event.ON_STOP -> {
                            app.mediaObserver.stop()
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            PulseFXTheme(fontOption = fontOption, language = language, oledMode = oledMode) {
                RootScreen(
                    fxController = app.fxController,
                    profileManager = app.profileManager,
                    deviceDetector = app.deviceDetector,
                    mediaObserver = app.mediaObserver,
                    uiPreferences = app.uiPreferences
                )
            }
        }
    }

    override fun onDestroy() {
        (application as PulseFXApplication).fxController.onRequestMediaProjection = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun requestRuntimePermissions() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val uri: Uri? = when (intent.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (uri == null) return

        val app = application as PulseFXApplication
        try {
            val content = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return
            val mime = intent.type ?: ""
            if (mime.contains("json") || content.trimStart().startsWith("{")) {
                val imported = app.profileManager.importBackupJson(content)
                if (imported != null) {
                    app.fxController.updateDspSettings { imported }
                    app.fxController.showBanner("JSON backup imported")
                }
            } else {
                val parsed = AutoEqParser.parse(content)
                if (parsed != null) {
                    val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "AutoEq"
                    val next = app.fxController.dspSettings.value.copy(
                        preampDb = parsed.preampDb,
                        eqBypass = false,
                        eqBands = parsed.eqBands
                    )
                    val saved = app.profileManager.saveCustomProfile(name, next, isAutoEq = true)
                    app.fxController.applyProfile(saved.id, announce = false)
                    app.fxController.showBanner("AutoEq: ${saved.name}")
                }
            }
        } catch (_: Throwable) {
        }
    }
}
