package com.example

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import java.io.File

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VolumeDown
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val PRESETS = listOf("Flat", "Rock", "Pop", "Jazz", "Electronic", "Vocal", "Bass Boost")
private val FREQUENCY_LABELS = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    onDismiss: () -> Unit,
    onOpenOverlayAndExitApp: () -> Unit = {}
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    // Expandable accordion section states (all collapsed by default when opened)
    var isSoundExpanded by remember { mutableStateOf(false) }
    var isEqualizerExpanded by remember { mutableStateOf(false) }
    var isSpeedBoosterExpanded by remember { mutableStateOf(false) }
    var isOverlayDownloadExpanded by remember { mutableStateOf(false) }
    var isOverlayMethodExpanded by remember { mutableStateOf(false) }
    var isAnimationControlExpanded by remember { mutableStateOf(false) }
    var isNotificationsExpanded by remember { mutableStateOf(false) }
    var isUpdatesExpanded by remember { mutableStateOf(false) }
    var isDuplicateCleanerExpanded by remember { mutableStateOf(false) }
    var infoFreqDialog by remember { mutableStateOf<String?>(null) }

    var hasOverlayPermission by remember {
        mutableStateOf(OverlayDownloadManager.hasOverlayPermission(context))
    }
    var isAccessibilityEnabled by remember {
        mutableStateOf(OverlayDownloadManager.isAccessibilityServiceEnabled(context))
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasOverlayPermission = OverlayDownloadManager.hasOverlayPermission(context)
                isAccessibilityEnabled = OverlayDownloadManager.isAccessibilityServiceEnabled(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val freqDescriptions = mapOf(
        "60 Hz" to "Sub-Bass & Low End: Controls deep bass rumble, kick drums, and electronic sub-bass frequencies.",
        "230 Hz" to "Punch & Warmth: Controls bass guitar body, rhythm section, and overall musical warmth.",
        "910 Hz" to "Midrange & Vocals: Controls lead vocals clarity, acoustic guitar body, and snare punch.",
        "3.6 kHz" to "Presence & Attack: Controls vocal sharpness, guitar bite, and instrument definition.",
        "14 kHz" to "Brilliance & Air: Controls high-end shimmer, cymbals, air, and ultra-high clarity."
    )

    val volumePercent by AudioSettingsManager.volumePercent.collectAsState()
    val bassMultiplier by AudioSettingsManager.bassMultiplier.collectAsState()
    val useSystemEqualizer by AudioSettingsManager.useSystemEqualizer.collectAsState()
    val isAppEqualizerEnabled by AudioSettingsManager.isAppEqualizerEnabled.collectAsState()
    val selectedPresetIndex by AudioSettingsManager.equalizerPresetIndex.collectAsState()
    val bandLevels by AudioSettingsManager.bandLevels.collectAsState()

    val notifyDownloadStarted by AudioSettingsManager.notifyDownloadStarted.collectAsState()
    val notifyDownloadDone by AudioSettingsManager.notifyDownloadDone.collectAsState()
    val notifyNextTrack by AudioSettingsManager.notifyNextTrack.collectAsState()

    val animationLevel by AudioSettingsManager.animationLevel.collectAsState()
    val multiThreadBoostEnabled by AudioSettingsManager.multiThreadBoostEnabled.collectAsState()
    val overlayDownloadMethod by AudioSettingsManager.overlayDownloadMethod.collectAsState()

    val isCheckingUpdates by AppUpdateManager.isCheckingUpdates.collectAsState()
    val audioSessionId by BackgroundAudioService.audioSessionIdState.collectAsState()

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color(0xFF0F172A),
        scrimColor = Color.Black.copy(alpha = 0.65f),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF38BDF8).copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = Color(0xFF38BDF8),
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            text = "Settings & Audio Studio",
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontWeight = FontWeight.Black,
                                color = Color.White
                            )
                        )
                        Text(
                            text = "Tap any section to view controls",
                            style = MaterialTheme.typography.bodySmall.copy(
                                color = Color(0xFF94A3B8)
                            )
                        )
                    }
                }

                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.08f))
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Close",
                        tint = Color(0xFFCBD5E1),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // SECTION: OVERLAY DOWNLOAD
            ExpandableSectionCard(
                title = "Overlay Download",
                subtitle = if (hasOverlayPermission) "" else "Permission required",
                icon = Icons.Default.PictureInPictureAlt,
                isExpanded = isOverlayDownloadExpanded,
                onToggle = {
                    hasOverlayPermission = OverlayDownloadManager.hasOverlayPermission(context)
                    isAccessibilityEnabled = OverlayDownloadManager.isAccessibilityServiceEnabled(context)
                    isOverlayDownloadExpanded = !isOverlayDownloadExpanded
                }
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (!hasOverlayPermission) {
                        Button(
                            onClick = {
                                try {
                                    val intent = Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    ).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                } catch (e: Exception) {
                                    Toast.makeText(context, "Unable to open Overlay Permission settings", Toast.LENGTH_SHORT).show()
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF59E0B)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .testTag("grant_overlay_permission_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Layers,
                                contentDescription = null,
                                tint = Color(0xFF090D16),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Grant Permission",
                                color = Color(0xFF090D16),
                                fontWeight = FontWeight.Black,
                                fontSize = 14.sp
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                OverlayDownloadService.startOverlay(context)
                                onDismiss()
                                onOpenOverlayAndExitApp()
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp)
                                .testTag("open_overlay_download_btn")
                        ) {
                            Icon(
                                imageVector = Icons.Default.OpenInNew,
                                contentDescription = null,
                                tint = Color(0xFF090D16),
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Open",
                                color = Color(0xFF090D16),
                                fontWeight = FontWeight.Black,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION: DOWNLOAD METHOD OF OVERLAY (YT-DLP vs WEBSITE)
            ExpandableSectionCard(
                title = "Download Method of Overlay",
                subtitle = "Using: ${
                    if (overlayDownloadMethod == AudioSettingsManager.OverlayDownloadMethod.YT_DLP)
                        "YT-DLP (.m4a → .mp3 Direct)"
                    else
                        "Website (URL Downloader)"
                }",
                icon = Icons.Default.Tune,
                isExpanded = isOverlayMethodExpanded,
                onToggle = { isOverlayMethodExpanded = !isOverlayMethodExpanded }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Download Overlay Videos Using",
                        color = Color(0xFFE2E8F0),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val isYtDlp = overlayDownloadMethod == AudioSettingsManager.OverlayDownloadMethod.YT_DLP
                        Surface(
                            onClick = {
                                AudioSettingsManager.setOverlayDownloadMethod(
                                    context,
                                    AudioSettingsManager.OverlayDownloadMethod.YT_DLP
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isYtDlp) Color(0xFF38BDF8) else Color(0xFF0F172A),
                            border = BorderStroke(
                                1.dp,
                                if (isYtDlp) Color(0xFF38BDF8) else Color(0xFF334155)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("overlay_method_yt_dlp")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "YT-DLP",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = if (isYtDlp) Color(0xFF090D16) else Color(0xFFCBD5E1)
                                )
                            }
                        }

                        val isWebsite = overlayDownloadMethod == AudioSettingsManager.OverlayDownloadMethod.WEBSITE
                        Surface(
                            onClick = {
                                AudioSettingsManager.setOverlayDownloadMethod(
                                    context,
                                    AudioSettingsManager.OverlayDownloadMethod.WEBSITE
                                )
                            },
                            shape = RoundedCornerShape(10.dp),
                            color = if (isWebsite) Color(0xFF38BDF8) else Color(0xFF0F172A),
                            border = BorderStroke(
                                1.dp,
                                if (isWebsite) Color(0xFF38BDF8) else Color(0xFF334155)
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .height(44.dp)
                                .testTag("overlay_method_website")
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "Website",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Black,
                                    color = if (isWebsite) Color(0xFF090D16) else Color(0xFFCBD5E1)
                                )
                            }
                        }
                    }
                    Text(
                        text = if (overlayDownloadMethod == AudioSettingsManager.OverlayDownloadMethod.YT_DLP) {
                            "YT-DLP Mode: Directly downloads audio stream without FFmpeg as .m4a and renames to .mp3 with YouTube video thumbnail and live download progress."
                        } else {
                            "Website Mode: Switches to the URL Downloader in the webpage, pastes the video link, and converts & downloads."
                        },
                        color = Color(0xFF94A3B8),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION: ⚡ MULTI-THREADED SPEED BOOSTER
            ExpandableSectionCard(
                title = "⚡ Multi-Threaded Speed Booster",
                subtitle = if (multiThreadBoostEnabled) "Active • 3x Parallel Connections Enabled" else "Off • Standard Single Connection",
                icon = Icons.Default.Bolt,
                isExpanded = isSpeedBoosterExpanded,
                onToggle = { isSpeedBoosterExpanded = !isSpeedBoosterExpanded }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "3x Parallel Download Connections",
                                color = Color(0xFFE2E8F0),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Splits download files into multiple parallel connections to download large tracks up to 3x faster.",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.5.sp,
                                lineHeight = 16.sp
                            )
                        }
                        Switch(
                            checked = multiThreadBoostEnabled,
                            onCheckedChange = { enabled ->
                                AudioSettingsManager.setMultiThreadBoostEnabled(context, enabled)
                            },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF38BDF8),
                                checkedTrackColor = Color(0xFF0284C7).copy(alpha = 0.5f),
                                uncheckedThumbColor = Color(0xFF64748B),
                                uncheckedTrackColor = Color(0xFF1E293B)
                            ),
                            modifier = Modifier.testTag("multi_thread_boost_switch")
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION: BACKGROUND ANIMATION CONTROL (LOW / MED / HIGH)
            ExpandableSectionCard(
                title = "Background Animation",
                subtitle = "Current Mode: ${
                    when (animationLevel) {
                        AudioSettingsManager.AnimationLevel.LOW -> "Low (Very Subtle)"
                        AudioSettingsManager.AnimationLevel.MED -> "Med (Default)"
                        AudioSettingsManager.AnimationLevel.HIGH -> "High (Super Vibrant)"
                    }
                }",
                icon = Icons.Default.AutoAwesome,
                isExpanded = isAnimationControlExpanded,
                onToggle = { isAnimationControlExpanded = !isAnimationControlExpanded }
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Controls the ambient background animation intensity in the Downloads screen:",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            AudioSettingsManager.AnimationLevel.LOW to "Low",
                            AudioSettingsManager.AnimationLevel.MED to "Med",
                            AudioSettingsManager.AnimationLevel.HIGH to "High"
                        ).forEach { (level, label) ->
                            val isSelected = animationLevel == level
                            Surface(
                                onClick = {
                                    AudioSettingsManager.setAnimationLevel(context, level)
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) Color(0xFF38BDF8) else Color(0xFF0F172A),
                                border = BorderStroke(
                                    1.dp,
                                    if (isSelected) Color(0xFF38BDF8) else Color(0xFF334155)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(40.dp)
                                    .testTag("bg_animation_option_${level.name.lowercase()}")
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Black,
                                        color = if (isSelected) Color(0xFF090D16) else Color(0xFFCBD5E1)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION 1: SOUND & MASTER VOLUME (20% to 200%)
            ExpandableSectionCard(
                title = "Sound & Master Volume",
                subtitle = "Volume: $volumePercent%${if (volumePercent > 100) " (+$${volumePercent - 100}% Boost)" else ""}",
                icon = Icons.Default.VolumeUp,
                isExpanded = isSoundExpanded,
                onToggle = { isSoundExpanded = !isSoundExpanded }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Output Volume",
                        style = MaterialTheme.typography.bodyMedium.copy(
                            color = Color(0xFFE2E8F0),
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = when {
                            volumePercent > 100 -> Color(0xFF0284C7)
                            volumePercent < 100 -> Color(0xFF475569)
                            else -> Color(0xFF059669)
                        },
                        modifier = Modifier.padding(vertical = 2.dp)
                    ) {
                        Text(
                            text = when {
                                volumePercent > 100 -> "$volumePercent% (+${volumePercent - 100}% Boost)"
                                volumePercent == 100 -> "100% (Standard)"
                                else -> "$volumePercent% (Attenuated)"
                            },
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = {
                            val next = (volumePercent - 10).coerceAtLeast(20)
                            AudioSettingsManager.setVolumePercent(context, next)
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeDown,
                            contentDescription = "Decrease Volume",
                            tint = Color(0xFF94A3B8)
                        )
                    }

                    Slider(
                        value = volumePercent.toFloat(),
                        onValueChange = { newVal ->
                            AudioSettingsManager.setVolumePercent(context, newVal.toInt())
                        },
                        valueRange = 20f..200f,
                        steps = 35, // 5% increments
                        colors = SliderDefaults.colors(
                            thumbColor = Color(0xFF38BDF8),
                            activeTrackColor = Color(0xFF38BDF8),
                            inactiveTrackColor = Color(0xFF334155)
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 8.dp)
                            .testTag("sound_volume_slider")
                    )

                    IconButton(
                        onClick = {
                            val next = (volumePercent + 10).coerceAtMost(200)
                            AudioSettingsManager.setVolumePercent(context, next)
                        },
                        modifier = Modifier.size(36.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.VolumeUp,
                            contentDescription = "Increase Volume",
                            tint = Color(0xFF38BDF8)
                        )
                    }
                }

                Text(
                    text = "Controls master playback sound. Boosts up to 200% safely with hardware acoustic limiter.",
                    style = MaterialTheme.typography.bodySmall.copy(
                        color = Color(0xFF64748B),
                        fontSize = 11.sp
                    ),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION 2: EQUALIZER (System vs App)
            ExpandableSectionCard(
                title = "Equalizer & Bass",
                subtitle = if (useSystemEqualizer) "System Equalizer Active" else "App Equalizer • ${if (bassMultiplier > 0f) "${bassMultiplier.toInt()}x Bass" else "Bass Off"}",
                icon = Icons.Default.Equalizer,
                isExpanded = isEqualizerExpanded,
                onToggle = { isEqualizerExpanded = !isEqualizerExpanded }
            ) {
                // Selector: System EQ or App EQ
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0F172A))
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    val isAppSelected = !useSystemEqualizer
                    Surface(
                        onClick = {
                            AudioSettingsManager.setUseSystemEqualizer(context, false)
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isAppSelected) Color(0xFF38BDF8) else Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = null,
                                tint = if (isAppSelected) Color(0xFF090D16) else Color(0xFF94A3B8),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "App Equalizer",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (isAppSelected) Color(0xFF090D16) else Color(0xFF94A3B8)
                            )
                        }
                    }

                    Surface(
                        onClick = {
                            AudioSettingsManager.setUseSystemEqualizer(context, true)
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = if (!isAppSelected) Color(0xFF38BDF8) else Color.Transparent,
                        modifier = Modifier.weight(1f)
                    ) {
                        Row(
                            modifier = Modifier.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Default.Equalizer,
                                contentDescription = null,
                                tint = if (!isAppSelected) Color(0xFF090D16) else Color(0xFF94A3B8),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "System Equalizer",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (!isAppSelected) Color(0xFF090D16) else Color(0xFF94A3B8)
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                if (useSystemEqualizer) {
                    // System Equalizer Action
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFF0F172A))
                            .padding(14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "Device Native Sound Panel",
                            fontWeight = FontWeight.Bold,
                            color = Color.White,
                            fontSize = 13.5.sp
                        )
                        Text(
                            text = "Opens your phone's built-in Dolby Atmos or OEM audio effects controller.",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 12.dp)
                        )
                        Button(
                            onClick = {
                                AudioSettingsManager.launchSystemEqualizer(context, audioSessionId)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF38BDF8)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Tune, contentDescription = null, tint = Color(0xFF090D16))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "OPEN SYSTEM EQUALIZER",
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFF090D16),
                                fontSize = 13.sp
                            )
                        }
                    }
                } else {
                    // App Equalizer Controls
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "App Equalizer Enabled",
                            color = Color(0xFFE2E8F0),
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Switch(
                            checked = isAppEqualizerEnabled,
                            onCheckedChange = { AudioSettingsManager.setAppEqualizerEnabled(context, it) },
                            colors = SwitchDefaults.colors(
                                checkedThumbColor = Color(0xFF38BDF8),
                                checkedTrackColor = Color(0xFF0284C7).copy(alpha = 0.5f),
                                uncheckedThumbColor = Color(0xFF64748B),
                                uncheckedTrackColor = Color(0xFF1E293B)
                            )
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // BASS BOOST MULTIPLIER (Up to 3x)
                    Text(
                        text = "Bass Boost Multiplier",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(0.0f to "Off", 1.0f to "1x", 2.0f to "2x", 3.0f to "3x Max").forEach { (mult, label) ->
                            val isSelected = kotlin.math.abs(bassMultiplier - mult) < 0.1f
                            Surface(
                                onClick = {
                                    AudioSettingsManager.setBassMultiplier(context, mult)
                                },
                                shape = RoundedCornerShape(10.dp),
                                color = if (isSelected) Color(0xFF38BDF8) else Color(0xFF0F172A),
                                border = BorderStroke(1.dp, if (isSelected) Color(0xFF38BDF8) else Color(0xFF334155)),
                                modifier = Modifier
                                    .weight(1f)
                                    .height(36.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = label,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = if (isSelected) Color(0xFF090D16) else Color(0xFFCBD5E1)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Presets Carousel
                    Text(
                        text = "Sound Presets",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        itemsIndexed(PRESETS) { index, preset ->
                            val isSelected = selectedPresetIndex == index
                            Surface(
                                onClick = {
                                    AudioSettingsManager.setEqualizerPresetIndex(context, index)
                                    BackgroundAudioService.setEqualizerPreset(context, preset)
                                },
                                shape = RoundedCornerShape(8.dp),
                                color = if (isSelected) Color(0xFF38BDF8).copy(alpha = 0.2f) else Color(0xFF0F172A),
                                border = BorderStroke(1.dp, if (isSelected) Color(0xFF38BDF8) else Color(0xFF334155)),
                                modifier = Modifier.height(32.dp)
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 12.dp)
                                ) {
                                    Text(
                                        text = preset,
                                        fontSize = 11.5.sp,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                                        color = if (isSelected) Color(0xFF38BDF8) else Color(0xFF94A3B8)
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Frequency Bands Sliders
                    Text(
                        text = "Frequency Bands Gain (-15 dB to +15 dB)",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(6.dp))

                    FREQUENCY_LABELS.forEachIndexed { bandIndex, freqLabel ->
                        val currentLevel = bandLevels[bandIndex] ?: 0
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = freqLabel,
                                color = Color(0xFFCBD5E1),
                                fontSize = 11.5.sp,
                                modifier = Modifier.width(60.dp)
                            )
                            Slider(
                                value = currentLevel.toFloat(),
                                onValueChange = { newLvl ->
                                    AudioSettingsManager.setBandLevel(context, bandIndex, newLvl.toInt())
                                },
                                valueRange = -1500f..1500f,
                                colors = SliderDefaults.colors(
                                    thumbColor = Color(0xFF38BDF8),
                                    activeTrackColor = Color(0xFF38BDF8),
                                    inactiveTrackColor = Color(0xFF334155)
                                ),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(horizontal = 8.dp)
                            )
                            Text(
                                text = "${(currentLevel / 100)} dB",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                modifier = Modifier.width(45.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION 3: NOTIFICATIONS MANAGEMENT
            ExpandableSectionCard(
                title = "Notification Alerts",
                subtitle = "Manage download and playback notifications",
                icon = Icons.Default.Notifications,
                isExpanded = isNotificationsExpanded,
                onToggle = { isNotificationsExpanded = !isNotificationsExpanded }
            ) {
                NotificationToggleRow(
                    label = "Download Started Alert",
                    description = "Alert when a stream begins downloading",
                    checked = notifyDownloadStarted,
                    onCheckedChange = { AudioSettingsManager.setNotifyDownloadStarted(context, it) }
                )

                Spacer(modifier = Modifier.height(10.dp))

                NotificationToggleRow(
                    label = "Download Done! Alert",
                    description = "Alert when audio file finishes saving",
                    checked = notifyDownloadDone,
                    onCheckedChange = { AudioSettingsManager.setNotifyDownloadDone(context, it) }
                )

                Spacer(modifier = Modifier.height(10.dp))

                NotificationToggleRow(
                    label = "Next Video & Track Alert",
                    description = "Alert when autoplay changes to next song",
                    checked = notifyNextTrack,
                    onCheckedChange = { AudioSettingsManager.setNotifyNextTrack(context, it) }
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION 4: APP UPDATES
            ExpandableSectionCard(
                title = "App Updates (OTA)",
                subtitle = "Installed: v${AppUpdateManager.CURRENT_VERSION_NAME}",
                icon = Icons.Default.SystemUpdate,
                isExpanded = isUpdatesExpanded,
                onToggle = { isUpdatesExpanded = !isUpdatesExpanded }
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = "Installed Version",
                            color = Color(0xFF94A3B8),
                            fontSize = 12.sp
                        )
                        Text(
                            text = "v${AppUpdateManager.CURRENT_VERSION_NAME}",
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFF38BDF8),
                            fontSize = 15.sp
                        )
                    }

                    Button(
                        onClick = {
                            coroutineScope.launch {
                                AppUpdateManager.checkForUpdates(context, isManual = true)
                            }
                        },
                        enabled = !isCheckingUpdates,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = Color(0xFF38BDF8)
                        ),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        if (isCheckingUpdates) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = Color(0xFF090D16),
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Checking...",
                                color = Color(0xFF090D16),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.Refresh,
                                contentDescription = null,
                                tint = Color(0xFF090D16),
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Check Updates",
                                color = Color(0xFF090D16),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedButton(
                    onClick = {
                        DownloadStorageManager.syncDownloadsFromDirectory(context, showToast = true)
                    },
                    modifier = Modifier.fillMaxWidth().height(42.dp),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, Color(0xFF38BDF8))
                ) {
                    Icon(
                        imageVector = Icons.Default.FolderOpen,
                        contentDescription = null,
                        tint = Color(0xFF38BDF8),
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "Scan Phone Storage for Music",
                        color = Color(0xFF38BDF8),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // SECTION 5: DUPLICATE SONG CLEANER
            ExpandableSectionCard(
                title = "Duplicate Song Cleaner",
                subtitle = "Detect and clean duplicate song titles or copies",
                icon = Icons.Default.ContentCopy,
                isExpanded = isDuplicateCleanerExpanded,
                onToggle = { isDuplicateCleanerExpanded = !isDuplicateCleanerExpanded }
            ) {
                Column {
                    Text(
                        text = "Scans your library for identical titles or copied files (e.g. song.mp3 vs song (1).mp3) and removes duplicates.",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                        lineHeight = 16.sp
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Button(
                        onClick = {
                            coroutineScope.launch(Dispatchers.IO) {
                                try {
                                    val db = AppDatabase.getDatabase(context)
                                    val allTracks = db.trackDao().getAllTracks()
                                    val grouped = allTracks.groupBy { it.title.lowercase().replace(Regex("[^a-z0-9]"), "").take(18) }
                                    var removedCount = 0
                                    grouped.forEach { entry ->
                                        val tracks = entry.value
                                        if (tracks.size > 1) {
                                            val duplicates = tracks.drop(1)
                                            for (dup in duplicates) {
                                                try {
                                                    val file = File(dup.localFilePath)
                                                    if (file.exists()) file.delete()
                                                } catch (_: Exception) {}
                                                db.trackDao().deleteTrack(dup)
                                                removedCount++
                                            }
                                        }
                                    }
                                    withContext(Dispatchers.Main) {
                                        if (removedCount > 0) {
                                            Toast.makeText(context, "Removed $removedCount duplicate tracks.", Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(context, "No duplicate musics found.", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                } catch (e: Exception) {
                                    withContext(Dispatchers.Main) {
                                        Toast.makeText(context, "Scan error: ${e.message}", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFEF4444)),
                        shape = RoundedCornerShape(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.ContentCopy,
                            contentDescription = null,
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "Scan & Clean Duplicate Songs",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(30.dp))
        }
    }

    if (infoFreqDialog != null) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { infoFreqDialog = null },
            title = {
                Text(
                    text = "Frequency Band: $infoFreqDialog",
                    color = Color(0xFFE2E8F0),
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = freqDescriptions[infoFreqDialog] ?: "Adjusts audio gain for this frequency range.",
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { infoFreqDialog = null }) {
                    Text(text = "GOT IT", color = Color(0xFF38BDF8), fontWeight = FontWeight.Bold)
                }
            },
            containerColor = Color(0xFF1E293B),
            shape = RoundedCornerShape(16.dp)
        )
    }
}

@Composable
private fun ExpandableSectionCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    isExpanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit
) {
    val rotation by animateFloatAsState(
        targetValue = if (isExpanded) 180f else 0f,
        label = "chevron_rotation"
    )

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .clickable { onToggle() },
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF1E293B),
        border = BorderStroke(1.dp, if (isExpanded) Color(0xFF38BDF8).copy(alpha = 0.6f) else Color(0xFF334155))
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(if (isExpanded) Color(0xFF38BDF8).copy(alpha = 0.2f) else Color(0xFF0F172A)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = if (isExpanded) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    Column {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall.copy(
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                        )
                        if (subtitle.isNotBlank()) {
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    color = Color(0xFF94A3B8),
                                    fontSize = 11.5.sp
                                )
                            )
                        }
                    }
                }

                Icon(
                    imageVector = Icons.Default.KeyboardArrowDown,
                    contentDescription = if (isExpanded) "Collapse" else "Expand",
                    tint = if (isExpanded) Color(0xFF38BDF8) else Color(0xFF94A3B8),
                    modifier = Modifier
                        .size(22.dp)
                        .rotate(rotation)
                )
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp)
                ) {
                    content()
                }
            }
        }
    }
}

@Composable
private fun NotificationToggleRow(
    label: String,
    description: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Color(0xFF0F172A))
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = description,
                color = Color(0xFF94A3B8),
                fontSize = 11.5.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFF38BDF8),
                checkedTrackColor = Color(0xFF0284C7).copy(alpha = 0.5f),
                uncheckedThumbColor = Color(0xFF64748B),
                uncheckedTrackColor = Color(0xFF1E293B)
            )
        )
    }
}
