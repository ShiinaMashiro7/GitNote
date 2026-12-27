package com.gitnote.app.feature.hidden

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 恢复显示失败等一次性提示。 */
sealed interface HiddenReposMessage {
  data class RestoreFailed(
    val repoId: Long,
    val repoName: String,
    val error: AppError,
  ) : HiddenReposMessage
}

/** “已隐藏项目”页不可变状态。 */
data class HiddenReposUiState(
  val repos: List<RepoCard> = emptyList(),
  val loading: Boolean = true,
  val loadError: AppError? = null,
  val restoringIds: Set<Long> = emptySet(),
  val message: HiddenReposMessage? = null,
)

/**
 * 已隐藏项目列表状态持有者。
 *
 * - 订阅 [GitNoteRepository.observeHiddenRepos]；首次结果返回前为 loading，空列表为空态。
 * - [restore] 调用 `setHidden(repoId, false)`；成功后由列表 Flow 移除该项。
 * - 订阅失败或恢复失败都保留错误信息，可重试或关闭。
 */
class HiddenReposViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(HiddenReposUiState())
  val uiState: StateFlow<HiddenReposUiState> = _uiState.asStateFlow()

  private var observeJob: Job? = null

  init {
    observeHiddenRepos()
  }

  /** 重新订阅隐藏列表（用于加载失败后的重试）。 */
  fun retry() {
    observeHiddenRepos()
  }

  /** 恢复指定项目在发现/热门中的显示。 */
  fun restore(repoId: Long) {
    val state = _uiState.value
    if (repoId in state.restoringIds) return
    val repoName = state.repos.firstOrNull { it.repo.id == repoId }?.repo?.name
      ?.takeIf { it.isNotBlank() }
      ?: repoId.toString()
    _uiState.update {
      it.copy(
        restoringIds = it.restoringIds + repoId,
        message = null,
      )
    }
    viewModelScope.launch {
      val result = safeResult { repository.setHidden(repoId, false) }
      _uiState.update { current ->
        val restoring = current.restoringIds - repoId
        if (result is AppResult.Failure) {
          current.copy(
            restoringIds = restoring,
            message = HiddenReposMessage.RestoreFailed(repoId, repoName, result.error),
          )
        } else {
          current.copy(restoringIds = restoring)
        }
      }
    }
  }

  /** 关闭恢复失败提示。 */
  fun dismissMessage() {
    _uiState.update { it.copy(message = null) }
  }

  private fun observeHiddenRepos() {
    observeJob?.cancel()
    _uiState.update { it.copy(loading = true, loadError = null) }
    observeJob = viewModelScope.launch {
      repository.observeHiddenRepos()
        .catch { throwable ->
          if (throwable is CancellationException) throw throwable
          _uiState.update {
            it.copy(
              loading = false,
              loadError = throwable.toAppError(),
            )
          }
        }
        .collect { repos ->
          _uiState.update {
            it.copy(
              repos = repos,
              loading = false,
              loadError = null,
            )
          }
        }
    }
  }

  /** 仓库方法已返回 [AppResult]；这里只兜住意外抛出的异常，避免协程静默失败。 */
  private suspend fun <T> safeResult(block: suspend () -> AppResult<T>): AppResult<T> =
    when (val outer = runCatchingSuspend { block() }) {
      is AppResult.Success -> outer.value
      is AppResult.Failure -> outer
    }

  private fun Throwable.toAppError(): AppError = this as? AppError ?: AppError.Unknown(this)

  companion object {
    /** 手工 ViewModel 工厂，避免引入 DI 框架。 */
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { HiddenReposViewModel(repository) }
      }
  }
}
