package com.github.tvbox.osc.mobile.ui.tv

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Recommend
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.github.tvbox.osc.mobile.data.HomeUiState
import com.github.tvbox.osc.mobile.data.LoadPhase
import com.github.tvbox.osc.mobile.data.RECOMMEND_TYPE_ID
import com.github.tvbox.osc.mobile.data.VodItem
import com.github.tvbox.osc.mobile.ui.home.FilterBar
import com.github.tvbox.osc.mobile.ui.home.SitePickerDialog
import com.github.tvbox.osc.mobile.ui.image.rememberTvPicModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * TV 版首页（布局灵感来自 FeiPlay TV 二开版 wentuo121/Koreplay 的截图样式，
 * AGPL-3.0；本文件为独立实现，未复制其代码）：顶部导航 + 分类胶囊 + 左大横幅/右双小横幅 +
 * 「精选」竖版海报横排 + 全部网格。只在 TV_MODE 下由 HomeScreen 分流进来，
 * 车机/手机走原首页。
 *
 * 性能（32 位盒子下滑卡顿/闪退修复）：
 * - 图片全部 rememberTvPicModel 限尺寸解码、无 crossfade、无转圈动画；
 * - 不走 RFW 自定义主题 / Modern 主题的重组合；
 * - 列表 key 用 index+id 预生成，不做每项 O(n) 扫描去重，重复条目不崩；
 * - 网格按行 chunk 进 LazyColumn，行内卡片轻量静态绘制。
 * 评分等接口没有的字段不编造：有备注/年份/类型才显示，没有就只显示片名。
 */

private val TvBg = Color(0xFF141118)
private val TvPanel = Color(0xFF26222E)
private val TvChip = Color(0xFF332E3D)
private val TvText = Color(0xFFF4F1F8)
private val TvSub = Color(0xFFB8B2C4)
private val TvAccent = Color(0xFF35C4FF)
private val TvGold = Color(0xFFF5BD55)
private val TvPink = Color(0xFFFF7BAC)

private const val TV_COLUMNS = 6

@Composable
fun TvHomeScreen(
    state: HomeUiState,
    onRetry: () -> Unit,
    onGoSettings: () -> Unit,
    onOpenApi: () -> Unit,
    onOpenDetail: (VodItem) -> Unit,
    onItemLongPress: (VodItem) -> Unit,
    onSelectCategory: (String) -> Unit,
    onSelectFilter: (String, String) -> Unit,
    onToggleFilters: () -> Unit,
    onLoadMore: () -> Unit,
    onFolderBack: () -> Unit,
    onSwitchSite: (String) -> Unit,
    onReorderSites: (List<String>) -> Unit,
    onPinSite: (String) -> Unit,
    onDeleteSite: (String, () -> Unit) -> Unit,
    onSearch: () -> Unit,
    onHistory: () -> Unit,
    onFavorite: () -> Unit,
    onOpenLive: () -> Unit,
    onOpenShortDrama: () -> Unit,
) {
    var showSites by remember { mutableStateOf(false) }
    val homeFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { homeFocus.requestFocus() } }

    Column(
        Modifier
            .fillMaxSize()
            .background(TvBg)
            .padding(horizontal = 36.dp, vertical = 14.dp),
    ) {
        TvTopNav(
            homeFocus = homeFocus,
            onLive = onOpenLive,
            onShortDrama = onOpenShortDrama,
            onRecommend = {
                val target = state.classes.firstOrNull { it.id == RECOMMEND_TYPE_ID }
                    ?: state.classes.firstOrNull()
                if (target != null && target.id != state.selectedTypeId) onSelectCategory(target.id)
            },
            onHistory = onHistory,
            onFavorite = onFavorite,
            onSearch = onSearch,
            onSettings = onGoSettings,
        )
        Spacer(Modifier.height(10.dp))
        TvCategoryRow(
            state = state,
            onSelectCategory = onSelectCategory,
            onSourceClick = { showSites = true },
            onFolderBack = onFolderBack,
            onToggleFilters = onToggleFilters,
        )
        if (state.showFilters && state.filters.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            FilterBar(
                groups = state.filters,
                selected = state.selectedFilters,
                onSelect = onSelectFilter,
            )
        }
        Spacer(Modifier.height(12.dp))
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.phase == LoadPhase.Loading || state.listPhase == LoadPhase.Loading &&
                    state.items.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                    CircularProgressIndicator(color = TvAccent)
                }

                state.phase == LoadPhase.NeedApi -> TvHint(
                    title = "还没有配置接口",
                    action = "去设置",
                    onAction = onGoSettings,
                )

                state.phase == LoadPhase.Error -> TvHint(
                    title = state.message.ifBlank { "接口加载失败" },
                    action = "重试",
                    onAction = onRetry,
                )

                state.listPhase == LoadPhase.Error && state.items.isEmpty() -> TvHint(
                    title = state.listMessage.ifBlank { "加载失败" },
                    action = "重试",
                    onAction = onRetry,
                )

                state.items.isEmpty() && state.recommend.isEmpty() -> TvHint(
                    title = "暂无数据",
                    action = "换个站源",
                    onAction = { showSites = true },
                )

                else -> TvHomeBody(
                    state = state,
                    onOpenDetail = onOpenDetail,
                    onItemLongPress = onItemLongPress,
                    onLoadMore = onLoadMore,
                )
            }
        }
    }

    if (showSites) {
        SitePickerDialog(
            sites = state.sites,
            activeKey = state.sourceKey,
            canManage = state.canManageSites,
            onPick = { key ->
                showSites = false
                onSwitchSite(key)
            },
            onReorder = onReorderSites,
            onPin = onPinSite,
            onDelete = { key -> onDeleteSite(key) { showSites = false } },
            onDismiss = { showSites = false },
        )
    }
}

@Composable
private fun TvHint(title: String, action: String, onAction: () -> Unit) {
    Column(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = TvText, fontSize = 18.sp)
        Spacer(Modifier.height(16.dp))
        Box(
            Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(Color.White)
                .clickable(onClick = onAction)
                .padding(horizontal = 28.dp, vertical = 10.dp),
        ) {
            Text(action, color = Color.Black, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun TvTopNav(
    homeFocus: FocusRequester,
    onLive: () -> Unit,
    onShortDrama: () -> Unit,
    onRecommend: () -> Unit,
    onHistory: () -> Unit,
    onFavorite: () -> Unit,
    onSearch: () -> Unit,
    onSettings: () -> Unit,
) {
    var clock by remember { mutableStateOf("") }
    LaunchedEffect(Unit) {
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            clock = fmt.format(Date())
            delay(20_000)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "Koreplay",
            color = TvAccent,
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            fontStyle = androidx.compose.ui.text.font.FontStyle.Italic,
        )
        Spacer(Modifier.width(28.dp))
        TvNavItem(Icons.Rounded.Home, "首页", selected = true, focus = homeFocus) {}
        TvNavItem(Icons.Rounded.LiveTv, "直播", onClick = onLive)
        TvNavItem(Icons.Rounded.Movie, "短剧", onClick = onShortDrama)
        TvNavItem(Icons.Rounded.Recommend, "推荐", onClick = onRecommend)
        TvNavItem(Icons.Rounded.History, "历史", onClick = onHistory)
        TvNavItem(Icons.Rounded.Favorite, "收藏", onClick = onFavorite)
        TvNavItem(Icons.Rounded.Search, "搜索", onClick = onSearch)
        TvNavItem(Icons.Rounded.Settings, "设置", onClick = onSettings)
        Spacer(Modifier.weight(1f))
        Text(clock, color = TvText, fontSize = 20.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun TvNavItem(
    icon: ImageVector,
    label: String,
    selected: Boolean = false,
    focus: FocusRequester? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .padding(end = 6.dp)
            .then(if (focus != null) Modifier.focusRequester(focus) else Modifier)
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = if (selected) Color.Black else TvSub,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            label,
            color = if (selected) Color.Black else TvSub,
            fontSize = 17.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun TvCategoryRow(
    state: HomeUiState,
    onSelectCategory: (String) -> Unit,
    onSourceClick: () -> Unit,
    onFolderBack: () -> Unit,
    onToggleFilters: () -> Unit,
) {
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(end = 24.dp),
    ) {
        item(key = "source") {
            Row(
                Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(TvPanel)
                    .clickable(onClick = onSourceClick)
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(12.dp).clip(RoundedCornerShape(999.dp)).background(TvGold))
                Spacer(Modifier.width(10.dp))
                Text(
                    "站源 | ${state.sourceName.ifBlank { "精选" }}",
                    color = TvText,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            }
        }
        if (state.canGoBack) {
            item(key = "back") {
                TvCapsule("← 返回", selected = false) { onFolderBack() }
            }
        }
        items(state.classes, key = { "cat:${it.id}" }) { category ->
            TvCapsule(
                label = category.name,
                selected = category.id == state.selectedTypeId,
            ) {
                if (category.id != state.selectedTypeId) onSelectCategory(category.id)
            }
        }
        if (state.filters.isNotEmpty()) {
            item(key = "filters") {
                TvCapsule("筛选", selected = state.showFilters) { onToggleFilters() }
            }
        }
    }
}

@Composable
private fun TvCapsule(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (selected) Color.White else TvChip)
            .clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 10.dp),
    ) {
        Text(
            label,
            color = if (selected) Color.Black else TvText,
            fontSize = 16.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
        )
    }
}

@Composable
private fun TvHomeBody(
    state: HomeUiState,
    onOpenDetail: (VodItem) -> Unit,
    onItemLongPress: (VodItem) -> Unit,
    onLoadMore: () -> Unit,
) {
    val heroItems = remember(state.recommend, state.items) {
        (state.recommend.ifEmpty { state.items }).take(3)
    }
    val featured = remember(state.recommend, state.items) {
        (state.recommend.ifEmpty { state.items }).take(18)
    }
    val rows = remember(state.items) { state.items.chunked(TV_COLUMNS) }
    val listState = rememberLazyListState()

    LaunchedEffect(listState, rows.size, state.hasMore, state.loadingMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1 }
            .distinctUntilChanged()
            .collect { last ->
                val total = listState.layoutInfo.totalItemsCount
                if (total > 0 && last >= total - 3) onLoadMore()
            }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
        contentPadding = PaddingValues(bottom = 36.dp),
    ) {
        if (heroItems.isNotEmpty()) {
            item(key = "hero") {
                Row(
                    Modifier.fillMaxWidth().height(300.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    TvHeroBanner(
                        item = heroItems[0],
                        big = true,
                        modifier = Modifier.weight(1.9f).fillMaxHeight(),
                        onClick = { onOpenDetail(heroItems[0]) },
                        onLongClick = { onItemLongPress(heroItems[0]) },
                    )
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        heroItems.getOrNull(1)?.let { item ->
                            TvHeroBanner(
                                item = item,
                                big = false,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                onClick = { onOpenDetail(item) },
                                onLongClick = { onItemLongPress(item) },
                            )
                        }
                        heroItems.getOrNull(2)?.let { item ->
                            TvHeroBanner(
                                item = item,
                                big = false,
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                onClick = { onOpenDetail(item) },
                                onLongClick = { onItemLongPress(item) },
                            )
                        }
                    }
                }
            }
        }
        if (featured.isNotEmpty()) {
            item(key = "featured-title") {
                Text("精选", color = TvText, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            item(key = "featured-row") {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    itemsIndexed(featured, key = { i, it -> "feat:$i:${it.id}" }) { _, item ->
                        TvPosterCard(
                            item = item,
                            modifier = Modifier.width(168.dp),
                            onClick = { onOpenDetail(item) },
                            onLongClick = { onItemLongPress(item) },
                        )
                    }
                }
            }
        }
        item(key = "all-title") {
            Text(
                state.classes.firstOrNull { it.id == state.selectedTypeId }?.name ?: "全部",
                color = TvText,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        itemsIndexed(rows, key = { i, _ -> "row:$i:${state.selectedTypeId}" }) { _, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                row.forEach { item ->
                    TvPosterCard(
                        item = item,
                        modifier = Modifier.weight(1f),
                        onClick = { onOpenDetail(item) },
                        onLongClick = { onItemLongPress(item) },
                    )
                }
                repeat(TV_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (state.loadingMore) {
            item(key = "loading-more") {
                Box(Modifier.fillMaxWidth().padding(12.dp), Alignment.Center) {
                    CircularProgressIndicator(color = TvAccent, modifier = Modifier.size(26.dp))
                }
            }
        }
    }
}

private fun VodItem.metaLine(): String = listOfNotNull(
    note.takeIf { it.isNotBlank() },
    yearText.takeIf { it.isNotBlank() } ?: year.takeIf { it > 0 }?.toString(),
    type.takeIf { it.isNotBlank() },
    area.takeIf { it.isNotBlank() },
).joinToString(" · ")

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvHeroBanner(
    item: VodItem,
    big: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Box(
        modifier
            .tvFocusHighlight(scale = 1.02f)
            .clip(RoundedCornerShape(16.dp))
            .background(TvPanel)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        AsyncImage(
            model = rememberTvPicModel(item.pic, if (big) 1100 else 720, if (big) 620 else 405),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.horizontalGradient(
                        listOf(Color.Black.copy(alpha = 0.72f), Color.Transparent),
                    ),
                ),
        )
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.55f)),
                    ),
                ),
        )
        Column(
            Modifier
                .align(Alignment.BottomStart)
                .padding(if (big) 28.dp else 18.dp),
        ) {
            if (big) {
                Text(
                    "▎今日推荐",
                    color = TvPink,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
            }
            Text(
                item.name,
                color = Color.White,
                fontSize = if (big) 34.sp else 21.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = item.metaLine()
            if (meta.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    meta,
                    color = TvGold,
                    fontSize = if (big) 16.sp else 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TvPosterCard(
    item: VodItem,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    Column(
        modifier
            .tvFocusHighlight()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.72f)
                .clip(RoundedCornerShape(12.dp))
                .background(TvPanel),
        ) {
            AsyncImage(
                model = rememberTvPicModel(item.pic, 340, 472),
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            val badge = item.note.ifBlank {
                item.yearText.ifBlank { if (item.year > 0) item.year.toString() else "" }
            }
            if (badge.isNotBlank()) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .fillMaxWidth()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color.Transparent, Color.Black.copy(alpha = 0.78f)),
                            ),
                        )
                        .padding(start = 10.dp, end = 10.dp, top = 18.dp, bottom = 8.dp),
                ) {
                    Text(
                        badge,
                        color = TvGold,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            item.name,
            color = TvText,
            fontSize = 16.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
