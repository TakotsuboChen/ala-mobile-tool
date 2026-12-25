package tools.alamobile.mod.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import tools.alamobile.mod.NativeBridge
import tools.alamobile.mod.config.ModConfig
import tools.alamobile.mod.util.Logger
import kotlin.math.abs
import kotlin.math.pow

/**
 * Vertical pedal overlay view. Supports three topologies via [PedalRole]:
 *
 * - SINGLE: one view split into throttle (top) + brake (bottom) around
 *   [ModConfig.Settings.pedalTransition]; deadzone applies around the
 *   transition line. Finger at the top = full throttle, at the bottom =
 *   full brake.
 * - THROTTLE: dedicated full-travel throttle view. Finger at top = full
 *   throttle, at bottom = zero. No transition, no deadzone. Direction
 *   reversible via [ModConfig.Settings.pedalInvert] (inverted: finger
 *   bottom = full, fills top-down).
 * - BRAKE: dedicated full-travel brake view. Finger at bottom = full
 *   brake, at top = zero. No transition, no deadzone. Direction
 *   reversible via [ModConfig.Settings.pedalInvert] (default fills
 *   bottom-up like throttle; inverted fills top-down).
 *
 * The response curve (linear / custom control point) is applied
 * on top of the raw travel; SINGLE applies throttleCurve on the throttle
 * half and brakeCurve on the brake half, DUAL applies the matching curve
 * to each dedicated view.
 */
class PedalOverlayView(
    context: Context,
    private val settings: ModConfig.Settings = ModConfig.Settings(
        // 仅在未显式传 settings 时生效（OverlayManager 三处调用点都显式传）。
        // pedalMode 引用 Defaults 单一事实源，避免与配置默认值漂移。
        pedalMode = ModConfig.DEFAULT_PEDAL_MODE,
        enableAutoDrs = true,
        disableAutoGear = false,
        enableManualShift = false,
        enableUnlock = ModConfig.DEFAULT_ENABLE_UNLOCK,
        pedalDeadzone = 0.05f,
        pedalTransition = 0.5f,
        brakeTransition = 0.2f,
        throttleTransition = 0.2f,
        pedalPriority = ModConfig.PedalPriority.BRAKE_VALUE,
        pedalInvert = ModConfig.PedalInvert.OFF,
        throttleCurve = ModConfig.PedalCurve.LINEAR,
        brakeCurve = ModConfig.PedalCurve.LINEAR,
        throttleCurvePoints = emptyList(),
        brakeCurvePoints = emptyList()
    ),
    private val role: PedalRole = PedalRole.SINGLE,
    private val position: OverlayPosition = settings.pedalPosition
) : View(context) {

    enum class PedalRole { SINGLE, THROTTLE, BRAKE }

    companion object {
        private const val TAG = "AlaMobileTool"

        // 双源坐标交叉校验阈值：raw 通道（getRawY，mRawTransform 管道）与
        // transform 通道（getY + getLocationOnScreen）正常恒等——两套原点间
        // 的标准换算。MIUI 15 实测（2026-08 复现日志）第二指按下时窗口副本
        // rawY 被间歇注入 +(另一指 y − 屏高) 偏移（1080px 级），mTransform
        // 通道不受影响。分叉超 SWITCH 阈值判污染帧 → 切换到 transform 通道
        // 继续输出（源切换而非冻结旧值，踏板仍精确跟手）；超 LOG 阈值先记录。
        // SWITCH 阈值远小于实测污染偏移、远大于窗口动画等瞬态分叉，不会误切。
        private const val MISMATCH_LOG_PX = 20f
        private const val MISMATCH_SWITCH_PX = 100f

        // 双踏板模式跨 view 仲裁：油门和刹车是两个独立 view，各自 onTouchEvent
        // 独立调 NativeBridge.setThrottle/setBrake。两指同时按下时，native 层
        // throttle/brake 字段虽不互覆盖，但游戏逻辑不允许两者同时非零（否则
        // "只有先按着的生效"——油门和刹车互相抵消）。这里持共享 raw 值，每次
        // 任意 view 更新都调 arbitrate() 按 [PedalPriority] 策略仲裁：
        //   FIRST_PRESSED：最早持续按住的踏板优先，抬起后另一踏板接管
        //   LAST_TOUCHED：最新触摸的踏板优先
        //   ALWAYS_THROTTLE：油门有值时始终屏蔽刹车
        //   ALWAYS_BRAKE：刹车有值时始终屏蔽油门
        //   THROTTLE_VALUE：throttle ≥ throttleTransition → 油门优先屏蔽刹车
        //   BRAKE_VALUE：brake ≥ brakeTransition → 刹车优先屏蔽油门
        // 屏蔽只作用于 mapped/native；raw 仍跟手绘制（视觉反馈手指位移）。
        @Volatile private var sharedRawThrottle = 0f
        @Volatile private var sharedRawBrake = 0f
        @Volatile private var sharedBrakeTransition = 0.2f
        @Volatile private var sharedThrottleTransition = 0.2f
        @Volatile private var sharedPedalPriority = ModConfig.PedalPriority.BRAKE_VALUE
        // FIRST_PRESSED / LAST_TOUCHED 策略的时序状态（跨 view 共享）。
        @Volatile private var sharedFirstPressed: PedalRole? = null
        @Volatile private var sharedLastTouched: PedalRole? = null
        // 仲裁后的 mapped 值，双踏板两 view 共享——谁 update 谁送 native，
        // 但值由 arbitrate() 决定，避免"后按者覆盖"导致先按者失效。
        @Volatile private var arbitratedThrottle = 0f
        @Volatile private var arbitratedBrake = 0f

        // 各 view 自己的曲线输出（**未仲裁**）：油门 view 写 sharedThrottleMapped，
        // 刹车 view 写 sharedBrakeMapped。仲裁时读这两个值算出完整一对——这是
        // "能屏蔽、也能解屏蔽"的前提（见 arbitrateDual 注释）。
        @Volatile private var sharedThrottleMapped = 0f
        @Volatile private var sharedBrakeMapped = 0f
    }

    // 层内绘制全部用不透明色；控件透明度由 layerPaint 在合成时统一
    // 应用（见 onDraw 注释——半透明必须以整层 alpha 承担，逐像素
    // 半透明会让"边框遮盖填充溢出"失效）。
    private val throttlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0, 255, 0)
    }
    private val brakePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 0, 0)
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = settings.overlayBorderWidth * resources.displayMetrics.density
    }
    // 边框环（drawDoubleRoundRect FILL 模式，API 29+）。
    private val borderFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    // 双踏板模式下在控件居中位置竖排标注的「油门」/「刹车」。SINGLE 不用。
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 48f
        textAlign = Paint.Align.CENTER
    }
    // 整层合成透明度（overlayAlpha → paint alpha）。
    private val layerPaint = Paint().apply {
        alpha = alphaOf(settings.overlayAlpha)
    }

    // 边框环的内外边界（preallocate 避免每帧分配，DRRect 用）。
    private val outerRect = RectF()
    private val innerRect = RectF()

    // 输入是"透明度"比例（0=不透明，1=完全透明），返回 paint alpha 值。
    private fun alphaOf(transparency: Float): Int = ((1f - transparency.coerceIn(0f, 1f)) * 255f).toInt()

    private fun cornerRadiusPx(): Float {
        val ratio = settings.overlayCornerRadius.coerceIn(0f, 1f)
        if (ratio <= 0f) return 0f
        return ratio * (minOf(width, height) / 2f)
    }

    // raw = 手指实际位移归一值（0..1），用于 onDraw 绘制，保证视觉跟手。
    private var rawThrottle = 0f
    private var rawBrake = 0f
    // 是否显示「油门」/「刹车」居中标识。**只在编辑模式显示**——平时玩游戏
    // 不需要这两字遮住踏板，OverlayManager 进出编辑模式时翻转它。
    private var editLabels = false

    /**
     * 翻转「油门」/「刹车」标识的可见性（编辑模式专用）。
     * 状态未变化时直接返回，避免每帧 syncEditMode 都触发重绘。
     */
    fun setEditLabelsVisible(visible: Boolean) {
        if (editLabels == visible) return
        editLabels = visible
        invalidate()
    }
    // mapped = 曲线变换后送 native 的值（0..1），可能 raw≠mapped。
    private var mappedThrottle = 0f
    private var mappedBrake = 0f

    // 上次实际送 native / 绘制的值（NaN = 尚未送过，强制首帧必发）。
    // 值不变早退（2026-09-09 卡顿排查）：手指静止按住时 MOVE 事件仍以触摸
    // 采样率到达，旧实现每事件都走 JNI 双调用 + invalidate → saveLayer
    // 离屏合成。反馈用户设备（rawY 通道 100% 被注入偏移 + 疑似高触摸采样率）
    // 上该路径成为主线程热点。raw/mapped 与上次完全一致 → 绘制结果与
    // native 状态均不变，跳过两者。rebuild 重建 view 后新实例 sentinel=NaN
    // 首帧必发，与 native 现状对齐。
    private var lastSentThrottle = Float.NaN
    private var lastSentBrake = Float.NaN
    private var lastDrawnThrottle = Float.NaN
    private var lastDrawnBrake = Float.NaN

    // invalidate 合并到 vsync 帧边界（2026-09-09 卡顿排查·锁30fps 定案）：
    // 旧实现 invalidate 跟随触摸事件率（电竞屏 360Hz 逐事件派发），每个显示
    // 帧触发多次 saveLayer 离屏重绘 + RenderThread 唤醒，游戏 Surface 合成
    // 节奏被持续扰动 → SurfaceFlinger 帧率仲裁失稳（Scene CSV：掉帧→锁30
    // ↔ 恢复 60 横跳，全程 CPU/GPU 空闲）。改为：MOVE 只更新值，绘制请求经
    // postOnAnimation 在下一帧边界合并（同帧多个事件只 invalidate 一次），
    // 与系统 UI 框架的标准绘制节奏一致。JNI 送值不延迟（输入不能等 vsync）。
    private var invalidatePending = false
    private var attachedToWindow = false

    private fun scheduleDraw() {
        if (invalidatePending) return
        invalidatePending = true
        postOnAnimation {
            invalidatePending = false
            if (attachedToWindow) invalidate()
        }
    }

    // Active pointer 跟踪：记录当前控制踏板的手指 pointerId，
    // 防止其他手指的触摸事件干扰踏板值。详见 onTouchEvent。
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    // ── 触摸诊断日志（多指漂移排查，无条件写入导出日志）──
    // MOVE 节流状态（实例级，DUAL 两 view 各自节流）：最近一次 MOVE 日志的
    // 归一 t 与时间戳。滑动按行程采样（>2%），静止时 500ms 心跳——心跳能
    // 揭示"手指没动值在变"的竞态。
    private var diagLastT = -1f
    private var diagLastLogMs = 0L
    // 双源分叉观测：累计污染帧数（进日志统计总量）与上次日志时间（节流）。
    private var mismatchCount = 0L
    private var mismatchLastLogMs = 0L

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attachedToWindow = true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        attachedToWindow = false
        invalidatePending = false
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val corner = cornerRadiusPx()
        val hasBorder = settings.overlayBorderWidth > 0f
        val sw = if (hasBorder) borderPaint.strokeWidth else 0f
        // 半透明实现：层内全部用不透明色绘制，控件透明度由 layer alpha
        // 在合成时统一承担。层内恢复不透明时代的遮盖特权——填充比边框
        // 内缘多溢出 1.5px 伸进边框区（fillInset = sw - 1.5f，注意方向：
        // 内缩量变小 = 伸进边框，写反成 sw + 1.5 会在边框内缘与填充之间
        // 留下 1.5px 透明带，形成均匀大缝——实测踩过）。溢出垫住边框内
        // 边缘渐变带（缝隙处露颜色而非背景），不透明边框实体又完全盖住
        // 溢出（无重合）。任何渲染路径（STROKE/DRRect/drawRoundRect）的
        // 圆弧 coverage 亚像素偏差都只造成颜色过渡，不产生透背景的缝隙。
        // 历史教训（逐像素半透明下全部失败）：
        // ① clipPath + 1.5px 溢出——半透明边框盖不住溢出，同像素叠加
        //   重合可见；
        // ② Path.op 精确内缩——drawPath 圆弧 AA 与 STROKE 不同源，缝；
        // ③ DRRect 环 + 精确内缩——环与填充是两次独立绘制，渐变
        //   coverage 互补 ≠ over 合成 alpha 互补（c + (1-c)² < 1），
        //   圆角仍有亚像素透明缝（实机截图证实）。
        val fillInset = if (hasBorder) (sw - 1.5f).coerceAtLeast(0f) else 0f
        val fc = (corner - fillInset).coerceAtLeast(0f)

        val sc = canvas.saveLayer(0f, 0f, w, h, layerPaint)

        // 行程带裁剪后画完整控件圆角矩形（溢出藏在边框下）——手指摸到
        // 哪，填充到哪，视觉跟手。mapped 值只送 native，不影响视觉。
        fun drawBand(top: Float, bottom: Float, paint: Paint) {
            canvas.save()
            canvas.clipRect(0f, top, w, bottom)
            canvas.drawRoundRect(fillInset, fillInset, w - fillInset, h - fillInset, fc, fc, paint)
            canvas.restore()
        }

        when (role) {
            PedalRole.SINGLE -> {
                val centerY = h * settings.pedalTransition
                drawBand(centerY - centerY * rawThrottle, centerY, throttlePaint)
                drawBand(centerY, centerY + (h - centerY) * rawBrake, brakePaint)
            }
            PedalRole.THROTTLE -> {
                // 默认（pedalInvert 不含 throttle）：raw=1-t（手指顶部=满油门）。
                // 绿色锚在底部，随 raw 增大从底部向上生长——手指往顶部拉
                // 绿色从底往上涨到手指位置，"从下往上拉"。
                // 反转（pedalInvert 含 throttle）：raw=t（手指底部=满油门）。
                // 绿色锚在顶部，随 raw 增大从顶部向下生长——手指往底部拉
                // 绿色从顶往下涨到手指位置，"从上往下拉"。
                if (settings.pedalInvert.invertThrottle) {
                    drawBand(0f, h * rawThrottle, throttlePaint)
                } else {
                    drawBand(h - h * rawThrottle, h, throttlePaint)
                }
            }
            PedalRole.BRAKE -> {
                // 默认（pedalInvert 不含 brake）：raw=1-t（手指顶部=满刹车）。
                // 红色锚在底部，随 raw 增大从底部向上生长——手指往顶部拉
                // 红色从底往上涨到手指位置，"从下往上拉"。
                // 反转（pedalInvert 含 brake）：raw=t（手指底部=满刹车）。
                // 红色锚在顶部，随 raw 增大从顶部向下生长——手指往底部拉
                // 红色从顶往下涨到手指位置，"从上往下拉"。
                // 两种方向 raw 都送 native mapped，游戏内输入同步反转。
                if (settings.pedalInvert.invertBrake) {
                    drawBand(0f, h * rawBrake, brakePaint)
                } else {
                    drawBand(h * (1f - rawBrake), h, brakePaint)
                }
            }
        }

        // 边框最后画在填充之上（层内不透明，环实体区完全遮盖填充溢出）。
        // API 29+ 用 drawDoubleRoundRect 环带（内边缘 = sw，与溢出填充的
        // 渐变带重叠、被垫实）；API 26-28 无此 API，回退 STROKE。
        if (hasBorder) {
            if (Build.VERSION.SDK_INT >= 29) {
                val bc = (corner - sw).coerceAtLeast(0f)
                outerRect.set(0f, 0f, w, h)
                innerRect.set(sw, sw, w - sw, h - sw)
                canvas.drawDoubleRoundRect(outerRect, corner, corner, innerRect, bc, bc, borderFillPaint)
            } else {
                val inset = sw / 2f
                val bc = (corner - inset).coerceAtLeast(0f)
                if (corner > 0f) {
                    canvas.drawRoundRect(inset, inset, w - inset, h - inset, bc, bc, borderPaint)
                } else {
                    canvas.drawRect(inset, inset, w - inset, h - inset, borderPaint)
                }
            }
        }

        // ⚠️ 结束 saveLayer 之后再画「油门」/「刹车」标识——它在 layer 内画的话
        // 会连透明度设置一起承担（用户要求标识始终不透明）。layerPaint 的
        // alpha 是整层合成参数（见类注释），restoreToCount 之前画的任何东西
        // 都受它影响，包括文字。
        canvas.restoreToCount(sc)

        // 双踏板模式（THROTTLE/BRAKE）：**仅编辑模式**下在控件居中位置竖排
        // 标注角色名，帮助用户在编辑时分辨哪个是油门哪个是刹车。平时游玩
        // 不显示——两字白字压在踏板上是纯干扰。单踏板一个控件兼管两者，不标。
        val label = when (role) {
            PedalRole.THROTTLE -> if (editLabels) "油门" else null
            PedalRole.BRAKE -> if (editLabels) "刹车" else null
            PedalRole.SINGLE -> null
        }
        if (label != null) {
            val cx = w / 2f
            val cy = h / 2f
            // 竖排 = 逐字沿垂直方向堆叠，整串文字以控件中心为几何中心。
            val n = label.length
            val lineH = labelPaint.textSize * 1.15f
            for (i in 0 until n) {
                val baseline = cy + (i - (n - 1) / 2f) * lineH + labelPaint.textSize / 2f
                canvas.drawText(label[i].toString(), cx, baseline, labelPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                // 新触摸流重新校验坐标源：sticky 污染状态清零，DOWN 帧必走
                // 一次完整双源校验（含 getLocationOnScreen），既刷新 loc 缓存
                // 又给"污染消失"的设备解除 sticky 的机会。
                stickyRawPolluted = false
                // DOWN 打布局对比：view 实际屏幕位置 vs 配置换算位置。共存版
                // pairip 壳可能反复 relayout 移动 view——若两者不一致，
                // rawY−配置topPx 的换算基准失真，踏板值随 relayout 漂移。
                // 该日志直接证实/证伪布局漂移假设。
                logEvent(event, "DOWN", layoutDiag())
                updateValuesFromPointer(event)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                updateValuesFromPointer(event)
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                // 新手指按下，不改变 active pointer——踏板始终由第一指控制。
                // 消费事件避免落入 super（返回 false 可能导致系统误判）。
                logEvent(event, "POINTER_DOWN",
                    "newId=${event.getPointerId(event.actionIndex)} → keep active")
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                // 如果抬起的是 active pointer（控制踏板的手指）→ 重置踏板；
                // 非 active pointer 抬起 → 忽略，不影响踏板值。
                val pointerId = event.getPointerId(event.actionIndex)
                val isActive = pointerId == activePointerId
                logEvent(event, "POINTER_UP",
                    "upId=$pointerId ${if (isActive) "→ RESET" else "→ ignore"}")
                if (isActive) {
                    resetPedalState()
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                logEvent(event,
                    if (event.actionMasked == MotionEvent.ACTION_CANCEL) "CANCEL" else "UP",
                    "→ RESET")
                resetPedalState()
                activePointerId = MotionEvent.INVALID_POINTER_ID
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    // 触摸诊断日志 helper（无条件写入导出日志）：低频事件
    //（DOWN/POINTER_*/UP/CANCEL）全打。
    private fun logEvent(event: MotionEvent, action: String, extra: String) {
        Logger.i("pedal[$role] $action activeId=$activePointerId ptrCount=${event.pointerCount} $extra")
    }

    // 布局诊断：view 实际屏幕位置/尺寸。编辑模式拖拽/缩放后构造时快照
    // [position] 会过期，**运行时布局才是触摸值换算的基准**（见
    // updateValuesFromPointer），故这里只报 live 值，不再与快照对拍
    // （对拍结果必然"不一致"，是噪声不是信号）。
    private fun layoutDiag(): String {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return "onScreen=(${loc[0]},${loc[1]}) size=${width}x$height basis=live"
    }

    // 用 active pointer 的屏幕绝对坐标重建相对坐标（基准 = 运行时布局）。
    // 不能用 event.getY() 直接当相对值（相对 view 左上角）：共存版被 pairip
    // 壳反复 relayout，view 实际位置漂移，相对坐标跟着跳，归一化后
    // throttle/brake 值抖动。故这里用屏幕绝对坐标减去**运行时**布局 top。
    //
    // ⚠️ 早期实现用的是构造时快照 [position]（配置值 topPx/heightPx）而非运行时
    // 布局：那是 8 月为绕开 pairip relayout 漂移引入的，但 pairip relayout 假设
    // 随后被 DOWN 布局对比日志证伪（三次 onScreen 完全一致），而它留下的副作用
    // 是——编辑模式拖拽/缩放后快照不更新，判定基准永远停在原位（见
    // updateValuesFromPointer 的坐标基准注释）。现改回运行时布局，与 onDraw 同源。
    //
    // 用 findPointerIndex(activePointerId) 而非 getRawY(0)：多指按下/抬起时
    // pointer index 会重新排列，index 0 可能不是控制踏板的手指，导致踏板值
    // 跳到其他手指的位置（如另一指点空白处时踏板飘到 100% 油门）。
    //
    // 2026-08 复现日志更新：布局漂移（pairip relayout）经 DOWN 三次布局对比
    // 证伪（三次完全一致），而 raw 通道本身被污染（第二指按下时窗口副本
    // rawY 被间歇注入偏移）。因此坐标源改为下方的双源交叉校验——yOnScreen
    // 既兼容 relayout 防御（实时布局跟随实际位置），又承担污染 fallback。
    private fun updateValuesFromPointer(event: MotionEvent) {
        if (activePointerId == MotionEvent.INVALID_POINTER_ID) return
        val pointerIndex = event.findPointerIndex(activePointerId)
        if (pointerIndex == -1) {
            // 理论不可达（active pointer 抬起会走 POINTER_UP/UP 分支并先清
            // activePointerId）。真出现说明事件流被系统重排——多指漂移的
            // 重要线索，无条件打。
            Logger.i("pedal[$role] MOVE activeId=$activePointerId NOT_FOUND ptrCount=${event.pointerCount}")
            return
        }
        // ⚠️ 坐标基准必须取**运行时布局**，不能取构造时快照的 [position]：
        // 编辑模式拖拽/缩放后只改 target 的 layoutParams，快照不变——用快照
        // 换算会让"视觉已移动、判定基准仍停在原位"，表现为点新位置没反应、
        // 点旧位置反而给油（实机 2026-10-04）。
        //
        // 双源坐标交叉校验（校验的是两套坐标通路的一致性，与运动方向、大小、
        // 速度完全正交——直接按满/快速拉动两源同步变化，天然放行，零误杀）。
        // rawY 走 mRawTransform 管道；yOnScreen 走 mTransform + 实时布局 top。
        // 分叉超 SWITCH 阈值 → 判污染帧，改用 yOnScreen 继续输出（官方文档：
        // getY 正确处理这些场景；源切换后踏板仍精确跟手）。仅超 LOG 阈值 →
        // 只记日志沿用 rawY（现状行为，保守不动值）。
        //
        // ⚠️ getLocationOnScreen 是 binder IPC（走 WindowSession），反馈用户
        // 设备（2026-09-09 Scene CSV + 日志定案）rawY 通道被恒定注入 −屏高
        // 偏移，每一帧都命中 switch 分支 → 每帧两次 IPC。该设备 CPU 明明
        // 不忙（Scene 实测 ~37%）却持续掉帧，IPC 偶发长阻塞是头号嫌疑。
        // 记忆化：一旦切换（sticky），后续帧直接用 yOnScreen 通道，
        // loc 缓存复用——只在「DOWN 新触摸」和「切换后分叉消失」（设备
        // 恢复正常管道，如 ROM 关高刷/游戏模式）时重新校验。sticky 状态
        // 下若 getY 本身也漂移（罕见：transform 管道被污染），分叉检测
        // 仍保留——重取 loc 校验一次，防止缓存过期。
        val rawY = event.rawYAt(pointerIndex)
        val sticky = stickyRawPolluted
        // 零分配热路径：loc 用实例级复用缓冲（高采样率设备 360Hz 逐事件派发，
        // 每事件一个 IntArray 会喂 GC——GC 线程与主线程抢大核 = 偶发掉帧）。
        val loc = scratchLocation
        if (!sticky) {
            getLocationOnScreen(loc)
        } else {
            loc[0] = cachedLocation[0]; loc[1] = cachedLocation[1]
        }
        val yOnScreen = event.getY(pointerIndex) + loc[1]
        val rawX = event.rawXAt(pointerIndex)
        val xOnScreen = event.getX(pointerIndex) + loc[0]
        // 运行时布局为基准（见上方注释）：布局已完成时一律信布局，仅在未布局
        // （首帧 width==0）时回退快照 [position]，与 onDraw 的判据同源。
        // top 用 getLocationOnScreen 的屏幕 y（与 rawY 同为屏幕绝对坐标，
        // 父容器原点非 0 时也正确；本次已取，零额外开销）。
        val laidOut = width > 0 && height > 0
        val viewTop = if (laidOut) loc[1] else position.topPx(resources.displayMetrics.heightPixels)
        val viewHeight =
            (if (laidOut) height else position.heightPx(context, resources.displayMetrics.heightPixels)).toFloat()
        // range in-check 改裸比较：`in 0f..X` 每次创建 ClosedFloatingPointRange
        // 对象，同上属热路径隐藏分配。
        val absDiff = abs(rawY - yOnScreen)
        var relativeYForDiag = 0f
        if (absDiff <= MISMATCH_LOG_PX) {
            // 两源一致：正常路径。若处于 sticky（污染消失），重取一次 loc
            // 确认后解除 sticky——回到零 IPC 快路径。
            if (sticky) {
                getLocationOnScreen(scratchLocation2)
                cachedLocation[0] = scratchLocation2[0]; cachedLocation[1] = scratchLocation2[1]
                val freshY = event.getY(pointerIndex) + scratchLocation2[1]
                if (abs(rawY - freshY) <= MISMATCH_LOG_PX) {
                    stickyRawPolluted = false
                }
            }
            relativeYForDiag = rawY - viewTop
        } else {
            val switched = absDiff > MISMATCH_SWITCH_PX
            relativeYForDiag = (if (switched) yOnScreen else rawY) - viewTop
            if (switched && !sticky) {
                stickyRawPolluted = true
                cachedLocation[0] = loc[0]; cachedLocation[1] = loc[1]
            }
            logMismatch(event, pointerIndex, rawY, rawX, xOnScreen, yOnScreen, loc, switched)
        }
        updateValues(relativeYForDiag, viewHeight)
        diagMaybeLogMove(pointerIndex, relativeYForDiag, viewHeight)
    }

    // sticky 污染状态（实例级，DUAL 两 view 各自独立）：一旦某帧判定 raw
    // 通道被污染（switch=true），后续帧跳过 getLocationOnScreen IPC，
    // 直接用缓存的 loc 走 yOnScreen 通道（见 updateValuesFromPointer 注释）。
    @Volatile private var stickyRawPolluted = false
    private val cachedLocation = IntArray(2)
    // 触摸热路径复用缓冲（零分配）。仅主线程 onTouchEvent 访问，无需同步。
    private val scratchLocation = IntArray(2)
    private val scratchLocation2 = IntArray(2)

    // RAW_MISMATCH 诊断日志：全通道一次打齐，供下一轮日志裁决污染层级——
    //   rawX 与 xT 同步分叉 → PointerCoords 本体被改（mTransform 也脏）；
    //   仅 y 分叉 → mRawTransform（compat-raw transform 管道）被注入。
    // 节流 500ms；mismatchCount 累计进日志便于统计污染总量。
    private fun logMismatch(
        event: MotionEvent,
        pointerIndex: Int,
        rawY: Float,
        rawX: Float,
        xOnScreen: Float,
        yOnScreen: Float,
        loc: IntArray,
        switched: Boolean
    ) {
        mismatchCount++
        val now = SystemClock.uptimeMillis()
        if (now - mismatchLastLogMs < 500L) return
        mismatchLastLogMs = now
        Logger.i(
            "pedal[$role] RAW_MISMATCH n=$mismatchCount switch=$switched " +
                "rawY=$rawY yT=$yOnScreen rawX=$rawX xT=$xOnScreen " +
                "idx=$pointerIndex ptc=${event.pointerCount} loc=(${loc[0]},${loc[1]}) " +
                "screenH=${resources.displayMetrics.heightPixels}"
        )
    }

    // MOVE 高频（60Hz+）节流：t 变化超 2% 或距上条 ≥500ms 才打。
    // 记录 rawY → relY → t → raw/mapped 值的完整换算链，配合 DOWN 的
    // 布局对比日志可定位漂移发生在哪一环。
    private fun diagMaybeLogMove(pointerIndex: Int, relativeY: Float, viewHeight: Float) {
        val t = if (viewHeight > 0f) relativeY / viewHeight else 0f
        val now = SystemClock.uptimeMillis()
        if (abs(t - diagLastT) <= 0.02f && now - diagLastLogMs < 500L) return
        diagLastT = t
        diagLastLogMs = now
        Logger.i(
            "pedal[$role] MOVE idx=$pointerIndex relY=$relativeY " +
                "thr=$rawThrottle brk=$rawBrake " +
                "mappedT=$mappedThrottle mappedB=$mappedBrake"
        )
    }

    // 重置踏板值到零，并同步清理双踏板共享状态。
    private fun resetPedalState() {
        rawThrottle = 0f
        rawBrake = 0f
        mappedThrottle = 0f
        mappedBrake = 0f
        // 双踏板：本 view 抬起要同步清共享 raw，否则另一指还在屏上时
        // 仲裁仍用旧 raw 误判。mapped 由另一 view 下次 MOVE 重新仲裁。
        if (role == PedalRole.THROTTLE) {
            sharedRawThrottle = 0f
            // 曲线输出同步归零——否则另一 view 下次仲裁会拿这个陈旧值把已松开的
            // 油门"复原"送出去（重建式仲裁的代价，必须与 raw 一起清）。
            sharedThrottleMapped = 0f
            arbitratedThrottle = 0f
            // FIRST_PRESSED：油门抬起时清记录，让刹车 view 下次 MOVE 接管。
            if (sharedFirstPressed == PedalRole.THROTTLE) sharedFirstPressed = null
            // LAST_TOUCHED：油门抬起时切到刹车（若仍按着），否则清空。
            if (sharedLastTouched == PedalRole.THROTTLE) {
                sharedLastTouched = if (sharedRawBrake > 0f) PedalRole.BRAKE else null
            }
        } else if (role == PedalRole.BRAKE) {
            sharedRawBrake = 0f
            sharedBrakeMapped = 0f
            arbitratedBrake = 0f
            if (sharedFirstPressed == PedalRole.BRAKE) sharedFirstPressed = null
            if (sharedLastTouched == PedalRole.BRAKE) {
                sharedLastTouched = if (sharedRawThrottle > 0f) PedalRole.THROTTLE else null
            }
        }
        // 复位后清 sentinel（NaN = 强制下次必发）：reset 本身要走到
        // updateNativeValues（见下）把清零送 native，但下次按下值可能
        // 恰好又从相同值开始，不能被早退误吞。
        // ⚠️ 只对"本 view 负责的通道"清零值 sentinel：刹车 view 抬起时清零的
        // 是 brake 通道，throttle 侧的「已发值」必须保留——否则接下来重算出的
        // 油门恢复值会与 NaN 比较、被早退判定当成"没变"而漏发（实机定位）。
        if (role == PedalRole.THROTTLE) {
            lastSentThrottle = Float.NaN
            lastDrawnThrottle = Float.NaN
        } else {
            lastSentBrake = Float.NaN
            lastDrawnBrake = Float.NaN
        }
        // ⚠️ 抬起后必须立刻用共享状态重算并送出**整对**输入，不能只送自己的清零。
        // 刹车优先屏蔽期间，油门 view 每次 MOVE 算出的 mappedThrottle 都是 0
        //（被屏蔽）；刹车松开后没有任何事件会替它把真实油门值送出去 —— 油门就
        // 卡在 0，直到用户手指下次移动（实机实证 2026-09-14：踩住油门点刹，恢复
        // 完全被动等手指事件，最长 15.7s 缺口；用户侧表现为"松刹车后一直不给油"，
        // 或"油门时不时延迟恢复"）。
        rearbitrateAfterReset()
        scheduleDraw()
    }

    // 抬起后按当前共享状态（已清零本 view）重算完整一对输入。
    // 直接复用 arbitrateDual 的完整策略（含 FIRST_PRESSED / LAST_TOUCHED 状态机），
    // 保证与常规 MOVE 路径产生**完全一致**的仲裁结果，避免两处逻辑漂移。
    // 把本 view 的曲线输出临时置 0（它已抬起），跑完仲裁再恢复现场（绘制不受影响，
    // 本 view 的 raw 在上面已按角色清过，共享 raw 状态不变）。
    private fun rearbitrateAfterReset() {
        // SINGLE 模式单 view 自洽（updateSingle 直接算两侧），不走跨 view 仲裁。
        if (role == PedalRole.SINGLE) {
            updateNativeValues()
            return
        }
        val savedRawThrottle = rawThrottle
        val savedRawBrake = rawBrake
        val savedThrottleMapped = sharedThrottleMapped
        val savedBrakeMapped = sharedBrakeMapped
        if (role == PedalRole.THROTTLE) {
            rawThrottle = 0f
            sharedThrottleMapped = 0f
        } else {
            rawBrake = 0f
            sharedBrakeMapped = 0f
        }
        arbitrateDual(0f, isThrottleView = role == PedalRole.THROTTLE)
        rawThrottle = savedRawThrottle
        rawBrake = savedRawBrake
        sharedThrottleMapped = savedThrottleMapped
        sharedBrakeMapped = savedBrakeMapped
        // 诊断：确认"松开踩住的踏板"时确实主动补送了另一侧的真实值。
        // 频率 = 每次抬起一条（双踏板模式下），不会造成日志洪水。
        // 这行是区分新旧构建的唯一可观测信号：旧实现在此处只送清零、不补送。
        Logger.i(
            "pedal[DUAL] rearbitrate@${role}Reset " +
                "thrRaw=$sharedRawThrottle brkRaw=$sharedRawBrake " +
                "arbT=$arbitratedThrottle arbB=$arbitratedBrake"
        )
        updateNativeValues()
    }

    private fun updateValues(y: Float, viewHeight: Float) {
        if (viewHeight <= 0f) return

        val t = (y / viewHeight).coerceIn(0f, 1f)

        when (role) {
            PedalRole.SINGLE -> updateSingle(t)
            PedalRole.THROTTLE -> updateDedicatedThrottle(t)
            PedalRole.BRAKE -> updateDedicatedBrake(t)
        }

        // 值不变早退：raw 与 mapped 均与上次相同 → 绘制与 native 状态不变，
        // 跳过 JNI + invalidate（手指静止按住时 MOVE 高频重复，此分支消灭
        // 全部无效开销）。精度：Float 全等即可——同一坐标源算出的重复值
        // 逐位一致；即便偶有 1ulp 抖动也只是退化为旧路径，无正确性风险。
        if (rawThrottle == lastDrawnThrottle && rawBrake == lastDrawnBrake &&
            mappedThrottle == lastSentThrottle && mappedBrake == lastSentBrake
        ) return

        updateNativeValues()
        scheduleDraw()
    }

    private fun updateSingle(t: Float) {
        // raw = 手指位移（跟手，用于绘制）；mapped = 曲线变换后送 native。
        val transition = settings.pedalTransition.coerceIn(0.1f, 0.9f)
        val deadzone = settings.pedalDeadzone.coerceIn(0f, 0.5f)

        if (t <= transition) {
            val raw = if (transition <= 0f) 0f else 1f - (t / transition)
            val afterDead = applyDeadzone(raw, deadzone)
            rawThrottle = raw
            rawBrake = 0f
            mappedThrottle = applyCurve(afterDead, settings.throttleCurve, settings.throttleCurvePoints)
            mappedBrake = 0f
        } else {
            val raw = if (transition >= 1f) 0f else (t - transition) / (1f - transition)
            val afterDead = applyDeadzone(raw, deadzone)
            rawThrottle = 0f
            rawBrake = raw
            mappedThrottle = 0f
            mappedBrake = applyCurve(afterDead, settings.brakeCurve, settings.brakeCurvePoints)
        }
    }

    private fun updateDedicatedThrottle(t: Float) {
        // 默认（pedalInvert 不含 throttle）：Top = full, bottom = zero; full travel, no deadzone/transition.
        //   raw 跟手（1-t）：手指顶部=1 满油门，底部=0。
        // 反转（pedalInvert 含 throttle）：Bottom = full, top = zero.
        //   raw 跟手（t）：手指底部=1 满油门，顶部=0。
        // mapped 送 native：曲线变换后，再经双踏板仲裁（刹车优先/油门优先）。
        val raw = if (settings.pedalInvert.invertThrottle) t else 1f - t
        rawThrottle = raw
        rawBrake = 0f
        val curveMapped = applyCurve(raw, settings.throttleCurve, settings.throttleCurvePoints)
        // DUAL 仲裁：本 view 是油门，共享 rawThrottle 已更新，调 arbitrate
        // 决定 mappedThrottle（可能被刹车屏蔽）和 mappedBrake。
        arbitrateDual(curveMapped, isThrottleView = true)
    }

    private fun updateDedicatedBrake(t: Float) {
        // BRAKE view：默认顶部=满刹车、底部=零（与 THROTTLE 对称）。
        //   raw=1-t 跟手：手指顶部 raw=1 红色画满，往下滑 raw 减小，
        //   视觉"红色从底往上涨到手指位置"，和油门填充方向一致。
        // 反转（pedalInvert 含 brake）：底部=满刹车、顶部=零。
        //   raw=t 跟手：手指底部 raw=1 红色画满，往上拉 raw 减小，
        //   视觉"红色从顶往下涨到手指位置"，即用户要的"从上往下拉"。
        // raw 送绘制与仲裁判定，mapped 送 native，三者方向同步。
        val raw = if (settings.pedalInvert.invertBrake) t else 1f - t
        rawThrottle = 0f
        rawBrake = raw
        val curveMapped = applyCurve(raw, settings.brakeCurve, settings.brakeCurvePoints)
        arbitrateDual(curveMapped, isThrottleView = false)
    }

    /**
     * 双踏板跨 view 仲裁。两指同时按下时油门和刹车 view 各自独立更新，
     * 这里用 companion 共享状态按 [ModConfig.PedalPriority] 策略仲裁。
     * 屏蔽只作用于 mapped/native，raw 仍跟手绘制（视觉反馈手指位移）。
     *
     * 调用方传本 view 曲线变换后的 mapped 值 [curveMapped]；方法内合并共享 raw
     * 状态计算仲裁结果写入 arbitratedThrottle/Brake，再由 updateNativeValues
     * 送 native。SINGLE 模式不走此路径（单 view 内 updateSingle 已自洽）。
     *
     * ⚠️ **仲裁必须由每次调用同时算出两者的输出，不能"只写自己、顺手屏蔽对方"**
     * （2026-09-14 定案，根因见 applyPolicy 注释）：后写法只会在策略命中时把对方
     * 归零，而在策略**不再命中**时无法把对方复原——对方 view 若无新触摸事件，
     * 就永远停在"被屏蔽"状态。本方法先从两个 view 的曲线输出（shared*Mapped）
     * 重建完整一对值，再按策略仲裁，因此"屏蔽"与"解屏蔽"对称生效。
     */
    private fun arbitrateDual(curveMapped: Float, isThrottleView: Boolean) {
        val priority = settings.pedalPriority
        sharedBrakeTransition = settings.brakeTransition
        sharedThrottleTransition = settings.throttleTransition
        sharedPedalPriority = priority

        // 保存旧 raw 值，供 LAST_TOUCHED 判断"按下瞬间"（0→>0）。
        val prevThrottle = sharedRawThrottle
        val prevBrake = sharedRawBrake

        // 更新本 view 的 raw 与曲线输出，供另一 view 使用。
        if (isThrottleView) {
            sharedRawThrottle = rawThrottle
            sharedThrottleMapped = curveMapped
        } else {
            sharedRawBrake = rawBrake
            sharedBrakeMapped = curveMapped
        }

        val role = if (isThrottleView) PedalRole.THROTTLE else PedalRole.BRAKE
        val raw = if (isThrottleView) sharedRawThrottle else sharedRawBrake

        // 从两 view 的曲线输出重建完整一对，再让策略做"屏蔽/解屏蔽"的完整裁决。
        var throttleOut = sharedThrottleMapped
        var brakeOut = sharedBrakeMapped

        when (priority) {
            ModConfig.PedalPriority.FIRST_PRESSED -> {
                // 最早按住的踏板优先：raw > 0 且当前无记录 → 设为当前 view；
                // raw 归零且记录是当前 view → 清除，让另一 view 下次 MOVE 接管。
                if (raw > 0f && sharedFirstPressed == null) {
                    sharedFirstPressed = role
                } else if (raw <= 0f && sharedFirstPressed == role) {
                    sharedFirstPressed = null
                }
                when (sharedFirstPressed) {
                    PedalRole.THROTTLE -> brakeOut = 0f
                    PedalRole.BRAKE -> throttleOut = 0f
                    else -> { /* null = 都刚抬起，不屏蔽 */ }
                }
            }

            ModConfig.PedalPriority.LAST_TOUCHED -> {
                // 最新触摸的踏板优先：只在 raw 从 0→>0（按下瞬间）时更新，
                // 不在已按住的 MOVE 中更新——否则先按的 view 手指微动会夺回优先。
                val prevRaw = if (isThrottleView) prevThrottle else prevBrake
                if (raw > 0f && prevRaw <= 0f) {
                    sharedLastTouched = role
                } else if (raw <= 0f && sharedLastTouched == role) {
                    sharedLastTouched = if (isThrottleView) {
                        if (sharedRawBrake > 0f) PedalRole.BRAKE else null
                    } else {
                        if (sharedRawThrottle > 0f) PedalRole.THROTTLE else null
                    }
                }
                when (sharedLastTouched) {
                    PedalRole.THROTTLE -> brakeOut = 0f
                    PedalRole.BRAKE -> throttleOut = 0f
                    else -> { /* null = 都没按，不屏蔽 */ }
                }
            }

            ModConfig.PedalPriority.ALWAYS_THROTTLE -> {
                // 油门尚在踩住范围 → 屏蔽刹车。刹车松到 0 后（sharedRawBrake
                // 归零）自然不再屏蔽，且刹车视角下次 update 会重算恢复。
                if (sharedRawThrottle > 0f) brakeOut = 0f
            }

            ModConfig.PedalPriority.ALWAYS_BRAKE -> {
                // 刹车尚在踩住范围 → 屏蔽油门；松刹车后油门输出自动恢复。
                if (sharedRawBrake > 0f) throttleOut = 0f
            }

            ModConfig.PedalPriority.THROTTLE_VALUE -> {
                // 油门值（raw）≥ 过渡点 → 油门优先屏蔽刹车；
                // 否则刹车 raw > 0 → 刹车优先屏蔽油门。
                if (sharedRawThrottle >= sharedThrottleTransition && sharedRawThrottle > 0f) {
                    brakeOut = 0f
                } else if (sharedRawBrake > 0f) {
                    throttleOut = 0f
                }
            }

            ModConfig.PedalPriority.BRAKE_VALUE -> {
                // 刹车值（raw）≥ 过渡点 → 刹车优先屏蔽油门；
                // 否则油门 raw > 0 → 油门优先屏蔽刹车。用 raw 判定（跟手、即时），
                // 屏蔽作用于送往 native 的 mapped。
                if (sharedRawBrake >= sharedBrakeTransition && sharedRawBrake > 0f) {
                    throttleOut = 0f
                } else if (sharedRawThrottle > 0f) {
                    brakeOut = 0f
                }
            }
        }

        arbitratedThrottle = throttleOut
        arbitratedBrake = brakeOut
        mappedThrottle = arbitratedThrottle
        mappedBrake = arbitratedBrake
    }

    private fun applyDeadzone(value: Float, deadzone: Float): Float {
        if (deadzone <= 0f) return value
        if (value <= deadzone) return 0f
        return (value - deadzone) / (1f - deadzone)
    }

    private fun applyCurve(value: Float, curve: ModConfig.PedalCurve, points: List<ModConfig.CurvePoint>): Float {
        // 仅作用于 mapped（送 native），不影响 raw（绘制用）。
        // LINEAR stays identity.
        // CUSTOM：保单调三次样条（Fritsch–Carlson），恒过 (0,0)、各控制点、(1,1)，
        // 连续光滑、段内单调（无过冲/抖动）。空列表 = 只有两端点 = 线性。
        return when (curve) {
            ModConfig.PedalCurve.LINEAR -> value.coerceIn(0f, 1f)
            ModConfig.PedalCurve.CUSTOM -> ModConfig.monotoneCubic(points, value)
        }
    }

    private fun updateNativeValues() {
        // 送 mapped 值给 native（曲线变换后），raw 留给绘制。
        // 成功送出后记录 sentinel 供 updateValues 值不变早退判定。
        if (NativeBridge.isAvailable) {
            try {
                NativeBridge.setThrottle(mappedThrottle)
                NativeBridge.setBrake(mappedBrake)
                lastSentThrottle = mappedThrottle
                lastSentBrake = mappedBrake
                lastDrawnThrottle = rawThrottle
                lastDrawnBrake = rawBrake
            } catch (e: Throwable) {
                Logger.w(TAG, "JNI setThrottle/setBrake failed", e)
            }
        }
    }
}

// getRawY(pointerIndex) 是 API 29+（本项目 minSdk 26）。同一事件内
// raw 偏移对全部 pointer 一致：rawY(i) = rawY(0) − y(0) + y(i)。
// SDK ≥ 29 走官方 API；以下走数学等价式，多指语义完全一致。
private fun MotionEvent.rawYAt(pointerIndex: Int): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) getRawY(pointerIndex)
    else getRawY() - getY() + getY(pointerIndex)

// X 轴同款换算（getRawX(pointerIndex) 同为 API 29+）。分叉诊断只对 y 写值，
// rawX 仅进 RAW_MISMATCH 日志，等价式精度足够。
private fun MotionEvent.rawXAt(pointerIndex: Int): Float =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) getRawX(pointerIndex)
    else getRawX() - getX() + getX(pointerIndex)
