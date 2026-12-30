package dev.shelt33r.pulsefx.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import dev.shelt33r.pulsefx.ui.icons.AppIcons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
import dev.shelt33r.pulsefx.audio.DynamicsVariant
import dev.shelt33r.pulsefx.audio.ProcessingMode
import dev.shelt33r.pulsefx.audio.PulseFxController
import dev.shelt33r.pulsefx.media.SystemNowPlaying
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
    val moduleInstalled by fxController.isNativeModuleInstalled.collectAsState()

    val language by uiPreferences.language.collectAsState()
    val fontOption by uiPreferences.fontOption.collectAsState()
    val oledMode by uiPreferences.oledModeEnabled.collectAsState()
    val autoBypassPulseDsp by uiPreferences.autoBypassPulseDsp.collectAsState()
    val startOnBoot by uiPreferences.startOnBoot.collectAsState()
    val bypassedPackages by uiPreferences.bypassedPackages.collectAsState()
    val pitchEnabledPackages by uiPreferences.pitchEnabledPackages.collectAsState()
    val pitchSemitones by uiPreferences.pitchSemitones.collectAsState()
    val pitchGlobalFallback by uiPreferences.pitchGlobalFallback.collectAsState()
    val dynamicsVariant by uiPreferences.dynamicsVariant.collectAsState()

    var fontMenuExpanded by remember { mutableStateOf(false) }
    var showAppPickerDialog by remember { mutableStateOf(false) }
    var appPickerForPitch by remember { mutableStateOf(false) }
    var appPickerSearch by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

    val appLabelsMap = remember(installedApps, bypassedPackages, pitchEnabledPackages) {
        val pm = context.packageManager
        val fromInstalled = installedApps.toMap()
        (bypassedPackages + pitchEnabledPackages).associateWith { pkg ->
            fromInstalled[pkg] ?: runCatching {
                pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
            }.getOrNull() ?: pkg.substringAfterLast('.')
        }
    }

    LaunchedEffect(showAppPickerDialog) {
        if (showAppPickerDialog && installedApps.isEmpty()) {
            installedApps = withContext(Dispatchers.IO) {
                val pm = context.packageManager
                val selfPkg = context.packageName
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                runCatching {
                    pm.queryIntentActivities(intent, 0)
                        .mapNotNull { info ->
                            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                            if (pkg == selfPkg) return@mapNotNull null
                            val label = runCatching { info.loadLabel(pm).toString() }
                                .getOrNull()
                                ?.takeIf { it.isNotBlank() }
                                ?: pkg.substringAfterLast('.')
                            pkg to label
                        }
                        .distinctBy { it.first }
                        .sortedBy { it.second.lowercase(Locale.getDefault()) }
                }.getOrDefault(emptyList())
            }
        }
    }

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

                    // CoreDSP System Module Status Row (Zero-Root runtime)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(s.nativeModuleStatusLabel, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Color.White)
                            val modStatusText = when {
                                mode == ProcessingMode.FULL_COREDSP && diag.globalSessionAttached -> s.nativeModuleActive
                                moduleInstalled -> s.nativeModuleInstalled
                                else -> s.nativeModuleNotInstalled
                            }
                            Text(
                                text = modStatusText,
                                fontSize = 12.sp,
                                color = if (moduleInstalled) Color(0xFF4ADE80) else PulseTheme.SecondaryText
                            )
                        }
                        if (!moduleInstalled) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.08f))
                                    .clickable {
                                        runCatching {
                                            context.startActivity(
                                                Intent(
                                                    Intent.ACTION_VIEW,
                                                    Uri.parse("https://github.com/shelt33r/PulseFX/releases/latest")
                                                )
                                            )
                                        }
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = s.downloadModuleBtn,
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(PulseTheme.Accent.copy(alpha = 0.18f))
                                .clickable {
                                    if (moduleInstalled && mode != ProcessingMode.FULL_COREDSP) {
                                        fxController.setProcessingMode(ProcessingMode.FULL_COREDSP)
                                    } else {
                                        fxController.refreshModuleStatus()
                                    }
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (moduleInstalled && mode != ProcessingMode.FULL_COREDSP) s.activateBtn else s.refreshBtn,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PulseTheme.Accent
                            )
                        }
                    }

                    if (mode == ProcessingMode.STANDARD_DYNAMICS) {
                        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                        // Manual DynamicsProcessing Variant Switcher (only relevant in Standard mode)
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(s.dynamicsVariantLabel, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = Color.White)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                DynamicsVariant.entries.forEach { option ->
                                    val selected = dynamicsVariant == option
                                    Box(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (selected) PulseTheme.Accent else Color.Transparent)
                                            .clickable { uiPreferences.setDynamicsVariant(option) }
                                            .padding(vertical = 7.dp, horizontal = 6.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = if (option == DynamicsVariant.TIME_RESOLUTION) s.dynamicsVariantTime else s.dynamicsVariantFreq,
                                            fontSize = 11.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color.White,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    SettingToggleRow(
                        title = s.autoBypassPulseDspLabel,
                        subtitle = s.autoBypassPulseDspSub,
                        checked = autoBypassPulseDsp,
                        onCheckedChange = { uiPreferences.setAutoBypassPulseDsp(it) }
                    )

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    SettingToggleRow(
                        title = s.startOnBootLabel,
                        subtitle = s.startOnBootSub,
                        checked = startOnBoot,
                        onCheckedChange = { uiPreferences.setStartOnBoot(it) }
                    )
                }
            }

            // 1b. Per-App Auto-Bypass
            item {
                DspSectionCard(
                    title = s.perAppBypassSection,
                    footer = s.perAppBypassFooter
                ) {
                    val currentPkg = nowPlaying.packageName
                    if (!currentPkg.isNullOrBlank() && currentPkg != "dev.shelt33r.pulsefx") {
                        val alreadyBypassed = bypassedPackages.contains(currentPkg)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(s.perAppBypassAddCurrent, fontSize = 14.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
                                Text(currentPkg, fontSize = 11.5.sp, color = PulseTheme.SecondaryText)
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (alreadyBypassed) PulseTheme.Accent.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.10f))
                                    .clickable { uiPreferences.toggleBypassedPackage(currentPkg) }
                                    .padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = if (alreadyBypassed) "✓" else "+",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = if (alreadyBypassed) PulseTheme.Accent else Color.White
                                )
                            }
                        }
                        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                    }
                    // Quick preset chip for YouTube + App Picker button
                    val ytPkg = "com.google.android.youtube"
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val ytAdded = bypassedPackages.contains(ytPkg)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (ytAdded) PulseTheme.Accent.copy(alpha = 0.28f) else Color.White.copy(alpha = 0.08f))
                                .clickable { uiPreferences.toggleBypassedPackage(ytPkg) }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (ytAdded) "YouTube ✓" else "+ YouTube",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (ytAdded) PulseTheme.Accent else Color.White
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(PulseTheme.Accent.copy(alpha = 0.18f))
                                .clickable {
                                    appPickerForPitch = false
                                    appPickerSearch = ""
                                    showAppPickerDialog = true
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = "+ ${s.perAppBypassAddApp}",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = PulseTheme.Accent
                            )
                        }
                    }
                    if (bypassedPackages.isEmpty()) {
                        Text(
                            text = s.perAppBypassNone,
                            fontSize = 12.5.sp,
                            color = PulseTheme.SecondaryText,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    } else {
                        bypassedPackages.sorted().forEach { pkg ->
                            HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = appLabelsMap[pkg] ?: pkg.substringAfterLast('.'),
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = pkg,
                                        fontSize = 11.5.sp,
                                        color = PulseTheme.SecondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color.White.copy(alpha = 0.08f))
                                        .clickable { uiPreferences.removeBypassedPackage(pkg) }
                                        .padding(horizontal = 10.dp, vertical = 5.dp)
                                ) {
                                    Text("×", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = PulseTheme.SecondaryText)
                                }
                            }
                        }
                    }
                }
            }

            // 1c. Per-App Pitch Shift (Full CoreDSP module only)
            if (mode == ProcessingMode.FULL_COREDSP) {
                item {
                    DspSectionCard(
                        title = s.pitchSection,
                        footer = s.pitchFooter
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = s.pitchShiftLabel,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = Color.White,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = String.format(Locale.US, "%+.1f st", pitchSemitones),
                                    style = PulseTheme.TechMonoStyle,
                                    color = if (kotlin.math.abs(pitchSemitones) >= 0.05f) PulseTheme.Accent else PulseTheme.SecondaryText
                                )
                                if (kotlin.math.abs(pitchSemitones) >= 0.05f) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(Color.White.copy(alpha = 0.08f))
                                            .clickable { uiPreferences.setPitchSemitones(0f) }
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(s.pitchResetBtn, fontSize = 11.sp, color = Color.White)
                                    }
                                }
                            }
                            Slider(
                                value = pitchSemitones,
                                onValueChange = { raw ->
                                    val snapped = kotlin.math.round(raw * 2f) / 2f
                                    uiPreferences.setPitchSemitones(snapped)
                                },
                                valueRange = -12f..12f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color.White,
                                    activeTrackColor = PulseTheme.Accent,
                                    inactiveTrackColor = Color.White.copy(alpha = 0.16f)
                                )
                            )
                        }

                        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                        SettingToggleRow(
                            title = s.pitchGlobalFallbackLabel,
                            subtitle = s.pitchGlobalFallbackSub,
                            checked = pitchGlobalFallback,
                            onCheckedChange = { uiPreferences.setPitchGlobalFallback(it) }
                        )

                        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(PulseTheme.Accent.copy(alpha = 0.18f))
                                    .clickable {
                                        appPickerForPitch = true
                                        appPickerSearch = ""
                                        showAppPickerDialog = true
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = "+ ${s.perAppBypassAddApp}",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = PulseTheme.Accent
                                )
                            }
                        }

                        if (pitchEnabledPackages.isEmpty()) {
                            Text(
                                text = s.pitchNoApps,
                                fontSize = 12.5.sp,
                                color = PulseTheme.SecondaryText,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        } else {
                            pitchEnabledPackages.sorted().forEach { pkg ->
                                HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = appLabelsMap[pkg] ?: pkg.substringAfterLast('.'),
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = Color.White,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = pkg,
                                            fontSize = 11.5.sp,
                                            color = PulseTheme.SecondaryText,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Color.White.copy(alpha = 0.08f))
                                            .clickable { uiPreferences.removePitchPackage(pkg) }
                                            .padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text("×", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = PulseTheme.SecondaryText)
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 2. Diagnostics
            item {
                DspSectionCard(title = s.diagnosticsSection) {
                    val rows = buildList {
                        add(
                            "Mode" to if (diag.mode == ProcessingMode.FULL_COREDSP) {
                                "Full CoreDSP (AudioFlinger)"
                            } else {
                                "Standard DynamicsProcessing"
                            }
                        )
                        add("Zero-CPU Bypass" to if (diag.isZeroCpuBypass) "ON" else "OFF")
                        add("Idle Standby" to if (diag.isIdleStandby) "YES" else "NO")
                        add("Global Session 0" to if (diag.globalSessionAttached) "Attached" else "Detached")
                        add("Sessions" to diag.attachedSessionCount.toString())
                        if (diag.mode == ProcessingMode.STANDARD_DYNAMICS) {
                            add(
                                "Session IDs" to if (diag.attachedSessionIds.isEmpty()) {
                                    "-"
                                } else {
                                    diag.attachedSessionIds.joinToString(", ")
                                }
                            )
                            add("Effect Enabled" to if (diag.effectEnabled) "YES" else "NO")
                            add("Has Control" to if (diag.hasControl) "YES" else "NO")
                        } else {
                            add("Pitch Shift" to diag.pitchStatus)
                        }
                        add("Sample Rate" to "${diag.hardwareSampleRate.toInt()} Hz")
                        add("Buffer" to String.format(Locale.US, "%.1f ms", diag.actualBufferMs))
                        if (!diag.lastError.isNullOrBlank()) {
                            add("Last Error" to diag.lastError!!)
                        }
                    }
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

    if (showAppPickerDialog) {
        val selectedSet = if (appPickerForPitch) pitchEnabledPackages else bypassedPackages
        val togglePkg: (String) -> Unit = if (appPickerForPitch) {
            { pkg -> uiPreferences.togglePitchPackage(pkg) }
        } else {
            { pkg -> uiPreferences.toggleBypassedPackage(pkg) }
        }
        val trimmedQuery = appPickerSearch.trim()
        val filteredApps = remember(installedApps, trimmedQuery) {
            if (trimmedQuery.isEmpty()) {
                installedApps
            } else {
                val q = trimmedQuery.lowercase(Locale.getDefault())
                installedApps.filter { (pkg, label) ->
                    label.lowercase(Locale.getDefault()).contains(q) ||
                        pkg.lowercase(Locale.getDefault()).contains(q)
                }
            }
        }
        val canManualAdd = trimmedQuery.contains('.') &&
            !trimmedQuery.contains(' ') &&
            trimmedQuery != context.packageName &&
            installedApps.none { it.first == trimmedQuery }

        AlertDialog(
            onDismissRequest = { showAppPickerDialog = false },
            containerColor = PulseTheme.ElevatedSurface,
            title = {
                Text(
                    text = if (appPickerForPitch) s.pitchDialogTitle else s.perAppBypassDialogTitle,
                    color = Color.White,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = appPickerSearch,
                        onValueChange = { appPickerSearch = it },
                        placeholder = { Text(s.perAppBypassSearchHint) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PulseTheme.Accent,
                            focusedLabelColor = PulseTheme.Accent,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (canManualAdd) {
                        val added = selectedSet.contains(trimmedQuery)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(PulseTheme.Accent.copy(alpha = 0.14f))
                                .clickable {
                                    togglePkg(trimmedQuery)
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(s.perAppBypassManualAdd, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PulseTheme.Accent)
                                Text(trimmedQuery, fontSize = 11.5.sp, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Text(
                                text = if (added) "✓" else "+",
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                color = PulseTheme.Accent
                            )
                        }
                    }

                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        items(filteredApps, key = { it.first }) { (pkg, label) ->
                            val selected = selectedSet.contains(pkg)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (selected) PulseTheme.Accent.copy(alpha = 0.18f) else Color.Transparent)
                                    .clickable { togglePkg(pkg) }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = label,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = pkg,
                                        fontSize = 11.sp,
                                        color = PulseTheme.SecondaryText,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = PulseTheme.Accent
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showAppPickerDialog = false }) {
                    Text(s.perAppBypassDone, color = PulseTheme.Accent, fontWeight = FontWeight.Bold)
                }
            }
        )
    }
}
