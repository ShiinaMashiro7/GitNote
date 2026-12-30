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
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 发现页 ViewModel。
 *
 * - 频道通过 [FeedQueries.discoverQuery] / [FeedQueries.discoverSort] 映射为推荐会话。
 * - 当前 tab 的每一页单独订阅 Room Flow，并按页号保存最新快照；加载更多只订阅新的一页并追加，
 *   不会重新订阅 1..N 页、也不会用新的整表替换已经展示的前缀。
 * - 刷新成功只保留第 1 页；切换频道时在内存里保存每个 tab 的已加载页数、列表和是否还有更多。
 * - 同一时刻最多只有一个刷新/加载下一页协程；切换分类会取消旧的请求。
 * - 缓存 TTL 与同查询并发合并由 repository 负责，这里只传 `force`。
 */
class DiscoverViewModel(
  private val repository: GitNoteRepository,
) : ViewModel() {

  /** 每个频道 tab 离开时保存已展示的页数/列表/是否有更多；切回来直接恢复，不重新取数。 */
  private data class TabSnapshot(
    val pages: Int,
    val cards: List<RepoCard>,
    val pageCards: Map<Int, List<RepoCard>>,
    val hasMore: Boolean,
    val scrollToTopTick: Long,
  )

  private val tabSnapshots = HashMap<DiscoverCategory, TabSnapshot>()

  /** 本进程里点过“不感兴趣”的仓库：只过滤展示，不改写页缓存；撤销后能回到原位置。 */
  private val dismissedRecommendationIds = MutableStateFlow<Set<Long>>(emptySet())
  /** 喜好范围变化后旧会话已丢弃；下次回到“推荐”需强制重建，不能复用旧范围的磁盘页。 */
  private var interestScopeDirty = false
  /** 区分首次观察到的已保存喜好与用户之后的实际修改，避免进入页面时重复刷新。 */
  private var preferencesInitialized = false
  /** 当前正在通过本 ViewModel 自己保存喜好，忽略 DataStore 回流，避免一次修改触发两次刷新。 */
  private var selfUpdatingPreferences = false

  private val _state = MutableStateFlow(DiscoverUiState())
  val state: StateFlow<DiscoverUiState> = _state.asStateFlow()

  private var refreshJob: Job? = null
  private var loadMoreJob: Job? = null

  /** 当前 tab 已订阅的页；页号 -> 收集协程。加载更多只新增一页，旧页订阅保持不动。 */
  private val pageJobs = HashMap<Int, Job>()
  /** 当前 tab 每一页最新一次 Room 发射；保留未经过滤的数据，撤销“不感兴趣”时可恢复原位置。 */
  private val pageCards = HashMap<Int, List<RepoCard>>()
  /** 当前 tab 已加载的页数；与 [pageCards] 的 1..loadedPages 一一对应。 */
  private var loadedPages = 0
  /** 切换 tab / 刷新时递增，旧页收集器的迟到回调不得写入新的列表。 */
  private var pagesGeneration = 0

  init {
    viewModelScope.launch {
      repository.observeSelectedInterests().collect { interests ->
        val previous = _state.value.selectedInterests
        val initialized = preferencesInitialized
        preferencesInitialized = true
        _state.update { it.copy(selectedInterests = interests) }
        if (!initialized || selfUpdatingPreferences || interests == previous) return@collect
        // 设置页修改喜好后：当前在“推荐”就立即重建第 1 页；在分类 tab 则等回到“推荐”再强制重建。
        tabSnapshots.remove(DiscoverCategory.FOR_YOU)
        interestScopeDirty = true
        if (_state.value.category == DiscoverCategory.FOR_YOU) {
          interestScopeDirty = false
          refresh(force = true)
        }
      }
    }
    viewModelScope.launch {
      repository.observeHomeChannels().collect { channels ->
        _state.update { it.copy(homeChannels = channels) }
        val current = _state.value.category
        if (current != DiscoverCategory.FOR_YOU && current !in channels) {
          // 正在看的频道被编辑移除：退回“推荐”，不让用户停留在已隐藏的 tab 上。
          selectCategory(DiscoverCategory.FOR_YOU)
        }
      }
    }
    viewModelScope.launch {
      dismissedRecommendationIds.collect { renderCardsIfReady() }
    }
    // 仓库先校验第 1 页缓存，再展示订阅到的内容。
    refresh(force = false)
  }

  /**
   * 切换频道：保存当前 tab 的已加载页数与列表；目标 tab 有内存快照就直接恢复，
   * 这样切走再回来时候选队列和已展示内容都保留，不会清空重取。首次进入的频道才走第 1 页加载。
   */
  fun selectCategory(category: DiscoverCategory) {
    val currentState = _state.value
    if (category == currentState.category) return
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    val previousCategory = currentState.category
    if (currentState.cards.isNotEmpty()) {
      tabSnapshots[previousCategory] =
        TabSnapshot(
          pages = loadedPages.coerceAtLeast(1),
          cards = currentState.cards,
          pageCards = pageCards.toMap(),
          hasMore = currentState.hasMore,
          scrollToTopTick = currentState.scrollToTopTick,
        )
    } else {
      // 还没加载出任何内容的 tab 不保留空快照，回来时按首次进入重新加载。
      tabSnapshots.remove(previousCategory)
    }
    val restored = tabSnapshots.remove(category)?.takeIf { it.pages > 0 && it.cards.isNotEmpty() }
    _state.update {
      it.copy(
        category = category,
        cards = restored?.cards ?: emptyList(),
        isInitialLoading = restored == null,
        isRefreshing = false,
        isLoadingMore = false,
        hasMore = restored?.hasMore ?: true,
        refreshInFlight = false,
        stale = false,
        offline = false,
        refreshError = null,
        error = null,
        loadMoreError = null,
        bookmarkFailed = false,
        refreshSucceeded = false,
        scrollToTopTick = restored?.scrollToTopTick ?: 0L,
      )
    }
    if (restored != null) {
      // 恢复快照后续订 Room，书签和翻译的变化仍会更新到列表。
      resetPageSubscriptions(category, restored.pages, restored.pageCards)
      if (category == DiscoverCategory.FOR_YOU && interestScopeDirty) {
        // 防御性：喜好变化后旧快照已经被清掉；若仍有 dirty 标记则必须重建。
        interestScopeDirty = false
        refresh(force = true)
      }
    } else {
      resetPageSubscriptions(category, 0)
      val forceRebuild = category == DiscoverCategory.FOR_YOU && interestScopeDirty
      if (forceRebuild) interestScopeDirty = false
      refresh(force = forceRebuild)
    }
  }

  /**
   * 保存“调整兴趣”。只影响“推荐”的范围；空数组恢复自动推断。
   * 选择变化时会丢弃仓库层旧会话，并在当前正停留在“推荐”时立即重建第 1 页；
   * 若当前在分类 tab，则下次回到“推荐”再强制重建，避免复用旧兴趣范围的磁盘页。
   */
  fun setInterests(selected: List<DiscoverCategory>) {
    val normalized =
      selected
        .filter { it != DiscoverCategory.FOR_YOU }
        .distinct()
        .take(FeedQueries.MAX_PREFERRED_INTERESTS)
    if (normalized == _state.value.selectedInterests) return
    selfUpdatingPreferences = true
    viewModelScope.launch {
      val result = safeCall { repository.setSelectedInterests(normalized) }
      when (result) {
        is AppResult.Success -> {
          interestScopeDirty = true
          _state.update { it.copy(selectedInterests = normalized) }
          if (_state.value.category == DiscoverCategory.FOR_YOU) {
            interestScopeDirty = false
            refresh(force = true)
          }
        }
        is AppResult.Failure ->
          _state.update { it.copy(recommendationNotice = RecommendationNotice.ActionFailed) }
      }
      selfUpdatingPreferences = false
    }
  }

  /**
   * 保存主页频道数组（有序、不含“推荐”）。只改主页 tab：
   * 不影响设置里的喜好，也不触发推荐重新取数；如果正在浏览的频道被移除，会退回“推荐”。
   */
  fun setHomeChannels(channels: List<DiscoverCategory>) {
    val normalized =
      channels
        .filter { it != DiscoverCategory.FOR_YOU }
        .distinct()
    if (normalized == _state.value.homeChannels) return
    viewModelScope.launch {
      when (val result = safeCall { repository.setHomeChannels(normalized) }) {
        is AppResult.Success -> {
          _state.update { it.copy(homeChannels = normalized) }
          val current = _state.value.category
          if (current != DiscoverCategory.FOR_YOU && current !in normalized) {
            selectCategory(DiscoverCategory.FOR_YOU)
          }
        }
        is AppResult.Failure ->
          _state.update { it.copy(recommendationNotice = RecommendationNotice.ActionFailed) }
      }
    }
  }

  /**
   * 下拉刷新：优先消费当前候选池里尚未展示的缓存，把下一组 24 条写回第 1 页；只有缓存完全用完，
   * 仓库层才会补取下一页或重建会话。成功后重置分页并给出手动刷新完成的一次性提示。
   */
  fun onPullRefresh() {
    refresh(force = true, notifySuccess = true, nextBatch = true)
  }

  /** 错误态重试 / 空态重新加载；结果会直接反映在页面上，不再额外弹成功提示。 */
  fun retry() {
    refresh(force = true)
  }

  /** 页脚重试加载下一页。 */
  fun retryLoadMore() {
    loadMore()
  }

  /**
   * 加载下一页：请求下一页后只为这一页新增一个 Room 订阅，新页发射后追加到当前列表。
   * 只有仓库报告还有更多候选时才加载下一页。
   */
  fun loadMore() {
    val current = _state.value
    if (refreshJob?.isActive == true) return
    if (!current.hasMore || current.isLoadingMore || current.refreshInFlight ||
      current.isInitialLoading || current.isRefreshing
    ) return
    val category = current.category
    val nextPage = loadedPages + 1
    val query = FeedQueries.discoverQuery(category)
    val sort = FeedQueries.discoverSort(category)
    val generation = pagesGeneration
    _state.update { it.copy(isLoadingMore = true, loadMoreError = null) }
    loadMoreJob = viewModelScope.launch {
      when (val result = safeCall { repository.refreshFeed(query, sort, nextPage, force = false) }) {
        is AppResult.Success -> {
          if (_state.value.category != category || generation != pagesGeneration) return@launch
          loadedPages = maxOf(loadedPages, nextPage)
          _state.update {
            it.copy(
              isLoadingMore = false,
              hasMore = result.value.hasMore,
              loadMoreError = null,
            )
          }
          // 只订阅新的一页；旧页的 Room 订阅继续保留，列表前缀不会被整表替换。
          startPageCollector(category, nextPage, generation)
        }
        is AppResult.Failure -> {
          if (_state.value.category == category && generation == pagesGeneration) {
            _state.update { it.copy(isLoadingMore = false, loadMoreError = result.error) }
          }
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

  /**
   * 推荐卡片“不感兴趣”：只记录推荐负反馈，不写入 Library 的隐藏列表。
   * 当前页立即过滤该仓库（不改写缓存页，撤销可恢复原位置）；下一次推荐会话起它不再出现。
   */
  fun dismissRecommendation(repoId: Long) {
    if (repoId <= 0L) return
    viewModelScope.launch {
      when (val result = safeCall { repository.dismissRecommendation(repoId) }) {
        is AppResult.Success -> {
          dismissedRecommendationIds.update { it + repoId }
          _state.update { it.copy(recommendationNotice = RecommendationNotice.Dismissed(repoId)) }
        }
        is AppResult.Failure ->
          _state.update { it.copy(recommendationNotice = RecommendationNotice.ActionFailed) }
      }
    }
  }

  /** 撤销“不感兴趣”：恢复当前页对应卡片，并让后续推荐会话重新考虑它。 */
  fun undoDismissRecommendation(repoId: Long) {
    if (repoId <= 0L) return
    viewModelScope.launch {
      when (val result = safeCall { repository.restoreRecommendation(repoId) }) {
        is AppResult.Success -> {
          dismissedRecommendationIds.update { it - repoId }
          _state.update { it.copy(recommendationNotice = null) }
        }
        is AppResult.Failure ->
          _state.update { it.copy(recommendationNotice = RecommendationNotice.ActionFailed) }
      }
    }
  }

  /** UI 展示完“不感兴趣”的结果提示后调用。 */
  fun consumeRecommendationNotice() {
    _state.update { it.copy(recommendationNotice = null) }
  }

  /** UI 展示完书签失败 / 刷新成功提示后调用。 */
  fun consumeNotice() {
    _state.update { it.copy(bookmarkFailed = false, refreshSucceeded = false) }
  }

  private fun refresh(force: Boolean, notifySuccess: Boolean = false, nextBatch: Boolean = false) {
    val category = _state.value.category
    val query =
      if (nextBatch) {
        FeedQueries.discoverNextBatchQuery(category)
      } else {
        FeedQueries.discoverQuery(category)
      }
    val sort = FeedQueries.discoverSort(category)
    refreshJob?.cancel()
    loadMoreJob?.cancel()
    // 首次进入 / 空态重试时还没有第 1 页订阅，先补上；已有订阅时保留，避免刷新期间列表消失或重建。
    if (pageJobs.isEmpty()) {
      resetPageSubscriptions(category, 1)
    } else if (pageJobs[1] == null) {
      startPageCollector(category, 1, pagesGeneration)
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
      when (val result = safeCall { repository.refreshFeed(query, sort, page = 1, force = force) }) {
        is AppResult.Success -> {
          if (_state.value.category != category) return@launch
          // 刷新成功 = 整个主页回到只有第 1 页（24 条）：取消全部旧订阅、递增 generation 使迟到回调失效，
          // 再只订阅第 1 页，保证旧的第 2..N 页不会混回列表。
          resetPageSubscriptions(category, 1)
          _state.update {
            it.copy(
              isInitialLoading = false,
              isRefreshing = false,
              refreshInFlight = false,
              stale = false,
              offline = false,
              refreshError = null,
              error = null,
              hasMore = result.value.hasMore,
              scrollToTopTick = it.scrollToTopTick + 1,
              // 仅用户主动下拉刷新才提示；自动刷新与错误态重试不打扰用户。
              refreshSucceeded = notifySuccess,
            )
          }
          renderCardsIfReady()
        }
        is AppResult.Failure -> {
          if (_state.value.category != category) return@launch
          _state.update { current ->
            val hasCache = current.cards.isNotEmpty() || pageCards[1]?.isNotEmpty() == true
            current.copy(
              isInitialLoading = false,
              isRefreshing = false,
              refreshInFlight = false,
              // 有缓存时保留内容，用带具体原因的 Stale/Offline 横幅；空缓存才进入致命错误态。
              stale = hasCache,
              offline = hasCache && result.error is AppError.Offline,
              refreshError = if (hasCache) result.error else null,
              error = if (hasCache) null else result.error,
              hasMore = if (hasCache) current.hasMore else false,
              refreshSucceeded = false,
            )
          }
          renderCardsIfReady()
        }
      }
    }
  }

  /**
   * 开始订阅当前 tab 的 1..pages；切 tab / 刷新时递增 generation，旧页收集器的迟到发射会被丢弃。
   * 任何一页都还没发射时不会用不完整的页集合去替换界面，避免追加时短暂少页。
   */
  private fun resetPageSubscriptions(
    category: DiscoverCategory,
    pages: Int,
    retainedPages: Map<Int, List<RepoCard>> = emptyMap(),
  ) {
    pagesGeneration += 1
    val generation = pagesGeneration
    pageJobs.values.forEach { it.cancel() }
    pageJobs.clear()
    pageCards.clear()
    pageCards.putAll(retainedPages)
    loadedPages = pages.coerceAtLeast(0)
    for (page in 1..loadedPages) startPageCollector(category, page, generation)
  }

  private fun startPageCollector(category: DiscoverCategory, page: Int, generation: Int) {
    if (pageJobs.containsKey(page)) return
    val query = FeedQueries.discoverQuery(category)
    val sort = FeedQueries.discoverSort(category)
    pageJobs[page] =
      viewModelScope.launch {
        repository.observeFeed(query, sort, page).collect { cards ->
          if (generation != pagesGeneration || _state.value.category != category) return@collect
          // Room 可淘汰旧磁盘页。已经展示的页保留在本次浏览中，刷新时重新建立页集合。
          if (cards.isEmpty() && pageCards[page]?.isNotEmpty() == true) return@collect
          pageCards[page] = cards
          renderCardsIfReady()
        }
      }
  }

  /**
   * 等 1..loadedPages 都有数据后才合并，追加新页时不会短暂只剩前几页；刷新进行中且有多页时先不替换界面，
   * 等刷新成功裁回第 1 页或失败保留旧列表后再统一渲染。
   */
  private fun renderCardsIfReady() {
    if (_state.value.refreshInFlight) return
    val pages = loadedPages
    if (pages <= 0) return
    for (page in 1..pages) {
      if (!pageCards.containsKey(page)) return
    }
    val dismissed = dismissedRecommendationIds.value
    val cards =
      (1..pages)
        .asSequence()
        .flatMap { page -> pageCards[page].orEmpty().asSequence() }
        .distinctBy { it.repo.id }
        .filterNot { it.repo.id in dismissed }
        .toList()
    if (cards != _state.value.cards) {
      _state.update { it.copy(cards = cards) }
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
