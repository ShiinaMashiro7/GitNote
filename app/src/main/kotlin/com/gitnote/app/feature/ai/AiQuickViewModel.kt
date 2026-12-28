package com.gitnote.app.feature.ai

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DebugLog
import com.gitnote.app.core.common.debugSummary
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * AI 速览 Sheet 的 ViewModel。
 *
 * - 打开（[onOpened]）只调用 [GitNoteRepository.findCachedAi] 查本地缓存，绝不自动调用
 *   [GitNoteRepository.generateAi]；只有用户显式点击“生成速览”/“重试”才发起生成。
 * - 缓存检查与生成各自由一个可取消的 [Job] 承载；[cancel]（用户点“取消”）与 [onClosed]
 *   （关闭/离开 Sheet）都会 cancel 在途协程并把状态退回初始态。半成品由数据层保证不落缓存，
 *   UI 不写入任何缓存或仓库状态。
 * - 结果只通过 [StateFlow] 暴露给只读的 Markdown 展示，不触发收藏/Star 等写操作。
 */
class AiQuickViewModel(
  private val repository: GitNoteRepository,
  private val repoId: Long,
) : ViewModel() {

  private val _state = MutableStateFlow(AiQuickUiState())
  val state: StateFlow<AiQuickUiState> = _state.asStateFlow()

  private var requestJob: Job? = null

  init {
    viewModelScope.launch {
      repository.observeSettings().collect { settings ->
        _state.update { current ->
          reduceAiQuick(
            current,
            AiQuickAction.SettingsChanged(
              keyConfigured = settings.keyConfigured,
              model = settings.model,
            ),
          )
        }
      }
    }
    viewModelScope.launch {
      repository.observeRepoDetail(repoId).collect { detail ->
        _state.update { current ->
          reduceAiQuick(current, AiQuickAction.RepoNameChanged(detail?.repo?.name.orEmpty()))
        }
      }
    }
  }

  /**
   * Sheet 每次进入组合时调用：取消旧请求并重新检查本地缓存。
   * 正在生成时直接返回，避免同一 ViewModel 被复用时重复打开打断生成。
   */
  fun onOpened() {
    if (_state.value.phase == AiQuickPhase.Generating) return
    checkCache()
  }

  /** 仅查询本地缓存；不写缓存，也不触发 AI 请求。 */
  fun checkCache() {
    requestJob?.cancel()
    requestJob = null
    _state.update { reduceAiQuick(it, AiQuickAction.CacheCheckStarted) }
    val requestId = _state.value.requestId
    requestJob =
      viewModelScope.launch {
        val result = runAiCall { repository.findCachedAi(AiTask.README_SUMMARY, repoId) }
        when (result) {
          is AppResult.Success ->
            _state.update {
              reduceAiQuick(it, AiQuickAction.CacheLoaded(requestId, result.value))
            }
          is AppResult.Failure -> {
            if (result.error !is AppError.Cancelled) {
              DebugLog.event("AI速览检查失败", result.error.debugSummary())
            }
            _state.update {
              reduceAiQuick(it, AiQuickAction.CacheFailed(requestId, result.error))
            }
          }
        }
      }
  }

  /**
   * 用户显式点击“生成速览”/失败后的“重试”。
   * 未配置 Key、正在生成、缓存刚失败（应先重试查缓存）时直接忽略。
   */
  fun generate() {
    val snapshot = _state.value
    if (!snapshot.keyConfigured) return
    when (val phase = snapshot.phase) {
      AiQuickPhase.Idle -> Unit
      is AiQuickPhase.Failed -> if (phase.retry == AiQuickRetry.CHECK_CACHE) return
      else -> return
    }
    requestJob?.cancel()
    requestJob = null
    val requestId = snapshot.requestId + 1
    _state.update { reduceAiQuick(it, AiQuickAction.GenerateRequested(requestId)) }
    if (_state.value.requestId != requestId) return
    requestJob =
      viewModelScope.launch {
        val result = runAiCall { repository.generateAi(AiTask.README_SUMMARY, repoId) }
        when (result) {
          is AppResult.Success ->
            _state.update {
              reduceAiQuick(it, AiQuickAction.GenerateSucceeded(requestId, result.value))
            }
          is AppResult.Failure -> {
            if (result.error !is AppError.Cancelled) {
              DebugLog.event("AI速览生成失败", result.error.debugSummary())
            }
            _state.update {
              reduceAiQuick(it, AiQuickAction.GenerateFailed(requestId, result.error))
            }
          }
        }
      }
  }

  /** 用户点击“取消”：取消在途生成协程并回到初始态；不写任何缓存。 */
  fun cancel() {
    if (_state.value.phase != AiQuickPhase.Generating) return
    requestJob?.cancel()
    requestJob = null
    _state.update { reduceAiQuick(it, AiQuickAction.CancelRequested) }
  }

  /** Toast 展示后清空一次性用量通知；不影响已生成的结果或状态机。 */
  fun dismissUsageNotice() {
    _state.update { reduceAiQuick(it, AiQuickAction.UsageNoticeDismissed) }
  }

  /** 关闭 Sheet 或离开组合：取消在途请求（缓存检查或生成）。 */
  fun onClosed() {
    requestJob?.cancel()
    requestJob = null
    _state.update { reduceAiQuick(it, AiQuickAction.CancelRequested) }
  }

  override fun onCleared() {
    requestJob?.cancel()
    requestJob = null
    super.onCleared()
  }

  companion object {
    fun factory(repository: GitNoteRepository, repoId: Long): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { AiQuickViewModel(repository, repoId) }
      }
  }
}
