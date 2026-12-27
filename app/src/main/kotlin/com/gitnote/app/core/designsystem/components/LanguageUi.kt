package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.core.designsystem.theme.GitNoteMeta
import java.util.Locale

/**
 * 语言色点配色，沿用 V2 prototype 的 `colors` 映射并补充常见 GitHub 语言。
 * 未知或空语言返回中性灰。
 */
private val LanguageColors: Map<String, Color> =
  mapOf(
    "kotlin" to Color(0xFF9855EC),
    "swift" to Color(0xFFF46A41),
    "rust" to Color(0xFFC88765),
    "go" to Color(0xFF13AAC1),
    "typescript" to Color(0xFF397EDD),
    "python" to Color(0xFF3275B8),
    "dart" to Color(0xFF1BB8A5),
    "java" to Color(0xFFB07219),
    "javascript" to Color(0xFFF1E05A),
    "c" to Color(0xFF555555),
    "c++" to Color(0xFFF34B7D),
    "cpp" to Color(0xFFF34B7D),
    "c#" to Color(0xFF178600),
    "ruby" to Color(0xFF701516),
    "php" to Color(0xFF4F5D95),
    "shell" to Color(0xFF89E051),
    "html" to Color(0xFFE34C26),
    "css" to Color(0xFF563D7C),
    "vue" to Color(0xFF41B883),
    "svelte" to Color(0xFFFF3E00),
    "scala" to Color(0xFFC22D40),
    "elixir" to Color(0xFF6E4A7E),
    "haskell" to Color(0xFF5E5086),
    "lua" to Color(0xFF000080),
    "zig" to Color(0xFFEC915C),
    "nix" to Color(0xFF7E7EFF),
    "objective-c" to Color(0xFF438EFF),
    "jupyter notebook" to Color(0xFFDA5B0B),
  )

private val DefaultLanguageColor = Color(0xFF8B8D98)

/** 语言对应的色点颜色（未知语言为中性灰）。 */
fun languageColor(language: String?): Color {
  val key = language?.trim()?.lowercase(Locale.ROOT) ?: return DefaultLanguageColor
  return LanguageColors[key] ?: DefaultLanguageColor
}

/** 7dp 语言色点。 */
@Composable
fun LanguageDot(
  language: String?,
  modifier: Modifier = Modifier,
  size: Dp = 7.dp,
) {
  Box(modifier = modifier.size(size).clip(CircleShape).background(languageColor(language)))
}

/** 语言色点 + 语言名（语言为空时不渲染）。 */
@Composable
fun LanguageLabel(
  language: String?,
  modifier: Modifier = Modifier,
  style: TextStyle = TextStyle(color = GitNoteMeta, fontSize = 11.5.sp, lineHeight = 16.sp),
  dotSize: Dp = 7.dp,
  maxLines: Int = 1,
) {
  if (language.isNullOrBlank()) return
  Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
    LanguageDot(language = language, size = dotSize)
    Spacer(Modifier.width(4.dp))
    Text(text = language, style = style, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
  }
}
