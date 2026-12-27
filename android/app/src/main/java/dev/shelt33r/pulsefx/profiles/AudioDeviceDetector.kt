package dev.shelt33r.pulsefx.profiles

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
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
    val address: String? = null
)

/**
 * Monitors active audio output routes (Bluetooth with MAC address, USB DAC,
 * wired headphones, built-in speaker) for instant automatic profile switching.
 */
class AudioDeviceDetector(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var registered = false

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

    fun start() {
        if (registered) return
        try {
            audioManager.registerAudioDeviceCallback(callback, mainHandler)
            registered = true
        } catch (_: Throwable) {
        }
        refresh()
    }

    fun stop() {
        if (!registered) return
        try {
            audioManager.unregisterAudioDeviceCallback(callback)
        } catch (_: Throwable) {
        }
        registered = false
    }

    fun refresh() {
        val resolved = resolveActiveDevice()
        if (_activeDevice.value != resolved) {
            _activeDevice.value = resolved
        }
    }

    private fun resolveActiveDevice(): ConnectedAudioDevice {
        val outputs = try {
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

        return AudioDeviceRouter.resolveActiveDevice(descriptors)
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
}
