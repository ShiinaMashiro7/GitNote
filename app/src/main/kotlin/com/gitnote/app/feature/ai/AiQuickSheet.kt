package com.gitnote.app.feature.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.designsystem.components.AiUsageDialog
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.Pill
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.SecondaryButton
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.markdown.MarkdownView
import com.gitnote.app.core.designsystem.theme.GitNoteIndigo
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoSoft
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * AI 速览底部抽屉。
 *
 * - 使用 Material3 [ModalBottomSheet]，`onDismissRequest = onDismiss`；根在 `aiRepoId` 非空时
 *   条件渲染本组件，Route 不自带底栏/安全区 padding。
 * - 进入时只查缓存（[AiQuickViewModel.onOpened] → `findCachedAi`）；无缓存显示初始说明与
 *   “生成速览”按钮，绝不自动发起 AI 请求。只有显式点击才调用 `generateAi`。
 * - 生成中显示进度与“取消”（取消在途协程）；失败显示 ErrorState/重试；未配置 Key 显示提示 +
 *   “去设置” → [onOpenAiSettings]。
 * - 结果只读展示为 [MarkdownView]；本组件不调用任何收藏/Star 等写操作。
 * - 关闭或离开组合时由 `DisposableEffect` 触发 [AiQuickViewModel.onClosed] 取消在途请求。
 *
 * @param repository 唯一数据入口（只读语义；写操作仅由 `generateAi` 在显式点击后发生）。
 * @param repoId 当前仓库 id。
 * @param onDismiss 关闭抽屉（点关闭按钮、下滑/点遮罩或系统返回）。
 * @param onOpenAiSettings 未配置 Key 时点击“去设置”。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiQuickSheet(
  repository: GitNoteRepository,
  repoId: Long,
  onDismiss: () -> Unit,
  onOpenAiSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: AiQuickViewModel =
    viewModel(key = "ai-quick-$repoId", factory = AiQuickViewModel.factory(repository, repoId))
  val state by viewModel.state.collectAsStateWithLifecycle()

  LaunchedEffect(viewModel) { viewModel.onOpened() }
  DisposableEffect(viewModel) {
    onDispose { viewModel.onClosed() }
  }

  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    modifier = modifier,
    sheetState = sheetState,
    containerColor = GitNoteSurface,
    contentColor = GitNoteInk,
    dragHandle = { BottomSheetDefaults.DragHandle(color = GitNoteLine) },
  ) {
    AiQuickSheetBody(
      state = state,
      onDismiss = onDismiss,
      onOpenAiSettings = onOpenAiSettings,
      onGenerate = viewModel::generate,
      onCancel = viewModel::cancel,
      onRetryCache = viewModel::checkCache,
    )
  }

  // 用量弹窗放在 ModalBottomSheet 之后：只在真实生成（非缓存）成功时由 reducer 置为非空，
  // 显示在 Sheet 之上；关闭只清空通知，不关闭 Sheet，也不丢弃已生成的结果。
  val usageNotice = state.usageNotice
  if (usageNotice != null) {
    AiUsageDialog(
      title = stringResource(R.string.ai_quick_usage_title),
      notice = usageNotice,
      onDismiss = viewModel::dismissUsageNotice,
    )
  }
}

@Composable
private fun AiQuickSheetBody(
  state: AiQuickUiState,
  onDismiss: () -> Unit,
  onOpenAiSettings: () -> Unit,
  onGenerate: () -> Unit,
  onCancel: () -> Unit,
  onRetryCache: () -> Unit,
) {
  // 先关闭 Sheet 再打开设置页，避免根未清理 aiRepoId 时 Dialog 盖在设置页上。
  val openSettings: () -> Unit = {
    onDismiss()
    onOpenAiSettings()
  }
  Column(modifier = Modifier.fillMaxWidth()) {
    AiQuickHeader(onDismiss = onDismiss)
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .verticalScroll(rememberScrollState())
          .padding(bottom = 20.dp),
    ) {
      when (val phase = state.phase) {
        AiQuickPhase.CheckingCache ->
          AiQuickLoading(message = stringResource(R.string.ai_quick_checking_cache))

        AiQuickPhase.Idle ->
          if (state.keyConfigured) {
            AiQuickIntro(state = state, onGenerate = onGenerate)
          } else {
            AiQuickNoKey(onOpenAiSettings = openSettings)
          }

        AiQuickPhase.Generating -> AiQuickGenerating(state = state, onCancel = onCancel)

        is AiQuickPhase.Ready -> AiQuickResult(state = state, phase = phase, onDismiss = onDismiss)

        is AiQuickPhase.Failed -> {
          if (phase.error == AppError.NoAiKey || !state.keyConfigured) {
            AiQuickNoKey(onOpenAiSettings = openSettings)
          } else {
            ErrorState(
              message = aiErrorText(phase.error),
              onRetry = if (phase.retry == AiQuickRetry.CHECK_CACHE) onRetryCache else onGenerate,
              modifier = Modifier.padding(top = 8.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AiQuickHeader(onDismiss: () -> Unit) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Box(
      modifier =
        Modifier
          .size(34.dp)
          .clip(RoundedCornerShape(11.dp))
          .background(GitNoteIndigoSoft),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = GitNoteIcons.Ai,
        contentDescription = null,
        tint = GitNoteIndigo,
        modifier = Modifier.size(19.dp),
      )
    }
    Spacer(Modifier.width(9.dp))
    Text(
      text = stringResource(R.string.ai_quick_title),
      color = GitNoteInk,
      fontSize = 18.sp,
      lineHeight = 24.sp,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.weight(1f),
    )
    GitNoteIconButton(
      icon = GitNoteIcons.Close,
      contentDescription = stringResource(R.string.ai_quick_close),
      onClick = onDismiss,
      tint = GitNoteInk,
    )
  }
}

@Composable
private fun AiQuickLoading(message: String) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 44.dp)
        .semantics(mergeDescendants = true) {},
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(28.dp),
      color = GitNoteIndigo,
      strokeWidth = 2.5.dp,
    )
    Spacer(Modifier.height(12.dp))
    Text(
      text = message,
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 19.sp,
      textAlign = TextAlign.Center,
    )
  }
}

/** 初始说明：无缓存时展示，等待用户显式点击“生成速览”。 */
@Composable
private fun AiQuickIntro(state: AiQuickUiState, onGenerate: () -> Unit) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(top = 16.dp, bottom = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
      modifier =
        Modifier
          .size(52.dp)
          .clip(RoundedCornerShape(18.dp))
          .background(GitNoteIndigoSoft),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = GitNoteIcons.Ai,
        contentDescription = null,
        tint = GitNoteIndigo,
        modifier = Modifier.size(26.dp),
      )
    }
    Spacer(Modifier.height(14.dp))
    if (state.repoName.isNotBlank()) {
      Text(
        text = state.repoName,
        color = GitNoteMuted,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(4.dp))
    }
    Text(
      text = stringResource(R.string.ai_quick_initial_title),
      color = GitNoteInk,
      fontSize = 19.sp,
      lineHeight = 27.sp,
      fontWeight = FontWeight.Bold,
      letterSpacing = (-0.3).sp,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.ai_quick_initial_desc, state.model),
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 21.sp,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(18.dp))
    PrimaryButton(
      text = stringResource(R.string.ai_quick_generate),
      onClick = onGenerate,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
    Text(
      text = stringResource(R.string.ai_quick_initial_privacy),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun AiQuickNoKey(onOpenAiSettings: () -> Unit) {
  EmptyState(
    title = stringResource(R.string.ai_quick_no_key_title),
    message = stringResource(R.string.ai_quick_no_key_message),
    actionLabel = stringResource(R.string.ai_quick_no_key_action),
    onAction = onOpenAiSettings,
    icon = GitNoteIcons.Lock,
    modifier = Modifier.padding(top = 8.dp),
  )
}

@Composable
private fun AiQuickGenerating(state: AiQuickUiState, onCancel: () -> Unit) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(top = 24.dp, bottom = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(34.dp),
      color = GitNoteIndigo,
      strokeWidth = 2.5.dp,
    )
    Spacer(Modifier.height(16.dp))
    Text(
      text = stringResource(R.string.ai_quick_generating_title),
      color = GitNoteInk,
      fontSize = 18.sp,
      lineHeight = 25.sp,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(8.dp))
    Text(
      text =
        if (state.repoName.isNotBlank()) {
          stringResource(R.string.ai_quick_generating_desc, state.model, state.repoName)
        } else {
          stringResource(R.string.ai_quick_generating_desc_no_repo, state.model)
        },
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 21.sp,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(20.dp))
    SecondaryButton(
      text = stringResource(R.string.ai_quick_cancel),
      onClick = onCancel,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

/** 只读结果：仓库名 + 当前模型 + 缓存/新生成标签 + MarkdownView。 */
@Composable
private fun AiQuickResult(
  state: AiQuickUiState,
  phase: AiQuickPhase.Ready,
  onDismiss: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = state.repoName.ifBlank { stringResource(R.string.ai_quick_repo_unknown) },
          color = GitNoteInk,
          fontSize = 16.sp,
          lineHeight = 22.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (state.model.isNotBlank()) {
          Spacer(Modifier.height(2.dp))
          Text(
            text = stringResource(R.string.ai_quick_model_label, state.model),
            color = GitNoteMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Spacer(Modifier.width(10.dp))
      Pill(
        text = stringResource(if (phase.fromCache) R.string.ai_quick_cached else R.string.ai_quick_fresh),
        containerColor = GitNoteIndigoSoft,
        contentColor = GitNoteIndigoDeep,
      )
    }
    Spacer(Modifier.height(10.dp))
    Box(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(GitNoteLine),
    )
    Spacer(Modifier.height(12.dp))
    MarkdownView(
      markdown = phase.result.output,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
    Spacer(Modifier.height(6.dp))
    Text(
      text = stringResource(R.string.ai_quick_result_disclaimer),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
      textAlign = TextAlign.Center,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
    Spacer(Modifier.height(14.dp))
    SecondaryButton(
      text = stringResource(R.string.ai_quick_close),
      onClick = onDismiss,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
  }
}
