package com.titanvps.app.ui.newyear

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawScope
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.titanvps.app.ui.theme.Titan
import com.titanvps.app.ui.theme.rememberReduceMotion
import com.titanvps.app.vpn.VpnState
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlinx.coroutines.delay

/** Room above Главная's header for the garland; its lowest bulbs hang into the header's own margin. */
internal val GarlandRoom = 18.dp

/** «С наступающим Новым годом!» under the logo's name, in a festive colour that reads in both themes. */
@Composable
internal fun NewYearGreeting(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier,
        color = if (Titan.palette.isDark) GreetingDark else GreetingLight,
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Gold on the dark background (11:1), deep red on the light one (6:1); the same on Windows. */
internal val GreetingDark = Color(0xFFF5C451)
internal val GreetingLight = Color(0xFFB4232C)

/**
 * The decorations' time, seconds: one frame loop for the snow and the garland, about 30 frames
 * a second and only while Главная is on screen. With animations off it stands still.
 */
@Stable
internal class DecorClock(seconds: Double, val moving: Boolean) {
    var seconds by mutableDoubleStateOf(seconds)
}

@Composable
internal fun rememberDecorClock(): DecorClock {
    val still = rememberReduceMotion()
    val clock = remember(still) { DecorClock(STILL_AT, moving = !still) }
    if (clock.moving) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(clock, lifecycle) {
            // Frames stop while the app is out of sight; the snow goes on from where it was.
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                var last = withFrameNanos { it }
                while (true) {
                    delay(FRAME_GAP_MS)
                    withFrameNanos { now ->
                        clock.seconds += (now - last).coerceIn(0L, MAX_STEP_NANOS) / 1e9
                        last = now
                    }
                }
            }
        }
    }
    return clock
}

/**
 * Behind Главная in season: snow over the whole screen, and across its top [GarlandRoom] the
 * garland, lit as the VPN goes. Under all of Главная's content: its cards, chips and slider
 * cover the snow, and round its text the snow fades out ([clearings]). Only drawn: it takes
 * no touches and TalkBack doesn't see it.
 */
@Composable
internal fun NewYearBackdrop(
    vpnState: VpnState,
    clearings: SnowClearings?,
    modifier: Modifier = Modifier,
    clock: DecorClock = rememberDecorClock(),
) {
    val palette = Titan.palette
    val colors = if (palette.isDark) DarkDecor else LightDecor
    val background = palette.background
    // Its own place in the root, px: the clearings are in the root's.
    val origin = remember { FloatArray(2) }
    // Dim off, a light running along on the way, all lit once on: faded into each other.
    val lit = animateFloatAsState(if (vpnState is VpnState.Connected) 1f else 0f, tween(700), label = "garlandLit")
    val running = animateFloatAsState(if (vpnState == VpnState.Connecting) 1f else 0f, tween(400), label = "garlandRun")
    val returning = animateFloatAsState(if (vpnState == VpnState.Disconnecting) 1f else 0f, tween(400), label = "garlandBack")
    Spacer(
        modifier
            .onGloballyPositioned {
                val at = it.positionInRoot()
                origin[0] = at.x
                origin[1] = at.y
            }
            .drawWithCache {
                val widthDp = size.width / density
                val heightDp = size.height / density
                val flakes = Snowfall.flakes(Snowfall.count(widthDp, heightDp)).map { FlakeLook(it, density) }
                val garland = garlandScene(colors, background)
                val clear = ArrayList<Rect>()
                onDrawBehind {
                    val seconds = clock.seconds
                    val light = GarlandLight(lit.value, running.value, returning.value, clock.moving)
                    clear.clear()
                    clearings?.areas?.values?.forEach { clear += it.translate(-origin[0], -origin[1]) }
                    // The near flakes fall in front of the garland, the rest behind it.
                    drawSnow(flakes, seconds, colors, clear, near = false)
                    drawGarland(garland, seconds, light)
                    drawSnow(flakes, seconds, colors, clear, near = true)
                }
            },
    )
}

/** How far the garland is lit, running forward (connecting) and back (going off); [moving]: animated. */
private class GarlandLight(val lit: Float, val running: Float, val returning: Float, val moving: Boolean)

/** Colours of the decorations in one theme. */
internal class DecorColors(
    val flake: Color,
    val crystal: Color,
    /**
     * The brightest flake's alpha: faint, a background that never competes with text (round
     * text with no background of its own the snow fades out besides: [SnowClearings]).
     */
    val snow: Float,
    val wire: Color,
    val socket: Color,
    /** Red, gold, green, blue, lit. */
    val bulbs: List<Color>,
    /** What an unlit bulb's glass goes toward. */
    val unlit: Color,
    /** How strongly a lit bulb's light spreads round it. */
    val glow: Float,
    /** A bulb's glint. */
    val glint: Float,
)

// White snow in the dark; on the light background white wouldn't show: a pale ice blue (as on Windows).
internal val DarkDecor = DecorColors(
    flake = Color.White,
    crystal = Color(0xFFDCE8FF),
    snow = 0.3f,
    wire = Color(0xFF41566A),
    socket = Color(0xFF55627A),
    bulbs = listOf(Color(0xFFFF4D5E), Color(0xFFFFC23D), Color(0xFF3EDB86), Color(0xFF4F9DFF)),
    unlit = Color(0xFF283041),
    glow = 0.7f,
    glint = 0.5f,
)

internal val LightDecor = DecorColors(
    flake = Color(0xFF8BA4CE),
    crystal = Color(0xFF7D98C6),
    snow = 0.7f,
    wire = Color(0xFF7D8B99),
    socket = Color(0xFF8A96A8),
    bulbs = listOf(Color(0xFFE5243B), Color(0xFFF2A900), Color(0xFF17A34A), Color(0xFF2F6FED)),
    unlit = Color(0xFFC7CEDA),
    glow = 0.5f,
    glint = 0.75f,
)

/**
 * A flake as drawn at one density: its size in px and its strokes, made once, not each frame.
 * A dot: the flake, round it a fainter ring and a fainter one still (rings, so that nothing
 * adds up over the middle). A crystal: its lines 1dp wide (on arms 1 long, scaled up).
 */
private class FlakeLook(val flake: Flake, density: Float) {
    val radius = flake.size * density

    /** How far round its middle it shows. */
    val reach = radius * if (flake.crystal) 1f else 2.3f
    val inner = Stroke(radius * 0.5f)
    val outer = Stroke(radius * 0.8f)
    val lines = Stroke(width = density / radius, cap = StrokeCap.Round)
}

private fun DrawScope.drawSnow(flakes: List<FlakeLook>, seconds: Double, colors: DecorColors, clear: List<Rect>, near: Boolean) {
    val widthDp = size.width / density
    val heightDp = size.height / density
    val margin = ClearMargin.toPx()
    for (look in flakes) {
        val flake = look.flake
        if ((flake.depth == 2) != near) continue
        val center = Offset(Snowfall.x(flake, seconds, widthDp) * density, Snowfall.y(flake, seconds, heightDp) * density)
        // Out of the way of the text: it fades as it comes near.
        val shown = Snowfall.clearance(center.x, center.y, look.reach, clear, margin)
        if (shown <= 0f) continue
        val alpha = flake.alpha * colors.snow * shown
        if (flake.crystal) {
            // A little fainter than the dots: thin lines would read as a sign.
            withTransform({
                translate(center.x, center.y)
                rotate(Snowfall.angle(flake, seconds), Offset.Zero)
                scale(look.radius, look.radius, Offset.Zero)
            }) {
                drawPath(CrystalPath, colors.crystal, alpha * 0.85f, look.lines)
            }
        } else {
            drawCircle(colors.flake, look.radius, center, alpha = alpha)
            drawCircle(colors.flake, look.radius * 1.25f, center, alpha = alpha * 0.35f, style = look.inner)
            drawCircle(colors.flake, look.radius * 1.9f, center, alpha = alpha * 0.12f, style = look.outer)
        }
    }
}

/**
 * A six-armed snowflake, arms 1 long from the middle, each with two pairs of twigs (made on
 * first use: a Path is the platform's).
 */
private val CrystalPath: Path by lazy { crystalPath() }

private fun crystalPath(): Path = Path().apply {
    for (k in 0 until 6) {
        val a = k * PI / 3
        val dx = cos(a).toFloat()
        val dy = sin(a).toFloat()
        moveTo(0f, 0f)
        lineTo(dx, dy)
        for ((at, length) in listOf(0.5f to 0.3f, 0.76f to 0.18f)) {
            for (side in intArrayOf(-1, 1)) {
                val b = a + side * PI / 3
                moveTo(dx * at, dy * at)
                lineTo(dx * at + cos(b).toFloat() * length, dy * at + sin(b).toFloat() * length)
            }
        }
    }
}

/** The garland worked out for one size: the wire and where each bulb hangs. */
private class GarlandScene(val wire: Path, val wireStroke: Stroke, val bulbs: List<Bulb>, val colors: DecorColors)

private class Bulb(
    /** Where it hangs on the wire, px. */
    val at: Offset,
    /** Turned a little with the wire, degrees. */
    val tilt: Float,
    val glassCenter: Offset,
    val lit: Color,
    val dim: Color,
    val hot: Color,
    val halo: Brush,
)

private fun CacheDrawScope.garlandScene(colors: DecorColors, background: Color): GarlandScene {
    val width = size.width
    val count = Garland.bulbCount(width / density)
    val swags = Garland.swagCount(width / density)
    val top = WireTop.toPx()
    val sag = WireSag.toPx()
    val span = width / swags
    val wire = Path().apply {
        moveTo(0f, top)
        // Quadratic curves through each swag's middle at top + sag: Garland.wireY's parabolas.
        for (s in 0 until swags) quadraticTo(s * span + span / 2, top + 2 * sag, (s + 1) * span, top)
    }
    val glassDrop = (SocketHeight + GlassHeight / 2 - SocketLift - GlassTuck).toPx()
    val bulbs = List(count) { i ->
        val u = Garland.bulbAt(i, count)
        val x = width * u
        val y = Garland.wireY(u, swags, top, sag)
        // Hanging mostly down, turned a little with the wire.
        val tilt = (atan(Garland.wireSlope(u, swags, sag, width)) * 180 / PI * 0.6).toFloat()
        val radians = tilt * PI / 180
        val glassCenter = Offset(x - sin(radians).toFloat() * glassDrop, y + cos(radians).toFloat() * glassDrop)
        val color = colors.bulbs[i % Garland.COLORS]
        Bulb(
            at = Offset(x, y),
            tilt = tilt,
            glassCenter = glassCenter,
            lit = color,
            dim = lerp(lerp(color, colors.unlit, 0.62f), background, 0.1f),
            hot = lerp(color, Color.White, 0.55f),
            halo = Brush.radialGradient(
                0f to color.copy(alpha = 0.9f),
                0.35f to color.copy(alpha = 0.4f),
                1f to color.copy(alpha = 0f),
                center = glassCenter,
                radius = HaloRadius.toPx(),
            ),
        )
    }
    return GarlandScene(wire, Stroke(1.dp.toPx(), cap = StrokeCap.Round), bulbs, colors)
}

private fun DrawScope.drawGarland(scene: GarlandScene, seconds: Double, light: GarlandLight) {
    val colors = scene.colors
    val bulbs = scene.bulbs
    drawPath(scene.wire, colors.wire, style = scene.wireStroke)
    val levels = FloatArray(bulbs.size) { i ->
        val on = if (light.moving) Garland.twinkle(i, seconds) else Garland.STILL_LIT
        val forward = if (light.moving) Garland.chase(i, bulbs.size, seconds) else Garland.STILL_RUNNING
        val back = if (light.moving) Garland.chase(i, bulbs.size, seconds, forward = false) else Garland.STILL_RUNNING
        (light.lit * on + light.running * forward + light.returning * back).coerceIn(0f, 1f)
    }
    // The light first, so that it doesn't cover the next bulb's glass.
    bulbs.forEachIndexed { i, bulb ->
        val level = levels[i]
        if (level > 0.01f) drawCircle(bulb.halo, HaloRadius.toPx(), bulb.glassCenter, alpha = colors.glow * level)
    }
    val socket = Size(SocketWidth.toPx(), SocketHeight.toPx())
    val glass = Size(GlassWidth.toPx(), GlassHeight.toPx())
    bulbs.forEachIndexed { i, bulb ->
        val level = levels[i]
        rotate(bulb.tilt, bulb.at) {
            val glassTop = bulb.at.y - SocketLift.toPx() + socket.height - GlassTuck.toPx()
            val glassLeft = bulb.at.x - glass.width / 2
            drawOval(lerp(bulb.dim, bulb.lit, level), Offset(glassLeft, glassTop), glass)
            // Its hot middle, brighter as it is lit.
            if (level > 0.01f) {
                drawOval(
                    bulb.hot,
                    Offset(bulb.at.x - glass.width * 0.25f, glassTop + glass.height * 0.32f),
                    Size(glass.width * 0.5f, glass.height * 0.5f),
                    alpha = 0.75f * level,
                )
            }
            // A glint on the glass.
            drawOval(
                Color.White,
                Offset(glassLeft + glass.width * 0.2f, glassTop + glass.height * 0.18f),
                Size(glass.width * 0.26f, glass.height * 0.3f),
                alpha = colors.glint * (0.45f + 0.55f * level),
            )
            drawRoundRect(
                colors.socket,
                Offset(bulb.at.x - socket.width / 2, bulb.at.y - SocketLift.toPx()),
                socket,
                CornerRadius(0.8.dp.toPx()),
            )
        }
    }
}

private val WireTop = 1.5.dp
private val WireSag = 10.dp
private val SocketWidth = 3.4.dp
private val SocketHeight = 3.2.dp

/** The socket sits this much over the wire. */
private val SocketLift = 0.6.dp
private val GlassWidth = 5.8.dp
private val GlassHeight = 8.2.dp

/** The glass's top is this much inside the socket. */
private val GlassTuck = 1.2.dp
private val HaloRadius = 11.dp

/** Round text the snow fades out over this much. */
private val ClearMargin = 8.dp

/** Where the decorations stand with animations off (a moment with the flakes well spread). */
private const val STILL_AT = 7.3

/** About 30 frames a second: the snow is slow, it needs no more. */
private const val FRAME_GAP_MS = 25L

/** A long frame (a hitch) moves the snow no further than this. */
private const val MAX_STEP_NANOS = 100_000_000L
