package com.gitnote.app.feature.search

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.PageResult
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.SearchSort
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

private class TestRepository : FakeGitNoteRepository() {
  private val pages = mutableMapOf<Pair<String, Int>, MutableStateFlow<List<RepoCard>>>()
  val refreshCalls = mutableListOf<RefreshCall>()
  val savedCalls = mutableListOf<Pair<Long, Boolean>>()
  val recentAdded = mutableListOf<String>()
  val userQueries = mutableListOf<String>()
  val settings = MutableStateFlow(AppSettings(recentSearches = listOf("kotlin", "@northlab")))
  var refreshHandler: suspend (String, SearchSort, Int, Boolean) -> AppResult<PageResult> =
    { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
  var usersHandler: suspend (String) -> AppResult<List<Author>> = { AppResult.Success(emptyList()) }
  var setSavedHandler: suspend (Long, Boolean) -> AppResult<Unit> = { _, _ -> AppResult.Success(Unit) }
  var clearRecentCount: Int = 0
    private set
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

  override suspend fun searchUsers(query: String): AppResult<List<Author>> {
    userQueries += query
    return usersHandler(query)
  }

  override fun observeSettings(): Flow<AppSettings> = settings

  override suspend fun addRecentSearch(query: String) {
    recentAdded += query
    val current = settings.value.recentSearches
    settings.value =
      settings.value.copy(recentSearches = (listOf(query) + current.filterNot { it == query }).take(8))
  }

  override suspend fun clearRecentSearches() {
    clearRecentCount++
    settings.value = settings.value.copy(recentSearches = emptyList())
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
        stars = 100L + id,
        forks = 1L,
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

class SearchViewModelTest {

  @get:Rule
  val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun normalizeSearchTerm_trimsCollapsesWhitespaceAndStripsLeadingAt() {
    assertEquals("Kotlin", normalizeSearchTerm("  Kotlin  "))
    assertEquals("Kotlin", normalizeSearchTerm("@Kotlin"))
    assertEquals("northlab", normalizeSearchTerm("  @northlab  "))
    assertEquals("a b", normalizeSearchTerm("  a    b  "))
    assertEquals("", normalizeSearchTerm(""))
    assertEquals("", normalizeSearchTerm("   "))
    assertEquals("", normalizeSearchTerm("@"))
    assertEquals("", normalizeSearchTerm("  @  "))
  }

  @Test
  fun init_loadsRecentSearchesFromSettings_andKeepsOrigin() = runTest {
    val repo = TestRepository()
    val viewModel = SearchViewModel(repo, origin = "discover")

    assertEquals("discover", viewModel.state.value.origin)
    assertEquals(listOf("kotlin", "@northlab"), viewModel.state.value.recentSearches)
    assertEquals(SearchMode.REPOS, viewModel.state.value.mode)
    assertFalse(viewModel.state.value.hasActiveSearch)
    assertTrue(repo.refreshCalls.isEmpty())
  }

  @Test
  fun submit_repoQuery_trimsInput_recordsRecent_andRequestsFirstPageBestMatch() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = SearchViewModel(repo, origin = "discover")

    viewModel.onQueryChange("  Kotlin  ")
    assertEquals("  Kotlin  ", viewModel.state.value.query)

    viewModel.submit()

    val call = repo.refreshCalls.single()
    assertEquals("Kotlin", call.query)
    assertEquals(SearchSort.BEST_MATCH, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    val state = viewModel.state.value
    assertEquals(SearchMode.REPOS, state.mode)
    assertEquals("Kotlin", state.query)
    assertEquals("Kotlin", state.submittedQuery)
    assertTrue(state.hasActiveSearch)
    assertEquals(listOf("Kotlin"), repo.recentAdded)
    assertEquals("Kotlin", state.recentSearches.first())
    assertTrue(state.repoCards.isEmpty())
    assertFalse(state.repoInitialLoading)

    repo.pageFlow("Kotlin", 1).value = (1L..24L).map { repoCard(it) }

    assertEquals(24, viewModel.state.value.repoCards.size)
    assertEquals((1L..24L).toList(), viewModel.state.value.repoCards.map { it.repo.id })
    assertTrue(viewModel.state.value.hasMore)
  }

  @Test
  fun submit_atLogin_switchesToAuthorsMode_stripsAt_andSearchesUsersOnly() = runTest {
    val repo = TestRepository()
    repo.usersHandler = {
      AppResult.Success(
        listOf(Author(login = "northlab", displayName = "北屿工作室", publicRepos = 5)),
      )
    }
    val viewModel = SearchViewModel(repo, origin = "discover")

    viewModel.onQueryChange("@northlab")
    viewModel.submit()

    assertEquals(SearchMode.AUTHORS, viewModel.state.value.mode)
    assertEquals("northlab", viewModel.state.value.submittedQuery)
    assertEquals("@northlab", viewModel.state.value.query)
    assertEquals(listOf("northlab"), repo.userQueries)
    assertTrue(repo.refreshCalls.isEmpty())
    assertEquals(listOf("@northlab"), repo.recentAdded)
    assertEquals("@northlab", viewModel.state.value.recentSearches.first())
    assertFalse(viewModel.state.value.authorsLoading)
    assertEquals(listOf("northlab"), viewModel.state.value.authors.map { it.login })
    assertNull(viewModel.state.value.authorsError)
  }

  @Test
  fun submit_blankOrBareAt_isIgnored() = runTest {
    val repo = TestRepository()
    val viewModel = SearchViewModel(repo, origin = "hot")

    viewModel.onQueryChange("   ")
    viewModel.submit()
    viewModel.onQueryChange("@")
    viewModel.submit()
    viewModel.onQueryChange("@   ")
    viewModel.submit()

    assertTrue(repo.refreshCalls.isEmpty())
    assertTrue(repo.userQueries.isEmpty())
    assertTrue(repo.recentAdded.isEmpty())
    assertFalse(viewModel.state.value.hasActiveSearch)
  }

  @Test
  fun selectMode_withQuery_rerunsSearchInNewModeWithoutRecordingRecent() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    repo.usersHandler = { AppResult.Success(listOf(Author(login = "kotlin"))) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = listOf(repoCard(1))

    viewModel.selectMode(SearchMode.AUTHORS)

    assertEquals(SearchMode.AUTHORS, viewModel.state.value.mode)
    assertEquals("kotlin", viewModel.state.value.submittedQuery)
    assertEquals(listOf("kotlin"), repo.userQueries)
    // 切换模式不重复写最近搜索。
    assertEquals(listOf("kotlin"), repo.recentAdded)
    assertTrue(viewModel.state.value.repoCards.isEmpty())
    assertEquals(listOf("kotlin"), viewModel.state.value.authors.map { it.login })

    val refreshCallsBefore = repo.refreshCalls.size
    viewModel.selectMode(SearchMode.REPOS)

    assertEquals(SearchMode.REPOS, viewModel.state.value.mode)
    assertEquals(1, repo.refreshCalls.size - refreshCallsBefore)
    val call = repo.refreshCalls.last()
    assertEquals("kotlin", call.query)
    assertEquals(SearchSort.BEST_MATCH, call.sort)
    assertEquals(1, call.page)
    assertFalse(call.force)
    assertEquals(listOf("kotlin"), repo.recentAdded)
  }

  @Test
  fun selectMode_withBlankQuery_onlySwitchesModeAndClearsResults() = runTest {
    val repo = TestRepository()
    val viewModel = SearchViewModel(repo, origin = "discover")

    viewModel.selectMode(SearchMode.AUTHORS)

    assertEquals(SearchMode.AUTHORS, viewModel.state.value.mode)
    assertFalse(viewModel.state.value.hasActiveSearch)
    assertTrue(repo.refreshCalls.isEmpty())
    assertTrue(repo.userQueries.isEmpty())

    viewModel.selectMode(SearchMode.AUTHORS)
    assertEquals(SearchMode.AUTHORS, viewModel.state.value.mode)
  }

  @Test
  fun loadMore_requestsNextPage_combinesInOrder_handlesHasMoreAndMaxPages() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = (1L..24L).map { repoCard(it) }

    viewModel.loadMore()

    assertEquals(2, repo.refreshCalls.size)
    val call = repo.refreshCalls.last()
    assertEquals("kotlin", call.query)
    assertEquals(SearchSort.BEST_MATCH, call.sort)
    assertEquals(2, call.page)
    assertFalse(call.force)

    repo.pageFlow("kotlin", 2).value = (25L..48L).map { repoCard(it) } + repoCard(24)

    assertEquals(48, viewModel.state.value.repoCards.size)
    assertEquals((1L..48L).toList(), viewModel.state.value.repoCards.map { it.repo.id })
    assertFalse(viewModel.state.value.isLoadingMore)
    assertTrue(viewModel.state.value.hasMore)

    // hasMore=false 后不再请求下一页。
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    viewModel.loadMore()
    repo.pageFlow("kotlin", 3).value = listOf(repoCard(49))
    assertEquals(3, repo.refreshCalls.size)
    assertFalse(viewModel.state.value.hasMore)
    assertTrue(viewModel.state.value.repoEndReached)

    val callsBefore = repo.refreshCalls.size
    viewModel.loadMore()
    assertEquals(callsBefore, repo.refreshCalls.size)
  }

  @Test
  fun loadMore_neverEmitsEmptyCardsWhileResubscribingPages() = runTest {
    val repo = TestRepository()
    var stagedPageTwo: List<RepoCard>? = null
    repo.refreshHandler = { _, _, page, _ ->
      if (page == 1) {
        AppResult.Success(PageResult(page = 1, hasMore = true))
      } else {
        val cards = (25L..48L).map { repoCard(it) }
        stagedPageTwo = cards
        repo.pageFlow("kotlin", 2).value = cards
        AppResult.Success(PageResult(page = 2, hasMore = true))
      }
    }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = (1L..24L).map { repoCard(it) }

    val observedSizes = mutableListOf<Int>()
    val collector = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
      viewModel.state.collect { observedSizes += it.repoCards.size }
    }
    observedSizes.clear()
    assertNull(stagedPageTwo)

    viewModel.loadMore()
    runCurrent()

    assertEquals(24, stagedPageTwo?.size)
    // 旧实现用 onStart 在重新订阅时先发空列表，会让结果瞬间归零、列表重建并跳回顶部。
    assertFalse(observedSizes.contains(0))
    assertEquals(48, viewModel.state.value.repoCards.size)
    collector.cancel()
  }

  @Test
  fun loadMore_stopsAtMaxPages42() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()

    repeat(41) { viewModel.loadMore() }

    assertEquals(42, repo.refreshCalls.size)
    assertEquals((1..42).toList(), repo.refreshCalls.map { it.page })
    assertFalse(viewModel.state.value.hasMore)

    repeat(3) { viewModel.loadMore() }
    assertEquals(42, repo.refreshCalls.size)
  }

  @Test
  fun loadMoreFailure_keepsCards_andRetryWorks() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ ->
      if (page == 1) {
        AppResult.Success(PageResult(page = 1, hasMore = true))
      } else {
        AppResult.Failure(AppError.Timeout)
      }
    }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = (1L..24L).map { repoCard(it) }

    viewModel.loadMore()

    assertEquals(24, viewModel.state.value.repoCards.size)
    assertEquals(AppError.Timeout, viewModel.state.value.loadMoreError)
    assertFalse(viewModel.state.value.isLoadingMore)
    assertFalse(viewModel.state.value.stale)

    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    viewModel.retryLoadMore()
    assertEquals(2, repo.refreshCalls.last().page)
    assertNull(viewModel.state.value.loadMoreError)

    repo.pageFlow("kotlin", 2).value = listOf(repoCard(25))
    assertEquals((1L..25L).toList(), viewModel.state.value.repoCards.map { it.repo.id })
    assertFalse(viewModel.state.value.hasMore)
  }

  @Test
  fun refreshTimeout_withCache_keepsErrorTypeForBanner() = runTest {
    val repo = TestRepository()
    var fail = false
    repo.refreshHandler = { _, _, page, _ ->
      if (fail) AppResult.Failure(AppError.Timeout) else AppResult.Success(PageResult(page = page, hasMore = true))
    }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = listOf(repoCard(1), repoCard(2))

    fail = true
    viewModel.refreshRepos()

    val state = viewModel.state.value
    assertEquals(AppError.Timeout, state.refreshError)
    assertTrue(state.stale)
    assertFalse(state.offline)
    assertFalse(state.refreshSucceeded)
    assertNull(state.repoError)
    assertEquals(listOf(1L, 2L), state.repoCards.map { it.repo.id })
  }

  @Test
  fun refreshReposSuccess_setsConsumableNotice_andAutoSearchStaysQuiet() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = false)) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = listOf(repoCard(1))

    // 首次提交的自动加载不弹提示。
    assertFalse(viewModel.state.value.refreshSucceeded)

    viewModel.refreshRepos()
    assertTrue(viewModel.state.value.refreshSucceeded)
    assertNull(viewModel.state.value.refreshError)

    viewModel.consumeNotice()
    assertFalse(viewModel.state.value.refreshSucceeded)

    viewModel.retryRepos()
    assertFalse(viewModel.state.value.refreshSucceeded)
  }

  @Test
  fun refreshFailure_withCache_marksStaleOffline_andKeepsCards() = runTest {
    val repo = TestRepository()
    var fail = false
    repo.refreshHandler = { _, _, page, _ ->
      if (fail) AppResult.Failure(AppError.Offline) else AppResult.Success(PageResult(page = page, hasMore = true))
    }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = listOf(repoCard(1), repoCard(2))

    fail = true
    viewModel.refreshRepos()

    assertTrue(repo.refreshCalls.last().force)
    val state = viewModel.state.value
    assertEquals(listOf(1L, 2L), state.repoCards.map { it.repo.id })
    assertTrue(state.stale)
    assertTrue(state.offline)
    assertNull(state.repoError)
    assertFalse(state.isRefreshing)
    assertFalse(state.repoInitialLoading)

    // 空缓存的新查询失败：错误态而不是 Stale。
    viewModel.onQueryChange("empty")
    viewModel.submit()

    val errorState = viewModel.state.value
    assertTrue(errorState.repoCards.isEmpty())
    assertEquals(AppError.Offline, errorState.repoError)
    assertFalse(errorState.stale)
    assertFalse(errorState.offline)
    assertFalse(errorState.repoInitialLoading)

    // 重试成功清除错误。
    fail = false
    viewModel.retryRepos()
    assertNull(viewModel.state.value.repoError)
    assertTrue(viewModel.state.value.hasMore)
    assertEquals("empty", repo.refreshCalls.last().query)
    assertTrue(repo.refreshCalls.last().force)
  }

  @Test
  fun authorSearchFailure_setsError_andRetryAuthorsRecovers() = runTest {
    val repo = TestRepository()
    repo.usersHandler = { AppResult.Failure(AppError.RateLimited(resetAt = null)) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("@northlab")
    viewModel.submit()

    assertTrue(viewModel.state.value.authorsError is AppError.RateLimited)
    assertFalse(viewModel.state.value.authorsLoading)
    assertTrue(viewModel.state.value.authors.isEmpty())

    repo.usersHandler = { AppResult.Success(listOf(Author(login = "northlab"))) }
    viewModel.retryAuthors()

    assertEquals(listOf("northlab", "northlab"), repo.userQueries)
    assertEquals(listOf("northlab"), viewModel.state.value.authors.map { it.login })
    assertNull(viewModel.state.value.authorsError)
    assertFalse(viewModel.state.value.authorsEmpty)
  }

  @Test
  fun authorEmptyResult_isReportedAsEmptyState() = runTest {
    val repo = TestRepository()
    repo.usersHandler = { AppResult.Success(emptyList()) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("@nobody")
    viewModel.submit()

    val state = viewModel.state.value
    assertEquals(SearchMode.AUTHORS, state.mode)
    assertTrue(state.authorsEmpty)
    assertTrue(state.authors.isEmpty())
    assertNull(state.authorsError)
    assertFalse(state.authorsLoading)
  }

  @Test
  fun recentSearchTerms_canBeSearched_andAtTermSwitchesToAuthors() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    repo.usersHandler = { AppResult.Success(listOf(Author(login = "northlab"))) }
    val viewModel = SearchViewModel(repo, origin = "discover")

    viewModel.onTermClick("kotlin")

    assertEquals("kotlin", viewModel.state.value.query)
    assertEquals(SearchMode.REPOS, viewModel.state.value.mode)
    assertEquals("kotlin", viewModel.state.value.submittedQuery)
    assertEquals(1, repo.refreshCalls.size)

    viewModel.onTermClick("@northlab")

    assertEquals("@northlab", viewModel.state.value.query)
    assertEquals(SearchMode.AUTHORS, viewModel.state.value.mode)
    assertEquals("northlab", viewModel.state.value.submittedQuery)
    assertEquals(listOf("northlab"), repo.userQueries)
    assertEquals(listOf("kotlin", "@northlab"), repo.recentAdded)
  }

  @Test
  fun clearRecentSearches_callsRepository_andRefreshesFromSettingsFlow() = runTest {
    val repo = TestRepository()
    val viewModel = SearchViewModel(repo, origin = "discover")
    assertEquals(2, viewModel.state.value.recentSearches.size)

    viewModel.clearRecentSearches()

    assertEquals(1, repo.clearRecentCount)
    assertTrue(viewModel.state.value.recentSearches.isEmpty())
  }

  @Test
  fun clearQuery_resetsSearchStateAndKeepsMode() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = (1L..24L).map { repoCard(it) }
    assertEquals(24, viewModel.state.value.repoCards.size)

    viewModel.clearQuery()

    val state = viewModel.state.value
    assertEquals("", state.query)
    assertEquals("", state.submittedQuery)
    assertFalse(state.hasActiveSearch)
    assertTrue(state.repoCards.isEmpty())
    assertFalse(state.repoInitialLoading)
    assertFalse(state.isLoadingMore)
    assertTrue(state.hasMore)
    assertEquals(SearchMode.REPOS, state.mode)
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
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = (1L..24L).map { repoCard(it) }

    viewModel.refreshRepos()
    assertTrue(viewModel.state.value.isRefreshing)
    val callsAfterPull = repo.refreshCalls.size

    // 刷新进行中：加载更多被忽略，不会发出第 2 页请求。
    viewModel.loadMore()
    assertEquals(callsAfterPull, repo.refreshCalls.size)
    assertFalse(viewModel.state.value.isLoadingMore)

    // 再次下拉：取消旧请求后发起新请求，并发数仍不超过 1。
    viewModel.refreshRepos()
    assertEquals(1, repo.maxConcurrentRefreshes)

    gate.complete(AppResult.Success(PageResult(page = 1, hasMore = true)))

    assertFalse(viewModel.state.value.isRefreshing)
    assertEquals(1, repo.maxConcurrentRefreshes)
    assertTrue(repo.refreshCalls.all { it.page == 1 })
    assertEquals(3, repo.refreshCalls.size)
    assertTrue(repo.refreshCalls.count { it.force } == 2)
  }

  @Test
  fun toggleSaved_callsRepository_andFailureRaisesConsumableNotice() = runTest {
    val repo = TestRepository()
    repo.refreshHandler = { _, _, page, _ -> AppResult.Success(PageResult(page = page, hasMore = true)) }
    val viewModel = SearchViewModel(repo, origin = "discover")
    viewModel.onQueryChange("kotlin")
    viewModel.submit()
    repo.pageFlow("kotlin", 1).value = listOf(repoCard(1, saved = false))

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
