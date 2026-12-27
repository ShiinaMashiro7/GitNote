package com.gitnote.app.feature.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * History（最近看过）的页面状态与用户动作。
 *
 * - 列表来自 `observeHistory()`（再去重，见 [dedupeHistory]）。
 * - `observeSettings().recordHistory` 只影响提示条：关闭记录后保留旧记录并提示“已暂停记录”。
 * - 单条删除调用 `removeHistory(repoId)`；清空必须先弹出确认，确认后调用 `clearHistory()`。
 *   失败只给出一次性提示，列表仍以仓库 Flow 为准，不在本地伪造删除结果。
 */
class HistoryViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(HistoryUiState())
  val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()

  private var historyJob: Job? = null
  private var settingsJob: Job? = null

  init {
    observeHistory()
    observeSettings()
  }

  private fun observeHistory() {
    if (historyJob?.isActive == true) return
    historyJob = viewModelScope.launch {
      try {
        repository.observeHistory().collect { items ->
          _uiState.update { it.copy(items = Observed.Loaded(dedupeHistory(items))) }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        _uiState.update {
          it.copy(items = Observed.Failed(if (e is AppError) e else AppError.Unknown(e)))
        }
      }
    }
  }

  private fun observeSettings() {
    if (settingsJob?.isActive == true) return
    settingsJob = viewModelScope.launch {
      try {
        repository.observeSettings().collect { settings ->
          _uiState.update { it.copy(recordHistory = settings.recordHistory) }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        // 设置 Flow 异常不影响历史列表；保持默认“记录开启”，不误报暂停。
      }
    }
  }

  /** 顶栏“清空”：仅在已加载且列表非空时弹确认框。 */
  fun requestClear() {
    val state = _uiState.value
    if (state.items is Observed.Loaded && state.loadedItems.isNotEmpty()) {
      _uiState.update { it.copy(showClearDialog = true) }
    }
  }

  fun dismissClear() {
    _uiState.update { it.copy(showClearDialog = false) }
  }

  /** 确认清空：关闭弹窗并调用 clearHistory()；失败给出提示。 */
  fun confirmClear() {
    _uiState.update { it.copy(showClearDialog = false) }
    viewModelScope.launch {
      val result = runCatchingSuspend { repository.clearHistory() }
      val failed =
        when (result) {
          is AppResult.Success -> result.value is AppResult.Failure
          is AppResult.Failure -> true
        }
      if (failed) {
        _uiState.update { it.copy(notice = HistoryNotice.CLEAR_FAILED) }
      }
    }
  }

  /** 单条删除：调用 removeHistory(repoId)，成功后由观察 Flow 移除该行。 */
  fun delete(repoId: Long) {
    if (repoId in _uiState.value.deletingIds) return
    _uiState.update { it.copy(deletingIds = it.deletingIds + repoId) }
    viewModelScope.launch {
      val result = runCatchingSuspend { repository.removeHistory(repoId) }
      _uiState.update { state ->
        state.copy(
          deletingIds = state.deletingIds - repoId,
          notice = if (result is AppResult.Failure) HistoryNotice.DELETE_FAILED else state.notice,
        )
      }
    }
  }

  fun onNoticeShown() {
    _uiState.update { it.copy(notice = null) }
  }

  /** 观察 Flow 异常后的“重试”：仅重新订阅已经结束的 Flow，不会重复订阅仍在工作的 Flow。 */
  fun retryLoad() {
    observeHistory()
    observeSettings()
  }

  companion object {
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { HistoryViewModel(repository) }
      }
  }
}
