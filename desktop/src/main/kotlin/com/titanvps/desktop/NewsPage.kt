package com.titanvps.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * «Новости» from Titan Control: pinned first, then newest; «Показать ещё» for older posts. Wide,
 * the list on the left and the picked post on the right; narrow, the list, then the post with
 * Назад. What is unread is read only while the page is in front of the user (the window on screen
 * and focused) and keeps «Новое» until Новости is left. [onOpenTab]: a post's button that goes to
 * Главная, Подписка or Профиль.
 */
@Composable
fun NewsPage(state: AppState, sub: Subscription, onOpenTab: (NewsAction.Tab) -> Unit) {
    val uri = LocalUriHandler.current
    val clipboard = LocalClipboardManager.current
    var openId by remember { mutableStateOf<String?>(null) }
    // The in-app cabinet for Тарифы, ГБ and Личный кабинет; Назад comes back here.
    var showCabinet by remember { mutableStateOf(false) }
    // Where the list was: back from a post (narrow) or from the cabinet, not at the top again.
    val listState = rememberLazyListState()
    DisposableEffect(Unit) {
        state.openNews()
        onDispose { state.closeNews() }
    }
    val focused = LocalWindowInfo.current.isWindowFocused
    val inFront = focused && state.windowShown && !showCabinet
    // Left open in the tray or behind other windows, what comes meanwhile stays new (the badge,
    // its balloon) until the user is back.
    LaunchedEffect(inFront, state.news.items, state.news.seenAt) { if (inFront) state.markNewsSeen() }
    val cabinetLink = sub.info.webPageUrl
    if (showCabinet && cabinetLink != null) {
        CabinetPage(cabinetLink, state.account?.let { it.devices.size to it.deviceLimit }) { showCabinet = false }
        return
    }

    fun open(url: String) {
        // A bad address is never a crash.
        runCatching { uri.openUri(url) }.onFailure { state.showToast("Не удалось открыть ссылку", Toast.Kind.WARNING) }
    }

    fun run(action: NewsAction) {
        when (action) {
            is NewsAction.Url -> open(action.url)
            NewsAction.Tariffs, NewsAction.Packs, NewsAction.Cabinet ->
                if (cabinetLink != null) showCabinet = true else open(state.openCabinetUrl())
            NewsAction.Support -> open(sub.info.supportUrl ?: Config.TELEGRAM_URL)
            NewsAction.Bot -> open(Config.TELEGRAM_URL)
            is NewsAction.Screen -> onOpenTab(action.tab)
            is NewsAction.Copy -> {
                clipboard.setText(AnnotatedString(action.text))
                state.showToast("Скопировано", Toast.Kind.SUCCESS)
            }
        }
    }

    NewsScreen(
        feed = state.news,
        fresh = state.newsFresh,
        refreshing = state.newsRefreshing,
        failed = state.newsFailed,
        loadingMore = state.newsLoadingMore,
        openId = openId,
        onOpen = { openId = it },
        onRefresh = { state.refreshNews(byHand = true) },
        onMore = state::loadMoreNews,
        onAction = ::run,
        listState = listState,
    )
}

/** The page itself, from what it shows (also drawn on its own for the screenshots). */
@Composable
internal fun NewsScreen(
    feed: NewsFeed,
    fresh: Set<String>,
    refreshing: Boolean,
    failed: Boolean,
    loadingMore: Boolean,
    openId: String?,
    onOpen: (String?) -> Unit,
    onRefresh: () -> Unit,
    onMore: () -> Unit,
    onAction: (NewsAction) -> Unit,
    /** Kept by the caller over what replaces the list for a while (a post when narrow, the cabinet). */
    listState: LazyListState = rememberLazyListState(),
) {
    val unread = remember(feed.items, feed.seenAt) { News.unread(feed.items, feed.seenAt).mapTo(HashSet()) { it.id } }
    val isNew = { item: NewsItem -> item.id in fresh || item.id in unread }
    val post = openId?.let { id -> feed.all.firstOrNull { it.id == id } }
    // Taken down while it was open: back to the list.
    LaunchedEffect(openId, post) { if (openId != null && post == null) onOpen(null) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= WIDE) {
            // The first post is shown until another is picked.
            val shown = post ?: feed.all.firstOrNull()
            Row(Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.width(LIST_WIDTH).fillMaxHeight()) {
                    NewsTitle(refreshing, onRefresh)
                    Spacer(Modifier.height(10.dp))
                    NewsList(feed, isNew, shown?.id, refreshing, failed, loadingMore, onRefresh, onMore, listState, Modifier.weight(1f)) { onOpen(it.id) }
                }
                Box(Modifier.weight(1f).fillMaxHeight().padding(top = 4.dp)) {
                    if (shown != null) {
                        TitanCard(Modifier.fillMaxHeight()) {
                            NewsPost(shown, isNew(shown), onAction, Modifier.fillMaxSize(), PaddingValues(horizontal = 28.dp, vertical = 24.dp))
                        }
                    }
                }
            }
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 640.dp).fillMaxSize().padding(horizontal = 18.dp, vertical = 16.dp)) {
                    if (post != null) {
                        Row(Modifier.padding(top = 4.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            CircleIconButton(Icons.AutoMirrored.Filled.ArrowBack, "Назад", { onOpen(null) }, size = 40.dp)
                            Spacer(Modifier.width(12.dp))
                            Text("Новости", fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        }
                        NewsPost(post, isNew(post), onAction, Modifier.weight(1f), PaddingValues(horizontal = 6.dp))
                    } else {
                        NewsTitle(refreshing, onRefresh)
                        Spacer(Modifier.height(10.dp))
                        NewsList(feed, isNew, null, refreshing, failed, loadingMore, onRefresh, onMore, listState, Modifier.weight(1f)) { onOpen(it.id) }
                    }
                }
            }
        }
    }
}

/** «Новости» and Обновить, as Подписка's title. */
@Composable
private fun NewsTitle(refreshing: Boolean, onRefresh: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("Новости", fontSize = 28.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).semantics { heading() })
        CircleIconButton(Icons.Default.Refresh, "Обновить новости", onRefresh, spinning = refreshing, size = 42.dp)
    }
}

@Composable
private fun NewsList(
    feed: NewsFeed,
    isNew: (NewsItem) -> Boolean,
    selectedId: String?,
    refreshing: Boolean,
    failed: Boolean,
    loadingMore: Boolean,
    onRefresh: () -> Unit,
    onMore: () -> Unit,
    state: LazyListState,
    modifier: Modifier,
    onOpen: (NewsItem) -> Unit,
) {
    LazyColumn(modifier.fillMaxWidth(), state, verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 12.dp)) {
        if (feed.all.isEmpty()) {
            item(key = "empty") { Empty(refreshing, failed, onRefresh) }
        }
        // Prefixed: an id can't clash with "empty" or "more".
        items(feed.all, key = { "post:" + it.id }) { item ->
            NewsCard(item, isNew(item), item.id == selectedId) { onOpen(item) }
        }
        if (feed.all.isNotEmpty() && feed.next != null) {
            item(key = "more") {
                SecondaryButton(if (loadingMore) "Загружаем…" else "Показать ещё", onMore, enabled = !loadingMore)
            }
        }
    }
}

/** Nothing to show: loading, the error with Повторить, or «Пока новостей нет». */
@Composable
private fun Empty(refreshing: Boolean, failed: Boolean, onRefresh: () -> Unit) {
    val c = Palette.colors
    Column(
        Modifier.fillMaxWidth().padding(top = 48.dp, start = 16.dp, end = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        when {
            refreshing -> {
                Spinner(26.dp, stroke = 3.dp)
                Text("Загружаем новости…", color = c.secondary, fontSize = 14.sp)
            }
            failed -> {
                Icon(Icons.Default.Newspaper, null, Modifier.size(44.dp), tint = c.tertiary)
                Text("Не удалось загрузить новости", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Text("Проверьте интернет и попробуйте ещё раз", color = c.secondary, fontSize = 13.sp, textAlign = TextAlign.Center)
                SecondaryButton("Повторить", onRefresh, Modifier.widthIn(max = 220.dp), icon = Icons.Default.Refresh, height = 42.dp)
            }
            else -> {
                Icon(Icons.Default.Newspaper, null, Modifier.size(44.dp), tint = c.tertiary)
                Text("Пока новостей нет", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text("Здесь появятся новости Titan VPS", color = c.secondary, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

/** Date, title and three lines of the text; «Подробнее» when there is more to it. */
@Composable
private fun NewsCard(item: NewsItem, isNew: Boolean, selected: Boolean, onClick: () -> Unit) {
    val c = Palette.colors
    val shape = RoundedCornerShape(18.dp)
    var cut by remember(item.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(shape).background(c.surface)
            .then(
                when {
                    selected -> Modifier.border(1.5.dp, Brand, shape)
                    isNew -> Modifier.border(1.dp, Brand.copy(alpha = 0.35f), shape)
                    else -> Modifier
                },
            )
            .rowClick(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Meta(item, isNew)
        Text(item.title, Modifier.padding(top = 6.dp), fontSize = 16.sp, fontWeight = FontWeight.SemiBold, lineHeight = 21.sp)
        if (item.text.isNotEmpty()) {
            Text(
                item.text,
                Modifier.padding(top = 4.dp),
                color = c.secondary,
                fontSize = 14.sp,
                lineHeight = 19.sp,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { cut = it.hasVisualOverflow },
            )
        }
        if (!selected && (cut || item.button != null)) {
            Text("Подробнее", Modifier.padding(top = 8.dp), color = Brand, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
    }
}

/** The whole post: its text can be selected and copied (as sent: no markup, no links found); the button under it. */
@Composable
private fun NewsPost(item: NewsItem, isNew: Boolean, onAction: (NewsAction) -> Unit, modifier: Modifier, padding: PaddingValues) {
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(padding),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Meta(item, isNew)
        Text(item.title, Modifier.semantics { heading() }, fontSize = 24.sp, fontWeight = FontWeight.Bold, lineHeight = 30.sp)
        if (item.text.isNotEmpty()) {
            SelectionContainer {
                Text(item.text, fontSize = 15.sp, lineHeight = 23.sp)
            }
        }
        val action = item.action
        if (item.button != null && action != null) {
            PrimaryButton(item.button, { onAction(action) }, Modifier.padding(top = 6.dp).widthIn(max = 360.dp), height = 48.dp)
        }
        Spacer(Modifier.height(8.dp))
    }
}

/** «Сегодня, 14:05 · изменено», the pin of a pinned post and «Новое». */
@Composable
private fun Meta(item: NewsItem, isNew: Boolean) {
    val c = Palette.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (item.pinned) {
            Icon(Icons.Default.PushPin, null, Modifier.size(14.dp).semantics { contentDescription = "Закреплено" }, tint = c.secondary)
        }
        Text(
            Fmt.postDate(item.at) + if (item.edited > 0) " · изменено" else "",
            Modifier.weight(1f, fill = false),
            color = c.secondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (isNew) {
            Text(
                "Новое",
                Modifier.clip(RoundedCornerShape(50)).background(Brand.copy(alpha = if (c.dark) 0.24f else 0.12f))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
                color = if (c.dark) Color(0xFF8DB3FF) else Brand,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

/** From this width of the page on: the list and the post side by side. */
private val WIDE = 820.dp
private val LIST_WIDTH = 380.dp
