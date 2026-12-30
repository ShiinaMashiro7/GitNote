package com.gitnote.app.feature.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.GitNoteSnackbarHost
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.OfflineBanner
import com.gitnote.app.core.designsystem.components.Pill
import com.gitnote.app.core.designsystem.components.PillTab
import com.gitnote.app.core.designsystem.components.PillTabStyle
import com.gitnote.app.core.designsystem.components.StaleBanner
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMeta
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNotePlaceholder
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * Library 导航入口：取得 [LibraryViewModel] 并连接回调。
 *
 * 只填满父容器，不显示底部导航、不额外添加安全区 padding（由应用根 Scaffold 处理）。
 *
 * @param repository 唯一数据入口；页面数据由 observeSavedRepos / observeStarRepos / observeAccount 驱动。
 * @param onRepoClick 点击项目（封面 / 标题 / 描述）进入详情。
 * @param onAuthorClick 点击作者进入作者主页。
 * @param onAiClick 点击“AI 速览”入口。
 * @param onRequireLogin 游客在 GitHub Star 来源点击“连接 GitHub”。
 */
@Composable
fun LibraryRoute(
  repository: GitNoteRepository,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onRequireLogin: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: LibraryViewModel = viewModel(factory = LibraryViewModel.factory(repository))
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  LibraryScreen(
    uiState = uiState,
    onSourceSelected = viewModel::selectSource,
    onQueryChange = viewModel::updateQuery,
    onSortSelected = viewModel::selectSort,
    onUpdatesOnlyChange = viewModel::setUpdatesOnly,
    onClearFilters = viewModel::clearFilters,
    onRefresh = viewModel::onRefresh,
    onRetryLoad = viewModel::retryLoad,
    onToggleSaved = viewModel::toggleSaved,
    onNoticeShown = viewModel::onNoticeShown,
    onRepoClick = onRepoClick,
    onAuthorClick = onAuthorClick,
    onAiClick = onAiClick,
    onRequireLogin = onRequireLogin,
    modifier = modifier,
  )
}

/**
 * Library 的纯 UI：由 [LibraryUiState] 与回调驱动，便于预览与 Compose UI 测试。
 */
@Composable
fun LibraryScreen(
  uiState: LibraryUiState,
  onSourceSelected: (LibrarySource) -> Unit,
  onQueryChange: (String) -> Unit,
  onSortSelected: (LibrarySortKey) -> Unit,
  onUpdatesOnlyChange: (Boolean) -> Unit,
  onClearFilters: () -> Unit,
  onRefresh: () -> Unit,
  onRetryLoad: () -> Unit,
  onToggleSaved: (RepoCard) -> Unit,
  onNoticeShown: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onRequireLogin: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val current = uiState.current
  val refreshError = uiState.refreshError?.takeUnless { it is AppError.Cancelled }
  val loggedIn = uiState.isLoggedIn
  val showSourceControls = uiState.source == LibrarySource.SAVED || loggedIn
  val showRefresh = showSourceControls

  val snackbarHostState = remember { SnackbarHostState() }
  val topSnackbarHostState = remember { SnackbarHostState() }
  val noticeText = libraryNoticeText(uiState.notice)
  LaunchedEffect(uiState.notice) {
    val notice = uiState.notice
    if (notice != null && noticeText != null) {
      // 刷新结果在顶部提示（有更新 / 已是最新）；收藏失败等仍需用户注意的操作保留底部提示。
      val host =
        if (notice is LibraryNotice.UpdatesAvailable || notice is LibraryNotice.Refreshed) {
          topSnackbarHostState
        } else {
          snackbarHostState
        }
      host.showSnackbar(noticeText)
      onNoticeShown()
    }
  }

  Box(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    Column(modifier = Modifier.fillMaxSize()) {
      LibraryHeader(
        uiState = uiState,
        showRefresh = showRefresh,
        onSourceSelected = onSourceSelected,
        onRefresh = onRefresh,
      )

      if (uiState.source == LibrarySource.STAR && loggedIn) {
        val account = uiState.account.valueOrNull()
        if (account != null) {
          LibraryAccountRow(login = account.login)
        }
      }

      if (showSourceControls) {
        LibrarySearchField(
          query = current.query,
          onQueryChange = onQueryChange,
          placeholder =
            stringResource(
              if (uiState.source == LibrarySource.SAVED) {
                R.string.library_search_saved_placeholder
              } else {
                R.string.library_search_star_placeholder
              },
            ),
        )
        LibraryFilterRow(
          updatesOnly = current.updatesOnly,
          updateCount = current.cards.valueOrNull()?.let { libraryUpdateCount(it) } ?: 0,
          sort = current.sort,
          sortKeys = sortKeysFor(uiState.source),
          onUpdatesOnlyChange = onUpdatesOnlyChange,
          onSortSelected = onSortSelected,
        )
      }

      if (showSourceControls) {
        ActiveSource(
          uiState = uiState,
          refreshError = refreshError,
          onRefresh = onRefresh,
          onRetryLoad = onRetryLoad,
          onClearFilters = onClearFilters,
          onToggleSaved = onToggleSaved,
          onRepoClick = onRepoClick,
          onAuthorClick = onAuthorClick,
          onAiClick = onAiClick,
        )
      } else {
        // GitHub Star 来源但尚未登录（或账号仍在加载 / 失败）。
        when (val account = uiState.account) {
          Observed.Loading -> ScrollableStateContainer { LoadingState() }
          is Observed.Failed ->
            ScrollableStateContainer {
              ErrorState(
                message = libraryErrorStateText(account.error),
                onRetry = onRetryLoad,
              )
            }
          is Observed.Loaded ->
            ScrollableStateContainer {
              EmptyState(
                icon = GitNoteIcons.GitHub,
                title = stringResource(R.string.library_guest_title),
                message = stringResource(R.string.library_guest_message),
                actionLabel = stringResource(R.string.library_guest_action),
                onAction = onRequireLogin,
              )
            }
        }
      }
    }
    GitNoteSnackbarHost(
      hostState = topSnackbarHostState,
      modifier = Modifier.align(Alignment.TopCenter),
    )
    GitNoteSnackbarHost(
      hostState = snackbarHostState,
      modifier = Modifier.align(Alignment.BottomCenter),
    )
  }
}

@Composable
private fun ActiveSource(
  uiState: LibraryUiState,
  refreshError: AppError?,
  onRefresh: () -> Unit,
  onRetryLoad: () -> Unit,
  onClearFilters: () -> Unit,
  onToggleSaved: (RepoCard) -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
) {
  val current = uiState.current
  val cards = current.cards
  val loadedCards = cards.valueOrNull()

  // Star 列表为空且刷新失败时，用整块错误态说明“未能加载”，不展示“还没有公开的 Star”这类可能失真的空态。
  val emptyFailureText =
    if (
      uiState.source == LibrarySource.STAR &&
      loadedCards != null &&
      loadedCards.isEmpty() &&
      refreshError != null
    ) {
      libraryErrorStateText(refreshError)
    } else {
      null
    }
  val bannerText =
    if (refreshError != null && emptyFailureText == null) {
      libraryRefreshErrorText(refreshError)
    } else {
      null
    }

  if (bannerText != null) {
    val retry = stringResource(R.string.gn_action_retry)
    if (refreshError is AppError.Offline) {
      OfflineBanner(text = bannerText, actionLabel = retry, onAction = onRetryLoad)
    } else {
      StaleBanner(text = bannerText, actionLabel = retry, onAction = onRetryLoad)
    }
  }

  PullToRefreshContent(
    isRefreshing = uiState.isRefreshing,
    onRefresh = onRefresh,
    onRetryLoad = onRetryLoad,
    cards = cards,
    emptyFailureText = emptyFailureText,
    updatesOnly = current.updatesOnly,
    query = current.query,
    sort = current.sort,
    source = uiState.source,
    onClearFilters = onClearFilters,
    onToggleSaved = onToggleSaved,
    onRepoClick = onRepoClick,
    onAuthorClick = onAuthorClick,
    onAiClick = onAiClick,
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PullToRefreshContent(
  isRefreshing: Boolean,
  onRefresh: () -> Unit,
  onRetryLoad: () -> Unit,
  cards: Observed<List<RepoCard>>,
  emptyFailureText: String?,
  updatesOnly: Boolean,
  query: String,
  sort: LibrarySort,
  source: LibrarySource,
  onClearFilters: () -> Unit,
  onToggleSaved: (RepoCard) -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
) {
  PullToRefreshBox(
    isRefreshing = isRefreshing,
    onRefresh = onRefresh,
    modifier = Modifier.fillMaxSize(),
    // 下拉手势仍可用；加载状态只由顶栏右上角的刷新图标展示，避免中间再出现一个指示器。
    indicator = {},
  ) {
    when (cards) {
      Observed.Loading -> ScrollableStateContainer { LoadingState() }
      is Observed.Failed ->
        ScrollableStateContainer {
          ErrorState(
            message = libraryErrorStateText(cards.error),
            onRetry = onRetryLoad,
          )
        }
      is Observed.Loaded ->
        LoadedLibraryContent(
          cards = cards.value,
          emptyFailureText = emptyFailureText,
          updatesOnly = updatesOnly,
          query = query,
          sort = sort,
          source = source,
          onRefresh = onRefresh,
          onRetryLoad = onRetryLoad,
          onClearFilters = onClearFilters,
          onToggleSaved = onToggleSaved,
          onRepoClick = onRepoClick,
          onAuthorClick = onAuthorClick,
          onAiClick = onAiClick,
        )
    }
  }
}

@Composable
private fun LoadedLibraryContent(
  cards: List<RepoCard>,
  emptyFailureText: String?,
  updatesOnly: Boolean,
  query: String,
  sort: LibrarySort,
  source: LibrarySource,
  onRefresh: () -> Unit,
  onRetryLoad: () -> Unit,
  onClearFilters: () -> Unit,
  onToggleSaved: (RepoCard) -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
) {
  val visible =
    remember(cards, query, sort, updatesOnly) {
      filterAndSortLibrary(
        cards = cards,
        query = query,
        sort = sort,
        updatesOnly = updatesOnly,
      )
    }

  if (visible.isNotEmpty()) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
      items(items = visible, key = { it.repo.id }) { card ->
        LibraryRow(
          card = card,
          showStarStatus = source == LibrarySource.STAR,
          onClick = { onRepoClick(card.repo.id) },
          onAuthorClick = { onAuthorClick(card.repo.ownerLogin) },
          onBookmarkClick = { onToggleSaved(card) },
          onAiClick = { onAiClick(card.repo.id) },
        )
        DividerLineInset()
      }
      item(key = "library-list-footer") { Spacer(Modifier.height(16.dp)) }
    }
    return
  }

  // 空列表 / 无结果。
  when {
    cards.isEmpty() && emptyFailureText != null ->
      ScrollableStateContainer {
        ErrorState(message = emptyFailureText, onRetry = onRetryLoad)
      }
    cards.isEmpty() ->
      ScrollableStateContainer {
        EmptyState(
          icon = if (source == LibrarySource.SAVED) GitNoteIcons.Saved else GitNoteIcons.Star,
          title =
            stringResource(
              if (source == LibrarySource.SAVED) {
                R.string.library_empty_saved_title
              } else {
                R.string.library_empty_star_title
              },
            ),
          message =
            stringResource(
              if (source == LibrarySource.SAVED) {
                R.string.library_empty_saved_message
              } else {
                R.string.library_empty_star_message
              },
            ),
        )
      }
    query.isNotBlank() ->
      ScrollableStateContainer {
        EmptyState(
          icon = GitNoteIcons.Search,
          title = stringResource(R.string.library_empty_search_title),
          message =
            stringResource(
              if (updatesOnly) {
                R.string.library_empty_search_with_updates_message
              } else {
                R.string.library_empty_search_message
              },
            ),
          actionLabel = stringResource(R.string.library_action_clear_filters),
          onAction = onClearFilters,
        )
      }
    else ->
      ScrollableStateContainer {
        EmptyState(
          icon = GitNoteIcons.Check,
          title = stringResource(R.string.library_empty_updates_title),
          message = stringResource(R.string.library_empty_updates_message),
          actionLabel = stringResource(R.string.library_action_show_all),
          onAction = onClearFilters,
        )
      }
  }
}

@Composable
private fun DividerLineInset() {
  Box(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 14.dp)
        .height(1.dp)
        .background(GitNoteLine),
  )
}

@Composable
private fun ScrollableStateContainer(content: @Composable ColumnScope.() -> Unit) {
  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState()),
    horizontalAlignment = Alignment.CenterHorizontally,
    content = content,
  )
}

// ---------------------------------------------------------------------------
// 顶栏 / 搜索 / 筛选 / 排序
// ---------------------------------------------------------------------------

@Composable
private fun LibraryHeader(
  uiState: LibraryUiState,
  showRefresh: Boolean,
  onSourceSelected: (LibrarySource) -> Unit,
  onRefresh: () -> Unit,
) {
  val savedCount = uiState.saved.cards.valueOrNull()?.size
  val starCount = uiState.star.cards.valueOrNull()?.size
  val loadingLabel = stringResource(R.string.library_refreshing_description)

  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .heightIn(min = 52.dp)
        .padding(start = 10.dp, end = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      modifier =
        Modifier
          .weight(1f)
          .horizontalScroll(rememberScrollState()),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(18.dp),
    ) {
      PillTab(
        text = stringResource(R.string.library_source_saved),
        selected = uiState.source == LibrarySource.SAVED,
        onClick = { onSourceSelected(LibrarySource.SAVED) },
        badge = savedCount,
        style = PillTabStyle.UNDERLINE,
      )
      PillTab(
        text = stringResource(R.string.library_source_star),
        selected = uiState.source == LibrarySource.STAR,
        onClick = { onSourceSelected(LibrarySource.STAR) },
        // 未连接 GitHub 时不显示 Star 数量（没有可信的 Star 列表）。
        badge = if (uiState.isLoggedIn) starCount else null,
        style = PillTabStyle.UNDERLINE,
      )
    }
    if (showRefresh) {
      if (uiState.isRefreshing) {
        Box(
          modifier = Modifier.size(44.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator(
            modifier =
              Modifier
                .size(18.dp)
                .semantics { contentDescription = loadingLabel },
            color = GitNoteRed,
            strokeWidth = 2.dp,
          )
        }
      } else {
        GitNoteIconButton(
          icon = GitNoteIcons.Refresh,
          contentDescription = stringResource(R.string.library_action_refresh),
          onClick = onRefresh,
        )
      }
    } else {
      Spacer(Modifier.width(6.dp))
    }
  }
}

@Composable
private fun LibraryAccountRow(login: String) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(start = 14.dp, end = 14.dp, bottom = 2.dp),
    verticalAlignment = Alignment.CenterVertically,
    horizontalArrangement = Arrangement.spacedBy(6.dp),
  ) {
    Icon(
      imageVector = GitNoteIcons.GitHub,
      contentDescription = null,
      tint = GitNoteMeta,
      modifier = Modifier.size(14.dp),
    )
    Text(
      text = stringResource(R.string.library_account_connected, login),
      color = GitNoteMeta,
      fontSize = 12.sp,
      lineHeight = 17.sp,
      maxLines = 1,
    )
  }
}

@Composable
private fun LibrarySearchField(
  query: String,
  onQueryChange: (String) -> Unit,
  placeholder: String,
) {
  val clearLabel = stringResource(R.string.library_search_clear)
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 4.dp)
        .heightIn(min = 38.dp)
        .clip(RoundedCornerShape(22.dp))
        .background(GitNoteSoft)
        .padding(start = 12.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = GitNoteIcons.Search,
      contentDescription = null,
      tint = GitNotePlaceholder,
      modifier = Modifier.size(17.dp),
    )
    Spacer(Modifier.width(6.dp))
    Box(modifier = Modifier.weight(1f)) {
      if (query.isEmpty()) {
        Text(
          text = placeholder,
          color = GitNotePlaceholder,
          fontSize = 14.sp,
          lineHeight = 20.sp,
          maxLines = 1,
        )
      }
      BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        textStyle = TextStyle(color = GitNoteInk, fontSize = 14.sp, lineHeight = 20.sp),
        cursorBrush = SolidColor(GitNoteRed),
        modifier = Modifier.fillMaxWidth(),
      )
    }
    if (query.isNotEmpty()) {
      GitNoteIconButton(
        icon = GitNoteIcons.Close,
        contentDescription = clearLabel,
        onClick = { onQueryChange("") },
        tint = GitNoteMuted,
        buttonSize = 32.dp,
        iconSize = 16.dp,
      )
    } else {
      Spacer(Modifier.width(8.dp))
    }
  }
}

@Composable
private fun LibraryFilterRow(
  updatesOnly: Boolean,
  updateCount: Int,
  sort: LibrarySort,
  sortKeys: List<LibrarySortKey>,
  onUpdatesOnlyChange: (Boolean) -> Unit,
  onSortSelected: (LibrarySortKey) -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Row(
      modifier =
        Modifier
          .weight(1f)
          .horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Pill(
        text = stringResource(R.string.library_filter_all),
        selected = !updatesOnly,
        onClick = { onUpdatesOnlyChange(false) },
      )
      Pill(
        text =
          if (updateCount > 0) {
            stringResource(R.string.library_filter_updates_with_count, updateCount)
          } else {
            stringResource(R.string.library_filter_updates)
          },
        selected = updatesOnly,
        onClick = { onUpdatesOnlyChange(true) },
      )
    }
    Spacer(Modifier.width(8.dp))
    LibrarySortChip(
      sort = sort,
      sortKeys = sortKeys,
      onSortSelected = onSortSelected,
    )
  }
}

@Composable
private fun LibrarySortChip(
  sort: LibrarySort,
  sortKeys: List<LibrarySortKey>,
  onSortSelected: (LibrarySortKey) -> Unit,
) {
  var expanded by remember { mutableStateOf(false) }
  val label = librarySortLabel(sort.key)
  val direction = libraryDirectionLabel(sort.descending)
  val description = stringResource(R.string.library_sort_description, label, direction)
  val openLabel = stringResource(R.string.library_sort_open)

  Box {
    Row(
      modifier =
        Modifier
          .heightIn(min = 34.dp)
          .clip(RoundedCornerShape(18.dp))
          .clickable(role = Role.Button, onClickLabel = openLabel, onClick = { expanded = true })
          .semantics { contentDescription = description }
          .padding(horizontal = 6.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = GitNoteIcons.Sort,
        contentDescription = null,
        tint = GitNoteRed,
        modifier = Modifier.size(15.dp),
      )
      Spacer(Modifier.width(4.dp))
      Text(
        text = label,
        color = GitNoteRed,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
      Spacer(Modifier.width(2.dp))
      Icon(
        imageVector = if (sort.descending) GitNoteIcons.ArrowDown else GitNoteIcons.ArrowUp,
        contentDescription = null,
        tint = GitNoteRed,
        modifier = Modifier.size(13.dp),
      )
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      sortKeys.forEach { key ->
        val selected = key == sort.key
        DropdownMenuItem(
          text = {
            Text(
              text =
                if (selected) {
                  stringResource(R.string.library_sort_option_selected, librarySortLabel(key), direction)
                } else {
                  librarySortLabel(key)
                },
              color = if (selected) GitNoteRed else GitNoteInk,
              fontSize = 14.sp,
              lineHeight = 20.sp,
              fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
          },
          trailingIcon =
            if (selected) {
              {
                Icon(
                  imageVector = GitNoteIcons.Check,
                  contentDescription = null,
                  tint = GitNoteRed,
                  modifier = Modifier.size(18.dp),
                )
              }
            } else {
              null
            },
          onClick = {
            expanded = false
            onSortSelected(key)
          },
        )
      }
      DropdownMenuItem(
        text = {
          Text(
            text = stringResource(R.string.library_sort_hint),
            color = GitNoteMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
          )
        },
        onClick = {},
        enabled = false,
      )
    }
  }
}

@Composable
private fun librarySortLabel(key: LibrarySortKey): String =
  when (key) {
    LibrarySortKey.SAVED_AT -> stringResource(R.string.library_sort_saved_at)
    LibrarySortKey.UPDATED_AT -> stringResource(R.string.library_sort_updated_at)
    LibrarySortKey.STARS -> stringResource(R.string.library_sort_stars)
    LibrarySortKey.NAME -> stringResource(R.string.library_sort_name)
  }

@Composable
private fun libraryDirectionLabel(descending: Boolean): String =
  stringResource(
    if (descending) R.string.library_sort_descending else R.string.library_sort_ascending,
  )

// ---------------------------------------------------------------------------
// 错误 / 提示文案映射
// ---------------------------------------------------------------------------

/** 刷新失败但保留旧数据时的提示条文案；Canceled 不提示。 */
@Composable
private fun libraryRefreshErrorText(error: AppError): String? =
  when (error) {
    AppError.Cancelled -> null
    AppError.Offline -> stringResource(R.string.library_error_offline)
    AppError.Timeout -> stringResource(R.string.library_error_timeout)
    AppError.Unauthorized -> stringResource(R.string.library_error_unauthorized)
    is AppError.RateLimited -> stringResource(R.string.library_error_rate_limited)
    is AppError.Http -> stringResource(R.string.library_error_http)
    else -> stringResource(R.string.library_error_generic)
  }

/** 整块错误态（没有可展示的旧数据）时的文案。 */
@Composable
private fun libraryErrorStateText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.library_error_offline_retry)
    AppError.Timeout -> stringResource(R.string.library_error_timeout_retry)
    AppError.Unauthorized -> stringResource(R.string.library_error_unauthorized_retry)
    is AppError.RateLimited -> stringResource(R.string.library_error_rate_limited_retry)
    is AppError.Http -> stringResource(R.string.library_error_http_retry)
    else -> stringResource(R.string.library_error_generic_retry)
  }

@Composable
private fun libraryNoticeText(notice: LibraryNotice?): String? =
  when (notice) {
    null -> null
    LibraryNotice.SaveFailed -> stringResource(R.string.library_notice_save_failed)
    is LibraryNotice.UpdatesAvailable ->
      stringResource(R.string.library_notice_updates_available, notice.count)
    LibraryNotice.Refreshed -> stringResource(R.string.library_notice_refreshed)
  }
