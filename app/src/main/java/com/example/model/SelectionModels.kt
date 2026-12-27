package com.example.model

enum class ScrollMode(val label: String, val shortLabel: String) {
    AUTO_SCROLL("Auto-Scroll", "Auto"),
    FOLLOW_SCROLL("As You Scroll", "Manual")
}

enum class ScrollStepSize(val label: String, val shortLabel: String, val fraction: Float) {
    SHORT("Short (32%)", "Short", 0.32f),
    MEDIUM("Medium (42%)", "Med", 0.42f),
    TALL("Tall (55%)", "Tall", 0.55f)
}

enum class SelectionMode(val label: String, val shortLabel: String) {
    SELECT("Select Boxes", "Select"),
    DESELECT("Uncheck Boxes", "Uncheck")
}

enum class DetectionStrategy(val label: String, val description: String) {
    SMART_AUTO(
        "Auto-Detect",
        "Finds native checkboxes, custom boxes, aligned grids, and list rows automatically."
    ),
    CHECKBOXES_ONLY(
        "Boxes Only",
        "Strictly taps checkboxes, selection circles, and radio buttons — never taps plain rows."
    ),
    GRID_TILES(
        "Media Grid",
        "Finds uniform grid tiles (2–5 columns) and targets their corner selection box."
    ),
    LIST_ROWS(
        "List Items",
        "Finds repeated vertical list rows (emails, files, activity logs, playlists)."
    )
}

enum class TapAnchor(val label: String, val shortLabel: String) {
    AUTO("Auto Box", "Auto"),
    BOTTOM_RIGHT("Bottom-Right", "Bottom-R"),
    TOP_RIGHT("Top-Right", "Top-R"),
    LEFT_EDGE("Left Edge", "Left"),
    RIGHT_EDGE("Right Edge", "Right"),
    CENTER("Center", "Center")
}

data class PlatformProfile(
    val id: String,
    val name: String,
    val subtitle: String,
    val packageHint: String,
    val strategy: DetectionStrategy,
    val columns: Int,
    val tapAnchor: TapAnchor,
    val isBuiltIn: Boolean = true,
    val accentColorHex: Long = 0xFFFF5A36
)

data class AutomationConfig(
    val targetCount: Int = 50, // 0 = Unlimited
    val scrollMode: ScrollMode = ScrollMode.AUTO_SCROLL,
    val scrollStepSize: ScrollStepSize = ScrollStepSize.MEDIUM,
    val selectionMode: SelectionMode = SelectionMode.SELECT,
    val tapDelayMs: Long = 180L,
    val scrollSettleMs: Long = 520L,
    val showTapIndicators: Boolean = true,
    val strictBoxOnly: Boolean = false,
    val useVisualDetection: Boolean = true,
    val pauseOnModalDialog: Boolean = true,
    val verifyTapState: Boolean = true,
    val autoMatchProfileByApp: Boolean = true,
    val activeProfileId: String = "universal_smart"
)

data class ScanDiagnostics(
    val totalNodesScanned: Int = 0,
    val nativeCheckboxesFound: Int = 0,
    val customBoxesFound: Int = 0,
    val visualBoxesFound: Int = 0,
    val gridTilesFound: Int = 0,
    val listRowsFound: Int = 0,
    val skippedAlreadyInTargetState: Int = 0,
    val skippedExcluded: Int = 0,
    val detectedColumns: Int = 0,
    val lastScrollShiftPx: Int = 0,
    val scrollMethod: String = "",
    val usedStrategy: String = "",
    val summary: String = "Run Preview or Start to inspect the screen."
)

data class SessionStatus(
    val isServiceConnected: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val isSelecting: Boolean = false,
    val selectedInSession: Int = 0,
    val totalLifetimeSelected: Long = 0L,
    val activePackageName: String = "",
    val matchedProfileName: String = "",
    val detectedBoxCount: Int = 0,
    val statusMessage: String = "Ready",
    val diagnostics: ScanDiagnostics = ScanDiagnostics()
)

object BuiltInProfiles {
    val defaults: List<PlatformProfile> = listOf(
        PlatformProfile(
            id = "universal_smart",
            name = "Any App (Auto)",
            subtitle = "Auto-detects checkboxes, custom boxes, grids & lists across all apps",
            packageHint = "",
            strategy = DetectionStrategy.SMART_AUTO,
            columns = 0, // 0 = auto-detect column count
            tapAnchor = TapAnchor.AUTO,
            isBuiltIn = true,
            accentColorHex = 0xFF10B981
        ),
        PlatformProfile(
            id = "checkboxes_only",
            name = "Boxes Only",
            subtitle = "Strict mode — only taps native & custom checkboxes or circles",
            packageHint = "",
            strategy = DetectionStrategy.CHECKBOXES_ONLY,
            columns = 1,
            tapAnchor = TapAnchor.AUTO,
            isBuiltIn = true,
            accentColorHex = 0xFF6366F1
        ),
        PlatformProfile(
            id = "ig_watch_history",
            name = "Watch History",
            subtitle = "3-column media grid • Bottom-right selection boxes",
            packageHint = "com.instagram.android",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 3,
            tapAnchor = TapAnchor.BOTTOM_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFFFF5A36
        ),
        PlatformProfile(
            id = "ig_reels_grid",
            name = "Reels & Posts",
            subtitle = "3-column media grid • Top-right selection circles",
            packageHint = "",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 3,
            tapAnchor = TapAnchor.TOP_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFFE1306C
        ),
        PlatformProfile(
            id = "gallery_photos",
            name = "Gallery & Photos",
            subtitle = "Auto-column photo & video grid • Top-right selection circles",
            packageHint = "",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 0,
            tapAnchor = TapAnchor.TOP_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFF06B6D4
        ),
        PlatformProfile(
            id = "photos_grid",
            name = "Photos (4-Col)",
            subtitle = "4-column photo grid • Top-right selection circles",
            packageHint = "com.google.android.apps.photos",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 4,
            tapAnchor = TapAnchor.TOP_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFF3B82F6
        ),
        PlatformProfile(
            id = "list_items",
            name = "Lists & Emails",
            subtitle = "Vertical rows with left/right checkboxes or avatars",
            packageHint = "",
            strategy = DetectionStrategy.LIST_ROWS,
            columns = 1,
            tapAnchor = TapAnchor.AUTO,
            isBuiltIn = true,
            accentColorHex = 0xFFF59E0B
        ),
        PlatformProfile(
            id = "grid_2col",
            name = "2-Col Cards",
            subtitle = "2-column cards or videos • Top-right boxes",
            packageHint = "",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 2,
            tapAnchor = TapAnchor.TOP_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFF06B6D4
        )
    )
}
