package com.titanvps.app.ui.newyear

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import com.titanvps.app.TitanApp
import com.titanvps.app.vpn.VpnStatus
import com.titanvps.app.widget.TitanWidget
import java.time.ZonedDateTime

/** Recheck on a clock/zone change and at the two season boundaries, even with no UI open. */
class SeasonReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        refresh(TitanApp.get(context))
    }

    companion object {
        fun refresh(app: TitanApp) {
            val now = ZonedDateTime.now()
            val enabled = app.settings.newYearDecor.value
            val festive = NewYear.shown(now.toLocalDate(), enabled)
            runCatching { switchLauncher(app, festive) }
                .onFailure { Log.w("Titan", "Launcher icon unavailable", it) }
            runCatching { TitanWidget.update(app, VpnStatus.state.value) }
            // Inexact, non-waking. Opening the app after a force-stop or a reboot also reschedules it.
            runCatching {
                val alarm = app.getSystemService(AlarmManager::class.java) ?: return@runCatching
                val tick = PendingIntent.getBroadcast(
                    app, 0, Intent(app, SeasonReceiver::class.java), PendingIntent.FLAG_IMMUTABLE,
                )
                if (enabled) {
                    val next = NewYear.nextBoundary(now.toLocalDate()).atStartOfDay(now.zone)
                    alarm.set(AlarmManager.RTC, next.toInstant().toEpochMilli(), tick)
                } else {
                    alarm.cancel(tick)
                }
            }.onFailure { Log.w("Titan", "Could not schedule next icon", it) }
        }

        private fun switchLauncher(app: TitanApp, festive: Boolean) {
            val pm = app.packageManager
            val normal = ComponentName(app, app.packageName + ".Launcher")
            val holiday = ComponentName(app, app.packageName + ".NewYearLauncher")
            val flags = PackageManager.DONT_KILL_APP
            // Restore the manifest defaults out of season. On older phones enable the new entry
            // first so an interrupted swap can never leave the app with no launcher at all.
            val changes = if (festive) listOf(
                holiday to PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                normal to PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            ) else listOf(
                normal to PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
                holiday to PackageManager.COMPONENT_ENABLED_STATE_DEFAULT,
            )
            val pending = changes.filter { (name, state) -> pm.getComponentEnabledSetting(name) != state }
            if (pending.isEmpty()) return
            if (Build.VERSION.SDK_INT >= 33) {
                pm.setComponentEnabledSettings(pending.map { (name, state) ->
                    PackageManager.ComponentEnabledSetting(name, state, flags)
                })
            } else {
                for ((name, state) in pending) pm.setComponentEnabledSetting(name, state, flags)
            }
        }
    }
}
