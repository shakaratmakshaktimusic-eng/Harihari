package com.example.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.SandboxHistoryItem
import com.example.ui.SandboxReelItem
import com.example.ui.theme.EmeraldMint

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
    val gridState = rememberLazyGridState()
    val listState = rememberLazyListState()

    val visibleReelRange by remember {
        derivedStateOf {
            val visibleIds = gridState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                reels.getOrNull(info.index)?.id
            }
            if (visibleIds.isEmpty()) 1..9 else visibleIds.min()..visibleIds.max()
        }
    }

    val visibleHistoryRange by remember {
        derivedStateOf {
            val visibleIds = listState.layoutInfo.visibleItemsInfo.mapNotNull { info ->
                history.getOrNull(info.index)?.id
            }
            if (visibleIds.isEmpty()) 1..8 else visibleIds.min()..visibleIds.max()
        }
    }

    val selectedCount = if (selectedTab == 0) {
        reels.count { it.isSelected }
    } else {
        history.count { it.isSelected }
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
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            onToggleDemoSweep(
                                selectedTab == 0,
                                if (selectedTab == 0) visibleReelRange else visibleHistoryRange
                            )
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isDemoSweeping) EmeraldMint else MaterialTheme.colorScheme.primary
                        ),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("sandbox_demo_sweep_btn")
                    ) {
                        Icon(
                            imageVector = if (isDemoSweeping) Icons.Default.Stop else Icons.Default.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isDemoSweeping) "Stop" else stringResource(R.string.btn_simulate_sweep),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (isServiceEnabled) {
                        FilledTonalButton(
                            onClick = onLaunchOverlay,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.testTag("sandbox_launch_hud_btn")
                        ) {
                            Text("Bar")
                        }
                    }

                    OutlinedButton(
                        onClick = onClearSelections,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.testTag("sandbox_clear_btn")
                    ) {
                        Icon(Icons.Default.ClearAll, contentDescription = "Clear", modifier = Modifier.size(18.dp))
                    }
                }
            }

            SecondaryTabRow(selectedTabIndex = selectedTab) {
                Tab(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    text = { Text(stringResource(R.string.sandbox_tab_reels)) },
                    modifier = Modifier.testTag("sandbox_tab_reels")
                )
                Tab(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    text = { Text(stringResource(R.string.sandbox_tab_activity)) },
                    modifier = Modifier.testTag("sandbox_tab_history")
                )
            }

            if (selectedTab == 0) {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Fixed(3),
                    contentPadding = PaddingValues(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("sandbox_reels_grid")
                ) {
                    items(reels, key = { it.id }) { reel ->
                        ReelGridTile(
                            reel = reel,
                            onClick = { onToggleReel(reel.id) }
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxSize()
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

@Composable
private fun ReelGridTile(
    reel: SandboxReelItem,
    onClick: () -> Unit
) {
    val gradients = remember {
        listOf(
            listOf(Color(0xFF2B1E3E), Color(0xFFFF5A36)),
            listOf(Color(0xFF102A43), Color(0xFF3B82F6)),
            listOf(Color(0xFF12352C), Color(0xFF10B981)),
            listOf(Color(0xFF3B1B2E), Color(0xFFEC4899)),
            listOf(Color(0xFF2D2514), Color(0xFFF59E0B)),
            listOf(Color(0xFF1E2235), Color(0xFF6366F1))
        )
    }
    val colors = gradients[reel.paletteIndex % gradients.size]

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
