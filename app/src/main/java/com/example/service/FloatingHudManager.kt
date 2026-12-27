package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.model.AutomationConfig
import com.example.model.ScrollMode
import com.example.model.SelectionMode
import com.example.model.SessionStatus
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

enum class PreviewSourceKind { ACCESSIBILITY, VISUAL, FALLBACK }

data class PreviewTarget(
    val boxBounds: Rect,
    val tapX: Float,
    val tapY: Float,
    val index: Int,
    val label: String,
    val sourceKind: PreviewSourceKind = PreviewSourceKind.ACCESSIBILITY
)

class FloatingHudManager(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onTogglePlayPause: () -> Unit,
    private val onToggleMode: () -> Unit,
    private val onToggleSelectionMode: () -> Unit,
    private val onCycleTarget: () -> Unit,
    private val onCycleProfile: () -> Unit,
    private val onPreviewTargets: () -> Unit,
    private val onCloseOverlay: () -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density

    private var hudRoot: FrameLayout? = null
    private var hudLayoutParams: WindowManager.LayoutParams? = null
    private var isCollapsed = false

    private var expandedPanel: LinearLayout? = null
    private var collapsedPill: LinearLayout? = null

    private var countChipView: TextView? = null
    private var statusHintView: TextView? = null
    private var profileBadgeView: TextView? = null
    private var statusDotView: View? = null
    private var playPauseBtn: TextView? = null
    private var modeChipBtn: TextView? = null
    private var actionChipBtn: TextView? = null
    private var collapsedCountView: TextView? = null
    private var collapsedPlayBtn: TextView? = null

    private var tapIndicatorView: View? = null
    private var tapIndicatorParams: WindowManager.LayoutParams? = null
    private val hideIndicatorRunnable = Runnable {
        tapIndicatorView?.visibility = View.GONE
    }

    private var previewOverlayView: TargetPreviewOverlayView? = null
    private val clearPreviewRunnable = Runnable { clearPreviewOverlay() }

    private fun dp(value: Float): Int = (value * density).toInt()

    fun isAttached(): Boolean = hudRoot != null

    @SuppressLint("ClickableViewAccessibility")
    fun show(status: SessionStatus, config: AutomationConfig) {
        if (hudRoot != null) {
            update(status, config)
            return
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12f)
            y = dp(88f)
        }

        val container = FrameLayout(context)
        val expanded = buildExpandedPanel(container, params)
        val collapsed = buildCollapsedPill(container, params)
        collapsed.visibility = View.GONE

        container.addView(expanded)
        container.addView(collapsed)

        hudRoot = container
        hudLayoutParams = params
        expandedPanel = expanded
        collapsedPill = collapsed

        runCatching {
            windowManager.addView(container, params)
            setupTapIndicator()
            update(status, config)
        }
    }

    fun hide() {
        mainHandler.removeCallbacks(hideIndicatorRunnable)
        mainHandler.removeCallbacks(clearPreviewRunnable)
        clearPreviewOverlay()

        tapIndicatorView?.let { runCatching { windowManager.removeView(it) } }
        tapIndicatorView = null
        tapIndicatorParams = null

        hudRoot?.let { runCatching { windowManager.removeView(it) } }
        hudRoot = null
        hudLayoutParams = null
        expandedPanel = null
        collapsedPill = null
    }

    fun getOverlayScreenRect(): Rect? {
        val view = hudRoot ?: return null
        val params = hudLayoutParams ?: return null
        if (view.width == 0 || view.height == 0) return null
        return Rect(
            params.x,
            params.y,
            params.x + view.width,
            params.y + view.height
        )
    }

    fun flashTapIndicator(x: Float, y: Float, isEmerald: Boolean) {
        mainHandler.post {
            val indicator = tapIndicatorView ?: return@post
            val params = tapIndicatorParams ?: return@post
            val size = dp(34f)
            params.x = (x - size / 2f).toInt()
            params.y = (y - size / 2f).toInt()

            val ringColor = if (isEmerald) Color.parseColor("#10B981") else Color.parseColor("#FF5A36")
            indicator.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(65, Color.red(ringColor), Color.green(ringColor), Color.blue(ringColor)))
                setStroke(dp(2.5f), ringColor)
            }
            indicator.visibility = View.VISIBLE
            runCatching { windowManager.updateViewLayout(indicator, params) }

            mainHandler.removeCallbacks(hideIndicatorRunnable)
            mainHandler.postDelayed(hideIndicatorRunnable, 220L)
        }
    }

    fun showPreviewTargets(targets: List<PreviewTarget>, isDeselectMode: Boolean = false) {
        mainHandler.post {
            clearPreviewOverlay()
            if (targets.isEmpty()) return@post

            val dm = context.resources.displayMetrics
            val overlay = TargetPreviewOverlayView(
                context = context,
                targets = targets.take(40),
                isDeselectMode = isDeselectMode,
                density = density
            )
            val lp = WindowManager.LayoutParams(
                dm.widthPixels,
                dm.heightPixels,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = 0
                y = 0
            }
            runCatching {
                windowManager.addView(overlay, lp)
                previewOverlayView = overlay
            }
            mainHandler.removeCallbacks(clearPreviewRunnable)
            mainHandler.postDelayed(clearPreviewRunnable, 2400L)
        }
    }

    private fun clearPreviewOverlay() {
        previewOverlayView?.let { v -> runCatching { windowManager.removeView(v) } }
        previewOverlayView = null
    }

    fun update(status: SessionStatus, config: AutomationConfig) {
        mainHandler.post {
            val targetStr = if (config.targetCount <= 0) "∞" else config.targetCount.toString()
            countChipView?.text = "${status.selectedInSession} / $targetStr"
            collapsedCountView?.text = "${status.selectedInSession}"
            statusHintView?.text = status.statusMessage

            val profileLabel = status.matchedProfileName.ifBlank { "Auto" }
            profileBadgeView?.text = profileLabel.take(14)

            val dotColor = if (status.isSelecting) {
                Color.parseColor("#10B981")
            } else {
                Color.parseColor("#FF5A36")
            }
            (statusDotView?.background as? GradientDrawable)?.setColor(dotColor)

            playPauseBtn?.apply {
                text = if (status.isSelecting) "Pause" else "Start"
                background = pillDrawable(
                    fillColor = if (status.isSelecting) Color.parseColor("#10B981") else Color.parseColor("#FF5A36"),
                    radiusDp = 16f
                )
            }

            collapsedPlayBtn?.apply {
                text = if (status.isSelecting) "⏸" else "▶"
                background = pillDrawable(
                    fillColor = if (status.isSelecting) Color.parseColor("#10B981") else Color.parseColor("#FF5A36"),
                    radiusDp = 16f
                )
            }

            modeChipBtn?.text = config.scrollMode.shortLabel
            actionChipBtn?.apply {
                text = config.selectionMode.shortLabel
                background = pillDrawable(
                    fillColor = if (config.selectionMode == SelectionMode.DESELECT) {
                        Color.parseColor("#78350F")
                    } else {
                        Color.parseColor("#263046")
                    },
                    radiusDp = 14f
                )
            }
        }
    }

    private fun setupTapIndicator() {
        val size = dp(34f)
        val view = View(context).apply {
            visibility = View.GONE
        }
        val params = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        tapIndicatorView = view
        tapIndicatorParams = params
        runCatching { windowManager.addView(view, params) }
    }

    private fun buildExpandedPanel(
        rootContainer: FrameLayout,
        params: WindowManager.LayoutParams
    ): LinearLayout {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(20f).toFloat()
                setColor(Color.parseColor("#EE111520"))
                setStroke(dp(1.2f), Color.parseColor("#44FFFFFF"))
            }
            setPadding(dp(11f), dp(9f), dp(10f), dp(9f))
            elevation = dp(12f).toFloat()
        }

        // Row 1: Drag + Dot + Counter + Profile chip + Collapse + Close
        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val dragHandle = TextView(context).apply {
            text = "⋮⋮"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(2f), dp(2f), dp(6f), dp(2f))
        }
        attachDragTouch(dragHandle, rootContainer, params)

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FF5A36"))
            }
        }
        statusDotView = dot

        val countChip = TextView(context).apply {
            text = "0 / 50"
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            background = pillDrawable(Color.parseColor("#243047"), 12f)
            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
            setOnClickListener { onCycleTarget() }
        }
        countChipView = countChip

        val profileBadge = TextView(context).apply {
            text = "Auto"
            setTextColor(Color.parseColor("#93C5FD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            background = pillDrawable(Color.parseColor("#1E293B"), 10f)
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            maxLines = 1
            setOnClickListener { onCycleProfile() }
        }
        profileBadgeView = profileBadge

        val collapseBtn = makeMiniIconButton("−") {
            isCollapsed = true
            expandedPanel?.visibility = View.GONE
            collapsedPill?.visibility = View.VISIBLE
        }

        val closeBtn = makeMiniIconButton("✕") {
            onCloseOverlay()
        }

        topRow.addView(dragHandle)
        topRow.addView(dot, LinearLayout.LayoutParams(dp(8f), dp(8f)))
        topRow.addView(spaceView(5f))
        topRow.addView(countChip)
        topRow.addView(spaceView(5f))
        topRow.addView(profileBadge)
        topRow.addView(spaceView(4f))
        topRow.addView(collapseBtn)
        topRow.addView(closeBtn)

        // Row 2: Start/Pause + Auto/Manual + Select/Uncheck + Boxes Preview
        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }

        val startBtn = TextView(context).apply {
            text = "Start"
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            gravity = Gravity.CENTER
            background = pillDrawable(Color.parseColor("#FF5A36"), 16f)
            setPadding(dp(15f), dp(7f), dp(15f), dp(7f))
            setOnClickListener { onTogglePlayPause() }
        }
        playPauseBtn = startBtn

        val modeBtn = makeSecondaryChip("Auto") { onToggleMode() }
        modeChipBtn = modeBtn

        val actionBtn = makeSecondaryChip("Select") { onToggleSelectionMode() }
        actionChipBtn = actionBtn

        val previewBtn = makeSecondaryChip("⌖ Boxes") { onPreviewTargets() }

        actionRow.addView(startBtn)
        actionRow.addView(spaceView(5f))
        actionRow.addView(modeBtn)
        actionRow.addView(spaceView(5f))
        actionRow.addView(actionBtn)
        actionRow.addView(spaceView(5f))
        actionRow.addView(previewBtn)

        // Row 3: Live status hint
        val hintTv = TextView(context).apply {
            text = "Tap ⌖ Boxes to preview targets"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            setPadding(dp(2f), dp(6f), dp(2f), 0)
            maxLines = 1
        }
        statusHintView = hintTv

        card.addView(topRow)
        card.addView(actionRow)
        card.addView(hintTv)

        return card
    }

    private fun buildCollapsedPill(
        rootContainer: FrameLayout,
        params: WindowManager.LayoutParams
    ): LinearLayout {
        val pill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(24f).toFloat()
                setColor(Color.parseColor("#EE111520"))
                setStroke(dp(1.2f), Color.parseColor("#55FFFFFF"))
            }
            setPadding(dp(7f), dp(5f), dp(9f), dp(5f))
            elevation = dp(12f).toFloat()
        }

        val playBtn = TextView(context).apply {
            text = "▶"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.CENTER
            background = pillDrawable(Color.parseColor("#FF5A36"), 16f)
            setOnClickListener { onTogglePlayPause() }
        }
        collapsedPlayBtn = playBtn

        val countTv = TextView(context).apply {
            text = "0"
            setTextColor(Color.WHITE)
            typeface = Typeface.MONOSPACE
            setTypeface(typeface, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(8f), dp(4f), dp(6f), dp(4f))
        }
        collapsedCountView = countTv
        attachDragTouch(countTv, rootContainer, params) {
            isCollapsed = false
            collapsedPill?.visibility = View.GONE
            expandedPanel?.visibility = View.VISIBLE
        }

        pill.addView(playBtn, LinearLayout.LayoutParams(dp(30f), dp(30f)))
        pill.addView(countTv)
        return pill
    }

    private fun makeSecondaryChip(label: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = label
            setTextColor(Color.parseColor("#E2E8F0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = pillDrawable(Color.parseColor("#263046"), 14f)
            setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
            setOnClickListener { onClick() }
        }
    }

    private fun makeMiniIconButton(symbol: String, onClick: () -> Unit): TextView {
        return TextView(context).apply {
            text = symbol
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            gravity = Gravity.CENTER
            minimumWidth = dp(28f)
            minimumHeight = dp(28f)
            setPadding(dp(4f), dp(2f), dp(4f), dp(2f))
            setOnClickListener { onClick() }
        }
    }

    private fun spaceView(widthDp: Float): View =
        View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(widthDp), 1)
        }

    private fun pillDrawable(fillColor: Int, radiusDp: Float): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(fillColor)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragTouch(
        handleView: View,
        rootContainer: FrameLayout,
        params: WindowManager.LayoutParams,
        onTap: (() -> Unit)? = null
    ) {
        var initialX = 0
        var initialY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var moved = false

        handleView.setOnTouchListener { _, event ->
            val dm = context.resources.displayMetrics
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = params.x
                    initialY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (abs(dx) > 6 || abs(dy) > 6) moved = true
                    val maxX = max(0, dm.widthPixels - rootContainer.width)
                    val maxY = max(dp(24f), dm.heightPixels - rootContainer.height - dp(24f))
                    params.x = min(maxX, max(0, initialX + dx))
                    params.y = min(maxY, max(dp(24f), initialY + dy))
                    runCatching { windowManager.updateViewLayout(rootContainer, params) }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                    true
                }
                else -> false
            }
        }
    }
}

private class TargetPreviewOverlayView(
    context: Context,
    private val targets: List<PreviewTarget>,
    private val isDeselectMode: Boolean,
    private val density: Float
) : View(context) {

    private val emeraldColor = Color.parseColor("#10B981")
    private val cyanColor = Color.parseColor("#06B6D4")
    private val amberColor = Color.parseColor("#F59E0B")

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val badgeBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 10.5f * density
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = 6f * density
        val badgeRadius = 9f * density
        val dotRadius = 3.2f * density

        for (target in targets) {
            val accent = if (isDeselectMode) {
                amberColor
            } else {
                when (target.sourceKind) {
                    PreviewSourceKind.ACCESSIBILITY -> emeraldColor
                    PreviewSourceKind.VISUAL -> cyanColor
                    PreviewSourceKind.FALLBACK -> amberColor
                }
            }
            fillPaint.color = Color.argb(52, Color.red(accent), Color.green(accent), Color.blue(accent))
            strokePaint.color = accent
            badgeBgPaint.color = accent

            val r = RectF(target.boxBounds)
            canvas.drawRoundRect(r, radius, radius, fillPaint)
            canvas.drawRoundRect(r, radius, radius, strokePaint)
            canvas.drawCircle(target.tapX, target.tapY, dotRadius, dotPaint)

            val bx = r.left + badgeRadius
            val by = (r.top - badgeRadius * 0.4f).coerceAtLeast(badgeRadius + 2f)
            canvas.drawCircle(bx, by, badgeRadius, badgeBgPaint)
            val textY = by - (badgeTextPaint.descent() + badgeTextPaint.ascent()) / 2f
            canvas.drawText(target.index.toString(), bx, textY, badgeTextPaint)
        }
    }
}
