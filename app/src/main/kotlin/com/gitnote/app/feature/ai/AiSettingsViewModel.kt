package com.gitnote.app.feature.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * AI 设置 ViewModel。
 *
 * - 只观察 [GitNoteRepository.observeSettings]；已保存的 Key 不会被读回，[AiSettingsUiState.keyConfigured]
 *   仅是布尔标记。用户新输入的 Key 只存在于表单状态中，保存成功即清空，不写入日志/提示。
 * - [save]：先做本地校验（纯函数 [validateAiSettingsForm]）→ 调 `saveAiConfig` → 仅当输入了新 Key
 *   才调 `setAiKey`。任一步返回 [AppResult.Failure]（含 [com.gitnote.app.core.common.AppError.Validation]）
 *   都会显示错误；保存中/移除中忽略重复提交。
 * - [removeKey]：调用 `removeAiKey`，成功后把 keyConfigured 置 false 并显示反馈。
 * - [fetchModels]：本地校验 Base URL、拦截“无新 Key 且未配置 Key”，再通过 viewModelScope 调用
 *   `fetchAiModels(baseUrl, 本次新输入的 Key 或 null)`；不记录/回显任何 Key，结果只保留模型 ID。
 *   加载/保存/移除共用 [AiSettingsBusy]，互斥且忽略重复触发；离开页面时由 viewModelScope 自动取消。
 */
class AiSettingsViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  private val _state = MutableStateFlow(AiSettingsUiState())
  val state: StateFlow<AiSettingsUiState> = _state.asStateFlow()

  init {
    viewModelScope.launch {
      repository.observeSettings().collect { settings ->
        _state.update { reduceAiSettings(it, AiSettingsAction.SettingsLoaded(settings)) }
      }
    }
  }

  fun onBaseUrlChange(value: String) {
    _state.update { reduceAiSettings(it, AiSettingsAction.BaseUrlChanged(value)) }
  }

  fun onModelChange(value: String) {
    _state.update { reduceAiSettings(it, AiSettingsAction.ModelChanged(value)) }
  }

  fun onTargetLanguageChange(value: String) {
    _state.update { reduceAiSettings(it, AiSettingsAction.TargetLanguageChanged(value)) }
  }

  fun onApiKeyChange(value: String) {
    _state.update { reduceAiSettings(it, AiSettingsAction.ApiKeyChanged(value)) }
  }

  /** 从模型选择列表点选：仅回填模型名并收起列表。 */
  fun selectModel(value: String) {
    _state.update { reduceAiSettings(it, AiSettingsAction.ModelSelected(value)) }
  }

  fun dismissModelPicker() {
    _state.update { reduceAiSettings(it, AiSettingsAction.ModelPickerDismissed) }
  }

  /**
   * 获取 OpenAI 兼容 `GET {baseUrl}/models` 的模型列表。
   *
   * - 保存/移除/获取进行中时直接忽略，避免并发写状态。
   * - Base URL 先走与保存共用的本地校验（https、host、无 query/fragment）。
   * - 既没有新输入 Key 且 keyConfigured=false 时只在模型字段附近提示，不发起网络请求。
   * - 新 Key 只取本次输入并 trim 后传给仓库；未输入时传 null，由仓库回退到已保存的 Key。
   */
  fun fetchModels() {
    val snapshot = _state.value
    if (!snapshot.loaded || snapshot.busy != AiSettingsBusy.None) return
    val baseUrlError = validateAiBaseUrl(snapshot.baseUrl)
    if (baseUrlError != null) {
      _state.update {
        reduceAiSettings(
          it,
          AiSettingsAction.ValidationFailed(AiSettingsValidationErrors(baseUrl = baseUrlError)),
        )
      }
      return
    }
    _state.update { reduceAiSettings(it, AiSettingsAction.FetchModelsRequested) }
    val pending = _state.value
    if (!pending.modelsLoading) return
    val requestId = pending.modelsRequestId
    val baseUrl = snapshot.baseUrl.trim()
    // 只取本次新输入的 Key；未输入则为 null（仓库回退读取已保存的 Key），不读取、不记录任何 Key。
    val newKey = snapshot.apiKeyInput.trim().takeIf { it.isNotEmpty() }
    viewModelScope.launch {
      val result = runAiCall { repository.fetchAiModels(baseUrl, newKey) }
      when (result) {
        is AppResult.Success ->
          _state.update {
            reduceAiSettings(it, AiSettingsAction.FetchModelsSucceeded(requestId, result.value))
          }
        is AppResult.Failure ->
          _state.update {
            reduceAiSettings(it, AiSettingsAction.FetchModelsFailed(requestId, result.error))
          }
      }
    }
  }

  fun save() {
    val snapshot = _state.value
    if (!snapshot.loaded || snapshot.busy != AiSettingsBusy.None) return
    val errors = validateAiSettingsForm(baseUrl = snapshot.baseUrl, model = snapshot.model)
    if (errors.hasErrors) {
      _state.update { reduceAiSettings(it, AiSettingsAction.ValidationFailed(errors)) }
      return
    }
    val baseUrl = snapshot.baseUrl.trim()
    val model = snapshot.model.trim()
    val targetLanguage = AiSettingsRules.normalizeTargetLanguage(snapshot.targetLanguage)
    // 新 Key 只取本次输入并 trim；不读取、不记录任何已保存的 Key。
    val newKey = snapshot.apiKeyInput.trim()
    _state.update { reduceAiSettings(it, AiSettingsAction.SaveRequested) }
    if (_state.value.busy != AiSettingsBusy.Saving) return
    viewModelScope.launch {
      when (val configResult = runAiCall { repository.saveAiConfig(baseUrl, model, targetLanguage) }) {
        is AppResult.Failure ->
          _state.update { reduceAiSettings(it, AiSettingsAction.SaveFailed(configResult.error)) }

        is AppResult.Success -> {
          if (newKey.isNotEmpty()) {
            when (val keyResult = runAiCall { repository.setAiKey(newKey) }) {
              is AppResult.Success ->
                _state.update {
                  reduceAiSettings(it, AiSettingsAction.SaveSucceeded(keySaved = true))
                }
              is AppResult.Failure ->
                _state.update {
                  reduceAiSettings(it, AiSettingsAction.SaveFailed(keyResult.error))
                }
            }
          } else {
            _state.update {
              reduceAiSettings(it, AiSettingsAction.SaveSucceeded(keySaved = false))
            }
          }
        }
      }
    }
  }

  fun removeKey() {
    val snapshot = _state.value
    if (!snapshot.loaded || snapshot.busy != AiSettingsBusy.None || !snapshot.keyConfigured) return
    _state.update { reduceAiSettings(it, AiSettingsAction.RemoveKeyRequested) }
    if (_state.value.busy != AiSettingsBusy.RemovingKey) return
    viewModelScope.launch {
      val result = runCatchingSuspend { repository.removeAiKey() }
      when (result) {
        is AppResult.Success ->
          _state.update { reduceAiSettings(it, AiSettingsAction.RemoveKeySucceeded) }
        is AppResult.Failure ->
          _state.update { reduceAiSettings(it, AiSettingsAction.RemoveKeyFailed(result.error)) }
      }
    }
  }

  companion object {
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { AiSettingsViewModel(repository) }
      }
  }
}
