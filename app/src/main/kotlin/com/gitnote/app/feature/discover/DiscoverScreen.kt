package com.gitnote.app.feature.discover

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.githubAvatarUrl
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.OfflineBanner
import com.gitnote.app.core.designsystem.components.PillTab
import com.gitnote.app.core.designsystem.components.PillTabStyle
import com.gitnote.app.core.designsystem.components.PrefetchImagesEffect
import com.gitnote.app.core.designsystem.components.RepoCardView
import com.gitnote.app.core.designsystem.components.StaleBanner
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteFeedBackground
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface

/**
 * 发现页纯 UI：顶部分类 tabs + 搜索图标，内容为双列瀑布流卡片。
 * 状态全部来自 [DiscoverUiState]，所有动作通过回调上抛。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscoverScreen(
  state: DiscoverUiState,
  onCategoryClick: (DiscoverCategory) -> Unit,
  onSearchClick: () -> Unit,
  onRefresh: () -> Unit,
  onRetry: () -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onBookmarkClick: (Long) -> Unit,
  onNoticeShown: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val snackbarHostState = remember { SnackbarHostState() }
  val bookmarkFailedText = stringResource(R.string.feed_bookmark_failed)
  LaunchedEffect(state.bookmarkFailed) {
    if (state.bookmarkFailed) {
      snackbarHostState.showSnackbar(bookmarkFailedText)
      onNoticeShown()
    }
  }

  // 元数据渲染后预取已加载卡片的封面与作者头像；只随卡片列表变化重建，helper 内部按 URL 去重。
  val prefetchUrls =
    remember(state.cards) {
      state.cards.flatMap { card ->
        listOfNotNull(card.repo.coverUrl, githubAvatarUrl(card.repo.ownerLogin))
      }
    }
  PrefetchImagesEffect(prefetchUrls)

  Box(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    Column(modifier = Modifier.fillMaxSize()) {
      DiscoverTopBar(
        selected = state.category,
        onCategoryClick = onCategoryClick,
        onSearchClick = onSearchClick,
      )
      PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxWidth().weight(1f).background(GitNoteFeedBackground),
      ) {
        when {
          state.showSkeleton -> DiscoverSkeleton()
          state.cards.isEmpty() && state.error != null -> ScrollableMessage {
            ErrorState(message = feedErrorText(state.error), onRetry = onRetry)
          }
          state.cards.isEmpty() -> {
            val isDefaultCategory = state.category == DiscoverCategory.FOR_YOU
            ScrollableMessage {
              EmptyState(
                title = stringResource(R.string.feed_discover_empty_title),
                message = stringResource(R.string.feed_discover_empty_message),
                actionLabel =
                  stringResource(
                    if (isDefaultCategory) {
                      R.string.feed_discover_empty_retry
                    } else {
                      R.string.feed_discover_empty_action
                    },
                  ),
                onAction = {
                  if (isDefaultCategory) onRetry() else onCategoryClick(DiscoverCategory.FOR_YOU)
                },
                icon = GitNoteIcons.Discover,
              )
            }
          }
          else -> {
            Column(modifier = Modifier.fillMaxSize()) {
              FeedStatusBanner(stale = state.stale, offline = state.offline)
              DiscoverGrid(
                state = state,
                onRepoClick = onRepoClick,
                onAuthorClick = onAuthorClick,
                onAiClick = onAiClick,
                onBookmarkClick = onBookmarkClick,
                onLoadMore = onLoadMore,
                onRetryLoadMore = onRetryLoadMore,
              )
            }
          }
        }
      }
    }
    SnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier.align(Alignment.BottomCenter).padding(horizontal = 16.dp, vertical = 8.dp),
    )
  }
}

@Composable
private fun DiscoverTopBar(
  selected: DiscoverCategory,
  onCategoryClick: (DiscoverCategory) -> Unit,
  onSearchClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().background(GitNoteSurface).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    LazyRow(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(start = 9.dp, end = 4.dp),
      horizontalArrangement = Arrangement.spacedBy(23.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      items(DiscoverCategory.entries.toList(), key = { it.name }) { category ->
        PillTab(
          text = discoverCategoryLabel(category),
          selected = category == selected,
          onClick = { onCategoryClick(category) },
          style = PillTabStyle.UNDERLINE,
        )
      }
    }
    GitNoteIconButton(
      icon = GitNoteIcons.Search,
      contentDescription = stringResource(R.string.feed_action_search),
      onClick = onSearchClick,
      tint = GitNoteInk,
      modifier = Modifier.padding(end = 4.dp),
    )
  }
}

@Composable
private fun DiscoverGrid(
  state: DiscoverUiState,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onBookmarkClick: (Long) -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
) {
  LazyVerticalStaggeredGrid(
    columns = StaggeredGridCells.Fixed(2),
    modifier = Modifier.fillMaxSize(),
    state = rememberLazyStaggeredGridState(),
    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalItemSpacing = 9.dp,
  ) {
    itemsIndexed(items = state.cards, key = { _, card -> card.repo.id }) { _, card ->
      RepoCardView(
        card = card,
        onClick = { onRepoClick(card.repo.id) },
        onAuthorClick = { onAuthorClick(card.repo.ownerLogin) },
        onBookmarkClick = { onBookmarkClick(card.repo.id) },
        onAiClick = { onAiClick(card.repo.id) },
      )
    }
    item(span = StaggeredGridItemSpan.FullLine) {
      FeedFooter(
        hasMore = state.hasMore,
        isLoadingMore = state.isLoadingMore,
        refreshInFlight = state.refreshInFlight,
        loadMoreFailed = state.loadMoreError != null,
        cardCount = state.cards.size,
        onLoadMore = onLoadMore,
        onRetryLoadMore = onRetryLoadMore,
      )
    }
  }
}

/** 列表页脚：加载更多 / 重试 / 已经到底了。 */
@Composable
private fun FeedFooter(
  hasMore: Boolean,
  isLoadingMore: Boolean,
  refreshInFlight: Boolean,
  loadMoreFailed: Boolean,
  cardCount: Int,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
) {
  Box(
    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    when {
      loadMoreFailed -> Text(
        text = stringResource(R.string.feed_load_more_failed),
        color = GitNoteRed,
        fontSize = 12.5.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        modifier =
          Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onRetryLoadMore)
            .padding(horizontal = 12.dp, vertical = 8.dp),
      )
      isLoadingMore || (hasMore && refreshInFlight) -> LoadingMoreRow()
      hasMore -> {
        // 页脚进入可见区域时自动加载下一页；卡片数量变化（新一页到达）后若页脚仍可见会继续加载。
        LaunchedEffect(cardCount, refreshInFlight) { onLoadMore() }
        LoadingMoreRow()
      }
      else -> if (cardCount > 0) {
        Text(
          text = stringResource(R.string.feed_no_more),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 17.sp,
        )
      }
    }
  }
}

@Composable
private fun LoadingMoreRow() {
  Row(verticalAlignment = Alignment.CenterVertically) {
    CircularProgressIndicator(modifier = Modifier.size(14.dp), color = GitNoteRed, strokeWidth = 1.8.dp)
    Spacer(Modifier.width(6.dp))
    Text(
      text = stringResource(R.string.feed_loading_more),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 17.sp,
    )
  }
}

/** 离线/过期提示条；离线优先，两者不同时出现。 */
@Composable
internal fun FeedStatusBanner(stale: Boolean, offline: Boolean, modifier: Modifier = Modifier) {
  when {
    offline -> OfflineBanner(modifier = modifier, text = stringResource(R.string.feed_banner_offline))
    stale -> StaleBanner(modifier = modifier, text = stringResource(R.string.feed_banner_stale))
  }
}

/** 可纵向滚动的空态/错误态容器，使下拉刷新手势在无卡片时也可用。 */
@Composable
internal fun ScrollableMessage(content: @Composable () -> Unit) {
  Column(
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    content()
  }
}

@Composable
private fun DiscoverSkeleton(modifier: Modifier = Modifier) {
  val loadingLabel = stringResource(R.string.feed_loading)
  val transition = rememberInfiniteTransition(label = "discoverSkeleton")
  val blockAlpha by transition.animateFloat(
    initialValue = 0.4f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(tween(durationMillis = 800), RepeatMode.Reverse),
    label = "discoverSkeletonAlpha",
  )
  LazyVerticalStaggeredGrid(
    columns = StaggeredGridCells.Fixed(2),
    modifier = modifier.fillMaxSize().semantics { contentDescription = loadingLabel },
    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalItemSpacing = 9.dp,
  ) {
    items(count = 6) { index ->
      SkeletonCard(blockColor = GitNoteLine.copy(alpha = blockAlpha), coverHeight = if (index % 3 == 0) 176.dp else 158.dp)
    }
  }
}

@Composable
private fun SkeletonCard(blockColor: Color, coverHeight: Dp) {
  Column(
    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(GitNoteSurface),
  ) {
    Box(modifier = Modifier.fillMaxWidth().height(coverHeight).background(blockColor))
    Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
      Box(modifier = Modifier.fillMaxWidth(0.68f).height(16.dp).clip(RoundedCornerShape(6.dp)).background(blockColor))
      Spacer(Modifier.height(9.dp))
      Box(modifier = Modifier.fillMaxWidth().height(11.dp).clip(RoundedCornerShape(5.dp)).background(blockColor))
      Spacer(Modifier.height(6.dp))
      Box(modifier = Modifier.fillMaxWidth(0.82f).height(11.dp).clip(RoundedCornerShape(5.dp)).background(blockColor))
      Spacer(Modifier.height(10.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.width(36.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(blockColor))
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.width(28.dp).height(10.dp).clip(RoundedCornerShape(5.dp)).background(blockColor))
      }
      Spacer(Modifier.height(14.dp))
      Box(modifier = Modifier.fillMaxWidth(0.42f).height(12.dp).clip(RoundedCornerShape(5.dp)).background(blockColor))
    }
  }
}

@Composable
private fun discoverCategoryLabel(category: DiscoverCategory): String =
  stringResource(
    when (category) {
      DiscoverCategory.FOR_YOU -> R.string.feed_category_for_you
      DiscoverCategory.AI_TOOLS -> R.string.feed_category_ai_tools
      DiscoverCategory.PRODUCTIVITY -> R.string.feed_category_productivity
      DiscoverCategory.LIFESTYLE -> R.string.feed_category_lifestyle
      DiscoverCategory.DESIGN -> R.string.feed_category_design
      DiscoverCategory.DEVELOPMENT -> R.string.feed_category_development
      DiscoverCategory.FUN -> R.string.feed_category_fun
    },
  )

/** 把 [AppError] 映射为 strings_feed.xml 中的固定文案。 */
@Composable
internal fun feedErrorText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.feed_error_offline)
    AppError.Timeout -> stringResource(R.string.feed_error_timeout)
    is AppError.RateLimited -> stringResource(R.string.feed_error_rate_limited)
    AppError.Unauthorized -> stringResource(R.string.feed_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.feed_error_not_found)
    is AppError.Http -> stringResource(R.string.feed_error_http, error.code)
    else -> stringResource(R.string.feed_error_unknown)
  }
