package com.titanvps.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Smartphone
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.titanvps.app.BuildConfig
import com.titanvps.app.data.AccountApi
import com.titanvps.app.data.DeviceHelp
import com.titanvps.app.data.DeviceIssue
import com.titanvps.app.ui.kit.DialogButton
import com.titanvps.app.ui.kit.RowDivider
import com.titanvps.app.ui.kit.SecondaryButton
import com.titanvps.app.ui.kit.TitanAlertDialog
import com.titanvps.app.ui.kit.TitanCard
import com.titanvps.app.ui.theme.Titan
import java.time.Duration
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId

/** Devices that used this key (from the bot), newest first. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DevicesScreen(viewModel: MainViewModel, onBack: () -> Unit) {
    val account by viewModel.account.collectAsState()
    val loading by viewModel.accountLoading.collectAsState()
    BackHandler(onBack = onBack)
    LaunchedEffect(Unit) { viewModel.loadAccount() }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 700.dp).fillMaxSize()) {
            // A sheet on the iPhone: «✕», not «‹».
            TopBar("Устройства", onClose = onBack)
            PullToRefreshBox(isRefreshing = loading, onRefresh = { viewModel.loadAccount() }, modifier = Modifier.fillMaxSize()) {
                val info = account
                // Scrollable in every state, so pull-to-refresh works on an empty screen too.
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    DeviceDetails(info, loading, null, viewModel::loadAccount)
                }
            }
        }
    }
}

/** Also available before a key has been accepted, including when opened from a deep link. */
@Composable
internal fun DeviceHelpDialog(help: DeviceHelp, dismiss: () -> Unit) {
    var info by remember(help) { mutableStateOf<AccountApi.Info?>(null) }
    var loading by remember(help) { mutableStateOf(help.lookup != null) }
    var request by remember(help) { mutableIntStateOf(0) }
    LaunchedEffect(help, request) {
        val lookup = help.lookup ?: return@LaunchedEffect
        loading = true
        try {
            info = lookup()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            info = null
        } finally {
            loading = false
        }
    }
    TitanAlertDialog(
        onDismissRequest = dismiss,
        title = { Text("Лимит устройств") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DeviceDetails(info, loading, help.issue, if (help.lookup != null) ({ request++ }) else null)
            }
        },
        confirmButton = {
            help.retry?.let { retry ->
                DialogButton(if (help.issue == null) "Подключить" else "Повторить", {
                    dismiss()
                    retry()
                }, bold = true)
            }
        },
        dismissButton = { DialogButton("Закрыть", dismiss) },
    )
}

@Composable
private fun DeviceDetails(info: AccountApi.Info?, loading: Boolean, issue: DeviceIssue?, reload: (() -> Unit)?) {
    val context = LocalContext.current
    val palette = Titan.palette
    val usage = info?.usage
    val title = when {
        reload == null -> null
        loading -> "Проверяем лимит…"
        usage != null -> usage.summary
        issue == DeviceIssue.LIMIT -> DeviceIssue.LIMIT_REPLY
        else -> null
    }
    if (title != null) {
        Text(
            title, fontSize = 16.sp, fontWeight = FontWeight.SemiBold,
            color = if (!loading && (usage?.full == true || (usage == null && issue == DeviceIssue.LIMIT))) palette.orange else palette.primary,
        )
    }
    val hint = when {
        reload == null -> DeviceHelp.WITHOUT_KEY
        else -> DeviceHelp.hint(issue, usage)
    }
    if (hint != null) Text(hint, fontSize = 14.sp, color = palette.textSecondary)
    if (!loading && usage == null && reload != null) {
        Text(DeviceHelp.UNAVAILABLE, fontSize = 14.sp, color = palette.textSecondary)
    }
    TitanCard {
        DeviceAction("Докупить места", DeviceHelp.BUY)
        RowDivider(inset = 14.dp)
        DeviceAction("Убрать лишнее устройство", DeviceHelp.REMOVE)
    }
    SecondaryButton(
        "Открыть бота", { context.openUrl(BuildConfig.TELEGRAM_URL) },
        icon = Icons.AutoMirrored.Filled.Send, minHeight = 46.dp,
    )
    if (reload != null) {
        SecondaryButton("Обновить список", reload, icon = Icons.Filled.Refresh, enabled = !loading, minHeight = 44.dp)
    }
    if (info != null && usage != null && !loading) {
        if (info.devices.isNotEmpty()) {
            TitanCard {
                info.devices.forEachIndexed { i, device ->
                    if (i > 0) RowDivider(inset = 54.dp)
                    DeviceRow(device)
                }
            }
        }
        if (usage.count > info.devices.size) {
            Text("Полный список доступен в боте в разделе «Мои устройства».", fontSize = 13.sp, color = palette.textSecondary)
        }
    }
}

@Composable
private fun DeviceAction(title: String, description: String) {
    Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Titan.palette.primary)
        Text(description, fontSize = 14.sp, lineHeight = 19.sp, color = Titan.palette.textSecondary)
    }
}

@Composable
private fun DeviceRow(d: AccountApi.Device) {
    val palette = Titan.palette
    val os = d.os.lowercase()
    val model = d.model.lowercase()
    val phone = "ios" in os || "iphone" in model || "ipad" in model || "android" in os
    val thisDevice = AccountApi.appName(d.app).startsWith("Titan VPS") &&
        d.model.isNotEmpty() && android.os.Build.MODEL.isNotEmpty() &&
        (d.model.contains(android.os.Build.MODEL, true) || android.os.Build.MODEL.contains(d.model, true))
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(if (phone) Icons.Filled.Smartphone else Icons.Filled.Computer, null, Modifier.size(26.dp), tint = palette.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                d.model.ifEmpty { "Устройство" } + if (thisDevice) " · это устройство" else "",
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val system = listOf(d.os, d.osVersion).filter { it.isNotEmpty() }.joinToString(" ")
            val app = if (d.app.isEmpty()) "" else AccountApi.appName(d.app)
            val meta = listOf(system, app).filter { it.isNotEmpty() }.joinToString(" · ")
            if (meta.isNotEmpty()) {
                Text(meta, color = palette.textSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            lastSeen(d.lastSeen)?.let {
                Text(it, color = palette.textSecondary, fontSize = 12.sp)
            }
        }
    }
}

/** "Активность: 5 мин назад" from the bot's ISO time (UTC when no zone). */
private fun lastSeen(iso: String): String? {
    if (iso.isBlank()) return null
    val instant = runCatching { OffsetDateTime.parse(iso).toInstant() }.getOrNull()
        ?: runCatching { LocalDateTime.parse(iso.replace(' ', 'T')).atZone(ZoneId.of("UTC")).toInstant() }.getOrNull()
        ?: return null
    val min = Duration.between(instant, java.time.Instant.now()).toMinutes().coerceAtLeast(0)
    return "Активность: " + when {
        min < 2 -> "только что"
        min < 60 -> "$min мин назад"
        min < 60 * 24 -> "${min / 60} ч назад"
        else -> "${min / 60 / 24} дн. назад"
    }
}
