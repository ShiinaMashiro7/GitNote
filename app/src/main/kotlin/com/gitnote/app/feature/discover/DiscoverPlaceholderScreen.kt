package com.gitnote.app.feature.discover

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteSurface

/**
 * “以游客身份开始”后的最小落点。
 * 发现页的真实分类、双列流与缓存将在后续阶段替换这里。
 */
@Composable
fun DiscoverPlaceholderScreen(modifier: Modifier = Modifier) {
  Column(
    modifier =
      modifier
        .fillMaxSize()
        .background(GitNoteSurface)
        .windowInsetsPadding(WindowInsets.safeDrawing)
        .padding(25.dp),
  ) {
    Text(
      text = stringResource(R.string.discover_title),
      color = GitNoteInk,
      fontSize = 28.sp,
      fontWeight = FontWeight.ExtraBold,
    )
    Spacer(Modifier.height(12.dp))
    Text(
      text = stringResource(R.string.discover_placeholder),
      color = GitNoteMuted,
      fontSize = 15.sp,
      lineHeight = 23.sp,
    )
  }
}
