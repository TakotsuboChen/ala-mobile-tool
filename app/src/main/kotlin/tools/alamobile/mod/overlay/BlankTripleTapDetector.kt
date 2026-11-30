package tools.alamobile.mod.overlay

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent

/**
 * 空白处多连击旁路检测器（供 HUD 隐藏状态下协同手势）：
 * - **连点 3 下**：若后续 [TRIPLE_TAP_DISAMBIGUATE_MS]（`350ms`）内无第 4 下续按，触发 [onTripleTap] 恢复图标与 HUD；
 * - **连点 5 下**：若续点至第 5 下，第 5 下抬手瞬间触发 [onQuintupleTap]（停在第 4 下不触发）；
 *
 * 设计要点：
 * 1. **纯只读旁路观测**：仅由外部在 `dispatchTouchEvent` 中传入事件，绝不消费/拦截游戏触控。
 * 2. **多指隔离**：按 `pointerId` 独立追踪非排除区域的手指，另一只手持续踩着模块踏板或按住游戏
 *    转向键时，空闲手指仍可独立完成连续轻点；已持续按住超过 [TAP_MAX_HOLD_MS] 的手指松手
 *    时不会打断正在进行的连击计数。
 * 3. **时空双约束防误触**：相邻两次有效轻点抬手间隔 ≤ [TRIPLE_TAP_INTERVAL_MS]（与
 *    [ToolButtonView] 一致），且全部落点位于首次落点半径 `maxTapRadiusPx`（48dp）圆内，
 *    避免双手交替操作误触。
 * 4. **热路径零分配**：全部追踪槽位使用预分配原始数组与复用 `Runnable`，无临时对象分配。
 */
class BlankTripleTapDetector(
    touchSlopPx: Float,
    maxTapRadiusPx: Float,
    private val isExcludedPoint: PointPredicate,
    private val onTripleTap: Runnable,
    private val onQuintupleTap: Runnable? = null
) {

    fun interface PointPredicate {
        fun contains(rawX: Float, rawY: Float): Boolean
    }

    companion object {
        // 与 ToolButtonView.TRIPLE_TAP_INTERVAL_MS 保持一致，双向手感统一
        const val TRIPLE_TAP_INTERVAL_MS = 400L

        // 第 3 下与第 5 下之间的等待消歧窗口：第 3 下抬手后 350ms 无第 4 下则确认恢复 HUD
        const val TRIPLE_TAP_DISAMBIGUATE_MS = 350L

        // 单次按下到抬起的最大停留时长；超过视为长按/持续操控而非轻点
        const val TAP_MAX_HOLD_MS = 400L

        // 与选项约定的「约 48dp 内」同点判定半径
        const val MAX_TAP_RADIUS_DP = 48f

        private const val MAX_TRACKED_POINTERS = 10
    }

    private val touchSlopSq = touchSlopPx * touchSlopPx
    private val maxTapRadiusSq = maxTapRadiusPx * maxTapRadiusPx

    private val pointerIds = IntArray(MAX_TRACKED_POINTERS)
    private val downRawX = FloatArray(MAX_TRACKED_POINTERS)
    private val downRawY = FloatArray(MAX_TRACKED_POINTERS)
    private val downTimeMs = LongArray(MAX_TRACKED_POINTERS)
    private val moved = BooleanArray(MAX_TRACKED_POINTERS)
    private var activeCount = 0

    private var tapStreak = 0
    private var anchorX = 0f
    private var anchorY = 0f
    private var lastTapUpTimeMs = 0L

    private val disambiguateHandler = Handler(Looper.getMainLooper())
    private var pendingTripleTap = false
    private val pendingTripleRunnable = Runnable {
        if (!pendingTripleTap) return@Runnable
        reset()
        onTripleTap.run()
    }

    fun reset() {
        cancelPendingTripleTap()
        activeCount = 0
        tapStreak = 0
        lastTapUpTimeMs = 0L
    }

    private fun cancelPendingTripleTap() {
        if (pendingTripleTap) {
            pendingTripleTap = false
        }
        disambiguateHandler.removeCallbacks(pendingTripleRunnable)
    }

    fun onTouchEvent(event: MotionEvent) {
        val offsetX = event.rawX - event.x
        val offsetY = event.rawY - event.y

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val rx = event.getX(idx) + offsetX
                val ry = event.getY(idx) + offsetY
                if (isExcludedPoint.contains(rx, ry)) {
                    val existing = findSlot(pid)
                    if (existing >= 0) removeSlot(existing)
                    return
                }
                // 第 3 击刚结束处于等待窗口时若在同点半径内按下第 4 下，立刻撤回待定的 3 击恢复
                // 避免点按稍慢时在 350ms 瞬间提前退出隐藏态。
                if (pendingTripleTap && withinAnchor(rx, ry, event.eventTime)) {
                    cancelPendingTripleTap()
                }
                trackPointer(pid, rx, ry, event.eventTime)
            }

            MotionEvent.ACTION_MOVE -> {
                if (activeCount == 0) return
                val count = event.pointerCount
                for (i in 0 until count) {
                    val slot = findSlot(event.getPointerId(i))
                    if (slot < 0 || moved[slot]) continue
                    val rx = event.getX(i) + offsetX
                    val ry = event.getY(i) + offsetY
                    val dx = rx - downRawX[slot]
                    val dy = ry - downRawY[slot]
                    if (dx * dx + dy * dy > touchSlopSq) {
                        moved[slot] = true
                    }
                }
            }

            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val pid = event.getPointerId(idx)
                val slot = findSlot(pid)
                if (slot < 0) return

                val wasMoved = moved[slot]
                val pressDownTime = downTimeMs[slot]
                removeSlot(slot)

                val upTime = event.eventTime
                val holdMs = upTime - pressDownTime
                if (wasMoved || holdMs < 0L || holdMs > TAP_MAX_HOLD_MS) return

                val rx = event.getX(idx) + offsetX
                val ry = event.getY(idx) + offsetY
                if (isExcludedPoint.contains(rx, ry)) return

                advanceTapStreak(rx, ry, upTime)
            }

            MotionEvent.ACTION_CANCEL -> {
                reset()
            }
        }
    }

    private fun withinAnchor(rx: Float, ry: Float, eventTimeMs: Long): Boolean {
        if (tapStreak <= 0 || (eventTimeMs - lastTapUpTimeMs) > TRIPLE_TAP_INTERVAL_MS) return false
        val dx = rx - anchorX
        val dy = ry - anchorY
        return (dx * dx + dy * dy) <= maxTapRadiusSq
    }

    private fun advanceTapStreak(rx: Float, ry: Float, upTime: Long) {
        cancelPendingTripleTap()
        val withinTime = tapStreak > 0 && (upTime - lastTapUpTimeMs) <= TRIPLE_TAP_INTERVAL_MS
        val dx = rx - anchorX
        val dy = ry - anchorY
        val withinRadius = (dx * dx + dy * dy) <= maxTapRadiusSq

        if (withinTime && withinRadius) {
            tapStreak++
        } else {
            tapStreak = 1
            anchorX = rx
            anchorY = ry
        }
        lastTapUpTimeMs = upTime

        if (tapStreak == 3) {
            if (onQuintupleTap == null) {
                reset()
                onTripleTap.run()
            } else {
                pendingTripleTap = true
                disambiguateHandler.postDelayed(pendingTripleRunnable, TRIPLE_TAP_DISAMBIGUATE_MS)
            }
        } else if (tapStreak >= 5) {
            reset()
            onQuintupleTap?.run()
        }
    }

    private fun findSlot(pointerId: Int): Int {
        for (i in 0 until activeCount) {
            if (pointerIds[i] == pointerId) return i
        }
        return -1
    }

    private fun trackPointer(pointerId: Int, rx: Float, ry: Float, downTime: Long) {
        val existing = findSlot(pointerId)
        val slot = if (existing >= 0) {
            existing
        } else {
            if (activeCount >= MAX_TRACKED_POINTERS) return
            activeCount++
        }
        pointerIds[slot] = pointerId
        downRawX[slot] = rx
        downRawY[slot] = ry
        downTimeMs[slot] = downTime
        moved[slot] = false
    }

    private fun removeSlot(slot: Int) {
        val last = activeCount - 1
        if (slot < last) {
            pointerIds[slot] = pointerIds[last]
            downRawX[slot] = downRawX[last]
            downRawY[slot] = downRawY[last]
            downTimeMs[slot] = downTimeMs[last]
            moved[slot] = moved[last]
        }
        activeCount = last
    }
}
