package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.SandboxHistoryItem
import com.example.ui.SandboxReelItem
import com.example.ui.theme.EmeraldMint
import kotlinx.coroutines.delay

private data class SandboxPhotoItem(
    val id: Int,
    val label: String,
    val paletteIndex: Int,
    val isSelected: Boolean = false
)

private data class SandboxCheckboxItem(
    val id: Int,
    val title: String,
    val subtitle: String,
    val isChecked: Boolean = false
)

@Composable
fun SandboxScreen(
    reels: List<SandboxReelItem>,
    history: List<SandboxHistoryItem>,
    targetCount: Int,
    isServiceEnabled: Boolean,
    isDemoSweeping: Boolean,
    onToggleReel: (Int) -> Unit,
    onToggleHistory: (Int) -> Unit,
    onClearSelections: () -> Unit,
    onToggleDemoSweep: (isReelsTab: Boolean, visibleRange: IntRange) -> Unit,
    onLaunchOverlay: () -> Unit,
    modifier: Modifier = Modifier
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var activeFilterChip by remember { mutableIntStateOf(0) }
    var showTestPopup by remember { mutableStateOf(false) }
    var isLocalSweeping by remember { mutableStateOf(false) }

    val reelsGridState = rememberLazyGridState()
    val photosGridState = rememberLazyGridState()
    val checkboxListState = rememberLazyListState()
    val historyListState = rememberLazyListState()

    var photos by remember {
        mutableStateOf(
            List(28) { idx ->
                val day = (26 - (idx / 4)).coerceAtLeast(1)
                SandboxPhotoItem(
                    id = idx + 1,
                    label = "Dec $day • #${idx + 1}",
                    paletteIndex = idx % 6,
                    isSelected = false
                )
            }
        )
    }

    var checkboxItems by remember {
        val sampleTitles = listOf(
            "Saved audio clips" to "3.2 MB • Yesterday",
            "Draft reel project" to "14.8 MB • 2 days ago",
            "Cached story stickers" to "1.9 MB • 3 days ago",
            "Downloaded tutorial" to "28.4 MB • 4 days ago",
            "Search history entry" to "Activity log • 5 days ago",
            "Muted account update" to "Feed preference • 6 days ago",
            "Archived live replay" to "42.0 MB • 1 week ago",
            "Old comment mention" to "Notification • 1 week ago",
            "Temporary export copy" to "9.5 MB • 2 weeks ago",
            "Expired promo message" to "Inbox thread • 2 weeks ago",
            "Shared playlist item" to "Media link • 2 weeks ago",
            "Duplicate screenshot" to "4.1 MB • 3 weeks ago",
            "Watch later reminder" to "Queue item • 3 weeks ago",
            "Voice memo backup" to "6.7 MB • 1 month ago",
            "Unused filter preset" to "Editor asset • 1 month ago",
            "Old group poll notice" to "Chat alert • 1 month ago",
            "Completed task note" to "Checklist • 1 month ago",
            "Auto-tagged photo" to "Gallery item • 2 months ago",
            "Backup status report" to "System log • 2 months ago",
            "Seasonal theme pack" to "11.3 MB • 2 months ago"
        )
        mutableStateOf(
            sampleTitles.mapIndexed { idx, (title, subtitle) ->
                SandboxCheckboxItem(
                    id = idx + 1,
                    title = title,
                    subtitle = subtitle,
                    isChecked = false
                )
            }
        )
    }

    val visibleReelRange by remember {
        derivedStateOf {
            val visibleIds = reelsGridState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                reels.getOrNull(info.index)?.id
            }
            if (visibleIds.isEmpty()) 1..9 else visibleIds.min()..visibleIds.max()
        }
    }

    val visiblePhotoRange by remember {
        derivedStateOf {
            val visibleIds = photosGridState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                photos.getOrNull(info.index)?.id
            }
            if (visibleIds.isEmpty()) 1..16 else visibleIds.min()..visibleIds.max()
        }
    }

    val visibleCheckboxRange by remember {
        derivedStateOf {
            val visibleIds = checkboxListState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                checkboxItems.getOrNull(info.index)?.id
            }
            if (visibleIds.isEmpty()) 1..8 else visibleIds.min()..visibleIds.max()
        }
    }

    val visibleHistoryRange by remember {
        derivedStateOf {
            val visibleIds = historyListState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                history.getOrNull(info.index)?.id
            }
            if (visibleIds.isEmpty()) 1..8 else visibleIds.min()..visibleIds.max()
        }
    }

    val selectedCount = when (selectedTab) {
        0 -> reels.count { it.isSelected }
        1 -> photos.count { it.isSelected }
        2 -> checkboxItems.count { it.isChecked }
        else -> history.count { it.isSelected }
    }

    val isSweepActive = if (selectedTab == 0 || selectedTab == 3) isDemoSweeping else isLocalSweeping

    LaunchedEffect(selectedTab) {
        isLocalSweeping = false
    }

    LaunchedEffect(isLocalSweeping, selectedTab) {
        if (!isLocalSweeping) return@LaunchedEffect
        val limit = if (targetCount <= 0) Int.MAX_VALUE else targetCount
        when (selectedTab) {
            1 -> {
                val range = visiblePhotoRange
                val ids = photos.filter { it.id in range && !it.isSelected }.map { it.id }
                for (id in ids) {
                    if (!isLocalSweeping || photos.count { it.isSelected } >= limit) break
                    photos = photos.map { if (it.id == id) it.copy(isSelected = true) else it }
                    delay(140L)
                }
            }

            2 -> {
                val range = visibleCheckboxRange
                val ids = checkboxItems.filter { it.id in range && !it.isChecked }.map { it.id }
                for (id in ids) {
                    if (!isLocalSweeping || checkboxItems.count { it.isChecked } >= limit) break
                    checkboxItems = checkboxItems.map { if (it.id == id) it.copy(isChecked = true) else it }
                    delay(160L)
                }
            }
        }
        isLocalSweeping = false
    }

    val clearAllPracticeSelections: () -> Unit = {
        isLocalSweeping = false
        onClearSelections()
        photos = photos.map { it.copy(isSelected = false) }
        checkboxItems = checkboxItems.map { it.copy(isChecked = false) }
    }

    val clearCurrentTabSelections: () -> Unit = {
        when (selectedTab) {
            1 -> photos = photos.map { it.copy(isSelected = false) }
            2 -> checkboxItems = checkboxItems.map { it.copy(isChecked = false) }
            else -> onClearSelections()
        }
    }

    if (showTestPopup) {
        AlertDialog(
            onDismissRequest = { showTestPopup = false },
            title = { Text("Remove selected items?") },
            text = {
                Text(
                    "Practice confirmation dialog to verify that TapSweep pauses automatically " +
                        "when a real modal popup appears."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        clearCurrentTabSelections()
                        showTestPopup = false
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error
                    )
                ) {
                    Text("Remove")
                }
            },
            dismissButton = {
                TextButton(onClick = { showTestPopup = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 640.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.sandbox_header),
                            style = MaterialTheme.typography.headlineMedium
                        )
                        Text(
                            text = stringResource(R.string.sandbox_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Surface(
                        color = if (selectedCount > 0) {
                            EmeraldMint.copy(alpha = 0.18f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHigh
                        },
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        val limitStr = if (targetCount <= 0) "∞" else "$targetCount"
                        Text(
                            text = "$selectedCount / $limitStr",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selectedCount > 0) EmeraldMint else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .testTag("sandbox_selected_counter")
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Button(
                        onClick = {
                            when (selectedTab) {
                                0 -> onToggleDemoSweep(true, visibleReelRange)
                                3 -> onToggleDemoSweep(false, visibleHistoryRange)
                                else -> isLocalSweeping = !isLocalSweeping
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isSweepActive) EmeraldMint else MaterialTheme.colorScheme.primary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sandbox_demo_sweep_btn")
                    ) {
                        Icon(
                            imageVector = if (isSweepActive) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (isSweepActive) "Stop" else stringResource(R.string.btn_simulate_sweep),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    TextButton(
                        onClick = { showTestPopup = true },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        modifier = Modifier.testTag("sandbox_test_popup_btn")
                    ) {
                        Text(
                            text = "Test Popup",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1
                        )
                    }

                    if (isServiceEnabled) {
                        FilledTonalButton(
                            onClick = onLaunchOverlay,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                            modifier = Modifier.testTag("sandbox_launch_hud_btn")
                        ) {
                            Text(
                                text = "Bar",
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1
                            )
                        }
                    }

                    OutlinedButton(
                        onClick = clearAllPracticeSelections,
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier
                            .size(40.dp)
                            .testTag("sandbox_clear_btn")
                    ) {
                        Icon(
                            imageVector = Icons.Default.ClearAll,
                            contentDescription = "Clear",
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            SecondaryScrollableTabRow(
                selectedTabIndex = selectedTab,
                edgePadding = 12.dp
            ) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text("3-Col Grid", maxLines = 1) },
                    modifier = Modifier.testTag("sandbox_tab_reels")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text("4-Col Photos", maxLines = 1) },
                    modifier = Modifier.testTag("sandbox_tab_photos")
                )
                Tab(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    text = { Text("Checkboxes", maxLines = 1) },
                    modifier = Modifier.testTag("sandbox_tab_checkboxes")
                )
                Tab(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    text = { Text("Activity List", maxLines = 1) },
                    modifier = Modifier.testTag("sandbox_tab_history")
                )
            }

            when (selectedTab) {
                0 -> {
                    val filterLabels = remember { listOf("Newest to oldest", "All dates", "Sort by") }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp)
                            .testTag("sandbox_filter_chips"),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        filterLabels.forEachIndexed { index, label ->
                            val isActive = activeFilterChip == index
                            Surface(
                                color = if (isActive) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.surfaceContainerHigh
                                },
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    width = 1.dp,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    }
                                ),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { activeFilterChip = index }
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isActive) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                )
                            }
                        }
                    }

                    LazyVerticalGrid(
                        state = reelsGridState,
                        columns = GridCells.Fixed(3),
                        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("sandbox_reels_grid")
                    ) {
                        items(reels, key = { it.id }) { reel ->
                            ReelGridTile(
                                reel = reel,
                                onClick = { onToggleReel(reel.id) }
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = selectedCount > 0,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            tonalElevation = 4.dp,
                            shadowElevation = 6.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("sandbox_remove_bar")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Button(
                                    onClick = { showTestPopup = true },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    ),
                                    shape = RoundedCornerShape(12.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.DeleteOutline,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        text = "Remove ($selectedCount)",
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                }

                1 -> {
                    LazyVerticalGrid(
                        state = photosGridState,
                        columns = GridCells.Fixed(4),
                        contentPadding = PaddingValues(8.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("sandbox_photos_grid")
                    ) {
                        items(photos, key = { it.id }) { photo ->
                            PhotoGridTile(
                                photo = photo,
                                onClick = {
                                    photos = photos.map {
                                        if (it.id == photo.id) it.copy(isSelected = !it.isSelected) else it
                                    }
                                }
                            )
                        }
                    }
                }

                2 -> {
                    LazyColumn(
                        state = checkboxListState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("sandbox_checkbox_list")
                    ) {
                        items(checkboxItems, key = { it.id }) { item ->
                            NativeCheckboxRow(
                                item = item,
                                onToggle = {
                                    checkboxItems = checkboxItems.map {
                                        if (it.id == item.id) it.copy(isChecked = !it.isChecked) else it
                                    }
                                }
                            )
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        state = historyListState,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .testTag("sandbox_history_list")
                    ) {
                        items(history, key = { it.id }) { item ->
                            HistoryListRow(
                                item = item,
                                onClick = { onToggleHistory(item.id) }
                            )
                        }
                    }
                }
            }
        }
    }
}

private val SandboxGradients = listOf(
    listOf(Color(0xFF2B1E3E), Color(0xFFFF5A36)),
    listOf(Color(0xFF102A43), Color(0xFF3B82F6)),
    listOf(Color(0xFF12352C), Color(0xFF10B981)),
    listOf(Color(0xFF3B1B2E), Color(0xFFEC4899)),
    listOf(Color(0xFF2D2514), Color(0xFFF59E0B)),
    listOf(Color(0xFF1E2235), Color(0xFF6366F1))
)

@Composable
private fun ReelGridTile(
    reel: SandboxReelItem,
    onClick: () -> Unit
) {
    val colors = SandboxGradients[reel.paletteIndex % SandboxGradients.size]

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(9f / 14f)
            .clip(RoundedCornerShape(8.dp))
            .background(Brush.linearGradient(colors))
            .then(
                if (reel.isSelected) {
                    Modifier.border(2.dp, Color.White, RoundedCornerShape(8.dp))
                } else {
                    Modifier
                }
            )
            .semantics {
                selected = reel.isSelected
                stateDescription = if (reel.isSelected) "Selected" else "Not selected"
                contentDescription = "Reel ${reel.title}"
            }
            .clickable(onClick = onClick)
            .testTag("sandbox_reel_tile_${reel.id}")
    ) {
        if (reel.isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.25f))
            )
        }

        // Bottom info
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(listOf(Color.Transparent, Color(0xBB0A0C12)))
                )
                .padding(start = 6.dp, end = 34.dp, bottom = 6.dp, top = 12.dp)
        ) {
            Text(
                text = reel.title,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = reel.views,
                style = MaterialTheme.typography.labelSmall,
                color = Color(0xFFCBD5E1),
                maxLines = 1
            )
        }

        // Bottom-right selection square (matches Instagram Watch History!)
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(8.dp)
                .size(22.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(if (reel.isSelected) Color.White else Color.Black.copy(alpha = 0.35f))
                .border(1.5.dp, Color.White, RoundedCornerShape(5.dp)),
            contentAlignment = Alignment.Center
        ) {
            if (reel.isSelected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = Color(0xFF141824),
                    modifier = Modifier.size(15.dp)
                )
            }
        }
    }
}

@Composable
private fun PhotoGridTile(
    photo: SandboxPhotoItem,
    onClick: () -> Unit
) {
    val colors = SandboxGradients[photo.paletteIndex % SandboxGradients.size]

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .clip(RoundedCornerShape(6.dp))
            .background(Brush.linearGradient(colors))
            .then(
                if (photo.isSelected) {
                    Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp))
                } else {
                    Modifier
                }
            )
            .semantics {
                selected = photo.isSelected
                stateDescription = if (photo.isSelected) "Selected" else "Not selected"
                contentDescription = "Photo ${photo.label}"
            }
            .clickable(onClick = onClick)
            .testTag("sandbox_photo_tile_${photo.id}")
    ) {
        if (photo.isSelected) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.28f))
            )
        }

        Icon(
            imageVector = Icons.Default.Photo,
            contentDescription = null,
            tint = Color.White.copy(alpha = 0.45f),
            modifier = Modifier
                .align(Alignment.Center)
                .size(22.dp)
        )

        Text(
            text = "#${photo.id}",
            style = MaterialTheme.typography.labelSmall,
            color = Color.White.copy(alpha = 0.9f),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(5.dp)
        )

        // Top-right selection circle (matches Photos 4-col grid!)
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(5.dp)
                .size(20.dp)
                .clip(CircleShape)
                .background(if (photo.isSelected) EmeraldMint else Color.Black.copy(alpha = 0.35f))
                .border(1.5.dp, Color.White, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (photo.isSelected) {
                Icon(
                    imageVector = Icons.Default.Check,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(13.dp)
                )
            }
        }
    }
}

@Composable
private fun NativeCheckboxRow(
    item: SandboxCheckboxItem,
    onToggle: () -> Unit
) {
    val bgColor by animateColorAsState(
        targetValue = if (item.isChecked) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        label = "checkboxRowBg"
    )

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (item.isChecked) EmeraldMint else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onToggle)
            .testTag("sandbox_checkbox_row_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = item.isChecked,
                onCheckedChange = { onToggle() }
            )
            Spacer(modifier = Modifier.width(6.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun HistoryListRow(
    item: SandboxHistoryItem,
    onClick: () -> Unit
) {
    val bgColor by animateColorAsState(
        targetValue = if (item.isSelected) {
            MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surface
        },
        label = "historyRowBg"
    )

    Surface(
        color = bgColor,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            width = 1.dp,
            color = if (item.isSelected) EmeraldMint else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .semantics {
                selected = item.isSelected
                stateDescription = if (item.isSelected) "Selected" else "Not selected"
                contentDescription = "${item.creator} ${item.caption}"
            }
            .clickable(onClick = onClick)
            .testTag("sandbox_history_row_${item.id}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.Default.VideoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }

            Spacer(modifier = Modifier.width(12.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.creator,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = item.caption,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${item.watchedAgo} • ${item.duration}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.width(10.dp))

            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .background(if (item.isSelected) EmeraldMint else Color.Transparent)
                    .border(
                        width = 2.dp,
                        color = if (item.isSelected) EmeraldMint else MaterialTheme.colorScheme.outline,
                        shape = CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (item.isSelected) {
                    Icon(
                        imageVector = Icons.Default.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}
