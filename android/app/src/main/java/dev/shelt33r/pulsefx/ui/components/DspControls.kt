package dev.shelt33r.pulsefx.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.shelt33r.pulsefx.audio.BuiltInCompressorPreset
import dev.shelt33r.pulsefx.audio.DSPSettings
import dev.shelt33r.pulsefx.audio.ProcessingMode
import dev.shelt33r.pulsefx.ui.theme.LocalStrings
import dev.shelt33r.pulsefx.ui.theme.PulseTheme
import kotlinx.coroutines.delay
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared Compressor (with GR Meter and A/B Bypass), 10-band ISO Equalizer, Preamp,
 * Post-EQ Output Level, Mid/Side Stereo Width, and Anti-Clip Limiter controls
 * matching PulseDSP's DSPSheet layout and interactions.
 */
@Composable
fun PulseDspControls(
    dsp: DSPSettings,
    mode: ProcessingMode,
    isAutoBypassed: Boolean,
    isScreenInteractive: Boolean,
    readGrDb: () -> Float,
    onGrMeterActiveChange: (Boolean) -> Unit,
    onUpdateDsp: ((DSPSettings) -> DSPSettings) -> Unit
) {
    val s = LocalStrings.current
    var showCompDetails by remember { mutableStateOf(true) }
    var showEqDetails by remember { mutableStateOf(true) }
    var presetMenuExpanded by remember { mutableStateOf(false) }

    // 1. Compressor Card
    DspSectionCard(
        title = s.compressorSection,
        footer = s.compressorFooter
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { presetMenuExpanded = true }
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(s.cppProfile, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
            Spacer(modifier = Modifier.weight(1f))
            Box {
                Text(
                    text = dsp.compressorPreset.title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = PulseTheme.Accent
                )
                DropdownMenu(
                    expanded = presetMenuExpanded,
                    onDismissRequest = { presetMenuExpanded = false },
                    containerColor = PulseTheme.ElevatedSurface
                ) {
                    BuiltInCompressorPreset.entries.forEach { preset ->
                        DropdownMenuItem(
                            text = { Text(preset.title, color = Color.White) },
                            trailingIcon = {
                                if (preset == dsp.compressorPreset) {
                                    Icon(Icons.Rounded.Check, null, tint = PulseTheme.Accent)
                                }
                            },
                            onClick = {
                                presetMenuExpanded = false
                                val defaults = preset.defaultParams()
                                onUpdateDsp {
                                    it.copy(
                                        compressorPreset = preset,
                                        compressorBypass = false,
                                        compressorThresholdDb = defaults.thresholdDb,
                                        compressorRatio = defaults.ratio,
                                        compressorAttackMs = defaults.attackMs,
                                        compressorReleaseMs = defaults.releaseMs,
                                        compressorMix = defaults.mix
                                    )
                                }
                            }
                        )
                    }
                }
            }
        }

        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Bypass", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.weight(1f))
            Switch(
                checked = dsp.compressorBypass,
                onCheckedChange = { checked -> onUpdateDsp { it.copy(compressorBypass = checked) } },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = PulseTheme.Accent
                )
            )
        }

        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            DspParamSlider(
                label = "Output Level",
                valueText = String.format(Locale.US, "%+.1f dB", dsp.compressorOutputDb),
                value = dsp.compressorOutputDb,
                range = -18f..12f
            ) { raw ->
                val snapped = (raw * 2f).roundToInt() / 2f
                onUpdateDsp { it.copy(compressorBypass = false, compressorOutputDb = snapped.coerceIn(-18f, 12f)) }
            }
        }

        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showCompDetails = !showCompDetails }
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (showCompDetails) s.hideCompParams else s.showCompParams,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                color = PulseTheme.Accent,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (showCompDetails) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = PulseTheme.Accent
            )
        }

        if (showCompDetails) {
            HorizontalDivider(color = PulseTheme.DividerColor)
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompressorGainReductionMeter(
                    active = isScreenInteractive &&
                        !dsp.compressorBypass &&
                        !dsp.globalBypass &&
                        !isAutoBypassed &&
                        (mode == ProcessingMode.FULL_COREDSP || mode == ProcessingMode.STANDARD_DYNAMICS),
                    readGrDb = readGrDb,
                    onActiveChange = onGrMeterActiveChange
                )

                DspParamSlider(
                    label = "Threshold",
                    valueText = String.format(Locale.US, "%.1f dB", dsp.compressorThresholdDb),
                    value = dsp.compressorThresholdDb,
                    range = -40f..0f
                ) { raw ->
                    val snapped = (raw * 2f).roundToInt() / 2f
                    onUpdateDsp { it.copy(compressorBypass = false, compressorThresholdDb = snapped.coerceIn(-40f, 0f)) }
                }

                DspParamSlider(
                    label = "Ratio",
                    valueText = String.format(Locale.US, "%.1f:1", dsp.compressorRatio),
                    value = dsp.compressorRatio,
                    range = 1f..20f
                ) { raw ->
                    val snapped = (raw * 2f).roundToInt() / 2f
                    onUpdateDsp { it.copy(compressorBypass = false, compressorRatio = snapped.coerceIn(1f, 20f)) }
                }

                DspParamSlider(
                    label = "Attack",
                    valueText = "${dsp.compressorAttackMs.roundToInt()} ${if (s.isEnglish) "ms" else "мс"}",
                    value = dsp.compressorAttackMs,
                    range = 1f..100f
                ) { raw ->
                    onUpdateDsp { it.copy(compressorBypass = false, compressorAttackMs = raw.roundToInt().toFloat().coerceIn(1f, 100f)) }
                }

                DspParamSlider(
                    label = "Release",
                    valueText = "${dsp.compressorReleaseMs.roundToInt()} ${if (s.isEnglish) "ms" else "мс"}",
                    value = dsp.compressorReleaseMs,
                    range = 10f..500f
                ) { raw ->
                    val snapped = ((raw / 5f).roundToInt() * 5f).coerceIn(10f, 500f)
                    onUpdateDsp { it.copy(compressorBypass = false, compressorReleaseMs = snapped) }
                }

                DspParamSlider(
                    label = "Makeup",
                    valueText = String.format(Locale.US, "%+.1f dB", dsp.compressorMakeupDb),
                    value = dsp.compressorMakeupDb,
                    range = -12f..24f
                ) { raw ->
                    val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-12f, 24f)
                    onUpdateDsp { it.copy(compressorBypass = false, compressorMakeupDb = snapped) }
                }

                if (mode != ProcessingMode.FULL_COREDSP) {
                    StatusPill(
                        text = s.stereoWidthCoreDspHint,
                        color = Color(0xFFFBBF24),
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }

                DspParamSlider(
                    label = "Sidechain HPF",
                    valueText = "${dsp.compressorSidechainHpfHz.roundToInt()} Hz",
                    value = dsp.compressorSidechainHpfHz,
                    range = 20f..500f
                ) { raw ->
                    val snapped = ((raw / 5f).roundToInt() * 5f).coerceIn(20f, 500f)
                    onUpdateDsp { it.copy(compressorBypass = false, compressorSidechainHpfHz = snapped) }
                }

                DspParamSlider(
                    label = "Mix",
                    valueText = "${(dsp.compressorMix * 100f).roundToInt()}%",
                    value = dsp.compressorMix * 100f,
                    range = 0f..100f
                ) { raw ->
                    val pct = raw.roundToInt().coerceIn(0, 100)
                    onUpdateDsp { it.copy(compressorBypass = false, compressorMix = pct / 100f) }
                }
            }
        }
    }

    // 2. 10-Band ISO BiquadEQ Card
    DspSectionCard(title = s.eqSection) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(s.eqBypass, fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Color.White)
                if (dsp.eqBypass || dsp.isEqFlat) {
                    StatusPill(text = s.zeroCpuBadge, color = Color(0xFF4ADE80))
                }
            }
            Switch(
                checked = dsp.eqBypass,
                onCheckedChange = { checked -> onUpdateDsp { it.copy(eqBypass = checked) } },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = PulseTheme.Accent
                )
            )
        }

        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { showEqDetails = !showEqDetails }
                .padding(horizontal = 16.dp, vertical = 13.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (showEqDetails) s.hideEqBands else s.showEqBands,
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Medium,
                color = PulseTheme.Accent,
                modifier = Modifier.weight(1f)
            )
            Icon(
                imageVector = if (showEqDetails) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                contentDescription = null,
                tint = PulseTheme.Accent
            )
        }

        if (showEqDetails) {
            HorizontalDivider(color = PulseTheme.DividerColor)
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EqPresetChip("Flat") {
                        onUpdateDsp { it.copy(preampDb = 0f, eqBands = List(10) { 0f }) }
                    }
                    EqPresetChip("Bass+") {
                        onUpdateDsp {
                            it.copy(eqBypass = false, eqBands = listOf(5f, 4f, 2.5f, 1f, 0f, 0f, 0f, 0f, 0f, 0f))
                        }
                    }
                    EqPresetChip("Vocal") {
                        onUpdateDsp {
                            it.copy(eqBypass = false, eqBands = listOf(-2f, -1f, 0f, 1.5f, 3f, 3.5f, 2f, 0.5f, 0f, 0f))
                        }
                    }
                    EqPresetChip("Club") {
                        onUpdateDsp {
                            it.copy(eqBypass = false, eqBands = listOf(4f, 3f, 1f, 0f, -1f, 0f, 1.5f, 2.5f, 3f, 2f))
                        }
                    }
                }

                DspParamSlider(
                    label = s.preampLabel,
                    valueText = if (dsp.eqAutoPreamp && abs(dsp.eqAutoPreampDb) > 0.01f) {
                        String.format(Locale.US, "%+.1f dB (auto %+.1f)", dsp.preampDb, dsp.effectivePreampDb)
                    } else {
                        String.format(Locale.US, "%+.1f dB", dsp.preampDb)
                    },
                    value = dsp.preampDb,
                    range = -12f..12f
                ) { raw ->
                    val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-12f, 12f)
                    onUpdateDsp { it.copy(preampDb = snapped) }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(s.autoPreampLabel, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        Text(s.autoPreampSub, fontSize = 11.5.sp, color = PulseTheme.SecondaryText)
                    }
                    Switch(
                        checked = dsp.eqAutoPreamp,
                        onCheckedChange = { checked -> onUpdateDsp { it.copy(eqAutoPreamp = checked) } },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = PulseTheme.Accent
                        )
                    )
                }

                DSPSettings.eqFrequencies.forEachIndexed { idx, freq ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = freq,
                            style = PulseTheme.TechMonoStyle,
                            color = PulseTheme.SecondaryText,
                            modifier = Modifier.width(34.dp)
                        )
                        Slider(
                            value = dsp.eqBands.getOrElse(idx) { 0f },
                            onValueChange = { raw ->
                                val snapped = (raw * 2f).roundToInt() / 2f
                                val nextBands = dsp.eqBands.toMutableList().apply {
                                    this[idx] = snapped.coerceIn(-12f, 12f)
                                }
                                onUpdateDsp { it.copy(eqBypass = false, eqBands = nextBands) }
                            },
                            valueRange = -12f..12f,
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White,
                                activeTrackColor = PulseTheme.Accent,
                                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                            ),
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = String.format(Locale.US, "%+.1f", dsp.eqBands.getOrElse(idx) { 0f }),
                            style = PulseTheme.TechMonoStyle,
                            color = Color.White.copy(alpha = 0.85f),
                            textAlign = TextAlign.End,
                            modifier = Modifier.width(44.dp)
                        )
                    }
                }
            }
        }
    }

    // 3. Post-EQ Output Level
    DspSectionCard(title = s.postEqOutputSection) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            DspParamSlider(
                label = "Output Level",
                valueText = String.format(Locale.US, "%+.1f dB", dsp.postEqOutputDb),
                value = dsp.postEqOutputDb,
                range = -18f..12f
            ) { raw ->
                val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-18f, 12f)
                onUpdateDsp { it.copy(postEqOutputDb = snapped) }
            }
        }
    }

    // 4. Stereo Width (Mid/Side)
    DspSectionCard(
        title = s.stereoWidthSection,
        footer = if (mode == ProcessingMode.FULL_COREDSP) s.stereoWidthFooter else "${s.stereoWidthFooter} (${s.stereoWidthCoreDspHint})"
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            if (mode != ProcessingMode.FULL_COREDSP) {
                StatusPill(
                    text = s.stereoWidthCoreDspHint,
                    color = Color(0xFFFBBF24),
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
            DspParamSlider(
                label = s.stereoWidthLabel,
                valueText = String.format(Locale.US, "%.2fx", dsp.stereoWidth),
                value = dsp.stereoWidth,
                range = 0f..2f
            ) { raw ->
                val snapped = ((raw * 100f).roundToInt() / 100f).coerceIn(0f, 2f)
                onUpdateDsp { it.copy(stereoWidth = snapped) }
            }
            if (abs(dsp.stereoWidth - 1.0f) > 0.005f) {
                Text(
                    text = s.reset1x,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = PulseTheme.Accent,
                    modifier = Modifier
                        .align(Alignment.End)
                        .clickable { onUpdateDsp { it.copy(stereoWidth = 1.0f) } }
                        .padding(top = 4.dp, bottom = 2.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))
            HorizontalDivider(color = PulseTheme.DividerColor)
            Spacer(modifier = Modifier.height(6.dp))

            // Mono Sub-Bass (0 = off, 60..200 Hz)
            DspParamSlider(
                label = s.bassMonoLabel,
                valueText = if (dsp.bassMonoHz < 20f) s.bassMonoOff else "${dsp.bassMonoHz.roundToInt()} Hz",
                value = if (dsp.bassMonoHz < 20f) 50f else dsp.bassMonoHz,
                range = 50f..200f
            ) { raw ->
                val next = if (raw < 58f) 0f else ((raw / 5f).roundToInt() * 5f).coerceIn(60f, 200f)
                onUpdateDsp { it.copy(bassMonoHz = next) }
            }

            // Headphone Crossfeed (0..100%)
            DspParamSlider(
                label = s.crossfeedLabel,
                valueText = "${(dsp.crossfeedLevel * 100f).roundToInt()}%",
                value = dsp.crossfeedLevel * 100f,
                range = 0f..100f
            ) { raw ->
                val snapped = ((raw / 5f).roundToInt() * 5f / 100f).coerceIn(0f, 1f)
                onUpdateDsp { it.copy(crossfeedLevel = snapped) }
            }

            // L/R Balance (-6..+6 dB attenuation-only)
            DspParamSlider(
                label = s.balanceLabel,
                valueText = when {
                    abs(dsp.balanceDb) < 0.05f -> s.balanceCenter
                    dsp.balanceDb < 0f -> String.format(Locale.US, "L %.1f dB", abs(dsp.balanceDb))
                    else -> String.format(Locale.US, "R %.1f dB", abs(dsp.balanceDb))
                },
                value = dsp.balanceDb,
                range = -6f..6f
            ) { raw ->
                val snapped = ((raw * 2f).roundToInt() / 2f).coerceIn(-6f, 6f)
                onUpdateDsp { it.copy(balanceDb = if (abs(snapped) < 0.25f) 0f else snapped) }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(s.autoGainMatchLabel, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
                    Text(s.autoGainMatchSub, fontSize = 11.5.sp, color = PulseTheme.SecondaryText)
                }
                Switch(
                    checked = dsp.autoGainMatch,
                    onCheckedChange = { checked -> onUpdateDsp { it.copy(autoGainMatch = checked) } },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = PulseTheme.Accent
                    )
                )
            }
        }
    }

    // 5. Anti-Clip Limiter
    DspSectionCard(
        title = s.limiterSection,
        footer = s.limiterFooter
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Anti-Clip Limiter (-0.5 dB)",
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                color = Color.White,
                modifier = Modifier.weight(1f)
            )
            Switch(
                checked = dsp.limiterEnabled,
                onCheckedChange = { checked -> onUpdateDsp { it.copy(limiterEnabled = checked) } },
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color.White,
                    checkedTrackColor = PulseTheme.Accent
                )
            )
        }
    }
}

@Composable
private fun CompressorGainReductionMeter(
    active: Boolean,
    readGrDb: () -> Float,
    onActiveChange: (Boolean) -> Unit
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var grDb by remember { mutableFloatStateOf(0f) }

    DisposableEffect(Unit) {
        onDispose { onActiveChange(false) }
    }

    // Strictly stops polling (and releases Standard Mode Visualizer) below STARTED or when bypassed.
    LaunchedEffect(active, lifecycleOwner) {
        if (!active) {
            onActiveChange(false)
            grDb = 0f
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            onActiveChange(true)
            try {
                while (true) {
                    val next = readGrDb().coerceIn(-24f, 0f)
                    if (abs(next - grDb) >= 0.1f) {
                        grDb = next
                    }
                    delay(100L)
                }
            } finally {
                onActiveChange(false)
            }
        }
    }

    val fraction = (-grDb / 24f).coerceIn(0f, 1f)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Gain Reduction",
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium
            )
            Text(
                text = String.format(Locale.US, "%.1f dB", grDb),
                style = PulseTheme.TechMonoStyle.copy(fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold),
                color = if (grDb <= -0.5f) PulseTheme.Accent else Color.White.copy(alpha = 0.5f)
            )
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp))
                .background(Color.White.copy(alpha = 0.10f)),
            contentAlignment = Alignment.CenterEnd
        ) {
            if (fraction > 0f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(PulseTheme.Accent)
                )
            }
        }
    }
}

@Composable
private fun DspParamSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
            Spacer(modifier = Modifier.weight(1f))
            Text(valueText, style = PulseTheme.TechMonoStyle, color = PulseTheme.SecondaryText)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = PulseTheme.Accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.16f)
            )
        )
    }
}

@Composable
private fun RowScope.EqPresetChip(title: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .weight(1f)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.10f))
            .clickable(onClick = onClick)
            .padding(vertical = 7.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(title, fontSize = 12.5.sp, fontWeight = FontWeight.Bold, color = Color.White)
    }
}
