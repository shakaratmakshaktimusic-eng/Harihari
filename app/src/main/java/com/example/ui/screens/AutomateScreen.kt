package com.example.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsAccessibility
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwipeDown
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.model.AutomationConfig
import com.example.model.PlatformProfile
import com.example.model.ScrollMode
import com.example.model.SessionStatus
import com.example.ui.theme.EmeraldMint

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AutomateScreen(
    config: AutomationConfig,
    profiles: List<PlatformProfile>,
    activeProfile: PlatformProfile,
    sessionStatus: SessionStatus,
    isServiceEnabled: Boolean,
    onSelectProfile: (String) -> Unit,
    onTargetCountChange: (Int) -> Unit,
    onScrollModeChange: (ScrollMode) -> Unit,
    onTimingsChange: (Long, Long) -> Unit,
    onLaunchOverlay: () -> Unit,
    onToggleOverlay: () -> Unit,
    onToggleSelecting: () -> Unit,
    onResetSession: () -> Unit,
    onNavigateToSandbox: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showCustomTargetDialog by remember { mutableStateOf(false) }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // 1. Hero Launch Card
            item {
                HeroControlCard(
                    config = config,
                    sessionStatus = sessionStatus,
                    isServiceEnabled = isServiceEnabled,
                    onOpenAccessibilitySettings = {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                        )
                    },
                    onToggleOverlay = onToggleOverlay,
                    onLaunchOverlay = onLaunchOverlay,
                    onToggleSelecting = onToggleSelecting,
                    onResetSession = onResetSession,
                    onNavigateToSandbox = onNavigateToSandbox
                )
            }

            // 2. What Are You Selecting? (Simple App Preset Picker)
            item {
                SectionCard(
                    title = stringResource(R.string.section_what_app),
                    icon = Icons.Default.Apps
                ) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        profiles.forEach { profile ->
                            val selected = profile.id == activeProfile.id
                            FilterChip(
                                selected = selected,
                                onClick = { onSelectProfile(profile.id) },
                                label = {
                                    Text(
                                        text = profile.name,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier.testTag("preset_chip_${profile.id}")
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = activeProfile.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                        )
                    }
                }
            }

            // 3. How Many To Select?
            item {
                SectionCard(
                    title = stringResource(R.string.section_target_count),
                    icon = Icons.Default.Bolt
                ) {
                    val presets = listOf(20, 50, 100, 0)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        presets.forEach { preset ->
                            val selected = config.targetCount == preset
                            val label = if (preset == 0) {
                                stringResource(R.string.unlimited_label)
                            } else {
                                "$preset"
                            }
                            FilterChip(
                                selected = selected,
                                onClick = { onTargetCountChange(preset) },
                                label = {
                                    Text(
                                        text = label,
                                        style = MaterialTheme.typography.labelLarge
                                    )
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier.testTag("target_preset_$preset")
                            )
                        }
                        FilterChip(
                            selected = config.targetCount !in presets,
                            onClick = { showCustomTargetDialog = true },
                            label = {
                                Text(
                                    text = if (config.targetCount !in presets) {
                                        "Custom: ${config.targetCount}"
                                    } else {
                                        "Custom..."
                                    },
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            modifier = Modifier.testTag("target_custom_chip")
                        )
                    }
                }
            }

            // 4. Scroll Mode & Speed
            item {
                SectionCard(
                    title = stringResource(R.string.section_scroll_mode),
                    icon = Icons.Default.SwipeDown
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ModeOptionTile(
                            title = stringResource(R.string.mode_auto_scroll),
                            description = stringResource(R.string.mode_auto_scroll_desc),
                            icon = Icons.Default.AutoAwesomeMotion,
                            selected = config.scrollMode == ScrollMode.AUTO_SCROLL,
                            onClick = { onScrollModeChange(ScrollMode.AUTO_SCROLL) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mode_auto_scroll_card")
                        )
                        ModeOptionTile(
                            title = stringResource(R.string.mode_follow_scroll),
                            description = stringResource(R.string.mode_follow_scroll_desc),
                            icon = Icons.Default.TouchApp,
                            selected = config.scrollMode == ScrollMode.FOLLOW_SCROLL,
                            onClick = { onScrollModeChange(ScrollMode.FOLLOW_SCROLL) },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("mode_follow_scroll_card")
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Speed,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.section_timing),
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        val speedLabel = when {
                            config.tapDelayMs <= 140L -> "Fast"
                            config.tapDelayMs <= 260L -> "Normal"
                            else -> "Gentle"
                        }
                        Text(
                            text = speedLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = config.tapDelayMs.toFloat(),
                        onValueChange = { delay ->
                            val settle = (delay.toLong() * 2 + 160L).coerceIn(360L, 900L)
                            onTimingsChange(delay.toLong(), settle)
                        },
                        valueRange = 90f..400f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("tap_delay_slider")
                    )
                }
            }

            // 5. 3 Easy Steps Guide
            item {
                SectionCard(
                    title = stringResource(R.string.section_how_it_works),
                    icon = Icons.Outlined.Info
                ) {
                    val steps = listOf(
                        "Tap Open Floating Bar, then switch to Instagram Watch History and tap Select.",
                        "Tap ⌖ Boxes on the floating bar to verify TapSweep highlights the reel checkboxes.",
                        "Press Start — TapSweep selects boxes cleanly and stops if a Remove popup opens."
                    )
                    steps.forEachIndexed { index, stepText ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = CircleShape,
                                modifier = Modifier.size(22.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = "${index + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stepText,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCustomTargetDialog) {
        CustomTargetDialog(
            initialValue = if (config.targetCount > 0) config.targetCount.toString() else "50",
            onDismiss = { showCustomTargetDialog = false },
            onConfirm = { newCount ->
                onTargetCountChange(newCount)
                showCustomTargetDialog = false
            }
        )
    }
}

@Composable
private fun HeroControlCard(
    config: AutomationConfig,
    sessionStatus: SessionStatus,
    isServiceEnabled: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onToggleOverlay: () -> Unit,
    onLaunchOverlay: () -> Unit,
    onToggleSelecting: () -> Unit,
    onResetSession: () -> Unit,
    onNavigateToSandbox: () -> Unit
) {
    val statusColor by animateColorAsState(
        targetValue = if (isServiceEnabled) EmeraldMint else MaterialTheme.colorScheme.primary,
        label = "statusColor"
    )

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(136.dp)
            ) {
                Image(
                    painter = painterResource(id = R.drawable.img_hero_automation_1797591116968),
                    contentDescription = "TapSweep bulk selection banner",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color(0x550E1017), Color(0xEE0E1017))
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Surface(
                        color = statusColor.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, statusColor.copy(alpha = 0.65f))
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(8.dp)
                                    .clip(CircleShape)
                                    .background(statusColor)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isServiceEnabled) {
                                    stringResource(R.string.service_active)
                                } else {
                                    stringResource(R.string.service_inactive)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = Color.White
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column {
                            Text(
                                text = "TapSweep",
                                style = MaterialTheme.typography.headlineMedium,
                                color = Color.White
                            )
                            Text(
                                text = sessionStatus.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1)
                            )
                        }

                        val limitLabel = if (config.targetCount <= 0) "∞" else config.targetCount.toString()
                        Text(
                            text = "${sessionStatus.selectedInSession} / $limitLabel",
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White
                        )
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = if (isServiceEnabled) {
                        stringResource(R.string.service_active_desc)
                    } else {
                        stringResource(R.string.service_inactive_desc)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (!isServiceEnabled) {
                    Button(
                        onClick = onOpenAccessibilitySettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("enable_accessibility_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Icon(Icons.Default.SettingsAccessibility, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.btn_enable_accessibility))
                    }
                    OutlinedButton(
                        onClick = onNavigateToSandbox,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("try_sandbox_button"),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text("Try Practice Grid")
                    }
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = if (sessionStatus.isOverlayVisible) onToggleOverlay else onLaunchOverlay,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("launch_hud_button"),
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (sessionStatus.isOverlayVisible) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                        ) {
                            Text(
                                if (sessionStatus.isOverlayVisible) {
                                    stringResource(R.string.btn_hide_hud)
                                } else {
                                    stringResource(R.string.btn_launch_hud)
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (sessionStatus.isOverlayVisible) {
                            FilledTonalButton(
                                onClick = onToggleSelecting,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.testTag("toggle_selecting_button")
                            ) {
                                Icon(
                                    imageVector = if (sessionStatus.isSelecting) Icons.Default.Pause else Icons.Default.PlayArrow,
                                    contentDescription = null
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    if (sessionStatus.isSelecting) {
                                        stringResource(R.string.btn_pause_selecting)
                                    } else {
                                        stringResource(R.string.btn_start_selecting)
                                    }
                                )
                            }
                        }

                        if (sessionStatus.selectedInSession > 0) {
                            IconButton(
                                onClick = onResetSession,
                                modifier = Modifier.testTag("reset_session_button")
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.btn_reset_session))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeOptionTile(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (selected) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = "Selected mode",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SectionCard(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    content: @Composable () -> Unit
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
private fun CustomTargetDialog(
    initialValue: String,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit
) {
    var input by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("How Many Items?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "Enter the number of items to select before pausing (0 = Unlimited).",
                    style = MaterialTheme.typography.bodyMedium
                )
                OutlinedTextField(
                    value = input,
                    onValueChange = { raw -> input = raw.filter { it.isDigit() }.take(5) },
                    label = { Text("Target count") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("custom_target_input")
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val count = input.toIntOrNull() ?: 50
                    onConfirm(count.coerceAtLeast(0))
                },
                modifier = Modifier.testTag("custom_target_confirm")
            ) {
                Text("Save")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
