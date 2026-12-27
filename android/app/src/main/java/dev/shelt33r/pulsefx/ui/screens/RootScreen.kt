package dev.shelt33r.pulsefx.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import dev.shelt33r.pulsefx.ui.icons.AppIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsefx.audio.PulseFxController
import dev.shelt33r.pulsefx.media.SystemMediaObserver
import dev.shelt33r.pulsefx.profiles.AudioDeviceDetector
import dev.shelt33r.pulsefx.profiles.ProfileManager
import dev.shelt33r.pulsefx.ui.components.SystemBlurredBackdrop
import dev.shelt33r.pulsefx.ui.theme.LocalStrings
import dev.shelt33r.pulsefx.ui.theme.PulseTheme
import dev.shelt33r.pulsefx.ui.theme.UiPreferencesManager
import kotlinx.coroutines.delay

enum class PulseFxTab(val icon: ImageVector) {
    HOME(Icons.Rounded.Home),
    PROFILES(AppIcons.Tune),
    SETTINGS(Icons.Rounded.Settings);

    @Composable
    fun localizedTitle(): String {
        val s = LocalStrings.current
        return when (this) {
            HOME -> s.tabHome
            PROFILES -> s.tabProfiles
            SETTINGS -> s.tabSettings
        }
    }
}

@Composable
fun RootScreen(
    fxController: PulseFxController,
    profileManager: ProfileManager,
    deviceDetector: AudioDeviceDetector,
    mediaObserver: SystemMediaObserver,
    uiPreferences: UiPreferencesManager
) {
    var selectedTab by remember { mutableStateOf(PulseFxTab.HOME) }
    val activeDevice by deviceDetector.activeDevice.collectAsState()
    val nowPlaying by mediaObserver.nowPlaying.collectAsState()
    val blurEnabled by uiPreferences.backdropBlurEnabled.collectAsState()
    val blurDarkness by uiPreferences.backdropDarkness.collectAsState()
    val bannerMessage by fxController.bannerMessage.collectAsState()

    LaunchedEffect(bannerMessage) {
        if (bannerMessage != null) {
            delay(2600L)
            fxController.clearBanner()
        }
    }

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val bottomContentPadding = navBarBottom + 96.dp

    Box(modifier = Modifier.fillMaxSize()) {
        SystemBlurredBackdrop(
            nowPlaying = nowPlaying,
            blurEnabled = blurEnabled,
            backdropDarkness = blurDarkness
        )

        when (selectedTab) {
            PulseFxTab.HOME -> HomeScreen(
                fxController = fxController,
                profileManager = profileManager,
                activeDevice = activeDevice,
                nowPlaying = nowPlaying,
                bottomContentPadding = bottomContentPadding
            )
            PulseFxTab.PROFILES -> ProfilesScreen(
                fxController = fxController,
                profileManager = profileManager,
                uiPreferences = uiPreferences,
                activeDevice = activeDevice,
                bottomContentPadding = bottomContentPadding
            )
            PulseFxTab.SETTINGS -> SettingsScreen(
                fxController = fxController,
                profileManager = profileManager,
                uiPreferences = uiPreferences,
                nowPlaying = nowPlaying,
                bottomContentPadding = bottomContentPadding
            )
        }

        // Top toast/status banner matching PulseDSP
        AnimatedVisibility(
            visible = bannerMessage != null,
            enter = fadeIn() + slideInVertically { -it },
            exit = fadeOut() + slideOutVertically { -it },
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 10.dp, start = 16.dp, end = 16.dp)
        ) {
            val msg = bannerMessage.orEmpty()
            Row(
                modifier = Modifier
                    .shadow(12.dp, CircleShape)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.88f))
                    .border(0.5.dp, Color.White.copy(alpha = 0.14f), CircleShape)
                    .padding(horizontal = 14.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = null,
                    tint = PulseTheme.Accent,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = msg,
                    color = Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // Floating Capsule Tab Bar (3 tabs: Home, Profiles, Settings)
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 12.dp, bottom = 8.dp)
        ) {
            CapsuleTabBar(
                selectedTab = selectedTab,
                onSelectTab = { selectedTab = it }
            )
        }
    }
}

@Composable
private fun CapsuleTabBar(
    selectedTab: PulseFxTab,
    onSelectTab: (PulseFxTab) -> Unit
) {
    val centeredTrim = remember {
        LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.Both
        )
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .shadow(14.dp, CircleShape)
            .clip(CircleShape)
            .background(Color.Black)
            .border(0.5.dp, Color.White.copy(alpha = 0.10f), CircleShape)
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PulseFxTab.entries.forEach { tab ->
            val selected = selectedTab == tab
            val tabTitle = tab.localizedTitle()
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .background(if (selected) PulseTheme.Accent.copy(alpha = 0.18f) else Color.Transparent)
                    .clickable { onSelectTab(tab) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp, Alignment.CenterVertically)
            ) {
                Icon(
                    imageVector = tab.icon,
                    contentDescription = tabTitle,
                    tint = if (selected) PulseTheme.Accent else Color.White.copy(alpha = 0.75f),
                    modifier = Modifier.size(21.dp)
                )
                Text(
                    text = tabTitle,
                    style = LocalTextStyle.current.copy(
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        lineHeightStyle = centeredTrim
                    ),
                    maxLines = 1,
                    softWrap = false,
                    color = if (selected) PulseTheme.Accent else Color.White.copy(alpha = 0.75f)
                )
            }
        }
    }
}
