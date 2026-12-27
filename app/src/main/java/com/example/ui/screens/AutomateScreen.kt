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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.AutoAwesomeMotion
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.IndeterminateCheckBox
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SettingsAccessibility
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SwipeDown
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.outlined.Analytics
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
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
import com.example.model.DetectionStrategy
import com.example.model.PlatformProfile
import com.example.model.ScanDiagnostics
import com.example.model.ScrollMode
import com.example.model.ScrollStepSize
import com.example.model.SelectionMode
import com.example.model.SessionStatus
import com.example.model.TapAnchor
import com.example.ui.theme.AmberGlow
import com.example.ui.theme.CobaltBlue
import com.example.ui.theme.EmeraldMint

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun AutomateScreen(
    config: AutomationConfig,
    profiles: List<PlatformProfile>,
    activeProfile: PlatformProfile,
    sessionStatus: SessionStatus,
    isServiceEnabled: Boolean,
    onSelectProfile: (String) -> Unit,
    onAddCustomProfile: (
        name: String,
        subtitle: String,
        packageHint: String,
        strategy: DetectionStrategy,
        columns: Int,
        tapAnchor: TapAnchor
    ) -> Unit,
    onDeleteCustomProfile: (String) -> Unit,
    onSelectionModeChange: (SelectionMode) -> Unit,
    onTargetCountChange: (Int) -> Unit,
    onStrictBoxOnlyChange: (Boolean) -> Unit,
    onUseVisualDetectionChange: (Boolean) -> Unit,
    onPauseOnModalDialogChange: (Boolean) -> Unit,
    onVerifyTapStateChange: (Boolean) -> Unit,
    onAutoMatchProfileChange: (Boolean) -> Unit,
    onShowTapIndicatorsChange: (Boolean) -> Unit,
    onScrollModeChange: (ScrollMode) -> Unit,
    onScrollStepSizeChange: (ScrollStepSize) -> Unit,
    onTimingsChange: (Long, Long) -> Unit,
    onLaunchOverlay: () -> Unit,
    onToggleOverlay: () -> Unit,
    onToggleSelecting: () -> Unit,
    onPreviewTargets: () -> Unit,
    onResetSession: () -> Unit,
    onNavigateToSandbox: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var showCustomTargetDialog by remember { mutableStateOf(false) }
    var showCreateProfileDialog by remember { mutableStateOf(false) }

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
            // 1. Hero Control Card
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
                    onPreviewTargets = onPreviewTargets,
                    onResetSession = onResetSession,
                    onNavigateToSandbox = onNavigateToSandbox
                )
            }

            // 2. Detection Profiles Section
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
                                leadingIcon = {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(Color(profile.accentColorHex))
                                    )
                                },
                                label = {
                                    Text(
                                        text = profile.name,
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                trailingIcon = if (!profile.isBuiltIn) {
                                    {
                                        Icon(
                                            imageVector = Icons.Default.Close,
                                            contentDescription = "Delete ${profile.name}",
                                            modifier = Modifier
                                                .size(16.dp)
                                                .clickable { onDeleteCustomProfile(profile.id) }
                                                .testTag("delete_profile_${profile.id}")
                                        )
                                    }
                                } else {
                                    null
                                },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    selectedTrailingIconColor = MaterialTheme.colorScheme.onPrimaryContainer
                                ),
                                modifier = Modifier.testTag("preset_chip_${profile.id}")
                            )
                        }
                        AssistChip(
                            onClick = { showCreateProfileDialog = true },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Default.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = {
                                Text(
                                    text = "Custom",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                labelColor = MaterialTheme.colorScheme.onSurface,
                                leadingIconContentColor = MaterialTheme.colorScheme.primary
                            ),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            modifier = Modifier.testTag("add_custom_profile_chip")
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = activeProfile.subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                CompactBadge(
                                    text = activeProfile.strategy.label,
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f),
                                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                CompactBadge(
                                    text = "Anchor: ${activeProfile.tapAnchor.shortLabel}",
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f),
                                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                                CompactBadge(
                                    text = if (activeProfile.columns == 0) "Auto cols" else "${activeProfile.columns} col",
                                    containerColor = MaterialTheme.colorScheme.surface,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (activeProfile.packageHint.isNotBlank()) {
                                    CompactBadge(
                                        text = shortAppName(activeProfile.packageHint),
                                        containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.8f),
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Action & Target Count Section
            item {
                SectionCard(
                    title = stringResource(R.string.section_target_count),
                    icon = Icons.Default.Bolt
                ) {
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        SelectionMode.entries.forEachIndexed { index, mode ->
                            val selected = config.selectionMode == mode
                            SegmentedButton(
                                selected = selected,
                                onClick = { onSelectionModeChange(mode) },
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = index,
                                    count = SelectionMode.entries.size
                                ),
                                icon = {
                                    Icon(
                                        imageVector = if (mode == SelectionMode.SELECT) {
                                            Icons.Default.CheckBox
                                        } else {
                                            Icons.Default.IndeterminateCheckBox
                                        },
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                    activeContentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                                    inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    inactiveContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                ),
                                modifier = Modifier.testTag("selection_mode_${mode.name.lowercase()}")
                            ) {
                                Text(
                                    text = mode.label,
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Text(
                        text = "Stop after selecting",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))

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
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier.testTag("target_custom_chip")
                        )
                    }
                }
            }

            // 4. Accuracy & Safety Switches Card
            item {
                SectionCard(
                    title = stringResource(R.string.section_accuracy_safety),
                    icon = Icons.Default.Shield
                ) {
                    CompactToggleRow(
                        title = "Strict Box-Only Mode",
                        subtitle = "Never taps unverified rows or cards — only confirmed checkboxes and circles.",
                        checked = config.strictBoxOnly,
                        onCheckedChange = onStrictBoxOnlyChange,
                        testTag = "switch_strict_box_only"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    CompactToggleRow(
                        title = stringResource(R.string.visual_scanner_title),
                        subtitle = stringResource(R.string.visual_scanner_desc),
                        checked = config.useVisualDetection,
                        onCheckedChange = onUseVisualDetectionChange,
                        testTag = "switch_visual_detection"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    CompactToggleRow(
                        title = "Smart Popup Guard",
                        subtitle = "Only pauses on real modal confirmation popups, never normal Filter/Sort/Remove bars.",
                        checked = config.pauseOnModalDialog,
                        onCheckedChange = onPauseOnModalDialogChange,
                        testTag = "switch_pause_modal"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    CompactToggleRow(
                        title = "Verify After Tap",
                        subtitle = "Confirms state change & stops safely if an app opens a different screen.",
                        checked = config.verifyTapState,
                        onCheckedChange = onVerifyTapStateChange,
                        testTag = "switch_verify_tap"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    CompactToggleRow(
                        title = "Auto-Match Saved Profiles",
                        subtitle = "Automatically applies a custom profile matching the active foreground app package.",
                        checked = config.autoMatchProfileByApp,
                        onCheckedChange = onAutoMatchProfileChange,
                        testTag = "switch_auto_match"
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant,
                        modifier = Modifier.padding(vertical = 6.dp)
                    )
                    CompactToggleRow(
                        title = "Show Tap Indicators",
                        subtitle = "Flashes a brief visual ring at each tapped selection box.",
                        checked = config.showTapIndicators,
                        onCheckedChange = onShowTapIndicatorsChange,
                        testTag = "switch_tap_indicators"
                    )
                }
            }

            // 5. Scroll Mode & Tap Speed Card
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

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.scroll_step_title),
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.scroll_step_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            ScrollStepSize.entries.forEach { step ->
                                val selected = config.scrollStepSize == step
                                FilterChip(
                                    selected = selected,
                                    onClick = { onScrollStepSizeChange(step) },
                                    label = {
                                        Text(
                                            text = step.label,
                                            style = MaterialTheme.typography.labelLarge
                                        )
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    ),
                                    modifier = Modifier.testTag("scroll_step_${step.name.lowercase()}")
                                )
                            }
                        }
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
                            config.tapDelayMs <= 60L -> "Turbo"
                            config.tapDelayMs <= 115L -> "Fast"
                            config.tapDelayMs <= 200L -> "Normal"
                            else -> "Gentle"
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f),
                            shape = RoundedCornerShape(50)
                        ) {
                            Text(
                                text = "$speedLabel • ${config.tapDelayMs} ms",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    }
                    Slider(
                        value = config.tapDelayMs.toFloat().coerceIn(35f, 350f),
                        onValueChange = { delay ->
                            val settle = (delay.toLong() + 70L).coerceIn(100L, 420L)
                            onTimingsChange(delay.toLong(), settle)
                        },
                        valueRange = 35f..350f,
                        colors = SliderDefaults.colors(
                            thumbColor = MaterialTheme.colorScheme.primary,
                            activeTrackColor = MaterialTheme.colorScheme.primary
                        ),
                        modifier = Modifier.testTag("tap_delay_slider")
                    )
                }
            }

            // 6. Last Scan Diagnostics Card
            item {
                DiagnosticsCard(diagnostics = sessionStatus.diagnostics)
            }

            // 7. How It Works
            item {
                SectionCard(
                    title = stringResource(R.string.section_how_it_works),
                    icon = Icons.Outlined.Info
                ) {
                    val steps = listOf(
                        "Open any app (photos, files, emails, watch history, playlists) and enter its Select mode.",
                        "Tap ⌖ Boxes on the floating bar (or Preview above) to verify the exact bounding boxes.",
                        "Press Start — TapSweep taps each box cleanly, verifies state changes, and pauses on modal popups."
                    )
                    steps.forEachIndexed { index, stepText ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 5.dp),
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
                                        fontWeight = FontWeight.Bold,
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

    if (showCreateProfileDialog) {
        CreateProfileDialog(
            defaultPackageHint = sessionStatus.activePackageName,
            onDismiss = { showCreateProfileDialog = false },
            onCreate = { name, packageHint, strategy, columns, anchor ->
                val colText = if (columns == 0) "Auto cols" else "$columns-col"
                onAddCustomProfile(
                    name,
                    "${strategy.label} • $colText • ${anchor.shortLabel}",
                    packageHint,
                    strategy,
                    columns,
                    anchor
                )
                showCreateProfileDialog = false
            }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HeroControlCard(
    config: AutomationConfig,
    sessionStatus: SessionStatus,
    isServiceEnabled: Boolean,
    onOpenAccessibilitySettings: () -> Unit,
    onToggleOverlay: () -> Unit,
    onLaunchOverlay: () -> Unit,
    onToggleSelecting: () -> Unit,
    onPreviewTargets: () -> Unit,
    onResetSession: () -> Unit,
    onNavigateToSandbox: () -> Unit
) {
    val statusLabel = when {
        !isServiceEnabled -> stringResource(R.string.service_inactive)
        sessionStatus.isSelecting -> stringResource(R.string.service_selecting)
        else -> stringResource(R.string.service_active)
    }
    val statusColor by animateColorAsState(
        targetValue = when {
            !isServiceEnabled -> AmberGlow
            sessionStatus.isSelecting -> CobaltBlue
            else -> EmeraldMint
        },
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
                    .height(148.dp)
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
                                colors = listOf(Color(0x660E1017), Color(0xF00E1017))
                            )
                        )
                )

                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = statusColor.copy(alpha = 0.24f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.7f))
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
                                    text = statusLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = Color.White
                                )
                            }
                        }

                        if (sessionStatus.activePackageName.isNotBlank()) {
                            Surface(
                                color = Color.White.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.26f))
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.AutoAwesome,
                                        contentDescription = null,
                                        tint = Color(0xFFE2E8F0),
                                        modifier = Modifier.size(12.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = shortAppName(sessionStatus.activePackageName),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color.White,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "TapSweep",
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = sessionStatus.statusMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFCBD5E1),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val limitLabel = if (config.targetCount <= 0) "∞" else config.targetCount.toString()
                        Column(horizontalAlignment = Alignment.End) {
                            Text(
                                text = "${sessionStatus.selectedInSession} / $limitLabel",
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = config.selectionMode.shortLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFFCBD5E1)
                            )
                        }
                    }
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (config.targetCount > 0) {
                    val progress = (sessionStatus.selectedInSession.toFloat() / config.targetCount.toFloat())
                        .coerceIn(0f, 1f)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50)),
                            color = statusColor,
                            trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    CompactBadge(
                        text = "${sessionStatus.totalLifetimeSelected} lifetime",
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    )
                    if (sessionStatus.matchedProfileName.isNotBlank()) {
                        CompactBadge(
                            text = "Profile: ${sessionStatus.matchedProfileName}",
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    if (sessionStatus.detectedBoxCount > 0) {
                        CompactBadge(
                            text = "${sessionStatus.detectedBoxCount} boxes visible",
                            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
                        )
                    }
                }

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
                                text = if (sessionStatus.isOverlayVisible) {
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
                                    imageVector = if (sessionStatus.isSelecting) {
                                        Icons.Default.Pause
                                    } else {
                                        Icons.Default.PlayArrow
                                    },
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (sessionStatus.isSelecting) {
                                        stringResource(R.string.btn_pause_selecting)
                                    } else {
                                        stringResource(R.string.btn_start_selecting)
                                    },
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onPreviewTargets,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("preview_targets_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.MyLocation,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.btn_preview_boxes))
                        }

                        if (sessionStatus.selectedInSession > 0) {
                            OutlinedButton(
                                onClick = onResetSession,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("reset_session_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.btn_reset_session))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CompactToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                checkedTrackColor = MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.testTag(testTag)
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DiagnosticsCard(diagnostics: ScanDiagnostics) {
    SectionCard(
        title = stringResource(R.string.section_diagnostics),
        icon = Icons.Outlined.Analytics
    ) {
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = diagnostics.summary.ifBlank { "Run Preview or Start to inspect the screen." },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
            )
        }

        Spacer(modifier = Modifier.height(10.dp))

        val totalSkipped = diagnostics.skippedAlreadyInTargetState + diagnostics.skippedExcluded
        val gridListLabel = buildString {
            append("${diagnostics.gridTilesFound}G / ${diagnostics.listRowsFound}L")
            if (diagnostics.detectedColumns > 0) {
                append(" (${diagnostics.detectedColumns}c)")
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DiagnosticStatPill(label = "Scanned", value = diagnostics.totalNodesScanned.toString())
            DiagnosticStatPill(label = "Native", value = diagnostics.nativeCheckboxesFound.toString())
            DiagnosticStatPill(label = "Custom", value = diagnostics.customBoxesFound.toString())
            DiagnosticStatPill(label = "Visual", value = diagnostics.visualBoxesFound.toString())
            DiagnosticStatPill(label = "Grid/List", value = gridListLabel)
            DiagnosticStatPill(label = "Skipped", value = totalSkipped.toString())
            if (diagnostics.lastScrollShiftPx > 0) {
                DiagnosticStatPill(label = "Shift", value = "${diagnostics.lastScrollShiftPx}px")
            }
            if (diagnostics.scrollMethod.isNotBlank()) {
                DiagnosticStatPill(label = "Scroll", value = diagnostics.scrollMethod)
            }
            DiagnosticStatPill(
                label = "Strategy",
                value = diagnostics.usedStrategy.ifBlank { "—" }
            )
        }
    }
}

@Composable
private fun DiagnosticStatPill(
    label: String,
    value: String
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun CompactBadge(
    text: String,
    containerColor: Color,
    contentColor: Color
) {
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(50)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
private fun ModeOptionTile(
    title: String,
    description: String,
    icon: ImageVector,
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
    icon: ImageVector,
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
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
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
                    text = "Enter the number of boxes to process before pausing (0 = Unlimited).",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CreateProfileDialog(
    defaultPackageHint: String,
    onDismiss: () -> Unit,
    onCreate: (
        name: String,
        packageHint: String,
        strategy: DetectionStrategy,
        columns: Int,
        anchor: TapAnchor
    ) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var packageHint by remember { mutableStateOf(defaultPackageHint) }
    var strategy by remember { mutableStateOf(DetectionStrategy.SMART_AUTO) }
    var columns by remember { mutableIntStateOf(0) }
    var anchor by remember { mutableStateOf(TapAnchor.AUTO) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Custom Profile") },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(28) },
                    label = { Text("Profile Name") },
                    placeholder = { Text("e.g. Drive 2-Col") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_profile_name_input")
                )

                OutlinedTextField(
                    value = packageHint,
                    onValueChange = { packageHint = it.trim().take(80) },
                    label = { Text("Package Hint (optional)") },
                    placeholder = { Text("e.g. com.google.android.apps.photos") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_profile_package_input")
                )

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Detection Strategy",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        DetectionStrategy.entries.forEach { option ->
                            FilterChip(
                                selected = strategy == option,
                                onClick = { strategy = option },
                                label = {
                                    Text(
                                        text = option.label,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            )
                        }
                    }
                    Text(
                        text = strategy.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Columns (0 = Auto)",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        (0..5).forEach { col ->
                            FilterChip(
                                selected = columns == col,
                                onClick = { columns = col },
                                label = {
                                    Text(
                                        text = if (col == 0) "Auto" else "$col",
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            )
                        }
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Tap Anchor",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        TapAnchor.entries.forEach { option ->
                            FilterChip(
                                selected = anchor == option,
                                onClick = { anchor = option },
                                label = {
                                    Text(
                                        text = option.shortLabel,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onCreate(
                        name.ifBlank { "Custom Profile" },
                        packageHint,
                        strategy,
                        columns,
                        anchor
                    )
                },
                modifier = Modifier.testTag("create_profile_save_button")
            ) {
                Text("Save Profile")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}

private fun shortAppName(packageName: String): String {
    val clean = packageName.trim()
    if (clean.isEmpty()) return ""
    val known = mapOf(
        "com.instagram.android" to "Instagram",
        "com.google.android.apps.photos" to "Photos",
        "com.google.android.gm" to "Gmail",
        "com.google.android.apps.docs" to "Drive",
        "com.google.android.apps.nbu.files" to "Files",
        "com.whatsapp" to "WhatsApp",
        "org.telegram.messenger" to "Telegram",
        "com.zhiliaoapp.musically" to "TikTok",
        "com.google.android.youtube" to "YouTube"
    )
    known[clean.lowercase()]?.let { return it }
    val ignored = setOf("com", "org", "net", "io", "app", "apps", "android", "mobile", "client")
    val segment = clean.split('.')
        .lastOrNull { it.isNotBlank() && it.lowercase() !in ignored }
        ?: clean.substringAfterLast('.')
    return segment.replaceFirstChar { it.uppercase() }
}
