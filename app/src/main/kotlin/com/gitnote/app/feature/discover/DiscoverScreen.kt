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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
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
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.common.githubAvatarUrl
import com.gitnote.app.core.designsystem.components.CategoryPickerDialog
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.GitNoteSnackbarHost
import com.gitnote.app.core.designsystem.components.discoverCategoryLabel
import com.gitnote.app.core.designsystem.components.PillTab
import com.gitnote.app.core.designsystem.components.PillTabStyle
import com.gitnote.app.core.designsystem.components.PrefetchImagesEffect
import com.gitnote.app.core.designsystem.components.RepoCardView
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteFeedBackground
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.feature.feed.FeedRefreshErrorBanner
import com.gitnote.app.feature.feed.feedErrorText
import com.gitnote.app.feature.feed.feedLoadMoreErrorText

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
  onDismissRecommendation: (Long) -> Unit,
  onUndoDismissRecommendation: (Long) -> Unit,
  onRecommendationNoticeShown: () -> Unit,
  onSaveHomeChannels: (List<DiscoverCategory>) -> Unit,
  onNoticeShown: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val snackbarHostState = remember { SnackbarHostState() }
  var showChannelDialog by remember { mutableStateOf(false) }
  var dismissCandidate by remember { mutableStateOf<RepoCard?>(null) }
  val bookmarkFailedText = stringResource(R.string.feed_bookmark_failed)
  val refreshSucceededText = stringResource(R.string.feed_refresh_success)
  val recommendationDismissedText = stringResource(R.string.feed_recommend_dismissed)
  val recommendationUndoText = stringResource(R.string.feed_recommend_undo)
  val recommendationActionFailedText = stringResource(R.string.feed_recommend_action_failed)
  LaunchedEffect(state.bookmarkFailed, state.refreshSucceeded) {
    val message =
      when {
        state.bookmarkFailed -> bookmarkFailedText
        state.refreshSucceeded -> refreshSucceededText
        else -> null
      }
    if (message != null) {
      snackbarHostState.showSnackbar(message)
      onNoticeShown()
    }
  }

  LaunchedEffect(state.recommendationNotice) {
    when (val notice = state.recommendationNotice) {
      null -> Unit
      RecommendationNotice.ActionFailed -> {
        snackbarHostState.showSnackbar(recommendationActionFailedText)
        onRecommendationNoticeShown()
      }
      is RecommendationNotice.Dismissed -> {
        val result =
          snackbarHostState.showSnackbar(
            message = recommendationDismissedText,
            actionLabel = recommendationUndoText,
            duration = SnackbarDuration.Long,
          )
        if (result == SnackbarResult.ActionPerformed) {
          onUndoDismissRecommendation(notice.repoId)
        }
        onRecommendationNoticeShown()
      }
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
        homeChannels = state.homeChannels,
        onCategoryClick = onCategoryClick,
        onEditChannels = { showChannelDialog = true },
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
              FeedRefreshErrorBanner(error = state.refreshError, onRetry = onRetry)
              DiscoverGrid(
                state = state,
                onRepoClick = onRepoClick,
                onAuthorClick = onAuthorClick,
                onAiClick = onAiClick,
                onBookmarkClick = onBookmarkClick,
                onCardLongPress = { card -> dismissCandidate = card },
                onLoadMore = onLoadMore,
                onRetryLoadMore = onRetryLoadMore,
              )
            }
          }
        }
      }
    }
    GitNoteSnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier.align(Alignment.BottomCenter),
    )
  }
  if (showChannelDialog) {
    CategoryPickerDialog(
      title = stringResource(R.string.feed_channels_dialog_title),
      description = stringResource(R.string.feed_channels_dialog_description, FeedQueries.MAX_HOME_CHANNELS),
      selected = state.homeChannels,
      maxSelections = FeedQueries.MAX_HOME_CHANNELS,
      resetLabel = stringResource(R.string.feed_channels_reset),
      resetSelection = FeedQueries.DEFAULT_HOME_CHANNELS,
      emptySelectionLabel = stringResource(R.string.feed_channels_empty),
      onDismiss = { showChannelDialog = false },
      onSave = { channels ->
        showChannelDialog = false
        onSaveHomeChannels(channels)
      },
    )
  }
  dismissCandidate?.let { card ->
    AlertDialog(
      onDismissRequest = { dismissCandidate = null },
      containerColor = GitNoteSurface,
      shape = RoundedCornerShape(20.dp),
      title = {
        Text(
          text = stringResource(R.string.feed_recommend_dialog_title),
          color = GitNoteInk,
          fontSize = 17.sp,
          lineHeight = 24.sp,
          fontWeight = FontWeight.Bold,
        )
      },
      text = {
        Text(
          text =
            stringResource(
              R.string.feed_recommend_dialog_message,
              card.repo.name.ifBlank { card.repo.fullName },
            ),
          color = GitNoteBody,
          fontSize = 14.sp,
          lineHeight = 22.sp,
        )
      },
      confirmButton = {
        TextButton(
          onClick = {
            dismissCandidate = null
            onDismissRecommendation(card.repo.id)
          },
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
          Text(
            text = stringResource(R.string.feed_recommend_not_interested),
            color = GitNoteRed,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      },
      dismissButton = {
        TextButton(
          onClick = { dismissCandidate = null },
          contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
        ) {
          Text(
            text = stringResource(R.string.category_picker_cancel),
            color = GitNoteMuted,
            fontSize = 14.sp,
          )
        }
      },
    )
  }
}

@Composable
private fun DiscoverTopBar(
  selected: DiscoverCategory,
  homeChannels: List<DiscoverCategory>,
  onCategoryClick: (DiscoverCategory) -> Unit,
  onEditChannels: () -> Unit,
  onSearchClick: () -> Unit,
) {
  val visibleTabs = remember(homeChannels) { listOf(DiscoverCategory.FOR_YOU) + homeChannels }
  Row(
    modifier = Modifier.fillMaxWidth().background(GitNoteSurface).heightIn(min = 52.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    LazyRow(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(start = 9.dp, end = 2.dp),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      items(visibleTabs, key = { it.name }) { category ->
        PillTab(
          text = discoverCategoryLabel(category),
          selected = category == selected,
          onClick = { onCategoryClick(category) },
          style = PillTabStyle.UNDERLINE,
        )
      }
      // “编辑”永远排在频道数组的最后方，用户滑到 tab 栏末尾即可看到并点击。
      item(key = "edit_channels") { ChannelEditItem(onClick = onEditChannels) }
    }
    GitNoteIconButton(
      icon = GitNoteIcons.Search,
      contentDescription = stringResource(R.string.feed_action_search),
      onClick = onSearchClick,
      tint = GitNoteInk,
      buttonSize = 40.dp,
      modifier = Modifier.padding(end = 2.dp),
    )
  }
}

/** tab 栏末尾的“编辑”入口：打开主页频道编辑器，与 tab 一起横向滚动。 */
@Composable
private fun ChannelEditItem(onClick: () -> Unit) {
  Row(
    modifier =
      Modifier
        .heightIn(min = 34.dp)
        .clip(RoundedCornerShape(18.dp))
        .background(GitNoteSoft)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 10.dp, vertical = 7.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.Center,
  ) {
    Text(
      text = stringResource(R.string.feed_channels_edit),
      color = GitNoteRed,
      fontSize = 13.5.sp,
      lineHeight = 18.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}

/** 触底加载锁观察到的滚动状态：是否正处于拖动/惯性滑动，以及是否接近列表底部。 */
private data class ScrollSample(
  val scrolling: Boolean,
  val nearBottom: Boolean,
)

@Composable
private fun DiscoverGrid(
  state: DiscoverUiState,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onBookmarkClick: (Long) -> Unit,
  onCardLongPress: (RepoCard) -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
) {
  val gridState = rememberLazyStaggeredGridState()
  val latestState by rememberUpdatedState(state)
  val latestOnLoadMore by rememberUpdatedState(onLoadMore)
  LaunchedEffect(gridState, state.category, state.scrollToTopTick) {
    // 只在进入新频道或刷新成功后回到顶部；加载更多不递增 tick，不会把列表滚回顶部。
    gridState.scrollToItem(0)
    val loadGate = LoadMoreGate()
    snapshotFlow {
      val layout = gridState.layoutInfo
      val lastVisible = layout.visibleItemsInfo.maxOfOrNull { it.index } ?: -1
      val total = layout.totalItemsCount
      ScrollSample(
        scrolling = gridState.isScrollInProgress,
        nearBottom = total > 0 && lastVisible >= total - 2,
      )
    }.collect { sample ->
      if (loadGate.onSample(sample.scrolling, sample.nearBottom)) {
        val current = latestState
        if (
          current.hasMore &&
            !current.isLoadingMore &&
            !current.isInitialLoading &&
            !current.isRefreshing &&
            !current.refreshInFlight
        ) {
          latestOnLoadMore()
        }
      }
    }
  }
  LazyVerticalStaggeredGrid(
    columns = StaggeredGridCells.Fixed(2),
    modifier = Modifier.fillMaxSize(),
    state = gridState,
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
        onLongClick = { onCardLongPress(card) },
      )
    }
    item(span = StaggeredGridItemSpan.FullLine) {
      FeedFooter(
        hasMore = state.hasMore,
        isLoadingMore = state.isLoadingMore,
        refreshInFlight = state.refreshInFlight,
        loadMoreError = state.loadMoreError,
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
  loadMoreError: AppError?,
  cardCount: Int,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
) {
  Box(
    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
    contentAlignment = Alignment.Center,
  ) {
    when {
      loadMoreError != null -> Text(
        text = feedLoadMoreErrorText(loadMoreError),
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
      hasMore -> Row(
        modifier =
          Modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(role = Role.Button, onClick = onLoadMore)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        // 自动触底加载由 DiscoverGrid 的触底锁触发；这里保留手动兜底（内容不足一屏或用户想立即加载时）。
        Text(
          text = stringResource(R.string.feed_load_more_action),
          color = GitNoteRed,
          fontSize = 12.5.sp,
          lineHeight = 18.sp,
          fontWeight = FontWeight.SemiBold,
        )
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

/** 把 [AppError] 映射为 strings_feed.xml 中的固定文案（由 feature/feed/FeedStatusUi.kt 统一实现）。 */
