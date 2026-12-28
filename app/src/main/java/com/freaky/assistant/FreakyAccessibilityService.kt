package com.freaky.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.Base64
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.coroutines.resume

data class UiElementNode(
    val index: Int,
    val label: String,
    val className: String,
    val viewId: String,
    val clickable: Boolean,
    val editable: Boolean,
    val scrollable: Boolean,
    val checkable: Boolean,
    val checked: Boolean,
    val bounds: Rect,
    val nodeInfo: AccessibilityNodeInfo
)

data class ScreenSnapshot(
    val packageName: String,
    val summary: String,
    val elements: List<UiElementNode>,
    /** Changes only when the app's own content does, not when a clock or timer ticks. */
    val signature: Int = summary.hashCode()
)

enum class ToggleAttemptStatus {
    TOGGLED,
    ALREADY_IN_DESIRED_STATE,
    TARGET_NOT_FOUND
}

data class ToggleAttemptResult(
    val status: ToggleAttemptStatus,
    val finalChecked: Boolean? = null
)

data class CapturedScreenImage(
    val base64Jpeg: String,
    val widthPx: Int,
    val heightPx: Int,
    /** 16x16 brightness grid, to tell whether a screen without readable text has changed. */
    val look: IntArray = IntArray(0),
    /** 54x117 brightness grid, fine enough to notice one digit changing on a calculator. */
    val detail: IntArray = IntArray(0)
) {
    /** True when nothing worth noticing moved. The status bar and Freaky's island don't count. */
    fun isSameAs(other: CapturedScreenImage?): Boolean {
        if (other == null || detail.isEmpty() || detail.size != other.detail.size) return false
        return (DETAIL_W * 6 until detail.size).count { kotlin.math.abs(detail[it] - other.detail[it]) > 24 } < 10
    }

    companion object {
        const val DETAIL_W = 54
        const val DETAIL_H = 117
    }

    fun looksLike(other: CapturedScreenImage?): Boolean =
        other != null && look.isNotEmpty() && look.size == other.look.size &&
            look.indices.sumOf { kotlin.math.abs(look[it] - other.look[it]) } < look.size * 3
}

/**
 * Accessibility controller enabling Freaky to inspect screens, toggle protected system switches
 * (Bluetooth, Wi-Fi, Mobile Data, Auto-Rotate, Hotspot, Airplane), perform global actions,
 * and execute multi-step UI automation across apps.
 */
class FreakyAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: FreakyAccessibilityService? = null
            private set

        fun isConnected(): Boolean = instance != null

        /** Whoever started the running task; called when Stop is tapped on the island. */
        @Volatile
        var onStopTapped: (() -> Unit)? = null

        /**
         * Android sometimes restarts the service while Device control stays on. Waits for it to come
         * back; null when it is really switched off, or doesn't return in time.
         */
        internal suspend fun awaitReturn(context: android.content.Context, timeoutMs: Long = 5_000L): FreakyAccessibilityService? {
            val until = android.os.SystemClock.uptimeMillis() + timeoutMs
            while (instance == null) {
                if (android.os.SystemClock.uptimeMillis() > until || !FreakySystemActions.isAccessibilityEnabled(context)) return null
                kotlinx.coroutines.delay(150L)
            }
            return instance
        }

        /** A finished task waits this long before the island goes, so the next one can take it over. */
        private const val HIDE_GRACE_MS = 260L
        /** Send / Don't send ignore taps this long, so a finger already on its way can't press them. */
        private const val CONFIRM_GUARD_MS = 800L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayView: android.view.ViewGroup? = null
    private var overlayStepView: TextView? = null
    private var overlayStatusView: TextView? = null
    private var overlayStopAction: (() -> Unit)? = null
    private var overlayConfirmBox: LinearLayout? = null
    private var overlayConfirmQuestion: TextView? = null
    private var overlayConfirmYes: TextView? = null
    private var overlayConfirmNo: TextView? = null
    private var overlayStopButton: TextView? = null
    private var overlayExpand: ((Boolean) -> Unit)? = null
    private var overlayTouchView: android.view.View? = null
    private var overlayStopSmall: TextView? = null
    private var overlayFinish: ((Boolean?, () -> Unit) -> Unit)? = null
    private var overlayAsking = false
    private var pendingHide: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        FreakySwitches.noteControl(this)
        FreakyPayments.controlIsOn(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Everything else is read on demand; only a payment app coming to the front matters here.
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) FreakyPayments.stepAside(this, event.packageName?.toString())
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        removeOverlayNow()
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        removeOverlayNow()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /** Small floating card that shows what Freaky is doing in another app, with a stop button. */
    fun showStatusOverlay(stepTag: String, statusText: String, onStop: (() -> Unit)? = null) {
        mainHandler.post {
            try {
                cancelPendingHide()
                if (onStop != null) overlayStopAction = onStop
                if (overlayView == null) createOverlayView()
                overlayStepView?.text = stepTag.trim()
                val newText = statusText.trim().replaceFirstChar { it.uppercase() }
                overlayStatusView?.let { tv ->
                    if (tv.text?.toString() != newText) {
                        tv.alpha = 0.35f
                        tv.text = newText
                        tv.animate().alpha(1f).setDuration(200).start()
                    }
                }
            } catch (e: Exception) {
                android.util.Log.e("FreakyOverlay", "status overlay failed", e)
            }
        }
    }

    /**
     * Expands the floating card with a question and two buttons, e.g. right before Freaky taps
     * Send in a chat. [onResult] gets true for the positive button.
     */
    fun showConfirmation(question: String, yesLabel: String, noLabel: String, onResult: (Boolean) -> Unit) {
        mainHandler.post {
            try {
                cancelPendingHide()
                if (overlayView == null) createOverlayView()
                overlayAsking = true
                overlayConfirmQuestion?.text = question
                val readyAt = android.os.SystemClock.uptimeMillis() + CONFIRM_GUARD_MS
                fun wire(button: TextView?, label: String, value: Boolean) {
                    button ?: return
                    button.text = label
                    button.animate().cancel()
                    button.alpha = 0.45f
                    button.animate().alpha(1f).setStartDelay(CONFIRM_GUARD_MS - 200L).setDuration(200L).start()
                    button.setOnClickListener {
                        if (android.os.SystemClock.uptimeMillis() < readyAt) return@setOnClickListener
                        clearConfirmation()
                        onResult(value)
                    }
                }
                wire(overlayConfirmYes, yesLabel, true)
                wire(overlayConfirmNo, noLabel, false)
                overlayStopButton?.visibility = View.GONE
                overlayConfirmBox?.visibility = View.VISIBLE
                overlayStopSmall?.visibility = View.VISIBLE
                overlayConfirmBox?.alpha = 0f
                overlayConfirmBox?.animate()?.alpha(1f)?.setDuration(180)?.start()
                overlayExpand?.invoke(true) // a question always opens the island
            } catch (_: Exception) {
            }
        }
    }

    fun clearConfirmation() {
        mainHandler.post {
            overlayAsking = false
            overlayConfirmBox?.visibility = View.GONE
            overlayStopSmall?.visibility = View.GONE
            overlayStopButton?.visibility = View.VISIBLE
        }
    }

    private fun cancelPendingHide() {
        pendingHide?.let { mainHandler.removeCallbacks(it) }
        pendingHide = null
    }

    /**
     * Ends the island: a short tick ([success] true) or red mark (false), then it shrinks into the
     * camera. If another step shows it again right away, the same island simply carries on.
     */
    fun hideStatusOverlay(success: Boolean? = null) {
        mainHandler.post {
            if (overlayView == null) return@post
            cancelPendingHide()
            val hide = Runnable {
                pendingHide = null
                val finish = overlayFinish
                val (view, touch) = detachOverlay()
                if (view == null) return@Runnable
                touch?.let { removeWindow(it) }
                if (finish != null) finish(success) { removeWindow(view) } else removeWindow(view)
            }
            pendingHide = hide
            mainHandler.postDelayed(hide, HIDE_GRACE_MS)
        }
    }

    internal fun stopFromIsland() {
        val stopTask = overlayStopAction
        val stopOwner = onStopTapped
        hideStatusOverlay(null)
        stopTask?.invoke()
        stopOwner?.invoke()
    }

    /** Really off for Android and other apps, not only inside Freaky. Only the user can switch it on again. */
    fun switchOff() {
        stopFromIsland()
        FreakyPayments.switchedOffByUser(this)
        switchOffQuietly()
    }

    /** A running task notices by itself that control is gone, and says why. */
    internal fun switchOffQuietly() {
        removeOverlayNow()
        instance = null
        disableSelf()
    }

    private fun removeWindow(view: View) {
        try {
            (getSystemService(WINDOW_SERVICE) as? WindowManager)?.removeView(view)
        } catch (_: Exception) {
        }
    }

    /** The service is going away: no time for an animation. */
    private fun removeOverlayNow() {
        mainHandler.post {
            cancelPendingHide()
            val (view, touch) = detachOverlay()
            touch?.let { removeWindow(it) }
            view?.let { removeWindow(it) }
        }
    }

    /** Forgets the current island, so a new task can never draw into one that is closing. */
    private fun detachOverlay(): Pair<View?, View?> {
        val views = Pair<View?, View?>(overlayView, overlayTouchView)
        overlayView = null
        overlayTouchView = null
        overlayStepView = null
        overlayStatusView = null
        overlayStopAction = null
        overlayConfirmBox = null
        overlayConfirmQuestion = null
        overlayConfirmYes = null
        overlayConfirmNo = null
        overlayStopButton = null
        overlayStopSmall = null
        overlayExpand = null
        overlayFinish = null
        overlayAsking = false
        return views
    }

    private fun createOverlayView() {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        fun dpf(v: Float): Float = v * density
        val screenW = resources.displayMetrics.widthPixels

        // Front camera position: the collapsed island is centred on it, like a Dynamic Island.
        var cutout: Rect? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                cutout = wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects
                    ?.firstOrNull { it.top < dp(80) && it.centerX() in (screenW / 4)..(screenW * 3 / 4) }
            } catch (_: Exception) {
            }
        }
        val holeW = cutout?.width() ?: 0
        val statusBar = resources.getIdentifier("status_bar_height", "dimen", "android")
            .takeIf { it > 0 }?.let { resources.getDimensionPixelSize(it) } ?: dp(28)
        // Some phones report the camera area from the top edge of the screen down; the round
        // camera itself is then the bottom part of it.
        val centerY = cutout?.let { if (it.height() > it.width()) it.bottom - it.width() / 2 else it.centerY() } ?: (statusBar / 2)
        // Same size as the phone's own island: room for the orb on one side of the camera and the
        // time on the other, while the clock and network icons stay visible.
        val pillH = maxOf(dp(37), minOf(cutout?.height() ?: 0, holeW) + dp(6))
        val pillSide = dp(64)
        val pillW = holeW + pillSide * 2
        val cardW = screenW - dp(32)
        val white = Color.WHITE
        val muted = Color.parseColor("#9AA4BF")

        fun logoView(sizeDp: Int) = FreakyLogoView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
        }

        val root = android.widget.FrameLayout(this)

        // ---------- Collapsed pill: [logo]  (camera)  [0:24] - the card, shrunk ----------
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.BLACK, Color.BLACK, Color.parseColor("#14244A"))
            ).apply { cornerRadius = pillH / 2f }
        }
        val pillLogo = logoView(23)
        pill.addView(android.widget.FrameLayout(this).apply {
            setPadding(dp(9), 0, 0, 0)
            addView(pillLogo, android.widget.FrameLayout.LayoutParams(dp(23), dp(23), Gravity.CENTER_VERTICAL or Gravity.START))
        }, LinearLayout.LayoutParams(pillSide, LinearLayout.LayoutParams.MATCH_PARENT))
        pill.addView(View(this), LinearLayout.LayoutParams(holeW, 1))
        val pillText = TextView(this).apply {
            text = "0:00"
            setTextColor(white)
            // dp, not sp: a large system font must not push the time under the camera.
            setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            fontFeatureSettings = "tnum"
            isSingleLine = true
            gravity = Gravity.CENTER_VERTICAL or Gravity.END
            setPadding(0, 0, dp(13), 0)
        }
        pill.addView(pillText, LinearLayout.LayoutParams(pillSide, LinearLayout.LayoutParams.MATCH_PARENT))
        // One fixed-size window holds everything; only the black shape inside it animates.
        val pillYAbs = (centerY - pillH / 2).coerceAtLeast(0)
        val winY = minOf(dp(6), pillYAbs)
        val pillTop = pillYAbs - winY
        val cardTop = dp(6) - winY
        val shapeRect = android.graphics.RectF()
        var shapeRadius = pillH / 2f
        val shapePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val shapeView = object : android.view.View(this) {
            override fun onDraw(canvas: android.graphics.Canvas) {
                if (!shapeRect.isEmpty) canvas.drawRoundRect(shapeRect, shapeRadius, shapeRadius, shapePaint)
            }
        }
        root.addView(shapeView, android.widget.FrameLayout.LayoutParams(-1, -1))
        root.addView(pill, android.widget.FrameLayout.LayoutParams(pillW, pillH).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            topMargin = pillTop
        })

        // ---------- Expanded card ----------
        var onSwipeUp: () -> Unit = {}
        val card = object : LinearLayout(this) {
            private var downY = 0f
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> downY = ev.rawY
                    MotionEvent.ACTION_UP -> if (downY - ev.rawY > dp(36)) {
                        onSwipeUp()
                        return true
                    }
                }
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            visibility = android.view.View.GONE
            setPadding(dp(18), dp(16), dp(18), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.BLACK, Color.BLACK, Color.parseColor("#14244A"))
            ).apply { cornerRadius = dpf(30f) }
        }
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(logoView(44))
        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), 0, dp(8), 0)
        }
        titles.addView(TextView(this).apply {
            text = "Freaky"
            setTextColor(white)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            typeface = Typeface.DEFAULT_BOLD
        })
        val cardStatus = TextView(this).apply {
            setTextColor(muted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        titles.addView(cardStatus)
        head.addView(titles, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val close = TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C9D0E4"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            contentDescription = "Collapse"
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#22FFFFFF")) }
        }
        head.addView(close, LinearLayout.LayoutParams(dp(28), dp(28)))
        card.addView(head)

        // Step · progress · elapsed time
        val progressRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(18), 0, 0)
        }
        val stepTv = TextView(this).apply {
            setTextColor(muted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }
        progressRow.addView(stepTv)
        val bar = ProgressSweepView(this)
        progressRow.addView(bar, LinearLayout.LayoutParams(0, dp(4), 1f).apply { marginStart = dp(12); marginEnd = dp(12) })
        val timeTv = TextView(this).apply {
            setTextColor(muted)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            text = "0:00"
        }
        progressRow.addView(timeTv)
        card.addView(progressRow)

        val stopBtn = TextView(this).apply {
            text = "Stop"
            gravity = Gravity.CENTER
            setTextColor(white)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5484D")); cornerRadius = dpf(16f) }
            setOnClickListener { stopFromIsland() }
        }
        card.addView(stopBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(18) })

        // Confirmation replaces the Stop button when Freaky needs a yes/no.
        val confirm = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = android.view.View.GONE
            setPadding(0, dp(16), 0, 0)
        }
        val question = TextView(this).apply {
            setTextColor(white)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(dpf(2f), 1f)
        }
        confirm.addView(question)
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(14), 0, 0)
        }
        fun pillButton(primary: Boolean) = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (primary) Color.BLACK else white)
            background = GradientDrawable().apply {
                setColor(if (primary) white else Color.parseColor("#2A2D36"))
                cornerRadius = dpf(16f)
            }
        }
        val no = pillButton(false)
        val yes = pillButton(true)
        buttons.addView(no, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginEnd = dp(10) })
        buttons.addView(yes, LinearLayout.LayoutParams(0, dp(48), 1f))
        confirm.addView(buttons)
        // The whole task can be stopped while it waits for an answer, too.
        val stopSmall = TextView(this).apply {
            text = "Stop task"
            gravity = Gravity.CENTER
            setTextColor(white)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            background = GradientDrawable().apply { setColor(Color.parseColor("#E5484D")); cornerRadius = dpf(16f) }
            setOnClickListener { stopFromIsland() }
        }
        confirm.addView(stopSmall, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })
        card.addView(confirm)
        root.addView(card, android.widget.FrameLayout.LayoutParams(cardW, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = cardTop
        })

        // Tallest the card can get (with the Send / Don't send question showing).
        fun measureCard(): Int {
            card.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(cardW, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
            )
            return card.measuredHeight
        }
        val confirmWas = confirm.visibility
        confirm.visibility = android.view.View.VISIBLE
        val maxCardH = measureCard()
        confirm.visibility = confirmWas
        val winH = cardTop + maxCardH + dp(8)

        val baseFlags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        val params = WindowManager.LayoutParams(
            cardW, winH,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, // collapsed: taps pass through
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = winY
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        // Small invisible window over the pill that catches the tap while collapsed.
        val touchView = android.view.View(this)
        val touchParams = WindowManager.LayoutParams(
            pillW, pillH, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = pillYAbs
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        fun pillRect() = android.graphics.RectF(((cardW - pillW) / 2f), pillTop.toFloat(), ((cardW + pillW) / 2f), (pillTop + pillH).toFloat())
        fun cardRect(h: Int) = android.graphics.RectF(0f, cardTop.toFloat(), cardW.toFloat(), (cardTop + h).toFloat())
        fun setTouchable(on: Boolean) {
            params.flags = if (on) baseFlags else baseFlags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            try { wm.updateViewLayout(root, params) } catch (_: Exception) { }
            touchView.visibility = if (on) android.view.View.GONE else android.view.View.VISIBLE
        }

        var expanded = false
        var morph: android.animation.ValueAnimator? = null
        // One shape grows out of the pill into the card (and back). Only drawing changes per frame:
        // no window resize, no layout pass, so there are no empty frames.
        fun runMorph(open: Boolean) {
            morph?.cancel()
            val cardH = measureCard()
            val from = if (open) pillRect() else cardRect(card.height.takeIf { it > 0 } ?: cardH)
            val to = if (open) cardRect(cardH) else pillRect()
            val r0 = if (open) pillH / 2f else dpf(30f)
            val r1 = if (open) dpf(30f) else pillH / 2f
            val clip = android.graphics.Rect()
            if (open) {
                card.visibility = android.view.View.VISIBLE
                card.alpha = 0f
                card.scaleX = 1f; card.scaleY = 1f
                card.background?.alpha = 0
            } else {
                setTouchable(false)
            }
            root.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
            morph = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
                duration = if (open) 420L else 340L
                interpolator = android.view.animation.PathInterpolator(0.32f, 0.72f, 0f, 1f)
                addUpdateListener { va ->
                    val f = va.animatedValue as Float
                    shapeRect.set(
                        from.left + (to.left - from.left) * f, from.top + (to.top - from.top) * f,
                        from.right + (to.right - from.right) * f, from.bottom + (to.bottom - from.bottom) * f
                    )
                    shapeRadius = r0 + (r1 - r0) * f
                    shapeView.invalidate()
                    val grown = if (open) f else 1f - f // 0 = pill, 1 = card
                    pill.alpha = (1f - grown * 3f).coerceIn(0f, 1f)
                    card.alpha = ((grown - 0.55f) / 0.45f).coerceIn(0f, 1f)
                    shapeRect.roundOut(clip)
                    clip.offset(0, -cardTop)
                    card.clipBounds = clip
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: android.animation.Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: android.animation.Animator) {
                        root.setLayerType(android.view.View.LAYER_TYPE_NONE, null)
                        if (cancelled) return
                        card.clipBounds = null
                        if (open) {
                            card.background?.alpha = 255
                            shapeRect.setEmpty(); shapeView.invalidate()
                            setTouchable(true)
                        } else {
                            card.visibility = android.view.View.GONE
                            pill.alpha = 1f
                            shapeRect.setEmpty(); shapeView.invalidate()
                        }
                    }
                })
                start()
            }
        }

        fun setExpanded(open: Boolean) {
            if (open == expanded) return
            expanded = open
            runMorph(open)
        }
        overlayExpand = { setExpanded(it) }
        touchView.setOnClickListener { setExpanded(true) }
        pill.setOnClickListener { setExpanded(true) }
        close.setOnClickListener { setExpanded(false) }
        onSwipeUp = { if (confirm.visibility != android.view.View.VISIBLE) setExpanded(false) }
        // Tapping anywhere else (outside the card) shrinks the island, unless it is asking something.
        root.setOnTouchListener { _, ev ->
            val outside = ev.actionMasked == MotionEvent.ACTION_OUTSIDE ||
                (ev.actionMasked == MotionEvent.ACTION_DOWN && ev.y > cardTop + card.height)
            if (outside && expanded && confirm.visibility != android.view.View.VISIBLE) {
                setExpanded(false)
                true
            } else false
        }

        wm.addView(root, params)
        try { wm.addView(touchView, touchParams); overlayTouchView = touchView } catch (_: Exception) { }
        pill.pivotX = pillW / 2f
        pill.scaleX = 0.4f
        pill.alpha = 0f
        pill.animate().scaleX(1f).alpha(1f).setDuration(320)
            .setInterpolator(android.view.animation.PathInterpolator(0.32f, 0.72f, 0f, 1f)).start()

        // Elapsed time while Freaky works.
        val started = android.os.SystemClock.elapsedRealtime()
        val ticker = object : Runnable {
            override fun run() {
                if (overlayView !== root) return
                val secs = (android.os.SystemClock.elapsedRealtime() - started) / 1000
                val clock = String.format(Locale.US, "%d:%02d", secs / 60, secs % 60)
                timeTv.text = clock
                // Shrunk while a question waits: say so instead of the time.
                pillText.text = if (overlayAsking) "Reply" else clock
                mainHandler.postDelayed(this, 1000L)
            }
        }
        overlayView = root
        overlayStepView = stepTv
        overlayStatusView = cardStatus
        overlayStopSmall = stopSmall
        // Card back to pill, a moment of tick or red mark, then into the camera.
        overlayFinish = { success, done ->
            touchView.setOnClickListener(null)
            val wasOpen = expanded
            if (success != null) {
                pillText.text = if (success) "\u2713" else "\u2715"
                pillText.setTextColor(Color.parseColor(if (success) "#5BE8A5" else "#FF6B70"))
                pillText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 17f)
            }
            if (wasOpen) setExpanded(false)
            root.pivotX = cardW / 2f
            root.pivotY = pillTop + pillH / 2f
            root.animate().scaleX(0.25f).scaleY(0.6f).alpha(0f)
                .setStartDelay((if (wasOpen) 340L else 0L) + (if (success != null) 750L else 0L))
                .setDuration(260L)
                .setInterpolator(android.view.animation.PathInterpolator(0.32f, 0f, 0.67f, 0f))
                .withEndAction(done).start()
        }
        overlayConfirmBox = confirm
        overlayConfirmQuestion = question
        overlayConfirmYes = yes
        overlayConfirmNo = no
        overlayStopButton = stopBtn
        mainHandler.post(ticker)
    }

    /** Freaky's mark for plain views: the F with a voice waveform inside a gradient ring. */
    private class FreakyLogoView(context: android.content.Context) : View(context) {
        private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE }
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val mark = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D6F4FF") }
        private val path = android.graphics.Path()
        override fun onDraw(canvas: android.graphics.Canvas) {
            val s = minOf(width, height).toFloat()
            val c = s / 2f
            val stroke = s * 0.075f
            ring.strokeWidth = stroke
            ring.shader = android.graphics.SweepGradient(
                c, c,
                intArrayOf(Color.parseColor("#5CE1FF"), Color.parseColor("#3D8BFF"), Color.parseColor("#8E7CFF"), Color.parseColor("#5CE1FF")), null
            )
            fill.color = Color.parseColor("#0B1230")
            canvas.drawCircle(c, c, c - stroke / 2f, fill)
            canvas.drawCircle(c, c, c - stroke / 2f, ring)
            // Same shape as FreakyIcon.Logo, on its 48-unit grid.
            val m = s * 0.66f
            val o = (s - m) / 2f
            fun x(v: Float) = o + (v - 30f) / 48f * m
            path.reset()
            path.addRoundRect(x(38f), x(34f), x(72f), x(42f), m / 12f, m / 12f, android.graphics.Path.Direction.CW)
            path.addRoundRect(x(38f), x(34f), x(46f), x(74f), m / 12f, m / 12f, android.graphics.Path.Direction.CW)
            canvas.drawPath(path, mark)
            floatArrayOf(53f, 46f, 62f, 59f, 43f, 65f, 65f, 47f, 61f, 71f, 49f, 59f).toList().chunked(3).forEach { (cx, top, bottom) ->
                canvas.drawRoundRect(x(cx - 2f), x(top), x(cx + 2f), x(bottom), m / 24f, m / 24f, mark)
            }
        }
    }

    /** Indeterminate progress: a soft highlight sweeping along a thin track. */
    private class ProgressSweepView(context: android.content.Context) : android.view.View(context) {
        private val track = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2A2F3D") }
        private val fill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private var t = 0f
        private val animator = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1400
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.AccelerateDecelerateInterpolator()
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
        }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); animator.start() }
        override fun onDetachedFromWindow() { animator.cancel(); super.onDetachedFromWindow() }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            canvas.drawRoundRect(0f, 0f, w, h, h, h, track)
            val seg = w * 0.35f
            val x = -seg + (w + seg) * t
            fill.shader = android.graphics.LinearGradient(
                x, 0f, x + seg, 0f,
                intArrayOf(Color.TRANSPARENT, Color.parseColor("#5CE1FF"), Color.parseColor("#8E7CFF"), Color.TRANSPARENT),
                null, android.graphics.Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(maxOf(0f, x), 0f, minOf(w, x + seg), h, h, h, fill)
        }
    }

    /**
     * With a [goal], more of the screen is read and the 85 most useful elements are described: a
     * blind cut could leave out the very button the goal needs. Other callers get the first ones.
     */
    fun captureScreenState(limit: Int = 85, goal: String? = null): ScreenSnapshot {
        val maxElements = if (goal != null) 170 else limit
        val roots = collectRootNodes()
        val elements = mutableListOf<UiElementNode>()
        val seenKeys = HashSet<String>()
        var activePackage = ""

        for (root in roots) {
            val pkg = root.packageName?.toString().orEmpty()
            // Skip Freaky's own accessibility overlay window from screen snapshots
            if (pkg == packageName && isOverlayRoot(root)) continue
            val isSystemChrome = pkg == "android" ||
                pkg == "com.android.systemui" ||
                pkg.contains("inputmethod", ignoreCase = true) ||
                pkg.contains("keyboard", ignoreCase = true) ||
                pkg.contains("gboard", ignoreCase = true)
            if (pkg.isNotBlank() && pkg != packageName && !isSystemChrome) {
                if (activePackage.isBlank() || activePackage == "android" || activePackage == "com.android.systemui") {
                    activePackage = pkg
                }
            } else if (activePackage.isBlank() && pkg.isNotBlank() && pkg != packageName) {
                activePackage = pkg
            }
            traverseForSnapshot(root, elements, seenKeys, maxElements)
            if (elements.size >= maxElements) break
        }

        val summary = buildString {
            appendLine("Package: ${activePackage.ifBlank { "unknown" }}")
            if (elements.isEmpty()) {
                appendLine("(No interactive or labeled elements visible)")
            } else {
                val (screenW, screenH) = fullScreenSize()
                val chosen = if (goal == null) elements else usefulElements(elements, goal, activePackage, screenW, screenH)
                for (el in chosen) {
                    val flags = buildList {
                        if (el.clickable) add("clickable")
                        if (el.editable) add("editable")
                        if (el.scrollable) add("scrollable")
                        if (el.checkable) add(if (el.checked) "checked=true" else "checked=false")
                    }.joinToString(",")
                    val shortClass = el.className.substringAfterLast('.')
                    val shortId = el.viewId.substringAfterLast('/')
                    append("[${el.index}] \"$shortClass\"")
                    if (el.editable) {
                        // Leftover text in a search box must not look like a search result.
                        val hint = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && el.nodeInfo.isShowingHintText
                        append(if (el.label.isBlank() || hint) " EMPTY TEXT BOX" else " TEXT BOX already containing")
                    }
                    if (el.label.isNotBlank()) append(" \"${el.label}\"")
                    if (shortId.isNotBlank()) append(" id=$shortId")
                    if (flags.isNotBlank()) append(" ($flags)")
                    if (goal != null) append(" @${el.bounds.centerX() * 1000 / screenW.coerceAtLeast(1)},${el.bounds.centerY() * 1000 / screenH.coerceAtLeast(1)}")
                    else append(" @[${el.bounds.left},${el.bounds.top},${el.bounds.right},${el.bounds.bottom}]")
                    appendLine()
                }
            }
        }

        return ScreenSnapshot(
            packageName = activePackage,
            summary = summary.trim(),
            elements = elements,
            signature = elements.take(85).filterNot { it.nodeInfo.packageName?.toString() == "com.android.systemui" }
                .joinToString("|") { "${it.label.replace(CLOCK, "")}@${it.bounds.left},${it.bounds.top},${it.checked}" }
                .hashCode()
        )
    }

    private fun usefulElements(all: List<UiElementNode>, goal: String, app: String, w: Int, h: Int): List<UiElementNode> {
        val words = goal.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length > 2 }.toSet()
        val here = all.filter { el ->
            el.bounds.right > 0 && el.bounds.bottom > 0 && el.bounds.left < w && el.bounds.top < h &&
                (app == "com.android.systemui" || el.nodeInfo.packageName?.toString() != "com.android.systemui") &&
                (el.label.isNotBlank() || el.clickable || el.editable || el.scrollable || el.checkable)
        }
        if (here.size <= 85) return here
        fun score(el: UiElementNode): Int {
            val label = el.label.lowercase()
            return words.count { it in label } * 4 + (if (el.editable || el.checkable) 3 else 0) +
                (if (el.clickable && label.isNotBlank()) 2 else 0) + (if (label.isNotBlank()) 1 else 0)
        }
        return here.sortedByDescending { score(it) }.take(85).sortedBy { it.index }
    }

    /** The same element on the screen as it is now, or null when it has gone or moved. */
    fun findAgain(old: UiElementNode): UiElementNode? =
        captureScreenState(170).elements.firstOrNull {
            it.label == old.label && it.className == old.className && // a key shrinks a little while pressed
                kotlin.math.abs(it.bounds.centerX() - old.bounds.centerX()) < 24 && kotlin.math.abs(it.bounds.centerY() - old.bounds.centerY()) < 24
        }

    fun clickNode(element: UiElementNode): Boolean {
        return clickAccessibilityNode(element.nodeInfo, element.bounds)
    }

    fun clickByText(query: String): Boolean {
        val normalized = query.trim().lowercase(Locale.ROOT)
        if (normalized.isBlank()) return false
        val snapshot = captureScreenState(120)
        val exact = snapshot.elements.firstOrNull {
            it.label.trim().lowercase(Locale.ROOT) == normalized
        }
        val partial = exact ?: snapshot.elements.firstOrNull {
            it.label.lowercase(Locale.ROOT).contains(normalized)
        }
        return partial != null && clickNode(partial)
    }

    fun setText(element: UiElementNode?, text: String): Boolean {
        val targetNode = element?.nodeInfo ?: findEditableNode() ?: return false
        return try {
            targetNode.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val args = Bundle().apply {
                putCharSequence(
                    AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                    text
                )
            }
            val success = targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            if (!success) {
                // Tap to focus then retry
                val rect = Rect()
                targetNode.getBoundsInScreen(rect)
                clickAccessibilityNode(targetNode, rect)
                targetNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            } else {
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Moves the slider described as [label] to [fraction] (0..1) and returns once [reached] is
     * true. Some sliders ignore the accessibility action, so then tap the spot like a finger.
     */
    suspend fun setSlider(label: String, fraction: Float, reached: () -> Boolean): Boolean {
        val start = System.currentTimeMillis()
        var slider: UiElementNode? = null
        while (slider == null && System.currentTimeMillis() - start < 3000L) {
            delay(120L)
            slider = captureScreenState(110).elements.firstOrNull {
                it.label.equals(label, ignoreCase = true) &&
                    (it.nodeInfo.rangeInfo != null || it.className.endsWith("SeekBar"))
            }
        }
        val node = slider ?: return false
        node.nodeInfo.rangeInfo?.let { range ->
            val value = range.min + (range.max - range.min) * fraction.coerceIn(0f, 1f)
            val args = Bundle().apply { putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value) }
            node.nodeInfo.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, args)
            delay(200L)
            if (reached()) return true
        }
        delay(350L) // let the page finish sliding in
        val b = Rect().also { node.nodeInfo.refresh(); node.nodeInfo.getBoundsInScreen(it) }
        // The track is inset by about half the thumb; try the likely insets until it lands.
        for (inset in listOf(0.5f, 0f, 0.9f)) {
            val pad = b.height() * inset
            dispatchTap(b.left + pad + (b.width() - 2 * pad) * fraction.coerceIn(0.005f, 0.995f), b.exactCenterY())
            delay(300L)
            if (reached()) return true
        }
        return false
    }

    fun scroll(direction: String): Boolean {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        val centerX = width * 0.5f
        val centerY = height * 0.5f

        val (startX, startY, endX, endY) = when (direction.trim().lowercase(Locale.ROOT)) {
            // Slow swipes so lists move a little over half a screen instead of flinging past content.
            "up" -> listOf(centerX, height * 0.32f, centerX, height * 0.72f)
            "left" -> listOf(width * 0.2f, centerY, width * 0.8f, centerY)
            "right" -> listOf(width * 0.8f, centerY, width * 0.2f, centerY)
            else -> listOf(centerX, height * 0.72f, centerX, height * 0.32f) // down
        }
        val durationMs = if (direction.trim().lowercase(Locale.ROOT) in setOf("left", "right")) 300L else 850L
        return dispatchSwipe(startX, startY, endX, endY, durationMs)
    }

    fun performGlobal(actionName: String): Boolean {
        val actionId = when (actionName.trim().lowercase(Locale.ROOT)) {
            "back", "go_back" -> GLOBAL_ACTION_BACK
            "home", "go_home" -> GLOBAL_ACTION_HOME
            "recents", "recent_apps", "overview" -> GLOBAL_ACTION_RECENTS
            "notifications", "notification_shade" -> GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> GLOBAL_ACTION_QUICK_SETTINGS
            "power", "power_dialog" -> GLOBAL_ACTION_POWER_DIALOG
            "screenshot" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                GLOBAL_ACTION_TAKE_SCREENSHOT
            } else {
                return false
            }
            "lock", "lock_screen" -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                GLOBAL_ACTION_LOCK_SCREEN
            } else {
                return false
            }
            else -> return false
        }
        return performGlobalAction(actionId)
    }

    suspend fun findAndClickLabel(
        candidateLabels: List<String>,
        timeoutMs: Long = 2200L
    ): Boolean {
        val normalized = candidateLabels.map { it.lowercase(Locale.ROOT) }
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val snapshot = captureScreenState(110)
            val match = snapshot.elements.firstOrNull { el ->
                val lower = el.label.lowercase(Locale.ROOT)
                normalized.any { lower == it || lower.contains(it) }
            }
            if (match != null && clickNode(match)) {
                return true
            }
            delay(100L)
        }
        return false
    }

    suspend fun findNodeLabelContaining(
        substrings: List<String>,
        timeoutMs: Long = 1800L
    ): String? {
        val normalized = substrings.map { it.lowercase(Locale.ROOT) }
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val snapshot = captureScreenState(110)
            val match = snapshot.elements.firstOrNull { el ->
                val lower = el.label.lowercase(Locale.ROOT)
                normalized.any { lower.contains(it) }
            }
            if (match != null && match.label.isNotBlank()) {
                return match.label
            }
            delay(100L)
        }
        return null
    }

    suspend fun findAndToggleSetting(
        candidateLabels: List<String>,
        desiredEnabled: Boolean,
        timeoutMs: Long = 2600L,
        knownCurrentState: Boolean? = null,
        allowUncertainClick: Boolean = false
    ): ToggleAttemptResult {
        if (knownCurrentState != null && knownCurrentState == desiredEnabled) {
            return ToggleAttemptResult(
                status = ToggleAttemptStatus.ALREADY_IN_DESIRED_STATE,
                finalChecked = knownCurrentState
            )
        }
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val match = findToggleCandidate(candidateLabels)
            if (match != null) {
                val (targetNode, uiState, bounds) = match
                val currentState = knownCurrentState ?: uiState
                if (currentState != null && currentState == desiredEnabled) {
                    return ToggleAttemptResult(
                        status = ToggleAttemptStatus.ALREADY_IN_DESIRED_STATE,
                        finalChecked = currentState
                    )
                }
                if (currentState != null || allowUncertainClick) {
                    val clicked = clickAccessibilityNode(targetNode, bounds)
                    if (clicked) {
                        delay(260L)
                        val verify = findToggleCandidate(candidateLabels)
                        return ToggleAttemptResult(
                            status = ToggleAttemptStatus.TOGGLED,
                            finalChecked = verify?.second ?: desiredEnabled
                        )
                    }
                }
            }
            delay(100L)
        }
        return ToggleAttemptResult(status = ToggleAttemptStatus.TARGET_NOT_FOUND)
    }

    private fun findToggleCandidate(
        candidateLabels: List<String>
    ): Triple<AccessibilityNodeInfo, Boolean?, Rect>? {
        val normalizedLabels = candidateLabels.map { it.lowercase(Locale.ROOT) }
        val roots = collectRootNodes()
        var best: Triple<AccessibilityNodeInfo, Boolean?, Rect>? = null
        var bestScore = Int.MIN_VALUE

        for (root in roots) {
            // Freaky's own chat bubble "turn off bluetooth" is not the Bluetooth switch.
            if (root.packageName?.toString() == packageName) continue
            val allNodes = mutableListOf<AccessibilityNodeInfo>()
            collectAllNodes(root, allNodes)
            for (node in allNodes) {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                if (rect.width() <= 0 || rect.height() <= 0) continue

                val selfText = extractNodeText(node)
                val rowText = if (selfText.isNotBlank()) selfText else collectSubtreeText(node)
                val lowerRow = rowText.lowercase(Locale.ROOT)
                val matched = normalizedLabels.any { label ->
                    lowerRow == label || lowerRow.contains(label)
                }
                if (!matched) continue

                // Ignore static toolbar titles that aren't clickable rows and contain no switch.
                val subtreeSwitch = findDescendantSwitch(node)
                val hasToggleSurface = node.isClickable ||
                    node.isCheckable ||
                    subtreeSwitch != null ||
                    isSwitchLikeClass(node)
                if (!hasToggleSurface) continue

                val clickTarget = when {
                    node.isClickable -> node
                    subtreeSwitch != null && subtreeSwitch.isClickable -> subtreeSwitch
                    else -> findClickableAncestor(node) ?: subtreeSwitch ?: node
                }

                val inferredState = inferToggleState(node, subtreeSwitch, lowerRow)
                var score = 0
                if (subtreeSwitch != null) score += 40
                if (node.isCheckable || isSwitchLikeClass(node)) score += 35
                if (inferredState != null) score += 25
                if (normalizedLabels.any { lowerRow == it || lowerRow.startsWith("$it ") || lowerRow.startsWith("$it,") }) {
                    score += 20
                }
                if (node.isClickable) score += 10
                // Prefer compact single-row controls over whole-page containers
                if (rect.height() < resources.displayMetrics.heightPixels * 0.35f) score += 10

                if (score > bestScore) {
                    val targetBounds = Rect()
                    clickTarget.getBoundsInScreen(targetBounds)
                    best = Triple(clickTarget, inferredState, targetBounds)
                    bestScore = score
                }
            }
        }
        return best
    }

    private fun inferToggleState(
        rowNode: AccessibilityNodeInfo,
        switchNode: AccessibilityNodeInfo?,
        lowerRowText: String
    ): Boolean? {
        if (switchNode != null && (switchNode.isCheckable || isSwitchLikeClass(switchNode))) {
            return switchNode.isChecked
        }
        if (rowNode.isCheckable || isSwitchLikeClass(rowNode)) {
            return rowNode.isChecked
        }
        // Some OEM rows (e.g. Vivo Bluetooth row) expose isChecked even when isCheckable == false.
        if (rowNode.isChecked) {
            return true
        }
        // Check explicit on/off wording in label/description/subtree text
        val tokens = lowerRowText.split(Regex("""[\s,.:;|/-]+""")).filter { it.isNotBlank() }
        if (tokens.any { it == "on" || it == "enabled" || it == "connected" || it == "active" }) {
            return true
        }
        if (tokens.any { it == "off" || it == "disabled" || it == "disconnected" || it == "inactive" }) {
            return false
        }
        // If this is a known Android Settings row with a clickable box (no "on" word),
        // treat unchecked rowNode with `isClickable` and no "on" state as false if it has
        // checked semantics or Switch widget didn't declare checkable.
        val childCount = rowNode.childCount
        for (i in 0 until childCount) {
            val child = rowNode.getChild(i) ?: continue
            if (child.isChecked) return true
        }
        return null
    }

    private fun findDescendantSwitch(root: AccessibilityNodeInfo, depth: Int = 0): AccessibilityNodeInfo? {
        if (depth > 4) return null
        for (i in 0 until root.childCount) {
            val child = root.getChild(i) ?: continue
            if (child.isCheckable || isSwitchLikeClass(child)) {
                return child
            }
            val nested = findDescendantSwitch(child, depth + 1)
            if (nested != null) return nested
        }
        return null
    }

    private fun isSwitchLikeClass(node: AccessibilityNodeInfo): Boolean {
        val cls = node.className?.toString().orEmpty()
        return cls.contains("Switch", ignoreCase = true) ||
            cls.contains("CheckBox", ignoreCase = true) ||
            cls.contains("ToggleButton", ignoreCase = true)
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var current = node.parent
        var hops = 0
        while (current != null && hops < 4) {
            if (current.isClickable) return current
            current = current.parent
            hops++
        }
        return null
    }

    private val CLOCK = Regex("""\b\d{1,2}:\d{2}(:\d{2})?\b""")

    /**
     * What the user can really touch, front to back: app windows first (a menu before the page
     * behind it), then system windows. Pages fully covered by a menu are left out, so they
     * can't use up the element limit or be tapped by mistake.
     */
    private fun collectRootNodes(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        try {
            val (apps, others) = windows.orEmpty().sortedByDescending { it.layer }
                .partition { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
            val covering = mutableListOf<Rect>()
            for (window in apps) {
                val bounds = Rect().also { window.getBoundsInScreen(it) }
                if (covering.any { it.contains(bounds) }) continue
                val root = window.root ?: continue
                list.add(root)
                covering.add(bounds)
            }
            others.forEach { w -> w.root?.let { list.add(it) } }
        } catch (_: Exception) {
        }
        if (list.isEmpty()) {
            try {
                rootInActiveWindow?.let { list.add(it) }
            } catch (_: Exception) {
            }
        }
        return list
    }

    /** The whole display, including the areas behind the status and navigation bars. */
    internal fun fullScreenSize(): Pair<Int, Int> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val b = (getSystemService(WINDOW_SERVICE) as WindowManager).maximumWindowMetrics.bounds
            b.width() to b.height()
        } else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION")
            (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(m)
            m.widthPixels to m.heightPixels
        }

    private fun isOverlayRoot(root: AccessibilityNodeInfo): Boolean {
        val currentOverlay = overlayView ?: return false
        val rect = Rect()
        root.getBoundsInScreen(rect)
        val overlayLoc = IntArray(2)
        currentOverlay.getLocationOnScreen(overlayLoc)
        return rect.top == overlayLoc[1] && rect.height() <= currentOverlay.height + 12
    }

    private fun collectAllNodes(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        out.add(node)
        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            }
            if (child != null) {
                collectAllNodes(child, out)
            }
        }
    }

    private fun traverseForSnapshot(
        node: AccessibilityNodeInfo,
        out: MutableList<UiElementNode>,
        seenKeys: MutableSet<String>,
        maxElements: Int
    ) {
        if (out.size >= maxElements) return
        val rect = Rect()
        try {
            node.getBoundsInScreen(rect)
        } catch (_: Exception) {
            return
        }

        val visible = try {
            node.isVisibleToUser && rect.width() > 2 && rect.height() > 2
        } catch (_: Exception) {
            false
        }
        if (visible) {
            val label = extractNodeText(node)
            val interesting = label.isNotBlank() ||
                node.isClickable ||
                node.isEditable ||
                node.isScrollable ||
                node.isCheckable
            if (interesting) {
                val dedupKey = "$label|${rect.left},${rect.top},${rect.right},${rect.bottom}|${node.isClickable}|${node.isEditable}"
                if (seenKeys.add(dedupKey)) {
                    out.add(
                        UiElementNode(
                            index = out.size,
                            label = label,
                            className = node.className?.toString().orEmpty(),
                            viewId = node.viewIdResourceName.orEmpty(),
                            clickable = node.isClickable,
                            editable = node.isEditable,
                            scrollable = node.isScrollable,
                            checkable = node.isCheckable,
                            checked = node.isChecked,
                            bounds = rect,
                            nodeInfo = node
                        )
                    )
                }
            }
        }

        for (i in 0 until node.childCount) {
            if (out.size >= maxElements) break
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            }
            if (child != null) {
                traverseForSnapshot(child, out, seenKeys, maxElements)
            }
        }
    }

    private fun extractNodeText(node: AccessibilityNodeInfo): String {
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        return when {
            text.isNotBlank() && desc.isNotBlank() && !text.equals(desc, ignoreCase = true) ->
                "$text ($desc)"
            text.isNotBlank() -> text
            desc.isNotBlank() -> desc
            else -> ""
        }
    }

    private fun collectSubtreeText(node: AccessibilityNodeInfo, depth: Int = 0): String {
        if (depth > 3) return ""
        val parts = mutableListOf<String>()
        val own = extractNodeText(node)
        if (own.isNotBlank()) parts.add(own)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val sub = collectSubtreeText(child, depth + 1)
            if (sub.isNotBlank()) parts.add(sub)
        }
        return parts.joinToString(" ").trim()
    }

    private fun findEditableNode(): AccessibilityNodeInfo? {
        for (root in collectRootNodes()) {
            val all = mutableListOf<AccessibilityNodeInfo>()
            collectAllNodes(root, all)
            all.firstOrNull { it.isEditable && it.isFocused }?.let { return it }
            all.firstOrNull { it.isEditable && it.isVisibleToUser }?.let { return it }
        }
        return null
    }

    private fun clickAccessibilityNode(node: AccessibilityNodeInfo, bounds: Rect): Boolean {
        try {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            val clickableParent = findClickableAncestor(node)
            if (clickableParent != null && clickableParent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
        } catch (_: Exception) {
        }
        if (bounds.width() > 0 && bounds.height() > 0) {
            val cx = bounds.centerX().toFloat()
            val cy = bounds.centerY().toFloat()
            return dispatchTap(cx, cy)
        }
        return false
    }

    /** A real finger-style tap at the centre of [bounds] (for elements that ignore ACTION_CLICK). */
    fun tapBounds(bounds: Rect): Boolean = dispatchTap(bounds.exactCenterX(), bounds.exactCenterY())

    fun dispatchTapNormalized(xNorm: Int, yNorm: Int): Boolean {
        val (width, height) = fullScreenSize() // the screenshot the AI looks at is the full display
        return dispatchTap(xNorm.coerceIn(0, 1000) / 1000f * width, yNorm.coerceIn(0, 1000) / 1000f * height)
    }

    suspend fun captureScreenshotBase64(
        maxWidth: Int = 720,
        quality: Int = 68
    ): CapturedScreenImage? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

        // On Android 14+ the app's own window is captured, so the island never has to blink off.
        val windowShot = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) null else topFullScreenWindowId()?.let { id ->
            requestScreenshot { callback -> takeScreenshotOfWindow(id, mainExecutor, callback) }
        }
        val (screenW, screenH) = fullScreenSize()
        val usable = windowShot?.takeIf { it.hardwareBuffer.width == screenW && it.hardwareBuffer.height == screenH }
        if (usable == null) windowShot?.hardwareBuffer?.close()

        val hadOverlay = usable == null && overlayView != null
        val hidden = overlayView
        if (hadOverlay) {
            mainHandler.post { hidden?.visibility = View.INVISIBLE }
            delay(45L)
        }

        return try {
            val screenshotResult = usable
                ?: requestScreenshot { callback -> takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, callback) }
                ?: return null
            if (hadOverlay) mainHandler.post { hidden?.visibility = View.VISIBLE }

            withContext(Dispatchers.Default) {
                val hwBuffer = screenshotResult.hardwareBuffer
                val hwBitmap = try {
                    Bitmap.wrapHardwareBuffer(hwBuffer, screenshotResult.colorSpace)
                } finally {
                    hwBuffer.close()
                } ?: return@withContext null

                val softBitmap = try {
                    hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                } finally {
                    hwBitmap.recycle()
                } ?: return@withContext null

                val origW = softBitmap.width
                val origH = softBitmap.height
                val scaledBitmap = if (origW > maxWidth && origW > 0 && origH > 0) {
                    val targetH = ((origH.toFloat() / origW.toFloat()) * maxWidth).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(softBitmap, maxWidth, targetH, true).also {
                        softBitmap.recycle()
                    }
                } else {
                    softBitmap
                }

                try {
                    val baos = ByteArrayOutputStream()
                    scaledBitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    val tiny = Bitmap.createScaledBitmap(scaledBitmap, 16, 16, true)
                    val look = IntArray(256) { i ->
                        val c = tiny.getPixel(i % 16, i / 16)
                        (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
                    }
                    if (tiny !== scaledBitmap) tiny.recycle()
                    val dw = CapturedScreenImage.DETAIL_W
                    val dh = CapturedScreenImage.DETAIL_H
                    val fine = Bitmap.createScaledBitmap(scaledBitmap, dw, dh, true)
                    val detail = IntArray(dw * dh) { i ->
                        val c = fine.getPixel(i % dw, i / dw)
                        (Color.red(c) + Color.green(c) + Color.blue(c)) / 3
                    }
                    if (fine !== scaledBitmap) fine.recycle()
                    CapturedScreenImage(b64, origW, origH, look, detail)
                } finally {
                    scaledBitmap.recycle()
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            if (hadOverlay) {
                mainHandler.post { hidden?.visibility = View.VISIBLE }
            }
        }
    }

    /** The app window in front, when it fills the display (a dialog or split screen does not). */
    private fun topFullScreenWindowId(): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
        return try {
            val (w, h) = fullScreenSize()
            windows.orEmpty()
                .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                .maxByOrNull { it.layer }
                ?.takeIf { win ->
                    val b = Rect().also { win.getBoundsInScreen(it) }
                    b.left <= 0 && b.top <= 0 && b.right >= w && b.bottom >= h
                }?.id
        } catch (_: Exception) {
            null
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private suspend fun requestScreenshot(take: (TakeScreenshotCallback) -> Unit): ScreenshotResult? =
        withTimeoutOrNull(2500L) {
            suspendCancellableCoroutine { cont ->
                try {
                    take(object : TakeScreenshotCallback {
                        override fun onSuccess(screenshot: ScreenshotResult) {
                            if (cont.isActive) cont.resume(screenshot) else screenshot.hardwareBuffer.close()
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    })
                } catch (_: Exception) {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

    /**
     * Waits until the screen differs from [before] and has stopped moving, or [maxMs] passed.
     * Returns true when it changed. Quicker than fixed pauses, and safer on slow screens.
     */
    suspend fun awaitChange(before: Int, maxMs: Long): Boolean {
        val start = android.os.SystemClock.uptimeMillis()
        var last = before
        while (android.os.SystemClock.uptimeMillis() - start < maxMs) {
            delay(110L)
            val now = captureScreenState().signature
            if (now != before && now == last) return true
            last = now
        }
        return last != before
    }

    private fun dispatchTap(x: Float, y: Float): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }

    private fun dispatchSwipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): Boolean {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGesture(gesture, null, null)
    }
}
