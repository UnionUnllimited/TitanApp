package com.titanvps.desktop

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** «Новогоднее оформление»: its season, greeting and switch (the same rules as Android). */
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
}
