// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.content.Context
import android.content.res.Configuration
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.TransitionDrawable
import android.graphics.drawable.StateListDrawable
import android.view.Gravity
import android.widget.Button
import android.widget.SeekBar
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import top.yukonga.miuix.kmp.theme.Colors
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme
import kotlin.math.roundToInt

internal data class CameraPalette(
    val dark: Boolean,
    val ink: Int,
    val secondary: Int,
    val accent: Int,
    val track: Int,
    val row: Int,
    val surface: Int,
    val onAccent: Int,
)

internal fun cameraPalette(dark: Boolean, scheme: Colors): CameraPalette {
    val ink = ColorUtils.blendARGB(scheme.onSurface.toArgb(), scheme.onSurfaceVariantSummary.toArgb(), .32f)
    return CameraPalette(
        dark, ink, scheme.onSurfaceVariantSummary.toArgb(), scheme.primary.toArgb(),
        ColorUtils.blendARGB(scheme.sliderBackground.toArgb(), ink, .08f),
        ColorUtils.blendARGB(scheme.surface.toArgb(), ink, .045f), scheme.surface.toArgb(), scheme.onPrimary.toArgb(),
    )
}

internal object ViewGlass {
    const val entryWidth = 48
    const val entryHeight = 48
    const val motionMillis = 160L
    private val darkPalette by lazy { cameraPalette(true, darkColorScheme()) }
    private val lightPalette by lazy { cameraPalette(false, lightColorScheme()) }
    val palette: CameraPalette get() = darkPalette

    fun paletteFor(context: Context): CameraPalette =
        if (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK ==
            Configuration.UI_MODE_NIGHT_YES) darkPalette else lightPalette

    fun dp(context: Context, value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
    fun tint(color: Int, opacity: Float) = ColorUtils.setAlphaComponent(color, (opacity * 255).roundToInt())

    fun tile(context: Context, color: Int, radius: Int, stroke: Int? = null) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(context, radius).toFloat()
        stroke?.let { setStroke(dp(context, 1).coerceAtLeast(1), it) }
    }

    fun panel(context: Context, colors: CameraPalette) = tile(context, tint(colors.surface, .92f), 15)

    fun numberGroup(context: Context, colors: CameraPalette, compact: Boolean, largeFont: Boolean): Drawable {
        val height = if (largeFont) 35 else if (compact) 31 else 36
        val touch = if (largeFont) 50 else if (compact) 44 else 48
        return InsetDrawable(tile(context, tint(colors.ink, .055f), 10, tint(colors.ink, .17f)),
            dp(context, 2), dp(context, (touch - height) / 2), dp(context, 2), dp(context, (touch - height) / 2))
    }

    fun listSurface(context: Context, colors: CameraPalette) =
        tile(context, tint(colors.ink, if (colors.dark) .065f else .045f), 10)

    fun numberBackground(context: Context, colors: CameraPalette) = RippleDrawable(
        ColorStateList.valueOf(tint(colors.accent, .14f)),
        StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), tile(context, tint(colors.accent, .06f), 10, colors.accent))
            addState(intArrayOf(), tile(context, tint(colors.ink, .035f), 10, tint(colors.ink, .2f)))
            if (CameraMotion.enabled(context)) {
                setEnterFadeDuration(CameraMotion.feedbackMillis.toInt())
                setExitFadeDuration(CameraMotion.feedbackMillis.toInt())
            }
        },
        tile(context, Color.WHITE, 10),
    )

    fun pressFeedback(context: Context, colors: CameraPalette) = RippleDrawable(
        ColorStateList.valueOf(tint(colors.accent, .14f)), null, tile(context, Color.WHITE, 9),
    )

    fun insetFeedback(context: Context, colors: CameraPalette, compact: Boolean) =
        InsetDrawable(pressFeedback(context, colors), dp(context, 3), dp(context, if (compact) 8 else 6),
            dp(context, 3), dp(context, if (compact) 8 else 6))

    fun button(context: Context, label: String, colors: CameraPalette = palette, action: () -> Unit) =
        Button(context).apply {
            text = label
            textSize = 13f
            isAllCaps = false
            typeface = android.graphics.Typeface.DEFAULT
            isSingleLine = true
            includeFontPadding = false
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            stateListAnimator = null
            setPadding(dp(context, 4), 0, dp(context, 4), 0)
            style(this, false, colors)
            setOnClickListener { action() }
        }

    fun gameEntry(context: Context, colors: CameraPalette, action: () -> Unit) = button(context, "View", colors, action).apply {
        textSize = 12f
        contentDescription = "View，打开相机调校"
        elevation = dp(context, 5).toFloat()
        styleEntry(this, colors)
        alpha = .60f
    }

    fun styleEntry(button: Button, colors: CameraPalette) {
        button.tag = null
        style(button, true, colors)
        button.background = InsetDrawable(button.background, dp(button.context, 4), dp(button.context, 8),
            dp(button.context, 4), dp(button.context, 8))
    }

    fun textColors(colors: CameraPalette, selected: Boolean = false): ColorStateList {
        val disabled = ColorUtils.blendARGB(colors.ink, colors.secondary, .70f)
        return ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(disabled, if (selected) colors.onAccent else colors.ink))
    }

    fun styleSegment(button: Button, active: Boolean, colors: CameraPalette) {
        if (button.tag == active && button.background != null) return
        button.tag = active
        button.isSelected = active
        button.background = insetFeedback(button.context, colors, true)
        button.setTextColor(textColors(colors, active))
    }

    fun styleSlider(bar: SeekBar, colors: CameraPalette, compact: Boolean) {
        val context = bar.context
        val height = dp(context, if (compact) 17 else 28)
        bar.splitTrack = false
        bar.progressBackgroundTintList = null
        bar.progressTintList = null
        bar.thumbTintList = null
        bar.progressDrawable = LayerDrawable(arrayOf(PillProgress(colors, height))).apply {
            setId(0, android.R.id.progress)
            setLayerHeight(0, height)
            setLayerGravity(0, Gravity.FILL_HORIZONTAL or Gravity.CENTER_VERTICAL)
        }
        val thumbSize = (height * .72f).roundToInt()
        val halo = dp(context, 2)
        fun thumb() = tile(context, colors.onAccent, 12).apply { setSize(thumbSize, thumbSize) }
        bar.thumb = StateListDrawable().apply {
            val outerSize = thumbSize + 2 * halo
            addState(intArrayOf(android.R.attr.state_pressed), LayerDrawable(arrayOf(
                tile(context, tint(colors.onAccent, .36f), 12).apply { setSize(outerSize, outerSize) },
                InsetDrawable(thumb(), halo),
            )))
            addState(intArrayOf(), InsetDrawable(thumb(), halo))
            if (CameraMotion.enabled(context)) {
                setEnterFadeDuration(80)
                setExitFadeDuration(100)
            }
        }
        bar.thumbOffset = thumbSize / 2 + halo
    }

    /** The progress end is a round cap centered on the actual SeekBar thumb even at the endpoints. */
    private class PillProgress(private val colors: CameraPalette, private val height: Int) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rect = RectF()
        override fun draw(canvas: Canvas) {
            val r = height / 2f
            val center = bounds.exactCenterY()
            val left = bounds.left - r
            val right = bounds.right + r
            rect.set(left, center - r, right, center + r)
            paint.color = tint(colors.ink, if (colors.dark) .17f else .14f)
            canvas.drawRoundRect(rect, r, r, paint)
            val progress = level / 10000f
            val end = if (layoutDirection == android.view.View.LAYOUT_DIRECTION_RTL) {
                rect.left = bounds.right - bounds.width() * progress - r
                right
            } else bounds.left + bounds.width() * progress + r
            rect.right = end
            paint.color = colors.accent
            canvas.drawRoundRect(rect, r, r, paint)
        }
        override fun onLevelChange(level: Int): Boolean { invalidateSelf(); return true }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Suppress("DEPRECATION") override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    fun style(button: Button, active: Boolean, colors: CameraPalette = palette, animate: Boolean = false) {
        val previous = button.tag as? Boolean
        if (previous == active) return
        button.tag = active
        button.isSelected = active
        val background = if (active) colors.accent else tint(colors.ink, if (colors.dark) .085f else .065f)
        val surface = tile(button.context, background, 9)
        val old = if (previous == true) colors.accent else tint(colors.ink, if (colors.dark) .085f else .065f)
        val fade = if (animate && previous != null && CameraMotion.enabled(button.context)) TransitionDrawable(arrayOf(
            tile(button.context, old, 9), surface,
        )).apply { isCrossFadeEnabled = true } else null
        button.background = RippleDrawable(ColorStateList.valueOf(tint(colors.accent, .14f)), fade ?: surface, null)
        fade?.startTransition(CameraMotion.feedbackMillis.toInt())
        button.setTextColor(textColors(colors, active))
    }
}
