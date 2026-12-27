package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.AppSettings
import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * AI 设置的纯规则：目标语言白名单、表单校验。
 * 不依赖 Android 框架，便于本地单测。
 */
object AiSettingsRules {
  const val TARGET_LANGUAGE_ZH: String = "zh-CN"
  const val TARGET_LANGUAGE_EN: String = "en"
  val TARGET_LANGUAGES: List<String> = listOf(TARGET_LANGUAGE_ZH, TARGET_LANGUAGE_EN)
  const val DEFAULT_TARGET_LANGUAGE: String = TARGET_LANGUAGE_ZH
  const val MODEL_MAX_LENGTH: Int = 100
  const val BASE_URL_MAX_LENGTH: Int = 2048

  /** 只接受白名单语言；其它值回退到默认 zh-CN。 */
  fun normalizeTargetLanguage(value: String): String =
    value.trim().takeIf { it in TARGET_LANGUAGES } ?: DEFAULT_TARGET_LANGUAGE
}

enum class AiSettingsFieldError {
  BASE_URL_REQUIRED,
  BASE_URL_INVALID,
  BASE_URL_MUST_USE_HTTPS,
  MODEL_REQUIRED,
  MODEL_TOO_LONG,
  MODEL_INVALID,
}

data class AiSettingsValidationErrors(
  val baseUrl: AiSettingsFieldError? = null,
  val model: AiSettingsFieldError? = null,
) {
  val hasErrors: Boolean
    get() = baseUrl != null || model != null
}

/** 表单校验：Base URL 必须是 https 且无 query/fragment；模型名必填、限长、不含空白/控制字符。 */
fun validateAiSettingsForm(baseUrl: String, model: String): AiSettingsValidationErrors =
  AiSettingsValidationErrors(
    baseUrl = validateBaseUrl(baseUrl),
    model = validateModel(model),
  )

private fun validateBaseUrl(raw: String): AiSettingsFieldError? {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) return AiSettingsFieldError.BASE_URL_REQUIRED
  if (trimmed.length > AiSettingsRules.BASE_URL_MAX_LENGTH) return AiSettingsFieldError.BASE_URL_INVALID
  val uri =
    try {
      URI(trimmed)
    } catch (e: URISyntaxException) {
      return AiSettingsFieldError.BASE_URL_INVALID
    }
  val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return AiSettingsFieldError.BASE_URL_INVALID
  if (scheme != "https") {
    return if (scheme == "http") {
      AiSettingsFieldError.BASE_URL_MUST_USE_HTTPS
    } else {
      AiSettingsFieldError.BASE_URL_INVALID
    }
  }
  if (uri.host.isNullOrBlank()) return AiSettingsFieldError.BASE_URL_INVALID
  if (uri.rawQuery != null || uri.rawFragment != null) return AiSettingsFieldError.BASE_URL_INVALID
  return null
}

private fun validateModel(raw: String): AiSettingsFieldError? {
  val trimmed = raw.trim()
  if (trimmed.isEmpty()) return AiSettingsFieldError.MODEL_REQUIRED
  if (trimmed.length > AiSettingsRules.MODEL_MAX_LENGTH) return AiSettingsFieldError.MODEL_TOO_LONG
  if (trimmed.any { it.isWhitespace() || it.isISOControl() }) return AiSettingsFieldError.MODEL_INVALID
  return null
}

sealed interface AiSettingsBusy {
  data object None : AiSettingsBusy

  data object Saving : AiSettingsBusy

  data object RemovingKey : AiSettingsBusy
}

sealed interface AiSettingsFeedback {
  /** 保存成功；[keySaved] 表示本次是否同时写入了新的 API Key。 */
  data class Saved(val keySaved: Boolean) : AiSettingsFeedback

  data object KeyRemoved : AiSettingsFeedback

  data class Error(val error: AppError) : AiSettingsFeedback

  /** 本地校验未通过，提示检查标红输入项。 */
  data object FixFields : AiSettingsFeedback
}

/**
 * AI 设置表单状态。
 *
 * 注意：[apiKeyInput] 只保存用户当前新输入的 Key 草稿；已保存的 Key 永远不会进入本状态
 * （[keyConfigured] 仅是布尔标记），保存成功后会立即清空输入。
 */
data class AiSettingsUiState(
  val loaded: Boolean = false,
  val baseUrl: String = AppSettings.DEFAULT_BASE_URL,
  val model: String = AppSettings.DEFAULT_MODEL,
  val targetLanguage: String = AiSettingsRules.DEFAULT_TARGET_LANGUAGE,
  val apiKeyInput: String = "",
  val keyConfigured: Boolean = false,
  val busy: AiSettingsBusy = AiSettingsBusy.None,
  val errors: AiSettingsValidationErrors = AiSettingsValidationErrors(),
  val feedback: AiSettingsFeedback? = null,
) {
  val saving: Boolean
    get() = busy == AiSettingsBusy.Saving

  val removingKey: Boolean
    get() = busy == AiSettingsBusy.RemovingKey

  /** 已加载且没有在途的保存/移除操作时才允许提交与编辑。 */
  val canSubmit: Boolean
    get() = loaded && busy == AiSettingsBusy.None

  val hasKeyInput: Boolean
    get() = apiKeyInput.isNotBlank()
}

sealed interface AiSettingsAction {
  /** 设置流首次到达时填充表单；之后只同步 [AiSettingsUiState.keyConfigured]，不覆盖用户编辑。 */
  data class SettingsLoaded(val settings: AppSettings) : AiSettingsAction

  data class BaseUrlChanged(val value: String) : AiSettingsAction

  data class ModelChanged(val value: String) : AiSettingsAction

  data class TargetLanguageChanged(val value: String) : AiSettingsAction

  data class ApiKeyChanged(val value: String) : AiSettingsAction

  data object SaveRequested : AiSettingsAction

  data class SaveSucceeded(val keySaved: Boolean) : AiSettingsAction

  data class SaveFailed(val error: AppError) : AiSettingsAction

  data object RemoveKeyRequested : AiSettingsAction

  data object RemoveKeySucceeded : AiSettingsAction

  data class RemoveKeyFailed(val error: AppError) : AiSettingsAction

  data class ValidationFailed(val errors: AiSettingsValidationErrors) : AiSettingsAction
}

fun reduceAiSettings(state: AiSettingsUiState, action: AiSettingsAction): AiSettingsUiState =
  when (action) {
    is AiSettingsAction.SettingsLoaded -> {
      val settings = action.settings
      if (!state.loaded) {
        state.copy(
          loaded = true,
          baseUrl = settings.baseUrl,
          model = settings.model,
          targetLanguage = AiSettingsRules.normalizeTargetLanguage(settings.targetLanguage),
          keyConfigured = settings.keyConfigured,
        )
      } else {
        state.copy(keyConfigured = settings.keyConfigured)
      }
    }

    is AiSettingsAction.BaseUrlChanged ->
      state.copy(
        baseUrl = action.value,
        errors = state.errors.copy(baseUrl = null),
        feedback = null,
      )

    is AiSettingsAction.ModelChanged ->
      state.copy(
        model = action.value,
        errors = state.errors.copy(model = null),
        feedback = null,
      )

    is AiSettingsAction.TargetLanguageChanged ->
      state.copy(
        targetLanguage = AiSettingsRules.normalizeTargetLanguage(action.value),
        feedback = null,
      )

    is AiSettingsAction.ApiKeyChanged ->
      state.copy(apiKeyInput = action.value, feedback = null)

    is AiSettingsAction.ValidationFailed ->
      state.copy(
        errors = action.errors,
        feedback = AiSettingsFeedback.FixFields,
        busy = AiSettingsBusy.None,
      )

    AiSettingsAction.SaveRequested ->
      if (!state.canSubmit) {
        state
      } else {
        state.copy(
          busy = AiSettingsBusy.Saving,
          errors = AiSettingsValidationErrors(),
          feedback = null,
        )
      }

    is AiSettingsAction.SaveSucceeded ->
      state.copy(
        busy = AiSettingsBusy.None,
        apiKeyInput = "",
        keyConfigured = state.keyConfigured || action.keySaved,
        feedback = AiSettingsFeedback.Saved(action.keySaved),
      )

    is AiSettingsAction.SaveFailed ->
      state.copy(busy = AiSettingsBusy.None, feedback = AiSettingsFeedback.Error(action.error))

    AiSettingsAction.RemoveKeyRequested ->
      if (!state.canSubmit || !state.keyConfigured) {
        state
      } else {
        state.copy(busy = AiSettingsBusy.RemovingKey, feedback = null)
      }

    AiSettingsAction.RemoveKeySucceeded ->
      state.copy(
        busy = AiSettingsBusy.None,
        keyConfigured = false,
        feedback = AiSettingsFeedback.KeyRemoved,
      )

    is AiSettingsAction.RemoveKeyFailed ->
      state.copy(busy = AiSettingsBusy.None, feedback = AiSettingsFeedback.Error(action.error))
  }
