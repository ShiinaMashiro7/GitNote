package com.gitnote.app.feature.detail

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.MarkdownTranslationSection
import com.gitnote.app.core.common.MarkdownTranslationSections
import com.gitnote.app.core.common.ReadmeMedia
import com.gitnote.app.core.common.githubAvatarUrl
import com.gitnote.app.core.designsystem.components.AiUsageToastEffect
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.GitNoteIconButton
import com.gitnote.app.core.designsystem.components.IconTextButton
import com.gitnote.app.core.designsystem.components.LanguageLabel
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.OfflineBanner
import com.gitnote.app.core.designsystem.components.PillTab
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.components.StaleBanner
import com.gitnote.app.core.designsystem.components.Tag
import com.gitnote.app.core.designsystem.format.formatStars
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.markdown.MarkdownView
import com.gitnote.app.core.designsystem.theme.GitNoteAuthor
import com.gitnote.app.core.designsystem.theme.GitNoteGold
import com.gitnote.app.core.designsystem.theme.GitNoteIndigo
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoSoft
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMeta
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSubtle
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.designsystem.theme.GitNoteTranslucentChip
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.TranslationReadiness
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 项目详情纯 UI：只消费 [DetailUiState] 与回调，不直接访问仓库。
 * 根 Column 填满父容器；不显示底栏导航、不重复安全区 padding（由宿主根 Scaffold 统一处理）。
 */
@Composable
fun DetailScreen(
  state: DetailUiState,
  onBack: () -> Unit,
  onAuthorClick: (String) -> Unit,
  onOpenGithub: (String) -> Unit,
  onAiClick: (Long) -> Unit,
  onToggleSaved: () -> Unit,
  onStarClick: () -> Unit,
  onStarCancel: () -> Unit,
  onHide: () -> Unit,
  onRetry: () -> Unit,
  onRetryReadme: () -> Unit,
  onShowTranslation: (Boolean) -> Unit,
  onTranslationBlockVisible: (blockHash: String, markdown: String) -> Unit,
  onRetryTranslationBlock: (blockHash: String, markdown: String) -> Unit,
  onDismissAiUsage: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val detail = state.detail
  val repo = detail?.repo
  var menuExpanded by remember { mutableStateOf(false) }
  var showHideDialog by remember { mutableStateOf(false) }
  val githubUrl = remember(repo?.htmlUrl) { safeGithubUrl(repo) }
  // README 图片相对地址的解析基准：与 DetailHero 的封面提取使用同一套 raw 根地址。
  val readmeBaseUrl =
    remember(repo?.ownerLogin, repo?.name, detail?.readme?.branch, repo?.defaultBranch) {
      val currentRepo = repo ?: return@remember null
      ReadmeMedia.imageBaseUrl(
        currentRepo.ownerLogin,
        currentRepo.name,
        detail.readme?.branch?.takeIf { it.isNotBlank() } ?: currentRepo.defaultBranch,
      )
    }

  // 译文模式按章节分块渲染：块 hash 用于稳定 key、块级缓存与翻译状态索引。
  val translationSections =
    remember(detail?.readme?.markdown) {
      detail?.readme?.markdown?.let { MarkdownTranslationSections.split(it) }.orEmpty()
    }

  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(
      title = repo?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.detail_title),
      onBack = onBack,
    ) {
      if (repo != null) {
        Box {
          GitNoteIconButton(
            icon = GitNoteIcons.More,
            contentDescription = stringResource(R.string.gn_action_more),
            onClick = { menuExpanded = true },
          )
          DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
          ) {
            if (githubUrl != null) {
              DropdownMenuItem(
                text = { Text(stringResource(R.string.detail_menu_github)) },
                leadingIcon = { Icon(GitNoteIcons.Link, contentDescription = null) },
                onClick = {
                  menuExpanded = false
                  onOpenGithub(githubUrl)
                },
              )
            }
            DropdownMenuItem(
              text = { Text(stringResource(R.string.detail_menu_hide)) },
              leadingIcon = { Icon(GitNoteIcons.Hide, contentDescription = null) },
              onClick = {
                menuExpanded = false
                showHideDialog = true
              },
            )
          }
        }
      }
    }

    if (detail == null || repo == null) {
      Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
        when {
          state.showError ->
            ErrorState(
              message = detailErrorMessage(state.repoError),
              onRetry = onRetry,
              modifier = Modifier.align(Alignment.Center),
            )
          state.hideInProgress ->
            LoadingState(Modifier.align(Alignment.Center))
          else -> LoadingState(Modifier.align(Alignment.Center))
        }
      }
    } else {
      LazyColumn(
        modifier = Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (state.repoRefreshFailed) {
          item(key = "detail-banner") {
            val retry = stringResource(R.string.gn_action_retry)
            if (state.repoError is AppError.Offline) {
              OfflineBanner(
                text = stringResource(R.string.detail_cached_offline),
                actionLabel = retry,
                onAction = onRetry,
              )
            } else {
              StaleBanner(
                text =
                  if (state.repoError is AppError.Timeout) {
                    stringResource(R.string.detail_stale_repo_timeout)
                  } else {
                    stringResource(R.string.detail_stale_repo)
                  },
                actionLabel = retry,
                onAction = onRetry,
              )
            }
          }
        }
        item(key = "detail-hero") {
          DetailHero(
            repo = repo,
            readme = detail.readme,
            modifier = Modifier.padding(horizontal = 16.dp),
          )
        }
        item(key = "detail-info") {
          DetailInfo(
            repo = repo,
            onAuthorClick = onAuthorClick,
            onOpenGithub = githubUrl?.let { url -> { onOpenGithub(url) } },
            modifier = Modifier.padding(horizontal = 16.dp),
          )
        }
        detailReadmeItems(
          state = state,
          readme = detail.readme,
          sections = translationSections,
          onRetryReadme = onRetryReadme,
          onShowTranslation = onShowTranslation,
          onTranslationBlockVisible = onTranslationBlockVisible,
          onRetryTranslationBlock = onRetryTranslationBlock,
          baseUrl = readmeBaseUrl,
        )
      }
      DetailBottomBar(
        state = state,
        detail = detail,
        onToggleSaved = onToggleSaved,
        onStarClick = onStarClick,
        onStarCancel = onStarCancel,
        onAiClick = { onAiClick(repo.id) },
      )
    }
  }

  if (showHideDialog) {
    AlertDialog(
      onDismissRequest = { showHideDialog = false },
      title = { Text(stringResource(R.string.detail_hide_title)) },
      text = { Text(stringResource(R.string.detail_hide_message)) },
      confirmButton = {
        TextButton(
          enabled = !state.hideInProgress,
          onClick = {
            showHideDialog = false
            onHide()
          },
        ) {
          Text(text = stringResource(R.string.detail_hide_confirm), color = GitNoteRed)
        }
      },
      dismissButton = {
        TextButton(onClick = { showHideDialog = false }) {
          Text(text = stringResource(R.string.detail_action_cancel))
        }
      },
    )
  }

  // 真实生成某段译文（非缓存）成功后，用自动消失的 Toast 仅提示本次用量；无需点击确认。
  AiUsageToastEffect(
    notice = state.aiUsageNotice,
    prefix = stringResource(R.string.ai_usage_prefix_translation),
    onShown = onDismissAiUsage,
  )
}

/** 封面 / README 图片轮播：README 提取到 https 图片则分页展示，否则回退 CoverArt(repo.coverUrl)。 */
@Composable
private fun DetailHero(
  repo: Repository,
  readme: Readme?,
  modifier: Modifier = Modifier,
) {
  val rawBase =
    remember(repo.ownerLogin, repo.name, readme?.branch, repo.defaultBranch) {
      ReadmeMedia.imageBaseUrl(
        repo.ownerLogin,
        repo.name,
        readme?.branch?.takeIf { it.isNotBlank() } ?: repo.defaultBranch,
      )
    }
  val images = remember(readme?.contentSha, readme?.markdown, rawBase) {
    extractReadmeImageUrls(readme?.markdown, rawBase)
  }
  val coverDescription =
    stringResource(R.string.detail_cover_description, repo.name.ifBlank { repo.fullName })
  Box(
    modifier =
      modifier
        .fillMaxWidth()
        .height(210.dp)
        .clip(RoundedCornerShape(16.dp))
        .semantics { contentDescription = coverDescription },
  ) {
    if (images.isEmpty()) {
      CoverArt(
        url = repo.coverUrl,
        title = repo.name,
        modifier = Modifier.fillMaxSize(),
        shape = RectangleShape,
      )
    } else {
      val pagerState = rememberPagerState(pageCount = { images.size })
      HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
        CoverArt(
          url = images[page],
          title = repo.name,
          modifier = Modifier.fillMaxSize(),
          shape = RectangleShape,
        )
      }
      Row(
        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        repeat(images.size) { index ->
          val selected = pagerState.currentPage == index
          Box(
            modifier =
              Modifier
                .size(if (selected) 7.dp else 5.dp)
                .clip(CircleShape)
                .background(if (selected) Color.White else Color.White.copy(alpha = 0.55f)),
          )
        }
      }
      Box(
        modifier =
          Modifier
            .align(Alignment.TopEnd)
            .padding(10.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(GitNoteTranslucentChip)
            .padding(horizontal = 8.dp, vertical = 3.dp),
      ) {
        Text(
          text = "${pagerState.currentPage + 1}/${images.size}",
          color = Color.White,
          fontSize = 11.sp,
          lineHeight = 15.sp,
        )
      }
    }
  }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailInfo(
  repo: Repository,
  onAuthorClick: (String) -> Unit,
  onOpenGithub: (() -> Unit)?,
  modifier: Modifier = Modifier,
) {
  val owner = repo.ownerLogin.ifBlank { repo.fullName.substringBefore('/') }
  val displayName = repo.name.ifBlank { repo.fullName }
  val updated = repo.pushedAt ?: repo.updatedAt
  val updatedText = remember(updated) { formatDetailDate(updated) }
  val authorLabel = stringResource(R.string.gn_author_open, owner)
  val avatarDescription = stringResource(R.string.detail_author_avatar)
  val metaStyle = TextStyle(color = GitNoteMeta, fontSize = 12.sp, lineHeight = 17.sp)
  Column(modifier = modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = displayName,
        color = GitNoteInk,
        fontSize = 20.sp,
        lineHeight = 27.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      if (repo.isArchived) {
        Spacer(Modifier.width(8.dp))
        Tag(text = stringResource(R.string.detail_archived))
      }
    }
    Spacer(Modifier.height(4.dp))
    Row(
      modifier =
        Modifier
          .clip(RoundedCornerShape(15.dp))
          .clickable(role = Role.Button, onClickLabel = authorLabel, onClick = { onAuthorClick(owner) })
          .padding(end = 10.dp, top = 2.dp, bottom = 2.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Box(
        modifier =
          Modifier
            .size(26.dp)
            .clip(CircleShape)
            .semantics { contentDescription = avatarDescription },
      ) {
        CoverArt(
          // 无需 API 的 GitHub 头像地址（重定向到 avatars.githubusercontent.com）；已在列表预取。
          url = githubAvatarUrl(owner),
          title = owner,
          modifier = Modifier.fillMaxSize(),
          shape = CircleShape,
        )
      }
      Spacer(Modifier.width(6.dp))
      Text(
        text = "@$owner",
        color = GitNoteAuthor,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    if (!repo.description.isNullOrBlank()) {
      Spacer(Modifier.height(6.dp))
      Text(
        text = repo.description,
        color = GitNoteSubtle,
        fontSize = 14.sp,
        lineHeight = 21.sp,
      )
    }
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = stringResource(R.string.detail_meta_stars, formatStars(repo.stars)),
        style = metaStyle,
        maxLines = 1,
      )
      Spacer(Modifier.width(12.dp))
      Text(
        text = stringResource(R.string.detail_meta_forks, formatStars(repo.forks)),
        style = metaStyle,
        maxLines = 1,
      )
      if (!repo.language.isNullOrBlank()) {
        Spacer(Modifier.width(12.dp))
        LanguageLabel(language = repo.language, style = metaStyle)
      }
    }
    if (!repo.licenseSpdx.isNullOrBlank() || updatedText != null) {
      Spacer(Modifier.height(5.dp))
      Row(verticalAlignment = Alignment.CenterVertically) {
        if (!repo.licenseSpdx.isNullOrBlank()) {
          Text(
            text = stringResource(R.string.detail_meta_license, repo.licenseSpdx),
            style = metaStyle,
            maxLines = 1,
          )
          if (updatedText != null) Spacer(Modifier.width(12.dp))
        }
        if (updatedText != null) {
          Text(
            text = stringResource(R.string.detail_meta_updated, updatedText),
            style = metaStyle,
            maxLines = 1,
          )
        }
      }
    }
    if (repo.topics.isNotEmpty()) {
      Spacer(Modifier.height(10.dp))
      FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
      ) {
        repo.topics.forEach { topic ->
          Tag(text = "#$topic")
        }
      }
    }
    if (onOpenGithub != null) {
      Spacer(Modifier.height(4.dp))
      IconTextButton(
        text = stringResource(R.string.detail_action_github),
        icon = GitNoteIcons.Link,
        onClick = onOpenGithub,
      )
    }
  }
}

/**
 * 详情页 README 区域的 LazyColumn 项：标题/页签、状态、原文或按章节分块的译文。
 *
 * 原文模式仍用一个 MarkdownView 渲染整篇，保持原有排版；译文模式把每个 Markdown 章节/片段
 * 作为独立 Lazy item，由 [TranslationBlockItem] 在进入组合（可见/预取范围）时触发翻译。
 */
private fun LazyListScope.detailReadmeItems(
  state: DetailUiState,
  readme: Readme?,
  sections: List<MarkdownTranslationSection>,
  onRetryReadme: () -> Unit,
  onShowTranslation: (Boolean) -> Unit,
  onTranslationBlockVisible: (String, String) -> Unit,
  onRetryTranslationBlock: (String, String) -> Unit,
  baseUrl: String?,
) {
  item(key = "detail-readme-header") {
    DetailReadmeHeader(
      state = state,
      hasReadme = readme != null,
      onShowTranslation = onShowTranslation,
    )
  }
  if (readme == null) {
    item(key = "detail-readme-empty") {
      DetailReadmeEmptyState(state = state, onRetryReadme = onRetryReadme)
    }
    return
  }
  state.translationUnavailableReason?.let { reason ->
    item(key = "detail-readme-translation-unavailable") {
      TranslationUnavailableNotice(reason = reason)
    }
  }
  if (state.showTranslation) {
    item(key = "detail-readme-translation-hint") {
      Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
        if (state.readmeRefreshFailed) {
          DetailReadmeStaleBanner(error = state.readmeError, onRetry = onRetryReadme)
          Spacer(Modifier.height(8.dp))
        }
        if (state.readmeRefreshing) {
          Text(
            text = stringResource(R.string.detail_readme_refreshing),
            color = GitNoteMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(bottom = 4.dp),
          )
        }
        Text(
          text = stringResource(R.string.detail_translation_lazy_hint),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 18.sp,
        )
      }
    }
    items(
      items = sections,
      key = { "detail-translation-${it.index}-${it.contentHash}" },
    ) { section ->
      TranslationBlockItem(
        section = section,
        blockState = state.blockTranslations[section.contentHash],
        baseUrl = baseUrl,
        onVisible = { onTranslationBlockVisible(section.contentHash, section.markdown) },
        onRetry = { onRetryTranslationBlock(section.contentHash, section.markdown) },
      )
    }
  } else {
    item(key = "detail-readme-original") {
      DetailReadmeOriginal(
        state = state,
        readme = readme,
        baseUrl = baseUrl,
        onRetryReadme = onRetryReadme,
      )
    }
  }
  if (readme.isTruncated) {
    item(key = "detail-readme-truncated") {
      Text(
        text = stringResource(R.string.detail_readme_truncated),
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
      )
    }
  }
}

@Composable
private fun DetailReadmeHeader(
  state: DetailUiState,
  hasReadme: Boolean,
  onShowTranslation: (Boolean) -> Unit,
) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = stringResource(R.string.detail_readme_title),
      color = GitNoteInk,
      fontSize = 17.sp,
      lineHeight = 23.sp,
      fontWeight = FontWeight.Bold,
      modifier = Modifier.weight(1f),
    )
    if (hasReadme) {
      Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        PillTab(
          text = stringResource(R.string.detail_readme_original),
          selected = !state.showTranslation,
          onClick = { onShowTranslation(false) },
        )
        PillTab(
          text = stringResource(R.string.detail_readme_translation),
          selected = state.showTranslation,
          onClick = { onShowTranslation(true) },
        )
      }
    }
  }
}

@Composable
private fun TranslationUnavailableNotice(reason: TranslationReadiness) {
  if (reason == TranslationReadiness.READY) return
  val bodyRes =
    when (reason) {
      TranslationReadiness.NO_AI_KEY -> R.string.detail_translation_unavailable_no_ai
      TranslationReadiness.MISSING_LOCAL_PACK -> R.string.detail_translation_unavailable_no_pack
      TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK ->
        R.string.detail_translation_unavailable_both
      TranslationReadiness.READY -> return
    }
  Surface(
    color = GitNoteRose,
    shape = RoundedCornerShape(14.dp),
    modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 6.dp),
  ) {
    Row(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
      verticalAlignment = Alignment.Top,
    ) {
      Icon(
        imageVector = GitNoteIcons.Warning,
        contentDescription = null,
        tint = GitNoteRed,
        modifier = Modifier.size(18.dp).padding(top = 1.dp),
      )
      Spacer(Modifier.width(8.dp))
      Column(modifier = Modifier.weight(1f)) {
        Text(
          text = stringResource(R.string.detail_translation_unavailable_title),
          color = GitNoteRed,
          fontSize = 13.sp,
          lineHeight = 19.sp,
          fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(3.dp))
        Text(
          text = stringResource(bodyRes),
          color = GitNoteRed,
          fontSize = 12.sp,
          lineHeight = 18.sp,
        )
      }
    }
  }
}

@Composable
private fun DetailReadmeEmptyState(
  state: DetailUiState,
  onRetryReadme: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 10.dp)) {
    when {
      state.readmeRefreshing || !state.readmeChecked ->
        Row(verticalAlignment = Alignment.CenterVertically) {
          CircularProgressIndicator(
            modifier = Modifier.size(16.dp),
            color = GitNoteRed,
            strokeWidth = 2.dp,
          )
          Spacer(Modifier.width(8.dp))
          Text(
            text = stringResource(R.string.detail_readme_loading),
            color = GitNoteMuted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
          )
        }
      state.readmeRefreshFailed ->
        Column {
          Text(
            text = stringResource(R.string.detail_readme_failed),
            color = GitNoteInk,
            fontSize = 14.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.SemiBold,
          )
          Spacer(Modifier.height(4.dp))
          Text(
            text = detailErrorMessage(state.readmeError),
            color = GitNoteMuted,
            fontSize = 13.sp,
            lineHeight = 20.sp,
          )
          Spacer(Modifier.height(4.dp))
          IconTextButton(
            text = stringResource(R.string.gn_action_retry),
            icon = GitNoteIcons.Refresh,
            onClick = onRetryReadme,
          )
        }
      else ->
        Text(
          text = stringResource(R.string.detail_readme_empty),
          color = GitNoteMuted,
          fontSize = 13.sp,
          lineHeight = 19.sp,
          modifier = Modifier.padding(vertical = 6.dp),
        )
    }
  }
}

@Composable
private fun DetailReadmeOriginal(
  state: DetailUiState,
  readme: Readme,
  baseUrl: String?,
  onRetryReadme: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    if (state.readmeRefreshFailed) {
      DetailReadmeStaleBanner(error = state.readmeError, onRetry = onRetryReadme)
      Spacer(Modifier.height(8.dp))
    }
    if (state.readmeRefreshing) {
      Text(
        text = stringResource(R.string.detail_readme_refreshing),
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        modifier = Modifier.padding(horizontal = 18.dp, vertical = 4.dp),
      )
    }
    MarkdownView(
      markdown = readme.markdown,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
      baseUrl = baseUrl,
    )
  }
}

/** README 自动/手动更新失败但保留原文时的提示条：区分离线、超时与其它失败，并可直接重试。 */
@Composable
private fun DetailReadmeStaleBanner(
  error: AppError?,
  onRetry: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val retry = stringResource(R.string.gn_action_retry)
  val text =
    when (error) {
      AppError.Offline -> stringResource(R.string.detail_cached_offline)
      AppError.Timeout -> stringResource(R.string.detail_readme_stale_timeout)
      else -> stringResource(R.string.detail_readme_stale)
    }
  if (error is AppError.Offline) {
    OfflineBanner(modifier = modifier, text = text, actionLabel = retry, onAction = onRetry)
  } else {
    StaleBanner(modifier = modifier, text = text, actionLabel = retry, onAction = onRetry)
  }
}

/**
 * 单个翻译分块：未译/翻译中/失败时继续显示原文（不阻塞阅读），成功后替换为译文。
 * LazyColumn 只在分块进入可见/预取范围时组合它，由 [LaunchedEffect] 触发懒翻译。
 */
@Composable
private fun TranslationBlockItem(
  section: MarkdownTranslationSection,
  blockState: TranslationBlockState?,
  baseUrl: String?,
  onVisible: () -> Unit,
  onRetry: () -> Unit,
) {
  val status = blockState?.status ?: BlockTranslationStatus.IDLE
  LaunchedEffect(section.contentHash, status) {
    if (section.translatable && (blockState == null || status == BlockTranslationStatus.IDLE)) {
      onVisible()
    }
  }
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp)) {
    val translated = if (status == BlockTranslationStatus.SUCCESS) blockState?.text?.takeIf { it.isNotBlank() } else null
    MarkdownView(
      markdown = translated ?: section.markdown,
      modifier = Modifier.fillMaxWidth(),
      baseUrl = baseUrl,
    )
    if (section.translatable && status == BlockTranslationStatus.LOADING) {
      Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CircularProgressIndicator(
          modifier = Modifier.size(14.dp),
          color = GitNoteRed,
          strokeWidth = 2.dp,
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text = stringResource(R.string.detail_translation_block_loading),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 17.sp,
        )
      }
    }
    if (section.translatable && status == BlockTranslationStatus.ERROR) {
      Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)) {
        Text(
          text = stringResource(R.string.detail_translation_block_failed),
          color = GitNoteInk,
          fontSize = 13.sp,
          lineHeight = 19.sp,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(2.dp))
        Text(
          text = detailErrorMessage(blockState?.error),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 18.sp,
        )
        IconTextButton(
          text = stringResource(R.string.detail_translation_block_retry),
          icon = GitNoteIcons.Refresh,
          onClick = onRetry,
        )
      }
    }
  }
}

/** 固定在详情底部的本地收藏 / 公开 Star / AI 速览三个入口。 */
@Composable
private fun DetailBottomBar(
  state: DetailUiState,
  detail: RepoDetail,
  onToggleSaved: () -> Unit,
  onStarClick: () -> Unit,
  onStarCancel: () -> Unit,
  onAiClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val displayName = detail.repo.name.ifBlank { detail.repo.fullName }
  val starAction = starUiAction(detail, state.loggedIn, state.starSubmitting)
  val pending = starAction == StarUiAction.Pending
  val failed = starAction is StarUiAction.Retry
  val savedLabel = stringResource(if (detail.saved) R.string.gn_action_saved else R.string.gn_action_save)
  Surface(
    modifier = modifier.fillMaxWidth(),
    color = GitNoteSurface,
    shadowElevation = 8.dp,
  ) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp)) {
      when (state.actionError) {
        DetailActionError.SAVE ->
          Text(
            text = stringResource(R.string.detail_action_failed_save),
            color = GitNoteRed,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
          )
        DetailActionError.HIDE ->
          Text(
            text = stringResource(R.string.detail_action_failed_hide),
            color = GitNoteRed,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
          )
        null -> Unit
      }
      Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
      ) {
        BottomActionButton(
          icon = if (detail.saved) GitNoteIcons.SavedFilled else GitNoteIcons.Saved,
          label = savedLabel,
          onClick = onToggleSaved,
          enabled = !state.savedInProgress,
          contentColor = if (detail.saved) GitNoteRed else GitNoteInk,
          containerColor = if (detail.saved) GitNoteRose else Color.Transparent,
          modifier = Modifier.weight(1f),
        )
        if (failed) {
          Row(
            modifier = Modifier.weight(1.2f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
          ) {
            BottomActionButton(
              icon = GitNoteIcons.Refresh,
              label = stringResource(R.string.detail_star_failed_retry),
              onClick = onStarClick,
              enabled = !pending,
              contentColor = GitNoteRed,
              containerColor = GitNoteRose,
              modifier = Modifier.weight(1f),
            )
            BottomActionButton(
              icon = GitNoteIcons.Close,
              label = stringResource(R.string.detail_star_cancel),
              onClick = onStarCancel,
              enabled = !pending,
              contentColor = GitNoteMuted,
              containerColor = Color.Transparent,
              modifier = Modifier.weight(1f),
            )
          }
        } else {
          BottomActionButton(
            icon = if (detail.starred) GitNoteIcons.StarFilled else GitNoteIcons.Star,
            label =
              if (pending) {
                stringResource(R.string.detail_star_pending)
              } else {
                stringResource(if (detail.starred) R.string.detail_star_on else R.string.detail_star_off)
              },
            onClick = onStarClick,
            enabled = !pending,
            loading = pending,
            contentColor = if (detail.starred) GitNoteGold else GitNoteInk,
            containerColor = if (detail.starred) GitNoteGold.copy(alpha = 0.10f) else Color.Transparent,
            modifier = Modifier.weight(1f),
          )
        }
        BottomActionButton(
          icon = GitNoteIcons.Ai,
          label = stringResource(R.string.gn_ai_brief),
          onClick = onAiClick,
          enabled = true,
          contentColor = GitNoteIndigoDeep,
          containerColor = GitNoteIndigoSoft,
          modifier = Modifier.weight(1f),
        )
      }
    }
  }
}

@Composable
private fun BottomActionButton(
  icon: ImageVector,
  label: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  enabled: Boolean = true,
  loading: Boolean = false,
  contentColor: Color = GitNoteInk,
  containerColor: Color = Color.Transparent,
) {
  val effectiveColor = if (enabled) contentColor else contentColor.copy(alpha = 0.38f)
  Column(
    modifier =
      modifier
        .heightIn(min = 52.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(containerColor)
        .clickable(enabled = enabled && !loading, role = Role.Button, onClick = onClick)
        .padding(horizontal = 4.dp, vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.Center,
  ) {
    if (loading) {
      CircularProgressIndicator(
        modifier = Modifier.size(18.dp),
        color = GitNoteMuted,
        strokeWidth = 2.dp,
      )
    } else {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = effectiveColor,
        modifier = Modifier.size(21.dp),
      )
    }
    Spacer(Modifier.height(3.dp))
    Text(
      text = label,
      color = effectiveColor,
      fontSize = 11.5.sp,
      lineHeight = 15.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
    )
  }
}

@Composable
private fun detailErrorMessage(error: AppError?): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.detail_error_offline)
    AppError.NotFound -> stringResource(R.string.detail_error_not_found)
    AppError.Unauthorized -> stringResource(R.string.detail_error_unauthorized)
    AppError.Timeout -> stringResource(R.string.detail_error_timeout)
    is AppError.RateLimited -> stringResource(R.string.detail_error_rate_limited)
    AppError.NoAiKey -> stringResource(R.string.detail_error_no_ai_key)
    is AppError.Http -> stringResource(R.string.detail_error_http, error.code)
    AppError.Cancelled -> stringResource(R.string.detail_error_generic)
    AppError.NotConfigured -> stringResource(R.string.detail_error_generic)
    is AppError.Validation ->
      if (error.reason.isBlank()) {
        stringResource(R.string.detail_error_generic)
      } else {
        stringResource(R.string.detail_error_validation, error.reason)
      }
    is AppError.Unknown -> stringResource(R.string.detail_error_generic)
    null -> stringResource(R.string.detail_error_generic)
  }

private fun formatDetailDate(millis: Long?): String? {
  if (millis == null || millis <= 0L) return null
  return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(millis))
}
