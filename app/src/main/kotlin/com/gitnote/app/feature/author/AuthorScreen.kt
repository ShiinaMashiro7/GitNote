package com.gitnote.app.feature.author

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.githubAvatarUrl
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.IconTextButton
import com.gitnote.app.core.designsystem.components.LanguageLabel
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.OfflineBanner
import com.gitnote.app.core.designsystem.components.PillTab
import com.gitnote.app.core.designsystem.components.PrefetchImagesEffect
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.components.StaleBanner
import com.gitnote.app.core.designsystem.components.Tag
import com.gitnote.app.core.designsystem.format.formatStars
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNotePlaceholder
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSubtle
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.designsystem.theme.GitNoteTabUnselected
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.RepoCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 作者主页纯 UI：不访问仓库，只消费 [AuthorUiState] 与回调。
 * 根 Column 填满父容器；安全区 padding 由应用根 Scaffold 处理，这里不重复添加。
 */
@Composable
fun AuthorScreen(
  state: AuthorUiState,
  onBack: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onAiClick: (Long) -> Unit,
  onQueryChange: (String) -> Unit,
  onLanguageSelect: (String?) -> Unit,
  onSortSelect: (AuthorSortTab) -> Unit,
  onClearFilters: () -> Unit,
  onRetry: () -> Unit,
  onLoadMore: () -> Unit,
  onRetryLoadMore: () -> Unit,
  onRetryProfile: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val visibleRepos = remember(state.repos, state.query, state.language, state.sort) { state.visibleRepos }
  val languages = remember(state.repos) { state.languages }

  // 预取作者头像 + 可见仓库列表的封面与 owner 头像；随数据/筛选变化增量处理，helper 内部按 URL 去重。
  val prefetchUrls =
    remember(visibleRepos, state.author?.avatarUrl) {
      buildList {
        state.author?.avatarUrl?.let { add(it) }
        visibleRepos.forEach { card ->
          addAll(listOfNotNull(card.repo.coverUrl, githubAvatarUrl(card.repo.ownerLogin)))
        }
      }
    }
  PrefetchImagesEffect(prefetchUrls)

  val headerDescription = stringResource(R.string.author_title)

  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(title = headerDescription, onBack = onBack)
    LazyColumn(
      modifier = Modifier.fillMaxSize(),
      contentPadding = PaddingValues(bottom = 24.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item(key = "author-header") {
        AuthorHeader(
          author = state.author,
          login = state.login,
          profileLoading = state.profileLoading,
          profileFailed = state.profileFailed,
          profileError = state.profileError,
          onRetryProfile = onRetryProfile,
          modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
      }

      if (state.repos.isNotEmpty() && state.refreshFailed) {
        item(key = "author-banner") {
          val retry = stringResource(R.string.gn_action_retry)
          if (state.refreshError is AppError.Offline) {
            OfflineBanner(
              text = stringResource(R.string.author_cached_offline),
              actionLabel = retry,
              onAction = onRetry,
            )
          } else {
            val error = state.refreshError
            StaleBanner(
              text = when (error) {
                AppError.Timeout -> stringResource(R.string.author_cached_timeout)
                is AppError.RateLimited, AppError.Unauthorized, is AppError.Http ->
                  stringResource(R.string.author_cached_with_reason, authorErrorMessage(error))
                else -> stringResource(R.string.author_cached_stale)
              },
              actionLabel = retry,
              onAction = onRetry,
            )
          }
        }
      }

      if (state.repos.isEmpty()) {
        when {
          !state.initialLoadDone -> item(key = "author-loading") { LoadingState() }
          state.refreshFailed ->
            item(key = "author-error") {
              ErrorState(
                message = authorErrorMessage(state.refreshError),
                onRetry = onRetry,
              )
            }
          else ->
            item(key = "author-empty") {
              EmptyState(
                title = stringResource(R.string.author_empty_title),
                message = stringResource(R.string.author_empty_message),
                actionLabel = stringResource(R.string.author_empty_refresh),
                onAction = onRetry,
                icon = GitNoteIcons.Search,
              )
            }
        }
      } else {
        item(key = "author-search") {
          AuthorSearchBox(
            query = state.query,
            onQueryChange = onQueryChange,
            modifier = Modifier.padding(horizontal = 16.dp),
          )
        }
        if (languages.isNotEmpty()) {
          item(key = "author-languages") {
            LanguageFilterRow(
              languages = languages,
              selectedLanguage = state.language,
              onLanguageSelect = onLanguageSelect,
            )
          }
        }
        // 排序栏固定在列表上方（不用 stickyHeader，避免依赖实验 API 与版本差异）。
        item(key = "author-sort") {
          AuthorSortHeader(
            state = state,
            onSortSelect = onSortSelect,
          )
        }
        if (visibleRepos.isEmpty()) {
          item(key = "author-filter-empty") {
            EmptyState(
              title = stringResource(R.string.author_filter_empty_title),
              message = stringResource(R.string.author_filter_empty_message),
              actionLabel = stringResource(R.string.author_clear_filters),
              onAction = onClearFilters,
              icon = GitNoteIcons.Filter,
            )
          }
        }
        items(items = visibleRepos, key = { it.repo.id }) { card ->
          AuthorRepoRow(
            card = card,
            onClick = { onRepoClick(card.repo.id) },
            onAiClick = { onAiClick(card.repo.id) },
            modifier = Modifier.padding(horizontal = 16.dp),
          )
        }
        if (state.hasMore) {
          item(key = "author-footer") {
            AuthorListFooter(
              loadedCount = state.loadedCount,
              loadingMore = state.loadingMore,
              loadMoreError = state.loadMoreError,
              onRetryLoadMore = onRetryLoadMore,
              onLoadMore = onLoadMore,
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AuthorHeader(
  author: Author?,
  login: String,
  profileLoading: Boolean,
  profileFailed: Boolean,
  profileError: AppError?,
  onRetryProfile: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val avatarDescription = stringResource(R.string.author_avatar_description)
  val displayName = author?.displayName?.takeIf { it.isNotBlank() }
  val title = displayName ?: author?.login?.takeIf { it.isNotBlank() } ?: login
  Column(modifier = modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(
        modifier =
          Modifier
            .size(62.dp)
            .clip(CircleShape)
            .semantics { contentDescription = avatarDescription },
      ) {
        CoverArt(
          url = author?.avatarUrl,
          title = title,
          modifier = Modifier.fillMaxSize(),
          shape = CircleShape,
        )
      }
      Spacer(Modifier.width(14.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = title,
          color = GitNoteInk,
          fontSize = 19.sp,
          lineHeight = 25.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = "@${author?.login?.takeIf { it.isNotBlank() } ?: login}",
          color = GitNoteMuted,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
        if (author?.publicRepos != null) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = stringResource(R.string.author_profile_repos_count, author.publicRepos),
            color = GitNoteMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            maxLines = 1,
          )
        }
      }
    }
    if (author?.bio?.isNotBlank() == true) {
      Spacer(Modifier.height(8.dp))
      Text(
        text = author.bio,
        color = GitNoteSubtle,
        fontSize = 13.sp,
        lineHeight = 20.sp,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (profileFailed) {
      Spacer(Modifier.height(6.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = authorErrorMessage(profileError),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 17.sp,
          modifier = Modifier.weight(1f),
        )
        IconTextButton(
          text = stringResource(R.string.author_profile_retry),
          icon = GitNoteIcons.Refresh,
          onClick = onRetryProfile,
          enabled = !profileLoading,
        )
      }
    }
  }
}

@Composable
private fun AuthorSearchBox(
  query: String,
  onQueryChange: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val hint = stringResource(R.string.author_search_hint)
  val label = stringResource(R.string.author_search_label)
  val clearLabel = stringResource(R.string.author_search_clear)
  BasicTextField(
    value = query,
    onValueChange = onQueryChange,
    modifier =
      modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(22.dp))
        .background(GitNoteSoft)
        .semantics { contentDescription = label },
    singleLine = true,
    textStyle = TextStyle(color = GitNoteInk, fontSize = 14.sp, lineHeight = 20.sp),
    cursorBrush = SolidColor(GitNoteRed),
    decorationBox = { innerTextField ->
      Row(
        modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = GitNoteIcons.Search,
          contentDescription = null,
          tint = GitNotePlaceholder,
          modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Box(modifier = Modifier.weight(1f)) {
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
        if (query.isNotEmpty()) {
          GitNoteIconButton(
            icon = GitNoteIcons.Close,
            contentDescription = clearLabel,
            onClick = { onQueryChange("") },
            iconSize = 16.dp,
            buttonSize = 32.dp,
            tint = GitNoteMuted,
          )
        } else {
          Spacer(Modifier.width(8.dp))
        }
      }
    },
  )
}

@Composable
private fun LanguageFilterRow(
  languages: List<String>,
  selectedLanguage: String?,
  onLanguageSelect: (String?) -> Unit,
) {
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .horizontalScroll(rememberScrollState())
        .padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    PillTab(
      text = stringResource(R.string.author_language_all),
      selected = selectedLanguage == null,
      onClick = { onLanguageSelect(null) },
    )
    languages.forEach { language ->
      val selected = selectedLanguage?.equals(language, ignoreCase = true) == true
      PillTab(
        text = language,
        selected = selected,
        onClick = { onLanguageSelect(if (selected) null else language) },
      )
    }
  }
}

@Composable
private fun AuthorSortHeader(
  state: AuthorUiState,
  onSortSelect: (AuthorSortTab) -> Unit,
) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .background(GitNoteSurface)
        .padding(horizontal = 16.dp, vertical = 4.dp),
  ) {
    Row(
      horizontalArrangement = Arrangement.spacedBy(18.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      AuthorSortTab.entries.forEach { tab ->
        AuthorSortTabItem(
          tab = tab,
          sort = state.sort,
          onClick = { onSortSelect(tab) },
        )
      }
    }
    Spacer(Modifier.height(4.dp))
    Text(
      text = stringResource(R.string.author_loaded_count, state.loadedCount),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 17.sp,
      maxLines = 2,
    )
    Spacer(Modifier.height(2.dp))
    Text(
      text =
        if (state.hasMore) {
          stringResource(R.string.author_coverage_partial, state.loadedCount)
        } else {
          stringResource(R.string.author_coverage_full, state.loadedCount)
        },
      color = if (state.hasMore) GitNoteRed else GitNoteMuted,
      fontSize = 11.5.sp,
      lineHeight = 16.sp,
      maxLines = 2,
    )
    Spacer(Modifier.height(4.dp))
  }
}

@Composable
private fun AuthorSortTabItem(
  tab: AuthorSortTab,
  sort: AuthorSort,
  onClick: () -> Unit,
) {
  val selected = sort.tab == tab
  val label = stringResource(authorSortLabel(tab))
  val showDirection = selected && tab != AuthorSortTab.ALL
  val directionDescription =
    if (showDirection) {
      stringResource(if (sort.descending) R.string.author_sort_descending else R.string.author_sort_ascending)
    } else {
      null
    }
  val sortStateDescription =
    if (selected) {
      if (directionDescription != null) {
        stringResource(R.string.author_sort_state, label, directionDescription)
      } else {
        label
      }
    } else {
      null
    }
  Column(
    modifier =
      Modifier
        .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
        .selectable(selected = selected, role = Role.Tab, onClick = onClick)
        .then(
          if (sortStateDescription != null) {
            Modifier.semantics { stateDescription = sortStateDescription }
          } else {
            Modifier
          },
        ),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Row(
      modifier = Modifier.heightIn(min = 40.dp).padding(top = 6.dp, bottom = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = label,
        color = if (selected) GitNoteInk else GitNoteTabUnselected,
        fontSize = if (selected) 17.sp else 15.sp,
        lineHeight = 22.sp,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        maxLines = 1,
      )
      if (showDirection) {
        Spacer(Modifier.width(2.dp))
        Icon(
          imageVector = if (sort.descending) GitNoteIcons.ArrowDown else GitNoteIcons.ArrowUp,
          contentDescription = directionDescription,
          tint = GitNoteRed,
          modifier = Modifier.size(14.dp),
        )
      }
    }
    Box(
      modifier =
        Modifier
          .width(if (selected) 23.dp else 0.dp)
          .height(3.5.dp)
          .clip(RoundedCornerShape(4.dp))
          .background(if (selected) GitNoteRed else Color.Transparent),
    )
  }
}

@Composable
private fun AuthorRepoRow(
  card: RepoCard,
  onClick: () -> Unit,
  onAiClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val repo = card.repo
  val displayName = repo.name.ifBlank { repo.fullName }
  val description = repo.description?.takeIf { it.isNotBlank() }
  val translatedDescription =
    card.translatedDescription?.takeIf { it.isNotBlank() && it != description }
  val updated = repo.pushedAt ?: repo.updatedAt
  val updatedText = remember(updated) { formatUpdatedDate(updated) }
  Surface(
    modifier = modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    color = GitNoteSurface,
    shadowElevation = 1.dp,
  ) {
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .clickable(role = Role.Button, onClick = onClick)
          .padding(horizontal = 14.dp, vertical = 12.dp),
    ) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = displayName,
          color = GitNoteInk,
          fontSize = 16.sp,
          lineHeight = 21.sp,
          fontWeight = FontWeight.Bold,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          modifier = Modifier.weight(1f),
        )
        if (repo.isArchived) {
          Spacer(Modifier.width(6.dp))
          Tag(text = stringResource(R.string.author_archived))
        }
      }
      if (description != null) {
        Spacer(Modifier.height(4.dp))
        Text(
          text = description,
          color = GitNoteSubtle,
          fontSize = 13.sp,
          lineHeight = 19.sp,
          maxLines = 2,
          overflow = TextOverflow.Ellipsis,
        )
        if (translatedDescription != null) {
          Spacer(Modifier.height(2.dp))
          Text(
            text = translatedDescription,
            color = GitNoteMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Spacer(Modifier.height(8.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (!repo.language.isNullOrBlank()) {
          LanguageLabel(language = repo.language)
          Spacer(Modifier.width(10.dp))
        }
        Icon(
          imageVector = if (card.starred) GitNoteIcons.StarFilled else GitNoteIcons.Star,
          contentDescription = null,
          tint = GitNoteMuted,
          modifier = Modifier.size(13.dp),
        )
        Spacer(Modifier.width(3.dp))
        Text(
          text = formatStars(repo.stars),
          color = GitNoteMuted,
          fontSize = 11.5.sp,
          lineHeight = 16.sp,
          maxLines = 1,
        )
        if (repo.forks > 0) {
          Spacer(Modifier.width(8.dp))
          Text(
            text = stringResource(R.string.author_meta_forks, formatStars(repo.forks)),
            color = GitNoteMuted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            maxLines = 1,
          )
        }
        if (updatedText != null) {
          Spacer(Modifier.width(8.dp))
          Text(
            text = stringResource(R.string.author_meta_updated, updatedText),
            color = GitNoteMuted,
            fontSize = 11.5.sp,
            lineHeight = 16.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        }
      }
      Spacer(Modifier.height(4.dp))
      Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        IconTextButton(
          text = stringResource(R.string.gn_ai_brief),
          icon = GitNoteIcons.Ai,
          onClick = onAiClick,
        )
      }
    }
  }
}

/** 列表底部：加载更多由 footer 可见触发；失败后改为用户点击重试，避免自动循环。 */
@Composable
private fun AuthorListFooter(
  loadedCount: Int,
  loadingMore: Boolean,
  loadMoreError: AppError?,
  onRetryLoadMore: () -> Unit,
  onLoadMore: () -> Unit,
) {
  Box(
    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
    contentAlignment = Alignment.Center,
  ) {
    if (loadMoreError != null) {
      IconTextButton(
        text = authorErrorMessage(loadMoreError),
        icon = GitNoteIcons.Refresh,
        onClick = onRetryLoadMore,
      )
    } else {
      if (!loadingMore) {
        LaunchedEffect(loadedCount) { onLoadMore() }
      }
      Text(
        text =
          if (loadingMore) {
            stringResource(R.string.author_loading_more)
          } else {
            stringResource(R.string.author_loaded_count, loadedCount)
          },
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
      )
    }
  }
}

@Composable
private fun authorErrorMessage(error: AppError?): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.author_error_offline)
    AppError.NotFound -> stringResource(R.string.author_error_not_found)
    AppError.Timeout -> stringResource(R.string.detail_error_timeout)
    AppError.Unauthorized -> stringResource(R.string.author_error_unauthorized)
    is AppError.RateLimited -> stringResource(R.string.author_error_rate_limited)
    is AppError.Http -> if (error.code == 403) stringResource(R.string.author_error_forbidden)
      else stringResource(R.string.detail_error_http, error.code)
    else -> stringResource(R.string.detail_error_generic)
  }

private fun authorSortLabel(tab: AuthorSortTab): Int =
  when (tab) {
    AuthorSortTab.STARS -> R.string.author_sort_stars
    AuthorSortTab.UPDATED -> R.string.author_sort_updated
    AuthorSortTab.NAME -> R.string.author_sort_name
    AuthorSortTab.ALL -> R.string.author_sort_all
  }

private fun formatUpdatedDate(millis: Long?): String? {
  if (millis == null || millis <= 0L) return null
  return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(millis))
}
