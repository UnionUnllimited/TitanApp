package com.titanvps.app

import android.content.SharedPreferences
import com.titanvps.app.data.AppSettings
import com.titanvps.app.ui.newyear.NewYear
import com.titanvps.app.ui.newyear.logoResource
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewYearTest {

    private fun day(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day)

    @Test
    fun seasonIsFirstOfDecemberToFourteenthOfJanuary() {
        assertFalse(NewYear.inSeason(day(2026, 11, 30)))
        assertTrue(NewYear.inSeason(day(2026, 12, 1)))
        assertTrue(NewYear.inSeason(day(2026, 12, 31)))
        assertTrue(NewYear.inSeason(day(2027, 1, 1)))
        assertTrue(NewYear.inSeason(day(2027, 1, 14)))
        assertFalse(NewYear.inSeason(day(2027, 1, 15)))
        // Any year, the rest of it off.
        assertFalse(NewYear.inSeason(day(2027, 2, 1)))
        assertFalse(NewYear.inSeason(day(2027, 7, 14)))
        assertTrue(NewYear.inSeason(day(2028, 12, 1)))
    }

    @Test
    fun greetingIsForTheComingYearInDecemberAndForTheNewOneInJanuary() {
        assertEquals("С наступающим Новым годом!", NewYear.greeting(day(2026, 12, 1)))
        assertEquals("С наступающим Новым годом!", NewYear.greeting(day(2026, 12, 31)))
        assertEquals("С Новым годом!", NewYear.greeting(day(2027, 1, 1)))
        assertEquals("С Новым годом!", NewYear.greeting(day(2027, 1, 14)))
        assertNull(NewYear.greeting(day(2026, 11, 30)))
        assertNull(NewYear.greeting(day(2027, 1, 15)))
    }

    @Test
    fun hiddenOutsideTheSeasonAndWhenSwitchedOff() {
        assertTrue(NewYear.shown(day(2026, 12, 20), enabled = true))
        assertFalse(NewYear.shown(day(2026, 12, 20), enabled = false))
        assertFalse(NewYear.shown(day(2026, 11, 30), enabled = true))
        assertFalse(NewYear.shown(day(2027, 1, 15), enabled = true))
    }

    @Test
    fun logoAndLauncherFollowTheSwitchAndTheNextSeasonBoundary() {
        val december = day(2026, 12, 1)
        val january = day(2027, 1, 15)
        assertEquals(december, NewYear.nextBoundary(december.minusDays(1)))
        assertEquals(january, NewYear.nextBoundary(december))
        assertEquals(january, NewYear.nextBoundary(january.minusDays(1)))
        assertEquals(december.plusYears(1), NewYear.nextBoundary(january))
        assertEquals(R.drawable.logo_new_year, logoResource(NewYear.shown(december, true)))
        assertEquals(R.drawable.logo, logoResource(NewYear.shown(december, false)))
        assertEquals(R.drawable.logo, logoResource(NewYear.shown(january, true)))
    }

    @Test
    fun settingIsOnUntilSwitchedOffAndKept() {
        val prefs = MemoryPrefs()
        // No key yet (a new install, or an update from before the setting): on.
        assertTrue(AppSettings(prefs).newYearDecor.value)

        AppSettings(prefs).setNewYearDecor(false)
        assertFalse(AppSettings(prefs).newYearDecor.value)

        val settings = AppSettings(prefs)
        settings.setNewYearDecor(true)
        assertTrue(AppSettings(prefs).newYearDecor.value)

        // «Сброс настроек»: back on.
        settings.setNewYearDecor(false)
        settings.reset()
        assertTrue(settings.newYearDecor.value)
        assertTrue(AppSettings(prefs).newYearDecor.value)
    }

    /** SharedPreferences in memory, as the app's settings file. */
    private class MemoryPrefs : SharedPreferences {
        val values = HashMap<String, Any?>()

        override fun getAll(): Map<String, *> = HashMap(values)
        override fun getString(key: String, defValue: String?): String? = values[key] as String? ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String, defValues: Set<String>?): Set<String>? = values[key] as Set<String>? ?: defValues
        override fun getInt(key: String, defValue: Int): Int = values[key] as Int? ?: defValue
        override fun getLong(key: String, defValue: Long): Long = values[key] as Long? ?: defValue
        override fun getFloat(key: String, defValue: Float): Float = values[key] as Float? ?: defValue
        override fun getBoolean(key: String, defValue: Boolean): Boolean = values[key] as Boolean? ?: defValue
        override fun contains(key: String): Boolean = key in values
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener) = Unit

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = HashMap<String, Any?>()
            private val removed = HashSet<String>()
            private var cleared = false

            override fun putString(key: String, value: String?) = apply { changes[key] = value }
            override fun putStringSet(key: String, values: Set<String>?) = apply { changes[key] = values?.toSet() }
            override fun putInt(key: String, value: Int) = apply { changes[key] = value }
            override fun putLong(key: String, value: Long) = apply { changes[key] = value }
            override fun putFloat(key: String, value: Float) = apply { changes[key] = value }
            override fun putBoolean(key: String, value: Boolean) = apply { changes[key] = value }
            override fun remove(key: String) = apply { removed += key }
            override fun clear() = apply { cleared = true }

            override fun commit(): Boolean {
                if (cleared) values.clear()
                removed.forEach { values.remove(it) }
                values.putAll(changes)
                return true
            }

            override fun apply() {
                commit()
            }
        }
    }
}
