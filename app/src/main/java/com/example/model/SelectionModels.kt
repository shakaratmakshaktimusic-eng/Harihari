package com.example.model

enum class ScrollMode(val label: String, val shortLabel: String) {
    AUTO_SCROLL("Auto-Scroll", "Auto"),
    FOLLOW_SCROLL("As You Scroll", "Manual")
}

enum class DetectionStrategy(val label: String, val description: String) {
    GRID_TILES(
        "Media Grid",
        "Finds uniform grid cards (Watch History, Reels, Photos)."
    ),
    LIST_ROWS(
        "List Items",
        "Finds repeated rows in activity lists, emails, or playlists."
    ),
    CHECKBOXES_ONLY(
        "Checkboxes",
        "Only taps native Android checkboxes."
    ),
    SMART_AUTO(
        "Auto-Detect",
        "Automatically picks checkboxes, grid tiles, or list rows."
    )
}

enum class TapAnchor(val label: String, val shortLabel: String) {
    BOTTOM_RIGHT("Bottom-Right Box", "Bottom-Right"),
    TOP_RIGHT("Top-Right Circle", "Top-Right"),
    CENTER("Item Center", "Center"),
    RIGHT_EDGE("Right Edge Box", "Right Edge"),
    LEFT_EDGE("Left Edge Box", "Left Edge")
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
    val tapDelayMs: Long = 180L,
    val scrollSettleMs: Long = 520L,
    val showTapIndicators: Boolean = true,
    val activeProfileId: String = "ig_watch_history"
)

data class SessionStatus(
    val isServiceConnected: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val isSelecting: Boolean = false,
    val selectedInSession: Int = 0,
    val totalLifetimeSelected: Long = 0L,
    val activePackageName: String = "",
    val statusMessage: String = "Ready"
)

object BuiltInProfiles {
    val defaults: List<PlatformProfile> = listOf(
        PlatformProfile(
            id = "ig_watch_history",
            name = "Instagram Watch History",
            subtitle = "3-column grid • Bottom-right checkboxes",
            packageHint = "com.instagram.android",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 3,
            tapAnchor = TapAnchor.BOTTOM_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFFFF5A36
        ),
        PlatformProfile(
            id = "ig_reels_grid",
            name = "Instagram Reels & Posts",
            subtitle = "3-column grid • Top-right selection circles",
            packageHint = "com.instagram.android",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 3,
            tapAnchor = TapAnchor.TOP_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFFE1306C
        ),
        PlatformProfile(
            id = "photos_grid",
            name = "Photos & Gallery (4-Col)",
            subtitle = "4-column photo grid • Top-right circles",
            packageHint = "com.google.android.apps.photos",
            strategy = DetectionStrategy.GRID_TILES,
            columns = 4,
            tapAnchor = TapAnchor.TOP_RIGHT,
            isBuiltIn = true,
            accentColorHex = 0xFF3B82F6
        ),
        PlatformProfile(
            id = "list_items",
            name = "Lists, Emails & Playlists",
            subtitle = "Vertical list rows & native checkboxes",
            packageHint = "",
            strategy = DetectionStrategy.LIST_ROWS,
            columns = 1,
            tapAnchor = TapAnchor.RIGHT_EDGE,
            isBuiltIn = true,
            accentColorHex = 0xFFF59E0B
        ),
        PlatformProfile(
            id = "universal_smart",
            name = "Any App (Auto-Detect)",
            subtitle = "Smart detection across grids & lists",
            packageHint = "",
            strategy = DetectionStrategy.SMART_AUTO,
            columns = 3,
            tapAnchor = TapAnchor.CENTER,
            isBuiltIn = true,
            accentColorHex = 0xFF10B981
        )
    )
}
