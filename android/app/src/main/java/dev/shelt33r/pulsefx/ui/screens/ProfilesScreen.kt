package dev.shelt33r.pulsefx.ui.screens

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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import dev.shelt33r.pulsefx.ui.icons.AppIcons
import androidx.compose.material.icons.rounded.CheckCircle

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsefx.audio.PulseFxController
import dev.shelt33r.pulsefx.profiles.AudioDeviceType
import dev.shelt33r.pulsefx.profiles.AutoEqParser
import dev.shelt33r.pulsefx.profiles.ConnectedAudioDevice
import dev.shelt33r.pulsefx.profiles.ProfileManager
import dev.shelt33r.pulsefx.ui.components.DspSectionCard
import dev.shelt33r.pulsefx.ui.components.PulseFxTopBar
import dev.shelt33r.pulsefx.ui.components.SettingActionRow
import dev.shelt33r.pulsefx.ui.components.SettingToggleRow
import dev.shelt33r.pulsefx.ui.components.StatusPill
import dev.shelt33r.pulsefx.ui.theme.LocalStrings
import dev.shelt33r.pulsefx.ui.theme.PulseTheme
import dev.shelt33r.pulsefx.ui.theme.UiPreferencesManager
import java.util.Locale

@Composable
fun ProfilesScreen(
    fxController: PulseFxController,
    profileManager: ProfileManager,
    uiPreferences: UiPreferencesManager,
    activeDevice: ConnectedAudioDevice,
    bottomContentPadding: Dp
) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val dsp by fxController.dspSettings.collectAsState()
    val profiles by profileManager.profiles.collectAsState()
    val activeProfileId by profileManager.activeProfileId.collectAsState()
    val bindings by profileManager.deviceBindings.collectAsState()
    val autoSwitch by uiPreferences.autoSwitchProfiles.collectAsState()

    var showSaveDialog by remember { mutableStateOf(false) }
    var newPresetName by remember { mutableStateOf("") }
    var showAutoEqDialog by remember { mutableStateOf(false) }
    var autoEqName by remember { mutableStateOf("AutoEq") }
    var autoEqRawText by remember { mutableStateOf("") }

    val autoEqFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        try {
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            if (content.isNullOrBlank()) {
                fxController.showBanner(s.autoEqParseFailed)
                return@rememberLauncherForActivityResult
            }
            val parsed = AutoEqParser.parse(content)
            if (parsed == null) {
                fxController.showBanner(s.autoEqParseFailed)
                return@rememberLauncherForActivityResult
            }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "AutoEq"
            val nextSettings = dsp.copy(
                preampDb = parsed.preampDb,
                eqBypass = false,
                eqBands = parsed.eqBands
            )
            val saved = profileManager.saveCustomProfile(name, nextSettings, isAutoEq = true)
            fxController.applyProfile(saved.id, announce = false)
            fxController.showBanner("${s.autoEqImported}: ${saved.name}")
        } catch (_: Throwable) {
            fxController.showBanner(s.autoEqParseFailed)
        }
    }

    val boundProfileId = bindings[activeDevice.key]
    val boundProfile = profiles.firstOrNull { it.id == boundProfileId }

    Column(modifier = Modifier.fillMaxSize()) {
        PulseFxTopBar(
            title = s.profilesTitle,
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
            // 1. Active Output Device & Binding
            item {
                DspSectionCard(title = s.activeDeviceSection) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 14.dp),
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
                                .size(40.dp)
                                .clip(CircleShape)
                                .background(PulseTheme.Accent.copy(alpha = 0.16f)),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(icon, contentDescription = null, tint = PulseTheme.Accent)
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = activeDevice.displayName,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val deviceMeta = buildString {
                                append(activeDevice.address ?: activeDevice.key)
                                if (!activeDevice.codecName.isNullOrBlank()) {
                                    append(" · ")
                                    append(activeDevice.codecName)
                                }
                            }
                            Text(
                                text = deviceMeta,
                                style = PulseTheme.TechMonoStyle,
                                color = PulseTheme.SecondaryText,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = boundProfile?.name ?: s.noBoundPreset,
                                fontSize = 12.5.sp,
                                color = if (boundProfile != null) Color(0xFF4ADE80) else PulseTheme.TertiaryText
                            )
                        }
                    }

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    SettingToggleRow(
                        title = s.autoSwitchLabel,
                        subtitle = s.autoSwitchSub,
                        checked = autoSwitch,
                        onCheckedChange = { uiPreferences.setAutoSwitchProfiles(it) }
                    )

                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))

                    val currentId = activeProfileId ?: profiles.firstOrNull()?.id
                    if (currentId != null) {
                        SettingActionRow(
                            icon = AppIcons.Link,
                            title = s.bindCurrentPreset,
                            subtitle = profiles.firstOrNull { it.id == currentId }?.name,
                            onClick = {
                                profileManager.bindProfileToDevice(activeDevice.key, currentId)
                                fxController.showBanner("${activeDevice.displayName} → ${profiles.firstOrNull { it.id == currentId }?.name}")
                            }
                        )
                    }

                    if (boundProfile != null) {
                        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                        SettingActionRow(
                            icon = AppIcons.LinkOff,
                            title = s.unbindDevice,
                            tint = Color(0xFFF87171),
                            onClick = { profileManager.unbindDevice(activeDevice.key) }
                        )
                    }
                }
            }

            // 2. Presets List
            item {
                DspSectionCard(title = s.presetsSection) {
                    SettingActionRow(
                        icon = Icons.Rounded.Add,
                        title = s.savePreset,
                        onClick = {
                            newPresetName = ""
                            showSaveDialog = true
                        }
                    )

                    profiles.forEach { profile ->
                        HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                        val isActive = profile.id == activeProfileId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { fxController.applyProfile(profile.id, announce = false) }
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = if (isActive) PulseTheme.Accent else Color.White.copy(alpha = 0.18f),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = profile.name,
                                        fontSize = 15.5.sp,
                                        fontWeight = if (isActive) FontWeight.Bold else FontWeight.Medium,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (profile.isBuiltIn) {
                                        StatusPill(text = s.builtInBadge, color = PulseTheme.SecondaryText)
                                    } else if (profile.isAutoEq) {
                                        StatusPill(text = s.autoEqBadge, color = Color(0xFF38BDF8))
                                    }
                                }
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Preamp %+.1f dB · %s",
                                        profile.settings.preampDb,
                                        if (profile.settings.compressorBypass) "Comp OFF" else profile.settings.compressorPreset.title
                                    ),
                                    style = PulseTheme.TechMonoStyle,
                                    color = PulseTheme.TertiaryText
                                )
                            }
                            if (!profile.isBuiltIn) {
                                IconButton(onClick = { profileManager.deleteProfile(profile.id) }) {
                                    Icon(
                                        imageVector = AppIcons.DeleteOutline,
                                        contentDescription = s.delete,
                                        tint = Color.White.copy(alpha = 0.55f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. AutoEq Import
            item {
                DspSectionCard(
                    title = s.autoEqSection,
                    footer = s.autoEqDesc
                ) {
                    SettingActionRow(
                        icon = AppIcons.FileOpen,
                        title = s.importAutoEqFile,
                        onClick = { autoEqFileLauncher.launch(arrayOf("text/plain", "*/*")) }
                    )
                    HorizontalDivider(color = PulseTheme.DividerColor, modifier = Modifier.padding(start = 16.dp))
                    SettingActionRow(
                        icon = AppIcons.ContentPaste,
                        title = s.pasteAutoEqText,
                        onClick = {
                            autoEqName = "AutoEq"
                            autoEqRawText = ""
                            showAutoEqDialog = true
                        }
                    )
                }
            }
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            containerColor = PulseTheme.ElevatedSurface,
            title = { Text(s.savePresetTitle, color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = newPresetName,
                    onValueChange = { newPresetName = it },
                    label = { Text(s.presetNameHint) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PulseTheme.Accent,
                        focusedLabelColor = PulseTheme.Accent,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val saved = profileManager.saveCustomProfile(newPresetName, dsp)
                    fxController.showBanner(saved.name)
                    showSaveDialog = false
                }) {
                    Text(s.save, color = PulseTheme.Accent, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text(s.cancel, color = PulseTheme.SecondaryText)
                }
            }
        )
    }

    if (showAutoEqDialog) {
        val parsedPreview = remember(autoEqRawText) { AutoEqParser.parse(autoEqRawText) }
        AlertDialog(
            onDismissRequest = { showAutoEqDialog = false },
            containerColor = PulseTheme.ElevatedSurface,
            title = { Text(s.autoEqDialogTitle, color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = autoEqName,
                        onValueChange = { autoEqName = it },
                        label = { Text(s.presetNameHint) },
                        singleLine = true,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PulseTheme.Accent,
                            focusedLabelColor = PulseTheme.Accent,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        )
                    )
                    OutlinedTextField(
                        value = autoEqRawText,
                        onValueChange = { autoEqRawText = it },
                        placeholder = { Text("GraphicEQ: 20 -1.5; ...\nPreamp: -4.2 dB\nFilter 1: ON PK Fc 105 Hz Gain 3.1 dB Q 0.70") },
                        minLines = 4,
                        maxLines = 7,
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = PulseTheme.Accent,
                            focusedTextColor = Color.White,
                            unfocusedTextColor = Color.White
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (parsedPreview != null) {
                        Text(
                            text = String.format(
                                Locale.US,
                                "%s · %d filters · Preamp %+.1f dB",
                                parsedPreview.format.name,
                                parsedPreview.filterCount,
                                parsedPreview.preampDb
                            ),
                            style = PulseTheme.TechMonoStyle,
                            color = Color(0xFF4ADE80)
                        )
                    } else if (autoEqRawText.isNotBlank()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(s.autoEqParseFailed, fontSize = 12.sp, color = Color(0xFFF87171))
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = parsedPreview != null,
                    onClick = {
                        val parsed = parsedPreview ?: return@TextButton
                        val next = dsp.copy(
                            preampDb = parsed.preampDb,
                            eqBypass = false,
                            eqBands = parsed.eqBands
                        )
                        val saved = profileManager.saveCustomProfile(autoEqName, next, isAutoEq = true)
                        fxController.applyProfile(saved.id, announce = false)
                        fxController.showBanner("${s.autoEqImported}: ${saved.name}")
                        showAutoEqDialog = false
                    }
                ) {
                    Text(
                        s.autoEqApplyAndSave,
                        color = if (parsedPreview != null) PulseTheme.Accent else PulseTheme.TertiaryText,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showAutoEqDialog = false }) {
                    Text(s.cancel, color = PulseTheme.SecondaryText)
                }
            }
        )
    }
}
