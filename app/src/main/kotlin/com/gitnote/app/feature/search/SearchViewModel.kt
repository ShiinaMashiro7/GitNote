package com.gitnote.app.feature.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.runCatchingSuspend
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 搜索页 ViewModel。
 *
 * - 仓库搜索：`observeFeed(query, BEST_MATCH, page)` 按页合成，`refreshFeed` 写库后由 Flow 驱动；
 *   每页 24 条，读取 `PageResult.hasMore`，最多 42 页；同一时刻最多一个刷新 / 加载更多。
 * - 作者搜索：`searchUsers(term)` 一次性返回列表。
 * - `@login` 提交时强制切到作者模式并去掉 `@` 作为搜索词；最近搜索来自 `observeSettings()`，
 *   写入/清空通过 `addRecentSearch` / `clearRecentSearches`。
 * - 刷新失败时：有缓存保留内容并标 Stale/Offline；空缓存才进入错误态。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModel(
  private val repository: GitNoteRepository,
  origin: String = "",
) : ViewModel() {

  /** 仓库搜索的观察键；query 为 null 表示当前没有激活的仓库搜索。 */
  private data class RepoFeedKey(
    val query: String?,
    val pages: Int,
    val token: Int = 0,
  )

  private val repoFeedKey = MutableStateFlow(RepoFeedKey(query = null, pages = 1))

  private val _state = MutableStateFlow(SearchUiState(origin = origin))
  val state: StateFlow<SearchUiState> = _state.asStateFlow()

  private var refreshJob: Job? = null
  private var loadMoreJob: Job? = null
  private var authorJob: Job? = null

  init {
    viewModelScope.launch {
      repoFeedKey
        .flatMapLatest { key -> observeRepoPages(key) }
        .collect { cards -> _state.update { it.copy(repoCards = cards) } }
    }
    viewModelScope.launch {
      repository
        .observeSettings()
        .map { it.recentSearches }
        .distinctUntilChanged()
        .catch { /* 设置读取失败时不阻塞搜索；保留已展示的最近搜索 */ }
        .collect { recent -> _state.update { it.copy(recentSearches = recent) } }
    }
  }

  private fun observeRepoPages(key: RepoFeedKey): Flow<List<RepoCard>> {
    val query = key.query ?: return flowOf(emptyList())
    val sort = SearchSort.BEST_MATCH
    val pageFlows =
      (1..key.pages).map { page ->
        // 不用 onStart 占位空列表：加载下一页订阅新页时保留已有卡片，避免列表重建导致滚动回顶。
        repository.observeFeed(query, sort, page)
      }
    return combine(pageFlows) { perPage -> perPage.flatMap { it }.distinctBy { it.repo.id } }
  }

  /** 输入框内容变化（只更新文本，不发起搜索）。 */
  fun onQueryChange(value: String) {
    val limited = if (value.length > SEARCH_MAX_QUERY_LENGTH) value.take(SEARCH_MAX_QUERY_LENGTH) else value
    _state.update { it.copy(query = limited) }
  }

  /** 键盘搜索键 / “搜索”按钮提交当前输入。空白输入不执行搜索。 */
  fun submit() {
    submitTerm(_state.value.query, recordRecent = true)
  }

  /** 点击最近搜索或建议词：回填输入框并立即搜索。 */
  fun onTermClick(term: String) {
    submitTerm(term, recordRecent = true)
  }

  /** 切换仓库/作者模式；输入框非空时用当前输入在新模式下重新搜索。 */
  fun selectMode(mode: SearchMode) {
    if (mode == _state.value.mode) return
    val term = normalizeSearchTerm(_state.value.query)
    if (term.isEmpty()) {
      resetSearch(mode)
      return
    }
    execute(mode, term)
  }

  /** 清空输入与结果，回到最近搜索/建议。 */
  fun clearQuery() {
    resetSearch(_state.value.mode)
    _state.update { it.copy(query = "") }
  }

  /** 搜索无结果时的“重新搜索”：清空并回到提示页。 */
  fun resetToHints() {
    clearQuery()
  }

  /** 清空最近搜索（由 observeSettings 驱动刷新列表）。 */
  fun clearRecentSearches() {
    viewModelScope.launch {
      runCatchingSuspend { repository.clearRecentSearches() }
    }
  }

  /** 下拉刷新仓库结果：强制请求第 1 页，成功后给出手动刷新完成的一次性提示。 */
  fun refreshRepos() {
    val current = _state.value
    if (current.mode != SearchMode.REPOS || current.submittedQuery.isBlank()) return
    startRepoRefresh(current.submittedQuery, force = true, notifySuccess = true)
  }

  /** 仓库错误态重试。 */
  fun retryRepos() {
    val current = _state.value
    if (current.mode != SearchMode.REPOS || current.submittedQuery.isBlank()) return
    startRepoRefresh(current.submittedQuery, force = true)
  }

  /** 作者错误态重试。 */
  fun retryAuthors() {
    val current = _state.value
    if (current.mode != SearchMode.AUTHORS || current.submittedQuery.isBlank()) return
    startAuthorSearch(current.submittedQuery)
  }

  /** 页脚重试加载下一页。 */
  fun retryLoadMore() {
    loadMore()
  }

  /** 加载仓库下一页：请求 refreshFeed(page+1)，成功后扩大观察页数。 */
  fun loadMore() {
    val current = _state.value
    if (current.mode != SearchMode.REPOS || !current.hasActiveSearch) return
    if (refreshJob?.isActive == true) return
    if (!current.hasMore || current.isLoadingMore || current.repoInitialLoading || current.isRefreshing) return
    val key = repoFeedKey.value
    val query = key.query ?: return
    val nextPage = key.pages + 1
    val maxPages = FeedQueries.maxPages()
    if (nextPage > maxPages) {
      _state.update { it.copy(hasMore = false) }
      return
    }
    _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
    loadMoreJob = viewModelScope.launch {
      when (val result = safeCall { repository.refreshFeed(query, SearchSort.BEST_MATCH, nextPage, force = false) }) {
        is AppResult.Success -> {
          repoFeedKey.update { k ->
            if (k.query == query && k.pages == nextPage - 1) k.copy(pages = nextPage) else k
          }
          _state.update {
            it.copy(
              isLoadingMore = false,
              hasMore = result.value.hasMore && nextPage < maxPages,
              loadMoreError = null,
            )
          }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(isLoadingMore = false, loadMoreError = result.error) }
        }
      }
    }
  }

  /** 仓库卡片书签：本地收藏切换，失败时设置一次性提示。 */
  fun toggleSaved(repoId: Long) {
    val card = _state.value.repoCards.firstOrNull { it.repo.id == repoId } ?: return
    val target = !card.saved
    viewModelScope.launch {
      val result = safeCall { repository.setSaved(repoId, target) }
      if (result is AppResult.Failure) {
        _state.update { it.copy(bookmarkFailed = true) }
      }
    }
  }

  fun consumeNotice() {
    _state.update { it.copy(bookmarkFailed = false, refreshSucceeded = false) }
  }

  // ---- 内部实现 ----

  private fun submitTerm(rawInput: String, recordRecent: Boolean) {
    val raw = rawInput.trim()
    if (raw.isEmpty()) return
    val term = normalizeSearchTerm(raw)
    if (term.isEmpty()) return
    // `@login` 提交时强制切到作者模式。
    val mode = if (raw.startsWith("@")) SearchMode.AUTHORS else _state.value.mode
    _state.update { it.copy(query = raw, mode = mode) }
    if (recordRecent) {
      viewModelScope.launch { runCatchingSuspend { repository.addRecentSearch(raw) } }
    }
    execute(mode, term)
  }

  private fun execute(mode: SearchMode, term: String) {
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    authorJob?.cancel()
    when (mode) {
      SearchMode.REPOS -> {
        _state.update {
          it.copy(
            mode = mode,
            submittedQuery = term,
            authors = emptyList(),
            authorsLoading = false,
            authorsError = null,
            repoCards = emptyList(),
            repoInitialLoading = true,
            isRefreshing = false,
            isLoadingMore = false,
            hasMore = true,
            repoRefreshInFlight = false,
            stale = false,
            offline = false,
            refreshError = null,
            repoError = null,
            loadMoreError = null,
            refreshSucceeded = false,
          )
        }
        repoFeedKey.value = RepoFeedKey(query = term, pages = 1, token = repoFeedKey.value.token + 1)
        startRepoRefresh(term, force = false)
      }
      SearchMode.AUTHORS -> {
        _state.update {
          it.copy(
            mode = mode,
            submittedQuery = term,
            repoCards = emptyList(),
            repoInitialLoading = false,
            isRefreshing = false,
            isLoadingMore = false,
            hasMore = true,
            repoRefreshInFlight = false,
            stale = false,
            offline = false,
            refreshError = null,
            repoError = null,
            loadMoreError = null,
            refreshSucceeded = false,
            authors = emptyList(),
            authorsLoading = true,
            authorsError = null,
          )
        }
        repoFeedKey.value = RepoFeedKey(query = null, pages = 1, token = repoFeedKey.value.token + 1)
        startAuthorSearch(term)
      }
    }
  }

  private fun resetSearch(mode: SearchMode) {
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    authorJob?.cancel()
    _state.update {
      it.copy(
        mode = mode,
        submittedQuery = "",
        repoCards = emptyList(),
        repoInitialLoading = false,
        isRefreshing = false,
        isLoadingMore = false,
        hasMore = true,
        repoRefreshInFlight = false,
        stale = false,
        offline = false,
        refreshError = null,
        repoError = null,
        loadMoreError = null,
        refreshSucceeded = false,
        authors = emptyList(),
        authorsLoading = false,
        authorsError = null,
      )
    }
    repoFeedKey.value = RepoFeedKey(query = null, pages = 1, token = repoFeedKey.value.token + 1)
  }

  private fun startRepoRefresh(term: String, force: Boolean, notifySuccess: Boolean = false) {
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    _state.update {
      it.copy(
        repoInitialLoading = it.repoCards.isEmpty(),
        isRefreshing = force && it.repoCards.isNotEmpty(),
        isLoadingMore = false,
        repoRefreshInFlight = true,
        repoError = null,
        refreshError = null,
        loadMoreError = null,
        refreshSucceeded = false,
      )
    }
    refreshJob = viewModelScope.launch {
      when (val result = safeCall { repository.refreshFeed(term, SearchSort.BEST_MATCH, 1, force) }) {
        is AppResult.Success -> {
          repoFeedKey.update { k ->
            if (k.query == term && k.pages > 1) k.copy(pages = 1, token = k.token + 1) else k
          }
          _state.update {
            it.copy(
              repoInitialLoading = false,
              isRefreshing = false,
              repoRefreshInFlight = false,
              stale = false,
              offline = false,
              refreshError = null,
              repoError = null,
              hasMore = result.value.hasMore && FeedQueries.maxPages() > 1,
              // 仅用户主动下拉刷新才提示；自动刷新与错误态重试不打扰用户。
              refreshSucceeded = notifySuccess,
            )
          }
        }
        is AppResult.Failure -> {
          _state.update { current ->
            val hasCache = current.repoCards.isNotEmpty()
            current.copy(
              repoInitialLoading = false,
              isRefreshing = false,
              repoRefreshInFlight = false,
              stale = hasCache,
              offline = hasCache && result.error is AppError.Offline,
              refreshError = if (hasCache) result.error else null,
              repoError = if (hasCache) null else result.error,
              hasMore = if (hasCache) current.hasMore else false,
              refreshSucceeded = false,
            )
          }
        }
      }
    }
  }

  private fun startAuthorSearch(term: String) {
    authorJob?.cancel()
    _state.update { it.copy(authorsLoading = true, authorsError = null) }
    authorJob = viewModelScope.launch {
      when (val result = safeCall { repository.searchUsers(term) }) {
        is AppResult.Success -> {
          _state.update { it.copy(authorsLoading = false, authors = result.value, authorsError = null) }
        }
        is AppResult.Failure -> {
          _state.update { it.copy(authorsLoading = false, authors = emptyList(), authorsError = result.error) }
        }
      }
    }
  }

  companion object {
    fun factory(repository: GitNoteRepository, origin: String = ""): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { SearchViewModel(repository, origin) }
      }
  }
}

/** 仓库方法约定返回 AppResult；这里只兜底未预期的异常，避免在协程里抛出导致崩溃。 */
private suspend fun <T> safeCall(block: suspend () -> AppResult<T>): AppResult<T> =
  try {
    block()
  } catch (e: kotlinx.coroutines.CancellationException) {
    throw e
  } catch (e: Throwable) {
    AppResult.Failure(AppError.Unknown(e))
  }
