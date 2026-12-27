package com.gitnote.app.feature.hot

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.HotPeriod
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
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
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

private class TestRepository : FakeGitNoteRepository() {
  private val pages = mutableMapOf<Pair<String, Int>, MutableStateFlow<List<RepoCard>>>()
  val refreshCalls = mutableListOf<RefreshCall>()
  val savedCalls = mutableListOf<Pair<Long, Boolean>>()
  var refreshHandler: suspend (String, SearchSort, Int, Boolean) -> AppResult<PageResult> =
    { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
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
    // 今日/本周/本月按创建时间窗口过滤；全部榜没有 created: 下限。
    assertTrue(FeedQueries.hotQuery(HotPeriod.TODAY, FIXED_NOW).startsWith("created:>=2026-01-15 "))
    assertTrue(FeedQueries.hotQuery(HotPeriod.WEEK, FIXED_NOW).startsWith("created:>=2026-01-09 "))
    assertTrue(FeedQueries.hotQuery(HotPeriod.MONTH, FIXED_NOW).startsWith("created:>=2025-12-17 "))
    assertFalse(FeedQueries.hotQuery(HotPeriod.ALL, FIXED_NOW).contains("created:"))
  }

  @Test
  fun initialLoad_usesTodayHotQueryAtFixedNow_withStarsSort_andObservesFirstPage() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val time = FakeTimeProvider(FIXED_NOW)
    val pageOne = repo.pageFlow(todayQuery(), 1)

    val viewModel = HotViewModel(repo, time)

    val call = repo.refreshCalls.single()
    assertEquals(FeedQueries.hotQuery(HotPeriod.TODAY, FIXED_NOW), call.query)
    assertEquals(SearchSort.STARS, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    assertEquals(HotPeriod.TODAY, viewModel.state.value.period)
    assertTrue(viewModel.state.value.cards.isEmpty())
    assertFalse(viewModel.state.value.isInitialLoading)
    assertTrue(viewModel.state.value.hasMore)

    pageOne.value = (1L..24L).map { repoCard(it) }

    assertEquals(24, viewModel.state.value.cards.size)
    assertEquals((1L..24L).toList(), viewModel.state.value.cards.map { it.repo.id })
    assertFalse(viewModel.state.value.showSkeleton)
    assertFalse(viewModel.state.value.endReached)
  }

  @Test
  fun selectPeriod_usesFreshTimeAnchor_requestsFirstPage_andDropsOldPeriodCards() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val time = FakeTimeProvider(FIXED_NOW)
    val todayPage = repo.pageFlow(todayQuery(FIXED_NOW), 1)
    val weekQuery = FeedQueries.hotQuery(HotPeriod.WEEK, LATER_NOW)
    val weekPage = repo.pageFlow(weekQuery, 1)
    val viewModel = HotViewModel(repo, time)
    todayPage.value = listOf(repoCard(1))

    time.now = LATER_NOW
    viewModel.selectPeriod(HotPeriod.WEEK)

    val call = repo.refreshCalls.last()
    assertEquals(weekQuery, call.query)
    assertEquals(SearchSort.STARS, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    assertEquals(HotPeriod.WEEK, viewModel.state.value.period)
    assertTrue(viewModel.state.value.cards.isEmpty())

    weekPage.value = listOf(repoCard(200), repoCard(201))
    assertEquals(listOf(200L, 201L), viewModel.state.value.cards.map { it.repo.id })

    // 旧时间榜后续发射不得覆盖当前榜单。
    todayPage.value = listOf(repoCard(1), repoCard(2))
    assertEquals(listOf(200L, 201L), viewModel.state.value.cards.map { it.repo.id })

    // 重复点击当前时间榜不触发刷新。
    val callsBefore = repo.refreshCalls.size
    viewModel.selectPeriod(HotPeriod.WEEK)
    assertEquals(callsBefore, repo.refreshCalls.size)
  }

  @Test
  fun loadMore_keepsSameTimeAnchorAcrossPages_evenIfClockMoves() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val time = FakeTimeProvider(FIXED_NOW)
    val viewModel = HotViewModel(repo, time)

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
    assertEquals(monthQuery, repo.refreshCalls.first { it.page == 1 && it.query == monthQuery }.query)

    repo.pageFlow(monthQuery, 1).value = (1L..24L).map { repoCard(it) }
    repo.pageFlow(monthQuery, 2).value = (25L..48L).map { repoCard(it) }

    assertEquals((1L..48L).toList(), viewModel.state.value.cards.map { it.repo.id })
    assertTrue(viewModel.state.value.hasMore)
  }

  @Test
  fun loadMoreFailure_keepsCards_andRetryWorks() = runTest {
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
  fun refreshFailure_withCache_keepsCardsAndMarksStaleOffline() = runTest {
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
  fun refreshFailure_withoutCache_showsError() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, _, _ -> AppResult.Failure(AppError.Timeout) }
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))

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
    val pageOne = repo.pageFlow(todayQuery(), 1)
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))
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
  fun loadMore_stopsAtMaxPages42() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = HotViewModel(repo, FakeTimeProvider(FIXED_NOW))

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
