package com.gitnote.app.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val GitNoteColorScheme =
  lightColorScheme(
    primary = GitNoteRed,
    onPrimary = Color.White,
    primaryContainer = GitNoteRose,
    onPrimaryContainer = GitNoteInk,
    secondary = GitNoteIndigo,
    onSecondary = Color.White,
    background = GitNoteSurface,
    onBackground = GitNoteInk,
    surface = GitNoteSurface,
    onSurface = GitNoteInk,
    surfaceVariant = GitNoteSoft,
    onSurfaceVariant = GitNoteInk,
    outline = GitNoteMuted,
    outlineVariant = GitNoteLine,
  )

/**
 * 当前设计稿只有浅色版本，应用壳先固定浅色主题。
 */
@Composable
fun GitNoteTheme(content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = GitNoteColorScheme, typography = Typography, content = content)
}
