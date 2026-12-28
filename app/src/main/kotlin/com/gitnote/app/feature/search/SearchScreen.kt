package com.gitnote.app.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.githubAvatarUrl
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.DividerLine
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.OfflineBanner
import com.gitnote.app.core.designsystem.components.Pill
import com.gitnote.app.core.designsystem.components.PillTab
import com.gitnote.app.core.designsystem.components.PillTabStyle
import com.gitnote.app.core.designsystem.components.PrefetchImagesEffect
import com.gitnote.app.core.designsystem.components.RepoCardView
import com.gitnote.app.core.designsystem.components.StaleBanner
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteFeedBackground
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNotePlaceholder
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.Author

/**
 * 搜索页纯 UI。
 *
 * 顶部：返回 + 胶囊输入框（进入自动聚焦）+ “搜索”提交；第二行：仓库/作者范围 tabs。
 * 内容：未搜索时展示最近搜索（可清空）与建议词；仓库结果是双列卡片（分页 + 下拉刷新），
 * 作者结果是带封面的头像列表。所有状态来自 [SearchUiState]，动作通过回调上抛。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class, ExperimentalComposeUiApi::class)
@Composable
internal fun SearchScreen(
  state: SearchUiState,
  onBack: () -> Unit,
  onQueryChange: (String) -> Unit,
  onSubmit: () -> Unit,
  onTermClick: (String) -> Unit,
  onSelectMode: (SearchMode) -> Unit,
  onClearQuery: () -> Unit,
  onClearRecent: () -> Unit,
  onRefreshRepos: () -> Unit,
  onRetryRepos: () -> Unit,
  onRetryAuthors: () -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onBookmarkClick: (Long) -> Unit,
  onNoticeShown: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val focusRequester = remember { FocusRequester() }
  val keyboardController = LocalSoftwareKeyboardController.current
  val snackbarHostState = remember { SnackbarHostState() }
  val bookmarkFailedText = stringResource(R.string.feed_bookmark_failed)

  LaunchedEffect(state.bookmarkFailed) {
    if (state.bookmarkFailed) {
      snackbarHostState.showSnackbar(bookmarkFailedText)
      onNoticeShown()
    }
  }

  // 进入搜索页即聚焦输入框并弹出键盘（等首帧布局完成后再请求焦点，避免尚未挂载时抛异常）。
  LaunchedEffect(Unit) {
    withFrameNanos { }
    runCatching { focusRequester.requestFocus() }
    keyboardController?.show()
  }

  val focusAndShowKeyboard: () -> Unit = {
    runCatching { focusRequester.requestFocus() }
    keyboardController?.show()
  }

  // 仓库模式预取已加载卡片的封面与作者头像；作者模式预取作者结果头像。helper 内部按 URL 去重。
  val prefetchUrls =
    remember(state.mode, state.repoCards, state.authors) {
      if (state.mode == SearchMode.AUTHORS) {
        state.authors.mapNotNull { it.avatarUrl }
      } else {
        state.repoCards.flatMap { card ->
          listOfNotNull(card.repo.coverUrl, githubAvatarUrl(card.repo.ownerLogin))
        }
      }
    }
  PrefetchImagesEffect(prefetchUrls)

  Box(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    Column(modifier = Modifier.fillMaxSize().imePadding()) {
      SearchTopBar(
        query = state.query,
        mode = state.mode,
        onQueryChange = onQueryChange,
        onSubmit = {
          onSubmit()
          keyboardController?.hide()
        },
        onBack = onBack,
        onClearQuery = {
          onClearQuery()
          focusAndShowKeyboard()
        },
        focusRequester = focusRequester,
      )
      SearchModeTabs(mode = state.mode, onSelectMode = onSelectMode)
      Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
        when {
          !state.hasActiveSearch -> SearchHints(
            state = state,
            onTermClick = { term ->
              onTermClick(term)
              keyboardController?.hide()
            },
            onClearRecent = onClearRecent,
          )
          state.mode == SearchMode.REPOS -> SearchRepoResults(
            state = state,
            onRefresh = onRefreshRepos,
            onRetry = onRetryRepos,
            onLoadMore = onLoadMore,
            onRetryLoadMore = onRetryLoadMore,
            onRepoClick = onRepoClick,
            onAuthorClick = onAuthorClick,
            onAiClick = onAiClick,
            onBookmarkClick = onBookmarkClick,
            onResetSearch = {
              onClearQuery()
              focusAndShowKeyboard()
            },
          )
          else -> SearchAuthorResults(
            state = state,
            onAuthorClick = onAuthorClick,
            onRetry = onRetryAuthors,
            onResetSearch = {
              onClearQuery()
              focusAndShowKeyboard()
            },
          )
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
private fun SearchTopBar(
  query: String,
  mode: SearchMode,
  onQueryChange: (String) -> Unit,
  onSubmit: () -> Unit,
  onBack: () -> Unit,
  onClearQuery: () -> Unit,
  focusRequester: FocusRequester,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .background(GitNoteSurface)
        .padding(start = 2.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    GitNoteIconButton(
      icon = GitNoteIcons.Back,
      contentDescription = stringResource(R.string.gn_action_back),
      onClick = onBack,
      tint = GitNoteInk,
    )
    SearchInputField(
      query = query,
      mode = mode,
      onQueryChange = onQueryChange,
      onSubmit = onSubmit,
      onClearQuery = onClearQuery,
      focusRequester = focusRequester,
      modifier = Modifier.weight(1f),
    )
    Box(
      modifier =
        Modifier
          .heightIn(min = 44.dp)
          .clip(RoundedCornerShape(22.dp))
          .clickable(role = Role.Button, onClick = onSubmit)
          .padding(horizontal = 9.dp),
      contentAlignment = Alignment.Center,
    ) {
      Text(
        text = stringResource(R.string.feed_action_submit),
        color = GitNoteRed,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun SearchInputField(
  query: String,
  mode: SearchMode,
  onQueryChange: (String) -> Unit,
  onSubmit: () -> Unit,
  onClearQuery: () -> Unit,
  focusRequester: FocusRequester,
  modifier: Modifier = Modifier,
) {
  val hint =
    stringResource(
      if (mode == SearchMode.AUTHORS) {
        R.string.feed_search_placeholder_authors
      } else {
        R.string.feed_search_placeholder_repos
      },
    )
  val clearLabel = stringResource(R.string.feed_action_clear_input)
  val searchIconLabel = stringResource(R.string.feed_action_search)
  Row(
    modifier =
      modifier
        .height(40.dp)
        .clip(RoundedCornerShape(22.dp))
        .background(GitNoteSoft)
        .padding(start = 12.dp, end = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      imageVector = GitNoteIcons.Search,
      contentDescription = searchIconLabel,
      tint = GitNotePlaceholder,
      modifier = Modifier.size(18.dp),
    )
    Spacer(Modifier.width(5.dp))
    BasicTextField(
      value = query,
      onValueChange = onQueryChange,
      modifier =
        Modifier
          .weight(1f)
          .focusRequester(focusRequester)
          .semantics { contentDescription = hint },
      singleLine = true,
      textStyle = TextStyle(color = GitNoteInk, fontSize = 14.sp, lineHeight = 20.sp),
      cursorBrush = SolidColor(GitNoteRed),
      keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
      keyboardActions = KeyboardActions(onSearch = { onSubmit() }),
      decorationBox = { innerTextField ->
        Box(contentAlignment = Alignment.CenterStart) {
          if (query.isEmpty()) {
            Text(
              text = hint,
              color = GitNotePlaceholder,
              fontSize = 14.sp,
              lineHeight = 20.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          innerTextField()
        }
      },
    )
    if (query.isNotEmpty()) {
      GitNoteIconButton(
        icon = GitNoteIcons.Close,
        contentDescription = clearLabel,
        onClick = onClearQuery,
        tint = GitNotePlaceholder,
        iconSize = 17.dp,
        buttonSize = 32.dp,
      )
    } else {
      Spacer(Modifier.width(8.dp))
    }
  }
}

@Composable
private fun SearchModeTabs(mode: SearchMode, onSelectMode: (SearchMode) -> Unit) {
  Column(modifier = Modifier.fillMaxWidth().background(GitNoteSurface)) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
      SearchMode.entries.forEach { item ->
        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
          PillTab(
            text =
              stringResource(
                if (item == SearchMode.REPOS) {
                  R.string.feed_search_mode_repos
                } else {
                  R.string.feed_search_mode_authors
                },
              ),
            selected = item == mode,
            onClick = { onSelectMode(item) },
            style = PillTabStyle.UNDERLINE,
          )
        }
      }
    }
    DividerLine()
  }
}

@Composable
private fun SearchHints(
  state: SearchUiState,
  onTermClick: (String) -> Unit,
  onClearRecent: () -> Unit,
) {
  val suggestions =
    if (state.mode == SearchMode.AUTHORS) {
      listOf(
        stringResource(R.string.feed_search_suggestion_google),
        stringResource(R.string.feed_search_suggestion_torvalds),
        stringResource(R.string.feed_search_suggestion_jetbrains),
      )
    } else {
      listOf(
        stringResource(R.string.feed_search_suggestion_kotlin),
        stringResource(R.string.feed_search_suggestion_android),
        stringResource(R.string.feed_search_suggestion_ai),
        stringResource(R.string.feed_search_suggestion_rust),
        stringResource(R.string.feed_search_suggestion_cli),
      )
    }
  Column(
    modifier =
      Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(vertical = 8.dp),
  ) {
    if (state.recentSearches.isNotEmpty()) {
      Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
          Text(
            text = stringResource(R.string.feed_search_recent_title),
            color = GitNoteInk,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
          )
          GitNoteIconButton(
            icon = GitNoteIcons.Trash,
            contentDescription = stringResource(R.string.feed_search_recent_clear),
            onClick = onClearRecent,
            tint = GitNoteMuted,
            iconSize = 18.dp,
            buttonSize = 40.dp,
          )
        }
        Spacer(Modifier.height(4.dp))
        FlowRow(
          horizontalArrangement = Arrangement.spacedBy(10.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          state.recentSearches.forEach { term ->
            TermChip(text = term, onClick = { onTermClick(term) })
          }
        }
      }
    }
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp)) {
      Text(
        text = stringResource(R.string.feed_search_suggestions_title),
        color = GitNoteInk,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Bold,
      )
      Spacer(Modifier.height(12.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        suggestions.forEach { term ->
          TermChip(text = term, onClick = { onTermClick(term) })
        }
      }
    }
  }
}

@Composable
private fun TermChip(text: String, onClick: () -> Unit) {
  Pill(text = text, onClick = onClick)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchRepoResults(
  state: SearchUiState,
  onRefresh: () -> Unit,
  onRetry: () -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAuthorClick: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onBookmarkClick: (Long) -> Unit,
  onResetSearch: () -> Unit,
) {
  PullToRefreshBox(
    isRefreshing = state.isRefreshing,
    onRefresh = onRefresh,
    modifier = Modifier.fillMaxSize().background(GitNoteFeedBackground),
  ) {
    val repoError = state.repoError
    when {
      state.showRepoInitialLoading -> LoadingState(modifier = Modifier.fillMaxSize())
      state.repoCards.isEmpty() && repoError != null -> SearchScrollableMessage {
        ErrorState(message = searchErrorText(repoError), onRetry = onRetry)
      }
      state.repoCards.isEmpty() -> SearchScrollableMessage {
        EmptyState(
          title = stringResource(R.string.feed_search_empty_title),
          message = stringResource(R.string.feed_search_empty_message),
          actionLabel = stringResource(R.string.feed_search_empty_action),
          onAction = onResetSearch,
          icon = GitNoteIcons.Search,
        )
      }
      else -> {
        Column(modifier = Modifier.fillMaxSize()) {
          SearchStatusBanner(stale = state.stale, offline = state.offline)
          LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            state = rememberLazyGridState(),
            contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 6.dp, bottom = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            itemsIndexed(items = state.repoCards, key = { _, card -> card.repo.id }) { _, card ->
              RepoCardView(
                card = card,
                onClick = { onRepoClick(card.repo.id) },
                onAuthorClick = { onAuthorClick(card.repo.ownerLogin) },
                onBookmarkClick = { onBookmarkClick(card.repo.id) },
                onAiClick = { onAiClick(card.repo.id) },
              )
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
              SearchRepoFooter(
                hasMore = state.hasMore,
                isLoadingMore = state.isLoadingMore,
                refreshInFlight = state.repoRefreshInFlight,
                loadMoreFailed = state.loadMoreError != null,
                cardCount = state.repoCards.size,
                onLoadMore = onLoadMore,
                onRetryLoadMore = onRetryLoadMore,
              )
            }
          }
        }
      }
    }
  }
}

@Composable
private fun SearchRepoFooter(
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
      isLoadingMore || (hasMore && refreshInFlight) -> SearchLoadingMoreRow()
      hasMore -> {
        LaunchedEffect(cardCount, refreshInFlight) { onLoadMore() }
        SearchLoadingMoreRow()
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
private fun SearchLoadingMoreRow() {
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
private fun SearchAuthorResults(
  state: SearchUiState,
  onAuthorClick: (String) -> Unit,
  onRetry: () -> Unit,
  onResetSearch: () -> Unit,
) {
  val authorsError = state.authorsError
  Box(modifier = Modifier.fillMaxSize().background(GitNoteSurface)) {
    when {
      state.authorsLoading -> LoadingState(modifier = Modifier.fillMaxSize())
      authorsError != null -> SearchScrollableMessage {
        ErrorState(message = searchErrorText(authorsError), onRetry = onRetry)
      }
      state.authorsEmpty -> SearchScrollableMessage {
        EmptyState(
          title = stringResource(R.string.feed_search_empty_title),
          message = stringResource(R.string.feed_search_empty_message),
          actionLabel = stringResource(R.string.feed_search_empty_action),
          onAction = onResetSearch,
          icon = GitNoteIcons.Profile,
        )
      }
      else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(items = state.authors, key = { it.login }) { author ->
          AuthorRow(author = author, onClick = { onAuthorClick(author.login) })
        }
      }
    }
  }
}

@Composable
private fun AuthorRow(author: Author, onClick: () -> Unit) {
  val displayName = author.displayName?.takeIf { it.isNotBlank() } ?: author.login
  val openLabel = stringResource(R.string.feed_search_author_open, displayName)
  val publicRepos = author.publicRepos
  val subtitle =
    if (publicRepos != null) {
      stringResource(R.string.feed_search_author_repos, author.login, publicRepos)
    } else {
      stringResource(R.string.feed_search_author_handle, author.login)
    }
  Column(modifier = Modifier.fillMaxWidth().background(GitNoteSurface)) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
          .padding(horizontal = 16.dp, vertical = 14.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      CoverArt(
        url = author.avatarUrl,
        title = displayName,
        modifier = Modifier.size(48.dp),
        shape = CircleShape,
      )
      Spacer(Modifier.width(12.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = displayName,
          color = GitNoteInk,
          fontSize = 16.sp,
          lineHeight = 22.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(3.dp))
        Text(
          text = subtitle,
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 17.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
      Spacer(Modifier.width(8.dp))
      Icon(
        imageVector = GitNoteIcons.Next,
        contentDescription = null,
        tint = GitNotePlaceholder,
        modifier = Modifier.size(18.dp),
      )
    }
    DividerLine(modifier = Modifier.padding(horizontal = 16.dp))
  }
}

@Composable
private fun SearchStatusBanner(stale: Boolean, offline: Boolean, modifier: Modifier = Modifier) {
  when {
    offline -> OfflineBanner(modifier = modifier, text = stringResource(R.string.feed_banner_offline))
    stale -> StaleBanner(modifier = modifier, text = stringResource(R.string.feed_banner_stale))
  }
}

@Composable
private fun SearchScrollableMessage(content: @Composable () -> Unit) {
  Column(
    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    content()
  }
}

@Composable
private fun searchErrorText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.feed_error_offline)
    AppError.Timeout -> stringResource(R.string.feed_error_timeout)
    is AppError.RateLimited -> stringResource(R.string.feed_error_rate_limited)
    AppError.Unauthorized -> stringResource(R.string.feed_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.feed_error_not_found)
    is AppError.Http -> stringResource(R.string.feed_error_http, error.code)
    else -> stringResource(R.string.feed_error_unknown)
  }
