// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionContext
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import top.yukonga.miuix.kmp.basic.Slider
import kotlin.math.roundToInt

/** Uses the same Miuix control, ambient colors and drag behavior as the Overlay settings. */
@SuppressLint("ViewConstructor")
internal class CameraAppSlider(
    context: Context,
    parent: CompositionContext,
    label: String,
    onChange: (index: Int, trackingTouch: Boolean) -> Unit,
    onFinished: () -> Unit,
) : FrameLayout(context) {
    private data class Position(
        val min: Int = 0,
        val max: Int = 1,
        val index: Int = 0,
        val enabled: Boolean = false,
        val formatted: String = "",
    )

    private val position = mutableStateOf(Position())
    private var touching = false
    private val finishTouch = Runnable {
        touching = false
        onFinished()
    }

    init {
        addView(ComposeView(context).apply {
            setParentCompositionContext(parent)
            setContent {
                val current = position.value
                Slider(
                    value = current.index.toFloat(),
                    onValueChange = { onChange(it.roundToInt(), touching) },
                    onValueChangeFinished = onFinished,
                    modifier = Modifier.fillMaxWidth().semantics {
                        contentDescription = label
                        stateDescription = current.formatted
                    },
                    enabled = current.enabled && current.max > current.min,
                    valueRange = current.min.toFloat()..maxOf(current.max, current.min + 1).toFloat(),
                )
            }
        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
    }

    fun render(bar: android.widget.SeekBar, formatted: String) {
        position.value = Position(bar.min, bar.max, bar.progress, bar.isEnabled, formatted)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            removeCallbacks(finishTouch)
            if (touching) finishTouch.run()
            touching = true
        }
        val consumed = super.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_CANCEL || event.actionMasked == MotionEvent.ACTION_UP) {
            post(finishTouch)
        } else if (!consumed && event.actionMasked == MotionEvent.ACTION_DOWN) {
            touching = false
        }
        return consumed
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(finishTouch)
        touching = false
        super.onDetachedFromWindow()
    }
}
