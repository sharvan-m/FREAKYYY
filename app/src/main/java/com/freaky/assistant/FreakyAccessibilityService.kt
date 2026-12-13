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
    val elements: List<UiElementNode>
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
    val heightPx: Int
)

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
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayView: LinearLayout? = null
    private var overlayStepView: TextView? = null
    private var overlayStatusView: TextView? = null
    private var overlayStopAction: (() -> Unit)? = null
    private var overlayConfirmBox: LinearLayout? = null
    private var overlayConfirmQuestion: TextView? = null
    private var overlayConfirmYes: TextView? = null
    private var overlayConfirmNo: TextView? = null
    private var overlayOrbAnimator: android.animation.ObjectAnimator? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // State is queried on demand by FreakySystemActions and FreakyAutomationAgent.
    }

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        hideStatusOverlay()
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hideStatusOverlay()
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    /** Small floating card that shows what Freaky is doing in another app, with a stop button. */
    fun showStatusOverlay(stepTag: String, statusText: String, onStop: (() -> Unit)? = null) {
        mainHandler.post {
            try {
                overlayStopAction = onStop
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
                if (overlayView == null) createOverlayView()
                overlayConfirmQuestion?.text = question
                overlayConfirmYes?.text = yesLabel
                overlayConfirmNo?.text = noLabel
                overlayConfirmYes?.setOnClickListener { clearConfirmation(); onResult(true) }
                overlayConfirmNo?.setOnClickListener { clearConfirmation(); onResult(false) }
                overlayConfirmBox?.visibility = android.view.View.VISIBLE
                overlayConfirmBox?.alpha = 0f
                overlayConfirmBox?.animate()?.alpha(1f)?.setDuration(180)?.start()
            } catch (_: Exception) {
            }
        }
    }

    fun clearConfirmation() {
        mainHandler.post { overlayConfirmBox?.visibility = android.view.View.GONE }
    }

    fun hideStatusOverlay() {
        mainHandler.post {
            val view = overlayView
            if (view != null) {
                // Shrink back into the camera, then remove.
                view.animate().scaleX(0.35f).scaleY(0.5f).alpha(0f).setDuration(220).withEndAction {
                    try {
                        (getSystemService(WINDOW_SERVICE) as? WindowManager)?.removeView(view)
                    } catch (_: Exception) {
                    }
                }.start()
            }
            try {
                overlayOrbAnimator?.cancel()
            } catch (_: Exception) {
            } finally {
                overlayView = null
                overlayStepView = null
                overlayStatusView = null
                overlayStopAction = null
                overlayConfirmBox = null
                overlayConfirmQuestion = null
                overlayConfirmYes = null
                overlayConfirmNo = null
                overlayOrbAnimator = null
            }
        }
    }

    private fun createOverlayView() {
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager ?: return
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()
        fun dpf(v: Float): Float = v * density
        val screenW = resources.displayMetrics.widthPixels

        // Where is the front camera? The island is built around it, like a Dynamic Island.
        var cutout: Rect? = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                cutout = wm.currentWindowMetrics.windowInsets.displayCutout?.boundingRects
                    ?.firstOrNull { it.top < dp(80) && it.centerX() in (screenW / 4)..(screenW * 3 / 4) }
            } catch (_: Exception) {
            }
        }
        val holeW = cutout?.width() ?: 0
        val holeCenterY = cutout?.centerY() ?: dp(22)
        val topRowH = maxOf(dp(36), (cutout?.height() ?: 0) + dp(14))

        val island = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            elevation = dpf(18f)
            setPadding(dp(14), 0, dp(10), dp(12))
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = dpf(30f)
            }
        }

        // Row 1, level with the camera: [orb Freaky]  (camera)  [step ✕]
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val orb = android.view.View(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                gradientType = GradientDrawable.SWEEP_GRADIENT
                colors = intArrayOf(
                    Color.parseColor("#5CE1FF"), Color.parseColor("#3D8BFF"),
                    Color.parseColor("#8E7CFF"), Color.parseColor("#FF7AD9"), Color.parseColor("#5CE1FF")
                )
            }
        }
        topRow.addView(orb, LinearLayout.LayoutParams(dp(18), dp(18)))
        overlayOrbAnimator = android.animation.ObjectAnimator.ofFloat(orb, "rotation", 0f, 360f).apply {
            duration = 1500
            repeatCount = android.animation.ValueAnimator.INFINITE
            interpolator = android.view.animation.LinearInterpolator()
            start()
        }
        val brand = TextView(this).apply {
            text = "Freaky"
            setTextColor(Color.parseColor("#F4F7FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setPadding(dp(8), 0, 0, 0)
        }
        topRow.addView(brand, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        // Keep the camera hole clear.
        topRow.addView(android.view.View(this), LinearLayout.LayoutParams(holeW + dp(20), 1))
        val stepTv = TextView(this).apply {
            setTextColor(Color.parseColor("#8E9CC0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.END
            maxLines = 1
        }
        topRow.addView(stepTv, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val stop = TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#D8DEF0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            contentDescription = "Stop"
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#26FFFFFF"))
            }
            setOnClickListener {
                overlayStopAction?.invoke()
                hideStatusOverlay()
            }
        }
        topRow.addView(stop, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginStart = dp(10) })
        island.addView(topRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, topRowH))

        // Row 2: what Freaky is doing, in plain words.
        val statusTv = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2), dp(2), dp(4), 0)
        }
        island.addView(statusTv)

        // Confirmation (hidden until Freaky needs a yes/no).
        val confirm = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = android.view.View.GONE
            setPadding(dp(2), dp(12), dp(4), 0)
        }
        val question = TextView(this).apply {
            setTextColor(Color.parseColor("#C9D3EA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setLineSpacing(dpf(2f), 1f)
        }
        confirm.addView(question)
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        fun pill(primary: Boolean) = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (primary) Color.BLACK else Color.WHITE)
            background = GradientDrawable().apply {
                setColor(if (primary) Color.WHITE else Color.parseColor("#2A2D36"))
                cornerRadius = dpf(22f)
            }
        }
        val no = pill(false)
        val yes = pill(true)
        buttons.addView(no, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(10) })
        buttons.addView(yes, LinearLayout.LayoutParams(0, dp(44), 1f))
        confirm.addView(buttons)
        island.addView(confirm)

        val params = WindowManager.LayoutParams(
            (screenW * 0.9f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            // Centre the top row on the camera hole.
            y = (holeCenterY - topRowH / 2).coerceAtLeast(dp(4))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }

        wm.addView(island, params)
        // Grow out of the camera like an island.
        island.pivotX = (screenW * 0.45f)
        island.pivotY = topRowH / 2f
        island.scaleX = 0.35f
        island.scaleY = 0.5f
        island.alpha = 0f
        island.animate()
            .scaleX(1f).scaleY(1f).alpha(1f)
            .setDuration(420)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.1f))
            .start()
        overlayView = island
        overlayStepView = stepTv
        overlayStatusView = statusTv
        overlayConfirmBox = confirm
        overlayConfirmQuestion = question
        overlayConfirmYes = yes
        overlayConfirmNo = no
    }

    fun captureScreenState(maxElements: Int = 85): ScreenSnapshot {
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
                for (el in elements) {
                    val flags = buildList {
                        if (el.clickable) add("clickable")
                        if (el.editable) add("editable")
                        if (el.scrollable) add("scrollable")
                        if (el.checkable) add(if (el.checked) "checked=true" else "checked=false")
                    }.joinToString(",")
                    val shortClass = el.className.substringAfterLast('.')
                    val shortId = el.viewId.substringAfterLast('/')
                    append("[${el.index}] \"$shortClass\"")
                    if (el.label.isNotBlank()) append(" \"${el.label}\"")
                    if (shortId.isNotBlank()) append(" id=$shortId")
                    if (flags.isNotBlank()) append(" ($flags)")
                    append(" @[${el.bounds.left},${el.bounds.top},${el.bounds.right},${el.bounds.bottom}]")
                    appendLine()
                }
            }
        }

        return ScreenSnapshot(
            packageName = activePackage,
            summary = summary.trim(),
            elements = elements
        )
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

    fun scroll(direction: String): Boolean {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels.toFloat()
        val height = metrics.heightPixels.toFloat()
        val centerX = width * 0.5f
        val centerY = height * 0.5f

        val (startX, startY, endX, endY) = when (direction.trim().lowercase(Locale.ROOT)) {
            "up" -> listOf(centerX, height * 0.34f, centerX, height * 0.64f)
            "left" -> listOf(width * 0.2f, centerY, width * 0.8f, centerY)
            "right" -> listOf(width * 0.8f, centerY, width * 0.2f, centerY)
            else -> listOf(centerX, height * 0.66f, centerX, height * 0.36f) // down
        }
        val durationMs = if (direction.trim().lowercase(Locale.ROOT) in setOf("left", "right")) 260L else 520L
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

    private fun collectRootNodes(): List<AccessibilityNodeInfo> {
        val list = mutableListOf<AccessibilityNodeInfo>()
        try {
            rootInActiveWindow?.let { list.add(it) }
        } catch (_: Exception) {
        }
        try {
            windows?.sortedByDescending { it.layer }?.forEach { win ->
                val r = win.root
                if (r != null && list.none { it == r }) {
                    list.add(r)
                }
            }
        } catch (_: Exception) {
        }
        return list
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

    fun dispatchTapNormalized(xNorm: Int, yNorm: Int): Boolean {
        val metrics = resources.displayMetrics
        val x = (xNorm.coerceIn(0, 1000) / 1000f) * metrics.widthPixels
        val y = (yNorm.coerceIn(0, 1000) / 1000f) * metrics.heightPixels
        return dispatchTap(x, y)
    }

    suspend fun captureScreenshotBase64(
        maxWidth: Int = 720,
        quality: Int = 68
    ): CapturedScreenImage? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null

        val hadOverlay = overlayView != null
        if (hadOverlay) {
            mainHandler.post { overlayView?.visibility = View.INVISIBLE }
            delay(45L)
        }

        return try {
            val screenshotResult = withTimeoutOrNull(2500L) {
                suspendCancellableCoroutine<ScreenshotResult?> { cont ->
                    try {
                        takeScreenshot(
                            Display.DEFAULT_DISPLAY,
                            mainExecutor,
                            object : TakeScreenshotCallback {
                                override fun onSuccess(screenshot: ScreenshotResult) {
                                    if (cont.isActive) cont.resume(screenshot)
                                    else screenshot.hardwareBuffer.close()
                                }

                                override fun onFailure(errorCode: Int) {
                                    if (cont.isActive) cont.resume(null)
                                }
                            }
                        )
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            } ?: return null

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
                    CapturedScreenImage(b64, origW, origH)
                } finally {
                    scaledBitmap.recycle()
                }
            }
        } catch (_: Exception) {
            null
        } finally {
            if (hadOverlay) {
                mainHandler.post { overlayView?.visibility = View.VISIBLE }
            }
        }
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
