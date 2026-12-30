package com.gitnote.app.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.core.model.TranslationLanguages
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class TranslationSettingsPending { Engine, TargetLanguage, LanguagePack, TranslateDescriptions }

enum class TranslationSettingsFeedback {
  EngineSaved,
  TargetLanguageSaved,
  PackDownloaded,
  PackDeleted,
  TranslateDescriptionsSaved,
}

data class LanguagePackUiState(
  val languageTag: String,
  val downloaded: Boolean = false,
  val downloading: Boolean = false,
  val deleting: Boolean = false,
)

data class TranslationSettingsUiState(
  val loaded: Boolean = false,
  val engine: TranslationEngine = TranslationEngine.LOCAL,
  val targetLanguage: String = TranslationLanguages.ZH_CN,
  val keyConfigured: Boolean = false,
  val translateDescriptions: Boolean = false,
  val packs: List<LanguagePackUiState> =
    TranslationLanguages.SUPPORTED.map { LanguagePackUiState(languageTag = it) },
  val packsLoading: Boolean = true,
  /** 任一设置变更/语言包操作进行中；此时禁用其它操作，避免状态交叉。 */
  val pending: TranslationSettingsPending? = null,
  val feedback: TranslationSettingsFeedback? = null,
  val error: AppError? = null,
) {
  val busy: Boolean get() = pending != null
  val localAvailable: Boolean
    get() = !packsLoading && packs.any { it.languageTag == TranslationLanguages.ZH_CN && it.downloaded }
  val engineAvailable: Boolean get() = canUseEngine(engine)

  fun canUseEngine(engine: TranslationEngine): Boolean = when (engine) {
    TranslationEngine.LOCAL -> localAvailable
    TranslationEngine.AI -> keyConfigured
  }
}

/**
 * 翻译设置 ViewModel：
 * - 观察全局设置得到当前引擎与默认翻译语言；
 * - 切换引擎/语言立即持久化；语言包下载/删除由仓库委托 ML Kit，完成后重新读取已下载状态；
 * - 下载/删除与设置切换互斥；错误保留给界面展示。
 */
class TranslationSettingsViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  private val _state = MutableStateFlow(TranslationSettingsUiState())
  val state: StateFlow<TranslationSettingsUiState> = _state.asStateFlow()

  init {
    viewModelScope.launch {
      repository.observeSettings().collect { settings ->
        _state.update {
          it.copy(
            loaded = true,
            engine = settings.translationEngine,
            targetLanguage = TranslationLanguages.normalize(settings.targetLanguage),
            keyConfigured = settings.keyConfigured,
            translateDescriptions = settings.translateRepoDescriptions,
          )
        }
      }
    }
    refreshLanguagePacks()
  }

  private fun refreshLanguagePacks() {
    viewModelScope.launch {
      _state.update { it.copy(packsLoading = true) }
      when (val result = runSettingsCall { repository.localLanguagePackStates() }) {
        is AppResult.Success -> {
          _state.update { state ->
            state.copy(
              packsLoading = false,
              packs =
                state.packs.map { pack ->
                  pack.copy(downloaded = pack.languageTag in result.value)
                },
            )
          }
        }
        is AppResult.Failure -> _state.update {
          it.copy(packsLoading = false, packs = it.packs.map { pack -> pack.copy(downloaded = false) }, error = result.error)
        }
      }
    }
  }

  fun selectEngine(engine: TranslationEngine) {
    val current = _state.value
    if (current.busy || current.engine == engine || !current.canUseEngine(engine)) return
    _state.update { it.copy(pending = TranslationSettingsPending.Engine, error = null, feedback = null) }
    viewModelScope.launch {
      val result =
        runSettingsCall {
          repository.setTranslationEngine(engine)
          AppResult.Success(Unit)
        }
      when (result) {
        is AppResult.Success ->
          _state.update {
            it.copy(
              pending = null,
              engine = engine,
              feedback = TranslationSettingsFeedback.EngineSaved,
              error = null,
            )
          }
        is AppResult.Failure ->
          _state.update { it.copy(pending = null, error = result.error, feedback = null) }
      }
    }
  }

  fun selectTargetLanguage(language: String) {
    val current = _state.value
    val tag = language.trim()
    if (current.busy || current.targetLanguage == tag || !current.engineAvailable) return
    if (!TranslationLanguages.isSupported(tag)) {
      _state.update {
        it.copy(error = AppError.Validation("默认翻译语言仅支持简体中文与英文"), feedback = null)
      }
      return
    }
    _state.update {
      it.copy(pending = TranslationSettingsPending.TargetLanguage, error = null, feedback = null)
    }
    viewModelScope.launch {
      when (val result = runSettingsCall { repository.setTranslationTargetLanguage(tag) }) {
        is AppResult.Success ->
          _state.update {
            it.copy(
              pending = null,
              targetLanguage = tag,
              feedback = TranslationSettingsFeedback.TargetLanguageSaved,
              error = null,
            )
          }
        is AppResult.Failure ->
          _state.update { it.copy(pending = null, error = result.error, feedback = null) }
      }
    }
  }

  /** 开关“预翻译仓库描述”；只更新设置，实际翻译由列表观察时在后台按需触发。 */
  fun setTranslateDescriptions(enabled: Boolean) {
    val current = _state.value
    if (current.busy || !current.engineAvailable || current.translateDescriptions == enabled) return
    _state.update {
      it.copy(
        pending = TranslationSettingsPending.TranslateDescriptions,
        error = null,
        feedback = null,
      )
    }
    viewModelScope.launch {
      val result =
        runSettingsCall {
          repository.setTranslateRepoDescriptions(enabled)
          AppResult.Success(Unit)
        }
      when (result) {
        is AppResult.Success ->
          _state.update {
            it.copy(
              pending = null,
              translateDescriptions = enabled,
              feedback = TranslationSettingsFeedback.TranslateDescriptionsSaved,
              error = null,
            )
          }
        is AppResult.Failure ->
          _state.update { it.copy(pending = null, error = result.error, feedback = null) }
      }
    }
  }

  fun downloadLanguagePack(languageTag: String) {
    val tag = languageTag.trim()
    val current = _state.value
    if (current.busy) return
    if (!TranslationLanguages.isSupported(tag)) {
      _state.update { it.copy(error = AppError.Validation("不支持的语言包")) }
      return
    }
    if (TranslationLanguages.isBuiltIn(tag)) {
      _state.update {
        it.copy(error = AppError.Validation("英语是 ML Kit 内置模型，无需下载或删除"), feedback = null)
      }
      return
    }
    if (current.packs.firstOrNull { it.languageTag == tag }?.downloaded == true) return
    _state.update { state ->
      state.copy(
        pending = TranslationSettingsPending.LanguagePack,
        error = null,
        feedback = null,
        packs =
          state.packs.map {
            if (it.languageTag == tag) it.copy(downloading = true, deleting = false) else it
          },
      )
    }
    viewModelScope.launch {
      when (val result = runSettingsCall { repository.downloadLocalLanguagePack(tag) }) {
        is AppResult.Success -> {
          _state.update { state ->
            state.copy(
              pending = null,
              feedback = TranslationSettingsFeedback.PackDownloaded,
              error = null,
              packs =
                state.packs.map {
                  if (it.languageTag == tag) {
                    it.copy(downloaded = true, downloading = false, deleting = false)
                  } else {
                    it
                  }
                },
            )
          }
          refreshLanguagePacks()
        }
        is AppResult.Failure ->
          _state.update { state ->
            state.copy(
              pending = null,
              error = result.error,
              feedback = null,
              packs =
                state.packs.map {
                  if (it.languageTag == tag) it.copy(downloading = false) else it
                },
            )
          }
      }
    }
  }

  fun deleteLanguagePack(languageTag: String) {
    val tag = languageTag.trim()
    val current = _state.value
    if (current.busy) return
    if (TranslationLanguages.isBuiltIn(tag)) {
      _state.update {
        it.copy(error = AppError.Validation("英语是 ML Kit 内置模型，无需下载或删除"), feedback = null)
      }
      return
    }
    if (current.packs.firstOrNull { it.languageTag == tag }?.downloaded != true) return
    _state.update { state ->
      state.copy(
        pending = TranslationSettingsPending.LanguagePack,
        error = null,
        feedback = null,
        packs =
          state.packs.map {
            if (it.languageTag == tag) it.copy(deleting = true, downloading = false) else it
          },
      )
    }
    viewModelScope.launch {
      when (val result = runSettingsCall { repository.deleteLocalLanguagePack(tag) }) {
        is AppResult.Success -> {
          _state.update { state ->
            state.copy(
              pending = null,
              feedback = TranslationSettingsFeedback.PackDeleted,
              error = null,
              packs =
                state.packs.map {
                  if (it.languageTag == tag) {
                    it.copy(downloaded = false, downloading = false, deleting = false)
                  } else {
                    it
                  }
                },
            )
          }
          refreshLanguagePacks()
        }
        is AppResult.Failure ->
          _state.update { state ->
            state.copy(
              pending = null,
              error = result.error,
              feedback = null,
              packs =
                state.packs.map {
                  if (it.languageTag == tag) it.copy(deleting = false) else it
                },
            )
          }
      }
    }
  }

  companion object {
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { TranslationSettingsViewModel(repository) }
      }
  }
}
