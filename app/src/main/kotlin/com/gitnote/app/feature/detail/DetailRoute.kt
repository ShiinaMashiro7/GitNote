package com.gitnote.app.feature.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * 项目详情入口：取得 ViewModel、收集状态并处理一次性事件（登录、隐藏后返回）。
 * Route 本身不添加安全区 padding、不显示底栏；由宿主根 Scaffold 统一处理。
 */
@Composable
fun DetailRoute(
  repository: GitNoteRepository,
  repoId: Long,
  onBack: () -> Unit,
  onAuthorClick: (String) -> Unit,
  onOpenGithub: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onRequireLogin: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: DetailViewModel =
    viewModel(
      key = "detail:$repoId",
      factory = DetailViewModel.factory(repository = repository, repoId = repoId),
    )
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val latestOnBack by rememberUpdatedState(onBack)
  val latestRequireLogin by rememberUpdatedState(onRequireLogin)
  LaunchedEffect(viewModel) {
    viewModel.events.collect { event ->
      when (event) {
        DetailEvent.RequireLogin -> latestRequireLogin()
        // 隐藏成功后返回上一页；若宿主未立即返回，页面已处于隐藏后的空内容加载态。
        DetailEvent.HiddenDone -> latestOnBack()
      }
    }
  }
  DetailScreen(
    state = state,
    onBack = onBack,
    onAuthorClick = onAuthorClick,
    onOpenGithub = onOpenGithub,
    onAiClick = onAiClick,
    onToggleSaved = viewModel::toggleSaved,
    onStarClick = viewModel::onStarClick,
    onStarCancel = viewModel::onStarCancel,
    onHide = viewModel::hide,
    onRetry = viewModel::retryRepo,
    onRetryReadme = viewModel::retryReadme,
    onShowTranslation = viewModel::setShowTranslation,
    onTranslationBlockVisible = viewModel::onTranslationBlockVisible,
    onRetryTranslationBlock = viewModel::retryTranslationBlock,
    onDismissAiUsage = viewModel::dismissAiUsageNotice,
    modifier = modifier,
  )
}
