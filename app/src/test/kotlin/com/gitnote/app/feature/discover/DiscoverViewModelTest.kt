package com.gitnote.app.feature.discover

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.model.PageResult
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.domain.repository.GitNoteRepository
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
  private val dispatcher: TestDispatcher = UnconfinedTestDispatcher(),
) : TestWatcher() {
  override fun starting(description: Description) {
    Dispatchers.setMain(dispatcher)
  }

  override fun finished(description: Description) {
    Dispatchers.resetMain()
  }
}

private data class RefreshCall(
  val query: String,
  val sort: SearchSort,
  val page: Int,
  val force: Boolean,
)

/**
 * 发现页测试用仓库：页面数据由测试手动写入 [MutableStateFlow]，刷新与收藏调用可观察、可门控。
 */
private class TestRepository : FakeGitNoteRepository() {
  private val pages = mutableMapOf<Pair<String, Int>, MutableStateFlow<List<RepoCard>>>()
  val refreshCalls = mutableListOf<RefreshCall>()
  val savedCalls = mutableListOf<Pair<Long, Boolean>>()
  var refreshHandler: suspend (String, SearchSort, Int, Boolean) -> AppResult<PageResult> =
    { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
  var setSavedHandler: suspend (Long, Boolean) -> AppResult<Unit> = { _, _ -> AppResult.Success(Unit) }
  private val hiddenIds = MutableStateFlow<Set<Long>>(emptySet())
  val dismissCalls = mutableListOf<Long>()
  val restoreCalls = mutableListOf<Long>()
  var dismissHandler: suspend (Long) -> AppResult<Unit> = { AppResult.Success(Unit) }
  var restoreHandler: suspend (Long) -> AppResult<Unit> = { AppResult.Success(Unit) }
  var activeRefreshes: Int = 0
    private set
  var maxConcurrentRefreshes: Int = 0
    private set

  val homeChannelsFlow = MutableStateFlow(FeedQueries.DEFAULT_HOME_CHANNELS)
  val preferencesFlow = MutableStateFlow<List<DiscoverCategory>>(emptyList())
  /** 每次订阅页面流都记录；用于确认加载更多只订阅新页，而不是重新订阅 1..N 页。 */
  val observeCalls = mutableListOf<Pair<String, Int>>()

  override fun observeFeed(query: String, sort: SearchSort, page: Int): Flow<List<RepoCard>> {
    observeCalls += query to page
    return pageFlow(query, page)
  }

  override fun observeHiddenRepoIds(): Flow<Set<Long>> = hiddenIds

  override fun observeHomeChannels(): Flow<List<DiscoverCategory>> = homeChannelsFlow

  override suspend fun setHomeChannels(channels: List<DiscoverCategory>): AppResult<Unit> {
    homeChannelsFlow.value = channels
    return AppResult.Success(Unit)
  }

  override fun observeSelectedInterests(): Flow<List<DiscoverCategory>> = preferencesFlow

  override suspend fun setSelectedInterests(categories: List<DiscoverCategory>): AppResult<Unit> {
    preferencesFlow.value = categories
    return AppResult.Success(Unit)
  }

  fun pageFlow(query: String, page: Int): MutableStateFlow<List<RepoCard>> =
    pages.getOrPut(query to page) { MutableStateFlow(emptyList()) }

  override suspend fun refreshFeed(
    query: String,
    sort: SearchSort,
    page: Int,
    force: Boolean,
  ): AppResult<PageResult> {
    refreshCalls += RefreshCall(query, sort, page, force)
    activeRefreshes++
    maxConcurrentRefreshes = maxOf(maxConcurrentRefreshes, activeRefreshes)
    return try {
      refreshHandler(query, sort, page, force)
    } finally {
      activeRefreshes--
    }
  }

  override suspend fun setSaved(repoId: Long, saved: Boolean): AppResult<Unit> {
    savedCalls += repoId to saved
    return setSavedHandler(repoId, saved)
  }

  override suspend fun setHidden(repoId: Long, hidden: Boolean): AppResult<Unit> {
    val result = if (hidden) {
      dismissCalls += repoId
      dismissHandler(repoId)
    } else {
      restoreCalls += repoId
      restoreHandler(repoId)
    }
    if (result is AppResult.Success) {
      hiddenIds.value = if (hidden) hiddenIds.value + repoId else hiddenIds.value - repoId
    }
    return result
  }

}

private fun repoCard(id: Long, saved: Boolean = false, owner: String = "owner$id"): RepoCard =
  RepoCard(
    repo =
      Repository(
        id = id,
        fullName = "$owner/repo$id",
        ownerLogin = owner,
        name = "repo$id",
        description = "description $id",
        language = "Kotlin",
        stars = 1000L + id,
        forks = 10L,
        topics = emptyList(),
        defaultBranch = "main",
        htmlUrl = "https://github.com/$owner/repo$id",
        licenseSpdx = null,
        isArchived = false,
        coverUrl = null,
        pushedAt = null,
        createdAt = null,
        updatedAt = null,
        fetchedAt = 0L,
      ),
    saved = saved,
  )

private val FOR_YOU_QUERY = FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU)
private val DESIGN_QUERY = FeedQueries.discoverQuery(DiscoverCategory.DESIGN)

class DiscoverViewModelTest {

  @get:Rule
  val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun builtInCategories_mapToDistinctQueriesAndBestMatchSort() {
    val queries = DiscoverCategory.entries.map { FeedQueries.discoverQuery(it) }
    assertEquals(DiscoverCategory.entries.size, queries.toSet().size)
    assertTrue(queries.all { it.isNotBlank() })
    DiscoverCategory.entries.forEach { category ->
      assertEquals(SearchSort.BEST_MATCH, FeedQueries.discoverSort(category))
    }
  }

  @Test
  fun initialLoad_requestsForYouFirstPageWithBestMatch_andRendersObservedCards() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)

    val viewModel = DiscoverViewModel(repo)

    assertEquals(1, repo.refreshCalls.size)
    val call = repo.refreshCalls.single()
    assertEquals(FOR_YOU_QUERY, call.query)
    assertEquals(SearchSort.BEST_MATCH, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    assertEquals(DiscoverCategory.FOR_YOU, viewModel.state.value.category)
    assertTrue(viewModel.state.value.cards.isEmpty())
    assertFalse(viewModel.state.value.isInitialLoading)
    assertFalse(viewModel.state.value.isRefreshing)
    assertTrue(viewModel.state.value.hasMore)

    pageOne.value = (1L..24L).map { repoCard(it) }

    val state = viewModel.state.value
    assertEquals(24, state.cards.size)
    assertEquals((1L..24L).toList(), state.cards.map { it.repo.id })
    assertFalse(state.showSkeleton)
    assertFalse(state.endReached)
  }

  @Test
  fun initialLoad_whileRefreshPending_showsSkeletonUntilResultArrives() = runTest {
    val repo = TestRepository()
    val gate = CompletableDeferred<AppResult<PageResult>>()
    repo.refreshHandler = { _, _, _, _ -> gate.await() }

    val viewModel = DiscoverViewModel(repo)

    assertTrue(viewModel.state.value.showSkeleton)
    assertTrue(viewModel.state.value.isInitialLoading)
    assertFalse(viewModel.state.value.isRefreshing)
    assertTrue(viewModel.state.value.cards.isEmpty())

    gate.complete(AppResult.Success(PageResult(page = 1, hasMore = true)))

    assertFalse(viewModel.state.value.showSkeleton)
    assertFalse(viewModel.state.value.isInitialLoading)
  }

  @Test
  fun selectCategory_resetsCardsAndRequestsNewQueryFirstPage_repeatedTapIsIgnored() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val forYouPage = repo.pageFlow(FOR_YOU_QUERY, 1)
    val designPage = repo.pageFlow(DESIGN_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    forYouPage.value = listOf(repoCard(1), repoCard(2))
    assertEquals(listOf(1L, 2L), viewModel.state.value.cards.map { it.repo.id })

    viewModel.selectCategory(DiscoverCategory.DESIGN)

    assertEquals(DiscoverCategory.DESIGN, viewModel.state.value.category)
    assertTrue(viewModel.state.value.cards.isEmpty())
    val call = repo.refreshCalls.last()
    assertEquals(DESIGN_QUERY, call.query)
    assertEquals(SearchSort.BEST_MATCH, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    assertEquals(2, repo.refreshCalls.size)

    designPage.value = listOf(repoCard(100), repoCard(101))
    assertEquals(listOf(100L, 101L), viewModel.state.value.cards.map { it.repo.id })

    // 旧分类后续发射不得覆盖当前分类的列表。
    forYouPage.value = listOf(repoCard(1), repoCard(2), repoCard(3))
    assertEquals(listOf(100L, 101L), viewModel.state.value.cards.map { it.repo.id })

    // 重复点击当前分类不触发新的刷新。
    viewModel.selectCategory(DiscoverCategory.DESIGN)
    assertEquals(2, repo.refreshCalls.size)
    assertEquals(listOf(100L, 101L), viewModel.state.value.cards.map { it.repo.id })
  }

  @Test
  fun loadMore_requestsNextPage_combinesPagesInOrder_andDeduplicatesById() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val pageTwo = repo.pageFlow(FOR_YOU_QUERY, 2)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = (1L..24L).map { repoCard(it) }

    viewModel.loadMore()

    assertEquals(2, repo.refreshCalls.size)
    val call = repo.refreshCalls.last()
    assertEquals(FOR_YOU_QUERY, call.query)
    assertEquals(2, call.page)
    assertFalse(call.force)

    pageTwo.value = (25L..48L).map { repoCard(it) } + repoCard(24)

    val state = viewModel.state.value
    assertEquals(48, state.cards.size)
    assertEquals((1L..48L).toList(), state.cards.map { it.repo.id })
    assertFalse(state.isLoadingMore)
    assertTrue(state.hasMore)
    assertNull(state.loadMoreError)
  }

  @Test
  fun loadMore_neverEmitsEmptyCardsWhileResubscribingPages() = runTest {
    val repo = TestRepository()
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    var stagedPageTwo: List<RepoCard>? = null
    repo.refreshHandler = { _, _, page, _ ->
      if (page == 1) {
        AppResult.Success(PageResult(page = 1, hasMore = true))
      } else {
        val cards = (25L..48L).map { repoCard(it) }
        stagedPageTwo = cards
        repo.pageFlow(FOR_YOU_QUERY, 2).value = cards
        AppResult.Success(PageResult(page = 2, hasMore = true))
      }
    }
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = (1L..24L).map { repoCard(it) }

    val observedSizes = mutableListOf<Int>()
    val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      viewModel.state.collect { observedSizes += it.cards.size }
    }
    observedSizes.clear()
    assertNull(stagedPageTwo)

    viewModel.loadMore()
    runCurrent()

    assertEquals(24, stagedPageTwo?.size)
    // 旧实现用 onStart 在重新订阅时先发空列表，会让 cards 瞬间归零、列表重建并跳回顶部。
    assertFalse(observedSizes.contains(0))
    assertEquals(48, viewModel.state.value.cards.size)
    collector.cancel()
  }

  @Test
  fun loadMore_onlySubscribesNewPage_andKeepsEarlierPageSubscriptionLive() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val firstPage = repo.pageFlow(FOR_YOU_QUERY, 1)
    val secondPage = repo.pageFlow(FOR_YOU_QUERY, 2)
    val viewModel = DiscoverViewModel(repo)
    firstPage.value = (1L..24L).map { repoCard(it) }
    runCurrent()
    repo.observeCalls.clear()

    viewModel.loadMore()
    runCurrent()
    secondPage.value = (25L..48L).map { repoCard(it) }
    runCurrent()

    assertEquals(48, viewModel.state.value.cards.size)
    // 追加第 2 页只新增第 2 页订阅；第 1 页不重新订阅、不会整体替换列表。
    assertEquals(listOf(FOR_YOU_QUERY to 2), repo.observeCalls)
    assertTrue(repo.observeCalls.none { it.second == 1 })

    // 第 1 页的旧订阅仍然存活：书签/翻译等变化仍能更新前缀，同时保留已追加的第 2 页。
    firstPage.value = (1L..24L).map { repoCard(it, saved = it == 1L) }
    runCurrent()
    assertEquals(48, viewModel.state.value.cards.size)
    assertTrue(viewModel.state.value.cards.first { it.repo.id == 1L }.saved)
    assertTrue(viewModel.state.value.cards.any { it.repo.id == 48L })

    firstPage.value = emptyList()
    runCurrent()
    assertEquals(48, viewModel.state.value.cards.size)
  }

  @Test
  fun loadMore_whenHasMoreFalse_doesNotRequestAnotherPage() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ ->
      AppResult.Success(PageResult(page = page, hasMore = page == 1))
    }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = (1L..24L).map { repoCard(it) }

    viewModel.loadMore()
    repo.pageFlow(FOR_YOU_QUERY, 2).value = (25L..48L).map { repoCard(it) }

    assertEquals(2, repo.refreshCalls.size)
    assertFalse(viewModel.state.value.hasMore)
    assertTrue(viewModel.state.value.endReached)

    viewModel.loadMore()
    assertEquals(2, repo.refreshCalls.size)
  }

  @Test
  fun loadMore_keepsAppendingPast16Pages_untilRepositorySaysNoMore() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = page < 30)) }
    val viewModel = DiscoverViewModel(repo)
    // 旧版的 384 条（16 页）上限已取消：持续加载到接口返回 hasMore=false 才停止。
    repeat(29) { viewModel.loadMore() }

    assertEquals(30, repo.refreshCalls.size)
    assertEquals((1..30).toList(), repo.refreshCalls.map { it.page })
    assertFalse(viewModel.state.value.hasMore)

    repeat(3) { viewModel.loadMore() }
    assertEquals(30, repo.refreshCalls.size)

    // 下拉刷新重新开始累计，再次允许继续加载。
    viewModel.onPullRefresh()
    assertTrue(viewModel.state.value.hasMore)
  }

  @Test
  fun loadMoreFailure_keepsCards_setsRetryableFooterError_andRetryWorks() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ ->
      if (page == 1) {
        AppResult.Success(PageResult(page = 1, hasMore = true))
      } else {
        AppResult.Failure(AppError.Timeout)
      }
    }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = (1L..24L).map { repoCard(it) }

    viewModel.loadMore()

    assertEquals(24, viewModel.state.value.cards.size)
    assertEquals(AppError.Timeout, viewModel.state.value.loadMoreError)
    assertFalse(viewModel.state.value.isLoadingMore)
    assertFalse(viewModel.state.value.stale)

    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    viewModel.retryLoadMore()
    assertEquals(3, repo.refreshCalls.size)
    assertEquals(2, repo.refreshCalls.last().page)
    assertNull(viewModel.state.value.loadMoreError)

    repo.pageFlow(FOR_YOU_QUERY, 2).value = listOf(repoCard(25))
    assertEquals((1L..25L).toList(), viewModel.state.value.cards.map { it.repo.id })
    assertFalse(viewModel.state.value.hasMore)
  }

  @Test
  fun pullRefreshFailure_withCache_keepsCardsAndMarksStaleOffline() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, force ->
      if (force) {
        AppResult.Failure(AppError.Offline)
      } else {
        AppResult.Success(PageResult(page = page, hasMore = true))
      }
    }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = listOf(repoCard(1), repoCard(2))

    viewModel.onPullRefresh()

    val call = repo.refreshCalls.last()
    assertTrue(call.force)
    assertEquals(1, call.page)
    val state = viewModel.state.value
    assertEquals(listOf(1L, 2L), state.cards.map { it.repo.id })
    assertTrue(state.stale)
    assertTrue(state.offline)
    assertNull(state.error)
    assertFalse(state.isRefreshing)
    assertFalse(state.isInitialLoading)

    // 再次刷新成功：清掉 Stale/Offline，并按 hasMore 重置分页。
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    viewModel.retry()
    assertFalse(viewModel.state.value.stale)
    assertFalse(viewModel.state.value.offline)
    assertFalse(viewModel.state.value.hasMore)
  }

  @Test
  fun pullRefreshTimeout_withCache_keepsErrorTypeForBanner() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, force ->
      if (force) {
        AppResult.Failure(AppError.Timeout)
      } else {
        AppResult.Success(PageResult(page = page, hasMore = true))
      }
    }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = listOf(repoCard(1), repoCard(2))

    viewModel.onPullRefresh()

    val state = viewModel.state.value
    assertEquals(AppError.Timeout, state.refreshError)
    assertTrue(state.stale)
    assertFalse(state.offline)
    assertFalse(state.refreshSucceeded)
    assertNull(state.error)
    assertEquals(listOf(1L, 2L), state.cards.map { it.repo.id })
  }

  @Test
  fun pullRefreshSuccess_setsConsumableNotice_andAutoRefreshStaysQuiet() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = listOf(repoCard(1))

    // 初始化/自动刷新成功不弹提示。
    assertFalse(viewModel.state.value.refreshSucceeded)

    viewModel.onPullRefresh()
    assertTrue(viewModel.state.value.refreshSucceeded)
    assertNull(viewModel.state.value.refreshError)

    viewModel.consumeNotice()
    assertFalse(viewModel.state.value.refreshSucceeded)

    // 错误态重试成功不额外弹提示：内容恢复本身已是反馈。
    viewModel.retry()
    assertFalse(viewModel.state.value.refreshSucceeded)
  }

  @Test
  fun pullRefresh_requestsNextBatchScopeFirstPage_andNotifiesOnSuccess() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = listOf(repoCard(1), repoCard(2))
    val before = repo.refreshCalls.size

    viewModel.onPullRefresh()

    val call = repo.refreshCalls.last()
    assertEquals(FeedQueries.discoverNextBatchQuery(DiscoverCategory.FOR_YOU), call.query)
    assertEquals(SearchSort.BEST_MATCH, call.sort)
    assertEquals(1, call.page)
    assertTrue(call.force)
    assertEquals(before + 1, repo.refreshCalls.size)
    assertTrue(viewModel.state.value.refreshSucceeded)
    assertNull(viewModel.state.value.refreshError)

    pageOne.value = listOf(repoCard(3), repoCard(4))
    assertEquals(listOf(3L, 4L), viewModel.state.value.cards.map { it.repo.id })
  }

  @Test
  fun dismissRecommendation_filtersCard_keepsFlowFiltered_andUndoRestoresPosition() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = listOf(repoCard(1), repoCard(2), repoCard(3))

    viewModel.dismissRecommendation(2L)

    assertEquals(listOf(2L), repo.dismissCalls)
    assertEquals(listOf(1L, 3L), viewModel.state.value.cards.map { it.repo.id })
    val notice = viewModel.state.value.recommendationNotice
    assertTrue(notice is RecommendationNotice.Dismissed)
    assertEquals(2L, (notice as RecommendationNotice.Dismissed).repoId)

    // 底层 Flow 再次发射时，仍不能把刚拒绝的卡片带回当前页。
    pageOne.value = listOf(repoCard(1), repoCard(2), repoCard(3))
    assertEquals(listOf(1L, 3L), viewModel.state.value.cards.map { it.repo.id })

    viewModel.undoDismissRecommendation(2L)

    assertEquals(listOf(2L), repo.restoreCalls)
    assertEquals(listOf(1L, 2L, 3L), viewModel.state.value.cards.map { it.repo.id })
    assertNull(viewModel.state.value.recommendationNotice)
  }

  @Test
  fun dismissRecommendation_failure_keepsCards_andExposesFailureNotice() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    repo.dismissHandler = { AppResult.Failure(AppError.Validation("写入失败")) }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = listOf(repoCard(1), repoCard(2))

    viewModel.dismissRecommendation(1L)

    assertEquals(listOf(1L, 2L), viewModel.state.value.cards.map { it.repo.id })
    assertEquals(RecommendationNotice.ActionFailed, viewModel.state.value.recommendationNotice)
    viewModel.consumeRecommendationNotice()
    assertNull(viewModel.state.value.recommendationNotice)
  }

  @Test
  fun pullRefreshFailure_withoutCache_showsErrorInsteadOfStale() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, _, _ -> AppResult.Failure(AppError.Offline) }
    val viewModel = DiscoverViewModel(repo)

    val state = viewModel.state.value
    assertTrue(state.cards.isEmpty())
    assertEquals(AppError.Offline, state.error)
    assertFalse(state.stale)
    assertFalse(state.offline)
    assertFalse(state.isInitialLoading)
    assertFalse(state.isRefreshing)
    assertFalse(state.hasMore)
    assertFalse(state.showSkeleton)

    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    viewModel.retry()
    assertNull(viewModel.state.value.error)
    assertTrue(viewModel.state.value.hasMore)
    assertTrue(repo.refreshCalls.last().force)
  }

  @Test
  fun refresh_inFlight_runsAtMostOneAtATime_andLoadMoreIsIgnored() = runTest {
    val repo = TestRepository()
    val gate = CompletableDeferred<AppResult<PageResult>>()
    var initialDone = false
    repo.refreshHandler = { _, _, _, _ ->
      if (!initialDone) {
        initialDone = true
        AppResult.Success(PageResult(page = 1, hasMore = true))
      } else {
        gate.await()
      }
    }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = (1L..24L).map { repoCard(it) }

    viewModel.onPullRefresh()
    assertTrue(viewModel.state.value.isRefreshing)
    val callsAfterFirstPull = repo.refreshCalls.size

    // 刷新进行中：加载更多被忽略，不会发出第 2 页请求。
    viewModel.loadMore()
    assertEquals(callsAfterFirstPull, repo.refreshCalls.size)
    assertFalse(viewModel.state.value.isLoadingMore)

    // 再次下拉：取消旧请求后发起新请求，并发数仍不超过 1。
    viewModel.onPullRefresh()
    assertEquals(1, repo.maxConcurrentRefreshes)

    gate.complete(AppResult.Success(PageResult(page = 1, hasMore = true)))

    assertFalse(viewModel.state.value.isRefreshing)
    assertEquals(1, repo.maxConcurrentRefreshes)
    assertTrue(repo.refreshCalls.all { it.page == 1 })
    assertEquals(3, repo.refreshCalls.size)
    assertTrue(repo.refreshCalls.count { it.force } == 2)
  }

  @Test
  fun toggleSaved_callsRepositoryWithOppositeValue_andFailureRaisesConsumableNotice() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val pageOne = repo.pageFlow(FOR_YOU_QUERY, 1)
    val viewModel = DiscoverViewModel(repo)
    pageOne.value = listOf(repoCard(1, saved = false), repoCard(2, saved = true))

    viewModel.toggleSaved(1L)
    viewModel.toggleSaved(2L)

    assertEquals(listOf(1L to true, 2L to false), repo.savedCalls)
    assertFalse(viewModel.state.value.bookmarkFailed)

    repo.setSavedHandler = { _, _ -> AppResult.Failure(AppError.Unknown(RuntimeException("disk"))) }
    viewModel.toggleSaved(1L)
    assertTrue(viewModel.state.value.bookmarkFailed)

    viewModel.consumeNotice()
    assertFalse(viewModel.state.value.bookmarkFailed)

    // 不存在的 repoId 不触发写入。
    val callsBefore = repo.savedCalls.size
    viewModel.toggleSaved(999L)
    assertEquals(callsBefore, repo.savedCalls.size)
  }


  @Test
  fun setInterests_updatesSelectionAndRebuildsForYouImmediately() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = DiscoverViewModel(repo)
    assertEquals(emptyList<DiscoverCategory>(), viewModel.state.value.selectedInterests)
    val callsBefore = repo.refreshCalls.size

    viewModel.setInterests(listOf(DiscoverCategory.FOR_YOU, DiscoverCategory.AI_TOOLS, DiscoverCategory.DESIGN))

    // 喜好是有序数组：输入顺序保留，只过滤“推荐”并限制数量。
    assertEquals(
      listOf(DiscoverCategory.AI_TOOLS, DiscoverCategory.DESIGN),
      viewModel.state.value.selectedInterests,
    )
    assertEquals(callsBefore + 1, repo.refreshCalls.size)
    val call = repo.refreshCalls.last()
    assertEquals(FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU), call.query)
    assertEquals(1, call.page)
    assertTrue(call.force)
  }

  @Test
  fun setInterests_onCategoryTab_rebuildsForYouWhenReturning() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = DiscoverViewModel(repo)
    viewModel.selectCategory(DiscoverCategory.AI_TOOLS)
    val callsBefore = repo.refreshCalls.size

    viewModel.setInterests(listOf(DiscoverCategory.DESIGN))

    // 正在浏览分类 tab：不打断当前页面，也不为“推荐”发请求。
    assertEquals(callsBefore, repo.refreshCalls.size)
    assertEquals(listOf(DiscoverCategory.DESIGN), viewModel.state.value.selectedInterests)

    viewModel.selectCategory(DiscoverCategory.FOR_YOU)

    val call = repo.refreshCalls.last()
    assertEquals(FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU), call.query)
    assertTrue("兴趣范围已变化，回到推荐必须强制重建而不是复用旧缓存页", call.force)
  }


  @Test
  fun homeChannels_editOnlyChangesTabs_andSwitchesToForYouWhenCurrentChannelRemoved() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = DiscoverViewModel(repo)
    // “推荐”需要有已展示内容才构成可恢复的内存快照；空列表的 tab 回来时会重新加载。
    repo.pageFlow(FOR_YOU_QUERY, 1).value = (1L..24L).map { repoCard(it) }
    runCurrent()
    assertEquals(FeedQueries.DEFAULT_HOME_CHANNELS, viewModel.state.value.homeChannels)

    val callsBeforeEdit = repo.refreshCalls.size
    val allChannels = listOf(
      DiscoverCategory.DESIGN,
      DiscoverCategory.AI_TOOLS,
      DiscoverCategory.FUN,
      DiscoverCategory.PRODUCTIVITY,
      DiscoverCategory.DEVELOPMENT,
      DiscoverCategory.LIFESTYLE,
    )
    viewModel.setHomeChannels(allChannels)

    assertEquals(allChannels, viewModel.state.value.homeChannels)
    // 频道数组和喜好数组互不影响；在“推荐”页编辑频道也不会触发推荐重新取数。
    assertEquals(emptyList<DiscoverCategory>(), viewModel.state.value.selectedInterests)
    assertEquals(callsBeforeEdit, repo.refreshCalls.size)

    viewModel.selectCategory(DiscoverCategory.DESIGN)
    val callsAfterSelect = repo.refreshCalls.size
    viewModel.setHomeChannels(listOf(DiscoverCategory.AI_TOOLS))

    // 当前正在看的频道被移除 → 回到“推荐”。“推荐”已有内存快照，直接恢复，
    // 不会重新取数（队列和已展示内容保留）。
    assertEquals(DiscoverCategory.FOR_YOU, viewModel.state.value.category)
    assertEquals(listOf(DiscoverCategory.AI_TOOLS), viewModel.state.value.homeChannels)
    assertEquals(callsAfterSelect, repo.refreshCalls.size)
    assertEquals(FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU), repo.refreshCalls[0].query)
  }

  @Test
  fun tabSwitch_preservesLoadedPagesAndQueue_withoutRefetching() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = DiscoverViewModel(repo)
    val firstPage = repo.pageFlow(FOR_YOU_QUERY, 1)
    val secondPage = repo.pageFlow(FOR_YOU_QUERY, 2)
    firstPage.value = (1L..24L).map { repoCard(it) }
    runCurrent()

    viewModel.loadMore()
    secondPage.value = (25L..48L).map { repoCard(it) }
    runCurrent()
    assertEquals(2, repo.refreshCalls.size)
    assertEquals(48, viewModel.state.value.cards.size)

    // 切到没访问过的频道（首次需要加载），再切回推荐：恢复 2 页/48 条，不再请求。
    viewModel.selectCategory(DiscoverCategory.AI_TOOLS)
    val callsAfterOtherTab = repo.refreshCalls.size
    viewModel.selectCategory(DiscoverCategory.FOR_YOU)
    assertEquals(callsAfterOtherTab, repo.refreshCalls.size)
    assertEquals(48, viewModel.state.value.cards.size)
    assertTrue(viewModel.state.value.cards.any { it.repo.id == 48L })

    // 回到推荐后继续加载的是第 3 页（一页一页追加），不是重新开始，也不是切换时清空队列。
    viewModel.loadMore()
    assertEquals(callsAfterOtherTab + 1, repo.refreshCalls.size)
    assertEquals(3, repo.refreshCalls.last().page)
    assertEquals(FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU), repo.refreshCalls.last().query)
  }

  @Test
  fun preferenceChangeFromSettings_rebuildsForYou_whenReturningFromCategory() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = DiscoverViewModel(repo)

    // 模拟在设置页把喜好改成“设计”：当前在“推荐”，应立即按新范围重建第 1 页。
    repo.preferencesFlow.value = listOf(DiscoverCategory.DESIGN)
    assertEquals(listOf(DiscoverCategory.DESIGN), viewModel.state.value.selectedInterests)
    assertEquals(FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU), repo.refreshCalls.last().query)
    assertTrue(repo.refreshCalls.last().force)

    // 在分类 tab 上修改喜好不打断当前页面；回到“推荐”时强制重建。
    viewModel.selectCategory(DiscoverCategory.AI_TOOLS)
    val callsBefore = repo.refreshCalls.size
    repo.preferencesFlow.value = listOf(DiscoverCategory.AI_TOOLS, DiscoverCategory.DESIGN)
    assertEquals(callsBefore, repo.refreshCalls.size)
    viewModel.selectCategory(DiscoverCategory.FOR_YOU)
    assertTrue(repo.refreshCalls.last().force)
    assertEquals(FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU), repo.refreshCalls.last().query)
    // 喜好变化不会改主页频道数组。
    assertEquals(FeedQueries.DEFAULT_HOME_CHANNELS, viewModel.state.value.homeChannels)
  }


  @Test
  fun pullRefresh_resetsAccumulatedPagesToSinglePageOf24_andRequestsScrollToTop() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = DiscoverViewModel(repo)
    val firstPage = repo.pageFlow(FOR_YOU_QUERY, 1)
    val secondPage = repo.pageFlow(FOR_YOU_QUERY, 2)
    firstPage.value = (1L..24L).map { repoCard(it) }
    runCurrent()
    viewModel.loadMore()
    secondPage.value = (25L..48L).map { repoCard(it) }
    runCurrent()
    assertEquals(48, viewModel.state.value.cards.size)
    val tickBefore = viewModel.state.value.scrollToTopTick

    // 刷新后整个主页只保留新的一页 24 条，不能残留第 2 页的 24 条。
    firstPage.value = (101L..124L).map { repoCard(it) }
    viewModel.onPullRefresh()
    runCurrent()
    assertEquals(24, viewModel.state.value.cards.size)
    assertTrue(viewModel.state.value.cards.all { it.repo.id in 101L..124L })
    assertTrue(viewModel.state.value.scrollToTopTick > tickBefore)
    assertTrue(viewModel.state.value.hasMore)

    // 第 2 页的旧订阅已取消，旧数据不能再混回刷新后的 24 条列表。
    secondPage.value = (25L..48L).map { repoCard(it) }
    runCurrent()
    assertEquals(24, viewModel.state.value.cards.size)
    assertTrue(viewModel.state.value.cards.all { it.repo.id in 101L..124L })
  }
}
