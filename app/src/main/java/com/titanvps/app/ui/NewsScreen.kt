package com.titanvps.app.ui

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.titanvps.app.BuildConfig
import com.titanvps.app.data.Fmt
import com.titanvps.app.data.NewsAction
import com.titanvps.app.data.NewsFeed
import com.titanvps.app.data.NewsItem
import com.titanvps.app.data.Subscription
import com.titanvps.app.ui.kit.PrimaryButton
import com.titanvps.app.ui.kit.SecondaryButton
import com.titanvps.app.ui.kit.TitanCard
import com.titanvps.app.ui.kit.ToastKind
import com.titanvps.app.ui.kit.Toasts
import com.titanvps.app.ui.kit.pressable
import com.titanvps.app.ui.kit.rememberHaptics
import com.titanvps.app.ui.theme.Titan
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * «Новости» from Titan Control: the list (pinned first, then newest), «Показать ещё» for older
 * posts; a tap opens the post in the same screen, Назад comes back to the list. Opening it marks
 * everything as read; what was new keeps «Новое» until it closes. [onOpenTab]: a post's button
 * that goes to Главная, Подписка or Профиль.
 */
@Composable
internal fun NewsScreen(
    viewModel: MainViewModel,
    sub: Subscription,
    onOpenTab: (NewsAction.Tab) -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val clipboard = LocalClipboardManager.current
    val haptics = rememberHaptics()
    val feed by viewModel.newsFeed.collectAsState()
    val loadingMore by viewModel.newsLoadingMore.collectAsState()
    val refreshing by viewModel.newsRefreshing.collectAsState()
    val failed by viewModel.newsFailed.collectAsState()
    val fresh by viewModel.newsFresh.collectAsState()
    var openId by rememberSaveable { mutableStateOf<String?>(null) }
    val post = openId?.let { id -> feed.all.firstOrNull { it.id == id } }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(Unit) {
        viewModel.openNews()
        // Turned, not closed: the chips stay.
        onDispose { if (activity?.isChangingConfigurations != true) viewModel.closeNews() }
    }
    // Read only while it is seen: left open behind another app, what the hourly poll or a
    // subscription fetch brings meanwhile stays new (the dot, its notification) until the app is back.
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.watchNewsSeen() }
    }
    // Taken down while it was open: back to the list.
    LaunchedEffect(openId, post) { if (openId != null && post == null) openId = null }
    BackHandler { if (post != null) openId = null else onBack() }

    fun run(action: NewsAction) {
        haptics.selection()
        when (action) {
            // Android's in-app browser is the payment page's: links open in the browser.
            is NewsAction.Url -> context.openUrl(action.url)
            NewsAction.Tariffs -> viewModel.openCabinet(CabinetActivity.TAB_TARIFFS)
            NewsAction.Packs -> viewModel.openCabinet(CabinetActivity.TAB_TRAFFIC)
            NewsAction.Cabinet -> viewModel.openCabinet()
            NewsAction.Support -> context.openUrl(sub.info.supportUrl ?: BuildConfig.TELEGRAM_URL)
            NewsAction.Bot -> context.openUrl(BuildConfig.TELEGRAM_URL)
            is NewsAction.Screen -> onOpenTab(action.tab)
            is NewsAction.Copy -> {
                clipboard.setText(AnnotatedString(action.text))
                Toasts.show("Скопировано", ToastKind.SUCCESS)
            }
        }
    }

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 700.dp).fillMaxSize()) {
            // A sheet on the iPhone: «✕» on the list, «‹» on a post.
            if (post == null) TopBar("Новости", onClose = onBack) else TopBar("Новости", onBack = { openId = null })
            if (post != null) {
                NewsPost(post, isNew = post.id in fresh, onAction = ::run)
            } else {
                NewsList(
                    feed, fresh, refreshing, failed, loadingMore,
                    onRefresh = { viewModel.refreshNewsByHand() },
                    onMore = { viewModel.loadMoreNews() },
                ) {
                    haptics.selection()
                    openId = it.id
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NewsList(
    feed: NewsFeed,
    fresh: Set<String>,
    refreshing: Boolean,
    failed: Boolean,
    loadingMore: Boolean,
    onRefresh: () -> Job,
    onMore: () -> Unit,
    onOpen: (NewsItem) -> Unit,
) {
    val scope = rememberCoroutineScope()
    // Its own spinner for a pull only: opening the screen asks quietly.
    var pulling by remember { mutableStateOf(false) }
    PullToRefreshBox(
        isRefreshing = pulling,
        onRefresh = {
            scope.launch {
                pulling = true
                onRefresh().join()
                pulling = false
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) {
        // Scrollable in every state, so pull-to-refresh works on an empty screen too.
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (feed.all.isEmpty()) {
                item(key = "empty") {
                    when {
                        refreshing -> Box(Modifier.fillMaxWidth().padding(top = 32.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                        failed -> Message("Не удалось загрузить новости. Потяните вниз, чтобы обновить")
                        else -> Message("Пока новостей нет")
                    }
                }
            }
            // Prefixed: an id can't clash with "empty" or "more".
            items(feed.all, key = { "post:" + it.id }) { item ->
                NewsCard(item, isNew = item.id in fresh) { onOpen(item) }
            }
            if (feed.all.isNotEmpty() && feed.next != null) {
                item(key = "more") {
                    SecondaryButton(if (loadingMore) "Загружаем…" else "Показать ещё", onMore, enabled = !loadingMore)
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(16.dp), color = Titan.palette.textSecondary)
}

/** Date, title and three lines of the text; «Подробнее» when there is more to it. */
@Composable
private fun NewsCard(item: NewsItem, isNew: Boolean, onClick: () -> Unit) {
    val palette = Titan.palette
    var cut by remember(item.id) { mutableStateOf(false) }
    TitanCard(
        Modifier.pressable(onClick = onClick, scale = 0.98f),
        contentPadding = PaddingValues(16.dp),
        stroke = if (isNew) palette.primary.copy(alpha = 0.35f) else Color.Unspecified,
    ) {
        Meta(item, isNew)
        Text(
            item.title,
            Modifier.padding(top = 6.dp),
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 22.sp,
        )
        if (item.text.isNotEmpty()) {
            Text(
                item.text,
                Modifier.padding(top = 4.dp),
                color = palette.textSecondary,
                fontSize = 15.sp,
                lineHeight = 20.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { cut = it.hasVisualOverflow },
            )
        }
        if (cut || item.button != null) {
            Text("Подробнее", Modifier.padding(top = 8.dp), color = palette.primary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** The whole post: its text can be selected and copied; the button under it. */
@Composable
private fun NewsPost(item: NewsItem, isNew: Boolean, onAction: (NewsAction) -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Meta(item, isNew)
        Text(
            item.title,
            Modifier.semantics { heading() },
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            lineHeight = 28.sp,
        )
        if (item.text.isNotEmpty()) {
            // As sent: plain text, no links found in it.
            SelectionContainer {
                Text(item.text, fontSize = 16.sp, lineHeight = 23.sp)
            }
        }
        val action = item.action
        if (item.button != null && action != null) {
            PrimaryButton(item.button, { onAction(action) }, Modifier.padding(top = 4.dp))
        }
    }
}

/** «Сегодня, 14:05 · изменено», the pin of a pinned post and «Новое». */
@Composable
private fun Meta(item: NewsItem, isNew: Boolean) {
    val palette = Titan.palette
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (item.pinned) Icon(Icons.Filled.PushPin, "Закреплено", Modifier.size(14.dp), tint = palette.textSecondary)
        Text(
            Fmt.postDate(item.at) + if (item.edited > 0) " · изменено" else "",
            Modifier.weight(1f, fill = false),
            color = palette.textSecondary,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (isNew) {
            Text(
                "Новое",
                Modifier.background(palette.primary.copy(alpha = 0.14f), RoundedCornerShape(50))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                color = palette.primary,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
