package com.gitnote.app.feature.search

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * 独立搜索页入口。根 Scaffold 负责安全区与底栏，这里只渲染页面内容并填满父容器。
 *
 * - 进入即用 FocusRequester 自动聚焦输入框并弹出键盘；返回箭头调用 [onBack] 回到来源页面。
 * - 返回后来源页面（发现/热门）的 ViewModel 与滚动位置由导航返回栈保留，因此能回到原分类/时间榜。
 *
 * @param origin 来源路由标识（discover / hot 等），仅透传给 ViewModel 保留语义。
 */
@Composable
fun SearchRoute(
  repository: GitNoteRepository,
  origin: String,
  onBack: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: SearchViewModel =
    viewModel(
      key = "search:$origin",
      factory = SearchViewModel.factory(repository, origin),
    )
  val state by viewModel.state.collectAsStateWithLifecycle()
  SearchScreen(
    state = state,
    onBack = onBack,
    onQueryChange = viewModel::onQueryChange,
    onSubmit = viewModel::submit,
    onTermClick = viewModel::onTermClick,
    onSelectMode = viewModel::selectMode,
    onClearQuery = viewModel::clearQuery,
    onClearRecent = viewModel::clearRecentSearches,
    onRefreshRepos = viewModel::refreshRepos,
    onRetryRepos = viewModel::retryRepos,
    onRetryAuthors = viewModel::retryAuthors,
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
