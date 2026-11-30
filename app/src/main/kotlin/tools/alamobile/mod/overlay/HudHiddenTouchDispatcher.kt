package tools.alamobile.mod.overlay

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.Window
import kotlin.math.abs
import kotlin.math.hypot

/**
 * HUD 隐藏状态下的统一触摸分流协调器，负责：
 * 1. **空白处多击消歧**（[BlankTripleTapDetector]）：连点 3 下（350ms 无续按）恢复 HUD 并保留已调
 *    相机参数与位移倍速；快速连点 5 下切换「相机位置滑动速度 ×10 / ×1」（仅影响位移，不改视角）。
 * 2. **空白处单指长按 3 秒复位相机**（FOV 1.0x / 视角 0° / 偏移 0m，保留位移倍速，取消位移阈值 `3 * touchSlop`）；
 * 3. **双指捏合 3D 变焦**（不限缩放范围，仅防浮点极值下溢/溢出死锁）；
 * 4. **五区单指滑动自由调校视角与机位**（无角度与距离上限，全部同向跟随，四角按主滑动轴仲裁）：
 *    - 左边缘（`48dp`）上下滑 → 抬头 / 低头（Pitch）
 *    - 下边缘（`48dp`）左右滑 → 视角左右（Yaw）
 *    - 右边缘（`48dp`）上下滑 → 相机前后平移（受 10× 位移倍速加成）
 *    - 上边缘（`48dp`）左右滑 → 相机左右平移（受 10× 位移倍速加成）
 *    - 竖直中线（中心 `±40dp`）上下滑 → 相机上下高度平移（受 10× 位移倍速加成）
 * 5. **精确触摸隔离**：平时及未达阈值前 100% 透传；进入缩放/边缘滑动/3s 复位后截断对应空白
 *    手指不传给游戏底层，并合成离屏 `ACTION_POINTER_UP` 保护并行按压的模块踏板不断油。
 */
class HudHiddenTouchDispatcher(
    private val touchSlopPx: Float,
    private val density: Float,
    screenWidthPx: Int,
    screenHeightPx: Int,
    private val isExcludedPoint: BlankTripleTapDetector.PointPredicate,
    private val tripleTapDetector: BlankTripleTapDetector,
    private val onCameraChanged: CameraParamsListener,
    private val onCameraReset: Runnable
) {

    fun interface CameraParamsListener {
        fun onChanged(
            zoomScale: Float,
            pitchDeg: Float,
            yawDeg: Float,
            offsetX: Float,
            offsetY: Float,
            offsetZ: Float
        )
    }

    companion object {
        // 仅做浮点数值安全保护，防止在超越 Unity 透视极限 (0°, 180°) 后继续累乘导致回拉失灵或下溢归零
        private const val ZOOM_FLOAT_SAFE_MIN = 0.001f
        private const val ZOOM_FLOAT_SAFE_MAX = 1000f
        private const val SNAP_TO_ONE_DELTA = 0.03f
        private const val EDGE_WIDTH_DP = 48f
        private const val CENTER_HALF_WIDTH_DP = 40f
        private const val LONG_PRESS_RESET_MS = 3000L

        // 灵敏度（以屏幕短边/竖向高为统一物理参考，横竖划动体感一致）：
        // 划过半个屏高 ≈ 转 45° / 平移 1.25m（开启 10x 倍速后 3 轴位移变为 12.5m）
        private const val DEG_PER_SCREEN_H = 90f
        private const val METERS_PER_SCREEN_H = 2.5f
        private const val FAST_POS_SPEED_MULTIPLIER = 10f

        private const val MAX_POINTERS = 10
        private const val OFFSCREEN_XY = -10000f

        private const val SLIDE_NONE = 0
        private const val SLIDE_PITCH = 1      // 左边缘上下
        private const val SLIDE_YAW = 2        // 下边缘左右
        private const val SLIDE_POS_FWD = 3    // 右边缘上下
        private const val SLIDE_POS_RIGHT = 4  // 上边缘左右
        private const val SLIDE_POS_UP = 5     // 中线上下
    }

    private var screenW = screenWidthPx.coerceAtLeast(1)
    private var screenH = screenHeightPx.coerceAtLeast(1)
    private val touchSlopSq = touchSlopPx * touchSlopPx
    private val longPressCancelSlopSq = (touchSlopPx * 3f) * (touchSlopPx * 3f)
    private val spanSlopPx = touchSlopPx * 2f
    private val edgeWidthPx = EDGE_WIDTH_DP * density
    private val centerHalfWidthPx = CENTER_HALF_WIDTH_DP * density

    // 相机 6 自由度持久化调校状态（仅在单局结束或长按 3s 时复位，恢复 HUD 不清零；
    // 位移倍速开关仅在再次 5 连击或单局退赛/重开时复位，长按 3s 不重置）
    private var zoomScale = 1.0f
    private var pitchDeg = 0f
    private var yawDeg = 0f
    private var offsetX = 0f
    private var offsetY = 0f
    private var offsetZ = 0f
    private var fastPositionSpeed = false

    private val blankIds = IntArray(MAX_POINTERS)
    private var blankCount = 0

    private val excludedIds = IntArray(MAX_POINTERS)
    private var excludedCount = 0

    private var pinching = false
    private var hasInterceptedCurrentGesture = false
    private var suppressingWrappedUntilAllUp = false
    private var pendingDetachFromWrapped = false

    private var candidatePid0 = -1
    private var candidatePid1 = -1
    private var initialSpan = 0f
    private var prevSpan = 0f

    // 单指边缘/中线滑动与 3 秒长按复位追踪状态
    private var singleCandidatePid = -1
    private var singleStartX = 0f
    private var singleStartY = 0f
    private var singlePrevX = 0f
    private var singlePrevY = 0f
    private var zoneLeft = false
    private var zoneRight = false
    private var zoneTop = false
    private var zoneBottom = false
    private var zoneCenter = false
    private var activeSlideAxis = SLIDE_NONE
    private var longPressArmed = false

    private val longPressHandler = Handler(Looper.getMainLooper())
    private val longPressRunnable = Runnable {
        if (!longPressArmed || blankCount != 1 || hasInterceptedCurrentGesture) return@Runnable
        longPressArmed = false
        hasInterceptedCurrentGesture = true
        pendingDetachFromWrapped = true
        tripleTapDetector.reset()
        resetCameraParamsOnly()
        onCameraReset.run()
    }

    // 预分配缓冲：仅在"边踩模块踏板边调节相机"的混合场景下构造过滤 MotionEvent，零 GC 分配
    private val propsBuf = Array(MAX_POINTERS) { MotionEvent.PointerProperties() }
    private val coordsBuf = Array(MAX_POINTERS) { MotionEvent.PointerCoords() }
    private val releaseDropIds = IntArray(MAX_POINTERS)

    fun updateScreenSize(widthPx: Int, heightPx: Int) {
        if (widthPx > 0) screenW = widthPx
        if (heightPx > 0) screenH = heightPx
    }

    /** 仅清当前正在进行中的手势状态（保留已调好的相机 FOV/视角/位置参数）。 */
    fun resetGestureState() {
        clearGestureStateOnly()
        tripleTapDetector.reset()
    }

    /** 复位全部相机调节参数回默认，不触发外部回调（保留位移倍速开关）。 */
    fun resetCameraParamsOnly() {
        zoomScale = 1.0f
        pitchDeg = 0f
        yawDeg = 0f
        offsetX = 0f
        offsetY = 0f
        offsetZ = 0f
    }

    /** 切换相机 3 轴位移的 10× 滑动速度（不影响 Pitch/Yaw 与变焦）。 */
    fun togglePositionSpeedMultiplier(): Boolean {
        fastPositionSpeed = !fastPositionSpeed
        return fastPositionSpeed
    }

    /** 退赛或重开新赛道时将位移倍速复位回 1×。 */
    fun resetPositionSpeedMultiplier() {
        fastPositionSpeed = false
    }

    fun isInterceptingGesture(): Boolean = hasInterceptedCurrentGesture

    fun dispatchTouchEvent(event: MotionEvent, wrapped: Window.Callback): Boolean {
        val winOffsetX = event.rawX - event.x
        val winOffsetY = event.rawY - event.y

        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> handleDown(event, winOffsetX, winOffsetY, wrapped)
            MotionEvent.ACTION_POINTER_DOWN -> handlePointerDown(event, winOffsetX, winOffsetY, wrapped)
            MotionEvent.ACTION_MOVE -> handleMove(event, winOffsetX, winOffsetY, wrapped)
            MotionEvent.ACTION_POINTER_UP -> handlePointerUp(event, wrapped)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handleFinalUpOrCancel(event, wrapped)
            else -> wrapped.dispatchTouchEvent(event)
        }
    }

    private fun handleDown(
        event: MotionEvent,
        winOffsetX: Float,
        winOffsetY: Float,
        wrapped: Window.Callback
    ): Boolean {
        clearGestureStateOnly()
        val pid = event.getPointerId(0)
        val rx = event.getX(0) + winOffsetX
        val ry = event.getY(0) + winOffsetY
        if (isExcludedPoint.contains(rx, ry)) {
            excludedCount = addId(excludedIds, excludedCount, pid)
        } else {
            blankCount = addId(blankIds, blankCount, pid)
            armSingleBlankTracking(pid, rx, ry)
            tripleTapDetector.onTouchEvent(event)
        }
        return wrapped.dispatchTouchEvent(event)
    }

    private fun handlePointerDown(
        event: MotionEvent,
        winOffsetX: Float,
        winOffsetY: Float,
        wrapped: Window.Callback
    ): Boolean {
        val idx = event.actionIndex
        val pid = event.getPointerId(idx)
        val rx = event.getX(idx) + winOffsetX
        val ry = event.getY(idx) + winOffsetY

        if (isExcludedPoint.contains(rx, ry)) {
            excludedCount = addId(excludedIds, excludedCount, pid)
            if (suppressingWrappedUntilAllUp) return true
            if (hasInterceptedCurrentGesture) {
                if (pendingDetachFromWrapped) {
                    detachBlankPointersNow(event, wrapped)
                }
                return dispatchFilteredToWrapped(
                    event, wrapped, MotionEvent.ACTION_POINTER_DOWN, targetPid = pid, allowSingleUp = false
                )
            }
            return wrapped.dispatchTouchEvent(event)
        }

        blankCount = addId(blankIds, blankCount, pid)
        cancelLongPressTimer()

        if (!hasInterceptedCurrentGesture) {
            if (blankCount == 1) {
                armSingleBlankTracking(pid, rx, ry)
            } else {
                singleCandidatePid = -1
                if (blankCount == 2) {
                    armPinchCandidates(event)
                }
            }
            tripleTapDetector.onTouchEvent(event)
            return wrapped.dispatchTouchEvent(event)
        }

        if (pendingDetachFromWrapped) {
            detachBlankPointersNow(event, wrapped)
        }

        // 已在双指捏合或长按拦截状态且未处于边缘滑动时，重新凑齐两指可无缝续接捏合缩放
        if (activeSlideAxis == SLIDE_NONE && blankCount == 2) {
            pinching = true
            candidatePid0 = blankIds[0]
            candidatePid1 = blankIds[1]
            prevSpan = computeSpan(event, candidatePid0, candidatePid1)
        }
        return true
    }

    private fun handleMove(
        event: MotionEvent,
        winOffsetX: Float,
        winOffsetY: Float,
        wrapped: Window.Callback
    ): Boolean {
        if (!hasInterceptedCurrentGesture) {
            tripleTapDetector.onTouchEvent(event)

            // 1. 先检查双指捏合缩放
            if (blankCount >= 2 && candidatePid0 >= 0 && candidatePid1 >= 0) {
                val curSpan = computeSpan(event, candidatePid0, candidatePid1)
                if (curSpan > 0f && abs(curSpan - initialSpan) > spanSlopPx) {
                    enterPinchInterception(event, curSpan, wrapped)
                    return true
                }
            }

            // 2. 检查单指长按位移取消 + 5 条边缘/中线滑动激活
            if (blankCount == 1 && singleCandidatePid >= 0) {
                val idx = event.findPointerIndex(singleCandidatePid)
                if (idx >= 0) {
                    val rx = event.getX(idx) + winOffsetX
                    val ry = event.getY(idx) + winOffsetY
                    val tdx = rx - singleStartX
                    val tdy = ry - singleStartY
                    val distSq = tdx * tdx + tdy * tdy

                    if (longPressArmed && distSq > longPressCancelSlopSq) {
                        cancelLongPressTimer()
                    }
                    if (distSq > touchSlopSq) {
                        val axis = resolveSlideAxis(tdx, tdy)
                        if (axis != SLIDE_NONE) {
                            enterSlideInterception(event, axis, rx, ry, wrapped)
                            return true
                        }
                    }
                }
            }

            return wrapped.dispatchTouchEvent(event)
        }

        if (pendingDetachFromWrapped) {
            detachBlankPointersNow(event, wrapped)
        }

        if (activeSlideAxis != SLIDE_NONE && singleCandidatePid >= 0) {
            val idx = event.findPointerIndex(singleCandidatePid)
            if (idx >= 0) {
                val rx = event.getX(idx) + winOffsetX
                val ry = event.getY(idx) + winOffsetY
                applySlideDelta(activeSlideAxis, rx - singlePrevX, ry - singlePrevY)
                singlePrevX = rx
                singlePrevY = ry
            }
        } else if (pinching && blankCount >= 2 && candidatePid0 >= 0 && candidatePid1 >= 0) {
            val curSpan = computeSpan(event, candidatePid0, candidatePid1)
            if (curSpan > 1f && prevSpan > 1f) {
                applyZoomFactor(curSpan / prevSpan)
                prevSpan = curSpan
            }
        }

        if (suppressingWrappedUntilAllUp) return true
        dispatchFilteredToWrapped(
            event, wrapped, MotionEvent.ACTION_MOVE, targetPid = -1, allowSingleUp = false
        )
        return true
    }

    private fun handlePointerUp(event: MotionEvent, wrapped: Window.Callback): Boolean {
        val pid = event.getPointerId(event.actionIndex)

        val exPos = findId(excludedIds, excludedCount, pid)
        if (exPos >= 0) {
            excludedCount = removeAt(excludedIds, excludedCount, exPos)
            if (!hasInterceptedCurrentGesture) {
                return wrapped.dispatchTouchEvent(event)
            }
            if (pendingDetachFromWrapped) {
                detachBlankPointersNow(event, wrapped)
            }
            if (suppressingWrappedUntilAllUp) return true
            dispatchFilteredToWrapped(
                event, wrapped, MotionEvent.ACTION_POINTER_UP, targetPid = pid, allowSingleUp = true
            )
            if (excludedCount == 0) {
                suppressingWrappedUntilAllUp = true
            }
            return true
        }

        if (pendingDetachFromWrapped) {
            detachBlankPointersNow(event, wrapped)
        }
        val blPos = findId(blankIds, blankCount, pid)
        if (blPos >= 0) {
            blankCount = removeAt(blankIds, blankCount, blPos)
        }
        cancelLongPressTimer()

        if (!hasInterceptedCurrentGesture) {
            if (pid == singleCandidatePid) singleCandidatePid = -1
            if (blankCount == 2 && (pid == candidatePid0 || pid == candidatePid1)) {
                armPinchCandidates(event)
            } else if (blankCount < 2) {
                candidatePid0 = -1
                candidatePid1 = -1
            }
            tripleTapDetector.onTouchEvent(event)
            return wrapped.dispatchTouchEvent(event)
        }

        if (pid == singleCandidatePid) {
            activeSlideAxis = SLIDE_NONE
            singleCandidatePid = -1
        }
        if (pid == candidatePid0 || pid == candidatePid1) {
            pinching = false
            candidatePid0 = -1
            candidatePid1 = -1
            snapZoomIfNearOne()
        }
        // 若此前边踩踏板边滑动/缩放且当前全部空白手指均已抬起，底层仅剩踏板手指：
        // 可立刻结束本次拦截态，让用户在不停油门的情况下继续发起下一次滑动/缩放/三击
        if (blankCount == 0 && !suppressingWrappedUntilAllUp) {
            hasInterceptedCurrentGesture = false
        }
        return true
    }

    private fun handleFinalUpOrCancel(event: MotionEvent, wrapped: Window.Callback): Boolean {
        val isCancel = event.actionMasked == MotionEvent.ACTION_CANCEL
        val wasIntercepted = hasInterceptedCurrentGesture
        val wasPendingDetach = pendingDetachFromWrapped
        val wasSuppressing = suppressingWrappedUntilAllUp
        val pid = event.getPointerId(0)
        val wasExcluded = findId(excludedIds, excludedCount, pid) >= 0

        if (wasIntercepted) {
            snapZoomIfNearOne()
        } else {
            tripleTapDetector.onTouchEvent(event)
        }
        clearGestureStateOnly()

        if (!wasIntercepted) {
            return wrapped.dispatchTouchEvent(event)
        }
        if (wasPendingDetach) {
            // 刚完成 3s 长按复位且用户直接松手：改发 ACTION_CANCEL 防止触发底层按钮点击
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            wrapped.dispatchTouchEvent(cancel)
            cancel.recycle()
            return true
        }
        if (!wasSuppressing && (isCancel || wasExcluded)) {
            return wrapped.dispatchTouchEvent(event)
        }
        return true
    }

    private fun clearGestureStateOnly() {
        cancelLongPressTimer()
        blankCount = 0
        excludedCount = 0
        pinching = false
        hasInterceptedCurrentGesture = false
        suppressingWrappedUntilAllUp = false
        pendingDetachFromWrapped = false
        candidatePid0 = -1
        candidatePid1 = -1
        initialSpan = 0f
        prevSpan = 0f
        singleCandidatePid = -1
        activeSlideAxis = SLIDE_NONE
        zoneLeft = false
        zoneRight = false
        zoneTop = false
        zoneBottom = false
        zoneCenter = false
    }

    private fun armSingleBlankTracking(pid: Int, rx: Float, ry: Float) {
        singleCandidatePid = pid
        singleStartX = rx
        singleStartY = ry
        singlePrevX = rx
        singlePrevY = ry

        zoneLeft = rx <= edgeWidthPx
        zoneRight = rx >= screenW - edgeWidthPx
        zoneTop = ry <= edgeWidthPx
        zoneBottom = ry >= screenH - edgeWidthPx
        zoneCenter = abs(rx - screenW * 0.5f) <= centerHalfWidthPx

        cancelLongPressTimer()
        longPressArmed = true
        longPressHandler.postDelayed(longPressRunnable, LONG_PRESS_RESET_MS)
    }

    private fun cancelLongPressTimer() {
        if (longPressArmed) {
            longPressArmed = false
        }
        longPressHandler.removeCallbacks(longPressRunnable)
    }

    private fun resolveSlideAxis(totalDx: Float, totalDy: Float): Int {
        return if (abs(totalDy) >= abs(totalDx)) {
            when {
                zoneLeft -> SLIDE_PITCH
                zoneRight -> SLIDE_POS_FWD
                zoneCenter -> SLIDE_POS_UP
                else -> SLIDE_NONE
            }
        } else {
            when {
                zoneBottom -> SLIDE_YAW
                zoneTop -> SLIDE_POS_RIGHT
                else -> SLIDE_NONE
            }
        }
    }

    private fun enterSlideInterception(
        event: MotionEvent,
        axis: Int,
        rx: Float,
        ry: Float,
        wrapped: Window.Callback
    ) {
        cancelLongPressTimer()
        tripleTapDetector.reset()
        activeSlideAxis = axis
        singlePrevX = rx
        singlePrevY = ry
        hasInterceptedCurrentGesture = true
        detachBlankPointersNow(event, wrapped)
    }

    private fun applySlideDelta(axis: Int, dx: Float, dy: Float) {
        val h = screenH.toFloat()
        val posMetersPerScreenH = if (fastPositionSpeed) {
            METERS_PER_SCREEN_H * FAST_POS_SPEED_MULTIPLIER
        } else {
            METERS_PER_SCREEN_H
        }
        var changed = false
        when (axis) {
            SLIDE_PITCH -> {
                val next = pitchDeg + (-dy / h) * DEG_PER_SCREEN_H
                if (next.isFinite() && next != pitchDeg) {
                    pitchDeg = next
                    changed = true
                }
            }
            SLIDE_YAW -> {
                val next = yawDeg + (dx / h) * DEG_PER_SCREEN_H
                if (next.isFinite() && next != yawDeg) {
                    yawDeg = next
                    changed = true
                }
            }
            SLIDE_POS_FWD -> {
                val next = offsetZ + (-dy / h) * posMetersPerScreenH
                if (next.isFinite() && next != offsetZ) {
                    offsetZ = next
                    changed = true
                }
            }
            SLIDE_POS_RIGHT -> {
                val next = offsetX + (dx / h) * posMetersPerScreenH
                if (next.isFinite() && next != offsetX) {
                    offsetX = next
                    changed = true
                }
            }
            SLIDE_POS_UP -> {
                val next = offsetY + (-dy / h) * posMetersPerScreenH
                if (next.isFinite() && next != offsetY) {
                    offsetY = next
                    changed = true
                }
            }
        }
        if (changed) notifyCameraChanged()
    }

    private fun armPinchCandidates(event: MotionEvent) {
        candidatePid0 = blankIds[0]
        candidatePid1 = blankIds[1]
        initialSpan = computeSpan(event, candidatePid0, candidatePid1)
    }

    private fun enterPinchInterception(
        event: MotionEvent,
        curSpan: Float,
        wrapped: Window.Callback
    ) {
        cancelLongPressTimer()
        tripleTapDetector.reset()
        pinching = true
        hasInterceptedCurrentGesture = true
        prevSpan = curSpan
        detachBlankPointersNow(event, wrapped)
    }

    private fun detachBlankPointersNow(event: MotionEvent, wrapped: Window.Callback) {
        pendingDetachFromWrapped = false
        // 仅当屏幕上所有活跃指针都是此次空白手指时，才走极简 ACTION_CANCEL（零点击/转向残态）
        if (excludedCount == 0 && event.pointerCount == blankCount) {
            val cancel = MotionEvent.obtain(event)
            cancel.action = MotionEvent.ACTION_CANCEL
            wrapped.dispatchTouchEvent(cancel)
            cancel.recycle()
            suppressingWrappedUntilAllUp = true
            return
        }

        // 有踏板或其他已存在手指在按：把进入缩放/滑动的空白手指逐个以离屏坐标合成 POINTER_UP 安全撤出
        releaseBlankPointersFromWrapped(event, wrapped)
        if (excludedCount == 0 && countWrappedKeptPointers(event) == 0) {
            suppressingWrappedUntilAllUp = true
        }
    }

    private fun applyZoomFactor(factor: Float) {
        if (!factor.isFinite() || factor <= 0f) return
        val next = (zoomScale * factor).coerceIn(ZOOM_FLOAT_SAFE_MIN, ZOOM_FLOAT_SAFE_MAX)
        if (next.isFinite() && next != zoomScale) {
            zoomScale = next
            notifyCameraChanged()
        }
    }

    private fun snapZoomIfNearOne() {
        if (zoomScale != 1.0f && abs(zoomScale - 1.0f) < SNAP_TO_ONE_DELTA) {
            zoomScale = 1.0f
            notifyCameraChanged()
        }
    }

    private fun notifyCameraChanged() {
        onCameraChanged.onChanged(zoomScale, pitchDeg, yawDeg, offsetX, offsetY, offsetZ)
    }

    private fun computeSpan(event: MotionEvent, pid0: Int, pid1: Int): Float {
        val i0 = event.findPointerIndex(pid0)
        val i1 = event.findPointerIndex(pid1)
        if (i0 < 0 || i1 < 0) return -1f
        return hypot(event.getX(i1) - event.getX(i0), event.getY(i1) - event.getY(i0))
    }

    private fun countWrappedKeptPointers(event: MotionEvent): Int {
        var kept = 0
        for (i in 0 until event.pointerCount) {
            if (findId(blankIds, blankCount, event.getPointerId(i)) < 0) kept++
        }
        return kept
    }

    private fun releaseBlankPointersFromWrapped(event: MotionEvent, wrapped: Window.Callback) {
        var dropCount = 0
        for (i in 0 until blankCount) {
            if (dropCount >= MAX_POINTERS) break
            releaseDropIds[dropCount++] = blankIds[i]
        }
        if (dropCount == 0) return

        for (d in 0 until dropCount) {
            val dropPid = releaseDropIds[d]
            var outCount = 0
            var dropOutIdx = -1
            for (i in 0 until event.pointerCount) {
                val pid = event.getPointerId(i)
                if (isInPrefix(releaseDropIds, d, pid)) continue
                if (outCount >= MAX_POINTERS) break

                event.getPointerProperties(i, propsBuf[outCount])
                event.getPointerCoords(i, coordsBuf[outCount])
                if (pid == dropPid) {
                    dropOutIdx = outCount
                    coordsBuf[outCount].x = OFFSCREEN_XY
                    coordsBuf[outCount].y = OFFSCREEN_XY
                }
                outCount++
            }
            if (dropOutIdx < 0 || outCount == 0) continue
            val action = if (outCount == 1) {
                MotionEvent.ACTION_UP
            } else {
                (dropOutIdx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) or MotionEvent.ACTION_POINTER_UP
            }
            dispatchSynthetic(event, action, outCount, wrapped)
        }
    }

    /** 构造剔除所有空白/缩放/滑动手指后的事件传给底层 wrapped（保留模块踏板/换挡连续性）。 */
    private fun dispatchFilteredToWrapped(
        event: MotionEvent,
        wrapped: Window.Callback,
        baseAction: Int,
        targetPid: Int,
        allowSingleUp: Boolean
    ): Boolean {
        var outCount = 0
        var targetOutIdx = -1
        for (i in 0 until event.pointerCount) {
            val pid = event.getPointerId(i)
            if (findId(blankIds, blankCount, pid) >= 0) continue
            if (outCount >= MAX_POINTERS) break
            event.getPointerProperties(i, propsBuf[outCount])
            event.getPointerCoords(i, coordsBuf[outCount])
            if (pid == targetPid) targetOutIdx = outCount
            outCount++
        }
        if (outCount == 0) return true
        val action = when {
            baseAction == MotionEvent.ACTION_MOVE -> MotionEvent.ACTION_MOVE
            targetOutIdx < 0 -> return true
            outCount == 1 && allowSingleUp -> MotionEvent.ACTION_UP
            else -> (targetOutIdx shl MotionEvent.ACTION_POINTER_INDEX_SHIFT) or baseAction
        }
        return dispatchSynthetic(event, action, outCount, wrapped)
    }

    private fun dispatchSynthetic(
        source: MotionEvent,
        action: Int,
        pointerCount: Int,
        wrapped: Window.Callback
    ): Boolean {
        val synthetic = MotionEvent.obtain(
            source.downTime, source.eventTime, action,
            pointerCount, propsBuf, coordsBuf,
            source.metaState, source.buttonState,
            source.xPrecision, source.yPrecision,
            source.deviceId, source.edgeFlags, source.source, source.flags
        )
        val res = wrapped.dispatchTouchEvent(synthetic)
        synthetic.recycle()
        return res
    }

    private fun isInPrefix(arr: IntArray, prefixLen: Int, pid: Int): Boolean {
        for (i in 0 until prefixLen) {
            if (arr[i] == pid) return true
        }
        return false
    }

    private fun findId(arr: IntArray, count: Int, pid: Int): Int {
        for (i in 0 until count) {
            if (arr[i] == pid) return i
        }
        return -1
    }

    private fun addId(arr: IntArray, count: Int, pid: Int): Int {
        if (findId(arr, count, pid) >= 0) return count
        if (count >= MAX_POINTERS) return count
        arr[count] = pid
        return count + 1
    }

    private fun removeAt(arr: IntArray, count: Int, pos: Int): Int {
        val last = count - 1
        if (pos < last) arr[pos] = arr[last]
        return last
    }
}
