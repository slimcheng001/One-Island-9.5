package com.oneisland.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator

/** Small custom switch so the app keeps one visual language on every OEM skin. */
class IslandSwitch @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val density = resources.displayMetrics.density
    private val switchWidth = 46f * density
    private val switchHeight = 27f * density
    private val thumbRadius = 10.2f * density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val thumbShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x33000000 }
    private var progress = 0f
    private var animator: ValueAnimator? = null

    var isChecked: Boolean = false
        private set

    var onCheckedChange: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "开关"
        setOnClickListener {
            if (isEnabled) toggle()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(switchWidth.toInt(), switchHeight.toInt())
    }

    fun setChecked(checked: Boolean, animate: Boolean = false) {
        if (isChecked == checked && progress == if (checked) 1f else 0f) return
        isChecked = checked
        if (animate) animateTo(if (checked) 1f else 0f) else {
            animator?.cancel()
            progress = if (checked) 1f else 0f
            invalidate()
        }
    }

    private fun toggle() {
        val next = !isChecked
        isChecked = next
        animateTo(if (next) 1f else 0f)
        onCheckedChange?.invoke(next)
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(progress, target).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = switchWidth
        val h = switchHeight
        val radius = h / 2f
        trackPaint.color = blend(IslandColors.TRACK, IslandColors.PRIMARY, progress)
        canvas.drawRoundRect(0f, 0f, w, h, radius, radius, trackPaint)

        val start = thumbRadius + 2.6f * density
        val end = w - thumbRadius - 2.6f * density
        val cx = start + (end - start) * progress
        val cy = h / 2f
        thumbShadowPaint.color = 0x33000000
        canvas.drawCircle(cx, cy + 1.2f * density, thumbRadius + 0.6f * density, thumbShadowPaint)
        canvas.drawCircle(cx, cy, thumbRadius, thumbPaint)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.38f
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.isCheckable = true
        info.isChecked = isChecked
        info.className = "android.widget.Switch"
    }

    private fun blend(from: Int, to: Int, fraction: Float): Int {
        val f = fraction.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * f).toInt(),
            (Color.red(from) + (Color.red(to) - Color.red(from)) * f).toInt(),
            (Color.green(from) + (Color.green(to) - Color.green(from)) * f).toInt(),
            (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * f).toInt()
        )
    }
}
