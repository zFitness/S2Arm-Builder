package com.nx.android.feature.library

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.appstate.BuildToPlayCoordinator
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.CardState
import com.nx.android.domain.LibraryCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 状态徽章的颜色：已交付 / 已构建是绿的（起局即达），构建中是黄的，失败是红的，未构建是灰的 */
internal fun cardStateColor(s: CardState): Color = when (s) {
    CardState.NOT_BUILT -> NxPalette.Unbuilt
    CardState.BUILDING -> NxPalette.Building
    CardState.BUILT -> NxPalette.Brand
    CardState.DELIVERED -> NxPalette.Ready
    CardState.FAILED -> NxPalette.Danger
}

@Composable
internal fun cardStateLabel(s: CardState): String = when (s) {
    CardState.NOT_BUILT -> stringResource(R.string.card_state_not_built)
    CardState.BUILDING -> stringResource(R.string.card_state_building)
    CardState.BUILT -> stringResource(R.string.card_state_built)
    CardState.DELIVERED -> stringResource(R.string.card_state_delivered)
    CardState.FAILED -> stringResource(R.string.card_state_failed)
}

/** 卡片图标：全异步（IO 线程），已装走系统、未装从产物解；拿不到就是 null（占位图顶上） */
@Composable
internal fun rememberCardIcon(
    card: LibraryCard,
    iconLoader: (LibraryCard, Int) -> Bitmap?,
    iconEpoch: Int = 0,
): State<ImageBitmap?> = produceState<ImageBitmap?>(initialValue = null, card.key, card.state, iconEpoch) {
    value = withContext(Dispatchers.IO) {
        runCatching { iconLoader(card, 192)?.asImageBitmap() }.getOrNull()
    }
}

/**
 * 图标：56dp 圆角块，定尺寸（用户拍板的统一尺寸口径）；读不到就是名字首字母的占位（与上游
 * 瓦片同一套占位语言）。构建页的行与游戏库页的行都用它。[iconEpoch] 变了重读（后台取到
 * 图标逐款刷新——on-device-builder-source-scan 定案 3）。
 */
@Composable
internal fun CardIcon(card: LibraryCard, iconLoader: (LibraryCard, Int) -> Bitmap?, iconEpoch: Int = 0) {
    val icon by rememberCardIcon(card, iconLoader, iconEpoch)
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

/**
 * 构建页的一行（等高、内容两行封顶，on-device-builder-source-scan 定案 1 的统一尺寸）：图标 56dp
 * 定尺寸，名称单行省略；第二行按态给——构建中 = 阶段文案、失败 = 原因、已交付 = 自动链状态；
 * 右侧状态 chip 与**至多一个主按钮**（取消 / 重试 / 玩——日志 / 更新 / 详情一律进详情页）。
 * 行底常驻进度槽（不构建时留空，行高不跳变）。点行 = 该游戏的构建详情（历次记录在里面）。
 */
@Composable
internal fun GameRow(
    card: LibraryCard,
    liveStage: String,
    liveProgress: Float,
    iconLoader: (LibraryCard, Int) -> Bitmap?,
    iconEpoch: Int = 0,
    chain: BuildToPlayCoordinator.Ui? = null,
    stale: Boolean = false,
    onClick: () -> Unit,
    onAction: () -> Unit,
    onPlay: () -> Unit,
    onCancelBuild: () -> Unit,
) {
    val stateLabel = cardStateLabel(card.state)
    Column(
        Modifier.fillMaxWidth().heightIn(min = 84.dp).clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            CardIcon(card, iconLoader, iconEpoch)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(card.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                // 第二行（内容两行封顶）：构建中 = 阶段文案；失败 = 原因；已交付 = 自动链状态；其余空
                val line = when (card.state) {
                    CardState.BUILDING -> liveStage
                    CardState.FAILED -> card.build?.reason.orEmpty()
                    CardState.DELIVERED -> when (chain) {
                        is BuildToPlayCoordinator.Ui.AwaitingUser -> chain.reason
                        is BuildToPlayCoordinator.Ui.Failed -> chain.reason
                        else -> ""
                    }
                    else -> ""
                }
                Text(line, style = MaterialTheme.typography.bodySmall,
                    color = when (card.state) {
                        CardState.BUILDING -> NxPalette.Building
                        CardState.FAILED -> NxPalette.Danger
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(stateLabel, style = MaterialTheme.typography.labelMedium,
                color = cardStateColor(card.state))
            // 至多一个主按钮（定案 1）：构建中 = 取消；失败 = 重试；已交付 = 玩；其余无
            when (card.state) {
                CardState.FAILED -> TextButton(onClick = onAction) {
                    Text(stringResource(R.string.autoinstall_retry), fontSize = 13.sp)
                }
                CardState.BUILDING -> TextButton(onClick = onCancelBuild) {
                    Text(stringResource(R.string.common_cancel), color = NxPalette.Danger, fontSize = 13.sp)
                }
                CardState.DELIVERED -> TextButton(onClick = onPlay) {
                    Text(stringResource(R.string.lib_play), fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                else -> Unit
            }
        }
        // 常驻进度槽（行高不跳变）：构建中显示实时进度，其余留空
        Spacer(Modifier.height(4.dp))
        if (card.state == CardState.BUILDING) {
            LinearProgressIndicator(
                progress = { liveProgress },
                modifier = Modifier.fillMaxWidth().height(2.dp).clip(RoundedCornerShape(50)),
                color = NxPalette.Building,
            )
        } else {
            Spacer(Modifier.height(2.dp))
        }
    }
}
