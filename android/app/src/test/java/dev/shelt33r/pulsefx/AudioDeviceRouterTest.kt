package dev.shelt33r.pulsefx

import dev.shelt33r.pulsefx.audio.DSPSettings
import dev.shelt33r.pulsefx.profiles.AudioDeviceRouter
import dev.shelt33r.pulsefx.profiles.AudioDeviceType
import dev.shelt33r.pulsefx.profiles.AudioOutputDescriptor
import dev.shelt33r.pulsefx.profiles.AudioOutputKind
import dev.shelt33r.pulsefx.profiles.ConnectedAudioDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioDeviceRouterTest {

    @Test
    fun prioritizesUsbDacOverBluetoothWiredAndSpeaker() {
        val resolved = AudioDeviceRouter.resolveActiveDevice(
            listOf(
                AudioOutputDescriptor(AudioOutputKind.SPEAKER, "Speaker"),
                AudioOutputDescriptor(AudioOutputKind.WIRED_HEADPHONES, "3.5mm"),
                AudioOutputDescriptor(AudioOutputKind.BLUETOOTH_A2DP_OR_BLE, "Sony WH-1000XM5", "aa:bb:cc:dd:ee:ff"),
                AudioOutputDescriptor(AudioOutputKind.USB_DAC, "FiiO KA3", "usb-01")
            )
        )
        assertEquals(AudioDeviceType.USB_DAC, resolved.type)
        assertEquals("usb:usb-01", resolved.key)
    }

    @Test
    fun prioritizesBluetoothA2dpByNormalizedMacOverWiredAndSco() {
        val resolved = AudioDeviceRouter.resolveActiveDevice(
            listOf(
                AudioOutputDescriptor(AudioOutputKind.BLUETOOTH_SCO, "HandsFree", "11:22:33:44:55:66"),
                AudioOutputDescriptor(AudioOutputKind.WIRED_HEADPHONES, "EarPods"),
                AudioOutputDescriptor(AudioOutputKind.BLUETOOTH_A2DP_OR_BLE, "AirPods Pro", "aa:bb:cc:11:22:33")
            )
        )
        assertEquals(AudioDeviceType.BLUETOOTH, resolved.type)
        assertEquals("bt:AA:BB:CC:11:22:33", resolved.key)
        assertEquals("AA:BB:CC:11:22:33", resolved.address)
    }

    @Test
    fun fallsBackToProductNameWhenMacIsAnonymized() {
        val resolved = AudioDeviceRouter.resolveActiveDevice(
            listOf(
                AudioOutputDescriptor(AudioOutputKind.BLUETOOTH_A2DP_OR_BLE, "Galaxy Buds2", "00:00:00:00:00:00")
            )
        )
        assertEquals(AudioDeviceType.BLUETOOTH, resolved.type)
        assertEquals("bt:galaxy buds2", resolved.key)
        assertEquals(null, resolved.address)
    }

    @Test
    fun fallsBackToWiredThenSpeaker() {
        val wired = AudioDeviceRouter.resolveActiveDevice(
            listOf(
                AudioOutputDescriptor(AudioOutputKind.SPEAKER, "Speaker"),
                AudioOutputDescriptor(AudioOutputKind.WIRED_HEADPHONES, "HD 650")
            )
        )
        assertEquals(AudioDeviceType.WIRED_HEADPHONES, wired.type)
        assertEquals("wired:default", wired.key)

        val speaker = AudioDeviceRouter.resolveActiveDevice(emptyList())
        assertEquals(AudioDeviceType.SPEAKER, speaker.type)
        assertEquals("speaker:default", speaker.key)
    }

    @Test
    fun hearingProtectionClampsPositiveGainAndEnablesLimiterOnSpeakerToHeadphones() {
        val speaker = ConnectedAudioDevice("speaker:default", AudioDeviceType.SPEAKER, "Phone Speaker")
        val bt = ConnectedAudioDevice("bt:AA:BB:CC:DD:EE:FF", AudioDeviceType.BLUETOOTH, "Headphones")
        val loud = DSPSettings(
            preampDb = 6.0f,
            postEqOutputDb = 9.0f,
            compressorBypass = false,
            compressorOutputDb = 6.0f,
            eqBands = listOf(4f, 3f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f),
            limiterEnabled = false
        )

        val guarded = AudioDeviceRouter.applyHearingProtection(
            previous = speaker,
            next = bt,
            current = loud,
            hasBoundProfileForNext = false
        )
        assertEquals(0f, guarded.preampDb, 0.001f)
        assertEquals(0f, guarded.postEqOutputDb, 0.001f)
        assertEquals(0f, guarded.compressorOutputDb, 0.001f)
        assertTrue(guarded.limiterEnabled)
    }
}
