package dev.shelt33r.pulsefx

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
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
        requestIgnoreBatteryOptimizationsIfNeeded()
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
                            app.mediaObserver.start()
                            app.fxController.refreshModuleStatus()
                            app.deviceDetector.refresh()
                        }
                        Lifecycle.Event.ON_STOP -> Unit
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
        } else {
            requestIgnoreBatteryOptimizationsIfNeeded()
        }
    }

    private fun requestIgnoreBatteryOptimizationsIfNeeded() {
        val pm = getSystemService(POWER_SERVICE) as? PowerManager ?: return
        if (pm.isIgnoringBatteryOptimizations(packageName)) return

        val prefs = getSharedPreferences(BATTERY_PREFS, MODE_PRIVATE)
        if (prefs.getBoolean(KEY_BATTERY_PROMPTED, false)) return
        prefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()

        val directIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        )
        runCatching {
            startActivity(directIntent)
        }.onFailure {
            runCatching {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }
    }

    private companion object {
        const val BATTERY_PREFS = "pulsefx_ui_prefs"
        const val KEY_BATTERY_PROMPTED = "battery_opt_prompted"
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
