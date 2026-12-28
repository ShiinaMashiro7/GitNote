package com.gitnote.app.feature.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.designsystem.components.AiUsageToastEffect
import com.gitnote.app.core.designsystem.components.EmptyState
import com.gitnote.app.core.designsystem.components.ErrorState
import com.gitnote.app.core.designsystem.components.Pill
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.components.SecondaryButton
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.markdown.MarkdownView
import com.gitnote.app.core.designsystem.theme.GitNoteDanger
import com.gitnote.app.core.designsystem.theme.GitNoteIndigo
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoSoft
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.designsystem.theme.GitNoteWarnBackground
import com.gitnote.app.core.designsystem.theme.GitNoteWarnText
import com.gitnote.app.core.model.CachedAiSummary
import com.gitnote.app.domain.repository.GitNoteRepository
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI 速览独立页入口。
 *
 * - 进入只读本地最新速览，立即显示结果或“开始分析”空态；不会因读取 README 或等待远端而阻塞。
 * - 有结果后由 ViewModel 在后台校验 README 原文 SHA 与生成配置；过期时顶栏与提示条同时显示
 *   黄色警示，后台检查失败只显示“暂时无法确认”，不会误报过期。
 * - “重新分析”强制刷新 README 并绕过缓存；期间保留旧结果。
 */
@Composable
fun AiOverviewRoute(
  repository: GitNoteRepository,
  repoId: Long,
  onBack: () -> Unit,
  onOpenAiSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: AiQuickViewModel =
    viewModel(key = "ai-overview-$repoId", factory = AiQuickViewModel.factory(repository, repoId))
  val state by viewModel.state.collectAsStateWithLifecycle()

  LaunchedEffect(viewModel) { viewModel.onOpened() }
  DisposableEffect(viewModel) {
    onDispose { viewModel.onClosed() }
  }

  AiOverviewScreen(
    state = state,
    onBack = onBack,
    onOpenAiSettings = onOpenAiSettings,
    onGenerate = viewModel::generate,
    onCancel = viewModel::cancel,
    onRetryCache = viewModel::checkCache,
    onReanalyze = viewModel::reanalyze,
    onRetryFreshness = viewModel::retryFreshness,
    modifier = modifier,
  )

  // 只在真实生成/重新分析成功时显示本次 Token/费用；自动消失，不打断阅读。
  AiUsageToastEffect(
    notice = state.usageNotice,
    prefix = stringResource(R.string.ai_usage_prefix_summary),
    onShown = viewModel::dismissUsageNotice,
  )
}

@Composable
internal fun AiOverviewScreen(
  state: AiQuickUiState,
  onBack: () -> Unit,
  onOpenAiSettings: () -> Unit,
  onGenerate: () -> Unit,
  onCancel: () -> Unit,
  onRetryCache: () -> Unit,
  onReanalyze: () -> Unit,
  onRetryFreshness: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(
      title = stringResource(R.string.ai_quick_title),
      onBack = onBack,
      showDivider = true,
      actions = { AiOverviewTopActions(state) },
    )
    Column(
      modifier =
        Modifier
          .fillMaxWidth()
          .weight(1f)
          .verticalScroll(rememberScrollState())
          .padding(bottom = 28.dp),
    ) {
      when (val phase = state.phase) {
        AiQuickPhase.CheckingCache ->
          AiQuickLoading(message = stringResource(R.string.ai_overview_loading_local))

        AiQuickPhase.Idle ->
          if (state.keyConfigured) {
            AiOverviewIntro(state = state, onGenerate = onGenerate)
          } else {
            AiQuickNoKey(onOpenAiSettings = onOpenAiSettings)
          }

        AiQuickPhase.Generating -> AiQuickGenerating(state = state, onCancel = onCancel)

        is AiQuickPhase.Ready ->
          AiOverviewResult(
            state = state,
            phase = phase,
            onReanalyze = onReanalyze,
            onRetryFreshness = onRetryFreshness,
            onOpenAiSettings = onOpenAiSettings,
          )

        is AiQuickPhase.Failed -> {
          if (phase.error == AppError.NoAiKey || !state.keyConfigured) {
            AiQuickNoKey(onOpenAiSettings = onOpenAiSettings)
          } else {
            ErrorState(
              message = aiErrorText(phase.error),
              onRetry = if (phase.retry == AiQuickRetry.CHECK_CACHE) onRetryCache else onGenerate,
              modifier = Modifier.padding(top = 8.dp),
            )
          }
        }
      }
    }
  }
}

@Composable
private fun AiOverviewTopActions(state: AiQuickUiState) {
  val ready = state.phase is AiQuickPhase.Ready
  if (!ready) return
  val freshness = state.freshness
  when {
    freshness.isStale ->
      StatusChip(
        icon = GitNoteIcons.Warning,
        text =
          stringResource(
            if (freshness.readmeChanged) R.string.ai_overview_stale_chip
            else R.string.ai_overview_config_chip,
          ),
        container = GitNoteWarnBackground,
        content = GitNoteWarnText,
        iconDescription = stringResource(R.string.ai_overview_warning_desc),
      )
    state.regenerating || freshness.checking ->
      Row(
        modifier = Modifier.padding(end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        CircularProgressIndicator(
          modifier = Modifier.size(15.dp),
          color = GitNoteIndigo,
          strokeWidth = 2.dp,
        )
        Spacer(Modifier.width(6.dp))
        Text(
          text =
            stringResource(
              if (state.regenerating) R.string.ai_overview_reanalyzing
              else R.string.ai_overview_checking_short,
            ),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 17.sp,
        )
      }
    freshness.status == AiFreshnessStatus.UNKNOWN ->
      StatusChip(
        icon = GitNoteIcons.Warning,
        text = stringResource(R.string.ai_overview_unknown_chip),
        container = GitNoteSoft,
        content = GitNoteMuted,
        iconDescription = stringResource(R.string.ai_overview_unknown_title),
      )
  }
}

@Composable
private fun StatusChip(
  icon: androidx.compose.ui.graphics.vector.ImageVector,
  text: String,
  container: Color,
  content: Color,
  iconDescription: String,
) {
  Surface(
    color = container,
    shape = RoundedCornerShape(50),
    modifier = Modifier.padding(end = 4.dp).semantics {
      contentDescription = iconDescription
    },
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = content,
        modifier = Modifier.size(15.dp),
      )
      Spacer(Modifier.width(4.dp))
      Text(
        text = text,
        color = content,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
      )
    }
  }
}

@Composable
private fun AiQuickLoading(message: String) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp, vertical = 44.dp)
        .semantics(mergeDescendants = true) {},
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(28.dp),
      color = GitNoteIndigo,
      strokeWidth = 2.5.dp,
    )
    Spacer(Modifier.height(12.dp))
    Text(
      text = message,
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 19.sp,
      textAlign = TextAlign.Center,
    )
  }
}

/** 无本地速览时的空态：等待用户显式点击“开始分析”，不自动调用模型。 */
@Composable
private fun AiOverviewIntro(state: AiQuickUiState, onGenerate: () -> Unit) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(top = 16.dp, bottom = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Box(
      modifier =
        Modifier
          .size(52.dp)
          .clip(RoundedCornerShape(18.dp))
          .background(GitNoteIndigoSoft),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = GitNoteIcons.Ai,
        contentDescription = null,
        tint = GitNoteIndigo,
        modifier = Modifier.size(26.dp),
      )
    }
    Spacer(Modifier.height(14.dp))
    if (state.repoName.isNotBlank()) {
      Text(
        text = state.repoName,
        color = GitNoteMuted,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(4.dp))
    }
    Text(
      text = stringResource(R.string.ai_quick_initial_title),
      color = GitNoteInk,
      fontSize = 19.sp,
      lineHeight = 27.sp,
      fontWeight = FontWeight.Bold,
      letterSpacing = (-0.3).sp,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.ai_quick_initial_desc, state.model),
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 21.sp,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(18.dp))
    PrimaryButton(
      text = stringResource(R.string.ai_overview_generate),
      onClick = onGenerate,
      modifier = Modifier.fillMaxWidth(),
    )
    Spacer(Modifier.height(10.dp))
    Text(
      text = stringResource(R.string.ai_quick_initial_privacy),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
      textAlign = TextAlign.Center,
    )
  }
}

@Composable
private fun AiQuickNoKey(onOpenAiSettings: () -> Unit) {
  EmptyState(
    title = stringResource(R.string.ai_quick_no_key_title),
    message = stringResource(R.string.ai_quick_no_key_message),
    actionLabel = stringResource(R.string.ai_quick_no_key_action),
    onAction = onOpenAiSettings,
    icon = GitNoteIcons.Lock,
    modifier = Modifier.padding(top = 8.dp),
  )
}

@Composable
private fun AiQuickGenerating(state: AiQuickUiState, onCancel: () -> Unit) {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(horizontal = 24.dp)
        .padding(top = 24.dp, bottom = 8.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(34.dp),
      color = GitNoteIndigo,
      strokeWidth = 2.5.dp,
    )
    Spacer(Modifier.height(16.dp))
    Text(
      text = stringResource(R.string.ai_quick_generating_title),
      color = GitNoteInk,
      fontSize = 18.sp,
      lineHeight = 25.sp,
      fontWeight = FontWeight.Bold,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(8.dp))
    Text(
      text =
        if (state.repoName.isNotBlank()) {
          stringResource(R.string.ai_quick_generating_desc, state.model, state.repoName)
        } else {
          stringResource(R.string.ai_quick_generating_desc_no_repo, state.model)
        },
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 21.sp,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(20.dp))
    SecondaryButton(
      text = stringResource(R.string.ai_quick_cancel),
      onClick = onCancel,
      modifier = Modifier.fillMaxWidth(),
    )
  }
}

/** 结果页：仓库与生成信息、新鲜度/重新分析提示、Markdown 正文和操作区。 */
@Composable
private fun AiOverviewResult(
  state: AiQuickUiState,
  phase: AiQuickPhase.Ready,
  onReanalyze: () -> Unit,
  onRetryFreshness: () -> Unit,
  onOpenAiSettings: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
    AiOverviewHeader(state = state, phase = phase)
    Spacer(Modifier.height(12.dp))
    AiFreshnessSection(
      state = state,
      onReanalyze = onReanalyze,
      onRetryFreshness = onRetryFreshness,
      onOpenAiSettings = onOpenAiSettings,
    )
    Spacer(Modifier.height(10.dp))
    Box(
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(1.dp).background(GitNoteLine),
    )
    Spacer(Modifier.height(12.dp))
    MarkdownView(
      markdown = phase.result.output,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
    Spacer(Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.ai_quick_result_disclaimer),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
      textAlign = TextAlign.Center,
      modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
    )
    Spacer(Modifier.height(16.dp))
    if (state.keyConfigured) {
      SecondaryButton(
        text =
          stringResource(
            if (state.regenerating) R.string.ai_overview_reanalyzing
            else R.string.ai_overview_reanalyze,
          ),
        onClick = onReanalyze,
        enabled = !state.regenerating,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      )
      Spacer(Modifier.height(8.dp))
      Text(
        text = stringResource(R.string.ai_overview_reanalyze_note),
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 18.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      )
    } else {
      SecondaryButton(
        text = stringResource(R.string.ai_overview_reanalyze_settings),
        onClick = onOpenAiSettings,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp),
      )
    }
  }
}

@Composable
private fun AiOverviewHeader(state: AiQuickUiState, phase: AiQuickPhase.Ready) {
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      Box(
        modifier =
          Modifier
            .size(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(GitNoteIndigoSoft),
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = GitNoteIcons.Ai,
          contentDescription = null,
          tint = GitNoteIndigo,
          modifier = Modifier.size(21.dp),
        )
      }
      Spacer(Modifier.width(10.dp))
      Text(
        text = state.repoName.ifBlank { stringResource(R.string.ai_quick_repo_unknown) },
        color = GitNoteInk,
        fontSize = 17.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.Bold,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f),
      )
      Spacer(Modifier.width(8.dp))
      Pill(
        text =
          stringResource(if (phase.fromCache) R.string.ai_quick_cached else R.string.ai_quick_fresh),
        containerColor = GitNoteIndigoSoft,
        contentColor = GitNoteIndigoDeep,
      )
    }
    val summary = state.summary
    if (summary != null) {
      Spacer(Modifier.height(8.dp))
      AiOverviewMeta(summary)
    }
  }
}

@Composable
private fun AiOverviewMeta(summary: CachedAiSummary) {
  val generatedAt = formatGeneratedAt(summary.createdAt)
  Column(modifier = Modifier.padding(start = 48.dp)) {
    if (generatedAt != null) {
      Text(
        text = stringResource(R.string.ai_overview_generated_at, generatedAt),
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 18.sp,
      )
    }
    Text(
      text =
        stringResource(R.string.ai_overview_meta_model, summary.model) +
          "  ·  " +
          stringResource(
            R.string.ai_overview_meta_language,
            languageDisplayName(summary.targetLanguage),
          ),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
    )
    summary.readmeSha?.take(8)?.let { shortSha ->
      Text(
        text = stringResource(R.string.ai_overview_readme_version, shortSha),
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 18.sp,
      )
    }
  }
}

@Composable
private fun AiFreshnessSection(
  state: AiQuickUiState,
  onReanalyze: () -> Unit,
  onRetryFreshness: () -> Unit,
  onOpenAiSettings: () -> Unit,
) {
  val freshness = state.freshness
  Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
    if (state.regenerating) {
      NoticeCard(
        container = GitNoteIndigoSoft,
        content = GitNoteIndigoDeep,
        icon = null,
        loading = true,
        title = stringResource(R.string.ai_overview_reanalyzing),
        body = stringResource(R.string.ai_overview_reanalyzing_note),
        actionLabel = null,
        onAction = null,
      )
    } else {
      when (freshness.status) {
        AiFreshnessStatus.STALE -> {
          val messages =
            buildList {
              if (freshness.readmeChanged) add(stringResource(R.string.ai_overview_readme_changed))
              if (freshness.configChanged) add(stringResource(R.string.ai_overview_config_changed))
            }
          NoticeCard(
            container = GitNoteWarnBackground,
            content = GitNoteWarnText,
            icon = GitNoteIcons.Warning,
            loading = false,
            title =
              stringResource(
                if (freshness.readmeChanged) R.string.ai_overview_stale_title
                else R.string.ai_overview_config_title,
              ),
            body = messages.joinToString("\n"),
            actionLabel =
              stringResource(
                if (state.keyConfigured) R.string.ai_overview_reanalyze
                else R.string.ai_overview_reanalyze_settings,
              ),
            onAction = if (state.keyConfigured) onReanalyze else onOpenAiSettings,
            note =
              if (state.keyConfigured) stringResource(R.string.ai_overview_reanalyze_note) else null,
          )
        }
        AiFreshnessStatus.UNKNOWN -> {
          NoticeCard(
            container = GitNoteSoft,
            content = GitNoteMuted,
            icon = GitNoteIcons.Warning,
            loading = false,
            title = stringResource(R.string.ai_overview_unknown_title),
            body = stringResource(R.string.ai_overview_unknown_body),
            actionLabel = stringResource(R.string.ai_overview_retry_check),
            onAction = onRetryFreshness,
          )
        }
        AiFreshnessStatus.CHECKING,
        AiFreshnessStatus.FRESH -> Unit
      }
    }
    val reanalysisError = state.reanalysisError
    if (reanalysisError != null) {
      Spacer(Modifier.height(10.dp))
      NoticeCard(
        container = GitNoteRose,
        content = GitNoteDanger,
        icon = GitNoteIcons.Warning,
        loading = false,
        title = stringResource(R.string.ai_overview_reanalysis_failed, overviewErrorText(reanalysisError)),
        body = "",
        actionLabel = null,
        onAction = null,
      )
    }
  }
}

@Composable
private fun NoticeCard(
  container: Color,
  content: Color,
  icon: androidx.compose.ui.graphics.vector.ImageVector?,
  loading: Boolean,
  title: String,
  body: String,
  actionLabel: String?,
  onAction: (() -> Unit)?,
  note: String? = null,
) {
  Surface(color = container, shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp)) {
      Row(verticalAlignment = Alignment.Top) {
        when {
          loading ->
            CircularProgressIndicator(
              modifier = Modifier.size(18.dp).padding(top = 1.dp),
              color = content,
              strokeWidth = 2.dp,
            )
          icon != null ->
            Icon(
              imageVector = icon,
              contentDescription = null,
              tint = content,
              modifier = Modifier.size(19.dp).padding(top = 1.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = title,
            color = content,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            fontWeight = FontWeight.Bold,
          )
          if (body.isNotBlank()) {
            Spacer(Modifier.height(3.dp))
            Text(
              text = body,
              color = content,
              fontSize = 12.sp,
              lineHeight = 19.sp,
            )
          }
          if (note != null) {
            Spacer(Modifier.height(4.dp))
            Text(
              text = note,
              color = content.copy(alpha = 0.82f),
              fontSize = 11.sp,
              lineHeight = 17.sp,
            )
          }
        }
      }
      if (actionLabel != null && onAction != null) {
        TextButton(
          onClick = onAction,
          modifier = Modifier.align(Alignment.End),
        ) {
          Text(
            text = actionLabel,
            color = content,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

private fun formatGeneratedAt(millis: Long): String? {
  if (millis <= 0L) return null
  return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))
}

private fun languageDisplayName(tag: String): String =
  when (tag.lowercase(Locale.ROOT)) {
    "en", "en-us", "en-gb" -> "English"
    else -> "简体中文"
  }

/**
 * 速览页的通用错误文案：这里可能同时来自 GitHub README 刷新与 AI 调用，
 * 因此避免把 GitHub 鉴权/HTTP 错误误描述成 AI Key 或模型问题。
 */
@Composable
private fun overviewErrorText(error: AppError): String =
  when (error) {
    AppError.Offline -> stringResource(R.string.ai_error_offline)
    AppError.Timeout -> stringResource(R.string.ai_error_timeout)
    is AppError.RateLimited -> stringResource(R.string.ai_error_rate_limited)
    AppError.NoAiKey -> stringResource(R.string.ai_error_no_key)
    AppError.Unauthorized -> stringResource(R.string.ai_overview_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.ai_error_not_found)
    AppError.Cancelled -> stringResource(R.string.ai_error_cancelled)
    AppError.NotConfigured -> stringResource(R.string.ai_error_not_configured)
    is AppError.Http -> stringResource(R.string.ai_overview_error_http, error.code)
    is AppError.Validation ->
      if (error.reason == AppError.README_MISSING) {
        stringResource(R.string.ai_error_readme_missing)
      } else {
        stringResource(R.string.ai_error_validation, error.reason)
      }
    is AppError.Unknown -> stringResource(R.string.ai_error_unknown)
  }
