package com.titanvps.app.ui.newyear

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Snow resting on the top of a capsule: the Выкл | Вкл knob in season. Drawn over the knob's
 * colour and under its text, and it moves with it; the knob's size, touches and what TalkBack
 * says stay as they are. [outlined]: a fine cool edge round it, for the light theme, where
 * white alone would melt into the pale track.
 */
internal fun Modifier.snowCap(enabled: Boolean, outlined: Boolean = false): Modifier = if (!enabled) this else drawWithCache {
    val cap = snowCapPath(size, 1.dp.toPx())
    // A soft shadow under it on the knob.
    val shadow = Path().apply { addPath(cap, Offset(0f, 1.2.dp.toPx())) }
    val bounds = cap.getBounds()
    // White on top, a cool shade below: it looks round.
    val snow = Brush.verticalGradient(listOf(Color.White, SnowShade), startY = bounds.top, endY = bounds.bottom)
    val edge = Stroke(0.8.dp.toPx(), join = StrokeJoin.Round)
    onDrawBehind {
        drawPath(shadow, Color.Black, alpha = 0.16f)
        drawPath(cap, snow)
        if (outlined) drawPath(cap, SnowEdge, style = edge)
    }
}

private val SnowShade = Color(0xFFD5E2F4)
private val SnowEdge = Color(0xFFA3B3CB)

/**
 * The snow on a capsule of [size] ([dp]: px in one dp): along the top edge and partly down its
 * round ends, thickest in the middle, lumpy, with a few rounded drops over the edge.
 */
private fun snowCapPath(size: Size, dp: Float): Path {
    val w = size.width
    val r = size.height / 2
    // The capsule's top edge at x: flat in the middle, round at the ends.
    fun edge(x: Float): Float = when {
        x < r -> r - sqrt(max(0f, r * r - (r - x) * (r - x)))
        x > w - r -> r - sqrt(max(0f, r * r - (x - (w - r)) * (x - (w - r))))
        else -> 0f
    }
    val from = r * 0.42f
    val to = w - r * 0.5f
    val top = ArrayList<Offset>(STEPS + 1)
    val bottom = ArrayList<Offset>(STEPS + 1)
    for (k in 0..STEPS) {
        val s = k / STEPS.toFloat()
        val x = from + (to - from) * s
        val taper = sin(PI * s).toFloat().coerceAtLeast(0f).pow(0.55f)
        val lumps = 1f + 0.16f * sin(2 * PI * 3.2 * s + 0.6).toFloat() + 0.09f * sin(2 * PI * 7.4 * s + 2.1).toFloat()
        val e = edge(x)
        top += Offset(x, e - dp * THICKNESS * taper * lumps)
        bottom += Offset(x, e + dp * (OVER_EDGE * taper + drops(s)))
    }
    return Path().apply {
        moveTo(top[0].x, top[0].y)
        for (p in top) lineTo(p.x, p.y)
        for (p in bottom.asReversed()) lineTo(p.x, p.y)
        close()
    }
}

/** Rounded drops hanging over the edge at [s] (0…1 along the snow), dp. */
private fun drops(s: Float): Float = DROPS.sumOf { (at, half, depth) ->
    val z = (s - at) / half
    if (z * z >= 1f) 0.0 else depth * (1f - z * z).toDouble().pow(1.5)
}.toFloat()

/** Where along the snow (0…1), half its width (of the snow's length), how far down (dp). */
private val DROPS = listOf(Triple(0.2f, 0.035f, 3.6f), Triple(0.44f, 0.028f, 2.4f), Triple(0.69f, 0.04f, 4.2f))

/** Above the edge in the middle, dp. */
private const val THICKNESS = 4.2f

/** Over the edge onto the knob, dp. */
private const val OVER_EDGE = 1.3f

private const val STEPS = 160
