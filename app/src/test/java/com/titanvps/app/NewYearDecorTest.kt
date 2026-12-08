package com.titanvps.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.titanvps.app.ui.newyear.DarkDecor
import com.titanvps.app.ui.newyear.Garland
import com.titanvps.app.ui.newyear.GreetingDark
import com.titanvps.app.ui.newyear.GreetingLight
import com.titanvps.app.ui.newyear.LightDecor
import com.titanvps.app.ui.newyear.Snowfall
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NewYearDecorTest {

    @Test
    fun snowOnAPhoneIsThirtyToFiftyFlakes() {
        // Главная on a phone: the window less the status, header and tab bars.
        for ((w, h) in listOf(360f to 640f, 393f to 760f, 411f to 780f, 411f to 891f, 430f to 860f)) {
            val n = Snowfall.count(w, h)
            assertTrue("$w×$h: $n", n in 25..50)
        }
        // A tablet gets more, never a blizzard.
        assertEquals(Snowfall.MAX_FLAKES, Snowfall.count(1280f, 800f))
    }

    @Test
    fun snowIsTheSameEachTimeAndSpreadOut() {
        val a = Snowfall.flakes(40)
        val b = Snowfall.flakes(40)
        assertEquals(a.map { it.x to it.y }, b.map { it.x to it.y })
        // One flake in each fortieth across and down: no clumps, no empty strip.
        assertEquals(40, a.map { (it.x * 40).toInt() }.toSet().size)
        assertEquals(40, a.map { (it.y * 40).toInt() }.toSet().size)
        // Mostly soft dots, a few six-armed snowflakes, in three depths.
        val crystals = a.count { it.crystal }
        assertTrue("$crystals", crystals in 2..8)
        assertEquals(setOf(0, 1, 2), a.map { it.depth }.toSet())
    }

    @Test
    fun aFlakeLeavesBelowTheScreenAndComesBackAboveIt() {
        val flake = Snowfall.flakes(30).first()
        val height = 800f
        val span = height + 2 * Snowfall.MARGIN_DP
        // Over a whole fall it goes through every height, out of sight at the turn.
        val loop = span / flake.speed
        var lowest = Float.MAX_VALUE
        var highest = -Float.MAX_VALUE
        var last = Snowfall.y(flake, 0.0, height)
        var wrapped = 0
        for (k in 1..2000) {
            val y = Snowfall.y(flake, loop * k / 2000.0, height)
            lowest = min(lowest, y)
            highest = max(highest, y)
            if (y < last) {
                wrapped++
                // It comes back above the top only once it has gone below the bottom.
                assertTrue(last > height)
                assertTrue(y < 0f)
            }
            last = y
        }
        assertEquals(1, wrapped)
        assertTrue(lowest < 0f && highest > height)
        // Back where it started after a whole fall.
        assertEquals(Snowfall.y(flake, 0.0, height), Snowfall.y(flake, loop.toDouble(), height), 0.01f)
    }

    @Test
    fun snowKeepsClearOfText() {
        val text = listOf(Rect(100f, 100f, 200f, 120f))
        // On the text, or reaching into it: not drawn.
        assertEquals(0f, Snowfall.clearance(150f, 110f, 3f, text, 8f), 0f)
        assertEquals(0f, Snowfall.clearance(150f, 122f, 3f, text, 8f), 0f)
        // Fading in as it gets away, all there from the margin on.
        assertEquals(0.5f, Snowfall.clearance(150f, 127f, 3f, text, 8f), 1e-5f)
        assertEquals(1f, Snowfall.clearance(150f, 131f, 3f, text, 8f), 0f)
        assertEquals(1f, Snowfall.clearance(20f, 20f, 3f, text, 8f), 0f)
        // The nearest text counts; no text, nothing to keep clear of.
        val two = text + Rect(0f, 0f, 50f, 50f)
        assertEquals(0f, Snowfall.clearance(51f, 51f, 2f, two, 8f), 0f)
        assertEquals(1f, Snowfall.clearance(150f, 110f, 3f, emptyList(), 8f), 0f)
    }

    @Test
    fun garlandHasEightToFourteenBulbs() {
        assertEquals(Garland.MIN_BULBS, Garland.bulbCount(200f))
        assertEquals(12, Garland.bulbCount(411f))
        assertTrue(Garland.bulbCount(360f) in 8..14)
        assertEquals(Garland.MAX_BULBS, Garland.bulbCount(1280f))
        // Evenly across, clear of the edges.
        assertEquals(0.5f / 12, Garland.bulbAt(0, 12), 1e-6f)
        assertEquals(1f - 0.5f / 12, Garland.bulbAt(11, 12), 1e-6f)
        // One swag: its ends at the top, its middle lowest.
        assertEquals(2f, Garland.wireY(0f, 1, 2f, 10f), 1e-6f)
        assertEquals(12f, Garland.wireY(0.5f, 1, 2f, 10f), 1e-6f)
        assertEquals(2f, Garland.wireY(1f, 1, 2f, 10f), 1e-6f)
        // Two on a phone, hooked in the middle: the lowest bulbs clear of the logo there.
        assertEquals(2, Garland.swagCount(411f))
        assertEquals(1, Garland.swagCount(200f))
        assertEquals(2f, Garland.wireY(0.5f, 2, 2f, 10f), 1e-6f)
        assertEquals(12f, Garland.wireY(0.25f, 2, 2f, 10f), 1e-6f)
        assertEquals(12f, Garland.wireY(0.75f, 2, 2f, 10f), 1e-6f)
        assertEquals(2f, Garland.wireY(1f, 2, 2f, 10f), 1e-6f)
        // Down toward each swag's middle, up after it.
        assertTrue(Garland.wireSlope(0.1f, 2, 10f, 400f) > 0f)
        assertTrue(Garland.wireSlope(0.4f, 2, 10f, 400f) < 0f)
    }

    @Test
    fun connectingLightRunsLeftToRight() {
        val n = 12
        fun brightest(seconds: Double) = (0 until n).maxBy { Garland.chase(it, n, seconds) }
        val steps = (1..7).map { brightest(Garland.CHASE_SECONDS * it / 10) }
        assertEquals(steps.sorted(), steps)
        assertTrue(steps.last() - steps.first() >= 4)
        // Going off: the same light, back from the right.
        fun brightestBack(seconds: Double) = (0 until n).maxBy { Garland.chase(it, n, seconds, forward = false) }
        val back = (1..7).map { brightestBack(Garland.CHASE_SECONDS * it / 10) }
        assertEquals(back.sortedDescending(), back)
        for (t in 0..100) {
            for (i in 0 until n) assertTrue(Garland.chase(i, n, t * 0.037) in 0f..1f)
        }
    }

    @Test
    fun connectedBulbsGlowAndTwinkleSoftly() {
        for (i in 0 until 14) {
            val levels = (0..200).map { Garland.twinkle(i, it * 0.05) }
            assertTrue(levels.min() >= 0.7f)
            assertTrue(levels.max() <= 1f)
            // It does change: a twinkle, not a steady light.
            assertTrue(levels.max() - levels.min() > 0.15f)
        }
    }

    @Test
    fun snowNeverCompetesWithText() {
        // Behind text with no background of its own (the status, the list's caption) even the
        // brightest flake stays faint: under 3:1 on the background, under half the dimmest text.
        val themes = listOf(
            Triple(DarkDecor, Color(0xFF0E131D), Color(0xFF8E97A8)),
            Triple(LightDecor, Color(0xFFF2F4F8), Color(0xFF6B7280)),
        )
        for ((decor, background, text) in themes) {
            for (color in listOf(decor.flake, decor.crystal)) {
                val flake = color.copy(alpha = decor.snow).compositeOver(background)
                assertTrue(contrast(flake, background) < 3.0)
                assertTrue(contrast(flake, background) < contrast(text, background) / 2)
            }
        }
        assertTrue(Snowfall.flakes(40).all { it.alpha in 0f..1f })
    }

    @Test
    fun greetingReadsInBothThemes() {
        // The backgrounds of Главная (Theme.kt), WCAG AA for normal text.
        assertTrue(contrast(GreetingLight, Color(0xFFF2F4F8)) >= 4.5)
        assertTrue(contrast(GreetingDark, Color(0xFF0E131D)) >= 4.5)
    }

    private fun contrast(a: Color, b: Color): Double {
        val la = a.luminance() + 0.05
        val lb = b.luminance() + 0.05
        return max(la, lb).toDouble() / min(la, lb)
    }
}
