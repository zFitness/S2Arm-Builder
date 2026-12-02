package com.nx.android.feature.library

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.core.ui.PreviewSurface
import com.nx.android.core.ui.components.rememberGameIcon
import com.nx.android.core.ui.theme.NxPalette

/**
 * 选中卡片的全屏呈现：有封面文件的（已就位产物里的 icon.jpg）用实图磨砂，其余用名字的渐变与
 * 首字母水印。
 *
 * library-emulator-ui：上游这层读的是列表卡（GameEntry）的包图标；卡片墙的图标来源换成
 * PackageManager / 产物（不是单一文件路径），背景只认「有文件封面就用、没有就渐变」。
 */
@Composable
internal fun HeroBackground(name: String?, iconPath: String?, modifier: Modifier = Modifier) {
    if (name == null) return
    val icon by rememberGameIcon(iconPath, 1280)

    Box(modifier.fillMaxSize()) {
        val bitmap = icon
        if (bitmap != null) {
            // 磨砂玻璃：小图标拉满全屏（放大裁掉模糊暗角）+ 高斯模糊，压暗层保持文字可读
            Image(
                bitmap, null,
                Modifier.fillMaxSize().scale(1.15f).blur(32.dp, BlurredEdgeTreatment.Unbounded),
                contentScale = ContentScale.Crop, alpha = 0.6f,
            )
        } else {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.linearGradient(coverColors(name).map { it.copy(alpha = 0.45f) })
                )
            )
            Text(
                name.take(1).ifEmpty { "?" },
                fontSize = 180.sp, fontWeight = FontWeight.Bold,
                color = Color.White.copy(alpha = 0.10f),
                modifier = Modifier.align(Alignment.Center),
            )
        }
        // 压暗：文字要保持可读
        Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(0f to Color(0xEE0E0E0F), 0.65f to Color(0x220E0E0F))))
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.55f to Color.Transparent, 1f to NxPalette.Background)))
    }
}

/** 预览：选中卡片铺满全屏的背景（渐变 + 首字母水印） */
@Preview(name = "Background, the selected card", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
private fun HeroBackgroundPreview() {
    PreviewSurface {
        HeroBackground("Hades II", null)
    }
}
