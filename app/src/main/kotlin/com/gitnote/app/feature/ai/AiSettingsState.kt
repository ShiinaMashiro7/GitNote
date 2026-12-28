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
    baseUrl = validateAiBaseUrl(baseUrl),
    model = validateModel(model),
  )

/**
 * Base URL 的本地校验规则（与保存表单共用）：必须是 https、含 host、无 query/fragment。
 * 供“获取模型”在发请求前复用，不依赖模型名是否已填写。
 */
internal fun validateAiBaseUrl(raw: String): AiSettingsFieldError? {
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

  /** 正在请求 `GET {baseUrl}/models`；此时保存/移除/再次获取都会被忽略。 */
  data object FetchingModels : AiSettingsBusy
}

/** 模型列表获取失败/为空的原因；UI 统一映射为固定文案，不拼接服务端细节。 */
sealed interface AiModelsError {
  /** 既没有新输入 Key，也没有已保存的 Key；本地拦截，不发起网络请求。 */
  data object MissingApiKey : AiModelsError

  /** 请求成功但服务端没有返回任何可用模型 ID。 */
  data object Empty : AiModelsError

  /** 仓库/网络层返回的错误，交由 `aiErrorText` 映射（401 等）。 */
  data class Api(val error: AppError) : AiModelsError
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
  /** 最近一次成功获取到的模型 ID 列表（仅模型 ID，不含任何 Key 信息）。 */
  val availableModels: List<String> = emptyList(),
  val modelsError: AiModelsError? = null,
  /** 模型选择列表是否展开；点选模型、手动编辑模型或修改 Base URL 后收起。 */
  val modelPickerOpen: Boolean = false,
  /**
   * 获取模型请求的代号：每次发起/Base URL 变化都会递增。
   * 过期的请求结果（代号不匹配）会被 reducer 直接丢弃，避免旧地址的结果覆盖新状态。
   */
  val modelsRequestId: Long = 0L,
) {
  val saving: Boolean
    get() = busy == AiSettingsBusy.Saving

  val removingKey: Boolean
    get() = busy == AiSettingsBusy.RemovingKey

  /** 正在获取模型列表；与保存/移除互斥（同一个 [busy] 状态）。 */
  val modelsLoading: Boolean
    get() = busy == AiSettingsBusy.FetchingModels

  /** 已加载且没有在途的保存/移除/获取模型操作时才允许提交与编辑。 */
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

  /** 请求获取模型列表；无新 Key 且未配置 Key 时只设置 [AiModelsError.MissingApiKey]，不进入加载态。 */
  data object FetchModelsRequested : AiSettingsAction

  /** 获取成功；[requestId] 必须与当前 [AiSettingsUiState.modelsRequestId] 一致才会生效。 */
  data class FetchModelsSucceeded(val requestId: Long, val models: List<String>) : AiSettingsAction

  /** 获取失败；[requestId] 过期时忽略。 */
  data class FetchModelsFailed(val requestId: Long, val error: AppError) : AiSettingsAction

  /** 从模型列表点选：回填 model 并收起列表。 */
  data class ModelSelected(val value: String) : AiSettingsAction

  data object ModelPickerDismissed : AiSettingsAction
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
        // 旧地址的模型列表/错误/在途请求一律作废，避免把旧服务商的模型带到新地址。
        availableModels = emptyList(),
        modelsError = null,
        modelPickerOpen = false,
        modelsRequestId = state.modelsRequestId + 1,
        busy = if (state.busy == AiSettingsBusy.FetchingModels) AiSettingsBusy.None else state.busy,
      )

    is AiSettingsAction.ModelChanged ->
      state.copy(
        model = action.value,
        errors = state.errors.copy(model = null),
        feedback = null,
        modelsError = null,
        modelPickerOpen = false,
      )

    is AiSettingsAction.TargetLanguageChanged ->
      state.copy(
        targetLanguage = AiSettingsRules.normalizeTargetLanguage(action.value),
        feedback = null,
      )

    is AiSettingsAction.ApiKeyChanged ->
      state.copy(apiKeyInput = action.value, feedback = null, modelsError = null)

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

    AiSettingsAction.FetchModelsRequested ->
      when {
        // 保存/移除/获取中或表单未加载：忽略重复请求，不并发写状态。
        !state.canSubmit -> state
        // 既没有新输入 Key，也没有已保存的 Key：本地拦截，不发网络请求。
        !state.hasKeyInput && !state.keyConfigured ->
          state.copy(modelsError = AiModelsError.MissingApiKey, modelPickerOpen = false)
        else ->
          state.copy(
            busy = AiSettingsBusy.FetchingModels,
            modelsRequestId = state.modelsRequestId + 1,
            availableModels = emptyList(),
            modelsError = null,
            modelPickerOpen = false,
            feedback = null,
          )
      }

    is AiSettingsAction.FetchModelsSucceeded -> {
      val current = state.modelsLoading && action.requestId == state.modelsRequestId
      when {
        !current -> state
        action.models.isEmpty() ->
          state.copy(
            busy = AiSettingsBusy.None,
            availableModels = emptyList(),
            modelsError = AiModelsError.Empty,
            modelPickerOpen = false,
          )
        else -> {
          // 可选：模型名为空时回填第一个；用户已输入的模型名绝不覆盖。
          val fillFirst = state.model.isBlank()
          state.copy(
            busy = AiSettingsBusy.None,
            availableModels = action.models,
            modelsError = null,
            modelPickerOpen = true,
            model = if (fillFirst) action.models.first() else state.model,
            errors = if (fillFirst) state.errors.copy(model = null) else state.errors,
          )
        }
      }
    }

    is AiSettingsAction.FetchModelsFailed ->
      if (!state.modelsLoading || action.requestId != state.modelsRequestId) {
        state
      } else {
        state.copy(
          busy = AiSettingsBusy.None,
          availableModels = emptyList(),
          modelsError = AiModelsError.Api(action.error),
          modelPickerOpen = false,
        )
      }

    is AiSettingsAction.ModelSelected ->
      state.copy(
        model = action.value,
        errors = state.errors.copy(model = null),
        feedback = null,
        modelsError = null,
        modelPickerOpen = false,
      )

    AiSettingsAction.ModelPickerDismissed ->
      if (!state.modelPickerOpen) state else state.copy(modelPickerOpen = false)
  }
