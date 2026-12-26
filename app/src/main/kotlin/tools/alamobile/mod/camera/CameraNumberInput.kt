// SPDX-License-Identifier: Apache-2.0
package tools.alamobile.mod.camera

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import androidx.core.graphics.drawable.toDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged
import tools.alamobile.mod.R

/** A normal focusable window, so the active Android IME can resize it in either process. */
internal class CameraNumberInput(
    private val context: Context,
    private val draft: CameraNumericDraft,
    private val colors: CameraPalette,
    private val bounds: ClosedFloatingPointRange<Float>,
    detail: String,
    private val onDismiss: () -> Unit,
    private val onApply: (Float) -> Unit,
) {
    private val dialog = Dialog(context)
    private val ime = context.getSystemService(InputMethodManager::class.java)
    private var replacingText = false
    private val input = EditText(context).apply {
        tag = "camera_system_number_input"
        setSingleLine(true)
        val flags = (if (bounds.start < 0) InputType.TYPE_NUMBER_FLAG_SIGNED else 0) or
            (if (draft.canEnterDecimal) InputType.TYPE_NUMBER_FLAG_DECIMAL else 0)
        // Keep the IME numeric and let the shared parser accept locale decimal/minus characters.
        setRawInputType(InputType.TYPE_CLASS_NUMBER or flags)
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setTextColor(colors.ink)
        background = ViewGlass.numberBackground(context, colors)
        textSize = 23f
        minHeight = dp(54)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        filters = arrayOf(InputFilter.LengthFilter(15))
        setText(draft.text)
        selectAll()
        doAfterTextChanged {
            if (!replacingText) draft.replaceInput(it.toString())
            update()
        }
        setOnEditorActionListener { _, action, event ->
            val done = action == EditorInfo.IME_ACTION_DONE ||
                event?.let { it.action == KeyEvent.ACTION_UP && it.keyCode == KeyEvent.KEYCODE_ENTER } == true
            if (done) submit()
            done
        }
    }
    private val title = label("", 18, colors.ink).apply {
        androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
        typeface = android.graphics.Typeface.DEFAULT
    }
    private val unit = label(draft.unit, 15, colors.secondary).apply { gravity = Gravity.CENTER_VERTICAL }
    private val hint = label("", 13, colors.secondary)
    private val apply = button(android.R.string.ok, ::submit).also { ViewGlass.style(it, true, colors) }
    private val axis = ViewGlass.button(context, "", colors) {
        if (draft.toggleAxis(bounds.start, bounds.endInclusive)) {
            replacingText = true
            try {
                input.setText(draft.text)
                input.selectAll()
            } finally {
                replacingText = false
            }
        }
        update()
    }

    init {
        dialog.setContentView(ScrollView(context).apply {
            background = ViewGlass.tile(context, colors.surface, 18)
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(18), dp(16), dp(18), dp(14))
                addView(title, MATCH_PARENT, WRAP_CONTENT)
                addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(input, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                    addView(unit, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT).apply { marginStart = dp(10) })
                }, spaced(8))
                addView(hint, spaced(8))
                if (draft.canSwitchAxis) addView(axis.apply { minimumHeight = dp(44) }, spaced(6))
                if (detail.isNotBlank()) addView(label(detail, 12, colors.secondary), spaced(6))
                if (hasCameraGameDefault(draft.field)) {
                    addView(ViewGlass.button(context, "跟随游戏", colors) { onApply(0f) }.apply { minimumHeight = dp(44) }, spaced(6))
                }
                addView(LinearLayout(context).apply {
                    addView(button(android.R.string.cancel, dialog::cancel), LinearLayout.LayoutParams(0, dp(48), 1f))
                    addView(apply, LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = dp(8) })
                }, spaced(10))
            })
        })
        dialog.setOnDismissListener { onDismiss() }
        dialog.setOnShowListener {
            input.requestFocus()
            input.post { if (dialog.isShowing && input.hasFocus()) ime?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT) }
        }
        update()
    }

    fun show() {
        val window = checkNotNull(dialog.window)
        window.setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
        window.setGravity(Gravity.CENTER)
        if (CameraMotion.enabled(context)) window.setWindowAnimations(R.style.CameraWindowMotion)
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
        dialog.show()
        window.setLayout(minOf(dp(380), context.resources.displayMetrics.widthPixels - dp(24)), WRAP_CONTENT)
    }

    fun dismiss() {
        if (!dialog.isShowing) return
        ime?.hideSoftInputFromWindow(input.windowToken, 0)
        input.clearFocus()
        dialog.dismiss()
    }

    private fun submit() {
        draft.read(bounds.start, bounds.endInclusive)?.let(onApply) ?: update(showError = true)
    }

    private fun update(showError: Boolean = false) {
        val caption = cameraText(context, R.string.camera_number_title, "%1\$s · %2\$s")
            .format(draft.axisName, draft.unit)
        if (title.text != caption) {
            title.text = caption
            input.contentDescription = caption
        }
        unit.text = draft.unit
        val valid = draft.read(bounds.start, bounds.endInclusive) != null
        val axisLabel = when {
            draft.horizontal -> "水平范围"
            draft.field == CameraField.FOV -> "垂直范围"
            else -> "范围"
        }
        val range = "$axisLabel ${draft.bound(bounds.start)} 至 ${draft.bound(bounds.endInclusive)} ${draft.unit} · 步进 ${draft.step}"
        hint.text = if (!valid && (showError || draft.text.isNotBlank())) "$range\n请输入范围内的有效步进值" else range
        apply.isEnabled = valid
        if (draft.canSwitchAxis) axis.text = if (draft.horizontal) {
            cameraText(context, R.string.camera_vertical_fov, "按垂直 FOV 输入")
        } else cameraText(context, R.string.camera_horizontal_fov, "按水平 FOV 输入")
    }

    private fun spaced(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }

    private fun label(value: String, size: Int, color: Int) = TextView(context).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
    }

    private fun button(label: Int, action: () -> Unit) = ViewGlass.button(context, context.getString(label), colors, action)
    private fun dp(value: Int) = ViewGlass.dp(context, value)
}
