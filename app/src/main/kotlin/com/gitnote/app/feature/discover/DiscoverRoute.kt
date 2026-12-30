package com.gitnote.app.feature.discover

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * 发现页入口。根 Scaffold 负责安全区与底栏，这里只渲染页面内容并填满父容器。
 *
 * @param onSearchClick 点击右上角搜索图标：导航到独立搜索页。
 * @param onRepoClick 点击卡片/封面：进入仓库详情。
 * @param onAuthorClick 点击卡片作者 `@owner`：进入作者主页。
 * @param onAiClick 点击封面左下角“AI 速览”：打开 AI 抽屉。
 */
@Composable
fun DiscoverRoute(
  repository: GitNoteRepository,
  onSearchClick: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: DiscoverViewModel = viewModel(factory = DiscoverViewModel.factory(repository))
  val state by viewModel.state.collectAsStateWithLifecycle()
  val customTags by remember(repository) { repository.observeCustomTags() }
    .collectAsStateWithLifecycle(initialValue = emptyList())
  DiscoverScreen(
    state = state,
    customTags = customTags,
    onAddCustomTag = repository::addCustomTag,
    onTranslateTag = repository::translateDiscoverTag,
    onCategoryClick = viewModel::selectCategory,
    onSearchClick = onSearchClick,
    onRefresh = viewModel::onPullRefresh,
    onRetry = viewModel::retry,
    onLoadMore = viewModel::loadMore,
    onRetryLoadMore = viewModel::retryLoadMore,
    onRepoClick = onRepoClick,
    onAuthorClick = onAuthorClick,
    onAiClick = onAiClick,
    onBookmarkClick = viewModel::toggleSaved,
    onDismissRecommendation = viewModel::dismissRecommendation,
    onUndoDismissRecommendation = viewModel::undoDismissRecommendation,
    onRecommendationNoticeShown = viewModel::consumeRecommendationNotice,
    onSaveHomeChannels = viewModel::setHomeChannels,
    onNoticeShown = viewModel::consumeNotice,
    modifier = modifier,
  )
}
