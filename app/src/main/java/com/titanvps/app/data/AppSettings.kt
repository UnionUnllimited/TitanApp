package com.titanvps.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** User-level settings (not part of the subscription). [prefs]: given as they are in tests. */
class AppSettings internal constructor(private val prefs: SharedPreferences) {

    constructor(context: Context) : this(context.getSharedPreferences("settings", Context.MODE_PRIVATE))

    private val _excludedApps = MutableStateFlow(prefs.getStringSet(KEY_EXCLUDED, emptySet())!!.toSet())
    /** Packages that bypass the VPN. */
    val excludedApps: StateFlow<Set<String>> = _excludedApps.asStateFlow()

    private val _theme = MutableStateFlow(
        runCatching { ThemeMode.valueOf(prefs.getString(KEY_THEME, null) ?: "") }.getOrDefault(ThemeMode.SYSTEM)
    )
    val theme: StateFlow<ThemeMode> = _theme.asStateFlow()

    fun setTheme(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.name).apply()
        _theme.value = mode
    }

    private val _autoConnect = MutableStateFlow(prefs.getBoolean(KEY_AUTO_CONNECT, false))
    /** Connect when the app is opened. */
    val autoConnect: StateFlow<Boolean> = _autoConnect.asStateFlow()

    fun setAutoConnect(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CONNECT, enabled).apply()
        _autoConnect.value = enabled
    }

    private val _notifications = MutableStateFlow(prefs.getBoolean(KEY_NOTIFICATIONS, true))
    /** Alerts such as "mobile internet is restricted". */
    val notifications: StateFlow<Boolean> = _notifications.asStateFlow()

    fun setNotifications(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFICATIONS, enabled).apply()
        _notifications.value = enabled
    }

    private val _favorites = MutableStateFlow(prefs.getStringSet(KEY_FAVORITES, emptySet())!!.toSet())
    /** Favorite servers by name (names are stable across subscription updates). */
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    fun toggleFavorite(name: String) {
        val next = if (name in _favorites.value) _favorites.value - name else _favorites.value + name
        prefs.edit().putStringSet(KEY_FAVORITES, next).apply()
        _favorites.value = next
    }

    /** Выйти: the favourites were the key's servers. */
    fun clearFavorites() {
        prefs.edit().remove(KEY_FAVORITES).apply()
        _favorites.value = emptySet()
    }

    private val _autoBypass = MutableStateFlow(prefs.getBoolean(KEY_AUTO_BYPASS, true))
    /** Switch to a bypass server automatically when mobile internet goes whitelist-only. */
    val autoBypass: StateFlow<Boolean> = _autoBypass.asStateFlow()

    fun setAutoBypass(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_BYPASS, enabled).apply()
        _autoBypass.value = enabled
    }

    private val _ruAppsBypass = MutableStateFlow(prefs.getBoolean(KEY_RU_APPS, true))
    /** Russian banks/marketplaces/government apps go around the VPN (see [RuApps]). */
    val ruAppsBypass: StateFlow<Boolean> = _ruAppsBypass.asStateFlow()

    /** On: all Russian apps bypass the VPN again. Off: only those picked by hand. */
    fun setRuAppsBypass(enabled: Boolean) {
        val excluded = _excludedApps.value - RuApps.PACKAGES
        prefs.edit().putBoolean(KEY_RU_APPS, enabled).putStringSet(KEY_RU_OFF, emptySet())
            .putStringSet(KEY_EXCLUDED, excluded).apply()
        _ruAppsBypass.value = enabled
        _ruAppsOff.value = emptySet()
        _excludedApps.value = excluded
    }

    private val _ruAppsOff = MutableStateFlow(prefs.getStringSet(KEY_RU_OFF, emptySet())!!.toSet())
    /** Russian apps the user switched back to the VPN while the preset is on. */
    val ruAppsOff: StateFlow<Set<String>> = _ruAppsOff.asStateFlow()

    /** Everything that must bypass the VPN right now. */
    fun bypassPackages(): Set<String> =
        _excludedApps.value + (if (_ruAppsBypass.value) RuApps.PACKAGES - _ruAppsOff.value else emptySet())

    fun isBypassed(packageName: String): Boolean = packageName in bypassPackages()

    /** Every app is switchable; Russian apps from the preset remember being switched off. */
    fun setExcluded(packageName: String, excluded: Boolean) {
        val next = if (excluded) _excludedApps.value + packageName else _excludedApps.value - packageName
        val ru = packageName in RuApps.PACKAGES
        val off = when {
            ru && !excluded -> _ruAppsOff.value + packageName
            ru -> _ruAppsOff.value - packageName
            else -> _ruAppsOff.value
        }
        prefs.edit().putStringSet(KEY_EXCLUDED, next).putStringSet(KEY_RU_OFF, off).apply()
        _excludedApps.value = next
        _ruAppsOff.value = off
    }

    private val _techMode = MutableStateFlow(prefs.getBoolean(KEY_TECH_MODE, false))
    /** Hidden «Технический режим» unlocked by code: its row is shown in settings. */
    val techMode: StateFlow<Boolean> = _techMode.asStateFlow()

    fun setTechMode(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_TECH_MODE, enabled).apply()
        _techMode.value = enabled
    }

    private val _keepAlive = MutableStateFlow(prefs.getBoolean(KEY_KEEP_ALIVE, true))
    /** «Не отключать VPN»: back on after a network change, a crash, a kill or a reboot. */
    val keepAlive: StateFlow<Boolean> = _keepAlive.asStateFlow()

    fun setKeepAlive(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_KEEP_ALIVE, enabled).apply()
        _keepAlive.value = enabled
    }

    private val _reminders = MutableStateFlow(prefs.getBoolean(KEY_REMINDERS, true))
    /** «Напоминания»: the subscription ends soon, bypass traffic runs out. */
    val reminders: StateFlow<Boolean> = _reminders.asStateFlow()

    fun setReminders(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_REMINDERS, enabled).apply()
        _reminders.value = enabled
    }

    private val _liveNotification = MutableStateFlow(prefs.getBoolean(KEY_LIVE_NOTIFICATION, true))
    /** «Уведомление с сервером»: flag, server and ‹ › in the VPN notification. */
    val liveNotification: StateFlow<Boolean> = _liveNotification.asStateFlow()

    fun setLiveNotification(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIVE_NOTIFICATION, enabled).apply()
        _liveNotification.value = enabled
    }

    private val _newYearDecor = MutableStateFlow(prefs.getBoolean(KEY_NEW_YEAR_DECOR, true))
    /** «Новогоднее оформление» on Главная (its season only, ui/newyear); on until switched off. */
    val newYearDecor: StateFlow<Boolean> = _newYearDecor.asStateFlow()

    fun setNewYearDecor(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_NEW_YEAR_DECOR, enabled).apply()
        _newYearDecor.value = enabled
    }

    fun reset() {
        prefs.edit().clear().apply()
        _excludedApps.value = emptySet()
        _ruAppsOff.value = emptySet()
        _autoBypass.value = true
        _ruAppsBypass.value = true
        _theme.value = ThemeMode.SYSTEM
        _autoConnect.value = false
        _notifications.value = true
        _favorites.value = emptySet()
        _techMode.value = false
        _keepAlive.value = true
        _reminders.value = true
        _liveNotification.value = true
        _newYearDecor.value = true
    }

    private companion object {
        const val KEY_EXCLUDED = "excluded_apps"
        const val KEY_AUTO_BYPASS = "auto_bypass"
        const val KEY_RU_APPS = "ru_apps_bypass"
        const val KEY_RU_OFF = "ru_apps_off"
        const val KEY_THEME = "theme"
        const val KEY_AUTO_CONNECT = "auto_connect"
        const val KEY_NOTIFICATIONS = "notifications"
        const val KEY_FAVORITES = "favorites"
        const val KEY_TECH_MODE = "tech_mode"
        const val KEY_KEEP_ALIVE = "keep_alive"
        const val KEY_REMINDERS = "reminders"
        const val KEY_LIVE_NOTIFICATION = "live_notification"
        const val KEY_NEW_YEAR_DECOR = "new_year_decor"
    }
}
