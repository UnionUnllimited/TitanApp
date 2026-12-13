package com.titanvps.app.ui.newyear

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.titanvps.app.TitanApp
import com.titanvps.app.ui.kit.SettingsToggleRow
import com.titanvps.app.ui.kit.TitanCard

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
            iconColor = SnowTile,
            checked = checked,
            onCheckedChange = onCheckedChange,
            subtitle = "Снег, гирлянда и значок приложения до 14 января",
        )
    }
}

/** Sky blue under a white snowflake (the same tile on Windows). */
private val SnowTile = Color(0xFF0EA5E9)
