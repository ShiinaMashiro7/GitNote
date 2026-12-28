package com.gitnote.app.feature.hidden

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.IconTextButton
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteAuthor
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteFeedBackground
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSubtle
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.domain.repository.GitNoteRepository
import com.gitnote.app.feature.profile.userMessage

/**
 * 已隐藏项目入口。
 *
 * 观察仓库的隐藏列表：空态、加载态、错误态与列表；每项可点击进入项目、
 * “恢复显示”调用 setHidden(repoId, false)。只填满父容器，不显示底部导航、不重复安全区 padding。
 */
@Composable
fun HiddenReposRoute(
  repository: GitNoteRepository,
  onBack: () -> Unit,
  onRepoClick: (Long) -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: HiddenReposViewModel =
    viewModel(factory = HiddenReposViewModel.factory(repository))
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  HiddenReposScreen(
    state = state,
    onBack = onBack,
    onRepoClick = onRepoClick,
    onRestore = viewModel::restore,
    onRetry = viewModel::retry,
    onDismissMessage = viewModel::dismissMessage,
    modifier = modifier,
  )
}

/** 无状态页面，便于 Compose 测试直接注入 [HiddenReposUiState]。 */
@Composable
internal fun HiddenReposScreen(
  state: HiddenReposUiState,
  onBack: () -> Unit,
  onRepoClick: (Long) -> Unit,
  onRestore: (Long) -> Unit,
  onRetry: () -> Unit,
  onDismissMessage: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val loadError = state.loadError
  val message = state.message
  Column(modifier = modifier.fillMaxSize().background(GitNoteFeedBackground)) {
    ScreenTopBar(
      title = stringResource(R.string.hidden_title),
      onBack = onBack,
      showDivider = true,
    )
    when {
      loadError != null && state.repos.isEmpty() ->
        ErrorState(
          message = loadError.userMessage(),
          onRetry = onRetry,
          modifier = Modifier.weight(1f),
        )

      state.loading && state.repos.isEmpty() ->
        LoadingState(modifier = Modifier.weight(1f))

      state.repos.isEmpty() ->
        EmptyState(
          icon = GitNoteIcons.Hide,
          title = stringResource(R.string.hidden_empty_title),
          message = stringResource(R.string.hidden_empty_message),
          modifier = Modifier.weight(1f),
        )

      else ->
        LazyColumn(
          modifier = Modifier.weight(1f).fillMaxWidth(),
          contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
          verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          if (loadError != null) {
            item(key = "load-error") {
              HiddenMessageBanner(
                title = stringResource(R.string.hidden_load_failed_title),
                message = loadError.userMessage(),
                onRetry = onRetry,
                onDismiss = null,
              )
            }
          }
          if (message is HiddenReposMessage.RestoreFailed) {
            item(key = "message-${message.repoId}") {
              HiddenMessageBanner(
                title = stringResource(R.string.hidden_restore_failed_title, message.repoName),
                message = message.error.userMessage(),
                onRetry = { onRestore(message.repoId) },
                onDismiss = onDismissMessage,
              )
            }
          }
          items(items = state.repos, key = { it.repo.id }) { card ->
            HiddenRepoItem(
              card = card,
              restoring = card.repo.id in state.restoringIds,
              onClick = { onRepoClick(card.repo.id) },
              onRestore = { onRestore(card.repo.id) },
            )
          }
        }
    }
  }
}

@Composable
private fun HiddenRepoItem(
  card: RepoCard,
  restoring: Boolean,
  onClick: () -> Unit,
  onRestore: () -> Unit,
) {
  val repo = card.repo
  val displayName = repo.name.ifBlank { repo.fullName }
  val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
  val description = repo.description?.trim()?.takeIf { it.isNotEmpty() } ?: repo.fullName
  val translatedDescription =
    card.translatedDescription?.takeIf { it.isNotBlank() && it != description }
  val openLabel = stringResource(R.string.hidden_open_label, displayName)
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    color = GitNoteSurface,
    shadowElevation = 1.dp,
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClickLabel = openLabel, onClick = onClick)
            .padding(bottom = 8.dp),
        verticalAlignment = Alignment.Top,
      ) {
        CoverArt(
          url = repo.coverUrl,
          title = displayName,
          modifier = Modifier.size(72.dp),
          shape = RoundedCornerShape(11.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = displayName,
            color = GitNoteInk,
            fontSize = 16.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
          if (owner.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
              text = "@$owner",
              color = GitNoteAuthor,
              fontSize = 12.sp,
              lineHeight = 16.sp,
              maxLines = 1,
              overflow = TextOverflow.Ellipsis,
            )
          }
          Spacer(Modifier.height(5.dp))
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
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically,
      ) {
        if (restoring) {
          CircularProgressIndicator(
            modifier = Modifier.size(15.dp),
            color = GitNoteRed,
            strokeWidth = 2.dp,
          )
          Spacer(Modifier.width(7.dp))
          Text(
            text = stringResource(R.string.hidden_restoring),
            color = GitNoteMuted,
            fontSize = 13.sp,
            lineHeight = 18.sp,
          )
        } else {
          IconTextButton(
            text = stringResource(R.string.hidden_restore),
            icon = GitNoteIcons.Refresh,
            onClick = onRestore,
            containerColor = GitNoteSoft,
          )
        }
      }
    }
  }
}

@Composable
private fun HiddenMessageBanner(
  title: String,
  message: String,
  onRetry: (() -> Unit)?,
  onDismiss: (() -> Unit)?,
) {
  Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(14.dp),
    color = GitNoteRose,
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
      Text(
        text = title,
        color = GitNoteInk,
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.SemiBold,
      )
      Spacer(Modifier.height(4.dp))
      Text(
        text = message,
        color = GitNoteBody,
        fontSize = 13.sp,
        lineHeight = 20.sp,
      )
      if (onRetry != null || onDismiss != null) {
        Row(
          modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (onRetry != null) {
            IconTextButton(
              text = stringResource(R.string.hidden_retry),
              icon = GitNoteIcons.Refresh,
              onClick = onRetry,
            )
          }
          if (onDismiss != null) {
            IconTextButton(
              text = stringResource(R.string.hidden_dismiss),
              icon = GitNoteIcons.Close,
              onClick = onDismiss,
            )
          }
        }
      }
    }
  }
}
