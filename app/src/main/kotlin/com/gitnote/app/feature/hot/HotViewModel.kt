package com.gitnote.app.feature.hot

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 热门页 ViewModel。
 *
 * - 4 个时间榜映射到 [FeedQueries.hotQuery]（创建时间窗口 + 最低 Star）与
 *   [FeedQueries.hotSort]（STARS 降序）。
 * - 同一时间榜的所有分页共享同一个时间锚点 [anchorNow]，避免两次刷新跨 UTC 日界导致查询不一致；
 *   切换时间榜时重新取当前时间。
 * - 列表由 observeFeed 按页合成，刷新写库后由 Flow 驱动；同一时刻最多一个刷新/加载更多。
 */
class HotViewModel(
  private val repository: GitNoteRepository,
  private val timeProvider: TimeProvider = TimeProvider.System,
) : ViewModel() {

  private data class FeedKey(
    val period: HotPeriod,
    val pages: Int,
    val nowMillis: Long,
    val token: Int = 0,
  )

  private var anchorNow: Long = timeProvider.now()
  private val feedKey = MutableStateFlow(FeedKey(HotPeriod.TODAY, 1, anchorNow))

  private val _state = MutableStateFlow(HotUiState())
  val state: StateFlow<HotUiState> = _state.asStateFlow()

  private var refreshJob: Job? = null
  private var loadMoreJob: Job? = null

  init {
    viewModelScope.launch {
      feedKey
        .flatMapLatest { key -> observePages(key) }
        .collect { cards -> _state.update { it.copy(cards = cards) } }
    }
    refresh(force = false)
  }

  private fun observePages(key: FeedKey): Flow<List<RepoCard>> {
    val query = FeedQueries.hotQuery(key.period, key.nowMillis)
    val sort = FeedQueries.hotSort(key.period)
    val pageFlows =
      (1..key.pages).map { page ->
        repository
          .observeFeed(query, sort, page)
          .onStart { emit(emptyList()) }
      }
    return combine(pageFlows) { perPage -> perPage.flatMap { it }.distinctBy { it.repo.id } }
  }

  /** 切换时间榜：重新取时间锚点、清空旧榜单并请求第 1 页。重复点击当前时间榜不触发请求。 */
  fun selectPeriod(period: HotPeriod) {
    if (period == _state.value.period) return
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    anchorNow = timeProvider.now()
    _state.update {
      it.copy(
        period = period,
        cards = emptyList(),
        isInitialLoading = true,
        isRefreshing = false,
        isLoadingMore = false,
        hasMore = true,
        refreshInFlight = false,
        stale = false,
        offline = false,
        error = null,
        loadMoreError = null,
        bookmarkFailed = false,
      )
    }
    feedKey.value = FeedKey(period, pages = 1, nowMillis = anchorNow, token = feedKey.value.token + 1)
    refresh(force = false)
  }

  /** 下拉刷新：保留当前时间榜的时间窗口，强制请求第 1 页。 */
  fun onPullRefresh() {
    refresh(force = true)
  }

  fun retry() {
    refresh(force = true)
  }

  fun retryLoadMore() {
    loadMore()
  }

  fun loadMore() {
    val current = _state.value
    val key = feedKey.value
    if (refreshJob?.isActive == true) return
    if (!current.hasMore || current.isLoadingMore || current.isInitialLoading || current.isRefreshing) return
    val nextPage = key.pages + 1
    val maxPages = FeedQueries.maxPages()
    if (nextPage > maxPages) {
      _state.update { it.copy(hasMore = false) }
      return
    }
    val query = FeedQueries.hotQuery(key.period, key.nowMillis)
    val sort = FeedQueries.hotSort(key.period)
    _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
    loadMoreJob = viewModelScope.launch {
      when (val result = safeCall { repository.refreshFeed(query, sort, nextPage, force = false) }) {
        is AppResult.Success -> {
          feedKey.update { k ->
            if (k.period == key.period && k.nowMillis == key.nowMillis && k.pages == nextPage - 1) {
              k.copy(pages = nextPage)
            } else {
              k
            }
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

  fun toggleSaved(repoId: Long) {
    val card = _state.value.cards.firstOrNull { it.repo.id == repoId } ?: return
    val target = !card.saved
    viewModelScope.launch {
      val result = safeCall { repository.setSaved(repoId, target) }
      if (result is AppResult.Failure) {
        _state.update { it.copy(bookmarkFailed = true) }
      }
    }
  }

  fun consumeNotice() {
    _state.update { it.copy(bookmarkFailed = false) }
  }

  private fun refresh(force: Boolean) {
    val key = feedKey.value
    val query = FeedQueries.hotQuery(key.period, key.nowMillis)
    val sort = FeedQueries.hotSort(key.period)
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    _state.update {
      it.copy(
        isInitialLoading = it.cards.isEmpty(),
        isRefreshing = force && it.cards.isNotEmpty(),
        isLoadingMore = false,
        refreshInFlight = true,
        error = null,
        loadMoreError = null,
      )
    }
    refreshJob = viewModelScope.launch {
      when (val result = safeCall { repository.refreshFeed(query, sort, page = 1, force = force) }) {
        is AppResult.Success -> {
          feedKey.update { k ->
            if (k.period == key.period && k.nowMillis == key.nowMillis && k.pages > 1) {
              k.copy(pages = 1, token = k.token + 1)
            } else {
              k
            }
          }
          _state.update {
            it.copy(
              isInitialLoading = false,
              isRefreshing = false,
              refreshInFlight = false,
              stale = false,
              offline = false,
              error = null,
              hasMore = result.value.hasMore && FeedQueries.maxPages() > 1,
            )
          }
        }
        is AppResult.Failure -> {
          _state.update { current ->
            val hasCache = current.cards.isNotEmpty()
            current.copy(
              isInitialLoading = false,
              isRefreshing = false,
              refreshInFlight = false,
              stale = hasCache,
              offline = hasCache && result.error is AppError.Offline,
              error = if (hasCache) null else result.error,
              hasMore = if (hasCache) current.hasMore else false,
            )
          }
        }
      }
    }
  }

  companion object {
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { HotViewModel(repository) }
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
