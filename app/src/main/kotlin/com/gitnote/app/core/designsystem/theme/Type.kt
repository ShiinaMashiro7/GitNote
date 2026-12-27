package com.gitnote.app.core.designsystem.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * Material3 字体刻度，覆盖 V2 的标题、正文、标签与按钮场景。
 * 这里只描述字形；颜色由 LocalContentColor 或 [GitNoteTextStyles] 显式指定。
 */
val Typography =
  Typography(
    displayLarge =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 32.sp,
        lineHeight = 40.sp,
        letterSpacing = (-0.8).sp,
      ),
    displayMedium =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.6).sp,
      ),
    displaySmall =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.ExtraBold,
        fontSize = 27.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.45).sp,
      ),
    headlineLarge =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 25.sp,
        lineHeight = 33.sp,
        letterSpacing = (-0.65).sp,
      ),
    headlineMedium =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 23.sp,
        lineHeight = 31.sp,
        letterSpacing = (-0.45).sp,
      ),
    headlineSmall =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 19.sp,
        lineHeight = 27.sp,
        letterSpacing = (-0.3).sp,
      ),
    titleLarge =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        letterSpacing = (-0.3).sp,
      ),
    titleMedium =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 21.sp,
        letterSpacing = (-0.35).sp,
      ),
    titleSmall =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 21.sp,
      ),
    bodyLarge =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp,
      ),
    bodyMedium =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 24.sp,
      ),
    bodySmall =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 13.sp,
        lineHeight = 21.sp,
      ),
    labelLarge =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp,
        lineHeight = 20.sp,
      ),
    labelMedium =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
      ),
    labelSmall =
      TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 11.5.sp,
        lineHeight = 16.sp,
      ),
  )

/**
 * V2 常用语义文本样式（含颜色），供设计系统组件与功能页直接复用。
 * 与 [Typography] 不同，这里的每个样式都带明确的文字颜色。
 */
object GitNoteTextStyles {
  /** 页面主标题（V2 h1：23sp / 700 / -0.45）。 */
  val ScreenTitle =
    TextStyle(
      color = GitNoteInk,
      fontSize = 23.sp,
      lineHeight = 31.sp,
      fontWeight = FontWeight.Bold,
      letterSpacing = (-0.45).sp,
    )

  /** 空态标题（V2 h2：19sp / 700 / -0.3）。 */
  val EmptyTitle =
    TextStyle(
      color = GitNoteInk,
      fontSize = 19.sp,
      lineHeight = 27.sp,
      fontWeight = FontWeight.Bold,
      letterSpacing = (-0.3).sp,
    )

  /** 仓库卡片标题（V2 .copy strong：16sp / 700 / -0.4）。 */
  val CardTitle =
    TextStyle(
      color = GitNoteInk,
      fontSize = 16.sp,
      lineHeight = 20.sp,
      fontWeight = FontWeight.Bold,
      letterSpacing = (-0.4).sp,
    )

  /** 仓库卡片描述（V2 .copy span：13sp / 500 / 1.48）。 */
  val CardDescription =
    TextStyle(
      color = GitNoteSubtle,
      fontSize = 13.sp,
      lineHeight = 19.sp,
      fontWeight = FontWeight.Medium,
    )

  /** 卡片 meta 行（Star 数、语言名）。 */
  val Meta =
    TextStyle(
      color = GitNoteMeta,
      fontSize = 11.5.sp,
      lineHeight = 16.sp,
      fontWeight = FontWeight.Normal,
    )

  /** 卡片作者 @handle。 */
  val Author =
    TextStyle(
      color = GitNoteAuthor,
      fontSize = 12.sp,
      lineHeight = 16.sp,
      fontWeight = FontWeight.Medium,
    )

  /** 按钮文案。 */
  val Button =
    TextStyle(
      color = GitNoteOnRed,
      fontSize = 15.sp,
      lineHeight = 20.sp,
      fontWeight = FontWeight.SemiBold,
    )

  /** 正文（14sp / 24sp，V2 .story p）。 */
  val Body =
    TextStyle(
      color = GitNoteBody,
      fontSize = 14.sp,
      lineHeight = 24.sp,
    )

  /** Markdown 正文。 */
  val MarkdownBody = Body

  /** Markdown 代码块/行内等宽风格。 */
  val MarkdownCode =
    TextStyle(
      color = GitNoteCodeText,
      fontFamily = FontFamily.Monospace,
      fontSize = 12.5.sp,
      lineHeight = 19.sp,
    )

  /** Markdown 分隔线/表格等辅助文字。 */
  val Caption =
    TextStyle(
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
    )
}
