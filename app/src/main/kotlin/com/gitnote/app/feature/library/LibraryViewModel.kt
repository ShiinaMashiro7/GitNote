package com.gitnote.app.feature.library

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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Library（本地收藏 / GitHub Star）的页面状态与用户动作。
 *
 * 数据完全由仓库 Flow 驱动：observeSavedRepos() / observeStarRepos() / observeAccount()。
 * 搜索、排序、“有更新”筛选都在本地对已观察列表计算（见 [filterAndSortLibrary]），
 * 两个来源各自保存一套条件，切换来源不丢失、不需要重新进入页面。
 *
 * 刷新策略：
 * - 进入页面自动 refreshUpdates(false)（尊重缓存 TTL）。
 * - 当前在 GitHub Star 来源且账号已登录时，首次进入该来源 / 登录后自动 refreshStarredRepos(false)，
 *   同一账号只自动同步一次，避免账号 Flow 重发导致重复网络请求。
 * - 顶部刷新按钮 / 下拉刷新统一走 force = true；失败只记录 [LibraryUiState.refreshError] 并保留旧数据。
 * - 手动刷新成功时给一次顶部轻提示：当前来源有“有更新”项目用 [LibraryNotice.UpdatesAvailable]，
 *   没有更新用 [LibraryNotice.Refreshed]；进入页面的自动检查不弹，避免每次进入都重复提示。
 */
class LibraryViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  private val _uiState = MutableStateFlow(LibraryUiState())
  val uiState: StateFlow<LibraryUiState> = _uiState.asStateFlow()

  /** 串行化自动刷新与手动刷新，避免两次刷新互相覆盖 isRefreshing / refreshError。 */
  private val refreshMutex = Mutex()

  /** 已经自动执行过 refreshStarredRepos(false) 的账号 login；登出后清空。 */
  private var starAutoSyncedLogin: String? = null

  private var savedJob: Job? = null
  private var starJob: Job? = null
  private var accountJob: Job? = null

  init {
    observeSavedRepos()
    observeStarRepos()
    observeAccount()
    // 进入页面：自动检查更新（force = false，遵循 TTL）。
    viewModelScope.launch { runRefresh(force = false, syncStar = false, syncUpdates = true) }
  }

  // ---------------------------------------------------------------------------
  // 数据观察
  // ---------------------------------------------------------------------------

  private fun observeSavedRepos() {
    if (savedJob?.isActive == true) return
    savedJob = viewModelScope.launch {
      try {
        repository.observeSavedRepos().collect { cards ->
          updateSource(LibrarySource.SAVED) { it.copy(cards = Observed.Loaded(cards)) }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        updateSource(LibrarySource.SAVED) { it.copy(cards = Observed.Failed(e.toAppError())) }
      }
    }
  }

  private fun observeStarRepos() {
    if (starJob?.isActive == true) return
    starJob = viewModelScope.launch {
      try {
        repository.observeStarRepos().collect { cards ->
          updateSource(LibrarySource.STAR) { it.copy(cards = Observed.Loaded(cards)) }
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        updateSource(LibrarySource.STAR) { it.copy(cards = Observed.Failed(e.toAppError())) }
      }
    }
  }

  private fun observeAccount() {
    if (accountJob?.isActive == true) return
    accountJob = viewModelScope.launch {
      try {
        repository.observeAccount().collect { account ->
          if (account == null) {
            // 登出后清掉自动同步标记，下次登录再触发一次 Star 同步。
            starAutoSyncedLogin = null
          }
          _uiState.update { it.copy(account = Observed.Loaded(account)) }
          maybeAutoSyncStar()
        }
      } catch (e: CancellationException) {
        throw e
      } catch (e: Throwable) {
        _uiState.update { it.copy(account = Observed.Failed(e.toAppError())) }
      }
    }
  }

  // ---------------------------------------------------------------------------
  // 用户动作
  // ---------------------------------------------------------------------------

  /** 切换来源；状态在 [LibraryUiState.saved] / [LibraryUiState.star] 中各自保留。 */
  fun selectSource(source: LibrarySource) {
    _uiState.update { it.copy(source = source) }
    maybeAutoSyncStar()
  }

  /** 只更新当前来源的搜索词。 */
  fun updateQuery(query: String) {
    updateCurrent { it.copy(query = query) }
  }

  /** 排序菜单点击：再次点击当前字段反转方向，点击其它字段用其默认方向。 */
  fun selectSort(key: LibrarySortKey) {
    updateCurrent { it.copy(sort = chooseSort(it.sort, key)) }
  }

  fun setUpdatesOnly(enabled: Boolean) {
    updateCurrent { it.copy(updatesOnly = enabled) }
  }

  /** 清空当前来源的搜索词与“有更新”筛选，保留排序。 */
  fun clearFilters() {
    updateCurrent { it.copy(query = "", updatesOnly = false) }
  }

  /**
   * 书签切换：调用 setSaved 修改本地收藏。失败时只给出提示，列表仍以仓库 Flow 为准。
   */
  fun toggleSaved(card: RepoCard) {
    val target = !card.saved
    viewModelScope.launch {
      val result = call { repository.setSaved(card.repo.id, target) }
      if (result is AppResult.Failure) {
        _uiState.update { it.copy(notice = LibraryNotice.SaveFailed) }
      }
    }
  }

  /** 顶部刷新按钮 / 下拉刷新：强制刷新。Star 来源已登录时先同步 Star 列表再检查更新。 */
  fun onRefresh() {
    val state = _uiState.value
    when (state.source) {
      LibrarySource.SAVED ->
        viewModelScope.launch {
          runRefresh(force = true, syncStar = false, syncUpdates = true, notifyUpdates = true)
        }
      LibrarySource.STAR -> {
        if (state.isLoggedIn) {
          viewModelScope.launch {
            runRefresh(force = true, syncStar = true, syncUpdates = true, notifyUpdates = true)
          }
        }
      }
    }
  }

  fun onNoticeShown() {
    _uiState.update { it.copy(notice = null) }
  }

  /**
   * 观察 Flow 异常后的“重试”：只重新订阅已经结束（失败）的 Flow，再强制刷新一次；
   * 正常观察到数据的 Flow 不会被重复订阅。
   */
  fun retryLoad() {
    observeSavedRepos()
    observeStarRepos()
    observeAccount()
    onRefresh()
  }

  // ---------------------------------------------------------------------------
  // 内部实现
  // ---------------------------------------------------------------------------

  /**
   * 当前位于 Star 来源、账号已登录且该账号尚未自动同步过时，执行 refreshStarredRepos(false)。
   * 由账号 Flow 变化与来源切换共同触发。
   */
  private fun maybeAutoSyncStar() {
    val state = _uiState.value
    if (state.source != LibrarySource.STAR) return
    val account = state.account.valueOrNull() ?: return
    if (starAutoSyncedLogin == account.login) return
    starAutoSyncedLogin = account.login
    viewModelScope.launch { runRefresh(force = false, syncStar = true, syncUpdates = false) }
  }

  private suspend fun runRefresh(
    force: Boolean,
    syncStar: Boolean,
    syncUpdates: Boolean,
    notifyUpdates: Boolean = false,
  ) {
    refreshMutex.withLock {
      _uiState.update { it.copy(isRefreshing = true, refreshError = null) }
      var error: AppError? = null
      try {
        if (syncStar) {
          val starResult = call { repository.refreshStarredRepos(force) }
          if (starResult is AppResult.Failure) error = starResult.error
        }
        if (error == null && syncUpdates) {
          val updateResult = call { repository.refreshUpdates(force) }
          if (updateResult is AppResult.Failure) error = updateResult.error
        }
      } finally {
        // 只在手动刷新成功时提示：有更新则提示数量，无更新则确认“已刷新”；
        // 自动刷新（如进入 Star 页的首次同步）保持安静。重新读取当前来源的观察数据，避免与 Room Flow 的异步派发抢时序。
        val notice =
          if (error == null && syncUpdates && notifyUpdates) {
            val count =
              try {
                currentSourceUpdateCount()
              } catch (e: CancellationException) {
                throw e
              } catch (_: Throwable) {
                0
              }
            if (count > 0) LibraryNotice.UpdatesAvailable(count) else LibraryNotice.Refreshed
          } else {
            null
          }
        _uiState.update {
          it.copy(isRefreshing = false, refreshError = error, notice = notice ?: it.notice)
        }
      }
    }
  }

  /** 当前来源的“有更新”项目数；与页面过滤条显示的数字同一口径。 */
  private suspend fun currentSourceUpdateCount(): Int =
    when (_uiState.value.source) {
      LibrarySource.SAVED -> repository.observeSavedRepos().first().count { it.hasUpdate }
      LibrarySource.STAR -> repository.observeStarRepos().first().count { it.hasUpdate }
    }

  private inline fun updateSource(
    source: LibrarySource,
    transform: (LibrarySourceUiState) -> LibrarySourceUiState,
  ) {
    _uiState.update { state ->
      when (source) {
        LibrarySource.SAVED -> state.copy(saved = transform(state.saved))
        LibrarySource.STAR -> state.copy(star = transform(state.star))
      }
    }
  }

  private inline fun updateCurrent(transform: (LibrarySourceUiState) -> LibrarySourceUiState) {
    _uiState.update { state ->
      when (state.source) {
        LibrarySource.SAVED -> state.copy(saved = transform(state.saved))
        LibrarySource.STAR -> state.copy(star = transform(state.star))
      }
    }
  }

  /** 把可能抛异常的仓库调用折叠为 [AppResult]；仓库正常已包装为 AppResult，这里再做一层兜底。 */
  private suspend fun <T> call(block: suspend () -> AppResult<T>): AppResult<T> =
    when (val outer = runCatchingSuspend(block)) {
      is AppResult.Success -> outer.value
      is AppResult.Failure -> outer
    }

  private fun Throwable.toAppError(): AppError = if (this is AppError) this else AppError.Unknown(this)

  companion object {
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { LibraryViewModel(repository) }
      }
  }
}
