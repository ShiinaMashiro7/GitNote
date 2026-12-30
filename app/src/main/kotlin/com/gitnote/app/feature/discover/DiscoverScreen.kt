package com.gitnote.app.feature.discover

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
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
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.material3.Surface
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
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
import com.gitnote.app.core.designsystem.components.PrefetchImagesEffect
import com.gitnote.app.core.designsystem.components.RepoCardView
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteFeedBackground
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.feature.feed.FeedRefreshErrorBanner
import com.gitnote.app.feature.feed.feedErrorText
import com.gitnote.app.feature.feed.feedLoadMoreErrorText
import kotlinx.coroutines.launch

/**
 * 发现页纯 UI：顶部分类 tabs + 搜索图标，内容为双列瀑布流卡片。
 * 状态全部来自 [DiscoverUiState]，所有动作通过回调上抛。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DiscoverScreen(
  state: DiscoverUiState,
  customTags: List<DiscoverCategory>,
  onAddCustomTag: suspend (DiscoverCategory) -> AppResult<Unit>,
  onTranslateTag: suspend (String) -> AppResult<String>,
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
  val gridSavedState = rememberSaveableStateHolder()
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
              gridSavedState.SaveableStateProvider(state.category.key) {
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
    }
    GitNoteSnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier.align(Alignment.BottomCenter),
    )
  }
  if (showChannelDialog) {
    CategoryPickerDialog(
      title = stringResource(R.string.feed_channels_dialog_title),
      selected = state.homeChannels,
      customTags = customTags,
      onAddCustomTag = onAddCustomTag,
      onTranslateTag = onTranslateTag,
      showPinnedRecommendation = true,
      resetLabel = stringResource(R.string.feed_channels_reset),
      resetSelection = FeedQueries.DEFAULT_HOME_CHANNELS,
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
    modifier = Modifier.fillMaxWidth().background(GitNoteSurface).heightIn(min = 52.dp).padding(end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    LazyRow(
      modifier = Modifier.weight(1f),
      contentPadding = PaddingValues(start = 9.dp),
      horizontalArrangement = Arrangement.spacedBy(7.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      items(visibleTabs, key = { it.key }) { category ->
        val active = category == selected
        Box(
          modifier = Modifier.heightIn(min = 52.dp).selectable(
            selected = active,
            interactionSource = null,
            indication = null,
            role = Role.Tab,
            onClick = { onCategoryClick(category) },
          ).padding(horizontal = 4.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text(
            discoverCategoryLabel(category),
            color = if (active) GitNoteRed else GitNoteMuted,
            fontSize = 15.sp,
            lineHeight = 22.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
          )
          if (active) {
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp)
              .size(width = 18.dp, height = 2.dp).background(GitNoteRed, RoundedCornerShape(2.dp)))
          }
        }
      }
      item(key = "edit_channels") {
        GitNoteIconButton(
          icon = GitNoteIcons.Menu,
          contentDescription = stringResource(R.string.feed_channels_dialog_title),
          onClick = onEditChannels,
          iconSize = 21.dp,
        )
      }
    }
    GitNoteIconButton(
      icon = GitNoteIcons.Search,
      contentDescription = stringResource(R.string.feed_action_search),
      onClick = onSearchClick,
      tint = GitNoteInk,
      iconSize = 21.dp,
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
  onCardLongPress: (RepoCard) -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
) {
  val gridState = rememberLazyStaggeredGridState()
  val latestState by rememberUpdatedState(state)
  val latestOnLoadMore by rememberUpdatedState(onLoadMore)
  var handledTopTick by rememberSaveable { mutableLongStateOf(state.scrollToTopTick) }
  val loadGate = remember(gridState) { LoadMoreGate() }
  LaunchedEffect(state.scrollToTopTick) {
    if (handledTopTick != state.scrollToTopTick) {
      handledTopTick = state.scrollToTopTick
      loadGate.onGestureFinished()
      gridState.scrollToItem(0)
    }
  }
  LaunchedEffect(gridState) {
    gridState.interactionSource.interactions.collect { interaction ->
      when (interaction) {
        is DragInteraction.Start -> loadGate.onDragStarted()
        is DragInteraction.Cancel -> loadGate.onGestureFinished()
      }
    }
  }
  val scrollConnection = remember(gridState, loadGate) {
    object : NestedScrollConnection {
      override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        val forward = consumed.y + available.y < 0
        if (!loadGate.consume(forward, atBottom = !gridState.canScrollForward)) return Offset.Zero
        val current = latestState
        if (
          current.hasMore &&
            !current.isLoadingMore &&
            !current.isInitialLoading &&
            !current.isRefreshing &&
            !current.refreshInFlight &&
            current.loadMoreError == null
        ) {
          latestOnLoadMore()
        }
        return Offset.Zero
      }

      override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
        loadGate.onGestureFinished()
        return Velocity.Zero
      }
    }
  }
  val scope = rememberCoroutineScope()
  val showBackToTop by remember(gridState) {
    derivedStateOf { gridState.firstVisibleItemIndex >= 4 }
  }
  Box(Modifier.fillMaxSize()) {
    LazyVerticalStaggeredGrid(
    columns = StaggeredGridCells.Fixed(2),
    modifier = Modifier.fillMaxSize().nestedScroll(scrollConnection),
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
    AnimatedVisibility(
      visible = showBackToTop,
      modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 62.dp),
    ) {
      Surface(shape = RoundedCornerShape(24.dp), color = GitNoteSurface, shadowElevation = 4.dp) {
        GitNoteIconButton(
          icon = GitNoteIcons.ArrowUp,
          contentDescription = stringResource(R.string.feed_back_to_top),
          onClick = {
            loadGate.onGestureFinished()
            scope.launch { gridState.scrollToItem(0) }
          },
          iconSize = 19.dp,
        )
      }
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
