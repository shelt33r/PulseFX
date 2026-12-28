package dev.shelt33r.pulsefx.privileged

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.ipc.RootService
import dev.shelt33r.pulsefx.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import rikka.shizuku.Shizuku

enum class PrivilegeBackend {
    NONE,
    SHIZUKU,
    ROOT
}

data class PrivilegeStatus(
    val activeBackend: PrivilegeBackend = PrivilegeBackend.NONE,
    val shizukuInstalled: Boolean = false,
    val shizukuRunning: Boolean = false,
    val shizukuPermissionGranted: Boolean = false,
    val rootAvailable: Boolean = false,
    val bridgeConnected: Boolean = false,
    val bridgeUid: Int = -1,
    val capturePermissionsGranted: Boolean = false,
    val allowCaptureBypassActive: Boolean = false,
    val lastMessage: String = ""
)

/**
 * Coordinates Shizuku API 13.1.5 UserService and libsu 6.0.0 RootService bindings
 * for Full CoreDSP Mode system audio capture.
 */
class PrivilegeManager(private val context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(PrivilegeStatus())
    val status: StateFlow<PrivilegeStatus> = _status.asStateFlow()

    var onPrivilegeReady: (() -> Unit)? = null

    @Volatile
    private var bridge: IPulseFxPrivilegedBridge? = null
    private var boundBackend: PrivilegeBackend = PrivilegeBackend.NONE

    private val shizukuUserServiceArgs by lazy {
        Shizuku.UserServiceArgs(ComponentName(appContext, PulseFxShizukuService::class.java))
            .daemon(false)
            .processNameSuffix("shizuku_bridge")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val stub = IPulseFxPrivilegedBridge.Stub.asInterface(service)
            bridge = stub
            scope.launch {
                try {
                    val uid = stub.uid
                    val permOk = stub.grantAudioCapturePermissions(appContext.packageName)
                    _status.value = _status.value.copy(
                        activeBackend = boundBackend,
                        bridgeConnected = true,
                        bridgeUid = uid,
                        capturePermissionsGranted = permOk,
                        lastMessage = "Connected (${stub.privilegeType}, uid=$uid)"
                    )
                    if (boundBackend == PrivilegeBackend.SHIZUKU || boundBackend == PrivilegeBackend.ROOT) {
                        kotlinx.coroutines.withContext(Dispatchers.Main) {
                            onPrivilegeReady?.invoke()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    _status.value = _status.value.copy(
                        bridgeConnected = false,
                        lastMessage = t.message ?: "IPC error"
                    )
                }
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bridge = null
            _status.value = _status.value.copy(
                activeBackend = PrivilegeBackend.NONE,
                bridgeConnected = false,
                bridgeUid = -1,
                allowCaptureBypassActive = false
            )
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshState()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        if (boundBackend == PrivilegeBackend.SHIZUKU) {
            bridge = null
            boundBackend = PrivilegeBackend.NONE
        }
        refreshState()
    }

    private val permissionResultListener = Shizuku.OnRequestPermissionResultListener { reqCode, grantResult ->
        if (reqCode == SHIZUKU_PERMISSION_REQUEST_CODE) {
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            _status.value = _status.value.copy(
                shizukuPermissionGranted = granted,
                lastMessage = if (granted) "Shizuku permission granted" else "Shizuku permission denied"
            )
            if (granted) {
                bindShizukuService()
            }
        }
    }

    init {
        try {
            Shell.enableVerboseLogging = BuildConfig.DEBUG
            Shell.setDefaultBuilder(
                Shell.Builder.create()
                    .setTimeout(10)
            )
        } catch (_: Throwable) {
            // Builder already initialized
        }

        try {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
        } catch (_: Throwable) {
        }

        refreshState()
    }

    fun refreshState() {
        val shizukuInstalled = isPackageInstalled("moe.shizuku.privileged.api")
        val shizukuRunning = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        val shizukuPerm = if (shizukuRunning) {
            try {
                Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
            } catch (_: Throwable) {
                false
            }
        } else {
            false
        }

        _status.value = _status.value.copy(
            shizukuInstalled = shizukuInstalled,
            shizukuRunning = shizukuRunning,
            shizukuPermissionGranted = shizukuPerm,
            rootAvailable = Shell.isAppGrantedRoot() == true
        )
    }

    fun requestShizukuPermission() {
        val running = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        val installed = isPackageInstalled("moe.shizuku.privileged.api")
        if (!running) {
            _status.value = _status.value.copy(
                shizukuInstalled = installed,
                shizukuRunning = false,
                lastMessage = if (installed) "Shizuku is installed but not running" else "Shizuku is not installed"
            )
            return
        }
        _status.value = _status.value.copy(shizukuInstalled = installed, shizukuRunning = true)
        try {
            if (Shizuku.isPreV11()) {
                _status.value = _status.value.copy(lastMessage = "Shizuku version is too old (pre-v11)")
                return
            }
            if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                _status.value = _status.value.copy(shizukuPermissionGranted = true)
                bindShizukuService()
            } else {
                Shizuku.requestPermission(SHIZUKU_PERMISSION_REQUEST_CODE)
                _status.value = _status.value.copy(lastMessage = "Requesting Shizuku permission...")
            }
        } catch (t: Throwable) {
            _status.value = _status.value.copy(lastMessage = t.message ?: "Shizuku permission request failed")
        }
    }

    fun bindShizukuService() {
        val running = try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
        if (!running) {
            _status.value = _status.value.copy(shizukuRunning = false, lastMessage = "Shizuku is not running")
            return
        }
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
        _status.value = _status.value.copy(shizukuRunning = true, shizukuPermissionGranted = granted)
        if (!granted) {
            requestShizukuPermission()
            return
        }
        try {
            boundBackend = PrivilegeBackend.SHIZUKU
            Shizuku.bindUserService(shizukuUserServiceArgs, serviceConnection)
            _status.value = _status.value.copy(lastMessage = "Binding Shizuku UserService...")
        } catch (t: Throwable) {
            boundBackend = PrivilegeBackend.NONE
            _status.value = _status.value.copy(lastMessage = t.message ?: "Shizuku bind failed")
        }
    }

    fun bindRootService() {
        scope.launch {
            try {
                // Close any cached non-root shell so libsu actually re-prompts Magisk/KernelSU/APatch.
                val cached = Shell.getCachedShell()
                if (cached != null && !cached.isRoot) {
                    cached.close()
                }
            } catch (_: Throwable) {
            }

            _status.value = _status.value.copy(lastMessage = "Requesting root access...")
            Shell.getShell { shell ->
                if (!shell.isRoot) {
                    _status.value = _status.value.copy(
                        rootAvailable = false,
                        lastMessage = "Root access denied or unavailable"
                    )
                    return@getShell
                }
                _status.value = _status.value.copy(rootAvailable = true, lastMessage = "Binding RootService...")
                boundBackend = PrivilegeBackend.ROOT
                val intent = Intent(appContext, PulseFxRootService::class.java)
                try {
                    RootService.bind(intent, serviceConnection)
                } catch (t: Throwable) {
                    boundBackend = PrivilegeBackend.NONE
                    _status.value = _status.value.copy(lastMessage = t.message ?: "RootService bind failed")
                }
            }
        }
    }

    fun setAllowCaptureByNoneBypass(enabled: Boolean) {
        val current = bridge
        if (current == null) {
            _status.value = _status.value.copy(lastMessage = "Bind Shizuku or Root service first")
            return
        }
        scope.launch {
            try {
                val ok = current.setAllowCaptureByNoneBypass(enabled, appContext.packageName)
                _status.value = _status.value.copy(
                    allowCaptureBypassActive = enabled && ok,
                    lastMessage = if (ok) {
                        if (enabled) "ALLOW_CAPTURE_BY_NONE bypass enabled" else "Capture bypass disabled"
                    } else {
                        "Capture bypass returned false (uid=${current.uid})"
                    }
                )
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                _status.value = _status.value.copy(lastMessage = t.message ?: "Bypass toggle failed")
            }
        }
    }

    fun unbind() {
        try {
            when (boundBackend) {
                PrivilegeBackend.SHIZUKU -> Shizuku.unbindUserService(shizukuUserServiceArgs, serviceConnection, true)
                PrivilegeBackend.ROOT -> RootService.unbind(serviceConnection)
                PrivilegeBackend.NONE -> Unit
            }
        } catch (_: Throwable) {
        }
        bridge = null
        boundBackend = PrivilegeBackend.NONE
        _status.value = _status.value.copy(
            activeBackend = PrivilegeBackend.NONE,
            bridgeConnected = false,
            bridgeUid = -1,
            allowCaptureBypassActive = false
        )
    }

    fun release() {
        scope.cancel()
        unbind()
        try {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
        } catch (_: Throwable) {
        }
    }

    private fun isPackageInstalled(pkg: String): Boolean = try {
        appContext.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (_: Throwable) {
        false
    }

    private companion object {
        const val SHIZUKU_PERMISSION_REQUEST_CODE = 1337
    }
}
