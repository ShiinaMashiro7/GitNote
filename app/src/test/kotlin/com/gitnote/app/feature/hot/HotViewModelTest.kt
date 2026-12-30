package com.gitnote.app.feature.hot

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.common.HotSource
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.PageResult
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.testing.FakeGitNoteRepository
import java.time.Instant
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

private class FakeTimeProvider(var now: Long) : TimeProvider {
  override fun now(): Long = now
}

private data class RefreshCall(
  val query: String,
  val sort: SearchSort,
  val page: Int,
  val force: Boolean,
)

private data class TrendingCall(
  val period: HotPeriod,
  val force: Boolean,
)

private class TestRepository : FakeGitNoteRepository() {
  private val pages = mutableMapOf<Pair<String, Int>, MutableStateFlow<List<RepoCard>>>()
  private val trendingPages = mutableMapOf<HotPeriod, MutableStateFlow<List<RepoCard>>>()
  val refreshCalls = mutableListOf<RefreshCall>()
  val trendingCalls = mutableListOf<TrendingCall>()
  val savedCalls = mutableListOf<Pair<Long, Boolean>>()
  var refreshHandler: suspend (String, SearchSort, Int, Boolean) -> AppResult<PageResult> =
    { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
  var trendingHandler: suspend (HotPeriod, Boolean) -> AppResult<PageResult> =
    { _, _ -> AppResult.Success(PageResult(page = 1, hasMore = false)) }
  var setSavedHandler: suspend (Long, Boolean) -> AppResult<Unit> = { _, _ -> AppResult.Success(Unit) }
  var activeRefreshes: Int = 0
    private set
  var maxConcurrentRefreshes: Int = 0
    private set

  override fun observeFeed(query: String, sort: SearchSort, page: Int): Flow<List<RepoCard>> =
    pageFlow(query, page)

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

  override fun observeTrending(period: HotPeriod): Flow<List<RepoCard>> = trendingFlow(period)

  fun trendingFlow(period: HotPeriod): MutableStateFlow<List<RepoCard>> =
    trendingPages.getOrPut(period) { MutableStateFlow(emptyList()) }

  override suspend fun refreshTrending(period: HotPeriod, force: Boolean): AppResult<PageResult> {
    trendingCalls += TrendingCall(period, force)
    activeRefreshes++
    maxConcurrentRefreshes = maxOf(maxConcurrentRefreshes, activeRefreshes)
    return try {
      trendingHandler(period, force)
    } finally {
      activeRefreshes--
    }
  }

  override suspend fun setSaved(repoId: Long, saved: Boolean): AppResult<Unit> {
    savedCalls += repoId to saved
    return setSavedHandler(repoId, saved)
  }
}

private fun repoCard(id: Long, saved: Boolean = false): RepoCard =
  RepoCard(
    repo =
      Repository(
        id = id,
        fullName = "owner$id/repo$id",
        ownerLogin = "owner$id",
        name = "repo$id",
        description = null,
        language = "Kotlin",
        stars = 5000L - id,
        forks = 10L,
        topics = emptyList(),
        defaultBranch = "main",
        htmlUrl = "https://github.com/owner$id/repo$id",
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

private val FIXED_NOW: Long = Instant.parse("2026-01-15T12:00:00Z").toEpochMilli()
private val LATER_NOW: Long = Instant.parse("2026-01-16T12:00:00Z").toEpochMilli()

private fun todayQuery(now: Long = FIXED_NOW): String = FeedQueries.hotQuery(HotPeriod.TODAY, now)

class HotViewModelTest {

  @get:Rule
  val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun hotRankText_padsToTwoDigitsForRowMajorRanking() {
    assertEquals("01", hotRankText(1))
    assertEquals("02", hotRankText(2))
    assertEquals("09", hotRankText(9))
    assertEquals("10", hotRankText(10))
    assertEquals("42", hotRankText(42))
    assertEquals("100", hotRankText(100))
    // 非法位置按第 1 名处理，避免展示 "00"。
    assertEquals("01", hotRankText(0))
    assertEquals("01", hotRankText(-3))
  }

  @Test
  fun hotQueries_fourPeriods_areDistinctAndAllUseStarsSort() {
    val queries = HotPeriod.entries.map { FeedQueries.hotQuery(it, FIXED_NOW) }
    assertEquals(4, HotPeriod.entries.size)
    assertEquals(4, queries.toSet().size)
    assertTrue(queries.all { it.contains("archived:false") })
    val expectedThresholds =
      mapOf(
        HotPeriod.TODAY to "stars:>5",
        HotPeriod.WEEK to "stars:>20",
        HotPeriod.MONTH to "stars:>100",
        HotPeriod.ALL to "stars:>1000",
      )
    HotPeriod.entries.forEach { period ->
      val query = FeedQueries.hotQuery(period, FIXED_NOW)
      assertTrue(query.contains(expectedThresholds.getValue(period) + " "))
      assertTrue(query.endsWith("archived:false"))
      assertEquals(SearchSort.STARS, FeedQueries.hotSort(period))
    }
    // 今日/本周/本月按创建时间窗口过滤；总共榜没有 created: 下限。
    assertTrue(FeedQueries.hotQuery(HotPeriod.TODAY, FIXED_NOW).startsWith("created:>=2026-01-15 "))
    assertTrue(FeedQueries.hotQuery(HotPeriod.WEEK, FIXED_NOW).startsWith("created:>=2026-01-09 "))
    assertTrue(FeedQueries.hotQuery(HotPeriod.MONTH, FIXED_NOW).startsWith("created:>=2025-12-17 "))
    assertFalse(FeedQueries.hotQuery(HotPeriod.ALL, FIXED_NOW).contains("created:"))
    // Trending 复用搜索缓存的内部查询文本只有每日/每周/每月，没有总共。
    assertEquals("gitnote:trending:daily", FeedQueries.trendingQueryText(HotPeriod.TODAY))
    assertEquals("gitnote:trending:weekly", FeedQueries.trendingQueryText(HotPeriod.WEEK))
    assertEquals("gitnote:trending:monthly", FeedQueries.trendingQueryText(HotPeriod.MONTH))
    assertNull(FeedQueries.trendingQueryText(HotPeriod.ALL))
  }

  @Test
  fun initialLoad_defaultsToGitHubTrendingToday_withoutPagingOrSearchRequests() = runTest {
    val repo = TestRepository()
    val time = FakeTimeProvider(FIXED_NOW)
    val viewModel = HotViewModel(repo, time)

    assertEquals(listOf(TrendingCall(HotPeriod.TODAY, force = false)), repo.trendingCalls)
    assertTrue(repo.refreshCalls.isEmpty())
    assertEquals(HotSource.TRENDING, viewModel.state.value.source)
    assertEquals(HotPeriod.TODAY, viewModel.state.value.period)
    assertFalse(viewModel.state.value.isInitialLoading)
    assertFalse(viewModel.state.value.hasMore)
    assertNull(viewModel.state.value.error)

    repo.trendingFlow(HotPeriod.TODAY).value = (1L..10L).map { repoCard(it) }

    assertEquals(10, viewModel.state.value.cards.size)
    // 没有分页且已有内容：endReached 为 true，页脚展示“已经到底了”，不会再触发加载更多。
    assertTrue(viewModel.state.value.endReached)

    // Trending 没有分页：触底不会发 Search 请求，也不会请求第 2 页。
    viewModel.loadMore()
    assertTrue(repo.refreshCalls.isEmpty())
    assertEquals(1, repo.trendingCalls.size)
  }

  @Test
  fun selectPeriod_onTrending_requestsNewPeriod_andDropsOldCards() = runTest {
    val repo = TestRepository()
    val time = FakeTimeProvider(FIXED_NOW)
    val viewModel = HotViewModel(repo, time)
    repo.trendingFlow(HotPeriod.TODAY).value = listOf(repoCard(1))

    time.now = LATER_NOW
    viewModel.selectPeriod(HotPeriod.WEEK)

    assertEquals(TrendingCall(HotPeriod.WEEK, force = false), repo.trendingCalls.last())
    assertTrue(repo.trendingCalls.none { it.period == HotPeriod.ALL })
    assertEquals(HotPeriod.WEEK, viewModel.state.value.period)
    assertEquals(HotSource.TRENDING, viewModel.state.value.source)
    assertTrue(viewModel.state.value.cards.isEmpty())

    val weekPage = repo.trendingFlow(HotPeriod.WEEK)
    weekPage.value = listOf(repoCard(200), repoCard(201))
    assertEquals(listOf(200L, 201L), viewModel.state.value.cards.map { it.repo.id })

    // 旧时间榜后续发射不得覆盖当前榜单。
    repo.trendingFlow(HotPeriod.TODAY).value = listOf(repoCard(1), repoCard(2))
    assertEquals(listOf(200L, 201L), viewModel.state.value.cards.map { it.repo.id })

    // 重复点击当前时间范围不触发刷新。
    val callsBefore = repo.trendingCalls.size
    viewModel.selectPeriod(HotPeriod.WEEK)
    assertEquals(callsBefore, repo.trendingCalls.size)
  }

  @Test
  fun trendingAll_hasNoBoard_doesNotRequest_andShowsExplanationState() = runTest {
    val repo = TestRepository()
    val time = FakeTimeProvider(FIXED_NOW)
    val viewModel = HotViewModel(repo, time)
    repo.trendingFlow(HotPeriod.TODAY).value = listOf(repoCard(1))

    viewModel.selectPeriod(HotPeriod.ALL)

    assertEquals(1, repo.trendingCalls.size)
    assertTrue(repo.refreshCalls.isEmpty())
    val state = viewModel.state.value
    assertEquals(HotSource.TRENDING, state.source)
    assertEquals(HotPeriod.ALL, state.period)
    assertTrue(state.cards.isEmpty())
    assertFalse(state.isInitialLoading)
    assertFalse(state.refreshInFlight)
    assertFalse(state.hasMore)
    assertNull(state.error)

    viewModel.loadMore()
    viewModel.onPullRefresh()
    assertEquals(1, repo.trendingCalls.size)
    assertTrue(repo.refreshCalls.isEmpty())
    assertFalse(viewModel.state.value.isInitialLoading)

    // 从仓库趋势榜的“总共”切到区间涨星榜：保留总共范围，改走旧版 stars:>1000 查询。
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page, hasMore = true)) }
    viewModel.selectSource(HotSource.SEARCH)
    val call = repo.refreshCalls.single()
    assertEquals(FeedQueries.hotQuery(HotPeriod.ALL, FIXED_NOW), call.query)
    assertEquals(SearchSort.STARS, call.sort)
    assertEquals(HotSource.SEARCH, viewModel.state.value.source)
    assertEquals(HotPeriod.ALL, viewModel.state.value.period)
    assertTrue(viewModel.state.value.hasMore)
    assertNull(viewModel.state.value.error)
  }

  @Test
  fun selectSource_switchesToSearchWithFreshAnchor_andDropsTrendingCards() = runTest {
    val repo = TestRepository()
    val time = FakeTimeProvider(FIXED_NOW)
    val viewModel = HotViewModel(repo, time)
    repo.trendingFlow(HotPeriod.TODAY).value = listOf(repoCard(1))
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page, hasMore = true)) }

    time.now = LATER_NOW
    viewModel.selectSource(HotSource.SEARCH)

    val call = repo.refreshCalls.single()
    assertEquals(FeedQueries.hotQuery(HotPeriod.TODAY, LATER_NOW), call.query)
    assertEquals(SearchSort.STARS, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    assertEquals(HotSource.SEARCH, viewModel.state.value.source)
    assertTrue(viewModel.state.value.cards.isEmpty())
    assertTrue(viewModel.state.value.hasMore)

    val searchPage = repo.pageFlow(FeedQueries.hotQuery(HotPeriod.TODAY, LATER_NOW), 1)
    searchPage.value = listOf(repoCard(300), repoCard(301))
    assertEquals(listOf(300L, 301L), viewModel.state.value.cards.map { it.repo.id })

    // 旧 Trending 流后续发射不得覆盖区间涨星榜。
    repo.trendingFlow(HotPeriod.TODAY).value = listOf(repoCard(1), repoCard(2))
    assertEquals(listOf(300L, 301L), viewModel.state.value.cards.map { it.repo.id })

    // 重复选择当前来源不触发请求。
    val refreshBefore = repo.refreshCalls.size
    val trendingBefore = repo.trendingCalls.size
    viewModel.selectSource(HotSource.SEARCH)
    assertEquals(refreshBefore, repo.refreshCalls.size)
    assertEquals(trendingBefore, repo.trendingCalls.size)
  }

  @Test
  fun search_selectPeriod_usesFreshTimeAnchor_requestsFirstPage_andDropsOldPeriodCards() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val time = FakeTimeProvider(FIXED_NOW)
    val viewModel = HotViewModel(repo, time)
    viewModel.selectSource(HotSource.SEARCH)

    val todayPage = repo.pageFlow(todayQuery(FIXED_NOW), 1)
    todayPage.value = listOf(repoCard(1))
    val weekQuery = FeedQueries.hotQuery(HotPeriod.WEEK, LATER_NOW)
    val weekPage = repo.pageFlow(weekQuery, 1)

    time.now = LATER_NOW
    viewModel.selectPeriod(HotPeriod.WEEK)

    val call = repo.refreshCalls.last()
    assertEquals(weekQuery, call.query)
    assertEquals(SearchSort.STARS, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    assertEquals(HotPeriod.WEEK, viewModel.state.value.period)
    assertEquals(HotSource.SEARCH, viewModel.state.value.source)
    assertTrue(viewModel.state.value.cards.isEmpty())

    weekPage.value = listOf(repoCard(200), repoCard(201))
    assertEquals(listOf(200L, 201L), viewModel.state.value.cards.map { it.repo.id })

    todayPage.value = listOf(repoCard(1), repoCard(2))
    assertEquals(listOf(200L, 201L), viewModel.state.value.cards.map { it.repo.id })
  }

  @Test
  fun search_loadMore_keepsSameTimeAnchorAcrossPages_evenIfClockMoves() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val time = FakeTimeProvider(FIXED_NOW)
    val viewModel = HotViewModel(repo, time)
    viewModel.selectSource(HotSource.SEARCH)
    viewModel.selectPeriod(HotPeriod.MONTH)
    val monthQuery = FeedQueries.hotQuery(HotPeriod.MONTH, FIXED_NOW)

    // 时钟往后走一天，但同一榜单的下一页必须复用同一时间窗口。
    time.now = LATER_NOW
    val callsBeforeLoadMore = repo.refreshCalls.size
    viewModel.loadMore()

    assertEquals(callsBeforeLoadMore + 1, repo.refreshCalls.size)
    val call = repo.refreshCalls.last()
    assertEquals(monthQuery, call.query)
    assertEquals(SearchSort.STARS, call.sort)
    assertEquals(2, call.page)
    assertFalse(call.force)

    repo.pageFlow(monthQuery, 1).value = (1L..24L).map { repoCard(it) }
    repo.pageFlow(monthQuery, 2).value = (25L..48L).map { repoCard(it) }

    assertEquals((1L..48L).toList(), viewModel.state.value.cards.map { it.repo.id })
    assertTrue(viewModel.state.value.hasMore)
  }

  @Test
  fun search_loadMore_neverEmitsEmptyCardsWhileResubscribingPages() = runTest {
    val repo = TestRepository()
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    val pageOne = repo.pageFlow(todayQuery(), 1)
    var stagedPageTwo: List<RepoCard>? = null
    // 模拟 Room：第 2 页数据在 refreshFeed 返回前已落库，因此重新订阅（1..2 页）时两页都已有内容。
    repo.refreshHandler = { _, _, page, _ ->
      if (page == 1) {
        AppResult.Success(PageResult(page = 1, hasMore = true))
      } else {
        val cards = (25L..48L).map { repoCard(it) }
        stagedPageTwo = cards
        repo.pageFlow(todayQuery(), 2).value = cards
        AppResult.Success(PageResult(page = 2, hasMore = true))
      }
    }
    viewModel.selectSource(HotSource.SEARCH)
    pageOne.value = (1L..24L).map { repoCard(it) }

    val observedSizes = mutableListOf<Int>()
    val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      viewModel.state.collect { observedSizes += it.cards.size }
    }
    observedSizes.clear()
    assertNull(stagedPageTwo)

    // refreshFeed 返回前第 2 页 Flow 已有数据；之后 feedKey 从 1 页变 2 页并重新订阅 1..2 页。
    viewModel.loadMore()
    runCurrent()
    assertEquals(24, stagedPageTwo?.size)
    // 旧实现会在重新订阅时通过 onStart 发出空列表，导致 cards 瞬间为 0、列表被销毁重建。
    assertFalse(observedSizes.contains(0))
    assertEquals(48, viewModel.state.value.cards.size)
    collector.cancel()
  }

  @Test
  fun search_loadMoreFailure_keepsCards_andRetryWorks() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ ->
      if (page == 1) {
        AppResult.Success(PageResult(page = 1, hasMore = true))
      } else {
        AppResult.Failure(AppError.RateLimited(resetAt = null))
      }
    }
    val pageOne = repo.pageFlow(todayQuery(), 1)
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)
    pageOne.value = (1L..24L).map { repoCard(it) }

    viewModel.loadMore()

    assertEquals(24, viewModel.state.value.cards.size)
    assertTrue(viewModel.state.value.loadMoreError is AppError.RateLimited)
    assertFalse(viewModel.state.value.isLoadingMore)

    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    viewModel.retryLoadMore()
    assertEquals(2, repo.refreshCalls.last().page)
    assertNull(viewModel.state.value.loadMoreError)

    repo.pageFlow(todayQuery(), 2).value = listOf(repoCard(25))
    assertEquals((1L..25L).toList(), viewModel.state.value.cards.map { it.repo.id })
    assertFalse(viewModel.state.value.hasMore)
    assertTrue(viewModel.state.value.endReached)
  }

  @Test
  fun search_refreshFailure_withCache_keepsCardsAndMarksStaleOffline() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, force ->
      if (force) {
        AppResult.Failure(AppError.Offline)
      } else {
        AppResult.Success(PageResult(page = page, hasMore = true))
      }
    }
    val pageOne = repo.pageFlow(todayQuery(), 1)
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)
    pageOne.value = listOf(repoCard(1), repoCard(2))

    viewModel.onPullRefresh()

    assertTrue(repo.refreshCalls.last().force)
    val state = viewModel.state.value
    assertEquals(listOf(1L, 2L), state.cards.map { it.repo.id })
    assertTrue(state.stale)
    assertTrue(state.offline)
    assertNull(state.error)
    assertFalse(state.isRefreshing)
    assertFalse(state.isInitialLoading)
  }

  @Test
  fun search_refreshTimeout_withCache_keepsErrorTypeForBanner() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, force ->
      if (force) {
        AppResult.Failure(AppError.Timeout)
      } else {
        AppResult.Success(PageResult(page = page, hasMore = true))
      }
    }
    val pageOne = repo.pageFlow(todayQuery(), 1)
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)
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
  fun search_pullRefreshSuccess_setsConsumableNotice_andAutoRefreshStaysQuiet() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    val pageOne = repo.pageFlow(todayQuery(), 1)
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)
    pageOne.value = listOf(repoCard(1))

    assertFalse(viewModel.state.value.refreshSucceeded)

    viewModel.onPullRefresh()
    assertTrue(viewModel.state.value.refreshSucceeded)
    assertNull(viewModel.state.value.refreshError)

    viewModel.consumeNotice()
    assertFalse(viewModel.state.value.refreshSucceeded)

    viewModel.retry()
    assertFalse(viewModel.state.value.refreshSucceeded)
  }

  @Test
  fun search_refreshFailure_withoutCache_showsError() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, _, _ -> AppResult.Failure(AppError.Timeout) }
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)

    val state = viewModel.state.value
    assertTrue(state.cards.isEmpty())
    assertEquals(AppError.Timeout, state.error)
    assertFalse(state.stale)
    assertFalse(state.offline)
    assertFalse(state.isInitialLoading)
    assertFalse(state.hasMore)

    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    viewModel.retry()
    assertNull(viewModel.state.value.error)
    assertTrue(viewModel.state.value.hasMore)
    assertTrue(repo.refreshCalls.last().force)
  }

  @Test
  fun trending_refreshFailure_keepsCacheAndMarksStale() = runTest {
    val repo = TestRepository()
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    repo.trendingFlow(HotPeriod.TODAY).value = listOf(repoCard(1), repoCard(2))
    repo.trendingHandler = { _, _ -> AppResult.Failure(AppError.Offline) }

    viewModel.onPullRefresh()

    assertTrue(repo.trendingCalls.last().force)
    val state = viewModel.state.value
    assertEquals(listOf(1L, 2L), state.cards.map { it.repo.id })
    assertTrue(state.stale)
    assertTrue(state.offline)
    assertNull(state.error)
    assertFalse(state.isRefreshing)
    assertFalse(state.isInitialLoading)
  }

  @Test
  fun search_refresh_inFlight_runsAtMostOneAtATime_andLoadMoreIsIgnored() = runTest {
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
    val pageOne = repo.pageFlow(todayQuery(), 1)
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)
    pageOne.value = (1L..24L).map { repoCard(it) }

    viewModel.onPullRefresh()
    assertTrue(viewModel.state.value.isRefreshing)
    val callsAfterPull = repo.refreshCalls.size

    viewModel.loadMore()
    assertEquals(callsAfterPull, repo.refreshCalls.size)
    assertFalse(viewModel.state.value.isLoadingMore)

    viewModel.onPullRefresh()
    assertEquals(1, repo.maxConcurrentRefreshes)

    gate.complete(AppResult.Success(PageResult(page = 1, hasMore = false)))

    assertFalse(viewModel.state.value.isRefreshing)
    assertEquals(1, repo.maxConcurrentRefreshes)
    assertTrue(repo.refreshCalls.all { it.page == 1 })
    assertEquals(3, repo.refreshCalls.size)
  }

  @Test
  fun search_loadMore_stopsAtMaxPages42() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)

    repeat(41) { viewModel.loadMore() }

    assertEquals(42, repo.refreshCalls.size)
    assertEquals((1..42).toList(), repo.refreshCalls.map { it.page })
    assertFalse(viewModel.state.value.hasMore)

    repeat(3) { viewModel.loadMore() }
    assertEquals(42, repo.refreshCalls.size)
  }

  @Test
  fun toggleSaved_callsRepository_andFailureRaisesConsumableNotice() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val pageOne = repo.pageFlow(todayQuery(), 1)
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
    viewModel.selectSource(HotSource.SEARCH)
    pageOne.value = listOf(repoCard(1, saved = false))

    viewModel.toggleSaved(1L)
    assertEquals(listOf(1L to true), repo.savedCalls)
    assertFalse(viewModel.state.value.bookmarkFailed)

    repo.setSavedHandler = { _, _ -> AppResult.Failure(AppError.Unknown(RuntimeException("disk"))) }
    viewModel.toggleSaved(1L)
    assertTrue(viewModel.state.value.bookmarkFailed)
    viewModel.consumeNotice()
    assertFalse(viewModel.state.value.bookmarkFailed)
  }
}
