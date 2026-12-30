package dev.shelt33r.pulsefx

import dev.shelt33r.pulsefx.audio.DSPSettings
import dev.shelt33r.pulsefx.profiles.AutoEqFormat
import dev.shelt33r.pulsefx.profiles.AutoEqParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class AutoEqParserTest {

    @Test
    fun parsesGraphicEqProfile() {
        val raw = "GraphicEQ: 20 4.0; 32 3.0; 1000 0.0; 8000 -2.0; 16000 -4.0"
        val result = AutoEqParser.parse(raw)
        assertNotNull(result)
        result!!
        assertEquals(AutoEqFormat.GRAPHIC_EQ, result.format)
        assertEquals(10, result.eqBands.size)
        assertEquals(3.0f, result.eqBands[0], 0.05f)   // 32 Hz
        assertEquals(0.0f, result.eqBands[5], 0.05f)   // 1 kHz
        assertEquals(-2.0f, result.eqBands[8], 0.05f)  // 8 kHz
        assertEquals(-4.0f, result.eqBands[9], 0.05f)  // 16 kHz
        assertTrue(result.preampDb <= -2.9f)
    }

    @Test
    fun parsesParametricEqProfileAndSkipsOffFilters() {
        val raw = """
            # AutoEq comment line
            Preamp: -4.5 dB
            Filter 1: ON PK Fc 1000 Hz Gain 4.0 dB Q 1.41
            Filter 2: ON LSC Fc 105 Hz Gain 3.0 dB Q 0.70
            Filter 3: OFF PK Fc 4000 Hz Gain 12.0 dB Q 1.00
            Filter 4: ON HSC Fc 10000 Hz Gain -2.0 dB Q 0.70
        """.trimIndent()
        val result = AutoEqParser.parse(raw)
        assertNotNull(result)
        result!!
        assertEquals(AutoEqFormat.PARAMETRIC_EQ, result.format)
        assertEquals(3, result.filterCount)
        assertEquals(-4.5f, result.preampDb, 0.01f)
        assertTrue("1 kHz should be boosted", result.eqBands[5] > 3.0f)
        assertTrue("32 Hz should be boosted by low shelf", result.eqBands[0] > 1.5f)
        assertTrue("16 kHz should be attenuated by high shelf", result.eqBands[9] < -1.0f)
        assertTrue("4 kHz OFF filter must be ignored", result.eqBands[7] < 3.0f)
    }

    @Test
    fun handlesUtf8BomUtf16LeBomAndDecimalCommas() {
        val text = "Preamp: -3,5 dB\r\nFilter 1: ON PK Fc 1000 Hz Gain 5,0 dB Q 1,41\r\n"

        val utf8BomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            text.toByteArray(Charsets.UTF_8)
        val utf8Result = AutoEqParser.parseBytes(utf8BomBytes)
        assertNotNull(utf8Result)
        assertEquals(-3.5f, utf8Result!!.preampDb, 0.01f)
        assertTrue(utf8Result.eqBands[5] > 4.0f)

        val utf16LeBytes = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) +
            text.toByteArray(Charset.forName("UTF-16LE"))
        val utf16Result = AutoEqParser.parseBytes(utf16LeBytes)
        assertNotNull(utf16Result)
        assertEquals(-3.5f, utf16Result!!.preampDb, 0.01f)
        assertTrue(utf16Result.eqBands[5] > 4.0f)
    }

    @Test
    fun clampsExtremeGainsAndRejectsCorruptInput() {
        val extreme = "GraphicEQ: 20 35.0; 1000 -25.0; 20000 18.0"
        val parsed = AutoEqParser.parse(extreme)
        assertNotNull(parsed)
        parsed!!.eqBands.forEach { g ->
            assertTrue("Gain must stay in [-12, 12], got $g", g in -12f..12f)
        }
        assertTrue(parsed.preampDb in -12f..0f)

        assertNull(AutoEqParser.parse("not an eq file"))
        assertNull(AutoEqParser.parse("   "))
        assertNull(AutoEqParser.parse("Filter 1: ON PK Fc INVALID Hz Gain 3.0 dB Q 1.0"))
        assertNull(AutoEqParser.parseBytes(byteArrayOf()))
    }

    @Test
    fun dspSettingsZeroCpuBypassAndJsonRoundtrip() {
        val flat = DSPSettings()
        assertTrue(flat.isZeroCpuBypass)

        val active = flat.copy(
            preampDb = -2.0f,
            compressorBypass = false,
            eqBands = listOf(3f, 2f, 0f, 0f, -1f, 0f, 1f, 2f, 3f, 1f),
            stereoWidth = 1.25f,
            limiterEnabled = true
        )
        assertFalse(active.isZeroCpuBypass)

        val restored = DSPSettings.fromJson(active.toJson())
        assertEquals(active.preampDb, restored.preampDb, 0.001f)
        assertEquals(active.compressorBypass, restored.compressorBypass)
        assertEquals(active.eqBands, restored.eqBands)
        assertEquals(active.stereoWidth, restored.stereoWidth, 0.001f)
        assertEquals(active.limiterEnabled, restored.limiterEnabled)
    }

    @Test
    fun handlesHighQShelfFiltersWithoutCollapse() {
        val raw = """
            Preamp: -4.0 dB
            Filter 1: ON LSC Fc 105 Hz Gain 4.0 dB Q 1.41
            Filter 2: ON HSC Fc 8000 Hz Gain -3.5 dB Q 2.00
        """.trimIndent()
        val parsed = AutoEqParser.parse(raw)
        assertNotNull(parsed)
        parsed!!
        parsed.eqBands.forEach { g ->
            assertTrue("Band gain must be finite, got $g", g.isFinite())
        }
        assertTrue("32 Hz should be boosted by high-Q low shelf", parsed.eqBands[0] > 3.0f)
        assertTrue("16 kHz should be attenuated by high-Q high shelf", parsed.eqBands[9] < -2.5f)
    }

    @Test
    fun parsesBandwidthOctSyntaxAndAutoComputesMissingPreamp() {
        val raw = "Filter 1: ON PK Fc 1000 Hz Gain 5.0 dB BW Oct 1.0"
        val parsed = AutoEqParser.parse(raw)
        assertNotNull(parsed)
        parsed!!
        assertEquals(AutoEqFormat.PARAMETRIC_EQ, parsed.format)
        assertEquals(1, parsed.filterCount)
        assertTrue("1 kHz band should be boosted near +5 dB, got ${parsed.eqBands[5]}", parsed.eqBands[5] > 4.0f)
        assertTrue("Missing Preamp must auto-compute negative headroom, got ${parsed.preampDb}", parsed.preampDb < -4.0f)
    }
}
