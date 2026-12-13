package com.titanvps.app.ui.newyear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.titanvps.app.R
import com.titanvps.app.TitanApp
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.delay

/** Share one date and switch across the splash, welcome, home, profile and about screens. */
internal val LocalNewYearGreeting = staticCompositionLocalOf<String?> { null }

internal fun logoResource(festive: Boolean) = if (festive) R.drawable.logo_new_year else R.drawable.logo

@Composable
internal fun titanLogo() = logoResource(LocalNewYearGreeting.current != null)

/**
 * Главная's greeting while it is decorated, or null: out of season (NewYear) or switched off
 * in Настройки. Non-null means the snow, the garland and the knob's snow are on too.
 */
@Composable
internal fun rememberNewYearGreeting(): String? {
    val settings = TitanApp.get(LocalContext.current).settings
    val enabled by settings.newYearDecor.collectAsState()
    val today = rememberToday()
    return if (enabled) NewYear.greeting(today) else null
}

/** The phone's date: again on each return to the screen and at midnight while it stays open. */
@Composable
internal fun rememberToday(): LocalDate {
    var today by remember { mutableStateOf(LocalDate.now()) }
    LifecycleResumeEffect(Unit) {
        today = LocalDate.now()
        onPauseOrDispose { }
    }
    LaunchedEffect(Unit) {
        while (true) {
            val now = ZonedDateTime.now()
            val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
            // At most an hour: a clock set by hand is caught up with too.
            delay(Duration.between(now, midnight).toMillis().coerceIn(1_000, 3_600_000) + 500)
            today = LocalDate.now()
        }
    }
    return today
}
