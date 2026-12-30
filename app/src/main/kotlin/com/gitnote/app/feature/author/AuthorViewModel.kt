package com.gitnote.app.feature.author

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 作者主页 ViewModel。
 *
 * - 列表由 [GitNoteRepository.observeAuthorRepos] 驱动；排序/语言筛选/作者内搜索都在已载入的
 *   [RepoCard] 上本地完成（[AuthorUiState.visibleRepos]），不会为每次排序重新请求网络。
 * - 分页：首屏请求 page=1（仓库每页 24 条由数据层约定），滚到底部时按 [AuthorUiState.hasMore]
 *   请求下一页；`hasMore=true` 时页面明确提示排序只覆盖已载入的仓库。
 * - 作者资料 [GitNoteRepository.fetchAuthor] 独立请求：失败只标记 profileFailed，不阻塞缓存列表。
 */
class AuthorViewModel(
  private val repository: GitNoteRepository,
  private val login: String,
) : ViewModel() {

  private val _uiState = MutableStateFlow(AuthorUiState(login = login))
  val uiState: StateFlow<AuthorUiState> = _uiState.asStateFlow()

  private var nextPage = 1
  private var pageJob: Job? = null

  init {
    observeRepos()
    fetchProfile()
    loadPage(page = 1, initial = true, force = false)
  }

  private fun observeRepos() {
    viewModelScope.launch {
      repository.observeAuthorRepos(login, AuthorRepoSort.ALL).collect { cards ->
        // 已载入数量以观察到的真实缓存为准，避免刷新返回后短暂显示空列表。
        _uiState.update { it.copy(repos = cards, loadedCount = cards.size) }
      }
    }
  }

  private fun fetchProfile() {
    viewModelScope.launch {
      when (val result = repository.fetchAuthor(login)) {
        is AppResult.Success ->
          _uiState.update {
            it.copy(author = result.value, profileLoading = false, profileFailed = false, profileError = null)
          }
        is AppResult.Failure ->
          _uiState.update { it.copy(profileLoading = false, profileFailed = true, profileError = result.error) }
      }
    }
  }

  /**
   * 拉取一页作者仓库。
   * - [initial] 为 true 时表示首屏/重试首屏，负责 loading 与整页错误状态；
   * - 否则表示加载更多，失败只设置 loadMoreFailed，已有列表继续展示。
   */
  private fun loadPage(page: Int, initial: Boolean, force: Boolean) {
    if (pageJob?.isActive == true) return
    _uiState.update { state ->
      if (initial) {
        state.copy(
          loading = true,
          refreshFailed = false,
          refreshError = null,
          loadMoreFailed = false,
          loadMoreError = null,
        )
      } else {
        state.copy(loadingMore = true, loadMoreFailed = false, loadMoreError = null)
      }
    }
    pageJob =
      viewModelScope.launch {
        when (val result = repository.refreshAuthorRepos(login, AuthorRepoSort.ALL, page, force)) {
          is AppResult.Success -> {
            val pageResult = result.value
            // 写入后从观察源取一次最新缓存，保证 loadedCount 与列表一致。
            val latest: List<RepoCard>? =
              runCatching { repository.observeAuthorRepos(login, AuthorRepoSort.ALL).first() }.getOrNull()
            nextPage = page + 1
            _uiState.update { state ->
              state.copy(
                repos = latest ?: state.repos,
                loadedCount = (latest ?: state.repos).size,
                hasMore = pageResult.hasMore,
                loading = false,
                loadingMore = false,
                loadMoreFailed = false,
                loadMoreError = null,
                refreshFailed = false,
                refreshError = null,
                initialLoadDone = true,
              )
            }
          }
          is AppResult.Failure -> {
            if (initial) {
              _uiState.update {
                it.copy(
                  loading = false,
                  initialLoadDone = true,
                  refreshFailed = true,
                  refreshError = result.error,
                  hasMore = false,
                )
              }
            } else {
              _uiState.update {
                it.copy(loadingMore = false, loadMoreFailed = true, loadMoreError = result.error)
              }
            }
          }
        }
      }
  }

  /** 首次进入失败后的整页重试；force=true 以绕过缓存 TTL。 */
  fun retryInitial() {
    if (pageJob?.isActive == true) return
    _uiState.update { it.copy(loading = true, refreshFailed = false, refreshError = null) }
    loadPage(page = 1, initial = true, force = true)
  }

  /** 继续浏览到列表底部时请求下一页。加载失败后需用户点重试，避免自动循环请求。 */
  fun loadMore() {
    val state = _uiState.value
    if (!state.hasMore || state.loading || state.loadingMore || state.loadMoreFailed) return
    loadPage(page = nextPage, initial = false, force = false)
  }

  fun retryLoadMore() {
    val state = _uiState.value
    if (!state.hasMore || state.loading || state.loadingMore) return
    loadPage(page = nextPage, initial = false, force = false)
  }

  fun retryProfile() {
    if (_uiState.value.profileLoading) return
    _uiState.update { it.copy(profileLoading = true, profileFailed = false, profileError = null) }
    fetchProfile()
  }

  fun onQueryChange(query: String) {
    _uiState.update { it.copy(query = query) }
  }

  fun onLanguageSelected(language: String?) {
    _uiState.update { it.copy(language = language?.takeIf { value -> value.isNotBlank() }) }
  }

  fun onSortSelected(tab: AuthorSortTab) {
    _uiState.update { it.copy(sort = it.sort.toggled(tab)) }
  }

  fun clearFilters() {
    _uiState.update { it.copy(query = "", language = null) }
  }

  companion object {
    fun factory(repository: GitNoteRepository, login: String): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { AuthorViewModel(repository = repository, login = login) }
      }
  }
}
