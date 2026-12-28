package com.gitnote.app.feature.hot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * 热门页入口。根 Scaffold 负责安全区与底栏，这里只渲染页面内容并填满父容器。
 *
 * 与发现页同签名：时间榜由 [HotPeriod] 的 4 个选项驱动，按 Star 降序展示真实 GitHub 数据，
 * 不展示任何期间增长量。
 */
@Composable
fun HotRoute(
  repository: GitNoteRepository,
  onSearchClick: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: HotViewModel = viewModel(factory = HotViewModel.factory(repository))
  val state by viewModel.state.collectAsStateWithLifecycle()
  HotScreen(
    state = state,
    onPeriodClick = viewModel::selectPeriod,
    onSourceClick = viewModel::selectSource,
    onSearchClick = onSearchClick,
    onRefresh = viewModel::onPullRefresh,
    onRetry = viewModel::retry,
    onLoadMore = viewModel::loadMore,
    onRetryLoadMore = viewModel::retryLoadMore,
    onRepoClick = onRepoClick,
    onAuthorClick = onAuthorClick,
    onAiClick = onAiClick,
    onBookmarkClick = viewModel::toggleSaved,
    onNoticeShown = viewModel::consumeNotice,
    modifier = modifier,
  )
}
