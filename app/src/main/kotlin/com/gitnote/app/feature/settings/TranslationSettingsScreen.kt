package com.gitnote.app.feature.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteDanger
import com.gitnote.app.core.designsystem.theme.GitNoteIndigo
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoSoft
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.core.model.TranslationLanguages
import com.gitnote.app.domain.repository.GitNoteRepository

@Composable
fun TranslationSettingsRoute(
  repository: GitNoteRepository,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: TranslationSettingsViewModel =
    viewModel(factory = TranslationSettingsViewModel.factory(repository))
  val state by viewModel.state.collectAsStateWithLifecycle()
  TranslationSettingsScreen(
    state = state,
    onBack = onBack,
    onEngineChange = viewModel::selectEngine,
    onTargetLanguageChange = viewModel::selectTargetLanguage,
    onDownloadPack = viewModel::downloadLanguagePack,
    onDeletePack = viewModel::deleteLanguagePack,
    onTranslateDescriptionsChange = viewModel::setTranslateDescriptions,
    modifier = modifier,
  )
}

@Composable
internal fun TranslationSettingsScreen(
  state: TranslationSettingsUiState,
  onBack: () -> Unit,
  onEngineChange: (TranslationEngine) -> Unit,
  onTargetLanguageChange: (String) -> Unit,
  onDownloadPack: (String) -> Unit,
  onDeletePack: (String) -> Unit,
  onTranslateDescriptionsChange: (Boolean) -> Unit,
  modifier: Modifier = Modifier,
) {
  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(
      title = stringResource(R.string.translation_settings_title),
      onBack = onBack,
      showDivider = true,
    )
    if (!state.loaded) {
      LoadingState(modifier = Modifier.fillMaxWidth().weight(1f))
    } else {
      Column(
        modifier =
          Modifier
            .fillMaxWidth()
            .weight(1f)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(top = 14.dp, bottom = 28.dp),
      ) {
        val feedback =
          when (state.feedback) {
            TranslationSettingsFeedback.EngineSaved ->
              stringResource(
                R.string.translation_settings_feedback_engine,
                stringResource(
                  if (state.engine == TranslationEngine.LOCAL) {
                    R.string.translation_settings_engine_local_title
                  } else {
                    R.string.translation_settings_engine_ai_title
                  },
                ),
              )
            TranslationSettingsFeedback.TargetLanguageSaved ->
              stringResource(R.string.translation_settings_feedback_target)
            TranslationSettingsFeedback.PackDownloaded ->
              stringResource(R.string.translation_settings_feedback_downloaded)
            TranslationSettingsFeedback.PackDeleted ->
              stringResource(R.string.translation_settings_feedback_deleted)
            TranslationSettingsFeedback.TranslateDescriptionsSaved ->
              stringResource(
                if (state.translateDescriptions) {
                  R.string.translation_settings_feedback_descriptions_on
                } else {
                  R.string.translation_settings_feedback_descriptions_off
                },
              )
            null -> null
          }
        feedback?.let {
          SettingsNoticeBanner(text = it)
          Spacer(Modifier.height(12.dp))
        }
        state.error?.let {
          SettingsErrorBanner(text = settingsErrorText(it))
          Spacer(Modifier.height(12.dp))
        }

        SectionTitle(text = stringResource(R.string.translation_settings_heading))
        SelectableSettingCard(
          title = stringResource(R.string.translation_settings_engine_ai_title),
          body = stringResource(R.string.translation_settings_engine_ai_body),
          selected = state.engine == TranslationEngine.AI,
          enabled = !state.busy,
          onClick = { onEngineChange(TranslationEngine.AI) },
        )
        Spacer(Modifier.height(8.dp))
        SelectableSettingCard(
          title = stringResource(R.string.translation_settings_engine_local_title),
          body = stringResource(R.string.translation_settings_engine_local_body),
          selected = state.engine == TranslationEngine.LOCAL,
          enabled = !state.busy,
          onClick = { onEngineChange(TranslationEngine.LOCAL) },
        )
        if (state.pending == TranslationSettingsPending.Engine) {
          PendingRow(text = stringResource(R.string.translation_settings_engine_pending))
        }
        Spacer(Modifier.height(10.dp))
        Text(
          text =
            stringResource(
              if (state.engine == TranslationEngine.LOCAL) {
                R.string.translation_settings_local_hint
              } else {
                R.string.translation_settings_ai_hint
              },
            ),
          color = GitNoteMuted,
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
        )
        if (state.engine == TranslationEngine.AI && !state.keyConfigured) {
          Spacer(Modifier.height(4.dp))
          Text(
            text = stringResource(R.string.translation_settings_api_no_key_note),
            color = GitNoteDanger,
            fontSize = 12.5.sp,
            lineHeight = 19.sp,
          )
        }

        Spacer(Modifier.height(22.dp))
        SectionTitle(text = stringResource(R.string.translation_settings_language_heading))
        SelectableSettingCard(
          title = stringResource(R.string.translation_settings_language_zh),
          tag = stringResource(R.string.translation_settings_language_zh_tag),
          selected = state.targetLanguage == TranslationLanguages.ZH_CN,
          enabled = !state.busy,
          onClick = { onTargetLanguageChange(TranslationLanguages.ZH_CN) },
        )
        Spacer(Modifier.height(8.dp))
        SelectableSettingCard(
          title = stringResource(R.string.translation_settings_language_en),
          tag = stringResource(R.string.translation_settings_language_en_tag),
          selected = state.targetLanguage == TranslationLanguages.EN,
          enabled = !state.busy,
          onClick = { onTargetLanguageChange(TranslationLanguages.EN) },
        )
        if (state.pending == TranslationSettingsPending.TargetLanguage) {
          PendingRow(text = stringResource(R.string.translation_settings_language_pending))
        }
        Spacer(Modifier.height(8.dp))
        Text(
          text = stringResource(R.string.translation_settings_language_note),
          color = GitNoteMuted,
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
        )

        Spacer(Modifier.height(22.dp))
        SectionTitle(text = stringResource(R.string.translation_settings_descriptions_heading))
        Row(
          modifier =
            Modifier
              .fillMaxWidth()
              .clip(RoundedCornerShape(14.dp))
              .background(if (state.translateDescriptions) GitNoteIndigoSoft else GitNoteSoft)
              .then(
                if (state.translateDescriptions) {
                  Modifier.border(1.dp, GitNoteIndigo, RoundedCornerShape(14.dp))
                } else {
                  Modifier
                },
              )
              .toggleable(
                value = state.translateDescriptions,
                enabled = !state.busy,
                role = Role.Switch,
                onValueChange = onTranslateDescriptionsChange,
              )
              .padding(horizontal = 14.dp, vertical = 12.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          Column(modifier = Modifier.weight(1f)) {
            Text(
              text = stringResource(R.string.translation_settings_descriptions_title),
              color = GitNoteInk,
              fontSize = 15.sp,
              lineHeight = 21.sp,
              fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
              text = stringResource(R.string.translation_settings_descriptions_body),
              color = GitNoteMuted,
              fontSize = 12.5.sp,
              lineHeight = 19.sp,
            )
          }
          Spacer(Modifier.width(8.dp))
          Switch(
            checked = state.translateDescriptions,
            onCheckedChange = null,
            enabled = !state.busy,
          )
        }
        if (state.pending == TranslationSettingsPending.TranslateDescriptions) {
          PendingRow(text = stringResource(R.string.translation_settings_descriptions_pending))
        }
        Spacer(Modifier.height(8.dp))
        Text(
          text =
            stringResource(
              if (state.engine == TranslationEngine.LOCAL) {
                R.string.translation_settings_descriptions_local_note
              } else {
                R.string.translation_settings_descriptions_ai_note
              },
            ),
          color = if (state.engine == TranslationEngine.AI && !state.keyConfigured) {
            GitNoteDanger
          } else {
            GitNoteMuted
          },
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
        )

        Spacer(Modifier.height(22.dp))
        SectionTitle(text = stringResource(R.string.translation_settings_packs_heading))
        Text(
          text = stringResource(R.string.translation_settings_packs_note),
          color = GitNoteMuted,
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
        )
        Spacer(Modifier.height(10.dp))
        for (pack in state.packs) {
          LanguagePackCard(
            pack = pack,
            packsLoading = state.packsLoading,
            busy = state.busy,
            onDownload = { onDownloadPack(pack.languageTag) },
            onDelete = { onDeletePack(pack.languageTag) },
          )
          Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(
          text = stringResource(R.string.translation_settings_attribution),
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 18.sp,
        )
      }
    }
  }
}

@Composable
private fun SectionTitle(text: String) {
  Text(
    text = text,
    color = GitNoteInk,
    fontSize = 17.sp,
    lineHeight = 24.sp,
    fontWeight = FontWeight.Bold,
  )
  Spacer(Modifier.height(10.dp))
}

@Composable
private fun SelectableSettingCard(
  title: String,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
  modifier: Modifier = Modifier,
  body: String? = null,
  tag: String? = null,
) {
  val shape = RoundedCornerShape(14.dp)
  Row(
    modifier =
      modifier
        .fillMaxWidth()
        .clip(shape)
        .background(if (selected) GitNoteIndigoSoft else GitNoteSoft)
        .then(if (selected) Modifier.border(1.dp, GitNoteIndigo, shape) else Modifier)
        .selectable(
          selected = selected,
          enabled = enabled,
          role = Role.RadioButton,
          onClick = onClick,
        )
        .padding(horizontal = 14.dp, vertical = 12.dp),
    verticalAlignment = Alignment.Top,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = title,
          color = GitNoteInk,
          fontSize = 15.sp,
          lineHeight = 21.sp,
          fontWeight = FontWeight.SemiBold,
        )
        if (tag != null) {
          Spacer(Modifier.width(8.dp))
          Text(
            text = tag,
            color = GitNoteMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
          )
        }
      }
      if (body != null) {
        Spacer(Modifier.height(4.dp))
        Text(
          text = body,
          color = GitNoteMuted,
          fontSize = 12.5.sp,
          lineHeight = 19.sp,
        )
      }
    }
    if (selected) {
      Spacer(Modifier.width(8.dp))
      Icon(
        imageVector = GitNoteIcons.Check,
        contentDescription = null,
        tint = GitNoteIndigo,
        modifier = Modifier.padding(top = 1.dp).size(18.dp),
      )
    }
  }
}

@Composable
private fun PendingRow(text: String) {
  Row(
    modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    CircularProgressIndicator(
      modifier = Modifier.size(14.dp),
      color = GitNoteIndigo,
      strokeWidth = 2.dp,
    )
    Spacer(Modifier.width(8.dp))
    Text(text = text, color = GitNoteMuted, fontSize = 12.5.sp, lineHeight = 18.sp)
  }
}

@Composable
private fun LanguagePackCard(
  pack: LanguagePackUiState,
  packsLoading: Boolean,
  busy: Boolean,
  onDownload: () -> Unit,
  onDelete: () -> Unit,
) {
  val label =
    stringResource(
      if (pack.languageTag == TranslationLanguages.ZH_CN) {
        R.string.translation_settings_language_zh
      } else {
        R.string.translation_settings_language_en
      },
    )
  val builtIn = TranslationLanguages.isBuiltIn(pack.languageTag)
  val status =
    when {
      builtIn -> stringResource(R.string.translation_settings_pack_built_in)
      pack.downloading -> stringResource(R.string.translation_settings_pack_downloading)
      pack.deleting -> stringResource(R.string.translation_settings_pack_deleting)
      packsLoading && !pack.downloaded ->
        stringResource(R.string.translation_settings_pack_loading)
      pack.downloaded -> stringResource(R.string.translation_settings_pack_downloaded)
      else -> stringResource(R.string.translation_settings_pack_not_downloaded)
    }
  val statusColor =
    when {
      builtIn -> GitNoteMuted
      pack.downloaded && !pack.deleting && !packsLoading -> GitNoteIndigoDeep
      else -> GitNoteMuted
    }
  val shape = RoundedCornerShape(14.dp)
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(shape)
        .background(GitNoteSoft)
        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Column(modifier = Modifier.weight(1f)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
          text = label,
          color = GitNoteInk,
          fontSize = 14.5.sp,
          lineHeight = 20.sp,
          fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.width(8.dp))
        Text(
          text = pack.languageTag,
          color = GitNoteMuted,
          fontSize = 12.sp,
          lineHeight = 17.sp,
        )
      }
      Spacer(Modifier.height(2.dp))
      Text(
        text = status,
        color = statusColor,
        fontSize = 12.sp,
        lineHeight = 17.sp,
        fontWeight = if (pack.downloaded && !packsLoading) FontWeight.Medium else FontWeight.Normal,
      )
    }
    when {
      builtIn -> Unit
      pack.downloading || pack.deleting -> {
        Box(
          modifier = Modifier.width(76.dp).padding(vertical = 8.dp),
          contentAlignment = Alignment.Center,
        ) {
          CircularProgressIndicator(
            modifier = Modifier.size(18.dp),
            color = GitNoteIndigo,
            strokeWidth = 2.dp,
          )
        }
      }
      pack.downloaded -> {
        TextButton(
          onClick = onDelete,
          enabled = !busy,
        ) {
          Text(
            text = stringResource(R.string.translation_settings_pack_delete),
            color = if (busy) GitNoteMuted else GitNoteDanger,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
      else -> {
        TextButton(
          onClick = onDownload,
          enabled = !busy && !packsLoading,
        ) {
          Text(
            text = stringResource(R.string.translation_settings_pack_download),
            color = if (busy || packsLoading) GitNoteMuted else GitNoteIndigo,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}
