package com.gitnote.app.core.designsystem.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteIconFaint
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteStaleBackground
import com.gitnote.app.core.designsystem.theme.GitNoteStaleText
import com.gitnote.app.core.designsystem.theme.GitNoteWarnBackground
import com.gitnote.app.core.designsystem.theme.GitNoteWarnText

/** 居中的加载态：珊瑚红 26dp 进度圈 + “加载中…”。 */
@Composable
fun LoadingState(modifier: Modifier = Modifier) {
  val label = stringResource(R.string.gn_state_loading)
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 48.dp)
        .semantics(mergeDescendants = true) {},
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(26.dp),
      color = GitNoteRed,
      strokeWidth = 2.5.dp,
    )
    Spacer(Modifier.height(12.dp))
    Text(text = label, color = GitNoteMuted, fontSize = 13.sp, lineHeight = 19.sp)
  }
}

/**
 * 空态：可选图标、标题、说明与一个浅珊瑚底的操作按钮。
 * 文案由调用方传入，操作按钮文案/回调成对提供才显示。
 */
@Composable
fun EmptyState(
  title: String,
  message: String,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
) {
  Column(
    modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 56.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = GitNoteIconFaint,
        modifier = Modifier.size(40.dp),
      )
      Spacer(Modifier.height(14.dp))
    }
    Text(
      text = title,
      color = GitNoteInk,
      fontSize = 19.sp,
      lineHeight = 27.sp,
      fontWeight = FontWeight.Bold,
      letterSpacing = (-0.3).sp,
      textAlign = TextAlign.Center,
    )
    if (message.isNotBlank()) {
      Spacer(Modifier.height(8.dp))
      Text(
        text = message,
        color = GitNoteMuted,
        fontSize = 13.sp,
        lineHeight = 22.sp,
        textAlign = TextAlign.Center,
      )
    }
    if (actionLabel != null && onAction != null) {
      Spacer(Modifier.height(16.dp))
      RoseActionButton(text = actionLabel, onClick = onAction)
    }
  }
}

/** 错误态：默认标题“加载失败” + 调用方提供的 message 与可选重试按钮。 */
@Composable
fun ErrorState(
  message: String,
  onRetry: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier = modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    Icon(
      imageVector = GitNoteIcons.Refresh,
      contentDescription = null,
      tint = GitNoteIconFaint,
      modifier = Modifier.size(36.dp),
    )
    Spacer(Modifier.height(12.dp))
    Text(
      text = stringResource(R.string.gn_error_title),
      color = GitNoteInk,
      fontSize = 17.sp,
      lineHeight = 24.sp,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
    )
    if (message.isNotBlank()) {
      Spacer(Modifier.height(6.dp))
      Text(
        text = message,
        color = GitNoteMuted,
        fontSize = 13.sp,
        lineHeight = 21.sp,
        textAlign = TextAlign.Center,
      )
    }
    if (onRetry != null) {
      Spacer(Modifier.height(16.dp))
      RoseActionButton(
        text = stringResource(R.string.gn_action_retry),
        onClick = onRetry,
        icon = GitNoteIcons.Refresh,
      )
    }
  }
}

/** 离线提示条（V2 `.off`）：浅琥珀底 + 离线图标 + 文案；可选尾部操作（如“重试”）。 */
@Composable
fun OfflineBanner(
  modifier: Modifier = Modifier,
  text: String? = null,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
) {
  StatusBanner(
    modifier = modifier,
    icon = GitNoteIcons.Offline,
    container = GitNoteWarnBackground,
    content = GitNoteWarnText,
    text = text ?: stringResource(R.string.gn_state_offline),
    actionLabel = actionLabel,
    onAction = onAction,
  )
}

/** 过期内容提示条：浅紫底 + 时钟图标 + 文案，表示当前展示的可能是缓存；可选尾部操作（如“重试”）。 */
@Composable
fun StaleBanner(
  modifier: Modifier = Modifier,
  text: String? = null,
  actionLabel: String? = null,
  onAction: (() -> Unit)? = null,
) {
  StatusBanner(
    modifier = modifier,
    icon = GitNoteIcons.Clock,
    container = GitNoteStaleBackground,
    content = GitNoteStaleText,
    text = text ?: stringResource(R.string.gn_state_stale),
    actionLabel = actionLabel,
    onAction = onAction,
  )
}

/** 离线/过期两类提示条共用的布局；操作区仅在文案与回调成对提供时出现。 */
@Composable
private fun StatusBanner(
  icon: ImageVector,
  container: Color,
  content: Color,
  text: String,
  actionLabel: String?,
  onAction: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .background(container)
        .padding(horizontal = 12.dp, vertical = 6.dp)
        .semantics(mergeDescendants = true) {},
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = content,
      modifier = Modifier.size(14.dp),
    )
    Spacer(Modifier.width(5.dp))
    Text(
      text = text,
      color = content,
      fontSize = 12.sp,
      lineHeight = 17.sp,
      textAlign = TextAlign.Center,
      modifier = Modifier.weight(1f, fill = false),
    )
    if (actionLabel != null && onAction != null) {
      Spacer(Modifier.width(4.dp))
      Text(
        text = actionLabel,
        color = content,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.SemiBold,
        modifier =
          Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onAction)
            .padding(horizontal = 8.dp, vertical = 4.dp),
      )
    }
  }
}

@Composable
private fun RoseActionButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  icon: ImageVector? = null,
) {
  val shape = RoundedCornerShape(23.dp)
  Row(
    modifier =
      modifier
        .heightIn(min = 40.dp)
        .clip(shape)
        .background(GitNoteRose)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 22.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    if (icon != null) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = GitNoteRed,
        modifier = Modifier.size(15.dp),
      )
      Spacer(Modifier.width(5.dp))
    }
    Text(
      text = text,
      color = GitNoteRed,
      fontSize = 13.sp,
      lineHeight = 18.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}
