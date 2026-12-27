package dev.shelt33r.pulsefx.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import dev.shelt33r.pulsefx.ui.icons.AppIcons
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsefx.BuildConfig
import dev.shelt33r.pulsefx.audio.ProcessingMode
import dev.shelt33r.pulsefx.audio.PulseFxController
import dev.shelt33r.pulsefx.media.SystemNowPlaying
import dev.shelt33r.pulsefx.privileged.PrivilegeBackend
import dev.shelt33r.pulsefx.profiles.ProfileManager
import dev.shelt33r.pulsefx.ui.components.DspSectionCard
import dev.shelt33r.pulsefx.ui.components.PulseFxTopBar
import dev.shelt33r.pulsefx.ui.components.SettingActionRow
import dev.shelt33r.pulsefx.ui.components.SettingToggleRow
import dev.shelt33r.pulsefx.ui.components.StatusPill
import dev.shelt33r.pulsefx.ui.theme.AppLanguage
import dev.shelt33r.pulsefx.ui.theme.LocalStrings
import dev.shelt33r.pulsefx.ui.theme.PulseFontOption
import dev.shelt33r.pulsefx.ui.theme.PulseTheme
import dev.shelt33r.pulsefx.ui.theme.UiPreferencesManager
import java.util.Locale

@Composable
fun SettingsScreen(
    fxController: PulseFxController,
    profileManager: ProfileManager,
    uiPreferences: UiPreferencesManager,
    nowPlaying: SystemNowPlaying,
    bottomContentPadding: Dp
) {
    val s = LocalStrings.current
    val context = LocalContext.current

    val dsp by fxController.dspSettings.collectAsState()
    val mode by fxController.processingMode.collectAsState()
    val diag by fxController.diagnostics.collectAsState()
    val priv by fxController.privilegeManager.status.collectAsState()

    val language by uiPreferences.language.collectAsState()
    val fontOption by uiPreferences.fontOption.collectAsState()
    val oledMode by uiPreferences.oledModeEnabled.collectAsState()
    val blurEnabled by uiPreferences.backdropBlurEnabled.collectAsState()
    val blurDarkness by uiPreferences.backdropDarkness.collectAsState()
    val autoBypassPulseDsp by uiPreferences.autoBypassPulseDsp.collectAsState()

    var fontMenuExpanded by remember { mutableStateOf(false) }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val payload = profileManager.exportBackupJson(dsp, language.code, oledMode)
            context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
            fxController.showBanner(s.exportSuccess)
        } catch (_: Throwable) {
            fxController.showBanner(s.importFailed)
        }
    }

    val importJsonLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (content.isNullOrBlank()) {
                fxController.showBanner(s.importFailed)
                return@rememberLauncherForActivityResult
            }
            val importedDsp = profileManager.importBackupJson(content)
            if (importedDsp != null) {
                fxController.updateDspSettings { importedDsp }
                fxController.showBanner(s.importSuccess)
            } else {
                fxController.showBanner(s.importFailed)
            }
        } catch (_: Throwable) {
            fxController.showBanner(s.importFailed)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PulseFxTopBar(
            title = s.settingsTitle,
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
            // 1. Engine & Privileges
            item {
                DspSectionCard(
                    title = s.engineSection,
                    footer = s.engineFooter
                ) {
                    // Mode Switcher
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(10.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(3.dp),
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
                                    .padding(vertical = 8.dp, horizontal = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = if (option == ProcessingMode.STANDARD_DYNAMICS) s.modeStandard else s.modeFullCoreDsp,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White,
                                    textAlign = TextAlign.Center,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    // Shizuku Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.shizukuStatus, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White)
                            val shizukuText = when {
                                priv.activeBackend == PrivilegeBackend.SHIZUKU && priv.bridgeConnected -> "Connected (uid=${priv.bridgeUid})"
                                priv.shizukuPermissionGranted -> "Permission OK"
                                priv.shizukuRunning -> "Running"
                                priv.shizukuInstalled -> "Installed (stopped)"
                                else -> "Not installed"
                            }
                            Text(shizukuText, fontSize = 12.sp, color = PulseTheme.SecondaryText)
                        }
                        val label = when {
                            priv.activeBackend == PrivilegeBackend.SHIZUKU && priv.bridgeConnected -> s.unbindBtn
                            priv.shizukuPermissionGranted -> s.shizukuBindBtn
                            else -> s.shizukuRequestBtn
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(PulseTheme.Accent.copy(alpha = 0.18f))
                                .clickable {
                                    when {
                                        priv.activeBackend == PrivilegeBackend.SHIZUKU && priv.bridgeConnected ->
                                            fxController.privilegeManager.unbind()
                                        priv.shizukuPermissionGranted ->
                                            fxController.privilegeManager.bindShizukuService()
                                        else ->
                                            fxController.privilegeManager.requestShizukuPermission()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(label, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = PulseTheme.Accent)
                        }
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    // Root (libsu) Row
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.rootStatus, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White)
                            val rootText = when {
                                priv.activeBackend == PrivilegeBackend.ROOT && priv.bridgeConnected -> "Connected (uid=${priv.bridgeUid})"
                                priv.rootAvailable -> "Root available"
                                else -> "Root unavailable"
                            }
                            Text(rootText, fontSize = 12.sp, color = PulseTheme.SecondaryText)
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(PulseTheme.Accent.copy(alpha = 0.18f))
                                .clickable {
                                    if (priv.activeBackend == PrivilegeBackend.ROOT && priv.bridgeConnected) {
                                        fxController.privilegeManager.unbind()
                                    } else {
                                        fxController.privilegeManager.bindRootService()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (priv.activeBackend == PrivilegeBackend.ROOT && priv.bridgeConnected) s.unbindBtn else s.rootBindBtn,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PulseTheme.Accent
                            )
                        }
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    SettingToggleRow(
                        title = s.allowCaptureBypass,
                        subtitle = s.allowCaptureBypassSub,
                        checked = priv.allowCaptureBypassActive,
                        onCheckedChange = { fxController.privilegeManager.setAllowCaptureByNoneBypass(it) }
                    )

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    SettingToggleRow(
                        title = s.autoBypassPulseDspLabel,
                        subtitle = s.autoBypassPulseDspSub,
                        checked = autoBypassPulseDsp,
                        onCheckedChange = { uiPreferences.setAutoBypassPulseDsp(it) }
                    )
                }
            }

            // 2. Diagnostics
            item {
                DspSectionCard(title = s.diagnosticsSection) {
                    val rows = listOf(
                        "Mode" to if (diag.mode == ProcessingMode.FULL_COREDSP) "Full CoreDSP (AudioTrack)" else "Standard DynamicsProcessing",
                        "Zero-CPU Bypass" to if (diag.isZeroCpuBypass) "ON" else "OFF",
                        "Global Session 0" to if (diag.globalSessionAttached) "Attached" else "Detached",
                        "Sessions" to diag.attachedSessionCount.toString(),
                        "Sample Rate" to "${diag.hardwareSampleRate.toInt()} Hz",
                        "Buffer" to String.format(Locale.US, "%.1f ms", diag.actualBufferMs)
                    )
                    rows.forEachIndexed { idx, (label, value) ->
                        if (idx > 0) {
                            HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(label, fontSize = 14.sp, color = PulseTheme.SecondaryText, modifier = Modifier.weight(1f))
                            Text(value, style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp), color = Color.White)
                        }
                    }
                }
            }

            // 3. System Media Backdrop
            item {
                DspSectionCard(title = s.mediaBackdropSection) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.notificationAccessLabel, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
                            Text(
                                text = if (nowPlaying.hasNotificationAccess) s.notificationAccessGranted else s.notificationAccessMissing,
                                fontSize = 12.5.sp,
                                color = PulseTheme.SecondaryText
                            )
                        }
                        StatusPill(
                            text = if (nowPlaying.hasNotificationAccess) "OK" else "OFF",
                            color = if (nowPlaying.hasNotificationAccess) Color(0xFF4ADE80) else Color(0xFFFBBF24)
                        )
                    }
                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                    SettingActionRow(
                        icon = AppIcons.NotificationsActive,
                        title = s.openNotificationSettings,
                        onClick = {
                            try {
                                context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                            } catch (_: Throwable) {
                            }
                        }
                    )
                }
            }

            // 4. Appearance & Localization
            item {
                DspSectionCard(title = s.appearanceSection) {
                    // Language selector
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(s.languageLabel, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, color = Color.White, modifier = Modifier.weight(1f))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .padding(3.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            AppLanguage.entries.forEach { lang ->
                                val selected = language == lang
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (selected) PulseTheme.Accent else Color.Transparent)
                                        .clickable { uiPreferences.setLanguage(lang) }
                                        .padding(horizontal = 12.dp, vertical = 5.dp)
                                ) {
                                    Text(lang.code.uppercase(), fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color.White)
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    // Font selector
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { fontMenuExpanded = true }
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(s.fontLabel, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
                        Spacer(modifier = Modifier.weight(1f))
                        Box {
                            Text(fontOption.title, fontSize = 14.5.sp, color = PulseTheme.Accent, fontWeight = FontWeight.Medium)
                            DropdownMenu(
                                expanded = fontMenuExpanded,
                                onDismissRequest = { fontMenuExpanded = false },
                                containerColor = PulseTheme.ElevatedSurface
                            ) {
                                PulseFontOption.entries.forEach { opt ->
                                    DropdownMenuItem(
                                        text = { Text(opt.title, color = Color.White) },
                                        trailingIcon = {
                                            if (opt == fontOption) {
                                                Icon(Icons.Rounded.Check, null, tint = PulseTheme.Accent)
                                            }
                                        },
                                        onClick = {
                                            fontMenuExpanded = false
                                            uiPreferences.setFontOption(opt)
                                        }
                                    )
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    SettingToggleRow(
                        title = s.oledModeLabel,
                        subtitle = s.oledModeSub,
                        checked = oledMode,
                        onCheckedChange = { uiPreferences.setOledModeEnabled(it) }
                    )

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    SettingToggleRow(
                        title = s.blurBackdropLabel,
                        subtitle = s.blurBackdropSub,
                        checked = blurEnabled,
                        onCheckedChange = { uiPreferences.setBackdropBlurEnabled(it) }
                    )

                    if (blurEnabled && !oledMode) {
                        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(s.backdropDarknessLabel, fontSize = 14.sp, color = Color.White, modifier = Modifier.weight(1f))
                                Text(String.format(Locale.US, "%.2fx", blurDarkness), style = PulseTheme.TechMonoStyle, color = PulseTheme.SecondaryText)
                            }
                            Slider(
                                value = blurDarkness,
                                onValueChange = { uiPreferences.setBackdropDarkness(it) },
                                valueRange = 0.4f..2.2f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = PulseTheme.Accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                                )
                            )
                        }
                    }
                }
            }

            // 5. JSON Backup & Restore
            item {
                DspSectionCard(title = s.backupSection) {
                    SettingActionRow(
                        icon = AppIcons.Upload,
                        title = s.exportJson,
                        onClick = { exportJsonLauncher.launch("pulsefx-backup.json") }
                    )
                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                    SettingActionRow(
                        icon = AppIcons.Download,
                        title = s.importJson,
                        onClick = { importJsonLauncher.launch(arrayOf("application/json", "text/plain", "*/*")) }
                    )
                }
            }

            // 6. About
            item {
                DspSectionCard(title = s.aboutSection) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(s.versionLabel, fontSize = 15.sp, color = PulseTheme.SecondaryText, modifier = Modifier.weight(1f))
                        Text(
                            text = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = PulseTheme.TechMonoStyle.copy(fontSize = 13.5.sp),
                            color = Color.White
                        )
                    }
                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Package ID", fontSize = 15.sp, color = PulseTheme.SecondaryText, modifier = Modifier.weight(1f))
                        Text(
                            text = BuildConfig.APPLICATION_ID,
                            style = PulseTheme.TechMonoStyle.copy(fontSize = 13.sp),
                            color = Color.White
                        )
                    }
                }
            }
        }
    }
}
