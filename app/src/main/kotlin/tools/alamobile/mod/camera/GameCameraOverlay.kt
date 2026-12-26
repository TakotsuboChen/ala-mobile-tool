// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.annotation.SuppressLint
import android.content.Context
import android.widget.Toast
import androidx.core.view.isVisible
import tools.alamobile.mod.R
import androidx.core.content.edit
import java.util.concurrent.Executors
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import kotlin.math.abs
import kotlin.math.roundToInt

internal class GameCameraOverlay(
    private val root: ViewGroup,
    private val onClosed: (GameCameraOverlay) -> Unit,
) {
    private val controller = CameraController(root.context, inGame = true)
    private val layoutState = CameraOverlayLayout.forContext(root.context)
    private val main = Handler(Looper.getMainLooper())
    private val density = root.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(root.context).scaledTouchSlop
    private val attachment = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(view: View) { main.post(tick) }
        override fun onViewDetachedFromWindow(view: View) { close() }
    }
    private val placeChanged = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> layout() }
    private var editor: CameraEditor? = null
    private var panel: PanelShell? = null
    private var closingPanel: PanelShell? = null
    private var closingEditor: CameraEditor? = null
    private var closed = false
    private var lastUnavailableReason = 0
    private var panelScale = panelScale()
    private var colors = ViewGlass.paletteFor(root.context)
    private val entry = ViewGlass.gameEntry(root.context, colors) {
        guardCamera("toggle View panel") { if (panel == null) open() else dismiss() }
    }.apply {
        visibility = View.GONE
    }
    private val tick = object : Runnable {
        override fun run() {
            if (closed || !root.isAttachedToWindow) return
            val healthy = guardCamera("refresh View panel") {
                if (root.windowVisibility == View.VISIBLE) {
                    val racing = controller.refreshGame()
                    showUnavailableReason(controller.unavailableReason)
                    entry.visibility = if (racing) View.VISIBLE else View.GONE
                    if (!racing) dismiss(immediate = true)
                    else updatePalette()
                } else dismiss(immediate = true)
            }
            if (healthy) main.postDelayed(this, when {
                panel != null -> 250L
                entry.isVisible -> 550L
                else -> 1_250L
            })
            else close()
        }
    }

    init {
        val attached = guardCamera("attach View panel") {
            root.addView(entry, FrameLayout.LayoutParams(dp(ViewGlass.entryWidth), dp(ViewGlass.entryHeight)))
            root.addOnLayoutChangeListener(placeChanged)
            root.addOnAttachStateChangeListener(attachment)
            bindDrag(entry, entry, "button", tap = true)
            controller.onChanged = { editor?.requestRefresh() }
            controller.start()
            layoutState.load { if (!closed) { panelScale = panelScale(); layout() } }
            layout()
            if (root.isAttachedToWindow) main.post(tick)
        }
        if (!attached) {
            close()
            error("View panel could not attach")
        }
    }

    private fun showUnavailableReason(reason: Int) {
        if (reason == lastUnavailableReason) return
        lastUnavailableReason = reason
        val message = when (reason) {
            1 -> cameraText(root.context, R.string.camera_hooks_unavailable, "自定义视角不可用，游戏相机回调未就绪。")
            2 -> cameraText(root.context, R.string.camera_engine_mismatch, "自定义视角不可用，游戏引擎版本未通过校验。")
            3 -> cameraText(root.context, R.string.camera_api_unavailable, "自定义视角不可用，游戏缺少所需相机接口。")
            else -> return
        }
        Toast.makeText(root.context, message, Toast.LENGTH_LONG).show()
    }

    fun consumeInlineBack(event: KeyEvent): Boolean = editor?.consumeInlineBack(event) == true

    fun contains(rawX: Float, rawY: Float, hitTest: (View?, Float, Float) -> Boolean): Boolean =
        hitTest(entry, rawX, rawY) || hitTest(panel, rawX, rawY)

    private fun open() {
        if (closed || panel != null || !controller.refreshGame()) return
        val context = root.context
        val pending = closingPanel
        if (pending != null) {
            pending.animate().withEndAction(null).cancel()
            panel = pending
            editor = closingEditor
            closingPanel = null
            closingEditor = null
            pending.acceptsInput = true
            pending.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            entry.contentDescription = "View，关闭相机调校"
            editor?.refresh()
            layout()
            reveal(pending)
            return
        }
        colors = ViewGlass.paletteFor(context)
        val shell = PanelShell(context).apply {
            tag = "ala_view_panel"
            orientation = LinearLayout.HORIZONTAL
            elevation = dp(10).toFloat()
            background = ViewGlass.panel(context, colors)
            setPadding(0, 0, dp(CameraPanelSizing.SHELL_INSET_DP), 0)
        }
        val view = CameraEditor(context, controller, compact = true, colors = colors)
        shell.addView(view, LinearLayout.LayoutParams(0, -1, 1f))
        val rail = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(5), 0, dp(5))
        }
        val handle = ViewGlass.button(context, "⠿", colors) { dismiss() }.apply {
            textSize = 17f
            background = ViewGlass.insetFeedback(context, colors, true)
            setTextColor(colors.secondary)
            gravity = Gravity.CENTER
            contentDescription = "收起面板，拖动可移动"
        }
        rail.addView(handle, LinearLayout.LayoutParams(-1, dp(40)))
        rail.addView(ScaleRail(context), LinearLayout.LayoutParams(-1, 0, 1f))
        shell.addView(rail, LinearLayout.LayoutParams(dp(CameraPanelSizing.RAIL_WIDTH_DP), -1))
        panel = shell
        editor = view
        entry.contentDescription = "View，关闭相机调校"
        root.addView(shell, FrameLayout.LayoutParams(dp(370), dp(355)))
        bindDrag(handle, shell, "panel", tap = true)
        layout()
        view.refresh()
        if (CameraMotion.enabled(context)) {
            shell.alpha = 0f
            shell.scaleX = .99f
            shell.scaleY = .99f
        }
        reveal(shell)
    }

    private fun reveal(shell: PanelShell) = CameraMotion.panel(shell, true)

    private fun updatePalette() {
        val next = ViewGlass.paletteFor(root.context)
        if (next == colors) return
        // Theme updates replace only styling; geometry is read from the existing layout state.
        val presentation = editor?.presentation()
        val wasOpen = panel != null
        dismiss(immediate = true)
        colors = next
        ViewGlass.styleEntry(entry, colors)
        if (wasOpen) {
            open()
            presentation?.let { editor?.restorePresentation(it) }
        }
    }

    private class PanelShell(context: Context) : LinearLayout(context) {
        var acceptsInput = true
        override fun dispatchTouchEvent(event: MotionEvent): Boolean =
            acceptsInput && super.dispatchTouchEvent(event)
    }

    @SuppressLint("ClickableViewAccessibility") // This continuous control has separate D-pad adjustments.
    private inner class ScaleRail(context: Context) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var anchorY = 0f
        private var scaleAtDown = 1f
        private var dragDistance = 1f

        init {
            isFocusable = true
            contentDescription = "面板缩放滑轨，向上放大，向下缩小"
            if (android.os.Build.VERSION.SDK_INT >= 30) stateDescription = scaleLabel()
        }

        private fun scaleLabel() = "${(panelScale * 100).roundToInt()}%"

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val top = dp(15).toFloat()
            val bottom = (height - dp(15)).toFloat()
            if (bottom <= top) return
            val x = width / 2f
            paint.strokeWidth = dp(2).toFloat()
            paint.strokeCap = Paint.Cap.ROUND
            paint.color = ViewGlass.tint(colors.ink, .14f)
            canvas.drawLine(x, top, x, bottom, paint)
            val y = bottom - (bottom - top) * (panelScale - .72f) / .62f
            paint.color = ViewGlass.tint(colors.accent, .68f)
            canvas.drawCircle(x, y, (4.5f * density), paint)
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    anchorY = event.rawY
                    scaleAtDown = panelScale
                    dragDistance = (height - dp(30)).coerceAtLeast(dp(46)).toFloat()
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> if (event.pointerCount == 1) {
                    setScale(scaleAtDown + (anchorY - event.rawY) / dragDistance * .62f, false)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    parent?.requestDisallowInterceptTouchEvent(false)
                    setScale(panelScale, true)
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> Unit
                else -> return false
            }
            return true
        }

        override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
            val delta = when (keyCode) {
                android.view.KeyEvent.KEYCODE_DPAD_UP -> .04f
                android.view.KeyEvent.KEYCODE_DPAD_DOWN -> -.04f
                else -> return super.onKeyDown(keyCode, event)
            }
            setScale(panelScale + delta, true)
            return true
        }

        private fun setScale(value: Float, save: Boolean) {
            panelScale = value.coerceIn(.72f, 1.34f)
            if (save) layoutState.save(mapOf("panel.size" to panelScale))
            if (android.os.Build.VERSION.SDK_INT >= 30 && save) stateDescription = scaleLabel()
            invalidate()
            layout()
        }
    }

    private fun layout() {
        if (closed || root.width <= 0 || root.height <= 0) return
        controller.setViewport(root.width, root.height)
        place(entry, "button", dp(ViewGlass.entryWidth), dp(ViewGlass.entryHeight), .89f, .13f)
        panel?.let {
            val width = dp(CameraPanelSizing.widthDp(panelScale))
            val height = dp(CameraPanelSizing.heightDp(panelScale))
            place(it, "panel", width, height, .94f, .42f)
            clearEntry(it)
        }
    }

    private fun clearEntry(shell: View) {
        val panelWidth = shell.layoutParams.width
        val panelHeight = shell.layoutParams.height
        val x = shell.translationX
        val y = shell.translationY
        val gap = dp(4)
        val left = entry.translationX - gap
        val right = entry.translationX + entry.layoutParams.width + gap
        val top = entry.translationY - gap
        val bottom = entry.translationY + entry.layoutParams.height + gap
        if (x + panelWidth <= left || x >= right || y + panelHeight <= top || y >= bottom) return
        val moved = listOf(left - panelWidth to y, right to y, x to top - panelHeight, x to bottom)
            .filter { (nextX, nextY) -> nextX in 0f..(root.width - panelWidth).toFloat() &&
                nextY in 0f..(root.height - panelHeight).toFloat() }
            .minByOrNull { (nextX, nextY) -> abs(nextX - x) + abs(nextY - y) }
        if (moved != null) {
            shell.translationX = moved.first
            shell.translationY = moved.second
        }
    }

    private fun place(view: View, id: String, width: Int, height: Int, defaultX: Float, defaultY: Float) {
        val params = view.layoutParams as? FrameLayout.LayoutParams ?: return
        val w = width.coerceIn(1, root.width)
        val h = height.coerceIn(1, root.height)
        if (params.width != w || params.height != h) {
            params.width = w
            params.height = h
            view.layoutParams = params
        }
        view.translationX = pref("$id.x", defaultX, 0f, 1f) * (root.width - w)
        view.translationY = pref("$id.y", defaultY, 0f, 1f) * (root.height - h)
    }

    private fun bindDrag(handle: View, target: View, id: String, tap: Boolean) {
        var startX = 0f
        var startY = 0f
        var originalX = 0f
        var originalY = 0f
        var moved = false
        handle.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (target is PanelShell) {
                        target.animate().cancel()
                        target.alpha = 1f
                        target.scaleX = 1f
                        target.scaleY = 1f
                    }
                    startX = event.rawX; startY = event.rawY
                    originalX = target.translationX; originalY = target.translationY
                    moved = false
                    view.isPressed = true
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (event.pointerCount != 1) return@setOnTouchListener true
                    val dx = event.rawX - startX
                    val dy = event.rawY - startY
                    moved = moved || abs(dx) > slop || abs(dy) > slop
                    if (moved) {
                        target.translationX = (originalX + dx).coerceIn(0f, (root.width - target.width).coerceAtLeast(0).toFloat())
                        target.translationY = (originalY + dy).coerceIn(0f, (root.height - target.height).coerceAtLeast(0).toFloat())
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    view.parent?.requestDisallowInterceptTouchEvent(false)
                    if (moved) {
                        layoutState.save(mapOf(
                            "$id.x" to target.translationX / (root.width - target.width).coerceAtLeast(1),
                            "$id.y" to target.translationY / (root.height - target.height).coerceAtLeast(1),
                        ))
                        if (target === entry) panel?.let(::clearEntry) else if (id == "panel") clearEntry(target)
                    } else if (tap && event.actionMasked == MotionEvent.ACTION_UP) view.performClick()
                }
            }
            true
        }
    }

    private fun dismiss(immediate: Boolean = false) {
        if (immediate) {
            closingPanel?.let {
                it.animate().withEndAction(null).cancel()
                root.removeView(it)
            }
            closingPanel = null
            closingEditor = null
        }
        val shell = panel ?: return
        val previousEditor = editor
        editor = null
        panel = null
        entry.contentDescription = "View，打开相机调校"
        guardCamera("finish editing View settings") { previousEditor?.finishEditing() }
        shell.animate().cancel()
        if (immediate || !CameraMotion.enabled(root.context)) {
            root.removeView(shell)
            return
        }
        shell.acceptsInput = false
        shell.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        closingPanel = shell
        closingEditor = previousEditor
        CameraMotion.panel(shell, false) {
            if (closingPanel === shell) {
                closingPanel = null
                closingEditor = null
                root.removeView(shell)
            }
        }
    }

    fun close() {
        if (closed) return
        closed = true
        main.removeCallbacks(tick)
        root.removeOnLayoutChangeListener(placeChanged)
        root.removeOnAttachStateChangeListener(attachment)
        dismiss(immediate = true)
        controller.onChanged = null
        root.removeView(entry)
        guardCamera("close camera settings") { controller.close() }
        onClosed(this)
    }

    private fun pref(key: String, default: Float, min: Float, max: Float) =
        layoutState.values[key]?.takeIf { it.isFinite() }?.coerceIn(min, max) ?: default

    private fun panelScale() = pref("panel.size", .88f, .72f, 1.34f)

    private fun dp(value: Int) = (value * density).roundToInt()
}

/** Layout-only preferences have no part in the camera transaction protocol. */
private class CameraOverlayLayout(private val app: Context) {
    companion object {
        private val instances = mutableMapOf<String, CameraOverlayLayout>()
        private val worker = Executors.newSingleThreadExecutor { task ->
            Thread(task, "AlaView-layout").apply { isDaemon = true }
        }

        fun forContext(context: Context): CameraOverlayLayout {
            val app = context.applicationContext
            return instances.getOrPut(app.applicationInfo.dataDir) { CameraOverlayLayout(app) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private val preferences by lazy { app.getSharedPreferences("ala_view_layout", Context.MODE_PRIVATE) }
    private var loaded = false
    var values = emptyMap<String, Float>()
        private set

    fun load(done: () -> Unit) {
        if (loaded) { done(); return }
        worker.execute {
            val disk = runCatching { preferences.all }.getOrDefault(emptyMap())
                .mapNotNull { (key, value) -> (value as? Float)?.let { key to it } }.toMap()
            main.post {
                if (!loaded) { values = disk + values; loaded = true }
                done()
            }
        }
    }

    fun save(changes: Map<String, Float>) {
        values = values + changes
        worker.execute {
            // Commit here so Activity lifecycle callbacks have no SharedPreferences apply work to wait for.
            preferences.edit(commit = true) { for ((key, value) in changes) putFloat(key, value) }
        }
    }
}
