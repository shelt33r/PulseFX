package dev.shelt33r.pulsefx.profiles

import android.Manifest
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AudioDeviceType {
    SPEAKER,
    WIRED_HEADPHONES,
    USB_DAC,
    BLUETOOTH
}

data class ConnectedAudioDevice(
    val key: String,
    val type: AudioDeviceType,
    val displayName: String,
    val address: String? = null,
    val codecName: String? = null
)

/**
 * Monitors active audio output routes (Bluetooth with MAC address & codec, USB DAC,
 * wired headphones, built-in speaker) for instant automatic profile switching.
 */
class AudioDeviceDetector(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false
    private var btReceiverRegistered = false
    private var a2dpProxy: BluetoothA2dp? = null

    private val _activeDevice = MutableStateFlow(resolveActiveDevice())
    val activeDevice: StateFlow<ConnectedAudioDevice> = _activeDevice.asStateFlow()

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            refresh()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            refresh()
        }
    }

    private val btReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            refresh()
        }
    }

    private val a2dpServiceListener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (profile == BluetoothProfile.A2DP && proxy is BluetoothA2dp) {
                a2dpProxy = proxy
                refresh()
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.A2DP) {
                a2dpProxy = null
                refresh()
            }
        }
    }

    fun start() {
        if (!registered) {
            try {
                audioManager.registerAudioDeviceCallback(callback, mainHandler)
                registered = true
            } catch (_: Throwable) {
            }
        }
        if (!btReceiverRegistered) {
            val filter = IntentFilter().apply {
                addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                addAction(BluetoothA2dp.ACTION_PLAYING_STATE_CHANGED)
                addAction(ACTION_A2DP_ACTIVE_DEVICE_CHANGED)
                addAction(ACTION_A2DP_CODEC_CONFIG_CHANGED)
            }
            try {
                ContextCompat.registerReceiver(
                    appContext,
                    btReceiver,
                    filter,
                    ContextCompat.RECEIVER_EXPORTED
                )
                btReceiverRegistered = true
            } catch (_: Throwable) {
            }
        }
        bindA2dpProxyIfPermitted()
        refresh()
    }

    fun stop() {
        if (registered) {
            try {
                audioManager.unregisterAudioDeviceCallback(callback)
            } catch (_: Throwable) {
            }
            registered = false
        }
        if (btReceiverRegistered) {
            try {
                appContext.unregisterReceiver(btReceiver)
            } catch (_: Throwable) {
            }
            btReceiverRegistered = false
        }
        unbindA2dpProxy()
    }

    fun refresh() {
        val resolved = resolveActiveDevice()
        if (_activeDevice.value != resolved) {
            _activeDevice.value = resolved
        }
    }

    private fun resolveActiveDevice(): ConnectedAudioDevice {
        val activeOutputs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                audioManager.getAudioDevicesForAttributes(MEDIA_ATTRIBUTES)
                    .takeIf { it.isNotEmpty() }
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }

        val outputs = activeOutputs?.toTypedArray() ?: try {
            audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        } catch (_: Throwable) {
            emptyArray()
        }

        val descriptors = outputs.mapNotNull { info ->
            val kind = when {
                isUsbOutput(info.type) -> AudioOutputKind.USB_DAC
                isBluetoothA2dpOrBle(info.type) -> AudioOutputKind.BLUETOOTH_A2DP_OR_BLE
                isWiredOutput(info.type) -> AudioOutputKind.WIRED_HEADPHONES
                info.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> AudioOutputKind.BLUETOOTH_SCO
                else -> null
            } ?: return@mapNotNull null

            val addr = try {
                info.address
            } catch (_: Throwable) {
                null
            }
            AudioOutputDescriptor(
                kind = kind,
                productName = info.productName?.toString(),
                address = addr
            )
        }

        val base = AudioDeviceRouter.resolveActiveDevice(descriptors)
        return if (base.type == AudioDeviceType.BLUETOOTH) {
            base.copy(codecName = queryActiveA2dpCodecName())
        } else {
            base
        }
    }

    private fun hasBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun bindA2dpProxyIfPermitted() {
        if (a2dpProxy != null || !hasBluetoothConnectPermission()) return
        try {
            val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter: BluetoothAdapter? = btManager?.adapter
            adapter?.getProfileProxy(appContext, a2dpServiceListener, BluetoothProfile.A2DP)
        } catch (_: Throwable) {
        }
    }

    private fun unbindA2dpProxy() {
        val proxy = a2dpProxy ?: return
        a2dpProxy = null
        try {
            val btManager = appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            btManager?.adapter?.closeProfileProxy(BluetoothProfile.A2DP, proxy)
        } catch (_: Throwable) {
        }
    }

    private fun queryActiveA2dpCodecName(): String? {
        val proxy = a2dpProxy ?: return null
        if (!hasBluetoothConnectPermission()) return null
        return try {
            val getCodecStatus = proxy.javaClass.getMethod("getCodecStatus", android.bluetooth.BluetoothDevice::class.java)
            val codecStatus = getCodecStatus.invoke(proxy, null) ?: return null
            val getCodecConfig = codecStatus.javaClass.getMethod("getCodecConfig")
            val codecConfig = getCodecConfig.invoke(codecStatus) ?: return null
            val getCodecType = codecConfig.javaClass.getMethod("getCodecType")
            val codecType = (getCodecType.invoke(codecConfig) as? Int) ?: return null
            when (codecType) {
                CODEC_TYPE_SBC -> "SBC"
                CODEC_TYPE_AAC -> "AAC"
                CODEC_TYPE_APTX -> "aptX"
                CODEC_TYPE_APTX_HD -> "aptX HD"
                CODEC_TYPE_LDAC -> "LDAC"
                CODEC_TYPE_OPUS -> "Opus"
                else -> null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isBluetoothA2dpOrBle(type: Int): Boolean {
        if (type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP) return true
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
            type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                type == AudioDeviceInfo.TYPE_BLE_SPEAKER
            )
    }

    private fun isUsbOutput(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_USB_DEVICE ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_ACCESSORY

    private fun isWiredOutput(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_LINE_ANALOG ||
            type == AudioDeviceInfo.TYPE_AUX_LINE

    companion object {
        private const val ACTION_A2DP_ACTIVE_DEVICE_CHANGED =
            "android.bluetooth.a2dp.profile.action.ACTIVE_DEVICE_CHANGED"
        private const val ACTION_A2DP_CODEC_CONFIG_CHANGED =
            "android.bluetooth.a2dp.profile.action.CODEC_CONFIG_CHANGED"

        private const val CODEC_TYPE_SBC = 0
        private const val CODEC_TYPE_AAC = 1
        private const val CODEC_TYPE_APTX = 2
        private const val CODEC_TYPE_APTX_HD = 3
        private const val CODEC_TYPE_LDAC = 4
        private const val CODEC_TYPE_OPUS = 6

        private val MEDIA_ATTRIBUTES: AudioAttributes by lazy {
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()
        }
    }
}
