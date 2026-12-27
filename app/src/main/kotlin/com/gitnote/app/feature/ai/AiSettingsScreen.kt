package com.gitnote.app.feature.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gitnote.app.R
import com.gitnote.app.core.designsystem.components.LoadingState
import com.gitnote.app.core.designsystem.components.PrimaryButton
import com.gitnote.app.core.designsystem.components.ScreenTopBar
import com.gitnote.app.core.designsystem.icons.GitNoteIcons
import com.gitnote.app.core.designsystem.theme.GitNoteBody
import com.gitnote.app.core.designsystem.theme.GitNoteIndigo
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoDeep
import com.gitnote.app.core.designsystem.theme.GitNoteIndigoSoft
import com.gitnote.app.core.designsystem.theme.GitNoteInk
import com.gitnote.app.core.designsystem.theme.GitNoteMuted
import com.gitnote.app.core.designsystem.theme.GitNoteRed
import com.gitnote.app.core.designsystem.theme.GitNoteRose
import com.gitnote.app.core.designsystem.theme.GitNoteSoft
import com.gitnote.app.core.designsystem.theme.GitNoteSurface
import com.gitnote.app.domain.repository.GitNoteRepository

/**
 * AI 设置页面入口（BYOK：Base URL / 模型 / API Key / 目标语言）。
 *
 * - 只通过 [AiSettingsViewModel] 观察 `observeSettings()`；已保存的 Key 不会被读回或显示，
 *   仅展示“已保存，输入新 Key 可替换”的掩码提示与“移除 Key”。
 * - 路由填满父容器、不渲染底栏、不重复安全区 padding（由根 Scaffold 处理），
 *   返回动作交给 [onBack]。
 */
@Composable
fun AiSettingsRoute(
  repository: GitNoteRepository,
  onBack: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val viewModel: AiSettingsViewModel = viewModel(factory = AiSettingsViewModel.factory(repository))
  val state by viewModel.state.collectAsStateWithLifecycle()
  AiSettingsScreen(
    state = state,
    onBack = onBack,
    onBaseUrlChange = viewModel::onBaseUrlChange,
    onModelChange = viewModel::onModelChange,
    onTargetLanguageChange = viewModel::onTargetLanguageChange,
    onApiKeyChange = viewModel::onApiKeyChange,
    onSave = viewModel::save,
    onRemoveKey = viewModel::removeKey,
    modifier = modifier,
  )
}

@Composable
internal fun AiSettingsScreen(
  state: AiSettingsUiState,
  onBack: () -> Unit,
  onBaseUrlChange: (String) -> Unit,
  onModelChange: (String) -> Unit,
  onTargetLanguageChange: (String) -> Unit,
  onApiKeyChange: (String) -> Unit,
  onSave: () -> Unit,
  onRemoveKey: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var keyVisible by rememberSaveable { mutableStateOf(false) }
  Column(modifier = modifier.fillMaxSize().background(GitNoteSurface)) {
    ScreenTopBar(
      title = stringResource(R.string.ai_settings_title),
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
        Text(
          text = stringResource(R.string.ai_settings_heading),
          color = GitNoteInk,
          fontSize = 20.sp,
          lineHeight = 28.sp,
          fontWeight = FontWeight.Bold,
          letterSpacing = (-0.3).sp,
        )
        Spacer(Modifier.height(6.dp))
        Text(
          text = stringResource(R.string.ai_settings_intro),
          color = GitNoteMuted,
          fontSize = 13.sp,
          lineHeight = 21.sp,
        )
        Spacer(Modifier.height(16.dp))
        state.feedback?.let { feedback ->
          AiSettingsFeedbackBanner(feedback = feedback)
          Spacer(Modifier.height(12.dp))
        }
        BaseUrlField(state = state, onChange = onBaseUrlChange)
        Spacer(Modifier.height(8.dp))
        ModelField(state = state, onChange = onModelChange)
        Spacer(Modifier.height(8.dp))
        ApiKeyField(
          state = state,
          keyVisible = keyVisible,
          onToggleVisible = { keyVisible = !keyVisible },
          onChange = onApiKeyChange,
          onRemoveKey = onRemoveKey,
        )
        Spacer(Modifier.height(18.dp))
        TargetLanguageField(state = state, onSelect = onTargetLanguageChange)
        Spacer(Modifier.height(20.dp))
        PrimaryButton(
          text =
            stringResource(
              if (state.saving) R.string.ai_settings_saving else R.string.ai_settings_save,
            ),
          onClick = onSave,
          enabled = state.canSubmit,
          loading = state.saving,
        )
        Spacer(Modifier.height(24.dp))
        PrivacySection()
      }
    }
  }
}

@Composable
private fun AiSettingsFeedbackBanner(feedback: AiSettingsFeedback) {
  val isSuccess = feedback is AiSettingsFeedback.Saved || feedback is AiSettingsFeedback.KeyRemoved
  val container = if (isSuccess) GitNoteIndigoSoft else GitNoteRose
  val content = if (isSuccess) GitNoteIndigoDeep else GitNoteRed
  val message =
    when (feedback) {
      is AiSettingsFeedback.Saved ->
        stringResource(
          if (feedback.keySaved) R.string.ai_settings_saved_with_key else R.string.ai_settings_saved,
        )
      AiSettingsFeedback.KeyRemoved -> stringResource(R.string.ai_settings_key_removed)
      AiSettingsFeedback.FixFields -> stringResource(R.string.ai_settings_fix_fields)
      is AiSettingsFeedback.Error -> aiErrorText(feedback.error)
    }
  Row(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(12.dp))
        .background(container)
        .padding(horizontal = 12.dp, vertical = 10.dp)
        .semantics(mergeDescendants = true) {},
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (isSuccess) {
      Icon(
        imageVector = GitNoteIcons.Check,
        contentDescription = null,
        tint = content,
        modifier = Modifier.size(16.dp),
      )
      Spacer(Modifier.width(8.dp))
    }
    Text(
      text = message,
      color = content,
      fontSize = 13.sp,
      lineHeight = 19.sp,
      fontWeight = FontWeight.Medium,
      modifier = Modifier.weight(1f),
    )
  }
}

@Composable
private fun BaseUrlField(state: AiSettingsUiState, onChange: (String) -> Unit) {
  val error = state.errors.baseUrl
  OutlinedTextField(
    value = state.baseUrl,
    onValueChange = onChange,
    modifier = Modifier.fillMaxWidth(),
    enabled = state.canSubmit,
    label = { Text(stringResource(R.string.ai_settings_base_url_label)) },
    placeholder = { Text(stringResource(R.string.ai_settings_base_url_placeholder)) },
    supportingText = {
      Text(
        text = error?.let { aiSettingsFieldErrorText(it) } ?: stringResource(R.string.ai_settings_base_url_support),
        color = if (error != null) GitNoteRed else GitNoteMuted,
      )
    },
    isError = error != null,
    singleLine = true,
    shape = RoundedCornerShape(12.dp),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
  )
}

@Composable
private fun ModelField(state: AiSettingsUiState, onChange: (String) -> Unit) {
  val error = state.errors.model
  OutlinedTextField(
    value = state.model,
    onValueChange = onChange,
    modifier = Modifier.fillMaxWidth(),
    enabled = state.canSubmit,
    label = { Text(stringResource(R.string.ai_settings_model_label)) },
    placeholder = { Text(stringResource(R.string.ai_settings_model_placeholder)) },
    supportingText = {
      Text(
        text = error?.let { aiSettingsFieldErrorText(it) } ?: stringResource(R.string.ai_settings_model_support),
        color = if (error != null) GitNoteRed else GitNoteMuted,
      )
    },
    isError = error != null,
    singleLine = true,
    shape = RoundedCornerShape(12.dp),
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, imeAction = ImeAction.Next),
  )
}

/** 新 Key 输入仅用于本次保存；已保存的 Key 不读回，只显示静态掩码与移除入口。 */
@Composable
private fun ApiKeyField(
  state: AiSettingsUiState,
  keyVisible: Boolean,
  onToggleVisible: () -> Unit,
  onChange: (String) -> Unit,
  onRemoveKey: () -> Unit,
) {
  Column(modifier = Modifier.fillMaxWidth()) {
    OutlinedTextField(
      value = state.apiKeyInput,
      onValueChange = onChange,
      modifier = Modifier.fillMaxWidth(),
      enabled = state.canSubmit,
      label = { Text(stringResource(R.string.ai_settings_key_label)) },
      placeholder = {
        Text(
          stringResource(
            if (state.keyConfigured) {
              R.string.ai_settings_key_placeholder_replace
            } else {
              R.string.ai_settings_key_placeholder_new
            },
          ),
        )
      },
      trailingIcon = {
        if (state.apiKeyInput.isNotEmpty()) {
          TextButton(onClick = onToggleVisible, enabled = state.canSubmit) {
            Text(
              text =
                stringResource(
                  if (keyVisible) R.string.ai_settings_key_hide else R.string.ai_settings_key_show,
                ),
              color = GitNoteIndigo,
              fontSize = 13.sp,
              fontWeight = FontWeight.SemiBold,
            )
          }
        }
      },
      supportingText = {
        Text(
          text =
            stringResource(
              if (state.keyConfigured) {
                R.string.ai_settings_key_support_saved
              } else {
                R.string.ai_settings_key_support_empty
              },
            ),
          color = GitNoteMuted,
        )
      },
      visualTransformation =
        if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
      keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
      singleLine = true,
      shape = RoundedCornerShape(12.dp),
    )
    if (state.keyConfigured) {
      Spacer(Modifier.height(8.dp))
      Row(
        modifier =
          Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(GitNoteSoft)
            .padding(start = 12.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Icon(
          imageVector = GitNoteIcons.Lock,
          contentDescription = null,
          tint = GitNoteMuted,
          modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = stringResource(R.string.ai_settings_key_saved_badge),
            color = GitNoteInk,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            fontWeight = FontWeight.Medium,
          )
          Spacer(Modifier.height(2.dp))
          Text(
            text = stringResource(R.string.ai_settings_key_masked),
            color = GitNoteMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            letterSpacing = 1.5.sp,
          )
        }
        Spacer(Modifier.width(6.dp))
        TextButton(
          onClick = onRemoveKey,
          enabled = state.canSubmit,
          colors = ButtonDefaults.textButtonColors(contentColor = GitNoteRed),
        ) {
          Text(
            text =
              stringResource(
                if (state.removingKey) R.string.ai_settings_key_removing else R.string.ai_settings_key_remove,
              ),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

@Composable
private fun TargetLanguageField(state: AiSettingsUiState, onSelect: (String) -> Unit) {
  Column(modifier = Modifier.fillMaxWidth()) {
    Text(
      text = stringResource(R.string.ai_settings_language_label),
      color = GitNoteInk,
      fontSize = 14.sp,
      lineHeight = 20.sp,
      fontWeight = FontWeight.SemiBold,
    )
    Spacer(Modifier.height(8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
      LanguageOption(
        label = stringResource(R.string.ai_settings_language_zh),
        selected = state.targetLanguage == AiSettingsRules.TARGET_LANGUAGE_ZH,
        enabled = state.canSubmit,
        onClick = { onSelect(AiSettingsRules.TARGET_LANGUAGE_ZH) },
      )
      LanguageOption(
        label = stringResource(R.string.ai_settings_language_en),
        selected = state.targetLanguage == AiSettingsRules.TARGET_LANGUAGE_EN,
        enabled = state.canSubmit,
        onClick = { onSelect(AiSettingsRules.TARGET_LANGUAGE_EN) },
      )
    }
    Spacer(Modifier.height(6.dp))
    Text(
      text = stringResource(R.string.ai_settings_language_support),
      color = GitNoteMuted,
      fontSize = 12.sp,
      lineHeight = 18.sp,
    )
  }
}

@Composable
private fun LanguageOption(
  label: String,
  selected: Boolean,
  enabled: Boolean,
  onClick: () -> Unit,
) {
  val container = if (selected) GitNoteIndigoSoft else GitNoteSoft
  val content = if (selected) GitNoteIndigoDeep else GitNoteBody
  Row(
    modifier =
      Modifier
        .heightIn(min = 40.dp)
        .clip(RoundedCornerShape(20.dp))
        .background(container.copy(alpha = if (enabled) 1f else 0.5f))
        .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
        .padding(horizontal = 14.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    if (selected) {
      Icon(
        imageVector = GitNoteIcons.Check,
        contentDescription = null,
        tint = content,
        modifier = Modifier.size(14.dp),
      )
      Spacer(Modifier.width(5.dp))
    }
    Text(
      text = label,
      color = content,
      fontSize = 13.sp,
      lineHeight = 18.sp,
      fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
      maxLines = 1,
    )
  }
}

@Composable
private fun PrivacySection() {
  Column(
    modifier =
      Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(GitNoteSoft)
        .padding(16.dp),
  ) {
    Text(
      text = stringResource(R.string.ai_settings_privacy_title),
      color = GitNoteInk,
      fontSize = 14.sp,
      lineHeight = 20.sp,
      fontWeight = FontWeight.Bold,
    )
    PrivacyItem(
      icon = GitNoteIcons.Ai,
      title = stringResource(R.string.ai_settings_privacy_on_demand_title),
      body = stringResource(R.string.ai_settings_privacy_on_demand_body),
    )
    PrivacyItem(
      icon = GitNoteIcons.Globe,
      title = stringResource(R.string.ai_settings_privacy_direct_title),
      body = stringResource(R.string.ai_settings_privacy_direct_body),
    )
    PrivacyItem(
      icon = GitNoteIcons.Lock,
      title = stringResource(R.string.ai_settings_privacy_keystore_title),
      body = stringResource(R.string.ai_settings_privacy_keystore_body),
    )
  }
}

@Composable
private fun PrivacyItem(icon: ImageVector, title: String, body: String) {
  Row(modifier = Modifier.fillMaxWidth().padding(top = 12.dp)) {
    Box(
      modifier =
        Modifier
          .size(30.dp)
          .clip(RoundedCornerShape(9.dp))
          .background(GitNoteSurface),
      contentAlignment = Alignment.Center,
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = GitNoteIndigo,
        modifier = Modifier.size(16.dp),
      )
    }
    Spacer(Modifier.width(10.dp))
    Column(modifier = Modifier.weight(1f)) {
      Text(
        text = title,
        color = GitNoteInk,
        fontSize = 13.sp,
        lineHeight = 19.sp,
        fontWeight = FontWeight.SemiBold,
      )
      Spacer(Modifier.height(2.dp))
      Text(text = body, color = GitNoteMuted, fontSize = 12.sp, lineHeight = 19.sp)
    }
  }
}

@Composable
private fun aiSettingsFieldErrorText(error: AiSettingsFieldError): String =
  when (error) {
    AiSettingsFieldError.BASE_URL_REQUIRED ->
      stringResource(R.string.ai_settings_base_url_error_required)
    AiSettingsFieldError.BASE_URL_INVALID ->
      stringResource(R.string.ai_settings_base_url_error_invalid)
    AiSettingsFieldError.BASE_URL_MUST_USE_HTTPS ->
      stringResource(R.string.ai_settings_base_url_error_https)
    AiSettingsFieldError.MODEL_REQUIRED ->
      stringResource(R.string.ai_settings_model_error_required)
    AiSettingsFieldError.MODEL_TOO_LONG ->
      stringResource(R.string.ai_settings_model_error_too_long, AiSettingsRules.MODEL_MAX_LENGTH)
    AiSettingsFieldError.MODEL_INVALID ->
      stringResource(R.string.ai_settings_model_error_invalid)
  }
