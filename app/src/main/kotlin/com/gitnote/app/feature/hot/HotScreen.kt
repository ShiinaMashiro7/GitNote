package com.gitnote.app.feature.hot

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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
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
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.HotPeriod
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
 * 热门页纯 UI：顶部 4 个时间榜 tabs + 搜索图标，内容为行优先双列排名卡。
 * 排名徽标 01/02 叠加在卡片左上角；不展示任何虚假增长数字。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HotScreen(
  state: HotUiState,
  onPeriodClick: (HotPeriod) -> Unit,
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
      HotTopBar(selected = state.period, onPeriodClick = onPeriodClick, onSearchClick = onSearchClick)
      PullToRefreshBox(
        isRefreshing = state.isRefreshing,
        onRefresh = onRefresh,
        modifier = Modifier.fillMaxWidth().weight(1f).background(GitNoteFeedBackground),
      ) {
        when {
          state.showSkeleton -> HotSkeleton()
          state.cards.isEmpty() && state.error != null -> HotScrollableMessage {
            ErrorState(message = hotErrorText(state.error), onRetry = onRetry)
          }
          state.cards.isEmpty() -> {
            val isAllPeriod = state.period == HotPeriod.ALL
            HotScrollableMessage {
              EmptyState(
                title = stringResource(R.string.feed_hot_empty_title),
                message = stringResource(R.string.feed_hot_empty_message),
                actionLabel =
                  stringResource(
                    if (isAllPeriod) R.string.feed_hot_empty_retry else R.string.feed_hot_empty_action,
                  ),
                onAction = {
                  if (isAllPeriod) onRetry() else onPeriodClick(HotPeriod.ALL)
                },
                icon = GitNoteIcons.Hot,
              )
            }
          }
          else -> {
            Column(modifier = Modifier.fillMaxSize()) {
              HotStatusBanner(stale = state.stale, offline = state.offline)
              HotGrid(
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
private fun HotTopBar(
  selected: HotPeriod,
  onPeriodClick: (HotPeriod) -> Unit,
  onSearchClick: () -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().background(GitNoteSurface).heightIn(min = 52.dp).padding(start = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
      HotPeriod.entries.forEach { period ->
        Box(
          modifier = Modifier.weight(1f),
          contentAlignment = Alignment.Center,
        ) {
          PillTab(
            text = hotPeriodLabel(period),
            selected = period == selected,
            onClick = { onPeriodClick(period) },
            style = PillTabStyle.UNDERLINE,
          )
        }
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
private fun HotGrid(
  state: HotUiState,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onBookmarkClick: (Long) -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
) {
  LazyVerticalGrid(
    columns = GridCells.Fixed(2),
    modifier = Modifier.fillMaxSize(),
    state = rememberLazyGridState(),
    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    // LazyVerticalGrid 默认行优先：索引 0/1 为第一行（01/02），2/3 为第二行（03/04）。
    itemsIndexed(items = state.cards, key = { _, card -> card.repo.id }) { index, card ->
      Box(modifier = Modifier.fillMaxWidth()) {
        RepoCardView(
          // “有更新”属于收藏/Star 的更新追踪语义，榜单里不展示，避免与 01/02 排名徽标重叠。
          card = card.copy(hasUpdate = false),
          onClick = { onRepoClick(card.repo.id) },
          onAuthorClick = { onAuthorClick(card.repo.ownerLogin) },
          onBookmarkClick = { onBookmarkClick(card.repo.id) },
          onAiClick = { onAiClick(card.repo.id) },
        )
        RankBadge(position = index + 1, modifier = Modifier.align(Alignment.TopStart))
      }
    }
    item(span = { GridItemSpan(maxLineSpan) }) {
      HotFooter(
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

/**
 * 排名徽标：01/02/...，不依赖卡片内部布局，叠加在卡片左上角。
 * 第 1 名珊瑚红、第 2 名橙红、第 3 名橙黄、其余半透明深色。
 */
@Composable
private fun RankBadge(position: Int, modifier: Modifier = Modifier) {
  val background =
    when (position) {
      1 -> GitNoteRed
      2 -> Color(0xFFF76B3A)
      3 -> Color(0xFFEE9928)
      else -> Color(0xBA161826)
    }
  val rankLabel = stringResource(R.string.feed_rank_label, position)
  Box(
    modifier =
      modifier
        .padding(9.dp)
        .heightIn(min = 28.dp)
        .widthIn(min = 32.dp)
        .clip(RoundedCornerShape(9.dp))
        .background(background)
        .padding(horizontal = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = hotRankText(position),
      color = Color.White,
      fontSize = 16.sp,
      lineHeight = 20.sp,
      fontWeight = FontWeight.Bold,
      fontStyle = FontStyle.Italic,
      maxLines = 1,
      modifier = Modifier.semantics { contentDescription = rankLabel },
    )
  }
}

@Composable
private fun HotFooter(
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
      isLoadingMore || (hasMore && refreshInFlight) -> HotLoadingMoreRow()
      hasMore -> {
        LaunchedEffect(cardCount, refreshInFlight) { onLoadMore() }
        HotLoadingMoreRow()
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
private fun HotLoadingMoreRow() {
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

@Composable
private fun HotStatusBanner(stale: Boolean, offline: Boolean, modifier: Modifier = Modifier) {
  when {
    offline -> OfflineBanner(modifier = modifier, text = stringResource(R.string.feed_banner_offline))
    stale -> StaleBanner(modifier = modifier, text = stringResource(R.string.feed_banner_stale))
  }
}

@Composable
private fun HotScrollableMessage(content: @Composable () -> Unit) {
  Column(
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    content()
  }
}

@Composable
private fun HotSkeleton(modifier: Modifier = Modifier) {
  val loadingLabel = stringResource(R.string.feed_loading)
  val transition = rememberInfiniteTransition(label = "hotSkeleton")
  val blockAlpha by transition.animateFloat(
    initialValue = 0.4f,
    targetValue = 1f,
    animationSpec = infiniteRepeatable(tween(durationMillis = 800), RepeatMode.Reverse),
    label = "hotSkeletonAlpha",
  )
  val blockColor = GitNoteLine.copy(alpha = blockAlpha)
  LazyVerticalGrid(
    columns = GridCells.Fixed(2),
    modifier = modifier.fillMaxSize().semantics { contentDescription = loadingLabel },
    contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
  ) {
    items(count = 6) {
      Column(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp)).background(GitNoteSurface)) {
        Box(modifier = Modifier.fillMaxWidth().height(158.dp).background(blockColor))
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
  }
}

@Composable
private fun hotPeriodLabel(period: HotPeriod): String =
  stringResource(
    when (period) {
      HotPeriod.TODAY -> R.string.feed_period_today
      HotPeriod.WEEK -> R.string.feed_period_week
      HotPeriod.MONTH -> R.string.feed_period_month
      HotPeriod.ALL -> R.string.feed_period_all
    },
  )

@Composable
private fun hotErrorText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.feed_error_offline)
    AppError.Timeout -> stringResource(R.string.feed_error_timeout)
    is AppError.RateLimited -> stringResource(R.string.feed_error_rate_limited)
    AppError.Unauthorized -> stringResource(R.string.feed_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.feed_error_not_found)
    is AppError.Http -> stringResource(R.string.feed_error_http, error.code)
    else -> stringResource(R.string.feed_error_unknown)
  }
