package com.gitnote.app.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val GitNoteColorScheme =
  lightColorScheme(
    primary = GitNoteRed,
    onPrimary = GitNoteOnRed,
    primaryContainer = GitNoteRose,
    onPrimaryContainer = GitNoteInk,
    inversePrimary = Color(0xFFFFB2BC),
    secondary = GitNoteIndigo,
    onSecondary = Color.White,
    secondaryContainer = GitNoteIndigoSoft,
    onSecondaryContainer = GitNoteIndigoDeep,
    tertiary = GitNoteIndigo,
    onTertiary = Color.White,
    tertiaryContainer = GitNoteIndigoSoft,
    onTertiaryContainer = GitNoteIndigoDeep,
    background = GitNoteSurface,
    onBackground = GitNoteInk,
    surface = GitNoteSurface,
    onSurface = GitNoteInk,
    surfaceVariant = GitNoteSoft,
    onSurfaceVariant = GitNoteMuted,
    surfaceTint = GitNoteSurface,
    inverseSurface = GitNoteInk,
    inverseOnSurface = GitNoteSoft,
    error = GitNoteRed,
    onError = Color.White,
    errorContainer = GitNoteRose,
    onErrorContainer = GitNoteInk,
    outline = GitNoteMuted,
    outlineVariant = GitNoteLine,
    scrim = GitNoteScrim,
    surfaceBright = GitNoteSurface,
    surfaceContainerLowest = GitNoteSurface,
    surfaceContainerLow = Color(0xFFFAFAFC),
    surfaceContainer = GitNoteSurface,
    surfaceContainerHigh = GitNoteSoft,
    surfaceContainerHighest = Color(0xFFEDEEF2),
    surfaceDim = Color(0xFFE8E9EE),
  )

/**
 * 当前设计稿只有浅色版本，应用壳先固定浅色主题。
 * 保留原有 `GitNoteTheme(content)` 签名。
 */
@Composable
fun GitNoteTheme(content: @Composable () -> Unit) {
  MaterialTheme(colorScheme = GitNoteColorScheme, typography = Typography, content = content)
}
