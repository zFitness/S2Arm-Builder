package com.nx.android.feature.library

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.appstate.BuildToPlayCoordinator
import com.nx.android.core.ui.PreviewSurface
import com.nx.android.core.ui.components.StatusDot
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.CardState
import com.nx.android.domain.LibraryCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 卡片墙（library-emulator-ui）：模拟器式网格——图标 / 标题 / 状态徽章 / 最近构建时间，
 * 构建中卡片带阶段 / 进度 / 取消，点卡片直接玩（可玩态主操作，无中间确认页）。
 *
 * 替换的是上游的横向瓦片行 + 左下详情（HeroRow / HeroDetails）：五态与数据来自设备联合推导
 *（LibraryBoard），这一层只管画。详情页的进阶操作（构建日志 / 重新就位 / 手动装）保留在
 * 详情面板，从卡片的 ⓘ 进。
 */

/** 状态徽章的颜色：可玩 / 已安装是绿的，构建中是黄的，已就位是品牌橙，失败是红的，未构建是灰的 */
internal fun cardStateColor(s: CardState): Color = when (s) {
    CardState.NOT_BUILT -> NxPalette.Unbuilt
    CardState.BUILDING -> NxPalette.Building
    CardState.PLACED -> NxPalette.Brand
    CardState.INSTALLED -> NxPalette.Ready
    CardState.PLAYABLE -> NxPalette.Ready
    CardState.FAILED -> NxPalette.Danger
}

@Composable
internal fun cardStateLabel(s: CardState): String = when (s) {
    CardState.NOT_BUILT -> stringResource(R.string.card_state_not_built)
    CardState.BUILDING -> stringResource(R.string.card_state_building)
    CardState.PLACED -> stringResource(R.string.card_state_placed)
    CardState.INSTALLED -> stringResource(R.string.card_state_installed)
    CardState.PLAYABLE -> stringResource(R.string.card_state_playable)
    CardState.FAILED -> stringResource(R.string.card_state_failed)
}

/** 卡片主操作的文案（手柄提示条上确认键那一项）：与点卡片的动作一致 */
@Composable
internal fun cardActionLabel(card: LibraryCard): String = when (card.state) {
    CardState.PLAYABLE, CardState.INSTALLED -> stringResource(R.string.lib_play)
    CardState.PLACED -> stringResource(R.string.lib_install_apk)
    CardState.BUILDING -> stringResource(R.string.lib_view_builds)
    CardState.FAILED -> stringResource(R.string.autoinstall_retry)
    CardState.NOT_BUILT -> stringResource(R.string.common_build)
}

/** 卡片图标：全异步（IO 线程），已装走系统、未装从产物解；拿不到就是 null（占位图顶上） */
@Composable
internal fun rememberCardIcon(
    card: LibraryCard,
    iconLoader: (LibraryCard, Int) -> Bitmap?,
): State<ImageBitmap?> = produceState<ImageBitmap?>(initialValue = null, card.key, card.state) {
    value = withContext(Dispatchers.IO) {
        runCatching { iconLoader(card, 192)?.asImageBitmap() }.getOrNull()
    }
}

/**
 * 卡片墙：网格卡片，选中项跟随（手柄导航与触屏点按共用一份选中态）。
 *
 * [liveStage] / [liveProgress] 是构建中卡片的实时数据（PortState 直读，与构建页日志同源）；
 * [chainOf] 是自动安装链的状态（③ 的内存态，显示增强：已就位卡上那行「安装中 / 失败原因」）。
 */
@Composable
internal fun CardWall(
    cards: List<LibraryCard>,
    selectedIndex: Int,
    columns: Int,
    liveStage: String,
    liveProgress: Float,
    iconLoader: (LibraryCard, Int) -> Bitmap?,
    chainOf: (LibraryCard) -> BuildToPlayCoordinator.Ui?,
    onSelect: (Int) -> Unit,
    onAction: (LibraryCard) -> Unit,
    onCancelBuild: (LibraryCard) -> Unit,
    onDetails: (LibraryCard) -> Unit,
    onViewLog: (LibraryCard) -> Unit,
    modifier: Modifier = Modifier,
) {
    val state = rememberLazyGridState()
    // 选中项移到边缘之前网格先滚动，选中的前后都留在视野里
    LaunchedEffect(selectedIndex) {
        if (cards.isNotEmpty()) state.animateScrollToItem((selectedIndex - 1).coerceIn(0, cards.size - 1))
    }
    LazyVerticalGrid(
        columns = GridCells.Fixed(columns),
        state = state,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        // 底部留一截：按键提示与助手入口浮在右下角，别盖住最后一排卡
        contentPadding = PaddingValues(bottom = 96.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        itemsIndexed(cards, key = { _, c -> c.key }) { index, card ->
            GameCard(
                card = card,
                selected = index == selectedIndex,
                liveStage = if (card.state == CardState.BUILDING) liveStage else "",
                liveProgress = if (card.state == CardState.BUILDING) liveProgress else 0f,
                iconLoader = iconLoader,
                chain = chainOf(card),
                onClick = { onSelect(index); onAction(card) },
                onCancelBuild = { onCancelBuild(card) },
                onDetails = { onDetails(card) },
                onViewLog = { onViewLog(card) },
            )
        }
    }
}

/** 一张游戏卡：图标 / 标题 / 状态徽章 / 时间行 + 状态区（构建中 / 失败 / 已就位的链状态） */
@Composable
private fun GameCard(
    card: LibraryCard,
    selected: Boolean,
    liveStage: String,
    liveProgress: Float,
    iconLoader: (LibraryCard, Int) -> Bitmap?,
    chain: BuildToPlayCoordinator.Ui?,
    onClick: () -> Unit,
    onCancelBuild: () -> Unit,
    onDetails: () -> Unit,
    onViewLog: () -> Unit,
) {
    val shape = RoundedCornerShape(16.dp)
    val actionLabel = cardActionLabel(card)
    val stateLabel = cardStateLabel(card.state)
    Column(
        modifier = Modifier
            .clip(shape)
            .background(androidx.compose.ui.graphics.Brush.linearGradient(coverColors(card.name)))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Color.White else NxPalette.Unbuilt.copy(alpha = 0.35f),
                shape,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = "${card.name}, $stateLabel, $actionLabel" }
            .padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardIcon(card, iconLoader)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    card.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                StateBadge(card.state)
            }
            // 详情入口：进阶操作（构建日志 / 重新就位 / 手动装）在详情面板；仅装机而来的卡没有上游卡，没有详情
            if (card.entry != null) {
                Box(
                    Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onDetails).padding(6.dp),
                ) {
                    Icon(
                        Icons.Filled.Info, stringResource(R.string.ui_nav_details),
                        Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        // 时间行：最近构建时间；没有构建记录的（仅装机而来的卡）显示装机时间
        val timeText = cardTimeText(card)
        if (timeText.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Text(
                timeText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        when (card.state) {
            CardState.BUILDING -> {
                Spacer(Modifier.height(8.dp))
                if (liveStage.isNotEmpty()) {
                    Text(
                        liveStage,
                        style = MaterialTheme.typography.bodySmall,
                        color = NxPalette.Building,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                }
                LinearProgressIndicator(
                    progress = { liveProgress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(50)),
                    color = NxPalette.Building,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onCancelBuild) {
                        Text(stringResource(R.string.common_cancel), color = NxPalette.Danger, fontSize = 13.sp)
                    }
                }
            }
            CardState.FAILED -> {
                card.build?.reason?.takeIf { it.isNotEmpty() }?.let { reason ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        reason,
                        style = MaterialTheme.typography.bodySmall,
                        color = NxPalette.Danger,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onClick) {
                        Text(stringResource(R.string.autoinstall_retry), fontSize = 13.sp)
                    }
                    TextButton(onClick = onViewLog) {
                        Text(stringResource(R.string.common_log), fontSize = 13.sp)
                    }
                }
            }
            CardState.PLACED -> {
                // 自动安装链（③）：装上之前与失败原因在这一行；失败的手动入口就是点卡片（安装引导）
                when (chain) {
                    is BuildToPlayCoordinator.Ui.Installing -> ChainLine(
                        stringResource(R.string.autoinstall_installing), NxPalette.Building)
                    is BuildToPlayCoordinator.Ui.AwaitingUser -> ChainLine(
                        stringResource(R.string.autoinstall_awaiting, chain.reason), NxPalette.Building)
                    is BuildToPlayCoordinator.Ui.Failed -> ChainLine(
                        stringResource(R.string.autoinstall_failed, chain.reason), NxPalette.Danger)
                    else -> Unit
                }
            }
            else -> Unit
        }
    }
}

/** 卡上的图标：56dp 圆角块；读不到就是名字首字母的占位（与上游瓦片同一套占位语言） */
@Composable
private fun CardIcon(card: LibraryCard, iconLoader: (LibraryCard, Int) -> Bitmap?) {
    val icon by rememberCardIcon(card, iconLoader)
    Box(
        Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black.copy(alpha = 0.25f)),
        contentAlignment = Alignment.Center,
    ) {
        val bitmap = icon
        if (bitmap != null) {
            Image(
                bitmap, card.name,
                Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
                contentScale = ContentScale.Crop,
            )
        } else {
            Text(
                card.name.take(1).ifEmpty { "?" },
                fontSize = 24.sp, fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = 0.85f),
            )
        }
    }
}

/** 状态徽章：状态点 + 状态名（五态 + 失败） */
@Composable
private fun StateBadge(state: CardState) {
    val color = cardStateColor(state)
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.16f)) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            StatusDot(color, 6.dp)
            Text(cardStateLabel(state), fontSize = 11.sp, color = color, maxLines = 1)
        }
    }
}

/** 已就位卡上的链状态行（安装中 / 等确认 / 失败原因） */
@Composable
private fun ChainLine(text: String, color: Color) {
    Spacer(Modifier.height(6.dp))
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = color,
        maxLines = 2, overflow = TextOverflow.Ellipsis,
    )
}

/** 卡片的时间行：最近构建时间优先；仅装机而来的卡（没有构建记录）显示装机时间 */
@Composable
private fun cardTimeText(card: LibraryCard): String {
    val format = remember { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()) }
    return when {
        card.lastBuildAt > 0 -> stringResource(R.string.card_built_at, format.format(Date(card.lastBuildAt)))
        card.installed != null && card.installed.lastUpdateTime > 0 ->
            stringResource(R.string.card_installed_at, format.format(Date(card.installed.lastUpdateTime)))
        else -> ""
    }
}

/** 预览：五态 + 失败各一张的卡片墙 */
@Preview(name = "Card wall, six states", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
private fun CardWallPreview() {
    PreviewSurface {
        CardWall(
            cards = previewCards,
            selectedIndex = 1,
            columns = 4,
            liveStage = "安卓出包",
            liveProgress = 0.42f,
            iconLoader = { _, _ -> null },
            chainOf = { null },
            onSelect = {},
            onAction = {},
            onCancelBuild = {},
            onDetails = {},
            onViewLog = {},
        )
    }
}

/** 预览：空库（一张卡都没有）时卡片墙什么都不画——空态引导在 LibraryContent 那一层 */
@Preview(name = "Card, single states", widthDp = 420, heightDp = 400, showBackground = true)
@Composable
private fun GameCardPreview() {
    PreviewSurface {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            GameCard(
                card = previewCards[0], selected = true, liveStage = "", liveProgress = 0f,
                iconLoader = { _, _ -> null }, chain = null,
                onClick = {}, onCancelBuild = {}, onDetails = {}, onViewLog = {},
            )
            GameCard(
                card = previewCards[1], selected = false, liveStage = "安卓出包", liveProgress = 0.42f,
                iconLoader = { _, _ -> null }, chain = null,
                onClick = {}, onCancelBuild = {}, onDetails = {}, onViewLog = {},
            )
        }
    }
}
