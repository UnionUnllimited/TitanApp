package com.titanvps.desktop

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.delay

/*
 * «Новогоднее оформление», the same idea as on Android: from 1 December to 14 January by the PC's
 * own date. Its switch is in Настройки › Оформление (on by default, kept in state.json); out of
 * season it doesn't show.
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
    const val SUBTITLE = "Снег и гирлянда до 14 января"
}

/** Renders and tests: a fixed date and animation clock instead of the PC's (never set in the app). */
internal class NewYearClock(val date: LocalDate, val seconds: () -> Double)

internal val LocalNewYearClock = staticCompositionLocalOf<NewYearClock?> { null }

/** Today by the PC's clock, again after midnight (the app lives in the tray for days). */
@Composable
private fun today(): LocalDate {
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
