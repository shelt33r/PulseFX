package dev.shelt33r.pulsefx.profiles

import dev.shelt33r.pulsefx.audio.DSPSettings
import java.nio.charset.Charset
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class AutoEqFormat {
    GRAPHIC_EQ,
    PARAMETRIC_EQ
}

data class AutoEqParseResult(
    val format: AutoEqFormat,
    val preampDb: Float,
    val eqBands: List<Float>,
    val filterCount: Int
)

/**
 * Pure-Kotlin parser for AutoEq text profiles:
 * 1) GraphicEQ: `GraphicEQ: 20 -2.1; 25 -1.8; ...`
 * 2) ParametricEQ / FixedBandEQ: `Preamp: -4.2 dB` + `Filter 1: ON PK Fc 105 Hz Gain 3.1 dB Q 0.70`
 *
 * Supports UTF-8 (with/without BOM), UTF-16LE/BE BOM, CRLF/LF, decimal commas, and skips OFF filters.
 */
object AutoEqParser {

    private val preampRegex = Regex("""(?i)^\s*Preamp:\s*([+-]?\d+(?:[.,]\d+)?)\s*dB""")
    private val filterRegex = Regex(
        """(?i)^\s*Filter\s+\d+:\s*ON\s+(PK|LSC|HSC|LS|HS)\s+Fc\s+(\d+(?:[.,]\d+)?)\s*Hz\s+Gain\s+([+-]?\d+(?:[.,]\d+)?)\s*dB(?:\s+(?:Q\s+(\d+(?:[.,]\d+)?)|BW\s+Oct\s+(\d+(?:[.,]\d+)?)))?"""
    )

    private data class ParametricFilter(
        val type: String,
        val fc: Double,
        val gainDb: Double,
        val q: Double
    )

    /** Decodes raw file bytes handling UTF-8, UTF-16LE, and UTF-16BE BOMs safely. */
    fun parseBytes(bytes: ByteArray): AutoEqParseResult? {
        if (bytes.isEmpty()) return null
        val text = when {
            bytes.size >= 3 &&
                bytes[0] == 0xEF.toByte() &&
                bytes[1] == 0xBB.toByte() &&
                bytes[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
            bytes.size >= 2 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16LE"))
            bytes.size >= 2 &&
                bytes[0] == 0xFE.toByte() &&
                bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, Charset.forName("UTF-16BE"))
            else ->
                String(bytes, Charsets.UTF_8)
        }
        return parse(text)
    }

    fun parse(rawText: String): AutoEqParseResult? {
        val cleaned = rawText.removePrefix("\uFEFF")
        if (cleaned.isBlank()) return null

        val lines = cleaned.lineSequence().map { it.trim() }.toList()
        val graphicLine = lines.firstOrNull { it.startsWith("GraphicEQ:", ignoreCase = true) }
        if (graphicLine != null) {
            return parseGraphicEq(graphicLine)
        }

        return parseParametricEq(lines)
    }

    private fun parseGraphicEq(line: String): AutoEqParseResult? {
        val body = line.substringAfter(':').trim()
        val points = body.split(';')
            .mapNotNull { token ->
                val parts = token.trim().split(Regex("""\s+"""))
                if (parts.size < 2) return@mapNotNull null
                val freq = parseDoubleLocaleSafe(parts[0]) ?: return@mapNotNull null
                val gain = parseDoubleLocaleSafe(parts[1]) ?: return@mapNotNull null
                if (freq > 0.0 && freq.isFinite() && gain.isFinite()) freq to gain else null
            }
            .sortedBy { it.first }

        if (points.isEmpty()) return null

        val rawBands = DSPSettings.eqCenterFrequenciesHz.map { targetHz ->
            interpolateLogFreq(points, targetHz.toDouble())
        }
        val maxBoost = rawBands.maxOrNull() ?: 0.0
        val preampDb = if (maxBoost > 0.0) (-maxBoost).toFloat().coerceIn(-12f, 0f) else 0f
        val clamped = rawBands.map { it.toFloat().coerceIn(-12f, 12f) }

        return AutoEqParseResult(
            format = AutoEqFormat.GRAPHIC_EQ,
            preampDb = preampDb,
            eqBands = clamped,
            filterCount = points.size
        )
    }

    private fun parseParametricEq(lines: List<String>): AutoEqParseResult? {
        var preampDb = 0f
        var hasExplicitPreamp = false
        val filters = mutableListOf<ParametricFilter>()

        for (line in lines) {
            if (line.isBlank() || line.startsWith("#")) continue
            preampRegex.find(line)?.let { match ->
                val p = parseDoubleLocaleSafe(match.groupValues[1])?.toFloat()
                if (p != null && p.isFinite()) {
                    preampDb = p.coerceIn(-12f, 12f)
                    hasExplicitPreamp = true
                }
            }
            filterRegex.find(line)?.let { match ->
                val type = match.groupValues[1].uppercase()
                val fc = parseDoubleLocaleSafe(match.groupValues[2]) ?: return@let
                val gain = parseDoubleLocaleSafe(match.groupValues[3]) ?: return@let
                val qToken = match.groupValues.getOrNull(4).orEmpty()
                val bwToken = match.groupValues.getOrNull(5).orEmpty()
                val q = when {
                    qToken.isNotBlank() -> parseDoubleLocaleSafe(qToken) ?: 0.7071
                    bwToken.isNotBlank() -> {
                        val bw = parseDoubleLocaleSafe(bwToken) ?: 0.0
                        if (bw > 0.0 && bw.isFinite()) {
                            val twoPow = 2.0.pow(bw)
                            sqrt(twoPow) / (twoPow - 1.0)
                        } else {
                            0.7071
                        }
                    }
                    else -> 0.7071
                }
                if (fc > 0.0 && fc.isFinite() && gain.isFinite() && q.isFinite() && q > 0.05) {
                    filters.add(ParametricFilter(type, fc, gain, q))
                }
            }
        }

        if (filters.isEmpty()) return null

        val fs = 48000.0
        val bands = DSPSettings.eqCenterFrequenciesHz.map { centerHz ->
            var totalDb = 0.0
            for (f in filters) {
                totalDb += evaluateBiquadMagnitudeDb(f, centerHz.toDouble(), fs)
            }
            if (totalDb.isFinite()) totalDb.toFloat().coerceIn(-12f, 12f) else 0f
        }

        if (!hasExplicitPreamp) {
            val maxBoost = bands.maxOrNull() ?: 0f
            if (maxBoost > 0f) {
                preampDb = (-maxBoost).coerceIn(-12f, 0f)
            }
        }

        return AutoEqParseResult(
            format = AutoEqFormat.PARAMETRIC_EQ,
            preampDb = preampDb,
            eqBands = bands,
            filterCount = filters.size
        )
    }

    private fun parseDoubleLocaleSafe(token: String): Double? =
        token.trim().replace(',', '.').toDoubleOrNull()

    private fun interpolateLogFreq(points: List<Pair<Double, Double>>, targetFreq: Double): Double {
        if (targetFreq <= points.first().first) return points.first().second
        if (targetFreq >= points.last().first) return points.last().second

        for (i in 0 until points.size - 1) {
            val (f0, g0) = points[i]
            val (f1, g1) = points[i + 1]
            if (targetFreq in f0..f1) {
                val x0 = ln(f0)
                val x1 = ln(f1)
                val x = ln(targetFreq)
                val t = if (x1 - x0 > 1e-9) (x - x0) / (x1 - x0) else 0.0
                return g0 + (g1 - g0) * t
            }
        }
        return 0.0
    }

    private fun evaluateBiquadMagnitudeDb(filter: ParametricFilter, evalFreq: Double, fs: Double): Double {
        val f0 = filter.fc.coerceIn(10.0, fs * 0.45)
        val a = 10.0.pow(filter.gainDb / 40.0)
        val w0 = 2.0 * PI * f0 / fs
        val cosW0 = cos(w0)
        val sinW0 = sin(w0)

        var b0 = 1.0
        var b1 = 0.0
        var b2 = 0.0
        var a0 = 1.0
        var a1 = 0.0
        var a2 = 0.0

        when (filter.type) {
            "LSC", "LS" -> {
                val alpha = sinW0 / (2.0 * filter.q.coerceIn(0.1, 10.0))
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
                a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            "HSC", "HS" -> {
                val alpha = sinW0 / (2.0 * filter.q.coerceIn(0.1, 10.0))
                val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
                b0 = a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)
                b1 = -2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)
                b2 = a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)
                a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
                a1 = 2.0 * ((a - 1.0) - (a + 1.0) * cosW0)
                a2 = (a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha
            }
            else -> { // PK
                val alpha = sinW0 / (2.0 * filter.q)
                b0 = 1.0 + alpha * a
                b1 = -2.0 * cosW0
                b2 = 1.0 - alpha * a
                a0 = 1.0 + alpha / a
                a1 = -2.0 * cosW0
                a2 = 1.0 - alpha / a
            }
        }

        val w = 2.0 * PI * evalFreq.coerceIn(10.0, fs * 0.49) / fs
        val cosW = cos(w)
        val sinW = sin(w)
        val cos2W = cos(2.0 * w)
        val sin2W = sin(2.0 * w)

        val numRe = b0 + b1 * cosW + b2 * cos2W
        val numIm = -(b1 * sinW + b2 * sin2W)
        val denRe = a0 + a1 * cosW + a2 * cos2W
        val denIm = -(a1 * sinW + a2 * sin2W)

        val numMag2 = numRe * numRe + numIm * numIm
        val denMag2 = (denRe * denRe + denIm * denIm).coerceAtLeast(1e-18)
        return 10.0 * log10((numMag2 / denMag2).coerceAtLeast(1e-18))
    }
}
