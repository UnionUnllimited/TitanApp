package com.titanvps.app.ui

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.titanvps.app.BuildConfig
import com.titanvps.app.TitanApp
import com.titanvps.app.core.ConnectionCheck
import com.titanvps.app.core.PingClient
import com.titanvps.app.data.AccountApi
import com.titanvps.app.data.DeviceHelp
import com.titanvps.app.data.DeviceIssue
import com.titanvps.app.data.ServerGroups
import com.titanvps.app.data.SubscriptionRepository
import com.titanvps.app.ui.kit.ToastKind
import com.titanvps.app.ui.kit.Toasts
import com.titanvps.app.vpn.TitanVpnService
import com.titanvps.app.vpn.VpnState
import com.titanvps.app.vpn.VpnStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class MainViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = TitanApp.get(app).repository
    private val settings = TitanApp.get(app).settings
    private val network = TitanApp.get(app).network

    val subscription = repo.subscription
    val selectedId = repo.selectedId
    val vpnState = VpnStatus.state
    val excludedApps = settings.excludedApps
    val autoBypass = settings.autoBypass
    val theme = settings.theme
    val autoConnect = settings.autoConnect
    val notifications = settings.notifications
    val favorites = settings.favorites
    val onMobile = TitanApp.get(app).network.onMobile

    private val updater = com.titanvps.app.data.Updater(app)
    val update = updater.state
    fun checkUpdate() = viewModelScope.launch { updater.check() }
    fun downloadUpdate(r: com.titanvps.app.data.Updater.Release) = viewModelScope.launch { updater.downloadAndInstall(r) }
    fun dismissUpdate() = updater.reset()
    fun openInstallPermission() = updater.openInstallPermission()

    /** Bypass servers are for mobile internet only; tells the user why otherwise. */
    fun canConnect(): Boolean {
        val sub = subscription.value ?: return true
        val server = sub.servers.firstOrNull { it.id == selectedId.value } ?: sub.servers.firstOrNull() ?: return true
        val bypass = com.titanvps.app.data.ServerGroups.groupOf(server, sub.servers) == com.titanvps.app.data.ServerGroups.Group.BYPASS
        if (bypass && !settings.techMode.value && !TitanApp.get(getApplication<Application>()).network.current()) {
            _message.value = com.titanvps.app.data.NetworkMonitor.BYPASS_WIFI_MESSAGE
            return false
        }
        return true
    }

    fun explainBypassOnWifi() {
        _message.value = com.titanvps.app.data.NetworkMonitor.BYPASS_WIFI_MESSAGE
    }

    /**
     * Why Выкл | Вкл can't connect now (shown as a toast, the knob goes back), or null. Only
     * looks: [canConnect] stays the check MainActivity makes.
     */
    fun connectRefusal(): String? {
        val sub = subscription.value ?: return null
        val server = sub.servers.firstOrNull { it.id == selectedId.value } ?: sub.servers.firstOrNull()
            ?: return "Выберите сервер в списке ниже"
        if (ServerGroups.isBypass(server) && !settings.techMode.value && !network.current()) {
            return "Обходы недоступны на Wi-Fi — выберите сервер во вкладке «Страны»"
        }
        return null
    }

    fun setTheme(mode: com.titanvps.app.data.ThemeMode) = settings.setTheme(mode)
    fun setAutoConnect(enabled: Boolean) = settings.setAutoConnect(enabled)
    fun setNotifications(enabled: Boolean) = settings.setNotifications(enabled)
    fun toggleFavorite(name: String) = settings.toggleFavorite(name)
    val ruAppsBypass = settings.ruAppsBypass
    val ruAppsOff = settings.ruAppsOff

    fun setRuAppsBypass(enabled: Boolean) {
        settings.setRuAppsBypass(enabled)
    }

    fun setAutoBypass(enabled: Boolean) = settings.setAutoBypass(enabled)

    val techMode = settings.techMode
    fun setTechMode(enabled: Boolean) = settings.setTechMode(enabled)

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    /** URLs the UI should open in the browser. */
    private val _openUrl = kotlinx.coroutines.channels.Channel<String>(kotlinx.coroutines.channels.Channel.BUFFERED)
    val openUrl = _openUrl.receiveAsFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    // A replacement is held in memory only, never in the activity's saved state.
    private val pendingImport = MutableStateFlow<String?>(null)
    val replacement = pendingImport.asStateFlow()

    fun importSubscription(raw: String) {
        val url = repo.deepLinks.extractSubscriptionUrl(raw)
        val current = subscription.value?.url
        when {
            url == null -> _message.value = "Это не ключ подписки Titan VPS"
            pendingImport.value != null -> return
            current != null && current != url -> pendingImport.value = url
            else -> activate(url)
        }
    }

    fun finishImport(confirm: Boolean) {
        val url = pendingImport.value ?: return
        pendingImport.value = null
        if (confirm) activate(url)
    }

    fun qrError() {
        _message.value = "Не удалось прочитать QR-код. Выберите более чёткое изображение."
    }

    /** serverId → delay ms (-1 = unreachable). */
    private val _pings = MutableStateFlow<Map<String, Long>>(emptyMap())
    val pings = _pings.asStateFlow()

    /** Servers being measured right now (spinner, or their old value dimmed). */
    private val _measuring = MutableStateFlow<Set<String>>(emptySet())
    val measuring = _measuring.asStateFlow()

    /** The whole list is being measured (the Пинг button spins). */
    private val _pinging = MutableStateFlow(false)
    val pinging = _pinging.asStateFlow()

    /** serverId → why its last ping got no answer (gone once it answers). */
    private val _pingErrors = MutableStateFlow<Map<String, String>>(emptyMap())
    val pingErrors: StateFlow<Map<String, String>> = _pingErrors.asStateFlow()

    /** How much of the running Пинг is done, 0…1 (0 while none runs; single pings don't count). */
    private val _pingProgress = MutableStateFlow(0f)
    val pingProgress: StateFlow<Float> = _pingProgress.asStateFlow()

    /** Проверить соединение on Главная: made by itself after each connect, or by hand. */
    private val _connectionCheck = MutableStateFlow<ConnectionCheck.State>(ConnectionCheck.State.Idle)
    val connectionCheck: StateFlow<ConnectionCheck.State> = _connectionCheck.asStateFlow()
    private var checkJob: Job? = null
    /**
     * The connection (a reconnect keeps its `since`) and the time (elapsedRealtime) of the last
     * latency measured after a connect.
     */
    private var autoWarm: Pair<VpnState.Connected, Long>? = null

    /** Account status and devices from the bot (null until loaded or if unavailable). */
    private val _account = MutableStateFlow<AccountApi.Info?>(null)
    val account = _account.asStateFlow()
    private val _accountLoading = MutableStateFlow(false)
    val accountLoading = _accountLoading.asStateFlow()

    init {
        if (repo.isStale()) refresh(silent = true)
        loadAccount()
        // Each new connection (or another server) is checked by itself; going off forgets it.
        viewModelScope.launch {
            var last: VpnState.Connected? = null
            vpnState.collect { state ->
                // Off or failed: the next connect measures the latency again.
                if (state == VpnState.Disconnected || state is VpnState.Error) autoWarm = null
                val now = state as? VpnState.Connected
                if (now == last) return@collect
                last = now
                checkJob?.cancel()
                _connectionCheck.value = ConnectionCheck.State.Idle
                if (now != null) checkConnection(auto = true)
            }
        }
    }

    /**
     * A request through the VPN: does it work, its latency, which address the sites see. After a
     * connect ([auto]) it waits a moment and tries up to three times; by hand up to twice.
     */
    fun checkConnection(auto: Boolean = false) {
        if (_connectionCheck.value == ConnectionCheck.State.Checking) return
        val connection = vpnState.value as? VpnState.Connected ?: return
        // Reconnects while on (another network, a core restart) keep the connection's `since`
        // and also come in the background: its latency at most once a minute then. A new
        // connect or by hand: always.
        val now = SystemClock.elapsedRealtime()
        val warm = !auto || autoWarm.let { it == null || it.first != connection || now - it.second >= AUTO_WARM_EVERY_MS }
        _connectionCheck.value = ConnectionCheck.State.Checking
        checkJob = viewModelScope.launch {
            // Right after connecting the tunnel may not carry traffic yet.
            if (auto) delay(1200)
            val tries = if (auto) 3 else 2
            var result: ConnectionCheck.State = ConnectionCheck.State.Failed(null)
            for (attempt in 0 until tries) {
                if (attempt > 0) delay(1500)
                // A failure clears the notification's latency only once no try is left.
                result = ConnectionCheck.once(warm, lastTry = attempt == tries - 1)
                if (result is ConnectionCheck.State.Ok) break
            }
            _connectionCheck.value = result
            // The minute is taken by a check whose samples went (a number or not), not by a
            // cancelled or failed one, nor by one where only BrowserLeaks answered.
            if (auto && result is ConnectionCheck.State.Ok && result.sampled) autoWarm = connection to now
        }
    }

    private var accountUrl: String? = null

    fun loadAccount() {
        val url = subscription.value?.url ?: return
        if (url != accountUrl) {
            accountJob?.cancel()
            accountUrl = url
            _account.value = null
            _accountLoading.value = false
        }
        if (_accountLoading.value) return
        accountJob = viewModelScope.launch {
            _accountLoading.value = true
            try {
                val result = AccountApi.fetch(url)
                if (subscription.value?.url == url) _account.value = result
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (subscription.value?.url == url) _account.value = null
            } finally {
                if (accountUrl == url && accountJob?.isCancelled != true) _accountLoading.value = false
            }
        }
    }

    // ------------------------------------------------------------ subscription

    /** Fired after a key is added: connect right away (Android then turns other VPNs off). */
    private val _connectRequests = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)
    val connectRequests = _connectRequests.receiveAsFlow()

    /** The account info being loaded: [logout] drops it, so a new key's loads at once. */
    private var accountJob: Job? = null

    /**
     * Bumped by [logout]: a subscription request begun before it (a refresh, a key being added)
     * says nothing and leaves [busy] to what came after, as iOS's generation.
     */
    private var signOuts = 0

    private val _deviceHelp = MutableStateFlow<DeviceHelp?>(null)
    val deviceHelp = _deviceHelp.asStateFlow()

    fun dismissDeviceHelp() { _deviceHelp.value = null }

    /** Preview the submitted key without activating it or mixing its devices into another account. */
    fun showDeviceHelp(link: String?, issue: DeviceIssue? = null, refresh: Boolean = false) {
        val url = link?.let(repo::subscriptionUrl)
        _deviceHelp.value = DeviceHelp(
            issue = issue,
            lookup = if (url == null) null else ({ AccountApi.fetch(url) }),
            retry = when {
                url == null -> null
                refresh -> ({ refreshByHand() })
                else -> ({ activate(url) })
            },
        )
    }

    fun activate(link: String) = launchBusy(activation = link) {
        dismissDeviceHelp()
        val previous = repo.subscription.value?.url
        repo.activate(link)
        dismissDeviceHelp()
        loadAccount()
        _message.value = "Подписка подключена"
        if (previous != repo.subscription.value?.url || vpnState.value !is VpnState.Connected) {
            _connectRequests.send(Unit)
        }
    }

    fun refresh(silent: Boolean = false) = launchBusy(silent) {
        repo.refresh()
    }

    /** Обновить подписку (the header button, pull to refresh): says how it went in a toast. */
    fun refreshByHand() {
        if (_busy.value) return
        dismissDeviceHelp()
        _busy.value = true
        val gen = signOuts
        viewModelScope.launch {
            try {
                // null: no key any more (signed out meanwhile): nothing to say.
                repo.refresh() ?: return@launch
                loadAccount()
                Toasts.show("Подписка обновлена", ToastKind.SUCCESS)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("Titan", "refresh failed", e)
                if (gen != signOuts) return@launch
                // Only our own, human-readable messages reach the user.
                val reason = (e as? SubscriptionRepository.SubscriptionException)?.message ?: "сервер не ответил"
                val issue = DeviceIssue.from(reason)
                if (issue != null) showDeviceHelp(subscription.value?.url, issue, refresh = true)
                else Toasts.show("Не удалось обновить подписку: " + reason.replaceFirstChar { it.lowercase() }, ToastKind.WARNING)
            } finally {
                if (gen == signOuts) _busy.value = false
            }
        }
    }

    fun select(serverId: String) {
        if (serverId == repo.selectedId.value) return
        repo.select(serverId)
        // Reconnect on the new server if we're online.
        if (vpnState.value is VpnState.Connected) TitanVpnService.start(getApplication<Application>())
    }

    /**
     * Personal cabinet: the site's cabinet inside the app, signed in by the link the
     * subscription brings (profile-web-page-url); without one, the Telegram bot. [tab]: the
     * cabinet's tab it opens on (CabinetActivity.TAB_TARIFFS to renew, TAB_TRAFFIC to add GB).
     */
    fun openCabinet(tab: Int = CabinetActivity.TAB_SUBSCRIPTION) = viewModelScope.launch {
        val page = subscription.value?.info?.webPageUrl
        if (page != null) {
            val devices = _account.value?.usage?.let { it.count to it.limit }
            CabinetActivity.open(getApplication<Application>(), page, devices, tab)
        }
        else _openUrl.send(BuildConfig.TELEGRAM_URL)
    }

    fun disconnect() = TitanVpnService.stop(getApplication<Application>())

    /** The user's own Вкл / Выкл on Главная: what it comes to is felt (TitanScreen), nothing else. */
    internal val connectFeedback = ConnectFeedback()

    /** Вкл by hand: [connect] is MainActivity's (it asks for the VPN permission first). */
    fun connectByHand(connect: () -> Unit) {
        connectFeedback.expect(ConnectFeedback.Asked.CONNECT, SystemClock.elapsedRealtime())
        connect()
    }

    fun disconnectByHand() {
        connectFeedback.expect(ConnectFeedback.Asked.DISCONNECT, SystemClock.elapsedRealtime())
        disconnect()
    }

    /**
     * Выйти (as iOS): what the key left on this device goes — the key, its servers and pick,
     * favourites, pings, the account; reminders with it (TitanApp's observer of the key). The
     * cabinet's session lived in memory only. The app's own settings stay.
     */
    fun logout() {
        pendingImport.value = null
        disconnect()
        stopPing()
        repo.logout()
        settings.clearFavorites()
        // A refresh or a key still loading ends unheard; the key field is usable at once.
        signOuts++
        _busy.value = false
        dismissDeviceHelp()
        accountUrl = null
        accountJob?.cancel()
        _accountLoading.value = false
        _pings.value = emptyMap()
        _pingErrors.value = emptyMap()
        checkJob?.cancel()
        _connectionCheck.value = ConnectionCheck.State.Idle
        _account.value = null
    }

    fun consumeMessage() {
        _message.value = null
    }

    /**
     * Pings every server, [firstIds] (the tab on screen, top to bottom) first. Results
     * appear one by one; old values stay until the new ones arrive.
     */
    fun pingAll(firstIds: List<String> = emptyList()) {
        if (_pinging.value) { stopPing(); return }
        val servers = subscription.value?.servers ?: return
        val ids = servers.map { it.id }
        val order = firstIds.filter { it in ids } + ids.filter { it !in firstIds }
        _pinging.value = true
        pingStopped = false
        // A new run measures everything again, also servers stopped by hand before.
        stoppedIds.clear()
        // Spinners right away: getting the ping core ready can take a few seconds.
        _measuring.value = _measuring.value + ids
        _pingProgress.value = 0f
        val run = ++pingRun
        ping(servers, order, listRun = run) { error ->
            // A stopped run finishing late mustn't end a newer one.
            if (run != pingRun || pingStopped) return@ping
            _pinging.value = false
            if (error != null) _message.value = "Не удалось проверить пинг. Попробуйте позже"
        }
    }

    @Volatile private var pingStopped = false
    private var pingRun = 0

    /** Stops measuring (the ping button pressed again); unmeasured servers keep their old value. */
    fun stopPing() {
        pingStopped = true
        PingClient.cancel(getApplication<Application>())
        _pinging.value = false
        _pingProgress.value = 0f
        _measuring.value = emptySet()
    }

    /** Servers whose measuring was stopped by hand: a late result for them is dropped. */
    private val stoppedIds = HashSet<String>()

    /**
     * Pings one server; works any time, also while the whole list is being measured. Pressed
     * again while it is being measured: stops it (the old value stays).
     */
    fun pingOne(serverId: String) {
        val servers = subscription.value?.servers ?: return
        if (servers.none { it.id == serverId }) return
        if (serverId in _measuring.value) {
            stoppedIds += serverId
            _measuring.value = _measuring.value - serverId
            return
        }
        stoppedIds -= serverId
        _measuring.value = _measuring.value + serverId
        ping(servers, listOf(serverId)) {}
    }

    /** [listRun]: the Пинг run this is (its progress shows on the button); null for one server. */
    private fun ping(
        servers: List<com.titanvps.app.data.Server>,
        targets: List<String>,
        listRun: Int? = null,
        onDone: (String?) -> Unit,
    ) {
        viewModelScope.launch {
            val answered = HashSet<String>()
            val wanted = targets.toSet()
            var error: String? = null
            // Only the newest list run, while not stopped, moves the progress.
            val current = { listRun != null && listRun == pingRun && !pingStopped }
            try {
                withTimeoutOrNull(240_000) {
                    PingClient.ping(getApplication<Application>(), servers, targets).collect { event ->
                        when (event) {
                            is PingClient.Event.Started -> if (!pingStopped) _measuring.value = _measuring.value + (event.ids - stoppedIds)
                            is PingClient.Event.Partial -> {
                                answered += event.delays.keys
                                val kept = event.delays.filterKeys { it !in stoppedIds }
                                _pings.value = _pings.value + kept
                                // An answer clears the old reason; a new failure brings its own.
                                val errors = _pingErrors.value.toMutableMap()
                                kept.forEach { (id, delay) ->
                                    val why = event.errors[id]
                                    if (delay >= 0 || why == null) errors.remove(id) else errors[id] = why
                                }
                                _pingErrors.value = errors
                                _measuring.value = _measuring.value - event.delays.keys
                                if (current()) {
                                    _pingProgress.value = answered.count { it in wanted } / targets.size.coerceAtLeast(1).toFloat()
                                }
                            }
                            is PingClient.Event.Done -> error = event.error
                        }
                    }
                }
            } finally {
                // Anything still unanswered counts as a timeout.
                val missing = targets.filter { it !in answered && it !in stoppedIds }
                if (!pingStopped && missing.isNotEmpty()) {
                    _pings.value = _pings.value + missing.associateWith { -1L }
                    _pingErrors.value = _pingErrors.value + missing.associateWith { "нет ответа" }
                }
                if (current()) _pingProgress.value = 0f
                _measuring.value = _measuring.value - targets.toSet()
                error?.let { android.util.Log.w("Titan", "ping failed: $it") }
            }
            onDone(error)
        }
    }

    // ------------------------------------------------------------ news

    private val news = TitanApp.get(app).news
    val newsFeed = news.feed
    val newsRefreshing = news.refreshing
    val newsLoadingMore = news.loadingMore
    val newsFailed = news.failed

    /** Posts that were unread while Новости was on screen: «Новое» until it closes. */
    private val _newsFresh = MutableStateFlow<Set<String>>(emptySet())
    val newsFresh: StateFlow<Set<String>> = _newsFresh.asStateFlow()

    /** onStart and every 15 minutes on screen: at most once a minute. */
    fun refreshNews() {
        viewModelScope.launch { news.refresh() }
    }

    /** Pull to refresh: also within the 6 hours after a server without news (404). */
    fun refreshNewsByHand(): Job = viewModelScope.launch { news.refresh(byHand = true) }

    fun loadMoreNews() {
        if (news.loadingMore.value) return
        viewModelScope.launch {
            if (!news.loadMore()) Toasts.show("Не удалось загрузить новости. Попробуйте ещё раз", ToastKind.WARNING)
        }
    }

    /** Новости opened: asked at once. */
    fun openNews() {
        viewModelScope.launch { news.refresh(force = true) }
    }

    /**
     * While Новости is seen (NewsScreen runs it only while the app is started): what is or comes
     * in unread is seen and keeps its chip. Left open behind another app, a post that comes
     * meanwhile stays unread, with its dot and its notification, until the user is back.
     */
    suspend fun watchNewsSeen() {
        news.feed.collect { feed ->
            val unread = com.titanvps.app.data.News.unread(feed.items, feed.seenAt)
            if (unread.isEmpty()) return@collect
            _newsFresh.value = _newsFresh.value + unread.map { it.id }
            news.markSeen()
        }
    }

    /** Новости closed: the chips and the older pages go. */
    fun closeNews() {
        _newsFresh.value = emptySet()
        news.dropOlder()
    }

    fun newsDiagnostics() = news.diagnostics()

    // ------------------------------------------------------------ settings

    fun setExcluded(packageName: String, excluded: Boolean) = settings.setExcluded(packageName, excluded)

    /** Resets app settings (excluded apps, chosen server); the key stays. */
    fun resetSettings() {
        settings.reset()
        subscription.value?.servers?.firstOrNull()?.let { repo.select(it.id) }
        _message.value = "Настройки сброшены"
        if (vpnState.value is VpnState.Connected) TitanVpnService.start(getApplication<Application>())
    }

    /** Re-applies settings that need a reconnect (e.g. excluded apps). */
    fun reconnectIfConnected() {
        if (vpnState.value is VpnState.Connected) TitanVpnService.start(getApplication<Application>())
    }

    private fun launchBusy(silent: Boolean = false, activation: String? = null, block: suspend () -> Unit) {
        val gen = signOuts
        viewModelScope.launch {
            _busy.value = true
            try {
                block()
            } catch (e: Exception) {
                android.util.Log.w("Titan", "request failed", e)
                // Only our own, human-readable messages reach the user (not after a sign-out).
                if (!silent && gen == signOuts) {
                    val reason = (e as? SubscriptionRepository.SubscriptionException)?.message
                    val issue = DeviceIssue.from(reason)
                    if (issue != null) showDeviceHelp(activation ?: subscription.value?.url, issue, refresh = activation == null)
                    else _message.value = reason ?: "Что-то пошло не так. Попробуйте ещё раз"
                }
            } finally {
                if (gen == signOuts) _busy.value = false
            }
        }
    }

    private companion object {
        const val AUTO_WARM_EVERY_MS = 60_000L
    }
}
