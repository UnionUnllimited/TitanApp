package com.titanvps.app.ui.newyear

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The garland across the top of Главная (as on Windows): a thin wire in soft swags between
 * hooks, with bulbs, lit as the VPN goes. Off: dim. Connecting: a light runs along the bulbs
 * (back the other way while it goes off). Connected: they glow and softly twinkle. Levels are
 * 0 (dim) … 1 (fully lit).
 */
internal object Garland {

    const val MIN_BULBS = 8
    const val MAX_BULBS = 14

    /** A bulb for about this much width, dp: 12 on a phone. */
    const val WIDTH_PER_BULB = 34f

    /** A swag for about this much width, dp: two on a phone, hooked in the middle. */
    const val WIDTH_PER_SWAG = 260f

    /** Red, gold, green, blue, in turn from the left. */
    const val COLORS = 4

    /** One run of the light along the bulbs while connecting, with its run-out. */
    const val CHASE_SECONDS = 2.0

    /** Bulbs the light runs on past the last one (its tail fades there) before the next run. */
    private const val CHASE_RUN_OUT = 4

    /** While connecting the bulbs aren't quite dark. */
    private const val CHASE_FLOOR = 0.12f

    /** Seconds for one twinkle of a bulb, each its own. */
    private val TWINKLE_SECONDS = doubleArrayOf(2.6, 3.4, 4.2, 3.0)

    fun bulbCount(widthDp: Float): Int = (widthDp / WIDTH_PER_BULB).roundToInt().coerceIn(MIN_BULBS, MAX_BULBS)

    fun swagCount(widthDp: Float): Int = max(1, (widthDp / WIDTH_PER_SWAG).roundToInt())

    /** Bulb [i]'s place across, 0…1: evenly, half a step in from each edge. */
    fun bulbAt(i: Int, count: Int): Float = (i + 0.5f) / count

    /**
     * The wire's height at [u] (0 the left edge … 1 the right one) with [swags] swags: [top] at
     * the hooks, [sag] lower in the middle of each (a parabola: a hanging wire's curve at such a sag).
     */
    fun wireY(u: Float, swags: Int, top: Float, sag: Float): Float {
        val along = (u * swags).coerceIn(0f, swags.toFloat())
        val local = along - along.toInt().coerceAtMost(swags - 1)
        return top + 4f * sag * local * (1f - local)
    }

    /** The wire's slope there, for [width] across in the same units as [sag]. */
    fun wireSlope(u: Float, swags: Int, sag: Float, width: Float): Float {
        val along = (u * swags).coerceIn(0f, swags.toFloat())
        val local = along - along.toInt().coerceAtMost(swags - 1)
        return 4f * sag * (1f - 2f * local) * swags / width
    }

    /** Connecting: a light runs left to right ([forward]) or back, a soft tail behind it. */
    fun chase(i: Int, count: Int, seconds: Double, forward: Boolean = true): Float {
        val at = if (forward) i else count - 1 - i
        val cycle = count + CHASE_RUN_OUT
        val head = (seconds / CHASE_SECONDS % 1.0) * cycle - 1.0
        // Ahead of the light it rises quickly, behind it fades slowly.
        fun light(d: Double): Double = if (d < 0) exp(-(d / 0.55) * (d / 0.55)) else exp(-d / 1.1)
        // This run's light and what is left of the run before.
        val level = (light(head - at) + light(head + cycle - at)).coerceAtMost(1.0)
        return CHASE_FLOOR + (1f - CHASE_FLOOR) * level.toFloat()
    }

    /** Connected: each bulb glows, rising and falling a little at its own pace. */
    fun twinkle(i: Int, seconds: Double): Float {
        val period = TWINKLE_SECONDS[i % TWINKLE_SECONDS.size]
        val wave = 0.5 + 0.5 * sin(2 * PI * seconds / period + i * 2.4)
        return (0.72 + 0.28 * wave).toFloat()
    }

    /** With animations off: still lights, a half glow on the way. */
    const val STILL_RUNNING = 0.45f
    const val STILL_LIT = 0.9f
}
