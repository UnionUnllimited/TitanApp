package com.titanvps.app.ui.newyear

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import com.titanvps.app.TitanApp
import com.titanvps.app.ui.kit.SettingsToggleRow
import com.titanvps.app.ui.kit.TitanCard
import com.titanvps.app.ui.theme.Titan

/** Настройки → Оформление, under the theme tiles: «Новогоднее оформление», in its season only. */
@Composable
internal fun NewYearSettingRow(modifier: Modifier = Modifier) {
    val settings = TitanApp.get(LocalContext.current).settings
    val enabled by settings.newYearDecor.collectAsState()
    if (!NewYear.inSeason(rememberToday())) return
    NewYearToggle(enabled, settings::setNewYearDecor, modifier)
}

/** The switch in a card of its own. */
@Composable
internal fun NewYearToggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    TitanCard(modifier) {
        SettingsToggleRow(
            title = "Новогоднее оформление",
            icon = Icons.Filled.AcUnit,
            iconColor = Titan.palette.cyan,
            checked = checked,
            onCheckedChange = onCheckedChange,
            subtitle = "Снег и гирлянда до 14 января",
        )
    }
}
