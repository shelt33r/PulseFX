package dev.shelt33r.pulsefx.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.shelt33r.pulsefx.R
import dev.shelt33r.pulsefx.media.SystemNowPlaying
import dev.shelt33r.pulsefx.ui.theme.ArtworkBackdropCache
import dev.shelt33r.pulsefx.ui.theme.BackdropResult
import dev.shelt33r.pulsefx.ui.theme.LocalOledMode
import dev.shelt33r.pulsefx.ui.theme.LocalStrings
import dev.shelt33r.pulsefx.ui.theme.PulseTheme
import dev.shelt33r.pulsefx.ui.theme.oledCardBorder

/**
 * Generates a static StackBlur backdrop from the active MediaSession track artwork.
 * Falls back to a soft static gradient when music is paused, artwork is absent, or blur is off.
 */
@Composable
fun SystemBlurredBackdrop(
    nowPlaying: SystemNowPlaying,
    blurEnabled: Boolean,
    backdropDarkness: Float
) {
    val oled = LocalOledMode.current
    var backdrop by remember { mutableStateOf<BackdropResult?>(null) }

    LaunchedEffect(nowPlaying.artworkKey, nowPlaying.isPlaying, blurEnabled, oled) {
        val art = nowPlaying.artwork
        val key = nowPlaying.artworkKey
        if (oled || !blurEnabled || !nowPlaying.isPlaying || art == null || key == null) {
            backdrop = null
            return@LaunchedEffect
        }
        backdrop = ArtworkBackdropCache.getOrCreate(key, art)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(if (oled) Color.Black else Color(0xFF0D0D0F))
    ) {
        if (!oled) {
            val activeBackdrop = backdrop?.takeIf { !it.bitmap.isRecycled }
            if (activeBackdrop != null) {
                Image(
                    bitmap = activeBackdrop.bitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                val darkness = backdropDarkness.coerceIn(0f, 2.5f)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color.Black.copy(alpha = (0.28f * darkness).coerceAtMost(0.96f)),
                                    Color.Black.copy(alpha = (0.48f * darkness).coerceAtMost(0.98f)),
                                    Color.Black.copy(alpha = (0.76f * darkness).coerceAtMost(1f))
                                )
                            )
                        )
                )
            } else {
                // Soft static gradient fallback (no continuous GPU shader cost)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(
                                    Color(0xFF1A1018),
                                    Color(0xFF101014),
                                    Color(0xFF0B0B0D)
                                )
                            )
                        )
                )
            }
        }
    }
}

@Composable
fun PulseFxTopBar(
    title: String,
    globalBypass: Boolean,
    onToggleBypass: () -> Unit,
    modifier: Modifier = Modifier
) {
    val s = LocalStrings.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(0xFF0E0E12)),
            contentAlignment = Alignment.Center
        ) {
            Image(
                painter = painterResource(R.drawable.ic_launcher_foreground),
                contentDescription = "PulseFX",
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.72f
                        scaleY = 1.72f
                    }
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Text(
            text = title,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (globalBypass) Color.White else PulseTheme.Accent)
                .clickable(onClick = onToggleBypass)
                .padding(horizontal = 12.dp, vertical = 6.dp)
        ) {
            Text(
                text = if (globalBypass) s.dspBypass else s.dspOn,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                color = if (globalBypass) Color.Black else Color.White
            )
        }
    }
}

@Composable
fun DspSectionCard(
    title: String,
    footer: String? = null,
    content: @Composable () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            fontSize = 14.5.sp,
            fontWeight = FontWeight.Bold,
            color = PulseTheme.SecondaryText,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(PulseTheme.SettingsCardSurface.copy(alpha = 0.92f))
                .oledCardBorder(16.dp)
        ) {
            content()
        }
        if (footer != null) {
            Text(
                text = footer,
                fontSize = 12.5.sp,
                color = PulseTheme.TertiaryText,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
        }
    }
}

@Composable
fun StatusPill(
    text: String,
    color: Color,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = color,
        maxLines = 1,
        modifier = modifier
            .clip(CircleShape)
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 8.dp, vertical = 2.dp)
    )
}

@Composable
fun SettingToggleRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
            if (subtitle != null) {
                Text(text = subtitle, fontSize = 12.5.sp, color = PulseTheme.SecondaryText)
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = PulseTheme.Accent
            )
        )
    }
}

@Composable
fun SettingActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    tint: Color = PulseTheme.Accent,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, fontSize = 15.5.sp, fontWeight = FontWeight.Medium, color = Color.White)
            if (subtitle != null) {
                Text(text = subtitle, fontSize = 12.5.sp, color = PulseTheme.SecondaryText)
            }
        }
    }
}
