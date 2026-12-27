package dev.shelt33r.pulsefx.profiles

import dev.shelt33r.pulsefx.audio.DSPSettings
import java.util.Locale

enum class AudioOutputKind {
    SPEAKER,
    WIRED_HEADPHONES,
    USB_DAC,
    BLUETOOTH_A2DP_OR_BLE,
    BLUETOOTH_SCO
}

data class AudioOutputDescriptor(
    val kind: AudioOutputKind,
    val productName: String? = null,
    val address: String? = null
)

/**
 * Pure-Kotlin audio output priority router and hearing-protection guard.
 *
 * Priority order (highest to lowest):
 * 1. USB DAC
 * 2. Bluetooth A2DP / LE Audio (keyed by normalized MAC address when available)
 * 3. Wired 3.5mm / Analog Line
 * 4. Bluetooth SCO (calls / headset)
 * 5. Built-in Phone Speaker
 */
object AudioDeviceRouter {

    private val invalidAddresses = setOf(
        "",
        "00:00:00:00:00:00",
        "02:00:00:00:00:00"
    )

    fun resolveActiveDevice(outputs: List<AudioOutputDescriptor>): ConnectedAudioDevice {
        val usb = outputs.firstOrNull { it.kind == AudioOutputKind.USB_DAC }
        if (usb != null) {
            val name = usb.productName?.trim().takeUnless { it.isNullOrBlank() } ?: "USB DAC"
            val addr = normalizeAddress(usb.address)
            val key = "usb:${(addr ?: name).lowercase(Locale.ROOT)}"
            return ConnectedAudioDevice(
                key = key,
                type = AudioDeviceType.USB_DAC,
                displayName = name,
                address = addr
            )
        }

        val btA2dp = outputs.firstOrNull { it.kind == AudioOutputKind.BLUETOOTH_A2DP_OR_BLE }
        if (btA2dp != null) {
            return buildBluetoothDevice(btA2dp)
        }

        val wired = outputs.firstOrNull { it.kind == AudioOutputKind.WIRED_HEADPHONES }
        if (wired != null) {
            val name = wired.productName?.trim().takeUnless { it.isNullOrBlank() } ?: "Wired Headphones"
            return ConnectedAudioDevice(
                key = "wired:default",
                type = AudioDeviceType.WIRED_HEADPHONES,
                displayName = name
            )
        }

        val btSco = outputs.firstOrNull { it.kind == AudioOutputKind.BLUETOOTH_SCO }
        if (btSco != null) {
            return buildBluetoothDevice(btSco)
        }

        return ConnectedAudioDevice(
            key = "speaker:default",
            type = AudioDeviceType.SPEAKER,
            displayName = "Phone Speaker"
        )
    }

    /**
     * Hearing-protection guard: prevents sudden volume jumps when switching from
     * the built-in speaker to personal headphones/BT/USB without a dedicated bound profile.
     */
    fun applyHearingProtection(
        previous: ConnectedAudioDevice?,
        next: ConnectedAudioDevice,
        current: DSPSettings,
        hasBoundProfileForNext: Boolean
    ): DSPSettings {
        if (hasBoundProfileForNext) return current
        val transitioningToPersonalAudio =
            previous?.type == AudioDeviceType.SPEAKER &&
                next.type != AudioDeviceType.SPEAKER

        if (!transitioningToPersonalAudio) return current

        val hasPositiveBoost = current.preampDb > 0f ||
            current.postEqOutputDb > 0f ||
            current.eqBands.any { it > 0.05f } ||
            (!current.compressorBypass && current.compressorOutputDb > 0f)

        return current.copy(
            preampDb = current.preampDb.coerceAtMost(0f),
            postEqOutputDb = current.postEqOutputDb.coerceAtMost(0f),
            compressorOutputDb = current.compressorOutputDb.coerceAtMost(0f),
            limiterEnabled = current.limiterEnabled || hasPositiveBoost
        )
    }

    private fun buildBluetoothDevice(desc: AudioOutputDescriptor): ConnectedAudioDevice {
        val name = desc.productName?.trim().takeUnless { it.isNullOrBlank() } ?: "Bluetooth Audio"
        val mac = normalizeAddress(desc.address)?.uppercase(Locale.ROOT)
        val key = if (mac != null) "bt:$mac" else "bt:${name.lowercase(Locale.ROOT)}"
        return ConnectedAudioDevice(
            key = key,
            type = AudioDeviceType.BLUETOOTH,
            displayName = name,
            address = mac
        )
    }

    private fun normalizeAddress(raw: String?): String? {
        val trimmed = raw?.trim() ?: return null
        return if (trimmed in invalidAddresses) null else trimmed
    }
}
