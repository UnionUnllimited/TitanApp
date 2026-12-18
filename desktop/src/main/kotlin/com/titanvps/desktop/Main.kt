@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.titanvps.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CropSquare
import androidx.compose.material.icons.filled.FilterNone
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.FrameWindowScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

/** Anything that kills the app lands in logs\crash.log: a window that never opens says nothing. */
private fun logCrash(e: Throwable) {
    runCatching {
        java.io.File(AppPaths.logDir, "crash.log")
            .appendText("${java.time.LocalDateTime.now()} build ${Updater.currentBuild}\n${e.stackTraceToString()}\n")
    }
}

fun main(args: Array<String>) {
    Thread.setDefaultUncaughtExceptionHandler { _, e -> logCrash(e) }
    // Do not interpret additional arguments in an external URI launch as internal switches.
    val importing = args.firstOrNull() == ImportProtocol.ARG
    val incoming = if (importing) ImportProtocol.fromArgs(args) else null
    if (importing && incoming == null) {
        Splash.close()
        javax.swing.JOptionPane.showMessageDialog(null, "Ссылка не содержит ключ подписки Titan VPS", "Titan VPS", javax.swing.JOptionPane.WARNING_MESSAGE)
        return
    }
    // The installer ended this app without its own shutdown (installer/titan.iss): only the
    // system proxy as it was before it, the connections' own settings too, which WinINet alone
    // sets. No window, no tray, no second copy check.
    if (SystemProxy.RESTORE_ARG in args) {
        Splash.close()
        val ok = runCatching { SystemProxy.restore() }.onFailure(::logCrash).isSuccess
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    // Already running (e.g. in the tray): that copy shows its window instead.
    val instance = SingleInstance.claim(
        waitMs = if ("--elevated" in args) 10_000 else 0, incoming = incoming,
    ) ?: run { Splash.close(); return }
    // Started with Windows: straight to the tray.
    val startHidden = "--autostart" in args
    Splash.step("Загружаем настройки и подписку…", 0.3f)
    val state = try { AppState() } catch (e: Throwable) { logCrash(e); throw e }
    // Started in the tray: «Новости» fetched before the window's first frame come as a balloon too.
    state.windowShown = !startHidden || state.needAdmin
    Splash.step("Открываем окно…", 0.75f)
    if (startHidden) Splash.close()
    application {
        val windowState = rememberWindowState(size = DpSize(1280.dp, 820.dp))
        // Started with Windows in TUN without administrator rights (Автоподключение asked for
        // them): the window with the question, not a tray that quietly stays off.
        var visible by remember { mutableStateOf(!startHidden || state.needAdmin) }
        var trayHintShown by remember { mutableStateOf(false) }
        /** Each request to show the window (tray, second start) brings it to the front, also when already open. */
        var shown by remember { mutableStateOf(0) }
        val show = {
            visible = true
            shown++
            // Opened again after a while (as Android and iPhone on coming back): its days and GB as they are now.
            state.refreshIfStale(30 * 60_000L)
            // «Новости» too (at most once a minute; usually a 304).
            state.refreshNews()
        }
        androidx.compose.runtime.LaunchedEffect(Unit) {
            incoming?.let(state::importSubscription)
            for (url in instance.requests) {
                show()
                if (url != null) state.importSubscription(url)
            }
        }
        val quit = {
            // Turn the system proxy off before quitting, or Windows loses internet.
            state.shutdown()
            exitApplication()
        }
        // The tray icon with our own menu (TrayMenu.kt); reminders come by it too.
        val brand = TitanBrand.forDate(state.newYearDecor, today())
        val tray = remember { TitanTray(state, showWindow = { show() }, quit = quit) }
        DisposableEffect(Unit) {
            tray.install(brand.icon)
            state.notifier = { title, text -> tray.notify(title, text) }
            // A news balloon's click opens the window on Новости.
            state.newsNotifier = { title, text -> tray.notify(title, text) { show(); state.requestNews() } }
            onDispose { tray.dispose() }
        }
        LaunchedEffect(brand) {
            tray.showBrand(brand.icon)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { ShortcutBrand.refresh(brand) }.onFailure(::logCrash)
            }
        }
        // In the tray or minimized: a new post comes as a balloon, and nothing is marked read.
        LaunchedEffect(visible, windowState.isMinimized) { state.windowShown = visible && !windowState.isMinimized }
        val connected = state.vpn is VpnState.Connected
        val serverName = state.selected?.let { ServerGroups.splitFlag(it.name).second }
        LaunchedEffect(connected, serverName) {
            tray.tooltip(if (connected) "Titan VPS — подключено" + (serverName?.let { " · $it" } ?: "") else "Titan VPS — отключено")
        }
        // The close button keeps the app (and the VPN) running in the tray.
        val hide = {
            visible = false
            if (!trayHintShown) {
                trayHintShown = true
                tray.notify("Titan VPS работает в фоне", "VPN не отключается. Открыть или выйти — значок Titan VPS в трее.")
            }
        }
        Window(
            onCloseRequest = hide,
            visible = visible,
            title = "Titan VPS",
            icon = painterResource(brand.icon),
            state = windowState,
            // Our own title bar in the app's colours instead of the white Windows frame.
            undecorated = true,
        ) {
            window.minimumSize = java.awt.Dimension(420, 600)
            androidx.compose.runtime.LaunchedEffect(Unit) {
                WindowCorners.round(window)
                WindowCorners.keepTaskbar(window)
            }
            // Shown again (tray, second start): restored and in front.
            androidx.compose.runtime.LaunchedEffect(visible, shown) {
                if (visible) { window.isMinimized = false; window.toFront(); window.requestFocus() }
            }
            TitanTheme(state.theme) {
                CompositionLocalProvider(
                    LocalContentColor provides MaterialTheme.colorScheme.onBackground,
                    LocalTitanBrand provides brand,
                ) {
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        TitleBar(windowState, onClose = hide)
                        Box(Modifier.weight(1f)) { App(state) }
                    }
                }
            }
        }
    }
}

/** Drag to move, double-click to maximize; minimize / maximize / close on the right. */
@Composable
private fun FrameWindowScope.TitleBar(windowState: WindowState, onClose: () -> Unit) {
    val maximized = windowState.placement == WindowPlacement.Maximized
    fun toggleMaximize() {
        windowState.placement = if (maximized) WindowPlacement.Floating else WindowPlacement.Maximized
    }
    var lastClick by remember { mutableStateOf(0L) }
    Row(Modifier.fillMaxWidth().height(36.dp).background(MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)), verticalAlignment = Alignment.CenterVertically) {
        WindowDraggableArea(
            Modifier.weight(1f).fillMaxHeight().onPointerEvent(PointerEventType.Press) {
                val now = System.currentTimeMillis()
                if (now - lastClick < 400) toggleMaximize()
                lastClick = now
            },
        ) {
            Row(Modifier.fillMaxSize().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Image(painterResource(LocalTitanBrand.current.logo), null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Titan VPS", fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
        TitleButton(Icons.Default.Remove, "Свернуть") { window.isMinimized = true }
        TitleButton(if (maximized) Icons.Default.FilterNone else Icons.Default.CropSquare, "Развернуть") { toggleMaximize() }
        TitleButton(Icons.Default.Close, "Закрыть", hover = Color(0xFFE81123), onClick = onClose)
    }
}

@Composable
private fun TitleButton(icon: ImageVector, description: String, hover: Color? = null, onClick: () -> Unit) {
    var hovered by remember { mutableStateOf(false) }
    val bg = when {
        !hovered -> Color.Transparent
        hover != null -> hover
        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    }
    Box(
        Modifier.width(46.dp).fillMaxHeight().background(bg)
            .onPointerEvent(PointerEventType.Enter) { hovered = true }
            .onPointerEvent(PointerEventType.Exit) { hovered = false }
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(16.dp), tint = if (hovered && hover != null) Color.White else LocalContentColor.current)
    }
}
