package com.titanvps.desktop

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** «Новогоднее оформление»: its season, greeting and switch, and what Главная gets (the same rules as Android). */
class NewYearTest {

    private fun day(month: Int, day: Int) = LocalDate.of(if (month == 1) 2027 else 2026, month, day)

    @Test
    fun theSeasonIsTheFirstOfDecemberToTheFourteenthOfJanuary() {
        assertFalse(NewYear.inSeason(day(11, 30)))
        assertTrue(NewYear.inSeason(day(12, 1)))
        assertTrue(NewYear.inSeason(day(12, 31)))
        assertTrue(NewYear.inSeason(day(1, 1)))
        assertTrue(NewYear.inSeason(day(1, 14)))
        assertFalse(NewYear.inSeason(day(1, 15)))
        assertFalse(NewYear.inSeason(day(7, 1)))
    }

    @Test
    fun theGreetingTurnsWithTheYear() {
        assertEquals("С наступающим Новым годом!", NewYear.greeting(day(12, 1)))
        assertEquals("С наступающим Новым годом!", NewYear.greeting(day(12, 31)))
        assertEquals("С Новым годом!", NewYear.greeting(day(1, 1)))
        assertEquals("С Новым годом!", NewYear.greeting(day(1, 14)))
        assertNull(NewYear.greeting(day(11, 30)))
        assertNull(NewYear.greeting(day(1, 15)))
    }

    @Test
    fun decoratedInSeasonWithTheSwitchOnOnly() {
        assertTrue(NewYear.decorated(true, day(12, 20)))
        assertFalse(NewYear.decorated(false, day(12, 20)))
        assertFalse(NewYear.decorated(true, day(11, 30)))
        assertFalse(NewYear.decorated(true, day(1, 15)))
    }

    @Test
    fun brandingFollowsTheSeasonAndTheStoredSwitch() {
        assertEquals(TitanBrand.NORMAL, TitanBrand.forDate(true, day(11, 30)))
        assertEquals(TitanBrand.HOLIDAY, TitanBrand.forDate(true, day(12, 1)))
        assertEquals(TitanBrand.HOLIDAY, TitanBrand.forDate(true, day(1, 14)))
        assertEquals(TitanBrand.NORMAL, TitanBrand.forDate(true, day(1, 15)))
        assertEquals(TitanBrand.NORMAL, TitanBrand.forDate(false, day(12, 24)))
        for (brand in TitanBrand.entries) {
            for (resource in listOf(brand.logo, brand.icon)) {
                val image = javaClass.getResourceAsStream("/$resource")!!.use { javax.imageio.ImageIO.read(it) }
                assertEquals(image.width, image.height)
                assertTrue(image.width >= 256)
                if (brand == TitanBrand.HOLIDAY) {
                    val alpha = image.getRGB(0, 0) ushr 24
                    if (resource == brand.logo) assertTrue(alpha < 8) else assertEquals(255, alpha)
                }
            }
        }
    }

    @Test
    fun theSwitchIsOnByDefaultAndSaved() {
        // No state.json yet.
        assertTrue(Repository.State(null, null, "system").newYearDecor)
        val off = StateJson.decode(StateJson.encode(Repository.State(null, null, "system", newYearDecor = false)))!!
        assertFalse(off.newYearDecor)
        val on = StateJson.decode(StateJson.encode(Repository.State(null, null, "dark", newYearDecor = true)))!!
        assertTrue(on.newYearDecor)
    }

    @Test
    fun aStateJsonFromBeforeItHasTheDecorationsOn() {
        val old = StateJson.decode("""{"theme":"dark","selected":"","mode":"proxy","reminders":true,"newsNotify":false}""")!!
        assertTrue(old.newYearDecor)
    }

    /** [content] composed and drawn once on [date]. */
    private fun render(date: LocalDate, content: @Composable () -> Unit) {
        val scene = ImageComposeScene(600, 400, Density(1f)) {
            CompositionLocalProvider(LocalNewYearClock provides NewYearClock(date) { 1.0 }, content = content)
        }
        try {
            scene.render(0)
        } finally {
            scene.close()
        }
    }

    private fun rowHeight(date: LocalDate): Int {
        var height = -1
        render(date) { Column(Modifier.onSizeChanged { height = it.height }) { NewYearSettingRow(true) {} } }
        return height
    }

    @Test
    fun theSwitchShowsInSeasonOnly() {
        assertEquals(0, rowHeight(day(11, 30)))
        assertTrue(rowHeight(day(12, 1)) > 0)
        assertTrue(rowHeight(day(1, 14)) > 0)
        assertEquals(0, rowHeight(day(1, 15)))
    }

    private fun greetingHeight(date: LocalDate, on: Boolean): Int {
        var height = -1
        render(date) {
            NewYearHome(on, VpnState.Off, running = false) { Column(Modifier.onSizeChanged { height = it.height }) { NewYearGreetingLine() } }
        }
        return height
    }

    @Test
    fun homeIsDecoratedInSeasonWithTheSwitchOnOnly() {
        assertTrue(greetingHeight(day(12, 20), on = true) > 0)
        assertTrue(greetingHeight(day(1, 1), on = true) > 0)
        assertEquals(0, greetingHeight(day(12, 20), on = false))
        assertEquals(0, greetingHeight(day(11, 30), on = true))
        assertEquals(0, greetingHeight(day(1, 15), on = true))
    }

    @Test
    fun theDecorationsTakeNoClicks() {
        var clicks = 0
        val scene = ImageComposeScene(600, 400, Density(1f)) {
            CompositionLocalProvider(LocalNewYearClock provides NewYearClock(day(12, 20)) { 1.0 }) {
                NewYearHome(true, VpnState.Connected(0), running = false) { Box(Modifier.fillMaxSize().clickable { clicks++ }) }
            }
        }
        try {
            scene.render(0)
            // Under the garland, then in the snow.
            for ((i, at) in listOf(Offset(300f, 14f), Offset(300f, 220f)).withIndex()) {
                scene.sendPointerEvent(PointerEventType.Press, at)
                scene.sendPointerEvent(PointerEventType.Release, at)
                scene.render((i + 1) * 100_000_000L)
            }
        } finally {
            scene.close()
        }
        assertEquals(2, clicks)
    }

    @Test
    fun theGarlandFollowsTheConnection() {
        val n = 12
        assertTrue((0 until n).all { Garland.level(Garland.Mode.OFF, it, n, 3.0) == 0f })
        assertTrue((0 until n).all { Garland.level(Garland.Mode.ON, it, n, 3.0, 2.4f, it.toFloat()) in 0.74f..1f })
        // Connecting: a light runs along from the first bulb; disconnecting, back from the last.
        fun brightest(mode: Garland.Mode, t: Double) = (0 until n).maxBy { Garland.level(mode, it, n, t) }
        assertEquals(0, brightest(Garland.Mode.CONNECTING, 0.0))
        assertEquals(5, brightest(Garland.Mode.CONNECTING, 5 / 9.0))
        assertEquals(n - 1, brightest(Garland.Mode.DISCONNECTING, 0.0))
        assertEquals(n - 6, brightest(Garland.Mode.DISCONNECTING, 5 / 9.0))
        assertEquals(Garland.Mode.OFF, Garland.mode(VpnState.Off))
        assertEquals(Garland.Mode.CONNECTING, Garland.mode(VpnState.Connecting))
        assertEquals(Garland.Mode.ON, Garland.mode(VpnState.Connected(0)))
        assertEquals(Garland.Mode.DISCONNECTING, Garland.mode(VpnState.Disconnecting))
    }

    @Test
    fun snowAndBulbsFollowTheWindowSize() {
        // Главная in the usual window (1048 x 784 dp): about 60 flakes, a few of them crystals.
        assertTrue(Snow.count(1048f, 784f) in 40..70)
        assertTrue(Snow.flakes(1048f, 784f).count { it.crystal } in 4..10)
        assertEquals(90, Snow.count(4000f, 2000f))
        for (w in listOf(500f, 1048f, 1688f, 3000f)) assertTrue(Garland.bulbCount(w) in 10..16)
    }
}
