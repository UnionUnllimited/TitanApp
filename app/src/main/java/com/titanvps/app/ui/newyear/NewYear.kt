package com.titanvps.app.ui.newyear

import java.time.LocalDate
import java.time.Month

/**
 * «Новогоднее оформление» (the same on Windows): snow, a garland and a greeting on Главная from
 * 1 December to 14 January inclusive, by the phone's own date. Outside the season nothing
 * changes and its switch in Настройки is hidden.
 */
object NewYear {

    /** The season's last day, in January. */
    const val LAST_DAY_OF_JANUARY = 14

    fun inSeason(date: LocalDate): Boolean = when (date.month) {
        Month.DECEMBER -> true
        Month.JANUARY -> date.dayOfMonth <= LAST_DAY_OF_JANUARY
        else -> false
    }

    /** «С наступающим Новым годом!» in December, «С Новым годом!» from 1 to 14 January, else none. */
    fun greeting(date: LocalDate): String? = when {
        !inSeason(date) -> null
        date.month == Month.DECEMBER -> "С наступающим Новым годом!"
        else -> "С Новым годом!"
    }

    /** Главная is decorated: in season and not switched off. */
    fun shown(date: LocalDate, enabled: Boolean): Boolean = enabled && inSeason(date)

    /** Next time the launcher has to change, even if the app isn't open. */
    fun nextBoundary(date: LocalDate): LocalDate = when {
        date.month == Month.DECEMBER -> LocalDate.of(date.year + 1, 1, LAST_DAY_OF_JANUARY + 1)
        inSeason(date) -> LocalDate.of(date.year, 1, LAST_DAY_OF_JANUARY + 1)
        else -> LocalDate.of(date.year, 12, 1)
    }
}
