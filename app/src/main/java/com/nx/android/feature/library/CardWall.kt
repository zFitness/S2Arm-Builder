package com.nx.android.feature.library

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.core.ui.theme.NxPalette
import androidx.compose.ui.res.stringResource
import com.nx.android.R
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
