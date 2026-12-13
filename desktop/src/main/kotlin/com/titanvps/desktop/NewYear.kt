package com.titanvps.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas as BitmapCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.delay

/*
 * «Новогоднее оформление», the same idea as on Android: from 1 December to 14 January by the PC's
 * own date, Главная gets snow behind it, a garland across the top that follows the connection, a
 * snow cap on Выкл | Вкл and a greeting. Its switch is in Настройки › Оформление (on by default,
 * kept in state.json); out of season neither the switch nor anything else shows.
 *
 * All drawn here (Windows draws emoji poorly). The decorations take no clicks and say nothing to
 * screen readers, only the greeting is read. One frame loop for the snow and the garland, about
 * 30 frames a second, stopped while the window is in the tray or minimized.
 */
object NewYear {
    /** 1 December – 14 January, both included. */
    fun inSeason(date: LocalDate): Boolean = date.monthValue == 12 || (date.monthValue == 1 && date.dayOfMonth <= 14)

    /** Before the New Year and after it; null out of season. */
    fun greeting(date: LocalDate): String? = when {
        date.monthValue == 12 -> "С наступающим Новым годом!"
        inSeason(date) -> "С Новым годом!"
        else -> null
    }

    /** Главная decorated: the switch on and the season on. */
    fun decorated(enabled: Boolean, date: LocalDate): Boolean = enabled && inSeason(date)

    const val TITLE = "Новогоднее оформление"
    const val SUBTITLE = "Снег, гирлянда и значок приложения до 14 января"
}

/** Transparent mark in the UI, dark square on the taskbar and in the tray. */
internal enum class TitanBrand(val logo: String, val icon: String) {
    NORMAL("logo.png", "logo.png"),
    HOLIDAY("logo-new-year.png", "icon-new-year.png");

    companion object {
        fun forDate(enabled: Boolean, date: LocalDate) =
            if (NewYear.decorated(enabled, date)) HOLIDAY else NORMAL
    }
}

internal val LocalTitanBrand = staticCompositionLocalOf { TitanBrand.NORMAL }

/** Renders and tests: a fixed date and animation clock instead of the PC's (never set in the app). */
internal class NewYearClock(val date: LocalDate, val seconds: () -> Double)

internal val LocalNewYearClock = staticCompositionLocalOf<NewYearClock?> { null }

/** The greeting while Главная is decorated ([NewYearHome]); null: nothing festive. */
private val LocalFestive = staticCompositionLocalOf<String?> { null }

/** Today by the PC's clock, again after midnight (the app lives in the tray for days). */
@Composable
internal fun today(): LocalDate {
    val fixed = LocalNewYearClock.current?.date
    val today by produceState(LocalDate.now()) {
        while (true) {
            val now = LocalDateTime.now()
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay()
            // At most an hour: a clock set by hand is caught up with too.
            delay(Duration.between(now, midnight).toMillis().coerceIn(1_000, 3_600_000) + 500)
            value = LocalDate.now()
        }
    }
    return fixed ?: today
}

/** In Настройки › Оформление under the theme, in season only. */
@Composable
fun NewYearSettingRow(state: AppState) = NewYearSettingRow(state.newYearDecor, state::changeNewYearDecor)

@Composable
internal fun NewYearSettingRow(on: Boolean, onChange: (Boolean) -> Unit) {
    if (!NewYear.inSeason(today())) return
    RowDivider(0.dp)
    ToggleRow(Icons.Default.AcUnit, SnowTile, NewYear.TITLE, NewYear.SUBTITLE, on, onChange)
}

private val SnowTile = Color(0xFF0EA5E9)

/**
 * Главная with the decorations, when they are on: the snow behind [content] (cards, rows and
 * buttons cover it, and it fades out round text), the garland over its top; [content] gets the
 * greeting ([NewYearGreeting]) and the snow cap ([snowCap]).
 */
@Composable
fun NewYearHome(state: AppState, content: @Composable () -> Unit) =
    NewYearHome(state.newYearDecor, state.vpn, running = state.windowShown, content)

/** [running]: the window is on screen; in the tray or minimized nothing moves. */
@Composable
internal fun NewYearHome(enabled: Boolean, vpn: VpnState, running: Boolean, content: @Composable () -> Unit) {
    val date = today()
    val greeting = NewYear.greeting(date)?.takeIf { NewYear.decorated(enabled, date) }
    Box(Modifier.fillMaxSize()) {
        val time = if (greeting != null) rememberFrameTime(running) else null
        // What Главная draws, kept for the snow to see where it is ([Cover]).
        val drawn = if (time != null) rememberGraphicsLayer() else null
        if (time != null && drawn != null) Snowfall(time, drawn, Modifier.fillMaxSize())
        // In a layer of its own meanwhile: a frame of snow draws the snow again, Главная is reused.
        Box(Modifier.fillMaxSize().then(if (drawn != null) Modifier.graphicsLayer().keepDrawing(drawn) else Modifier)) {
            CompositionLocalProvider(LocalFestive provides greeting, content = content)
        }
        if (time != null) GarlandView(vpn, time, Modifier.fillMaxWidth().height(GarlandHeight))
    }
}

private fun Modifier.keepDrawing(layer: GraphicsLayer): Modifier = drawWithContent {
    layer.record { this@drawWithContent.drawContent() }
    drawLayer(layer)
}

/** Seconds of animation; counts only while [running] (the window on screen), on from where it stopped. */
@Composable
private fun rememberFrameTime(running: Boolean): () -> Double {
    LocalNewYearClock.current?.let { return it.seconds }
    val seconds = remember { mutableDoubleStateOf(0.0) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val from = seconds.doubleValue
        val start = withFrameNanos { it }
        while (true) {
            withFrameNanos { seconds.doubleValue = from + (it - start) / 1e9 }
            // The next frame after this: about 30 a second, half the work of 60, still smooth for slow snow.
            delay(FRAME_GAP_MS)
        }
    }
    return remember { { seconds.doubleValue } }
}

private const val FRAME_GAP_MS = 24L

// ------------------------------------------------------------------ snow

internal class Flake(
    /** dp from the left; the fall's start as a share of it. */
    val x: Float,
    val y: Float,
    /** Radius, dp; a crystal's arm. */
    val size: Float,
    /** dp a second down; dp and radians a second for the sway. */
    val speed: Float,
    val sway: Float,
    val swayRate: Float,
    val phase: Float,
    val alpha: Float,
    val crystal: Boolean,
    /** Degrees a second. */
    val spin: Float,
)

internal object Snow {
    /** One flake to this many dp² of the area: about 70 in the usual window, at most 90. */
    private const val AREA_PER_FLAKE = 12_000f

    fun count(widthDp: Float, heightDp: Float): Int = (widthDp * heightDp / AREA_PER_FLAKE).roundToInt().coerceIn(16, 90)

    /** Far, middle and near: smaller, slower and fainter the farther; a few six-armed crystals. */
    fun flakes(widthDp: Float, heightDp: Float): List<Flake> {
        val count = count(widthDp, heightDp)
        val rnd = Random(2027)
        // Each in its own lane across, shuffled, so they don't bunch up.
        val lanes = (0 until count).shuffled(rnd)
        fun range(a: Float, b: Float) = a + (b - a) * rnd.nextFloat()
        return List(count) { i ->
            val x = (lanes[i] + rnd.nextFloat()) / count * widthDp
            val y = rnd.nextFloat()
            val crystal = i % 9 == 4
            val depth = rnd.nextFloat()
            val phase = range(0f, 2 * PI.toFloat())
            val swayRate = range(0.45f, 1.0f)
            when {
                crystal -> Flake(x, y, range(5.5f, 8f), range(14f, 21f), range(6f, 12f), swayRate, phase, range(0.55f, 0.75f), true, range(8f, 18f) * if (rnd.nextBoolean()) 1 else -1)
                depth < 0.4f -> Flake(x, y, range(1.1f, 1.6f), range(11f, 16f), range(3f, 6f), swayRate, phase, range(0.35f, 0.5f), false, 0f)
                depth < 0.77f -> Flake(x, y, range(1.8f, 2.5f), range(18f, 25f), range(5f, 10f), swayRate, phase, range(0.5f, 0.66f), false, 0f)
                else -> Flake(x, y, range(2.8f, 3.6f), range(27f, 36f), range(8f, 14f), swayRate, phase, range(0.6f, 0.75f), false, 0f)
            }
        }
    }

    /** A six-armed crystal with two pairs of side branches, its arm [arm] px long, round the origin. */
    fun crystal(arm: Float): Path = Path().apply {
        for (k in 0 until 6) {
            val a = k * PI / 3
            fun to(along: Float, side: Float): Offset {
                val (c, s) = cos(a).toFloat() to sin(a).toFloat()
                return Offset((along * c - side * s) * arm, (along * s + side * c) * arm)
            }
            fun line(from: Offset, to: Offset) { moveTo(from.x, from.y); lineTo(to.x, to.y) }
            line(Offset.Zero, to(1f, 0f))
            for ((at, len) in listOf(0.5f to 0.3f, 0.76f to 0.18f)) {
                line(to(at, 0f), to(at + len * 0.5f, len * 0.87f))
                line(to(at, 0f), to(at + len * 0.5f, -len * 0.87f))
            }
        }
    }
}

/**
 * The snow behind Главная: soft round flakes and a few crystals, falling and swaying, in a seamless
 * loop. Each fades out where Главная has something drawn ([drawn], see [Cover]), so none sits by text.
 */
@Composable
private fun Snowfall(time: () -> Double, drawn: GraphicsLayer, modifier: Modifier) {
    val c = Palette.colors
    // White in the dark; on the light background white wouldn't show: a pale ice blue.
    val dot = if (c.dark) Color.White else Color(0xFF8BA4CE)
    val ice = if (c.dark) Color(0xFFDCE8FF) else Color(0xFF7D98C6)
    val fade = if (c.dark) 1f else 0.9f
    Spacer(
        modifier.clipToBounds().drawWithCache {
            val flakes = Snow.flakes(size.width / density, size.height / density)
            // Made once, drawn where each flake is.
            val looks = flakes.map { f ->
                if (f.crystal) {
                    Snow.crystal(f.size * density)
                } else {
                    val a = f.alpha * fade
                    Brush.radialGradient(
                        0f to dot.copy(alpha = a), 0.45f to dot.copy(alpha = a * 0.8f), 1f to dot.copy(alpha = 0f),
                        center = Offset.Zero, radius = f.size * density * 1.8f,
                    )
                }
            }
            val stroke = Stroke(1.1f * density, cap = StrokeCap.Round)
            val margin = 16f * density
            val travel = size.height + 2 * margin
            val maker = CoverMaker(size, density)
            var cover: Cover? = null
            var coverAt = 0.0
            var frames = 0
            onDrawBehind {
                val t = time()
                // Главная as it is now, twice a second (and on the first frames, until it has been drawn).
                if (frames++ < 3 || abs(t - coverAt) >= 0.5) maker.make(drawn, layoutDirection)?.let { cover = it; coverAt = t }
                // None before it's known where Главная is (its very first frame).
                val where = cover ?: return@onDrawBehind
                flakes.forEachIndexed { i, f ->
                    val y = ((f.y * travel + f.speed * density * t) % travel).toFloat() - margin
                    val x = f.x * density + f.sway * density * sin(f.swayRate * t + f.phase).toFloat()
                    // Gone before its edge reaches anything drawn.
                    val clear = (1f - where.near(x, y, f.size * density * if (f.crystal) 1f else 1.8f)).let { it * it }
                    if (clear < 0.02f) return@forEachIndexed
                    translate(x, y) {
                        when (val look = looks[i]) {
                            is Path -> rotate((f.spin * t % 360).toFloat(), Offset.Zero) { drawPath(look, ice, f.alpha * fade * clear, stroke) }
                            is Brush -> drawCircle(look, f.size * density * 1.8f, Offset.Zero, alpha = clear)
                        }
                    }
                }
            }
        },
    )
}

/**
 * Where Главная has something drawn, coarsely, a cell to 4 dp: text, cards, rows, the emblem, even
 * a faint tint (the picked server's), and a few dp round them. 0 in the open, 1 there.
 */
private class Cover(private val cols: Int, private val rows: Int, private val cell: Float, private val values: FloatArray) {
    /** At [x], [y] px. */
    fun at(x: Float, y: Float): Float {
        val fx = (x / cell - 0.5f).coerceIn(0f, cols - 1f)
        val fy = (y / cell - 0.5f).coerceIn(0f, rows - 1f)
        val x0 = fx.toInt()
        val y0 = fy.toInt()
        val x1 = min(x0 + 1, cols - 1)
        val y1 = min(y0 + 1, rows - 1)
        val ax = fx - x0
        val ay = fy - y0
        fun v(i: Int, j: Int) = values[j * cols + i]
        return (v(x0, y0) * (1 - ax) + v(x1, y0) * ax) * (1 - ay) + (v(x0, y1) * (1 - ax) + v(x1, y1) * ax) * ay
    }

    /** The most of it in a flake [r] px round [x], [y]. */
    fun near(x: Float, y: Float, r: Float): Float = maxOf(at(x, y), at(x - r, y), at(x + r, y), at(x, y - r), at(x, y + r))
}

/** Makes [Cover] for a size, again and again on the same buffers: Главная drawn small, a pixel to a cell. */
private class CoverMaker(size: Size, private val density: Float) {
    private val cell = 4f * density
    private val cols = ceil(size.width / cell).toInt().coerceAtLeast(2)
    private val rows = ceil(size.height / cell).toInt().coerceAtLeast(2)
    private val bitmap = ImageBitmap(cols, rows)
    private val canvas = BitmapCanvas(bitmap)
    private val scope = CanvasDrawScope()
    private val pixels = IntArray(cols * rows)
    private val a = FloatArray(cols * rows)
    private val b = FloatArray(cols * rows)

    /** [drawn] as it is now; null until it has been drawn once. */
    fun make(drawn: GraphicsLayer, layoutDirection: LayoutDirection): Cover? {
        if (drawn.size.width <= 0 || drawn.size.height <= 0) return null
        scope.draw(Density(density), layoutDirection, canvas, Size(cols.toFloat(), rows.toFloat())) {
            drawRect(Color.Transparent, blendMode = BlendMode.Src)
            scale(1 / cell, Offset.Zero) { drawLayer(drawn) }
        }
        bitmap.readPixels(pixels)
        // An 8 % tint counts as fully there.
        for (i in pixels.indices) a[i] = ((pixels[i] ushr 24) * (12f / 255f)).coerceAtMost(1f)
        // Grown by two cells, then softened over two more; across, then down each time.
        pass(a, b, across = true, grow = true)
        pass(b, a, across = false, grow = true)
        pass(a, b, across = true, grow = false)
        pass(b, a, across = false, grow = false)
        return Cover(cols, rows, cell, a.copyOf())
    }

    /** Each cell the most ([grow]) or the mean of the cells up to two away along a row ([across]) or a column. */
    private fun pass(src: FloatArray, dst: FloatArray, across: Boolean, grow: Boolean) {
        val n = if (across) cols else rows
        val lines = if (across) rows else cols
        val step = if (across) 1 else cols
        for (line in 0 until lines) {
            val base = if (across) line * cols else line
            for (i in 0 until n) {
                val from = max(0, i - 2)
                val to = min(n - 1, i + 2)
                var acc = 0f
                for (k in from..to) {
                    val v = src[base + k * step]
                    acc = if (grow) max(acc, v) else acc + v
                }
                dst[base + i * step] = if (grow) acc else acc / (to - from + 1)
            }
        }
    }
}

// ------------------------------------------------------------------ garland

private val GarlandHeight = 44.dp

/** Red, gold, green, blue: as lit, in the dark and on white. */
private val BulbsDark = listOf(Color(0xFFFF4D5E), Color(0xFFFFC23D), Color(0xFF3EDB86), Color(0xFF4F9DFF))
private val BulbsLight = listOf(Color(0xFFE5243B), Color(0xFFF2A900), Color(0xFF17A34A), Color(0xFF2F6FED))

private class Bulb(val at: Offset, val tilt: Float, val color: Int, val twinkle: Float, val phase: Float)

private class GarlandShape(val wire: Path, val hooks: List<Offset>, val bulbs: List<Bulb>)

internal object Garland {
    /** 10 to 16 bulbs, about one to 72 dp. */
    fun bulbCount(widthDp: Float): Int = (widthDp / 72f).roundToInt().coerceIn(10, 16)

    /** Swags of about 260 dp between hooks along the top edge. */
    fun swagCount(widthDp: Float): Int = max(1, (widthDp / 260f).roundToInt())

    /** How lit each bulb is (0 dim, 1 full) in [mode] at [t] seconds. */
    fun level(mode: Mode, i: Int, n: Int, t: Double, twinkle: Float = 2.4f, phase: Float = 0f): Float = when (mode) {
        Mode.OFF -> 0f
        // A light running along: a bright head, a short tail, the rest barely on.
        Mode.CONNECTING, Mode.DISCONNECTING -> {
            val at = if (mode == Mode.CONNECTING) i else n - 1 - i
            val cycle = n + 3
            val head = (t * 9.0) % cycle
            val d = (head - at).toFloat()
            val lit = when {
                d in -1f..0f -> 1f + d
                d in 0f..3f -> (1f - d / 3f).let { it * it }
                else -> 0f
            }
            0.12f + 0.88f * lit
        }
        // Glowing, each softly at its own pace.
        Mode.ON -> 0.74f + 0.26f * (0.5f + 0.5f * sin(2 * PI * t / twinkle + phase).toFloat())
    }

    enum class Mode { OFF, CONNECTING, ON, DISCONNECTING }

    fun mode(vpn: VpnState): Mode = when (vpn) {
        VpnState.Connecting -> Mode.CONNECTING
        is VpnState.Connected -> Mode.ON
        VpnState.Disconnecting -> Mode.DISCONNECTING
        else -> Mode.OFF
    }
}

private fun garlandShape(width: Float, d: Float): GarlandShape {
    val swags = Garland.swagCount(width / d)
    val span = width / swags
    val top = 1.5f * d
    val sag = 10f * d
    val wire = Path().apply {
        moveTo(0f, top)
        for (s in 0 until swags) quadraticTo(s * span + span / 2, top + 2 * sag, (s + 1) * span, top)
    }
    val hooks = (0..swags).map { Offset(it * span, top) }
    val measure = PathMeasure().apply { setPath(wire, false) }
    val n = Garland.bulbCount(width / d)
    val rnd = Random(31)
    val bulbs = List(n) { i ->
        val dist = (i + 0.5f) / n * measure.length
        val p = measure.getPosition(dist)
        val tan = measure.getTangent(dist)
        // Across the wire, a little to one side and the other in turn.
        val slope = Math.toDegrees(atan2(tan.y, tan.x).toDouble()).toFloat()
        Bulb(p, slope * 0.8f + if (i % 2 == 0) 8f else -8f, i % 4, 1.8f + 1.6f * rnd.nextFloat(), rnd.nextFloat() * 6.28f)
    }
    return GarlandShape(wire, hooks, bulbs)
}

/** Mode changes fade over [FADE_S] seconds: from what it was to what it is. */
private class ModeTrack(var current: Garland.Mode) {
    var previous = current
    var since = Double.NEGATIVE_INFINITY
}

private const val FADE_S = 0.6

/** The garland: dim while off, a light running along while it connects, glowing and twinkling once on. */
@Composable
private fun GarlandView(vpn: VpnState, time: () -> Double, modifier: Modifier) {
    val c = Palette.colors
    val mode = Garland.mode(vpn)
    val track = remember { ModeTrack(mode) }
    val colors = if (c.dark) BulbsDark else BulbsLight
    val dimTo = if (c.dark) Color(0xFF283041) else Color(0xFFC7CEDA)
    val wireColor = if (c.dark) Color(0xFF41566A) else Color(0xFF7D8B99)
    val socket = if (c.dark) Color(0xFF55627A) else Color(0xFF8A96A8)
    Spacer(
        modifier.graphicsLayer().clipToBounds().drawWithCache {
            val shape = garlandShape(size.width, density)
            val looks = shape.bulbs.map { bulbLook(it, colors[it.color], lerp(colors[it.color], dimTo, 0.62f), c.dark, density) }
            val wireStroke = Stroke(1.3f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val levels = FloatArray(shape.bulbs.size)
            onDrawBehind {
                // Dim and settled: nothing moves, the clock isn't read, the layer is drawn once.
                val settled = mode == Garland.Mode.OFF && track.current == mode && track.since.isInfinite()
                val t = if (settled) 0.0 else time()
                if (track.current != mode) {
                    track.previous = track.current
                    track.current = mode
                    track.since = t
                }
                val k = ((t - track.since) / FADE_S).coerceIn(0.0, 1.0).toFloat().let { it * it * (3 - 2 * it) }
                // Faded in: settled from now on (dim needs no clock).
                if (k >= 1f) track.since = Double.NEGATIVE_INFINITY
                val n = levels.size
                for (i in 0 until n) {
                    val b = shape.bulbs[i]
                    val from = Garland.level(track.previous, i, n, t, b.twinkle, b.phase)
                    val to = Garland.level(track.current, i, n, t, b.twinkle, b.phase)
                    levels[i] = from + (to - from) * k
                }
                // The glow first, under the wire and the glass.
                for (i in 0 until n) if (levels[i] > 0.02f) drawCircle(looks[i].glow, 18f * density, looks[i].glowAt, alpha = levels[i])
                drawPath(shape.wire, wireColor, style = wireStroke)
                for (h in shape.hooks) drawCircle(socket, 1.9f * density, h)
                for (i in 0 until n) drawBulb(shape.bulbs[i], looks[i], levels[i], socket)
            }
        },
    )
}

private fun bulbCenter(b: Bulb, d: Float): Offset {
    val a = Math.toRadians(b.tilt.toDouble())
    val down = 9.6f * d
    return b.at + Offset(-sin(a).toFloat() * down, cos(a).toFloat() * down)
}

/** A bulb's glass, dim and lit (drawn over the dim one as much as it's lit), and its glow; made once. */
private class BulbLook(val body: Path, val dim: Brush, val lit: Brush, val glint: Rect, val glow: Brush, val glowAt: Offset)

private fun bulbLook(b: Bulb, bright: Color, dim: Color, dark: Boolean, d: Float): BulbLook {
    // Upright at b.at, turned by its tilt when drawn.
    val x = b.at.x
    val top = b.at.y + 3f * d
    val w = 8f * d
    val h = 12f * d
    val body = Path().apply {
        // Narrower at the socket, round below.
        moveTo(x, top)
        cubicTo(x + w * 0.42f, top, x + w * 0.5f, top + h * 0.45f, x + w * 0.5f, top + h * 0.62f)
        cubicTo(x + w * 0.5f, top + h * 0.88f, x + w * 0.27f, top + h, x, top + h)
        cubicTo(x - w * 0.27f, top + h, x - w * 0.5f, top + h * 0.88f, x - w * 0.5f, top + h * 0.62f)
        cubicTo(x - w * 0.5f, top + h * 0.45f, x - w * 0.42f, top, x, top)
        close()
    }
    fun glass(color: Color, core: Float) = Brush.radialGradient(
        0f to lerp(color, Color.White, core), 0.55f to color, 1f to lerp(color, Color.Black, if (dark) 0.25f else 0.12f),
        center = Offset(x - w * 0.12f, top + h * 0.5f), radius = h * 0.62f,
    )
    val glowAt = bulbCenter(b, d)
    val glow = Brush.radialGradient(
        0f to bright.copy(alpha = if (dark) 0.6f else 0.42f), 0.4f to bright.copy(alpha = if (dark) 0.24f else 0.16f), 1f to bright.copy(alpha = 0f),
        center = glowAt, radius = 18f * d,
    )
    val glint = Rect(Offset(x - w * 0.32f, top + h * 0.34f), Size(w * 0.2f, h * 0.3f))
    return BulbLook(body, glass(dim, 0f), glass(bright, 0.45f), glint, glow, glowAt)
}

/** One bulb hanging from [b]'s point on the wire: the socket, the glass, a glint. */
private fun DrawScope.drawBulb(b: Bulb, look: BulbLook, lit: Float, socket: Color) {
    val d = density
    rotate(b.tilt, b.at) {
        drawRoundRect(socket, Offset(b.at.x - 2.5f * d, b.at.y - 0.6f * d), Size(5f * d, 4f * d), CornerRadius(1.2f * d))
        drawPath(look.body, look.dim)
        if (lit > 0.01f) drawPath(look.body, look.lit, alpha = lit)
        drawOval(Color.White, look.glint.topLeft, look.glint.size, alpha = 0.28f + 0.3f * lit)
    }
}

// ------------------------------------------------------------------ greeting

/**
 * The greeting in Главная's free room above the emblem (a weighted spacer's place: [modifier]
 * carries the weight), in the gaps round it too; when the window leaves no room, nothing.
 */
@Composable
fun NewYearGreeting(modifier: Modifier) {
    val text = LocalFestive.current
    Layout({ if (text != null) GreetingLine(text) }, modifier) { measurables, constraints ->
        val p = measurables.firstOrNull()?.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Int.MAX_VALUE))
        val height = constraints.minHeight
        // It may take the 12 dp gaps above and below, all but a few dp.
        val fits = p != null && p.height <= height + 18.dp.roundToPx()
        layout(constraints.maxWidth, height) {
            if (fits) p!!.place((constraints.maxWidth - p.width) / 2, (height - p.height) / 2)
        }
    }
}

/** Narrow windows: the greeting as a line of its own under the status. */
@Composable
fun NewYearGreetingLine() {
    LocalFestive.current?.let { GreetingLine(it, Modifier.fillMaxWidth()) }
}

@Composable
private fun GreetingLine(text: String, modifier: Modifier = Modifier) {
    val c = Palette.colors
    // Gold in the dark, holly red on white: both well over 4.5:1 on the background.
    val color = if (c.dark) Color(0xFFF5C451) else Color(0xFFB4232C)
    Row(modifier, horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        Crystal(color)
        Text(text, Modifier.padding(horizontal = 10.dp), color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        Crystal(color)
    }
}

@Composable
private fun Crystal(color: Color) {
    Canvas(Modifier.size(12.dp)) {
        translate(size.width / 2, size.height / 2) {
            drawPath(Snow.crystal(size.minDimension / 2), color.copy(alpha = 0.85f), style = Stroke(1.1f * density, cap = StrokeCap.Round))
        }
    }
}

// ------------------------------------------------------------------ snow cap

/**
 * Snow lying on top of the Выкл | Вкл slider (its own size, clicks and colours as they are),
 * while Главная is decorated.
 */
fun Modifier.snowCap(): Modifier = composed {
    if (LocalFestive.current == null) return@composed this
    val dark = Palette.colors.dark
    drawWithCache {
        val cap = snowCapShape(size, density)
        // White on top, its underside in a cool shade, as snow is.
        val shade = Brush.verticalGradient(
            if (dark) listOf(Color(0xFFFFFFFF), Color(0xFFEAF1FB), Color(0xFFB8CAE4)) else listOf(Color(0xFFFFFFFF), Color(0xFFF2F6FB), Color(0xFFC3D1E6)),
            startY = -11f * density, endY = 4f * density,
        )
        val ridge = Stroke(1f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
        onDrawWithContent {
            drawContent()
            translate(0f, 1.5f * density) { drawPath(cap.body, Color.Black.copy(alpha = if (dark) 0.3f else 0.12f)) }
            drawPath(cap.body, shade)
            // On the light background white alone would vanish: its upper edge drawn in.
            if (!dark) drawPath(cap.ridge, Color(0xFFA7B5CB), style = ridge)
        }
    }
}

private class SnowCapShape(val body: Path, val ridge: Path)

/** A drift on the capsule's top edge: three soft mounds, thin at the ends, two drops over the edge. */
private fun snowCapShape(size: Size, d: Float): SnowCapShape {
    val w = size.width
    val r = size.height / 2
    val from = w * 0.07f
    val to = w * 0.88f
    /** The capsule's top edge at [x], a dp into the border. */
    fun edge(x: Float): Float {
        val dx = when {
            x < r -> r - x
            x > w - r -> x - (w - r)
            else -> 0f
        }
        return r - sqrt((r * r - dx * dx).coerceAtLeast(0f)) + 1f * d
    }
    fun mound(u: Float, at: Float, width: Float) = exp(-((u - at) / width).let { it * it })
    fun thickness(u: Float): Float {
        val taper = sin(PI * u).toFloat().coerceAtLeast(0f).let { Math.pow(it.toDouble(), 0.45).toFloat() }
        val mounds = 0.8f * mound(u, 0.2f, 0.11f) + mound(u, 0.46f, 0.13f) + 0.7f * mound(u, 0.75f, 0.1f)
        return 10f * d * taper * (0.42f + 0.58f * mounds + 0.04f * sin(u * 47f))
    }
    fun drop(u: Float) = 3.4f * d * (mound(u, 0.31f, 0.025f) + 0.75f * mound(u, 0.62f, 0.022f))
    val step = 1.5f * d
    val ridge = Path()
    val body = Path()
    ridge.moveTo(from, edge(from))
    body.moveTo(from, edge(from))
    var x = from
    while (x < to) {
        x = (x + step).coerceAtMost(to)
        val y = edge(x) - thickness((x - from) / (to - from))
        ridge.lineTo(x, y)
        body.lineTo(x, y)
    }
    x = to
    while (x > from) {
        x = (x - step).coerceAtLeast(from)
        body.lineTo(x, edge(x) + drop((x - from) / (to - from)))
    }
    body.close()
    return SnowCapShape(body, ridge)
}
