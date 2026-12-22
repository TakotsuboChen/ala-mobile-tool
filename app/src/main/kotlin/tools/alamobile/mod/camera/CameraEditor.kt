// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionSet
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.transition.TransitionManager
import androidx.compose.runtime.CompositionContext
import tools.alamobile.mod.R
import androidx.core.view.isVisible
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

@SuppressLint("ViewConstructor")
internal class CameraEditor(
    context: Context,
    private val host: CameraEditorHost,
    private val compact: Boolean = false,
    private val colors: CameraPalette = ViewGlass.palette,
    private val appDialog: ((CameraAppDialog?) -> Unit)? = null,
    private val onBackup: ((Boolean) -> Unit)? = null,
    private val sliderComposition: CompositionContext? = null,
) : LinearLayout(context) {
    private enum class Page(val title: String, val fields: List<CameraField>) {
        POSITION("静态", listOf(CameraField.FOV, CameraField.X, CameraField.Y, CameraField.Z, CameraField.NEAR)),
        ORIENTATION("朝向", listOf(CameraField.PITCH, CameraField.YAW, CameraField.ROLL)),
        PRESETS("预设", emptyList()),
        FOLLOW("跟随", listOf(
            CameraField.STRENGTH, CameraField.HORIZON, CameraField.LOOK_AHEAD, CameraField.LOOK_LIMIT, CameraField.LOOK_RESPONSE,
            CameraField.SPEED_FOV, CameraField.FOV_START, CameraField.FOV_END,
        )),
        FEEDBACK("反馈", listOf(
            CameraField.INERTIA, CameraField.BRAKE, CameraField.THROTTLE, CameraField.RETURN,
            CameraField.ROAD_MOTION, CameraField.VIBRATION, CameraField.LANDING,
        )),
    }

    private data class Scope(val mode: Int, val session: Int, val profile: Int)
    private data class Drag(val scope: Scope, val field: CameraField, val initial: Float, val baseline: Int)
    private data class FieldRow(
        val field: CameraField,
        val container: LinearLayout,
        val chip: Button,
        val slider: SeekBar,
        val less: Button,
        val more: Button,
        val controls: LinearLayout,
        val label: TextView,
        val appSlider: CameraAppSlider?,
        val arrow: CameraExpandArrow?,
        var lastValue: Float? = null,
        var displayedValue: Float? = null,
        var displayTarget: Float? = null,
        var animation: ValueAnimator? = null,
        var expansionMotion: ValueAnimator? = null,
        var expansionTarget: Boolean? = null,
    )

    private var page = Page.POSITION
    private val expandableRows = compact
    private var expandedField: CameraField? = null
    private var presetContentKey: List<Any?>? = null
    private var heightMotion: ValueAnimator? = null
    private var enteringContent: View? = null
    private var pendingScroll: Runnable? = null
    private var presentScope: Scope? = null
    private var drag: Drag? = null
    private var numberInput: CameraNumberInput? = null
    private var numberField: CameraField? = null
    private var numberAspect: Double? = null
    private var inlineFrame: ScrollView? = null
    private var appModal = false
    private var appModalGeneration = 0
    private var unregisterInlineBack: (() -> Unit)? = null
    private var previewScope: Scope? = null
    private var previewPointer = MotionEvent.INVALID_POINTER_ID
    private var touchClick = false
    private var updatingSwitch = false
    private var previewsAvailable = false

    private val modeHeading = text("", if (compact) 13 else 17, colors.ink).apply {
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
    }
    private val undo = button("撤销") {
        if (permitted() && host.canUndo()) host.undo()
        refresh()
    }
    private val moreActions = button("⋯") { openMaintenance() }.apply { contentDescription = "历史与恢复" }
    private val compare = button("按住原视") {
        if (!touchClick) beginPreview(MotionEvent.INVALID_POINTER_ID)
    }
    private val positionTab = button(Page.POSITION.title) { switchPage(Page.POSITION) }
    private val orientationTab = button(Page.ORIENTATION.title) { switchPage(Page.ORIENTATION) }
    private val presetTab = button(Page.PRESETS.title) { switchPage(Page.PRESETS) }
    private val experimentTab = button("实验") {
        if (page != Page.FOLLOW && page != Page.FEEDBACK) switchPage(lastExperimentPage)
    }
    private var lastExperimentPage = Page.FOLLOW
    private val sections = Page.entries.associateWith { column() }
    private val parameterList = column()
    private val syncStatus = text("", 12, colors.secondary)
    private val conflictStatus = button("") { openConfigurationConflicts() }
    private val statusArea = line().apply { visibility = GONE }
    private val emptyFollow = text("此机位使用固定视角", 14, colors.secondary)
    private val emptyFeedback = text("此机位没有驾驶反馈", 14, colors.secondary)
    private val waitingTelemetry = text("尚未收到当前车辆的动态数据", 13, colors.secondary).apply {
        minHeight = dp(30)
    }
    @SuppressLint("UseSwitchCompatOrMaterialCode")
    private val enabled = Switch(context).apply {
        text = "启用动态镜头（实验）"
        textSize = 15f
        setTextColor(colors.ink)
        thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(colors.accent, colors.secondary),
        )
        trackTintList = ColorStateList.valueOf(colors.track)
        minimumHeight = dp(42)
        showText = false
        setOnCheckedChangeListener { _, next ->
            if (!updatingSwitch && permitted(CameraField.ENABLED)) {
                change(CameraField.ENABLED, if (next) 1f else 0f)
            }
        }
    }
    private val rows = mutableListOf<FieldRow>()
    private val scroller = ScrollView(context).apply {
        overScrollMode = OVER_SCROLL_IF_CONTENT_SCROLLS
        isFillViewport = false
        setVerticalScrollBarEnabled(true)
        scrollBarSize = dp(3)
        isScrollbarFadingEnabled = true
        if (Build.VERSION.SDK_INT >= 29) {
            verticalScrollbarThumbDrawable = ViewGlass.tile(context, ViewGlass.tint(colors.ink, .22f), 3)
        }
    }
    private val follow = button("跟随") { switchPage(Page.FOLLOW) }
    private val feedback = button("反馈") { switchPage(Page.FEEDBACK) }
    private val experimentOptions = CameraSegments(context, colors, if (compact) 26 else 34).apply {
        gravity = Gravity.CENTER_VERTICAL
        listOf(follow, feedback).forEach {
            it.tag = null
            addView(it, LayoutParams(0, dp(44), 1f))
        }
    }
    private val header = column()
    private val tabBar = CameraSegments(context, colors, if (compact) 26 else 38)

    private val timedPreviewEnd = Runnable {
        endPreview()
        refresh()
    }
    private val renewPreview = object : Runnable {
        override fun run() {
            val scope = previewScope
            if (scope == null || previewPointer == MotionEvent.INVALID_POINTER_ID ||
                !isShown || !hasWindowFocus() || !host.canPreview() || scope != scopeNow()
            ) {
                endPreview()
                refresh()
                return
            }
            host.preview(true)
            postDelayed(this, 450L)
        }
    }

    @SuppressLint("ClickableViewAccessibility") // Enter/Space and accessibility clicks use the timed comparison.
    private fun bindPreviewGesture() {
        compare.setOnTouchListener { view, event -> previewTouch(view, event) }
    }

    init {
        orientation = VERTICAL
        isClickable = compact
        setPadding(dp(if (compact) 6 else 12), 0, dp(if (compact) 4 else 12), 0)
        val tools = line()
        val largeFont = resources.configuration.fontScale > 1.25f
        if (compact && largeFont) {
            modeHeading.minHeight = dp(22)
            header.addView(modeHeading, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            tools.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        } else tools.addView(modeHeading, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        compare.contentDescription = "按住比较原视角"
        bindPreviewGesture()
        fun toolbarWidth(button: Button, label: String, minimum: Int) =
            maxOf(dp(minimum), kotlin.math.ceil(button.paint.measureText(label)).toInt() + dp(10))
        if (compact && largeFont) {
            listOf(compare, undo, moreActions).forEach { tools.addView(it, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)) }
        } else {
            tools.addView(compare, LayoutParams(toolbarWidth(compare, "原视中", 52), LayoutParams.MATCH_PARENT))
            tools.addView(undo, LayoutParams(toolbarWidth(undo, "撤销", if (compact) 40 else 48), LayoutParams.MATCH_PARENT))
            tools.addView(moreActions, LayoutParams(toolbarWidth(moreActions, if (compact) "⋯" else "编辑", if (compact) 40 else 54), LayoutParams.MATCH_PARENT))
        }
        header.addView(tools, LayoutParams(LayoutParams.MATCH_PARENT, dp(if (compact) 44 else 52)))
        addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        styleToolbar(undo, false)
        styleToolbar(moreActions, false)
        listOf(positionTab, orientationTab, presetTab, experimentTab).forEach { tab ->
            tab.tag = null
            tabBar.addView(tab, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        addView(tabBar, LayoutParams(LayoutParams.MATCH_PARENT, dp(if (compact) 42 else 48)))
        sections.getValue(Page.FOLLOW).addView(enabled)
        sections.getValue(Page.FOLLOW).addView(waitingTelemetry)
        for (item in Page.entries) {
            val section = sections.getValue(item)
            for (field in item.fields) {
                rows += addRow(section, field)
            }
        }
        sections.getValue(Page.FOLLOW).addView(emptyFollow)
        sections.getValue(Page.FEEDBACK).addView(emptyFeedback)
        parameterList.addView(experimentOptions)
        sections.values.forEach { parameterList.addView(it) }
        val body = column().apply {
            addView(parameterList, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        if (compact) {
            scroller.addView(body)
            addView(scroller, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
            syncStatus.setPadding(dp(4), dp(2), dp(4), dp(2))
            val warning = if (colors.dark) 0xfff4c57c.toInt() else 0xff8f5917.toInt()
            conflictStatus.background = android.graphics.drawable.InsetDrawable(
                android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(ViewGlass.tint(warning,.16f)),
                    ViewGlass.tile(context, ViewGlass.tint(warning,.12f), 8), null),
                dp(1), dp(7), dp(1), dp(7),
            )
            conflictStatus.textSize = 12f
            conflictStatus.setTextColor(warning)
            conflictStatus.minimumHeight = dp(44)
            statusArea.addView(syncStatus, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            statusArea.addView(conflictStatus, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            addView(statusArea, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        refresh()
    }

    private var frameRefreshPending = false
    private val frameRefresh = Runnable {
        frameRefreshPending = false
        refresh()
    }

    fun requestRefresh() {
        if (!isAttachedToWindow || frameRefreshPending) return
        frameRefreshPending = true
        postOnAnimation(frameRefresh)
    }

    fun refresh() {
        if (frameRefreshPending) {
            removeCallbacks(frameRefresh)
            frameRefreshPending = false
        }
        val now = scopeNow()
        val scopeChanged = presentScope?.let { it != now } == true
        if (scopeChanged || !host.canEdit()) {
            expandedField = null
            finishEditing()
        }
        presentScope = now
        numberField?.let { field ->
            if (!permitted(field, now) || (numberAspect != null && numberAspect != viewportAspect())) closeNumber(false)
        }
        val modeName = VIEW_NAMES.getOrNull(now.mode) ?: "等待识别视角"
        val caption = if (compact) host.profileLabel() ?: modeName else "视角调校"
        setText(modeHeading, caption)
        modeHeading.contentDescription = caption
        val discrete = permitted() && drag == null
        if (compact) refreshStatuses()
        val canPreview = host.canPreview()
        if (previewsAvailable && !canPreview) endPreview()
        previewsAvailable = canPreview
        compare.visibility = if (canPreview) VISIBLE else GONE
        compare.isEnabled = host.canEdit() && drag == null
        setText(compare, if (previewScope == null) "原视" else "原视中")
        if (compact) styleToolbar(compare, previewScope != null) else style(compare, previewScope != null)
        undo.isEnabled = discrete && host.canUndo()
        moreActions.isEnabled = discrete
        val experimentPage = page == Page.FOLLOW || page == Page.FEEDBACK
        styleTab(positionTab, page == Page.POSITION)
        styleTab(orientationTab, page == Page.ORIENTATION)
        styleTab(presetTab, page == Page.PRESETS)
        styleTab(experimentTab, experimentPage)
        experimentOptions.isVisible = experimentPage
        styleTab(follow, page == Page.FOLLOW)
        styleTab(feedback, page == Page.FEEDBACK)
        tabBar.select(when (page) {
            Page.POSITION -> 0
            Page.ORIENTATION -> 1
            Page.PRESETS -> 2
            else -> 3
        }, true)
        experimentOptions.select(if (page == Page.FEEDBACK) 1 else 0, true)
        for ((item, section) in sections) section.isVisible = item == page
        if (page == Page.PRESETS) updatePresetPage()
        val hasEnabled = host.supports(CameraField.ENABLED)
        enabled.visibility = if (hasEnabled) VISIBLE else GONE
        enabled.isEnabled = discrete
        updatingSwitch = true
        try {
            if (hasEnabled) enabled.isChecked = host.value(CameraField.ENABLED) == 1f
        } finally {
            updatingSwitch = false
        }
        waitingTelemetry.visibility = if (hasEnabled && enabled.isChecked && host.vehicleTelemetry() == false) VISIBLE else GONE
        for (row in rows) {
            val (field, container, chip, slider, less, more, controls, label, appSlider) = row
            val supported = host.supports(field)
            container.visibility = if (supported) VISIBLE else GONE
            if (!supported) continue
            val value = safeValue(field)
            val activeDrag = drag
            val expanded = expandableRows && expandedField == field
            val editing = !expandableRows || expanded
            if (expandableRows) renderExpansion(row, expanded, container.isShown && itemVisible(field))
            else controls.isVisible = true
            row.arrow?.showExpanded(expanded, container.isShown && animationsEnabled())
            label.isClickable = expandableRows
            label.isFocusable = expandableRows
            if (Build.VERSION.SDK_INT >= 30) label.stateDescription = if (expandableRows) {
                if (expanded) "已展开" else "已折叠"
            } else null
            chip.isEnabled = discrete
            label.isEnabled = discrete
            val lower = editableMinimum(field)
            val upper = editableMaximum(field)
            less.isEnabled = discrete && (value == 0f && hasGameDefault(field) || value > lower)
            more.isEnabled = discrete && value < upper
            slider.isEnabled = editing && permitted(field) && (activeDrag == null || activeDrag.field == field)
            if (field == CameraField.FOV_END) slider.min = sliderIndex(field, lower)
            if (field == CameraField.FOV_START) slider.max = sliderIndex(field, upper)
            if (activeDrag?.field != field) {
                val progress = sliderIndex(field, if (hasGameDefault(field) && value == 0f) defaultHandle(field) else value)
                if (slider.progress != progress) slider.setProgress(progress, compact && scopeChanged && isAttachedToWindow)
            }
            val formatted = cameraNumericText(field, value)
            appSlider?.render(slider, formatted)
            updateDisplayedValue(row, value, scopeChanged && container.isShown)
        }
        emptyFollow.visibility = if (hasEnabled) GONE else VISIBLE
        emptyFeedback.visibility = if (Page.FEEDBACK.fields.any(host::supports)) GONE else VISIBLE
    }

    data class Presentation(val category: String, val expanded: CameraField?, val scroll: Int)

    fun presentation() = Presentation(page.name, expandedField, scroller.scrollY)

    fun restorePresentation(state: Presentation) {
        stopContentMotion()
        stopHeightMotion()
        cancelPendingScroll()
        page = Page.valueOf(state.category)
        if (page == Page.FOLLOW || page == Page.FEEDBACK) lastExperimentPage = page
        expandedField = state.expanded
        refresh()
        scrollAfterLayout(state.scroll)
    }

    fun finishEditing() {
        stopContentMotion()
        stopHeightMotion()
        cancelPendingScroll()
        closeNumber(false)
        closeInline(animate = false)
        finishDrag()
        endPreview()
        closeAppDialog()
    }

    override fun onWindowFocusChanged(hasWindowFocus: Boolean) {
        super.onWindowFocusChanged(hasWindowFocus)
        if (!hasWindowFocus) {
            finishDrag()
            endPreview()
            refresh()
        }
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) finishEditing()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(frameRefresh)
        frameRefreshPending = false
        rows.forEach {
            it.animation?.cancel()
            it.expansionMotion?.let { animation -> it.expansionMotion = null; animation.cancel() }
            it.expansionTarget = null
        }
        TransitionManager.endTransitions(this)
        finishEditing()
        super.onDetachedFromWindow()
    }

    private fun scopeNow() = Scope(host.mode(), host.session(), host.profileKey())

    private fun permitted(field: CameraField? = null, scope: Scope? = presentScope): Boolean =
        scope != null && scope == scopeNow() && host.canEdit() && previewScope == null &&
            (field == null || host.supports(field))

    private fun refreshStatuses() {
        val status = host.configurationStatuses().joinToString("  ")
        val conflicts = host.unresolvedConfigurations().size
        val conflictText = if (conflicts > 0) "冲突 $conflicts 项 ›" else ""
        conflictStatus.contentDescription = if (conflicts > 0) "待处理的配置冲突 · $conflicts 项" else null
        conflictStatus.isEnabled = permitted() && drag == null
        if (syncStatus.text.toString() == status && conflictStatus.text.toString() == conflictText) return
        if (isAttachedToWindow && animationsEnabled() && drag == null && inlineFrame == null) {
            TransitionManager.beginDelayedTransition(this, TransitionSet().apply {
                addTransition(ChangeBounds().apply { addTarget(scroller); addTarget(statusArea) })
                addTransition(Fade().apply { addTarget(statusArea); addTarget(syncStatus); addTarget(conflictStatus) })
                duration = 170L
                interpolator = CameraMotion.easing
            })
        }
        setText(syncStatus, status)
        syncStatus.isVisible = status.isNotEmpty()
        setText(conflictStatus, conflictText)
        conflictStatus.isVisible = conflicts > 0
        statusArea.isVisible = status.isNotEmpty() || conflicts > 0
    }

    private fun switchPage(next: Page) {
        if (page == next || drag != null) return
        val incoming = sections.getValue(next)
        val animate = isAttachedToWindow && animationsEnabled()
        val oldHeight = parameterList.height
        val offset = enteringContent?.translationX?.takeIf { it != 0f }
            ?: dp(8).toFloat() * if (next.ordinal > page.ordinal) 1f else -1f
        val alpha = enteringContent?.alpha?.takeIf { it < 1f } ?: .88f
        finishEditing()
        page = next
        if (next == Page.FOLLOW || next == Page.FEEDBACK) lastExperimentPage = next
        expandedField = null
        rows.forEach { it.animation?.cancel() }
        // Change visibility synchronously. Outgoing sections never become transition overlays.
        refresh()
        if (animate) enterContent(incoming, offset, alpha)
        if (compact) scrollAfterLayout(0)
        else if (animate && parameterList.width > 0 && oldHeight > 0) {
            parameterList.measure(
                MeasureSpec.makeMeasureSpec(parameterList.width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
            )
            val target = parameterList.measuredHeight
            parameterList.layoutParams = parameterList.layoutParams.apply { height = oldHeight }
            val motion = ValueAnimator.ofInt(oldHeight, target).apply {
                duration = CameraMotion.contentMillis
                interpolator = CameraMotion.easing
                addUpdateListener { frame ->
                    if (heightMotion === frame) {
                        parameterList.layoutParams = parameterList.layoutParams.apply { height = frame.animatedValue as Int }
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (heightMotion !== animation) return
                        heightMotion = null
                        parameterList.layoutParams = parameterList.layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
                    }
                })
            }
            heightMotion = motion
            motion.start()
        }
    }

    private fun enterContent(view: View, offset: Float, alpha: Float = .88f, duration: Long = CameraMotion.contentMillis) {
        stopContentMotion()
        if (!isAttachedToWindow || !animationsEnabled()) return
        enteringContent = view
        CameraMotion.enter(view, offset, alpha, duration)
    }

    private fun stopContentMotion() {
        enteringContent?.let(CameraMotion::reset)
        enteringContent = null
    }

    private fun stopHeightMotion() {
        val previous = heightMotion ?: return
        heightMotion = null
        previous.cancel()
        parameterList.layoutParams = parameterList.layoutParams.apply { height = LayoutParams.WRAP_CONTENT }
    }

    private fun cancelPendingScroll() {
        pendingScroll?.let(scroller::removeCallbacks)
        pendingScroll = null
    }

    private fun scrollAfterLayout(position: Int) {
        cancelPendingScroll()
        scroller.scrollTo(0, position)
        val scroll = Runnable {
            pendingScroll = null
            if (inlineFrame == null) scroller.scrollTo(0, position)
        }
        pendingScroll = scroll
        scroller.post(scroll)
    }

    private fun finishDrag() {
        if (drag == null) return
        drag = null
        host.endEdit()
    }

    private fun change(field: CameraField, value: Float) {
        if (safeValue(field) == value) return
        host.beginEdit()
        try {
            host.set(field, value)
        } finally {
            host.endEdit()
        }
        refresh()
    }

    private fun addRow(section: LinearLayout, field: CameraField): FieldRow {
        val container = column().apply {
            setPadding(dp(8), 0, dp(4), 0)
            if (!compact) background = ViewGlass.tile(context, colors.row, 10)
        }
        val chip = button("") { openNumber(field) }.apply {
            background = ViewGlass.numberBackground(context, colors)
            textSize = if (compact) 13.5f else 15f
            typeface = Typeface.DEFAULT
        }
        val label = text(field.label, if (compact) 12 else 14, colors.ink).apply {
            gravity = Gravity.CENTER_VERTICAL
        }
        var tracking = false
        lateinit var row: FieldRow
        fun beginSlide() {
            if (drag != null || !permitted(field)) return
            val scope = presentScope ?: return
            val initial = safeValue(field)
            val handle = if (hasGameDefault(field) && initial == 0f) defaultHandle(field) else initial
            drag = Drag(scope, field, initial, sliderIndex(field, handle))
            host.beginEdit()
            refresh()
        }
        fun moveSlide(progress: Int, trackingTouch: Boolean) {
            if (!permitted(field)) return
            val changed = sliderValue(field, progress)
            if (!trackingTouch) {
                if (drag == null) change(field, changed)
                return
            }
            val active = drag ?: return
            if (active.field != field || !permitted(field, active.scope)) return
            val value = if (progress == active.baseline) active.initial else changed
            if (safeValue(field) != value) host.set(field, value)
            val current = safeValue(field)
            row.appSlider?.let {
                row.slider.progress = progress
                it.render(row.slider, cameraNumericText(field, current))
            }
            updateDisplayedValue(row, current, false)
        }
        fun finishSlide() {
            if (drag?.field != field) return
            finishDrag()
            refresh()
        }
        val slider = SeekBar(context).apply {
            max = sliderCount(field)
            keyProgressIncrement = 1
            contentDescription = field.label
            if (sliderComposition == null) ViewGlass.styleSlider(this, colors, compact)
            setPadding(dp(if (compact) 8 else 12), 0, dp(if (compact) 8 else 12), 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) {
                    tracking = true
                    beginSlide()
                }

                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (fromUser) moveSlide(progress, tracking)
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    tracking = false
                    finishSlide()
                }
            })
        }
        val appSlider = sliderComposition?.let {
            CameraAppSlider(context, it, field.label, onChange = { progress, touching ->
                if (touching && drag == null) beginSlide()
                moveSlide(progress, touching)
            }, onFinished = ::finishSlide)
        }
        fun nudgeControl(mark: String, direction: Int) = button(mark) {
            if (permitted(field) && drag == null) {
                val value = safeValue(field)
                val base = if (hasGameDefault(field) && value == 0f) defaultHandle(field) else value
                change(field, stepValue(field, stepIndex(field, base) + direction))
            }
        }.apply {
            textSize = 17f
            typeface = Typeface.DEFAULT
            contentDescription = "${field.label}${if (direction < 0) "减小" else "增大"} ${cameraNumericNumber(field, field.step)} ${cameraNumericUnit(field)}"
        }
        val less = nudgeControl("−", -1)
        val more = nudgeControl("+", 1)
        val valuesLine = line()
        val controls = line()
        val largeFont = resources.configuration.fontScale > 1.35f
        val touchHeight = dp(if (largeFont) 50 else if (compact) 44 else 48)
        val stepWidth = dp(if (compact) 40 else 44)
        val numberWidth = dp(if (largeFont) 98 else if (compact) 75 else 94)
        val arrow = if (compact) CameraExpandArrow(context, colors.secondary) else null
        val name = line().apply {
            if (arrow != null) addView(arrow, LayoutParams(dp(16), touchHeight))
            addView(label, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (compact) {
                setOnClickListener { toggleExpanded(field) }
                background = ViewGlass.pressFeedback(context, colors)
            }
        }
        label.minimumHeight = touchHeight
        label.setOnClickListener { if (expandableRows) toggleExpanded(field) }
        chip.minimumHeight = touchHeight
        chip.setPadding(dp(2), dp(2), dp(2), dp(2))
        chip.isSingleLine = false
        chip.maxLines = 2
        val numbers = CameraNumberGroup(context, colors, compact, largeFont).apply {
            addView(less, LayoutParams(stepWidth, touchHeight))
            addView(chip, LayoutParams(numberWidth, touchHeight))
            addView(more, LayoutParams(stepWidth, touchHeight))
        }
        listOf(less, chip, more).forEach {
            it.background = ViewGlass.insetFeedback(context, colors, compact)
            it.setTextColor(ViewGlass.textColors(colors))
        }
        if (largeFont && !compact) {
            container.addView(name, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            valuesLine.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        } else valuesLine.addView(name, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        valuesLine.addView(numbers, LayoutParams(LayoutParams.WRAP_CONTENT, touchHeight))
        container.addView(valuesLine, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        controls.addView(appSlider ?: slider, LayoutParams(LayoutParams.MATCH_PARENT, touchHeight))
        container.addView(controls, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        section.addView(container, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(if (compact) 2 else 5)
        })
        row = FieldRow(field, container, chip, slider, less, more, controls, label, appSlider, arrow)
        return row
    }

    private fun itemVisible(field: CameraField) = field in page.fields

    private fun toggleExpanded(field: CameraField) {
        if (!permitted(field) || drag != null) return
        expandedField = field.takeUnless { it == expandedField }
        refresh()
    }

    private fun renderExpansion(row: FieldRow, expanded: Boolean, visible: Boolean) {
        if (row.expansionTarget == expanded) return
        val controls = row.controls
        val canAnimate = row.expansionTarget != null && visible && animationsEnabled() && isAttachedToWindow
        row.expansionTarget = expanded
        val previousMotion = row.expansionMotion
        row.expansionMotion = null
        previousMotion?.cancel()
        val fullHeight = controls.getChildAt(0).layoutParams.height
        val start = if (controls.visibility != VISIBLE) 0 else controls.layoutParams.height
            .takeIf { it >= 0 } ?: controls.height
        val target = if (expanded) fullHeight else 0
        controls.importantForAccessibility = if (expanded) IMPORTANT_FOR_ACCESSIBILITY_AUTO
            else IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        fun applyHeight(height: Int) {
            controls.layoutParams = controls.layoutParams.apply { this.height = height }
            controls.alpha = (height.toFloat() / fullHeight).coerceIn(0f, 1f)
        }
        if (!canAnimate || start == target) {
            applyHeight(target)
            controls.isVisible = expanded
            return
        }
        controls.visibility = VISIBLE
        applyHeight(start)
        val animation = ValueAnimator.ofInt(start, target).apply {
            duration = CameraMotion.contentMillis
            interpolator = CameraMotion.easing
            addUpdateListener { applyHeight(it.animatedValue as Int) }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (row.expansionMotion === animation) {
                        row.expansionMotion = null
                        applyHeight(target)
                        controls.isVisible = expanded
                    }
                }
            })
        }
        row.expansionMotion = animation
        animation.start()
    }

    private fun animationsEnabled() = CameraMotion.enabled(context)

    private fun updateDisplayedValue(row: FieldRow, value: Float, animate: Boolean) {
        val previous = row.displayedValue
        val changed = row.lastValue != value
        row.lastValue = value
        if (changed && animate && previous != null && animationsEnabled() &&
            !(hasGameDefault(row.field) && (previous == 0f || value == 0f))) {
            row.animation?.cancel()
            row.displayTarget = value
            row.animation = ValueAnimator.ofFloat(previous, value).apply {
                duration = ViewGlass.motionMillis
                interpolator = CameraMotion.easing
                addUpdateListener { renderValue(row, it.animatedValue as Float) }
                start()
            }
        } else if (changed || row.displayTarget != value || row.animation?.isRunning != true) {
            row.animation?.cancel()
            row.displayTarget = value
            renderValue(row, value)
        }
    }

    private fun renderValue(row: FieldRow, value: Float) {
        row.displayedValue = value
        val field = row.field
        val formatted = cameraNumericText(field, value)
        setText(row.chip, formatted)
        val description = "${field.label}，$formatted，点按输入数值"
        if (row.chip.contentDescription != description) row.chip.contentDescription = description
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && row.slider.stateDescription != formatted) {
            row.slider.stateDescription = formatted
        }
    }

    private fun updatePresetPage() {
        val recommended = host.recommendedPreset()
        val hasBuiltIns = host.presets().isNotEmpty()
        val namedCount = host.savedNames().size
        val canApply = permitted() && drag == null
        val inherited = host.followsDefaults()
        val scope = host.profileLabel()
        val quick = host.hasQuickSave()
        val canUndo = host.canUndoPreset()
        val canRedo = host.canRedoPreset()
        val canDelete = host.canDeletePresets()
        val conflicts = host.presetConflicts().isNotEmpty()
        val key = listOf(recommended, hasBuiltIns, namedCount, canApply, inherited, scope, quick, canUndo, canRedo, canDelete, conflicts)
        if (key == presetContentKey) return
        presetContentKey = key
        val section = sections.getValue(Page.PRESETS)
        section.removeAllViews()
        group(section, "当前配置")
        section.addView(text(listOfNotNull(scope, if (inherited) "继承默认配置" else "当前机位调校").joinToString(" · "),
            14, colors.secondary))
        group(section, "应用预设")
        if (recommended != null) {
            addAction(section, "应用 " + recommended.label.substringBefore(" · "), canApply) { applyPreset(recommended) }
        } else if (hasBuiltIns) {
            addAction(section, "内置预设", canApply, action = ::openPresets)
        }
        addAction(section, "载入命名预设", canApply && namedCount > 0, reason = if (namedCount == 0) "暂无命名预设" else null, action = ::openLoad)
        if (quick) addAction(section, "载入临时存档并交换当前设置", canApply) { host.quickLoad(); refresh() }
        group(section, "保存配置")
        addAction(section, "保存命名预设", canApply, action = ::openSave)
        addAction(section, "临时保存当前机位", canApply) {
            host.quickSave()
            refresh()
            Toast.makeText(context, "已临时保存", Toast.LENGTH_SHORT).show()
        }
        group(section, "管理预设")
        addAction(section, "管理命名预设", canApply && (canDelete && namedCount > 0 || canUndo || canRedo || conflicts), reason = if (namedCount == 0) "暂无命名预设" else null, action = ::openLoadOptions)
        onBackup?.let { backup ->
            group(section, "备份")
            addAction(section, "导入调校", canApply) { backup(false) }
            addAction(section, "导出调校", canApply) { backup(true) }
        }
    }

    fun openMaintenance() {
        val scope = presentScope ?: return
        if (!permitted(scope = scope) || drag != null || appModal || numberInput != null || inlineFrame != null) return
        val panel = column()
        fun guarded(action: () -> Unit): () -> Unit = {
            closeAppDialog()
            closeInline()
            if (permitted(scope = scope)) action()
            refresh()
        }
        group(panel, "常用编辑")
        addAction(panel, "撤销", host.canUndo(), reason = "暂无记录", action = guarded { host.undo() })
        addAction(panel, "重做", host.canRedo(), reason = "暂无记录", action = guarded { host.redo() })
        group(panel, "恢复操作")
        addAction(panel, "重置为此机位默认调校", action = guarded {
            confirmProfile("重置为默认调校", "保存此机位的默认参数，关闭实验动态镜头。", "重置") {
                it.reset(presetAspect())
            }
        })
        addAction(panel, "恢复继承", !host.followsDefaults(), reason = "当前已继承", action = guarded {
            confirmProfile("恢复继承", "取消此机位的独立调校，跟随通用配置或游戏默认调校。", "恢复") {
                it.inherit()
            }
        })
        val other = listOfNotNull(
            ("处理配置冲突" to ::openConfigurationConflicts).takeIf { host.unresolvedConfigurations().isNotEmpty() },
            ("从本机旧版恢复当前机位" to { host.recoverLegacyProfile() }).takeIf { host.hasLegacyRecovery() },
            ("从本机旧版恢复命名预设" to ::openLegacyPresets).takeIf { host.legacyPresetNames().isNotEmpty() },
        )
        if (other.isNotEmpty()) {
            group(panel, "其他操作")
            other.forEach { (label, action) -> addAction(panel, label, action = guarded(action)) }
        }
        if (compact) showInlineMenu("历史与恢复", panel)
        else showAppDialog("历史与恢复", content = panel)
    }

    private fun openLoadOptions() {
        val choices = listOfNotNull(
            ("撤销预设改动" to { host.undoPreset() }).takeIf { host.canUndoPreset() },
            ("重做预设改动" to { host.redoPreset() }).takeIf { host.canRedoPreset() },
            ("删除命名预设" to ::openDeletePreset).takeIf { host.canDeletePresets() && host.savedNames().isNotEmpty() },
            ("处理预设同步冲突" to ::openPresetConflicts).takeIf { host.presetConflicts().isNotEmpty() },
        )
        openOptions("管理命名预设", choices)
    }

    private fun group(panel: LinearLayout, heading: String) {
        panel.addView(text(heading, 13, colors.secondary, bold = true).apply {
            androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
            setPadding(dp(10), dp(6), dp(10), dp(3))
        })
    }

    private fun actionButton(label: String, available: Boolean,
        reason: String? = null, action: () -> Unit) =
        button(if (!available && reason != null) "$label · $reason" else label, action).apply {
            isEnabled = available
            isSingleLine = false
            minimumHeight = dp(if (compact) 44 else 52)
            textSize = if (compact) 13f else 15f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(5), dp(10), dp(5))
            typeface = Typeface.DEFAULT
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(ViewGlass.tint(colors.accent, .14f)),
                ViewGlass.listSurface(context, colors), null,
            )
            setTextColor(ViewGlass.textColors(colors))
        }

    private fun addAction(
        panel: LinearLayout, label: String, available: Boolean = true,
        reason: String? = null, action: () -> Unit,
    ) {
        panel.addView(actionButton(label, available, reason, action),
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(2) })
    }

    private fun openPresets() {
        val choices = host.presets().map { preset -> preset.label to { applyPreset(preset) } }
        openOptions("应用到当前车型和机位", choices)
    }

    private fun applyPreset(preset: CameraPreset) {
        val caption = preset.label.substringBefore(" · ")
        val detail = if (host.supports(CameraField.ENABLED) && host.value(CameraField.ENABLED) != 1f &&
            preset != CameraPreset.STOCK && host.mode() != OTHER
        ) "此预设会启用动态镜头（实验）。" else "将整套预设应用到当前机位。"
        confirmProfile(caption, detail, "应用") { it.preset(preset, presetAspect()) }
    }

    private fun confirmProfile(
        title: String, message: String, label: String, prepare: (CameraObservedEdit) -> ConfigChange.Profile,
    ) {
        val scope = presentScope ?: return
        val observation = host.observeEdit() ?: return
        if (!permitted(scope = scope) || drag != null) return
        val change = prepare(observation)
        val detail = listOfNotNull(host.profileLabel(), message).joinToString("\n\n")
        val action = oneCameraConfirmation { host.confirmEdit(observation, change) }
        showConfirmation(title, detail, listOf(label to action), scope)
    }

    private fun showConfirmation(
        title: String, detail: String, choices: List<Pair<String, () -> Unit>>, scope: Scope,
    ) {
        if (compact) {
            openInlineOptions(title, choices, scope, detail)
            return
        }
        openAppOptions(title, choices, scope, detail)
    }

    fun openConfigurationConflicts() {
        openOptions("处理配置冲突", host.unresolvedConfigurations().map { payload ->
            host.recoveryLabel(payload) to {
                val scope = scopeNow()
                val retry = host.prepareConfigurationRetry(payload)
                val choices = listOfNotNull(
                    retry?.let { "以当前版本重新提交" to oneCameraConfirmation(it) },
                    "丢弃本机操作" to oneCameraConfirmation { host.discardConfiguration(payload) },
                )
                showConfirmation(host.recoveryLabel(payload), host.recoveryDetail(payload), choices, scope)
            }
        })
    }

    private fun openLegacyPresets() {
        openOptions("从本机旧版恢复命名预设", host.legacyPresetNames().map { name ->
            name to {
                openOptions(name, listOf("将本机预设保存到模块" to { host.recoverLegacyPreset(name) }))
            }
        })
    }

    private fun openOptions(title: String, options: List<Pair<String, () -> Unit>>) {
        val scope = presentScope ?: return
        if (!permitted(scope = scope) || drag != null || appModal || numberInput != null || inlineFrame != null ||
            options.isEmpty()) return
        if (compact) {
            openInlineOptions(title, options, scope)
            return
        }
        openAppOptions(title, options, scope)
    }

    private fun openAppOptions(title: String, choices: List<Pair<String, () -> Unit>>, scope: Scope, detail: String? = null) {
        showAppDialog(title, detail, choices = choices.map { (label, action) ->
            label to {
                closeAppDialog()
                if (permitted(scope = scope)) action()
                refresh()
            }
        })
    }

    private fun showAppDialog(
        title: String, detail: String? = null, content: View? = null,
        choices: List<Pair<String, () -> Unit>> = emptyList(), onDismiss: () -> Unit = ::closeAppDialog,
    ) {
        if (!isAttachedToWindow || appDialog == null) return
        appModal = true
        appModalGeneration++
        appDialog.invoke(CameraAppDialog(title, detail, content, choices, onDismiss))
    }

    private fun closeAppDialog() {
        if (!appModal) return
        appModal = false
        appModalGeneration++
        appDialog?.invoke(null)
    }

    private fun openInlineOptions(
        title: String,
        options: List<Pair<String, () -> Unit>>,
        scope: Scope,
        detail: String? = null,
    ) {
        val menu = column().apply {
            if (detail != null) addView(text(detail, 13, colors.secondary))
            options.forEach { (label, action) ->
                addAction(this, label) {
                    closeInline()
                    if (permitted(scope = scope)) action()
                    refresh()
                }
            }
        }
        showInlineMenu(title, menu)
    }

    private fun showInlineMenu(title: String, content: View) {
        val frame = ScrollView(context)
        frame.addView(column().apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            addView(line().apply {
                addView(text(title, 15, colors.ink), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(button("取消") { if (inlineFrame === frame) closeInline() }.apply {
                    styleToolbar(this, false)
                }, LayoutParams(dp(60), dp(44)))
            })
            addView(content)
        })
        showInline(frame)
    }

    private fun showInline(frame: ScrollView) {
        check(inlineFrame == null)
        stopContentMotion()
        stopHeightMotion()
        cancelPendingScroll()
        TransitionManager.endTransitions(this)
        inlineFrame = frame
        header.visibility = GONE
        tabBar.visibility = GONE
        scroller.visibility = GONE
        addView(frame, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        frame.isFocusableInTouchMode = true
        frame.requestFocus()
        if (Build.VERSION.SDK_INT >= 33) registerInlineBack()
        enterContent(frame, dp(8).toFloat(), duration = CameraMotion.menuMillis)
    }

    private fun closeInline(animate: Boolean = true) {
        val frame = inlineFrame ?: return
        stopContentMotion()
        TransitionManager.endTransitions(this)
        inlineFrame = null
        unregisterInlineBack?.invoke()
        unregisterInlineBack = null
        removeView(frame)
        header.visibility = VISIBLE
        tabBar.visibility = VISIBLE
        scroller.visibility = VISIBLE
        if (animate) enterContent(scroller, -dp(8).toFloat(), duration = CameraMotion.menuMillis)
    }

    @androidx.annotation.RequiresApi(33)
    private fun registerInlineBack() {
        val dispatcher = findOnBackInvokedDispatcher() ?: return
        val callback = OnBackInvokedCallback(::dismissInlineLayer)
        dispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
        unregisterInlineBack = { dispatcher.unregisterOnBackInvokedCallback(callback) }
    }

    private fun dismissInlineLayer() {
        closeInline()
        moreActions.requestFocus()
    }

    fun consumeInlineBack(event: KeyEvent): Boolean {
        if (inlineFrame == null || (event.keyCode != KeyEvent.KEYCODE_BACK && event.keyCode != KeyEvent.KEYCODE_ESCAPE)) return false
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) dismissInlineLayer()
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        consumeInlineBack(event) || super.dispatchKeyEvent(event)

    private fun beginPreview(pointer: Int): Boolean {
        if (!host.canPreview() || !host.canEdit() || drag != null || !isAttachedToWindow ||
            inlineFrame != null || numberInput != null) return false
        endPreview()
        previewScope = scopeNow()
        previewPointer = pointer
        compare.isPressed = pointer != MotionEvent.INVALID_POINTER_ID
        host.preview(true)
        if (pointer == MotionEvent.INVALID_POINTER_ID) postDelayed(timedPreviewEnd, 1150L)
        else postDelayed(renewPreview, 450L)
        refresh()
        return true
    }

    private fun endPreview() {
        if (previewScope == null) return
        previewScope = null
        previewPointer = MotionEvent.INVALID_POINTER_ID
        removeCallbacks(timedPreviewEnd)
        removeCallbacks(renewPreview)
        compare.isPressed = false
        compare.parent?.requestDisallowInterceptTouchEvent(false)
        host.preview(false)
    }

    private fun previewTouch(view: View, event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!beginPreview(event.getPointerId(0))) return false
                view.parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val index = event.findPointerIndex(previewPointer)
                if (index < 0 || event.getX(index) < 0 || event.getX(index) >= view.width ||
                    event.getY(index) < 0 || event.getY(index) >= view.height
                ) {
                    endPreview()
                    refresh()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> if (event.getPointerId(event.actionIndex) == previewPointer) {
                endPreview()
                refresh()
            }
            MotionEvent.ACTION_UP -> {
                val held = previewPointer != MotionEvent.INVALID_POINTER_ID
                endPreview()
                refresh()
                if (held) {
                    touchClick = true
                    try {
                        view.performClick()
                    } finally {
                        touchClick = false
                    }
                }
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_OUTSIDE -> {
                endPreview()
                refresh()
            }
        }
        return true
    }

    private fun openNumber(field: CameraField) {
        val scope = presentScope ?: return
        if (drag != null || !permitted(field, scope) || appModal || numberInput != null ||
            inlineFrame != null || !isAttachedToWindow) return
        val observation = host.observeEdit() ?: return
        val aspect = viewportAspect()?.takeIf { field == CameraField.FOV }
        val value = safeValue(field)
        val initial = if (!hasGameDefault(field) || value != 0f) value else {
            if (field == CameraField.FOV) host.gameFov()?.takeIf { it.isFinite() }?.let(field::normalize) else null
        }
        val draft = CameraNumericDraft(field, initial, aspect)
        val detail = when (field) {
            CameraField.FOV -> fovReadout(aspect)
            CameraField.FOV_START, CameraField.FOV_END -> "起点与终点至少相差 20 km/h"
            else -> ""
        }
        val range = editableMinimum(field)..editableMaximum(field)
        lateinit var input: CameraNumberInput
        input = CameraNumberInput(
            context, draft, colors, range, detail,
            onDismiss = { if (numberInput === input) closeNumber() },
            onApply = { next ->
                if (numberInput === input) {
                    val allowed = permitted(field, scope) && (aspect == null || viewportAspect() == aspect)
                    closeNumber()
                    if (allowed) observation.numeric(field, next)?.let { host.confirmEdit(observation, it) }
                    refresh()
                }
            },
        )
        numberInput = input
        numberField = field
        numberAspect = aspect
        try {
            input.show()
        } catch (failure: android.view.WindowManager.BadTokenException) {
            closeNumber(false)
            android.util.Log.w("AlaView", "The host window closed before numeric input could open", failure)
        }
    }

    private fun closeNumber(restoreFocus: Boolean = true) {
        val input = numberInput ?: return
        val field = numberField
        numberInput = null
        numberField = null
        numberAspect = null
        input.dismiss()
        if (restoreFocus) rows.firstOrNull { it.field == field }?.chip?.requestFocus()
    }

    private fun openSave() {
        val scope = presentScope ?: return
        if (permitted(scope = scope) && drag == null) openPresetForm("保存命名预设", scope)
    }

    private fun openLoad() {
        val scope = presentScope ?: return
        if (!permitted(scope = scope) || drag != null) return
        val names = host.savedNames().toTypedArray()
        if (names.isEmpty()) return
        openOptions("载入预设", names.map { name -> name to {
            val preset = host.namedPresetEdit(name)
            if (preset == null) Toast.makeText(context, "无法载入此预设", Toast.LENGTH_SHORT).show()
            else confirmProfile(name, "将所选预设应用到当前机位。", "载入") { it.load(preset) }
        } })
    }

    private fun openDeletePreset() {
        val scope = presentScope ?: return
        openOptions("选择要删除的预设", host.savedNames().mapNotNull { name ->
            val seen = host.presetVersion(name) ?: return@mapNotNull null
            name to {
                val observation = host.observeEdit()
                if (observation?.snapshot?.state?.version(CameraConfigurationReducer.presetKey(name)) == seen) {
                    confirmPresetChange("删除命名预设", name, "删除", scope) { done ->
                        host.confirmPresetEdit(checkNotNull(observation), ConfigChange.Preset(name, null), done)
                    }
                }
            }
        })
    }

    private fun openPresetConflicts() {
        val scope = presentScope ?: return
        openOptions("预设同步冲突", host.presetConflicts().mapNotNull { name ->
            val id = host.presetConflictId(name) ?: return@mapNotNull null
            name to {
                openOptions(name, listOf(
                    "用新名称保留本地预设" to { renamePresetConflict(name, id, scope) },
                    "放弃本地变更" to {
                        confirmPresetChange("放弃本地变更并使用模块预设", name, "使用模块预设", scope) { done ->
                            host.discardPresetConflict(name, id, done)
                        }
                    },
                ))
            }
        })
    }

    private fun renamePresetConflict(name: String, id: String, scope: Scope) {
        openPresetForm("用新名称保留本地预设", scope, name, id)
    }

    private fun openPresetForm(title: String, scope: Scope, conflictName: String? = null, conflictId: String? = null) {
        val input = EditText(context).apply {
            hint = if (conflictName == null) "预设名称" else "新的预设名称"
            setTextColor(colors.ink)
            setHintTextColor(colors.secondary)
            filters = arrayOf(InputFilter.LengthFilter(if (conflictName == null) 32 else 40))
            setSingleLine(true)
        }
        var part = CameraPart.ALL
        val form = column().apply { addView(input) }
        if (conflictName == null) {
            val parts = line()
            val choices = linkedMapOf(CameraPart.POSITION to "仅机位", CameraPart.ORIENTATION to "仅朝向",
                CameraPart.DYNAMICS to "仅动态", CameraPart.ALL to "全部")
            val buttons = mutableMapOf<CameraPart, Button>()
            choices.forEach { (next, label) ->
                val control = button(label) {
                    part = next
                    buttons.forEach { (kind, button) -> style(button, kind == part) }
                }
                buttons[next] = control
                style(control, next == part)
                parts.addView(control, LayoutParams(0, dp(48), 1f))
            }
            form.addView(parts)
        }
        val frame = if (compact) ScrollView(context).apply { addView(form) } else null
        var pending = false
        val generation = appModalGeneration + 1
        fun ownsForm() = if (frame != null) inlineFrame === frame else generation == appModalGeneration
        fun closeForm() {
            if (!ownsForm()) return
            if (frame != null) closeInline() else closeAppDialog()
        }
        val save: () -> Unit = save@{
            if (!permitted(scope = scope) || pending || !ownsForm()) return@save
            val name = input.text.toString().trim()
            if (name.isBlank()) { input.error = "请输入预设名称"; return@save }
            val done: (Boolean) -> Unit = { committed ->
                if (ownsForm()) {
                    if (committed) closeForm() else input.error = "预设操作失败"
                    pending = false
                    refresh()
                }
            }
            if (conflictName != null && conflictId != null) {
                pending = true
                host.renamePresetConflict(conflictName, name, conflictId, done)
            } else {
                val observation = host.observeEdit() ?: return@save
                val change = observation.save(name, part)
                if (host.presetVersion(name) != null) {
                    closeForm()
                    confirmPresetChange("覆盖命名预设", name, "覆盖", scope) { confirmed ->
                        host.confirmPresetEdit(observation, change, confirmed)
                    }
                } else {
                    pending = true
                    host.confirmPresetEdit(observation, change, done)
                }
            }
        }
        if (frame == null) showAppDialog(title, content = form, choices = listOf("保存" to save))
        else {
            form.setPadding(dp(8), dp(6), dp(8), dp(6))
            form.addView(text(title, 15, colors.ink, bold = true), 0)
            form.addView(line().apply {
                addView(button("取消", ::closeForm), LayoutParams(0, dp(48), 1f))
                addView(button("保存", save), LayoutParams(0, dp(48), 1f))
            })
            showInline(frame)
        }
    }

    private fun confirmPresetChange(
        title: String, name: String, label: String, scope: Scope, action: ((Boolean) -> Unit) -> Unit,
    ) {
        if (!permitted(scope = scope)) return
        val confirm = oneCameraConfirmation {
            action { committed ->
                if (isAttachedToWindow) {
                    if (!committed) Toast.makeText(context, "预设操作失败", Toast.LENGTH_SHORT).show()
                    refresh()
                }
            }
        }
        showConfirmation(title, name, listOf(label to confirm), scope)
    }

    private fun button(label: String, click: () -> Unit) = ViewGlass.button(context, label, colors, click)
    private fun style(button: Button, active: Boolean) = ViewGlass.style(button, active, colors)

    private fun styleTab(button: Button, active: Boolean) = ViewGlass.styleSegment(button, active, colors)

    private fun styleToolbar(button: Button, active: Boolean) {
        if (button.tag == active && button.background is android.graphics.drawable.InsetDrawable) return
        ViewGlass.style(button, active, colors, isAttachedToWindow && animationsEnabled())
        val horizontalInset = dp(if (compact) 2 else 4)
        val verticalInset = dp(if (compact) 8 else 12)
        button.background = android.graphics.drawable.InsetDrawable(
            button.background, horizontalInset, verticalInset, horizontalInset, verticalInset,
        )
    }

    private fun text(value: String, size: Int, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun setText(view: TextView, value: String) {
        if (view.text != value) view.text = value
    }

    private fun column() = LinearLayout(context).apply { orientation = VERTICAL }
    private fun line() = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private fun safeValue(field: CameraField) = host.value(field).takeIf { it.isFinite() }
        ?.let {
            if (hasGameDefault(field) && it == 0f) 0f else it.coerceIn(minimum(field), field.max)
        } ?: if (hasGameDefault(field)) 0f else minimum(field)

    private fun hasGameDefault(field: CameraField) = field == CameraField.FOV || field == CameraField.NEAR
    private fun minimum(field: CameraField) = when (field) {
        CameraField.FOV -> 10f
        CameraField.NEAR -> 0.02f
        else -> field.min
    }
    private fun editableMinimum(field: CameraField) = if (field == CameraField.FOV_END)
        maxOf(field.min, safeValue(CameraField.FOV_START) + FOV_RANGE_MIN_GAP) else minimum(field)
    private fun editableMaximum(field: CameraField) = if (field == CameraField.FOV_START)
        minOf(field.max, safeValue(CameraField.FOV_END) - FOV_RANGE_MIN_GAP) else field.max
    private fun defaultHandle(field: CameraField) =
        if (field == CameraField.FOV) host.gameFov()?.takeIf { it.isFinite() } ?: 60f
        else host.gameNear()?.takeIf { it.isFinite() } ?: 0.1f
    private fun stepCount(field: CameraField) = ((field.max - minimum(field)) / field.step).roundToInt()
    private fun stepValue(field: CameraField, index: Int): Float =
        (minimum(field).toString().toBigDecimal() + field.step.toString().toBigDecimal() *
            index.coerceIn(0, stepCount(field)).toBigDecimal()).toFloat()
    private fun stepIndex(field: CameraField, value: Float) =
        ((value - minimum(field)) / field.step).roundToInt().coerceIn(0, stepCount(field))

    private fun sliderCount(field: CameraField) = when (field) {
        in axes -> 200
        CameraField.FOV -> (field.max - minimum(field)).roundToInt()
        else -> stepCount(field)
    }

    private fun fineAxisRange() = if (focusPreset(host.mode()) == null) .28f else .072f

    private fun sliderIndex(field: CameraField, value: Float): Int = when (field) {
        in axes -> {
            val magnitude = abs(value).coerceAtMost(field.max)
            val fineRange = fineAxisRange()
            val ratio = if (magnitude <= fineRange) {
                AXIS_FINE_SHARE * magnitude / fineRange
            } else {
                AXIS_FINE_SHARE + (1f - AXIS_FINE_SHARE) *
                    sqrt((magnitude - fineRange) / (field.max - fineRange))
            }
            (100f + value.sign * ratio * 100f).roundToInt()
        }
        CameraField.FOV -> (value - minimum(field)).roundToInt().coerceIn(0, sliderCount(field))
        else -> stepIndex(field, value)
    }

    private fun sliderValue(field: CameraField, progress: Int): Float = when (field) {
        in axes -> {
            val signedRatio = (progress - 100) / 100f
            val ratio = abs(signedRatio)
            val fineRange = fineAxisRange()
            val magnitude = if (ratio <= AXIS_FINE_SHARE) {
                fineRange * ratio / AXIS_FINE_SHARE
            } else {
                val tail = (ratio - AXIS_FINE_SHARE) / (1f - AXIS_FINE_SHARE)
                fineRange + (field.max - fineRange) * tail * tail
            }
            field.normalize(signedRatio.sign * magnitude)
        }
        CameraField.FOV -> minimum(field) + progress
        else -> field.normalize(minimum(field) + progress * field.step)
    }

    private fun viewportAspect(): Double? {
        val root = rootView
        if (root.width <= 0 || root.height <= 0) return null
        return root.width.toDouble() / root.height
    }

    private fun presetAspect(): Double? = viewportAspect()?.takeIf { compact } ?: resources.displayMetrics.let {
        val shorter = minOf(it.widthPixels, it.heightPixels)
        if (shorter > 0) maxOf(it.widthPixels, it.heightPixels).toDouble() / shorter else null
    }
    private fun fovReadout(aspect: Double?): String {
        val field = CameraField.FOV
        val original = host.gameFov()?.let { "原厂垂直 ${cameraNumericNumber(field, it)}°" }
        val active = host.effectiveFov() ?: return original.orEmpty()
        val vertical = "当前垂直 ${cameraNumericNumber(field, active)}°"
        val horizontal = aspect?.let { "按窗口比例换算水平约 ${cameraNumericNumber(field, convertFov(active, it))}°" }
        return listOfNotNull(original, vertical, horizontal)
            .joinToString("\n")
    }

    private companion object {
        const val AXIS_FINE_SHARE = .72f
        val axes = setOf(CameraField.X, CameraField.Y, CameraField.Z)
    }
}
