package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import java.util.Locale
import kotlin.math.min

/**
 * 仓库封面：https 图片用 Coil 3 [AsyncImage] 加载（使用上层默认 ImageLoader），
 * url 为空/非 https/加载失败时保留底层的确定性渐变 + 标题首字母兜底。
 *
 * - 不创建 ImageLoader；遵循上层 `SingletonImageLoader` 或 `setSingletonImageLoaderFactory` 的配置。
 * - 封面内的首字母是装饰元素（语义清空），调用方负责给点击区域或相邻标题提供无障碍文案。
 * - 默认 13dp 圆角，放进卡片时通常传 `shape = RectangleShape` 由卡片统一裁剪。
 *
 * @param url 封面地址；仅接受 `https://`，其余协议按无图处理。
 * @param title 用于兜底首字母与配色（建议传仓库名/项目名）。
 */
@Composable
fun CoverArt(
  url: String?,
  title: String,
  modifier: Modifier = Modifier,
  shape: Shape = RoundedCornerShape(13.dp),
  contentScale: ContentScale = ContentScale.Crop,
) {
  val palette = remember(title) { coverPalette(title) }
  val initial = remember(title) { coverInitial(title) }
  val httpsUrl =
    remember(url) {
      url?.trim()?.takeIf { it.startsWith("https://", ignoreCase = true) && it.length > 8 }
    }
  Box(
    modifier = modifier.clip(shape).background(Brush.linearGradient(palette)),
  ) {
    // 兜底层始终在图片下方：加载中与失败时都能看到确定的渐变 + 首字母。
    BoxWithConstraints(modifier = Modifier.matchParentSize(), contentAlignment = Alignment.Center) {
      val side = min(maxWidth.value, maxHeight.value).takeIf { it.isFinite() } ?: 160f
      Text(
        text = initial,
        color = Color.White.copy(alpha = 0.94f),
        fontSize = (side * 0.36f).coerceIn(16f, 56f).sp,
        lineHeight = (side * 0.42f).coerceIn(18f, 64f).sp,
        fontWeight = FontWeight.ExtraBold,
        textAlign = TextAlign.Center,
        modifier = Modifier.clearAndSetSemantics {},
      )
    }
    if (httpsUrl != null) {
      AsyncImage(
        model = httpsUrl,
        contentDescription = null,
        modifier = Modifier.matchParentSize(),
        contentScale = contentScale,
      )
    }
  }
}

private val CoverPalettes: List<List<Color>> =
  listOf(
    listOf(Color(0xFF4B6EF5), Color(0xFF7F53E8)),
    listOf(Color(0xFFFF7A59), Color(0xFFF43250)),
    listOf(Color(0xFF1E9BB8), Color(0xFF2E5BFF)),
    listOf(Color(0xFF221F3B), Color(0xFF6045DE)),
    listOf(Color(0xFFF2994A), Color(0xFFEB5757)),
    listOf(Color(0xFF27AE60), Color(0xFF1E9BB8)),
    listOf(Color(0xFF9B51E0), Color(0xFFF43250)),
    listOf(Color(0xFF2D9CDB), Color(0xFF56CCF2)),
  )

/** 根据标题稳定选择一组渐变色；同一标题每次结果一致。 */
internal fun coverPalette(title: String): List<Color> =
  CoverPalettes[(title.hashCode() and Int.MAX_VALUE) % CoverPalettes.size]

/** 取标题中第一个字母/数字（含中文）并转大写；空白标题兜底 "G"。 */
internal fun coverInitial(title: String): String {
  val trimmed = title.trim()
  if (trimmed.isEmpty()) return "G"
  var index = if (trimmed.startsWith("@")) 1 else 0
  while (index < trimmed.length) {
    val codePoint = trimmed.codePointAt(index)
    if (Character.isLetterOrDigit(codePoint)) {
      return String(Character.toChars(codePoint)).uppercase(Locale.ROOT)
    }
    index += Character.charCount(codePoint)
  }
  val first = trimmed.codePointAt(0)
  return String(Character.toChars(first)).uppercase(Locale.ROOT)
}
