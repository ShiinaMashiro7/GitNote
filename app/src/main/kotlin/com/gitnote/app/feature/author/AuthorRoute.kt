package com.gitnote.app.feature.author

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * 作者主页入口：取得 ViewModel 并把导航回调接到纯 UI。
 * Route 本身不添加安全区 padding、不显示底栏；由宿主根 Scaffold 统一处理。
 */
@Composable
fun AuthorRoute(
  repository: GitNoteRepository,
  login: String,
  onBack: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAiClick: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: AuthorViewModel =
    viewModel(
      key = "author:$login",
      factory = AuthorViewModel.factory(repository = repository, login = login),
    )
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  AuthorScreen(
    state = state,
    onBack = onBack,
    onRepoClick = onRepoClick,
    onAiClick = onAiClick,
    onQueryChange = viewModel::onQueryChange,
    onLanguageSelect = viewModel::onLanguageSelected,
    onSortSelect = viewModel::onSortSelected,
    onClearFilters = viewModel::clearFilters,
    onRetry = viewModel::retryInitial,
    onLoadMore = viewModel::loadMore,
    onRetryLoadMore = viewModel::retryLoadMore,
    onRetryProfile = viewModel::retryProfile,
    modifier = modifier,
  )
}
