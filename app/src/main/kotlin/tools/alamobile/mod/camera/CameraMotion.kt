// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.provider.Settings
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.LinearLayout

internal object CameraMotion {
    const val contentMillis = 200L
    const val menuMillis = 220L
    const val feedbackMillis = 120L
    val easing = PathInterpolator(.2f, .8f, .2f, 1f)

    fun enabled(context: Context) = ValueAnimator.areAnimatorsEnabled() &&
        Settings.Global.getFloat(context.contentResolver, Settings.Global.TRANSITION_ANIMATION_SCALE, 1f) > 0f

    fun reset(view: View) {
        view.animate().cancel()
        view.alpha = 1f
        view.translationX = 0f
        view.translationY = 0f
    }

    fun panel(view: View, open: Boolean, finished: (() -> Unit)? = null) {
        view.animate().withEndAction(null).cancel()
        val alpha = if (open) 1f else 0f
        val scale = if (open) 1f else .99f
        if (!enabled(view.context)) {
            view.alpha = alpha
            view.scaleX = scale
            view.scaleY = scale
            finished?.invoke()
            return
        }
        view.animate().alpha(alpha).scaleX(scale).scaleY(scale)
            .setDuration(if (open) contentMillis else 180L).setInterpolator(easing)
            .withEndAction { finished?.invoke() }.start()
    }

    fun enter(view: View, distance: Float, startAlpha: Float = .88f, duration: Long = contentMillis) {
        reset(view)
        if (!view.isAttachedToWindow || !enabled(view.context)) return
        view.alpha = startAlpha
        view.translationX = distance
        view.animate().alpha(1f).translationX(0f).setDuration(duration).setInterpolator(easing).start()
    }
}

/** Segments share one continuous indicator; child buttons remain the original independent hit targets. */
internal class CameraSegments(context: Context, private val colors: CameraPalette, private val visualHeight: Int) :
    LinearLayout(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bounds = RectF()
    private var position = 0f
    private var selected = -1
    private var motion: ValueAnimator? = null

    init { setWillNotDraw(false) }

    fun select(index: Int, animate: Boolean) {
        if (selected == index) return
        motion?.cancel()
        val first = selected < 0
        selected = index
        if (!animate || first || !isAttachedToWindow || !CameraMotion.enabled(context)) {
            position = index.toFloat()
            invalidate()
            return
        }
        motion = ValueAnimator.ofFloat(position, index.toFloat()).apply {
            duration = CameraMotion.contentMillis
            interpolator = CameraMotion.easing
            addUpdateListener {
                position = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (childCount == 0 || width <= 0) return
        val height = ViewGlass.dp(context, visualHeight).toFloat()
        val top = (this.height - height) / 2f
        val inset = ViewGlass.dp(context, 2).toFloat()
        val radius = ViewGlass.dp(context, 9).toFloat()
        paint.color = ViewGlass.tint(colors.ink, if (colors.dark) .09f else .075f)
        bounds.set(0f, top, width.toFloat(), top + height)
        canvas.drawRoundRect(bounds, radius, radius, paint)
        if (selected < 0) return
        val cell = width.toFloat() / childCount
        paint.color = colors.accent
        bounds.set(position * cell + inset, top + inset, (position + 1f) * cell - inset, top + height - inset)
        canvas.drawRoundRect(bounds, radius - inset, radius - inset, paint)
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        if (selected >= 0) position = selected.toFloat()
        super.onDetachedFromWindow()
    }
}

internal class CameraExpandArrow(context: Context, color: Int) : View(context) {
    private val pen = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeCap = Paint.Cap.ROUND
        strokeWidth = ViewGlass.dp(context, 1).toFloat().coerceAtLeast(1f)
    }
    private var expanded = false

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun showExpanded(value: Boolean, animate: Boolean) {
        if (expanded == value) return
        expanded = value
        animate().cancel()
        val target = if (value) 180f else 0f
        if (animate && isShown && CameraMotion.enabled(context)) {
            animate().rotation(target).setDuration(CameraMotion.contentMillis).setInterpolator(CameraMotion.easing).start()
        } else rotation = target
    }

    override fun onDraw(canvas: Canvas) {
        val span = ViewGlass.dp(context, 3).toFloat()
        val x = width / 2f
        val y = height / 2f
        canvas.drawLine(x - span, y - span / 2, x, y + span / 2, pen)
        canvas.drawLine(x, y + span / 2, x + span, y - span / 2, pen)
    }
}



/** Shared numeric editor surface, with independent accessible step and edit hit targets. */
internal class CameraNumberGroup(
    context: Context, colors: CameraPalette, compact: Boolean, largeFont: Boolean,
) : LinearLayout(context) {
    private val divider = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ViewGlass.tint(colors.ink, .13f)
        strokeWidth = ViewGlass.dp(context, 1).toFloat()
    }

    init {
        gravity = android.view.Gravity.CENTER_VERTICAL
        background = ViewGlass.numberGroup(context, colors, compact, largeFont)
        setPadding(0, 0, 0, 0)
        setWillNotDraw(false)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (childCount != 3) return
        val center = getChildAt(1)
        val top = height * .32f
        val bottom = height * .68f
        canvas.drawLine(center.left.toFloat(), top, center.left.toFloat(), bottom, divider)
        canvas.drawLine(center.right.toFloat(), top, center.right.toFloat(), bottom, divider)
    }
}
