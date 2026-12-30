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
import com.gitnote.app.core.common.HotSource
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 热门页 ViewModel。
 *
 * - [HotSource.TRENDING]：抓取 GitHub Trending 页面（每日/每周/每月），没有分页，也没有“总共”榜。
 * - [HotSource.SEARCH]：保留原有 Search API 热榜（创建时间窗口 + 最低 Star，再按总 Star 降序）；
 *   同一时间榜的所有分页共享同一个时间锚点 [anchorNow]，避免两次刷新跨 UTC 日界导致查询不一致。
 * - 列表由仓库观察流按页合成，刷新写库后由 Flow 驱动；同一时刻最多一个刷新/加载更多。
 * - 分页观察流不再用 `onStart { emit(emptyList()) }` 占位：加载下一页重新订阅 1..N 页时，
 *   占位空列表会让 UI 短暂进入空态、销毁列表与滚动状态，表现为触底加载后跳回顶部。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class HotViewModel(
  private val repository: GitNoteRepository,
  private val timeProvider: TimeProvider = TimeProvider.System,
) : ViewModel() {

  private data class FeedKey(
    val period: HotPeriod,
    val source: HotSource,
    val pages: Int,
    val nowMillis: Long,
    val token: Int = 0,
  )

  private var anchorNow: Long = timeProvider.now()
  private val feedKey = MutableStateFlow(FeedKey(HotPeriod.TODAY, HotSource.TRENDING, 1, anchorNow))

  // 默认来源是 Trending，没有分页，初始 hasMore 即为 false。
  private val _state = MutableStateFlow(HotUiState(hasMore = false))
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
    if (key.source == HotSource.TRENDING) {
      if (key.period == HotPeriod.ALL) return flowOf(emptyList())
      return repository.observeTrending(key.period)
    }
    val query = FeedQueries.hotQuery(key.period, key.nowMillis)
    val sort = FeedQueries.hotSort(key.period)
    val pageFlows =
      (1..key.pages).map { page ->
        // 不添加 onStart 占位空列表：新增页尚未从 Room 发射时，combine 会保留上一份非空列表。
        repository.observeFeed(query, sort, page)
      }
    return combine(pageFlows) { perPage -> perPage.flatMap { it }.distinctBy { it.repo.id } }
  }

  /**
   * 切换时间范围：重新取时间锚点、清空旧榜单并请求第 1 页。
   * 重复点击当前时间范围不触发请求；Trending 的“总共”没有数据源，清空后直接进入说明空态。
   */
  fun selectPeriod(period: HotPeriod) {
    val current = _state.value
    if (period == current.period) return
    resetForNewFeed(
      period = period,
      source = current.source,
    )
  }

  /** 切换数据来源（仓库趋势榜 / 区间涨星榜）：保留时间范围、清空旧来源卡片并重新加载。 */
  fun selectSource(source: HotSource) {
    val current = _state.value
    if (source == current.source) return
    resetForNewFeed(
      period = current.period,
      source = source,
    )
  }

  private fun resetForNewFeed(period: HotPeriod, source: HotSource) {
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    anchorNow = timeProvider.now()
    _state.update {
      it.copy(
        period = period,
        source = source,
        cards = emptyList(),
        isInitialLoading = true,
        isRefreshing = false,
        isLoadingMore = false,
        hasMore = source == HotSource.SEARCH,
        refreshInFlight = false,
        stale = false,
        offline = false,
        refreshError = null,
        error = null,
        loadMoreError = null,
        bookmarkFailed = false,
        refreshSucceeded = false,
      )
    }
    feedKey.value =
      FeedKey(period, source, pages = 1, nowMillis = anchorNow, token = feedKey.value.token + 1)
    refresh(force = false)
  }

  /** 下拉刷新：保留当前榜单的时间窗口，强制请求第 1 页；成功后给出一次性提示。 */
  fun onPullRefresh() {
    refresh(force = true, notifySuccess = true)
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
    if (current.source != HotSource.SEARCH || key.source != HotSource.SEARCH) return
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
            if (
              k.source == HotSource.SEARCH &&
                k.period == key.period &&
                k.nowMillis == key.nowMillis &&
                k.pages == nextPage - 1
            ) {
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

  /** UI 展示完书签失败 / 刷新成功提示后调用。 */
  fun consumeNotice() {
    _state.update { it.copy(bookmarkFailed = false, refreshSucceeded = false) }
  }

  private fun refresh(force: Boolean, notifySuccess: Boolean = false) {
    val key = feedKey.value
    refreshJob?.cancel()
    loadMoreJob?.cancel()

    // Trending 的“总共”没有对应榜单：不发请求，也不显示错误，交给 UI 显示说明与切换入口。
    if (key.source == HotSource.TRENDING && key.period == HotPeriod.ALL) {
      _state.update {
        it.copy(
          isInitialLoading = false,
          isRefreshing = false,
          isLoadingMore = false,
          refreshInFlight = false,
          stale = false,
          offline = false,
          refreshError = null,
          error = null,
          loadMoreError = null,
          refreshSucceeded = false,
          hasMore = false,
        )
      }
      return
    }

    _state.update {
      it.copy(
        isInitialLoading = it.cards.isEmpty(),
        isRefreshing = force && it.cards.isNotEmpty(),
        isLoadingMore = false,
        refreshInFlight = true,
        error = null,
        loadMoreError = null,
        refreshError = null,
        refreshSucceeded = false,
      )
    }
    refreshJob = viewModelScope.launch {
      val result =
        if (key.source == HotSource.TRENDING) {
          safeCall { repository.refreshTrending(key.period, force = force) }
        } else {
          val query = FeedQueries.hotQuery(key.period, key.nowMillis)
          val sort = FeedQueries.hotSort(key.period)
          safeCall { repository.refreshFeed(query, sort, page = 1, force = force) }
        }
      when (result) {
        is AppResult.Success -> {
          feedKey.update { k ->
            if (
              k.source == key.source &&
                k.period == key.period &&
                k.nowMillis == key.nowMillis &&
                k.pages > 1
            ) {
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
              refreshError = null,
              error = null,
              hasMore =
                if (key.source == HotSource.TRENDING) {
                  false
                } else {
                  result.value.hasMore && FeedQueries.maxPages() > 1
                },
              // 仅用户主动下拉刷新才提示；自动刷新与错误态重试不打扰用户。
              refreshSucceeded = notifySuccess,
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
              refreshError = if (hasCache) result.error else null,
              error = if (hasCache) null else result.error,
              hasMore = if (hasCache) current.hasMore else false,
              refreshSucceeded = false,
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
