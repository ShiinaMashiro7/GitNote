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
import com.gitnote.app.core.model.CachedAiSummary
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * AI 速览独立页的 ViewModel。
 *
 * - 打开时只用 [GitNoteRepository.latestCachedSummary] 读本地：有速览立刻展示，无速览显示空态，
 *   绝不自动读取 Key 或调用付费 AI；只有用户显式点击“开始分析/重新分析”才调用模型。
 * - 本地显示后，后台用 [GitNoteRepository.checkSummaryFreshness] 比较 README 原文 SHA 与生成配置；
 *   该检查不下载 README 正文，也不阻塞页面。
 * - 重新分析使用 [GitNoteRepository.regenerateSummary] 强制刷新 README 并绕过缓存；期间保留旧结果，
 *   失败只显示错误，不把已有结果清空。
 * - 所有请求可取消；[onClosed] 与 [onCleared] 取消在途请求，迟到结果会被 reducer 的请求号丢弃。
 */
class AiQuickViewModel(
  private val repository: GitNoteRepository,
  private val repoId: Long,
) : ViewModel() {

  private val _state = MutableStateFlow(AiQuickUiState())
  val state: StateFlow<AiQuickUiState> = _state.asStateFlow()

  private var requestJob: Job? = null
  private var freshnessJob: Job? = null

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
   * 页面进入组合时调用：取消旧检查并重新读取本地速览。
   * 首次生成或重新分析进行中时直接返回，避免同一 ViewModel 被复用时打断在途请求。
   */
  fun onOpened() {
    val snapshot = _state.value
    if (snapshot.phase == AiQuickPhase.Generating || snapshot.regenerating) return
    checkCache()
  }

  /** 只读本地最新速览，不触发 GitHub 或 AI 请求；有结果后再启动后台新鲜度检查。 */
  fun checkCache() {
    requestJob?.cancel()
    requestJob = null
    freshnessJob?.cancel()
    freshnessJob = null
    _state.update { reduceAiQuick(it, AiQuickAction.CacheCheckStarted) }
    val requestId = _state.value.requestId
    requestJob =
      viewModelScope.launch {
        val result = runAiCall { repository.latestCachedSummary(repoId) }
        when (result) {
          is AppResult.Success -> {
            val summary = result.value
            _state.update {
              reduceAiQuick(
                it,
                AiQuickAction.CacheLoaded(requestId, summary?.result, summary),
              )
            }
            if (summary != null && _state.value.requestId == requestId) {
              startFreshnessCheck(summary)
            }
          }
          is AppResult.Failure -> {
            if (result.error !is AppError.Cancelled) {
              DebugLog.event("AI速览本地读取失败", result.error.debugSummary())
            }
            _state.update {
              reduceAiQuick(it, AiQuickAction.CacheFailed(requestId, result.error))
            }
          }
        }
      }
  }

  private fun startFreshnessCheck(summary: CachedAiSummary) {
    freshnessJob?.cancel()
    freshnessJob = null
    _state.update { reduceAiQuick(it, AiQuickAction.FreshnessCheckStarted) }
    val freshnessRequestId = _state.value.freshnessRequestId
    freshnessJob =
      viewModelScope.launch {
        val result = runAiCall { repository.checkSummaryFreshness(repoId, summary) }
        when (result) {
          is AppResult.Success ->
            _state.update {
              reduceAiQuick(it, AiQuickAction.FreshnessLoaded(freshnessRequestId, result.value))
            }
          is AppResult.Failure -> {
            if (result.error !is AppError.Cancelled) {
              DebugLog.event("AI速览新鲜度检查失败", result.error.debugSummary())
            }
            _state.update {
              reduceAiQuick(it, AiQuickAction.FreshnessFailed(freshnessRequestId, result.error))
            }
          }
        }
      }
  }

  /** 在“暂时无法确认”提示条上显式重试 README 新鲜度检查；不调用 AI。 */
  fun retryFreshness() {
    val snapshot = _state.value
    if (snapshot.regenerating || snapshot.phase !is AiQuickPhase.Ready) return
    val summary = snapshot.summary ?: return
    startFreshnessCheck(summary)
  }

  /**
   * 用户显式点击“开始分析”/失败后的“重试”。
   * 未配置 Key、已有结果（重新分析走 [reanalyze]）、正在生成或本地读取失败时直接忽略。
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
    freshnessJob?.cancel()
    freshnessJob = null
    val requestId = snapshot.requestId + 1
    _state.update { reduceAiQuick(it, AiQuickAction.GenerateRequested(requestId)) }
    if (_state.value.requestId != requestId) return
    requestJob =
      viewModelScope.launch {
        val result = runAiCall { repository.generateAi(AiTask.README_SUMMARY, repoId) }
        when (result) {
          is AppResult.Success -> {
            // 生成完成后回读本地元数据（生成时间/模型/README SHA），不改变已生成的结果正文。
            val summary = loadSummaryMetadata()
            _state.update {
              reduceAiQuick(
                it,
                AiQuickAction.GenerateSucceeded(requestId, result.value, summary),
              )
            }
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

  /**
   * 用户显式“重新分析”：始终强制刷新 README 并绕过 AI 缓存，成功后替换结果；
   * 期间旧结果保留在 [AiQuickPhase.Ready] 中。
   */
  fun reanalyze() {
    val snapshot = _state.value
    if (!snapshot.keyConfigured) return
    if (snapshot.phase !is AiQuickPhase.Ready || snapshot.regenerating) return
    requestJob?.cancel()
    requestJob = null
    freshnessJob?.cancel()
    freshnessJob = null
    val requestId = snapshot.requestId + 1
    _state.update { reduceAiQuick(it, AiQuickAction.ReanalysisRequested(requestId)) }
    if (_state.value.requestId != requestId) return
    requestJob =
      viewModelScope.launch {
        val result =
          runAiCall { repository.regenerateSummary(repoId, forceReadmeRefresh = true) }
        when (result) {
          is AppResult.Success -> {
            val summary = loadSummaryMetadata()
            _state.update {
              reduceAiQuick(
                it,
                AiQuickAction.ReanalysisSucceeded(requestId, result.value, summary),
              )
            }
          }
          is AppResult.Failure -> {
            if (result.error !is AppError.Cancelled) {
              DebugLog.event("AI速览重新分析失败", result.error.debugSummary())
            }
            _state.update {
              reduceAiQuick(it, AiQuickAction.ReanalysisFailed(requestId, result.error))
            }
          }
        }
      }
  }

  private suspend fun loadSummaryMetadata(): CachedAiSummary? =
    when (val latest = runAiCall { repository.latestCachedSummary(repoId) }) {
      is AppResult.Success -> latest.value
      is AppResult.Failure -> null
    }

  /** 用户点击“取消”：取消在途首次生成并回到初始态；不写任何缓存。 */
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

  /** 离开页面：取消在途读取/新鲜度检查/生成，并使迟到结果失效；旧结果若已成功生成仍保留到销毁。 */
  fun onClosed() {
    requestJob?.cancel()
    requestJob = null
    freshnessJob?.cancel()
    freshnessJob = null
    _state.update { reduceAiQuick(it, AiQuickAction.CancelRequested) }
  }

  override fun onCleared() {
    requestJob?.cancel()
    requestJob = null
    freshnessJob?.cancel()
    freshnessJob = null
    super.onCleared()
  }

  companion object {
    fun factory(repository: GitNoteRepository, repoId: Long): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { AiQuickViewModel(repository, repoId) }
      }
  }
}
