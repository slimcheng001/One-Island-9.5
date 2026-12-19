package com.oneisland.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.min

/** In-app rendition of the launcher mark: glowing ring with a live island pill. */
class IslandLogoView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desired = (56 * resources.displayMetrics.density).toInt()
        val w = resolveSize(desired, widthMeasureSpec)
        val h = resolveSize(desired, heightMeasureSpec)
        val size = min(w, h)
        setMeasuredDimension(size, size)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val scale = size / 108f
        canvas.save()
        canvas.translate((width - size) / 2f, (height - size) / 2f)
        canvas.scale(scale, scale)

        haloPaint.shader = RadialGradient(
            54f, 54f, 42f,
            intArrayOf(IslandColors.alpha(IslandColors.PRIMARY, 0.38f), IslandColors.alpha(IslandColors.PRIMARY, 0f)),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(54f, 54f, 42f, haloPaint)
        haloPaint.shader = null

        fillPaint.color = 0xFF0B1430.toInt()
        canvas.drawCircle(54f, 54f, 25f, fillPaint)

        strokePaint.color = 0xFF3159D8.toInt()
        strokePaint.strokeWidth = 2.4f
        canvas.drawCircle(54f, 54f, 31f, strokePaint)

        strokePaint.color = IslandColors.CYAN
        strokePaint.strokeWidth = 3f
        canvas.drawArc(RectF(23f, 23f, 85f, 85f), 225f, 45f, false, strokePaint)

        strokePaint.color = 0xFFFF6B92.toInt()
        canvas.drawArc(RectF(23f, 23f, 85f, 85f), 45f, 45f, false, strokePaint)

        strokePaint.color = IslandColors.alpha(0xFF2C55D8.toInt(), 0.35f)
        strokePaint.strokeWidth = 7f
        canvas.drawRoundRect(RectF(27f, 42f, 81f, 66f), 12f, 12f, strokePaint)

        val pill = RectF(27f, 42f, 81f, 66f)
        fillPaint.color = 0xFF070C1C.toInt()
        canvas.drawRoundRect(pill, 12f, 12f, fillPaint)
        strokePaint.color = 0xFF6A8CFF.toInt()
        strokePaint.strokeWidth = 1.8f
        canvas.drawRoundRect(pill, 12f, 12f, strokePaint)

        fillPaint.color = IslandColors.CYAN
        canvas.drawCircle(43f, 54f, 2.6f, fillPaint)
        fillPaint.color = IslandColors.TEXT
        canvas.drawRoundRect(RectF(48f, 52.6f, 60f, 55.4f), 1.4f, 1.4f, fillPaint)
        fillPaint.color = 0xFFFF6B92.toInt()
        canvas.drawCircle(65f, 54f, 2.6f, fillPaint)

        canvas.restore()
    }
}
