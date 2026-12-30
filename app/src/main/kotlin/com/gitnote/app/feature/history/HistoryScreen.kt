package com.gitnote.app.feature.history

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.GitNoteSnackbarHost
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMeta
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSubtle
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.designsystem.theme.GitNoteWarnBackground
import com.gitnote.app.core.designsystem.theme.GitNoteWarnText
import com.gitnote.app.core.model.HistoryItem
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * History（最近看过）导航入口：取得 [HistoryViewModel] 并连接回调。
 *
 * 只填满父容器，不显示底部导航、不额外添加安全区 padding（由应用根 Scaffold 处理）。
 *
 * @param repository 唯一数据入口；页面数据由 observeHistory / observeSettings 驱动。
 * @param onBack 顶栏返回。
 * @param onRepoClick 点击项目进入详情。
 */
@Composable
fun HistoryRoute(
  repository: GitNoteRepository,
  onBack: () -> Unit,
  onRepoClick: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: HistoryViewModel = viewModel(factory = HistoryViewModel.factory(repository))
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  HistoryScreen(
    uiState = uiState,
    onBack = onBack,
    onRepoClick = onRepoClick,
    onClearRequested = viewModel::requestClear,
    onClearDismissed = viewModel::dismissClear,
    onClearConfirmed = viewModel::confirmClear,
    onDelete = viewModel::delete,
    onNoticeShown = viewModel::onNoticeShown,
    onRetryLoad = viewModel::retryLoad,
    modifier = modifier,
  )
}

/**
 * History 的纯 UI：由 [HistoryUiState] 与回调驱动，便于预览与 Compose UI 测试。
 */
@Composable
fun HistoryScreen(
  uiState: HistoryUiState,
  onBack: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onClearRequested: () -> Unit,
  onClearDismissed: () -> Unit,
  onClearConfirmed: () -> Unit,
  onDelete: (Long) -> Unit,
  onNoticeShown: () -> Unit,
  onRetryLoad: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val snackbarHostState = remember { SnackbarHostState() }
  val noticeText = historyNoticeText(uiState.notice)
  LaunchedEffect(uiState.notice) {
    if (uiState.notice != null && noticeText != null) {
      snackbarHostState.showSnackbar(noticeText)
      onNoticeShown()
    }
  }

  if (uiState.showClearDialog) {
    HistoryClearDialog(onDismiss = onClearDismissed, onConfirm = onClearConfirmed)
  }

  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(
      title = stringResource(R.string.history_title),
      onBack = onBack,
      showDivider = true,
      actions = {
        if (uiState.hasItems) {
          HistoryClearAction(onClick = onClearRequested)
        }
      },
    )
    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
      when (val items = uiState.items) {
        Observed.Loading ->
          Column(modifier = Modifier.fillMaxSize()) {
            LoadingState()
          }
        is Observed.Failed ->
          Column(modifier = Modifier.fillMaxSize()) {
            ErrorState(
              message = stringResource(R.string.history_load_failed),
              onRetry = onRetryLoad,
            )
          }
        is Observed.Loaded -> {
          val now = remember(items.value) { System.currentTimeMillis() }
          if (items.value.isEmpty()) {
            Column(
              modifier =
                Modifier
                  .fillMaxSize()
                  .verticalScroll(rememberScrollState()),
            ) {
              if (!uiState.recordHistory) {
                HistoryPausedBanner()
              }
              EmptyState(
                icon = GitNoteIcons.History,
                title = stringResource(R.string.history_empty_title),
                message = stringResource(R.string.history_empty_message),
              )
            }
          } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
              if (!uiState.recordHistory) {
                item(key = "history-paused-banner") { HistoryPausedBanner() }
              }
              items(items = items.value, key = { it.repo.id }) { item ->
                HistoryRow(
                  item = item,
                  now = now,
                  onClick = { onRepoClick(item.repo.id) },
                  onDelete = { onDelete(item.repo.id) },
                )
                HistoryRowDivider()
              }
              item(key = "history-list-footer") { Spacer(Modifier.height(16.dp)) }
            }
          }
        }
      }
      GitNoteSnackbarHost(
        hostState = snackbarHostState,
        modifier = Modifier.align(Alignment.BottomCenter),
      )
    }
  }
}

@Composable
private fun HistoryRow(
  item: HistoryItem,
  now: Long,
  onClick: () -> Unit,
  onDelete: () -> Unit,
) {
  val repo = item.repo
  val displayName = repo.name.ifBlank { repo.fullName }
  val description = repo.description?.takeIf { it.isNotBlank() } ?: repo.fullName
  val translatedDescription =
    item.translatedDescription?.takeIf { it.isNotBlank() && it != description }
  val openLabel = stringResource(R.string.history_repo_open, displayName)
  val deleteLabel = stringResource(R.string.history_action_delete, displayName)
  val timeLabel = historyRelativeTimeLabel(relativeTimeForHistory(item.lastViewedAt, now))
  val coverShape = RoundedCornerShape(12.dp)

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(start = 14.dp, end = 4.dp, top = 11.dp, bottom = 11.dp),
    verticalAlignment = Alignment.Top,
  ) {
    CoverArt(
      url = repo.coverUrl,
      title = displayName,
      shape = coverShape,
      modifier =
        Modifier
          .size(78.dp)
          .clip(coverShape)
          .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
          .semantics { contentDescription = openLabel },
    )
    Spacer(Modifier.width(12.dp))
    Column(
      modifier =
        Modifier
          .weight(1f)
          .clip(RoundedCornerShape(8.dp))
          .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
          .padding(vertical = 2.dp),
    ) {
      Text(
        text = displayName,
        color = GitNoteInk,
        fontSize = 16.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Bold,
        letterSpacing = (-0.3).sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(3.dp))
      Text(
        text = description,
        color = GitNoteSubtle,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      if (translatedDescription != null) {
        Spacer(Modifier.height(2.dp))
        Text(
          text = translatedDescription,
          color = GitNoteMuted,
          fontSize = 12.5.sp,
          lineHeight = 18.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.height(6.dp))
      Text(
        text = stringResource(R.string.history_meta, timeLabel, item.viewCount),
        color = GitNoteMeta,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    GitNoteIconButton(
      icon = GitNoteIcons.Close,
      contentDescription = deleteLabel,
      onClick = onDelete,
      tint = GitNoteMuted,
      buttonSize = 40.dp,
      iconSize = 18.dp,
    )
  }
}

@Composable
private fun HistoryRowDivider() {
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp)
        .height(1.dp)
        .background(GitNoteLine),
  )
}

/** 记录浏览历史已关闭：保留旧记录，仅提示暂停记录（V2 `.off` 琥珀色提示条样式）。 */
@Composable
private fun HistoryPausedBanner() {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .background(GitNoteWarnBackground)
        .padding(horizontal = 12.dp, vertical = 7.dp)
        .semantics(mergeDescendants = true) {},
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    Icon(
      imageVector = GitNoteIcons.Clock,
      contentDescription = null,
      tint = GitNoteWarnText,
      modifier = Modifier.size(14.dp),
    )
    Spacer(Modifier.width(5.dp))
    Text(
      text = stringResource(R.string.history_paused_banner),
      color = GitNoteWarnText,
      fontSize = 12.sp,
      lineHeight = 17.sp,
    )
  }
}

@Composable
private fun HistoryClearAction(onClick: () -> Unit) {
  Text(
    text = stringResource(R.string.history_action_clear),
    color = GitNoteInk,
    fontSize = 14.sp,
    lineHeight = 20.sp,
    fontWeight = FontWeight.SemiBold,
    modifier =
      Modifier
        .clip(RoundedCornerShape(8.dp))
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 8.dp),
  )
}

/** 清空确认：Material3 AlertDialog，破坏性操作用珊瑚红确认按钮。 */
@Composable
private fun HistoryClearDialog(onDismiss: () -> Unit, onConfirm: () -> Unit) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = {
      Text(
        text = stringResource(R.string.history_clear_dialog_title),
        color = GitNoteInk,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
      )
    },
    text = {
      Text(
        text = stringResource(R.string.history_clear_dialog_message),
        color = GitNoteBody,
        fontSize = 14.sp,
        lineHeight = 22.sp,
      )
    },
    confirmButton = {
      TextButton(onClick = onConfirm) {
        Text(
          text = stringResource(R.string.history_clear_dialog_confirm),
          color = GitNoteRed,
          fontSize = 14.sp,
          lineHeight = 20.sp,
          fontWeight = FontWeight.SemiBold,
        )
      }
    },
    dismissButton = {
      TextButton(onClick = onDismiss) {
        Text(
          text = stringResource(R.string.history_clear_dialog_cancel),
          color = GitNoteMuted,
          fontSize = 14.sp,
          lineHeight = 20.sp,
          fontWeight = FontWeight.Medium,
        )
      }
    },
    containerColor = GitNoteSurface,
    titleContentColor = GitNoteInk,
    textContentColor = GitNoteBody,
  )
}

@Composable
private fun historyNoticeText(notice: HistoryNotice?): String? =
  when (notice) {
    null -> null
    HistoryNotice.DELETE_FAILED -> stringResource(R.string.history_notice_delete_failed)
    HistoryNotice.CLEAR_FAILED -> stringResource(R.string.history_notice_clear_failed)
  }
