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
  fun allSevenCategories_mapToDistinctQueriesAndBestMatchSort() {
    assertEquals(7, DiscoverCategory.entries.size)
    val queries = DiscoverCategory.entries.map { FeedQueries.discoverQuery(it) }
    assertEquals(7, queries.toSet().size)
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
  fun loadMore_stopsAtMaxPages42() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = DiscoverViewModel(repo)
    // 初始加载第 1 页后再加载 41 页，正好到 42 页上限。
    repeat(41) { viewModel.loadMore() }

    assertEquals(42, repo.refreshCalls.size)
    assertEquals((1..42).toList(), repo.refreshCalls.map { it.page })
    assertFalse(viewModel.state.value.hasMore)

    repeat(3) { viewModel.loadMore() }
    assertEquals(42, repo.refreshCalls.size)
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
}
