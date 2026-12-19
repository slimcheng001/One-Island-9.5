package com.oneisland.overlay

import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Motion tokens and a damped-spring interpolator adapted from Mohnish Island (MIT).
 *
 * Source: https://github.com/mohnish-ydv/mohnish-island, commit c5251b7
 *  - Logic.kt `AnimTokens`
 *  - OverlayController.kt: expand spring(damping 0.88, stiffness 300), collapse
 *    spring(0.92, 420), grow-in 300 ms, shrink-out 200 ms, content 200 ms.
 *
 * The One UI 9.5-style adaptation here is a transient island: it grows from a small dot
 * when a live activity arrives, springs between activities, and shrinks away completely
 * when the activity ends. There is no permanently visible idle pill.
 */
internal object IslandMotion {
    const val REVEAL_MS = 300
    const val EXIT_MS = 200
    const val EXPAND_MS = 300
    const val COLLAPSE_MS = 220
    const val SWAP_SHRINK_MS = 170
    const val SWAP_GROW_MS = 300
    const val PRESS_IN_MS = 90
    const val PRESS_OUT_MS = 150
    const val AUTO_COLLAPSE_MS = 6_000L

    /** Compose-style critically/under-damped spring sampled over [durationMs]. */
    fun spring(dampingRatio: Float, stiffness: Float, durationMs: Int): Interpolator =
        DampedSpringInterpolator(dampingRatio, stiffness, durationMs)

    /** The FastOutSlowIn cubic used by the reference for collapse and content fades. */
    fun fastOutSlowIn(): Interpolator = PathInterpolator(0.4f, 0f, 0.2f, 1f)
}

/**
 * Returns a 0..1 progress curve for a spring with initial position 0, initial velocity 0
 * and target 1. [dampingRatio] must be less than 1 for the under-damped form; callers use
 * 0.88–0.92. A time-normalised interpolator keeps using the framework ValueAnimator.
 */
internal class DampedSpringInterpolator(
    private val dampingRatio: Float,
    private val stiffness: Float,
    private val durationMs: Int
) : Interpolator {
    private val naturalFrequency = sqrt(stiffness.coerceAtLeast(1f))
    private val dampedFrequency = naturalFrequency * sqrt((1f - dampingRatio * dampingRatio).coerceAtLeast(0.0001f))

    override fun getInterpolation(input: Float): Float {
        if (input >= 1f) return 1f
        if (input <= 0f) return 0f
        val seconds = input * (durationMs / 1000f)
        val decay = exp(-dampingRatio * naturalFrequency * seconds)
        val oscillation = cos(dampedFrequency * seconds) +
            (dampingRatio * naturalFrequency / dampedFrequency) * sin(dampedFrequency * seconds)
        return 1f - decay * oscillation
    }
}

/**
 * Compact-pill gesture reducer adapted from Mohnish Island's `PillGestureReducer`
 * (MIT; Logic.kt in the repository referenced above).
 *
 * Tap expands. A horizontal pull follows with rubber-band resistance; crossing 22% of the
 * pill width swaps to the next/previous activity (when there is more than one), a short
 * pull springs back and still counts as a tap. Vertical motion is ignored.
 */
internal class IslandPillGesture(
    private val pillWidthPx: () -> Float,
    private val touchSlopPx: Float,
    private val tapMovePx: Float,
    private val minSwipeThresholdPx: Float,
    private val maxDragPx: Float
) {
    enum class Effect { NONE, TAP, DRAG, SWAP_NEXT, SWAP_PREVIOUS, SPRING_BACK, SPRING_BACK_TAP }

    var dragOffsetPx: Float = 0f
        private set

    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L
    private var rawDx = 0f
    private var isDown = false
    private var dragging = false

    fun onDown(x: Float, y: Float, timeMs: Long): Effect {
        downX = x
        downY = y
        downTime = timeMs
        rawDx = 0f
        dragOffsetPx = 0f
        isDown = true
        dragging = false
        return Effect.NONE
    }

    fun onMove(x: Float, y: Float): Effect {
        if (!isDown) return Effect.NONE
        val dx = x - downX
        val dy = y - downY
        if (!dragging && abs(dx) > touchSlopPx && abs(dx) > abs(dy)) dragging = true
        if (!dragging) return Effect.NONE
        rawDx = dx
        dragOffsetPx = cappedResistedOffset(dx, maxDragPx)
        return Effect.DRAG
    }

    fun onUp(x: Float, y: Float, timeMs: Long, cardCount: Int): Effect {
        if (!isDown) return Effect.NONE
        isDown = false
        if (dragging) {
            dragging = false
            dragOffsetPx = 0f
            val threshold = maxOf(pillWidthPx() * 0.22f, minSwipeThresholdPx)
            val moved = rawDx
            return when {
                abs(moved) >= threshold && cardCount > 1 ->
                    if (moved < 0f) Effect.SWAP_NEXT else Effect.SWAP_PREVIOUS
                abs(moved) >= threshold -> Effect.SPRING_BACK
                else -> Effect.SPRING_BACK_TAP
            }
        }
        val distance = sqrt((x - downX) * (x - downX) + (y - downY) * (y - downY))
        return if (timeMs - downTime < TAP_TIMEOUT_MS && distance <= tapMovePx) Effect.TAP else Effect.NONE
    }

    fun onCancel(): Effect {
        val wasDragging = dragging
        isDown = false
        dragging = false
        dragOffsetPx = 0f
        return if (wasDragging) Effect.SPRING_BACK else Effect.NONE
    }

    companion object {
        private const val TAP_TIMEOUT_MS = 400L

        /** Rubber-band with an absolute cap; knee/cap shape preserved from the reference. */
        fun cappedResistedOffset(rawDx: Float, capPx: Float): Float {
            if (capPx <= 0f) return 0f
            val knee = capPx * (0.75f / 0.26f)
            return capPx * (1f - 1f / (abs(rawDx) / knee + 1f)) * if (rawDx < 0f) -1f else 1f
        }
    }
}
