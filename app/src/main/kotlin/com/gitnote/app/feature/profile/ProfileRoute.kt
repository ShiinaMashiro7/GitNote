package com.gitnote.app.feature.profile

import androidx.annotation.StringRes
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.BuildConfig
import com.gitnote.app.R
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.formatTokenCount
import com.gitnote.app.core.common.formatUsdFromMicros
import com.gitnote.app.core.designsystem.components.CoverArt
import com.gitnote.app.core.designsystem.components.DividerLine
import com.gitnote.app.core.designsystem.components.IconTextButton
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.SecondaryButton
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteDanger
import com.gitnote.app.core.designsystem.theme.GitNoteFeedBackground
import com.gitnote.app.core.designsystem.theme.GitNoteIconFaint
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteLine
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNotePlaceholder
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.core.model.TranslationLanguages
import com.gitnote.app.domain.repository.DemoDataActions
import com.gitnote.app.domain.repository.GitNoteRepository
import java.util.Locale

/**
 * “我的”入口。
 *
 * 只填满父容器（底部导航与安全区由根 Scaffold/宿主提供），不重复 inset padding。
 * ViewModel 通过手工工厂创建，状态经 StateFlow 暴露。
 */
@Composable
fun ProfileRoute(
  repository: GitNoteRepository,
  demoData: DemoDataActions?,
  onOpenHistory: () -> Unit,
  onOpenHidden: () -> Unit,
  onOpenAiSettings: () -> Unit,
  onOpenNetworkSettings: () -> Unit,
  onOpenTranslationSettings: () -> Unit,
  onOpenGitHubAuth: () -> Unit,
  onOpenLibrary: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: ProfileViewModel =
    viewModel(factory = ProfileViewModel.factory(repository, demoData))
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  ProfileScreen(
    state = state,
    onConnectGitHub = onOpenGitHubAuth,
    onOpenSaved = onOpenLibrary,
    onOpenHistory = onOpenHistory,
    onOpenAiCache = onOpenAiSettings,
    onOpenHidden = onOpenHidden,
    onOpenStar = onOpenLibrary,
    onOpenAiSettings = onOpenAiSettings,
    onOpenNetworkSettings = onOpenNetworkSettings,
    onOpenTranslationSettings = onOpenTranslationSettings,
    onRecordHistoryChange = viewModel::setRecordHistory,
    onDebugLoggingChange = viewModel::setDebugLoggingEnabled,
    debugLogAvailable = BuildConfig.DEBUG,
    onRefreshStats = viewModel::refreshStats,
    onRequestClearCache = viewModel::requestClearCache,
    onRequestClearPersonalData = viewModel::requestClearPersonalData,
    onRequestClearDemoData = viewModel::requestClearDemoData,
    onLoadDemoData = viewModel::loadDemoData,
    onPreloadReadmes = viewModel::preloadReadmes,
    onCancelConfirmation = viewModel::cancelConfirmation,
    onConfirmConfirmation = viewModel::confirmConfirmation,
    onDismissNotice = viewModel::dismissNotice,
    modifier = modifier,
  )
}

/** 无状态页面，便于 Compose 测试直接注入 [ProfileUiState]。 */
@Composable
internal fun ProfileScreen(
  state: ProfileUiState,
  onConnectGitHub: () -> Unit,
  onOpenSaved: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenAiCache: () -> Unit,
  onOpenHidden: () -> Unit,
  onOpenStar: () -> Unit,
  onOpenAiSettings: () -> Unit,
  onOpenNetworkSettings: () -> Unit,
  onOpenTranslationSettings: () -> Unit,
  onRecordHistoryChange: (Boolean) -> Unit,
  onDebugLoggingChange: (Boolean) -> Unit,
  debugLogAvailable: Boolean,
  onRefreshStats: () -> Unit,
  onRequestClearCache: () -> Unit,
  onRequestClearPersonalData: () -> Unit,
  onRequestClearDemoData: () -> Unit,
  onLoadDemoData: () -> Unit,
  onPreloadReadmes: () -> Unit,
  onCancelConfirmation: () -> Unit,
  onConfirmConfirmation: () -> Unit,
  onDismissNotice: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val anyBusy = state.busy != null
  val statsError = state.statsError
  val confirmation = state.pendingConfirmation
  val notice = state.notice

  Box(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    Column(
      modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
    ) {
      AccountHeader(account = state.account, onConnectGitHub = onConnectGitHub)
      StatsRow(
        savedCount = state.savedCount,
        historyCount = state.historyCount,
        aiCacheCount = state.aiCacheCount,
        onOpenSaved = onOpenSaved,
        onOpenHistory = onOpenHistory,
        onOpenAiCache = onOpenAiCache,
      )
      SectionGap()

      ProfileSection(title = stringResource(R.string.profile_section_ai_usage)) {
        AiUsageSummary(settings = state.settings)
      }

      SectionGap()
      ProfileSection(title = stringResource(R.string.profile_section_browse)) {
        ProfileRow(
          icon = GitNoteIcons.History,
          title = stringResource(R.string.profile_row_history),
          hint = stringResource(R.string.profile_hint_item_count, state.historyCount),
          onClick = onOpenHistory,
          showDivider = true,
        )
        ProfileRow(
          icon = GitNoteIcons.Hide,
          title = stringResource(R.string.profile_row_hidden),
          hint = stringResource(R.string.profile_hint_count, state.hiddenCount),
          onClick = onOpenHidden,
          showDivider = true,
        )
        ProfileRow(
          icon = GitNoteIcons.Star,
          title = stringResource(R.string.profile_row_star),
          hint =
            if (state.account != null) {
              stringResource(R.string.profile_hint_count, state.starCount)
            } else {
              stringResource(R.string.profile_hint_star_disconnected)
            },
          onClick = onOpenStar,
        )
      }

      SectionGap()
      ProfileSection(title = stringResource(R.string.profile_section_preferences)) {
        val networkHint =
          if (state.settings.networkProxyEnabled && state.settings.networkProxyHost.isNotBlank()) {
            stringResource(
              R.string.profile_hint_network_proxy_on,
              state.settings.networkProxyHost,
              state.settings.networkProxyPort,
            )
          } else {
            stringResource(R.string.profile_hint_network_proxy_off)
          }
        val translationLanguageLabel =
          stringResource(
            if (state.settings.targetLanguage == TranslationLanguages.EN) {
              R.string.translation_settings_language_en
            } else {
              R.string.translation_settings_language_zh
            },
          )
        val translationHint =
          stringResource(
            if (state.settings.translationEngine == TranslationEngine.LOCAL) {
              R.string.profile_hint_translation_local
            } else {
              R.string.profile_hint_translation_ai
            },
            translationLanguageLabel,
          )
        val aiHint =
          if (state.settings.keyConfigured && state.settings.model.isNotBlank()) {
            state.settings.model
          } else {
            stringResource(R.string.profile_hint_ai_not_configured)
          }
        ProfileRow(
          icon = GitNoteIcons.Ai,
          title = stringResource(R.string.profile_row_ai),
          hint = aiHint,
          onClick = onOpenAiSettings,
          showDivider = true,
        )
        ProfileRow(
          icon = GitNoteIcons.Wifi,
          title = stringResource(R.string.profile_row_network_settings),
          hint = networkHint,
          onClick = onOpenNetworkSettings,
          showDivider = true,
        )
        ProfileRow(
          icon = GitNoteIcons.Globe,
          title = stringResource(R.string.profile_row_translation_settings),
          hint = translationHint,
          onClick = onOpenTranslationSettings,
          showDivider = true,
        )
        val toggleEnabled = !state.historyTogglePending && !anyBusy
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .heightIn(min = 57.dp)
              .toggleable(
                value = state.settings.recordHistory,
                enabled = toggleEnabled,
                role = Role.Switch,
                onValueChange = onRecordHistoryChange,
              )
              .alpha(if (toggleEnabled) 1f else 0.55f)
              .padding(vertical = 8.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Icon(
            imageVector = GitNoteIcons.Lock,
            contentDescription = null,
            tint = GitNoteInk,
            modifier = Modifier.size(20.dp),
          )
          Spacer(Modifier.width(11.dp))
          Text(
            text = stringResource(R.string.profile_row_record_history),
            color = GitNoteInk,
            fontSize = 15.sp,
            lineHeight = 21.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f),
          )
          ProfileSwitch(checked = state.settings.recordHistory, enabled = toggleEnabled)
        }
        if (debugLogAvailable) {
          val debugToggleEnabled = !state.debugLogTogglePending && !anyBusy
          Row(
            modifier =
              Modifier
                .fillMaxWidth()
                .heightIn(min = 57.dp)
                .toggleable(
                  value = state.settings.debugLoggingEnabled,
                  enabled = debugToggleEnabled,
                  role = Role.Switch,
                  onValueChange = onDebugLoggingChange,
                )
                .alpha(if (debugToggleEnabled) 1f else 0.55f)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Icon(
              imageVector = GitNoteIcons.Settings,
              contentDescription = null,
              tint = GitNoteInk,
              modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = stringResource(R.string.profile_row_debug_log),
                color = GitNoteInk,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.Medium,
              )
              Text(
                text = stringResource(R.string.profile_hint_debug_log),
                color = GitNoteMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                modifier = Modifier.padding(top = 2.dp),
              )
            }
            Spacer(Modifier.width(8.dp))
            ProfileSwitch(checked = state.settings.debugLoggingEnabled, enabled = debugToggleEnabled)
          }
        }
      }

      SectionGap()
      ProfileSection(title = stringResource(R.string.profile_section_preload)) {
        Text(
          text = stringResource(R.string.profile_preload_note),
          color = GitNoteMuted,
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
          modifier = Modifier.padding(top = 2.dp, bottom = 10.dp),
        )
        PrimaryButton(
          text =
            stringResource(
              if (state.busy == ProfileBusy.PRELOAD) {
                R.string.profile_preload_button_running
              } else {
                R.string.profile_preload_action
              },
            ),
          onClick = onPreloadReadmes,
          modifier = Modifier.fillMaxWidth(),
          enabled = !anyBusy,
          loading = state.busy == ProfileBusy.PRELOAD,
        )
        if (state.busy == ProfileBusy.PRELOAD) {
          val progress = state.preloadProgress
          Spacer(Modifier.height(8.dp))
          Text(
            text =
              if (progress == null) {
                stringResource(R.string.profile_preload_preparing)
              } else if (progress.currentRepo != null) {
                stringResource(
                  R.string.profile_preload_progress,
                  progress.processed + 1,
                  progress.total,
                  progress.currentRepo,
                )
              } else {
                stringResource(
                  R.string.profile_preload_progress_plain,
                  progress.processed,
                  progress.total,
                )
              },
            color = GitNoteMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
          )
        }
        state.preloadError?.let { error ->
          Spacer(Modifier.height(8.dp))
          Text(
            text = stringResource(R.string.profile_preload_error, error.userMessage()),
            color = GitNoteDanger,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
          )
        }
        state.preloadSummary?.let { summary ->
          Spacer(Modifier.height(8.dp))
          Text(
            text =
              if (summary.selected == 0) {
                stringResource(R.string.profile_preload_none)
              } else {
                stringResource(
                  R.string.profile_preload_summary,
                  summary.processed,
                  summary.selected,
                  summary.readmesLoaded,
                  summary.readmesMissing,
                  summary.readmesFailed,
                  summary.imagesPrefetched,
                  summary.imagesFailed,
                )
              },
            color = if (summary.hasErrors) GitNoteDanger else GitNoteMuted,
            fontSize = 12.5.sp,
            lineHeight = 18.sp,
          )
          if (summary.stoppedEarly) {
            Spacer(Modifier.height(4.dp))
            Text(
              text = stringResource(R.string.profile_preload_stopped),
              color = GitNoteDanger,
              fontSize = 12.5.sp,
              lineHeight = 18.sp,
            )
          }
          summary.firstError?.let { firstError ->
            Spacer(Modifier.height(4.dp))
            Text(
              text = stringResource(R.string.profile_preload_first_error, firstError),
              color = GitNoteDanger,
              fontSize = 12.sp,
              lineHeight = 17.sp,
            )
          }
        }
      }

      SectionGap()
      ProfileSection(title = stringResource(R.string.profile_section_local_data)) {
        val statsHint =
          when {
            state.statsLoading -> stringResource(R.string.profile_hint_stats_loading)
            statsError != null -> stringResource(R.string.profile_hint_stats_retry)
            else -> stringResource(R.string.profile_hint_stats_refresh)
          }
        val cacheHint =
          state.cacheStats?.let { formatCacheSize(it.databaseBytes) }
            ?: stringResource(R.string.profile_hint_unknown)
        val clearCacheTrailing: (@Composable () -> Unit)? =
          if (state.busy == ProfileBusy.CLEAR_CACHE) {
            { RowLoadingIndicator() }
          } else {
            null
          }
        val clearPersonalTrailing: (@Composable () -> Unit)? =
          if (state.busy == ProfileBusy.CLEAR_PERSONAL_DATA) {
            { RowLoadingIndicator() }
          } else {
            null
          }
        val statsTrailing: (@Composable () -> Unit)? =
          if (state.statsLoading) {
            { RowLoadingIndicator() }
          } else {
            null
          }
        ProfileRow(
          icon = GitNoteIcons.Archive,
          title = stringResource(R.string.profile_row_clear_cache),
          hint = cacheHint,
          onClick = onRequestClearCache,
          enabled = !anyBusy,
          showDivider = true,
          trailing = clearCacheTrailing,
        )
        ProfileRow(
          icon = GitNoteIcons.Trash,
          title = stringResource(R.string.profile_row_clear_personal),
          onClick = onRequestClearPersonalData,
          enabled = !anyBusy,
          showDivider = true,
          trailing = clearPersonalTrailing,
        )
        ProfileRow(
          icon = GitNoteIcons.Refresh,
          title = stringResource(R.string.profile_row_refresh_stats),
          hint = statsHint,
          onClick = onRefreshStats,
          enabled = !anyBusy,
          trailing = statsTrailing,
        )
        if (statsError != null) {
          Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            Text(
              text = stringResource(R.string.profile_stats_error, statsError.userMessage()),
              color = GitNoteDanger,
              fontSize = 12.sp,
              lineHeight = 18.sp,
              modifier = Modifier.weight(1f),
            )
            IconTextButton(
              text = stringResource(R.string.profile_action_retry),
              icon = GitNoteIcons.Refresh,
              onClick = onRefreshStats,
              enabled = !anyBusy,
            )
          }
        }
      }

      if (state.demoAvailable) {
        SectionGap()
        ProfileSection(title = stringResource(R.string.profile_section_demo)) {
          Text(
            text = stringResource(R.string.profile_demo_help),
            color = GitNoteMuted,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
            modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
          )
          PrimaryButton(
            text = stringResource(R.string.profile_demo_load),
            onClick = onLoadDemoData,
            enabled = !anyBusy,
            loading = state.busy == ProfileBusy.LOAD_DEMO,
          )
          Spacer(Modifier.height(6.dp))
          SecondaryButton(
            text = stringResource(R.string.profile_demo_clear),
            onClick = onRequestClearDemoData,
            enabled = !anyBusy,
          )
        }
      }

      Text(
        text = stringResource(R.string.profile_privacy_note),
        color = GitNoteMuted,
        fontSize = 12.sp,
        lineHeight = 19.sp,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp),
      )
    }
  }

  if (confirmation != null) {
    val copy =
      when (confirmation) {
        ProfileConfirmation.CLEAR_CACHE ->
          ConfirmCopy(
            titleRes = R.string.profile_dialog_cache_title,
            messageRes = R.string.profile_dialog_cache_message,
            confirmRes = R.string.profile_dialog_cache_confirm,
            busy = ProfileBusy.CLEAR_CACHE,
          )
        ProfileConfirmation.CLEAR_PERSONAL_DATA ->
          ConfirmCopy(
            titleRes = R.string.profile_dialog_personal_title,
            messageRes = R.string.profile_dialog_personal_message,
            confirmRes = R.string.profile_dialog_personal_confirm,
            busy = ProfileBusy.CLEAR_PERSONAL_DATA,
          )
        ProfileConfirmation.CLEAR_DEMO_DATA ->
          ConfirmCopy(
            titleRes = R.string.profile_dialog_demo_clear_title,
            messageRes = R.string.profile_dialog_demo_clear_message,
            confirmRes = R.string.profile_dialog_demo_clear_confirm,
            busy = ProfileBusy.CLEAR_DEMO,
          )
      }
    val confirming = state.busy == copy.busy
    AlertDialog(
      onDismissRequest = { if (!anyBusy) onCancelConfirmation() },
      title = {
        Text(
          text = stringResource(copy.titleRes),
          color = GitNoteInk,
          fontSize = 17.sp,
          lineHeight = 24.sp,
          fontWeight = FontWeight.Bold,
        )
      },
      text = {
        Text(
          text = stringResource(copy.messageRes),
          color = GitNoteBody,
          fontSize = 14.sp,
          lineHeight = 22.sp,
        )
      },
      confirmButton = {
        TextButton(onClick = onConfirmConfirmation, enabled = !anyBusy) {
          if (confirming) {
            CircularProgressIndicator(
              modifier = Modifier.size(14.dp),
              color = GitNoteRed,
              strokeWidth = 2.dp,
            )
            Spacer(Modifier.width(6.dp))
          }
          Text(
            text = stringResource(copy.confirmRes),
            color = if (anyBusy) GitNoteRed.copy(alpha = 0.5f) else GitNoteRed,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = onCancelConfirmation, enabled = !anyBusy) {
          Text(
            text = stringResource(R.string.profile_action_cancel),
            color = GitNoteMuted,
            fontSize = 14.sp,
          )
        }
      },
      containerColor = GitNoteSurface,
      shape = RoundedCornerShape(20.dp),
    )
  }

  if (notice != null) {
    val titleRes =
      when (notice) {
        ProfileNotice.CacheCleared -> R.string.profile_notice_cache_cleared_title
        ProfileNotice.PersonalDataCleared -> R.string.profile_notice_personal_cleared_title
        ProfileNotice.DemoDataLoaded -> R.string.profile_notice_demo_loaded_title
        ProfileNotice.DemoDataCleared -> R.string.profile_notice_demo_cleared_title
        is ProfileNotice.Error -> R.string.profile_notice_error_title
      }
    val message =
      when (notice) {
        ProfileNotice.CacheCleared -> stringResource(R.string.profile_notice_cache_cleared_message)
        ProfileNotice.PersonalDataCleared ->
          stringResource(R.string.profile_notice_personal_cleared_message)
        ProfileNotice.DemoDataLoaded -> stringResource(R.string.profile_notice_demo_loaded_message)
        ProfileNotice.DemoDataCleared -> stringResource(R.string.profile_notice_demo_cleared_message)
        is ProfileNotice.Error -> notice.error.userMessage()
      }
    AlertDialog(
      onDismissRequest = onDismissNotice,
      title = {
        Text(
          text = stringResource(titleRes),
          color = GitNoteInk,
          fontSize = 17.sp,
          lineHeight = 24.sp,
          fontWeight = FontWeight.Bold,
        )
      },
      text = {
        Text(text = message, color = GitNoteBody, fontSize = 14.sp, lineHeight = 22.sp)
      },
      confirmButton = {
        TextButton(onClick = onDismissNotice) {
          Text(
            text = stringResource(R.string.profile_action_ok),
            color = GitNoteRed,
            fontSize = 14.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      },
      containerColor = GitNoteSurface,
      shape = RoundedCornerShape(20.dp),
    )
  }
}

@Composable
private fun AccountHeader(account: Account?, onConnectGitHub: () -> Unit) {
  val guestName = stringResource(R.string.profile_guest_name)
  val displayName =
    account?.displayName?.trim()?.takeIf { it.isNotEmpty() }
      ?: account?.login?.trim()?.takeIf { it.isNotEmpty() }
      ?: guestName
  val handle =
    account?.login?.trim()?.takeIf { it.isNotEmpty() }?.let { "@$it" }
      ?: stringResource(R.string.profile_guest_subtitle)
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .padding(start = 20.dp, end = 20.dp, top = 26.dp, bottom = 20.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (account != null) {
      val avatarDescription = stringResource(R.string.profile_avatar_description, displayName)
      CoverArt(
        url = account.avatarUrl,
        title = displayName,
        modifier = Modifier.size(64.dp).semantics { contentDescription = avatarDescription },
        shape = CircleShape,
      )
    } else {
      val guestDescription = stringResource(R.string.profile_avatar_guest_description)
      Box(
        modifier =
          Modifier
            .size(64.dp)
            .clip(CircleShape)
            .background(GitNoteSoft)
            .semantics { contentDescription = guestDescription },
        contentAlignment = Alignment.Center,
      ) {
        Icon(
          imageVector = GitNoteIcons.Profile,
          contentDescription = null,
          tint = GitNoteMuted,
          modifier = Modifier.size(34.dp),
        )
      }
    }
    Spacer(Modifier.width(15.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = displayName,
        color = GitNoteInk,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-0.4).sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Spacer(Modifier.height(2.dp))
      Text(
        text = handle,
        color = GitNoteMuted,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
    }
    Spacer(Modifier.width(10.dp))
    PillActionButton(
      text =
        stringResource(
          if (account != null) R.string.profile_manage_github else R.string.profile_connect_github,
        ),
      onClick = onConnectGitHub,
    )
  }
}

/**
 * “AI 累计用量”摘要：只读展示仓库层已累计的 Token 与费用，不发起 AI 调用、不新增可点击入口。
 * 费用仅在服务商至少返回过一次费用（aiCostReported）时显示；否则明确提示未返回，不估算。
 */
@Composable
private fun AiUsageSummary(settings: AppSettings) {
  Column(modifier = Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 4.dp)) {
    AiUsageSummaryRow(
      label = stringResource(R.string.profile_row_ai_usage_tokens),
      value = formatTokenCount(settings.aiTotalTokens),
    )
    DividerLine(modifier = Modifier.fillMaxWidth(), color = GitNoteLine)
    AiUsageSummaryRow(
      label = stringResource(R.string.profile_row_ai_usage_cost),
      value =
        if (settings.aiCostReported) {
          formatUsdFromMicros(settings.aiTotalCostMicros)
        } else {
          stringResource(R.string.profile_hint_ai_usage_cost_unavailable)
        },
      muted = !settings.aiCostReported,
    )
    Text(
      text = stringResource(R.string.profile_ai_usage_note),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
      modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
    )
  }
}

@Composable
private fun AiUsageSummaryRow(label: String, value: String, muted: Boolean = false) {
  Row(
    modifier = Modifier.fillMaxWidth().heightIn(min = 42.dp).padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Text(
      text = label,
      color = GitNoteInk,
      fontSize = 15.sp,
      lineHeight = 21.sp,
      fontWeight = FontWeight.Medium,
      modifier = Modifier.weight(1f),
    )
    Spacer(Modifier.width(12.dp))
    Text(
      text = value,
      color = if (muted) GitNoteMuted else GitNoteInk,
      fontSize = 14.sp,
      lineHeight = 20.sp,
      fontWeight = if (muted) FontWeight.Normal else FontWeight.SemiBold,
      textAlign = TextAlign.End,
    )
  }
}

@Composable
private fun StatsRow(
  savedCount: Int,
  historyCount: Int,
  aiCacheCount: Int,
  onOpenSaved: () -> Unit,
  onOpenHistory: () -> Unit,
  onOpenAiCache: () -> Unit,
) {
  Row(modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 20.dp)) {
    StatItem(
      value = savedCount.toString(),
      label = stringResource(R.string.profile_stat_saved),
      onClickLabel = stringResource(R.string.profile_stat_open_saved),
      onClick = onOpenSaved,
      modifier = Modifier.weight(1f),
    )
    StatItem(
      value = historyCount.toString(),
      label = stringResource(R.string.profile_stat_history),
      onClickLabel = stringResource(R.string.profile_stat_open_history),
      onClick = onOpenHistory,
      modifier = Modifier.weight(1f),
    )
    StatItem(
      value = aiCacheCount.toString(),
      label = stringResource(R.string.profile_stat_ai),
      onClickLabel = stringResource(R.string.profile_stat_open_ai),
      onClick = onOpenAiCache,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun StatItem(
  value: String,
  label: String,
  onClickLabel: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(
    modifier =
      modifier
        .clip(RoundedCornerShape(12.dp))
        .clickable(role = Role.Button, onClickLabel = onClickLabel, onClick = onClick)
        .padding(vertical = 6.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      text = value,
      color = GitNoteInk,
      fontSize = 21.sp,
      lineHeight = 26.sp,
      fontWeight = FontWeight.Bold,
      maxLines = 1,
    )
    Spacer(Modifier.height(2.dp))
    Text(
      text = label,
      color = GitNoteMuted,
      fontSize = 13.sp,
      lineHeight = 18.sp,
      maxLines = 1,
    )
  }
}

@Composable
private fun SectionGap() {
  Box(modifier = Modifier.fillMaxWidth().height(8.dp).background(GitNoteFeedBackground))
}

@Composable
private fun ProfileSection(
  title: String,
  modifier: Modifier = Modifier,
  content: @Composable ColumnScope.() -> Unit,
) {
  Column(
    modifier =
      modifier
        .fillMaxWidth()
        .padding(horizontal = 18.dp)
        .padding(top = 6.dp, bottom = 10.dp),
  ) {
    Text(
      text = title,
      color = GitNotePlaceholder,
      fontSize = 13.sp,
      lineHeight = 18.sp,
      fontWeight = FontWeight.Normal,
      modifier = Modifier.padding(top = 8.dp, bottom = 2.dp),
    )
    content()
  }
}

@Composable
private fun ProfileRow(
  icon: ImageVector,
  title: String,
  modifier: Modifier = Modifier,
  hint: String? = null,
  onClick: (() -> Unit)? = null,
  enabled: Boolean = true,
  showDivider: Boolean = false,
  trailing: (@Composable () -> Unit)? = null,
) {
  val contentColor = if (enabled) GitNoteInk else GitNoteInk.copy(alpha = 0.4f)
  Column(modifier = modifier.fillMaxWidth()) {
    Row(
      modifier =
        Modifier
          .fillMaxWidth()
          .heightIn(min = 57.dp)
          .then(
            if (onClick != null) {
              Modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            } else {
              Modifier
            },
          )
          .padding(vertical = 8.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = contentColor,
        modifier = Modifier.size(20.dp),
      )
      Spacer(Modifier.width(11.dp))
      Text(
        text = title,
        color = contentColor,
        fontSize = 15.sp,
        lineHeight = 21.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.weight(1f),
      )
      if (!hint.isNullOrBlank()) {
        Spacer(Modifier.width(8.dp))
        Text(
          text = hint,
          color = GitNoteMuted,
          fontSize = 13.sp,
          lineHeight = 18.sp,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
          textAlign = TextAlign.End,
          modifier = Modifier.widthIn(max = 172.dp),
        )
      }
      if (trailing != null) {
        Spacer(Modifier.width(8.dp))
        trailing()
      } else if (onClick != null) {
        Spacer(Modifier.width(2.dp))
        Icon(
          imageVector = GitNoteIcons.Next,
          contentDescription = null,
          tint = GitNoteIconFaint,
          modifier = Modifier.size(16.dp),
        )
      }
    }
    if (showDivider) {
      DividerLine(modifier = Modifier.fillMaxWidth(), color = GitNoteLine)
    }
  }
}

@Composable
private fun PillActionButton(
  text: String,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Box(
    modifier =
      modifier
        .heightIn(min = 40.dp)
        .clip(RoundedCornerShape(22.dp))
        .background(GitNoteSoft)
        .clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp),
    contentAlignment = Alignment.Center,
  ) {
    Text(
      text = text,
      color = GitNoteInk,
      fontSize = 13.5.sp,
      lineHeight = 18.sp,
      fontWeight = FontWeight.SemiBold,
      maxLines = 1,
    )
  }
}

/** 纯视觉开关；交互与 Switch 语义由外层整行 toggleable 提供。 */
@Composable
private fun ProfileSwitch(
  checked: Boolean,
  enabled: Boolean,
  modifier: Modifier = Modifier,
) {
  val thumbOffset by animateDpAsState(
    targetValue = if (checked) 17.dp else 0.dp,
    label = "profileSwitchThumb",
  )
  val trackColor = if (checked) GitNoteRed else Color(0xFFCBCCD3)
  val alpha = if (enabled) 1f else 0.55f
  Box(
    modifier =
      modifier
        .width(42.dp)
        .height(25.dp)
        .clip(RoundedCornerShape(13.dp))
        .background(trackColor.copy(alpha = alpha))
        .padding(3.dp)
        .clearAndSetSemantics {},
    contentAlignment = Alignment.CenterStart,
  ) {
    Box(
      modifier =
        Modifier
          .offset(x = thumbOffset)
          .size(19.dp)
          .shadow(1.dp, CircleShape)
          .clip(CircleShape)
          .background(Color.White.copy(alpha = alpha)),
    )
  }
}

@Composable
private fun RowLoadingIndicator() {
  CircularProgressIndicator(
    modifier = Modifier.size(16.dp),
    color = GitNoteRed,
    strokeWidth = 2.dp,
  )
}

private data class ConfirmCopy(
  @param:StringRes val titleRes: Int,
  @param:StringRes val messageRes: Int,
  @param:StringRes val confirmRes: Int,
  val busy: ProfileBusy,
)

private const val BYTES_PER_KB = 1024L
private const val BYTES_PER_MB = 1024L * 1024L
private const val BYTES_PER_GB = 1024L * 1024L * 1024L

/** 缓存占用展示：B / KB / MB / GB，单位文案来自 strings_profile.xml。 */
@Composable
private fun formatCacheSize(bytes: Long): String {
  val safeBytes = bytes.coerceAtLeast(0L)
  return when {
    safeBytes >= BYTES_PER_GB ->
      stringResource(R.string.profile_size_gb, String.format(Locale.US, "%.1f", safeBytes / BYTES_PER_GB.toDouble()))
    safeBytes >= BYTES_PER_MB ->
      stringResource(R.string.profile_size_mb, String.format(Locale.US, "%.1f", safeBytes / BYTES_PER_MB.toDouble()))
    safeBytes >= BYTES_PER_KB ->
      stringResource(R.string.profile_size_kb, String.format(Locale.US, "%.1f", safeBytes / BYTES_PER_KB.toDouble()))
    else -> stringResource(R.string.profile_size_bytes, safeBytes)
  }
}

/** 将仓库层 [AppError] 映射为本页文案（全部来自 strings_profile.xml）。 */
@Composable
internal fun AppError.userMessage(): String =
  when (this) {
    AppError.Offline -> stringResource(R.string.profile_error_offline)
    AppError.Unauthorized -> stringResource(R.string.profile_error_unauthorized)
    AppError.NotFound -> stringResource(R.string.profile_error_not_found)
    AppError.Timeout -> stringResource(R.string.profile_error_timeout)
    AppError.Cancelled -> stringResource(R.string.profile_error_cancelled)
    AppError.NoAiKey -> stringResource(R.string.profile_error_no_ai_key)
    AppError.NotConfigured -> stringResource(R.string.profile_error_not_configured)
    is AppError.Http -> stringResource(R.string.profile_error_http, code)
    is AppError.RateLimited -> stringResource(R.string.profile_error_rate_limited)
    is AppError.Validation ->
      if (reason.isBlank()) stringResource(R.string.profile_error_unknown) else stringResource(R.string.profile_error_validation, reason)
    is AppError.Unknown -> stringResource(R.string.profile_error_unknown)
  }
