package com.titanvps.app.ui.newyear

import androidx.compose.ui.geometry.Rect
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * One snowflake. Where it is follows from these numbers and the time alone ([Snowfall.y],
 * [Snowfall.x]), so the fall keeps no state and loops without a seam.
 */
internal class Flake(
    /** Across the screen, 0…1. */
    val x: Float,
    /** Where in its fall it is at time 0, 0…1. */
    val y: Float,
    /** 0 far … 2 near: the nearer, the larger, faster and brighter. */
    val depth: Int,
    /** A dot's radius or a crystal's arm, dp. */
    val size: Float,
    /** Down, dp a second. */
    val speed: Float,
    /** Its sway to each side, dp. */
    val sway: Float,
    /** Radians a second. */
    val swayRate: Float,
    val swayPhase: Float,
    /** How bright, 0…1: the nearer, the brighter. The theme sets how faint the brightest is. */
    val alpha: Float,
    /** A thin six-armed snowflake, not a soft dot. */
    val crystal: Boolean,
    /** Degrees a second (crystals turn slowly). */
    val spin: Float,
    /** Degrees at time 0. */
    val angle: Float,
)

/** The snow behind Главная: how many flakes, and where each one is at a time. */
internal object Snowfall {

    /** One flake for about this many dp² of screen: some 30–50 on a phone. */
    const val AREA_PER_FLAKE = 8_000f
    const val MIN_FLAKES = 24
    const val MAX_FLAKES = 80

    /** About one in this many is a six-armed snowflake; the rest are soft dots. */
    private const val CRYSTAL_EVERY = 7

    /** Above the top and below the bottom: a flake comes in and goes out of sight, never pops. */
    const val MARGIN_DP = 12f

    fun count(widthDp: Float, heightDp: Float): Int =
        (widthDp * heightDp / AREA_PER_FLAKE).roundToInt().coerceIn(MIN_FLAKES, MAX_FLAKES)

    /**
     * [count] flakes, the same ones for the same [seed]. Spread evenly (one in each slice
     * across and down, shuffled), so there are no clumps and no empty corners.
     */
    fun flakes(count: Int, seed: Int = 2027): List<Flake> {
        val random = Random(seed)
        val columns = (0 until count).shuffled(random)
        val rows = (0 until count).shuffled(random)
        return List(count) { i ->
            val depth = when (random.nextFloat()) {
                in 0f..0.4f -> 0
                in 0.4f..0.75f -> 1
                else -> 2
            }
            val crystal = depth > 0 && i % CRYSTAL_EVERY == CRYSTAL_EVERY / 2
            fun between(from: Float, to: Float) = from + (to - from) * random.nextFloat()
            Flake(
                x = (columns[i] + random.nextFloat()) / count,
                y = (rows[i] + random.nextFloat()) / count,
                depth = depth,
                size = when {
                    crystal -> between(5.0f, 6.4f) + depth * 0.7f
                    depth == 0 -> between(1.2f, 1.6f)
                    depth == 1 -> between(1.7f, 2.3f)
                    else -> between(2.5f, 3.3f)
                },
                speed = when (depth) {
                    0 -> between(13f, 19f)
                    1 -> between(21f, 29f)
                    else -> between(31f, 42f)
                },
                sway = between(3f, 6f) * (depth + 1),
                swayRate = between(0.35f, 0.8f),
                swayPhase = between(0f, 2 * PI.toFloat()),
                alpha = when (depth) {
                    0 -> between(0.5f, 0.65f)
                    1 -> between(0.68f, 0.82f)
                    else -> between(0.86f, 1f)
                },
                crystal = crystal,
                spin = between(8f, 22f) * if (random.nextBoolean()) 1 else -1,
                angle = between(0f, 60f),
            )
        }
    }

    /** Its height from the top, dp, at [seconds]: falls through and comes back in above the top. */
    fun y(flake: Flake, seconds: Double, heightDp: Float): Float {
        val span = heightDp + 2 * MARGIN_DP
        val travelled = (flake.y * span + flake.speed * seconds) % span
        return travelled.toFloat() - MARGIN_DP
    }

    /** Its place across, dp, swaying gently to each side. */
    fun x(flake: Flake, seconds: Double, widthDp: Float): Float =
        flake.x * widthDp + flake.sway * sin(flake.swayRate * seconds + flake.swayPhase).toFloat()

    /** Its turn, degrees (crystals). */
    fun angle(flake: Flake, seconds: Double): Float = ((flake.angle + flake.spin * seconds) % 360.0).toFloat()

    /**
     * How much of a flake at [x], [y] reaching [reach] round it shows by the [areas] kept clear
     * of snow: 1 when its edge is [margin] or more away from all of them, fading to 0 as it
     * comes up to one.
     */
    fun clearance(x: Float, y: Float, reach: Float, areas: List<Rect>, margin: Float): Float {
        var shown = 1f
        for (i in areas.indices) {
            val area = areas[i]
            val dx = max(max(area.left - x, x - area.right), 0f)
            val dy = max(max(area.top - y, y - area.bottom), 0f)
            val gap = sqrt(dx * dx + dy * dy) - reach
            shown = min(shown, (gap / margin).coerceIn(0f, 1f))
        }
        return shown
    }
}
