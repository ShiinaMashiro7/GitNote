package com.gitnote.app.feature.discover

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 发现页 ViewModel。
 *
 * - 7 个分类分别映射到 [FeedQueries.discoverQuery] / [FeedQueries.discoverSort]（BEST_MATCH）。
 * - 列表由 `observeFeed(query, sort, page)` 按已加载页数合成（combine + flatMapLatest），
 *   `refreshFeed` 成功写库后由 Flow 驱动重绘，不手动往列表里塞网络结果。
 * - 同一时刻最多只有一个刷新/加载下一页协程；切换分类会取消旧的请求。
 * - 缓存 TTL 与同查询并发合并由 repository 负责，这里只传 `force`。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DiscoverViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  /** 观察用的键；token 用于强制重新订阅同一 (category, pages)。 */
  private data class FeedKey(
    val category: DiscoverCategory,
    val pages: Int,
    val token: Int = 0,
  )

  private val feedKey = MutableStateFlow(FeedKey(DiscoverCategory.FOR_YOU, 1))

  private val _state = MutableStateFlow(DiscoverUiState())
  val state: StateFlow<DiscoverUiState> = _state.asStateFlow()

  private var refreshJob: Job? = null
  private var loadMoreJob: Job? = null

  init {
    viewModelScope.launch {
      feedKey
        .flatMapLatest { key -> observePages(key.category, key.pages) }
        .collect { cards -> _state.update { it.copy(cards = cards) } }
    }
    refresh(force = false)
  }

  private fun observePages(category: DiscoverCategory, pages: Int): Flow<List<RepoCard>> {
    val query = FeedQueries.discoverQuery(category)
    val sort = FeedQueries.discoverSort(category)
    val pageFlows =
      (1..pages).map { page ->
        // 不用 onStart 占位空列表：加载下一页订阅新页时保留已有卡片，避免列表重建导致滚动回顶。
        repository.observeFeed(query, sort, page)
      }
    return combine(pageFlows) { perPage -> perPage.flatMap { it }.distinctBy { it.repo.id } }
  }

  /** 切换分类：清空旧分类卡片并重新从第 1 页加载。重复点击当前分类不触发请求。 */
  fun selectCategory(category: DiscoverCategory) {
    if (category == _state.value.category) return
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    _state.update {
      it.copy(
        category = category,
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
    feedKey.value = FeedKey(category, pages = 1, token = feedKey.value.token + 1)
    refresh(force = false)
  }

  /** 下拉刷新：强制请求第 1 页，成功后重置分页。 */
  fun onPullRefresh() {
    refresh(force = true)
  }

  /** 错误态重试 / 空态重新加载。 */
  fun retry() {
    refresh(force = true)
  }

  /** 页脚重试加载下一页。 */
  fun retryLoadMore() {
    loadMore()
  }

  /**
   * 加载下一页：请求 refreshFeed(page+1) 并在成功后扩大观察页数。
   * 刷新中、已加载更多中、没有更多或已达 42 页上限时直接忽略。
   */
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
    val category = key.category
    val query = FeedQueries.discoverQuery(category)
    val sort = FeedQueries.discoverSort(category)
    _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
    loadMoreJob = viewModelScope.launch {
      when (val result = safeCall { repository.refreshFeed(query, sort, nextPage, force = false) }) {
        is AppResult.Success -> {
          feedKey.update { k ->
            if (k.category == category && k.pages == nextPage - 1) k.copy(pages = nextPage) else k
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

  /** 卡片书签：本地收藏切换，失败时设置一次性提示。 */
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

  /** UI 展示完书签失败提示后调用。 */
  fun consumeNotice() {
    _state.update { it.copy(bookmarkFailed = false) }
  }

  private fun refresh(force: Boolean) {
    val key = feedKey.value
    val category = key.category
    val query = FeedQueries.discoverQuery(category)
    val sort = FeedQueries.discoverSort(category)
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
            if (k.category == category && k.pages > 1) k.copy(pages = 1, token = k.token + 1) else k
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
              // 有缓存时保留内容，用 Stale/Offline 提示；空缓存才进入致命错误态。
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
    /** 手工 ViewModel 工厂（不使用 Hilt）；repository 由应用壳注入。 */
    fun factory(repository: GitNoteRepository): ViewModelProvider.Factory =
      viewModelFactory {
        initializer { DiscoverViewModel(repository) }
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
