package dev.shelt33r.pulsefx.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import dev.shelt33r.pulsefx.ui.icons.AppIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsefx.audio.ProcessingMode
import dev.shelt33r.pulsefx.audio.PulseFxController
import dev.shelt33r.pulsefx.media.SystemNowPlaying
import dev.shelt33r.pulsefx.profiles.AudioDeviceType
import dev.shelt33r.pulsefx.profiles.ConnectedAudioDevice
import dev.shelt33r.pulsefx.profiles.ProfileManager
import dev.shelt33r.pulsefx.ui.components.PulseDspControls
import dev.shelt33r.pulsefx.ui.components.PulseFxTopBar
import dev.shelt33r.pulsefx.ui.components.StatusPill
import dev.shelt33r.pulsefx.ui.theme.LocalStrings
import dev.shelt33r.pulsefx.ui.theme.PulseTheme
import dev.shelt33r.pulsefx.ui.theme.oledCardBorder

@Composable
fun HomeScreen(
    fxController: PulseFxController,
    profileManager: ProfileManager,
    activeDevice: ConnectedAudioDevice,
    nowPlaying: SystemNowPlaying,
    bottomContentPadding: Dp
) {
    val s = LocalStrings.current
    val dsp by fxController.dspSettings.collectAsState()
    val mode by fxController.processingMode.collectAsState()
    val diag by fxController.diagnostics.collectAsState()
    val isAutoBypassedForPulseDsp by fxController.isAutoBypassedForPulseDsp.collectAsState()
    val isScreenInteractive by fxController.isScreenInteractive.collectAsState()
    val profiles by profileManager.profiles.collectAsState()
    val activeProfileId by profileManager.activeProfileId.collectAsState()
    val activeProfileName = profiles.firstOrNull { it.id == activeProfileId }?.name

    Column(modifier = Modifier.fillMaxSize()) {
        PulseFxTopBar(
            title = s.homeTitle,
            globalBypass = dsp.globalBypass,
            onToggleBypass = { fxController.toggleGlobalBypass() }
        )

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = 6.dp,
                bottom = bottomContentPadding
            ),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Mode Switcher Pill (Standard vs Full CoreDSP)
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(PulseTheme.SettingsCardSurface.copy(alpha = 0.92f))
                        .oledCardBorder(14.dp)
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ProcessingMode.entries.forEach { option ->
                        val selected = mode == option
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (selected) PulseTheme.Accent else Color.Transparent)
                                .clickable { fxController.setProcessingMode(option) }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = when (option) {
                                    ProcessingMode.STANDARD_DYNAMICS -> s.modeStandard
                                    ProcessingMode.FULL_COREDSP -> s.modeFullCoreDsp
                                },
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (selected) Color.White else PulseTheme.SecondaryText,
                                textAlign = TextAlign.Center,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            // Active Output Device & Zero-CPU Status Card
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(PulseTheme.SettingsCardSurface.copy(alpha = 0.92f))
                        .oledCardBorder(16.dp)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val icon = when (activeDevice.type) {
                        AudioDeviceType.BLUETOOTH -> AppIcons.BluetoothAudio
                        AudioDeviceType.USB_DAC -> AppIcons.Usb
                        AudioDeviceType.WIRED_HEADPHONES -> AppIcons.Headphones
                        AudioDeviceType.SPEAKER -> AppIcons.Speaker
                    }
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(PulseTheme.Accent.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(icon, contentDescription = null, tint = PulseTheme.Accent, modifier = Modifier.size(20.dp))
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = activeDevice.displayName,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val sub = buildString {
                            append(
                                when (activeDevice.type) {
                                    AudioDeviceType.BLUETOOTH -> s.deviceBluetooth
                                    AudioDeviceType.USB_DAC -> s.deviceUsb
                                    AudioDeviceType.WIRED_HEADPHONES -> s.deviceWired
                                    AudioDeviceType.SPEAKER -> s.deviceSpeaker
                                }
                            )
                            if (!activeDevice.codecName.isNullOrBlank()) {
                                append(" · ")
                                append(activeDevice.codecName)
                            }
                            if (!activeProfileName.isNullOrBlank()) {
                                append(" · ")
                                append(activeProfileName)
                            }
                        }
                        Text(
                            text = sub,
                            fontSize = 12.5.sp,
                            color = PulseTheme.SecondaryText,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (isAutoBypassedForPulseDsp) {
                        StatusPill(text = s.pulseDspAutoBypassBadge, color = Color(0xFF38BDF8))
                    } else if (diag.isZeroCpuBypass) {
                        StatusPill(text = s.zeroCpuBadge, color = Color(0xFF4ADE80))
                    } else {
                        StatusPill(
                            text = if (mode == ProcessingMode.FULL_COREDSP) "CoreDSP" else "DP",
                            color = PulseTheme.Accent
                        )
                    }
                }
            }

            // Now Playing MediaSession Chip (when available)
            if (nowPlaying.isPlaying && !nowPlaying.title.isNullOrBlank()) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = AppIcons.MusicNote,
                            contentDescription = null,
                            tint = PulseTheme.Accent,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = listOfNotNull(nowPlaying.title, nowPlaying.artist).joinToString(" — "),
                            fontSize = 13.sp,
                            color = Color.White.copy(alpha = 0.88f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            // Full PulseDSP Controls (Compressor + GR Meter, 10-band EQ, Preamp, Stereo Width, Limiter)
            item {
                Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    PulseDspControls(
                        dsp = dsp,
                        mode = mode,
                        isAutoBypassed = isAutoBypassedForPulseDsp,
                        isScreenInteractive = isScreenInteractive,
                        readGrDb = { fxController.getCompressorGainReductionDb() },
                        onGrMeterActiveChange = { active -> fxController.setGrMeterActive(active) },
                        onUpdateDsp = { transform -> fxController.updateDspSettings(transform) }
                    )
                }
            }
        }
    }
}
