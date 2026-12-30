package com.gitnote.app.feature.author

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.PageResult
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import com.gitnote.app.domain.repository.GitNoteRepository
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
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
class AuthorMainDispatcherRule : TestWatcher() {
  override fun starting(description: Description) {
    Dispatchers.setMain(UnconfinedTestDispatcher())
  }

  override fun finished(description: Description) {
    Dispatchers.resetMain()
  }
}

/** 只实现 AuthorViewModel 用到的接口；用共享的 [FakeGitNoteRepository] 作为兜底。 */
private class FakeAuthorRepository : FakeGitNoteRepository() {
  val repos = MutableStateFlow<List<RepoCard>>(emptyList())
  var authorResult: AppResult<Author> = AppResult.Failure(AppError.Offline)
  val refreshResults = ArrayDeque<AppResult<PageResult>>()
  val refreshCalls = mutableListOf<Triple<AuthorRepoSort, Int, Boolean>>()
  val observeSorts = mutableListOf<AuthorRepoSort>()
  var onRefreshSuccess: ((Int) -> Unit)? = null

  override fun observeAuthorRepos(login: String, sort: AuthorRepoSort): Flow<List<RepoCard>> {
    observeSorts += sort
    return repos
  }

  override suspend fun fetchAuthor(login: String): AppResult<Author> = authorResult

  override suspend fun refreshAuthorRepos(
    login: String,
    sort: AuthorRepoSort,
    page: Int,
    force: Boolean,
  ): AppResult<PageResult> {
    refreshCalls += Triple(sort, page, force)
    val result = refreshResults.removeFirst()
    if (result is AppResult.Success) onRefreshSuccess?.invoke(page)
    return result
  }
}

private fun authorCard(
  id: Long,
  name: String,
  stars: Long = 0L,
  language: String? = "Kotlin",
  description: String? = null,
): RepoCard =
  RepoCard(
    repo =
      Repository(
        id = id,
        fullName = "owner/$name",
        ownerLogin = "owner",
        name = name,
        description = description,
        language = language,
        stars = stars,
        forks = 0L,
        topics = emptyList(),
        defaultBranch = "main",
        htmlUrl = "https://github.com/owner/$name",
        licenseSpdx = null,
        isArchived = false,
        coverUrl = null,
        pushedAt = null,
        createdAt = null,
        updatedAt = null,
        fetchedAt = 0L,
      ),
  )

@OptIn(ExperimentalCoroutinesApi::class)
class AuthorViewModelTest {

  @get:Rule
  val mainDispatcherRule = AuthorMainDispatcherRule()

  private val zeta = authorCard(1, "zeta", stars = 10, language = "Swift")
  private val alpha = authorCard(2, "alpha", stars = 10, language = "Kotlin")
  private val beta = authorCard(3, "beta", stars = 50, language = "Kotlin")

  @Test
  fun loadsFirstPage_localSorting_staysAvailableWhenProfileFails_andPaginates() {
    val fake = FakeAuthorRepository()
    fake.authorResult = AppResult.Failure(AppError.Offline)
    fake.refreshResults.addAll(
      listOf(
        AppResult.Success(PageResult(page = 1, hasMore = true)),
        AppResult.Success(PageResult(page = 2, hasMore = false)),
      ),
    )
    fake.onRefreshSuccess = { page ->
      fake.repos.value = if (page == 1) listOf(zeta, alpha) else listOf(zeta, alpha, beta)
    }

    val viewModel = AuthorViewModel(fake, "owner")
    val initial = viewModel.uiState.value

    // 资料失败不阻塞缓存列表，仓库仍来自 observeAuthorRepos。
    assertTrue(initial.profileFailed)
    assertFalse(initial.profileLoading)
    assertNull(initial.author)
    assertEquals(2, initial.loadedCount)
    assertEquals(listOf(zeta, alpha), initial.repos)
    assertTrue(initial.initialLoadDone)
    assertFalse(initial.loading)
    assertTrue(initial.hasMore)
    assertEquals(listOf(AuthorRepoSort.ALL), fake.observeSorts.distinct())
    assertEquals(Triple(AuthorRepoSort.ALL, 1, false), fake.refreshCalls[0])
    assertEquals(listOf("alpha", "zeta"), initial.visibleRepos.map { it.repo.name })

    // 排序/搜索/筛选只在已加载数据上做，不再发网络请求。
    viewModel.onSortSelected(AuthorSortTab.NAME)
    assertEquals(listOf("alpha", "zeta"), viewModel.uiState.value.visibleRepos.map { it.repo.name })
    viewModel.onSortSelected(AuthorSortTab.NAME)
    assertEquals(listOf("zeta", "alpha"), viewModel.uiState.value.visibleRepos.map { it.repo.name })
    viewModel.onSortSelected(AuthorSortTab.ALL)
    assertEquals(listOf("zeta", "alpha"), viewModel.uiState.value.visibleRepos.map { it.repo.name })
    viewModel.onSortSelected(AuthorSortTab.STARS)
    assertEquals(listOf("alpha", "zeta"), viewModel.uiState.value.visibleRepos.map { it.repo.name })

    viewModel.onQueryChange("zet")
    assertEquals(listOf("zeta"), viewModel.uiState.value.visibleRepos.map { it.repo.name })
    viewModel.onQueryChange("")
    viewModel.onLanguageSelected("Kotlin")
    assertEquals(listOf("alpha"), viewModel.uiState.value.visibleRepos.map { it.repo.name })
    viewModel.onLanguageSelected(null)
    assertEquals(1, fake.refreshCalls.size)

    // 加载下一页；完成后按 Star 降序重排已载入的三项。
    viewModel.loadMore()
    val afterMore = viewModel.uiState.value
    assertEquals(3, afterMore.loadedCount)
    assertEquals(3, afterMore.repos.size)
    assertFalse(afterMore.hasMore)
    assertFalse(afterMore.loadingMore)
    assertEquals(Triple(AuthorRepoSort.ALL, 2, false), fake.refreshCalls[1])
    assertEquals(listOf("beta", "alpha", "zeta"), afterMore.visibleRepos.map { it.repo.name })
  }

  @Test
  fun initialFailure_showsErrorState_andRetryForcesNetwork() {
    val fake = FakeAuthorRepository()
    fake.refreshResults.addAll(
      listOf(
        AppResult.Failure(AppError.Offline),
        AppResult.Success(PageResult(page = 1, hasMore = false)),
      ),
    )
    fake.onRefreshSuccess = { fake.repos.value = listOf(alpha) }

    val viewModel = AuthorViewModel(fake, "owner")
    val failed = viewModel.uiState.value
    assertTrue(failed.repos.isEmpty())
    assertTrue(failed.initialLoadDone)
    assertFalse(failed.loading)
    assertTrue(failed.refreshFailed)
    assertEquals(AppError.Offline, failed.refreshError)

    viewModel.retryInitial()
    val retried = viewModel.uiState.value
    assertFalse(retried.refreshFailed)
    assertNull(retried.refreshError)
    assertEquals(1, retried.loadedCount)
    assertFalse(retried.hasMore)
    assertEquals(Triple(AuthorRepoSort.ALL, 1, true), fake.refreshCalls[1])
  }

  @Test
  fun loadMoreFailure_keepsLoadedList_stopsAutoRetry_andRetryLoadsNextPage() {
    val fake = FakeAuthorRepository()
    fake.refreshResults.addAll(
      listOf(
        AppResult.Success(PageResult(page = 1, hasMore = true)),
        AppResult.Failure(AppError.Timeout),
        AppResult.Success(PageResult(page = 2, hasMore = false)),
      ),
    )
    fake.onRefreshSuccess = { page ->
      fake.repos.value = if (page == 1) listOf(zeta, alpha) else listOf(zeta, alpha, beta)
    }

    val viewModel = AuthorViewModel(fake, "owner")
    viewModel.loadMore()
    val failedMore = viewModel.uiState.value
    assertEquals(2, failedMore.repos.size)
    assertTrue(failedMore.loadMoreFailed)
    assertEquals(AppError.Timeout, failedMore.loadMoreError)
    assertFalse(failedMore.loadingMore)
    assertTrue(failedMore.hasMore)
    assertEquals(2, fake.refreshCalls.size)

    // loadMoreFailed 状态下 loadMore 不再自动发请求；只有用户点重试才继续。
    viewModel.loadMore()
    assertEquals(2, fake.refreshCalls.size)

    viewModel.retryLoadMore()
    val recovered = viewModel.uiState.value
    assertFalse(recovered.loadMoreFailed)
    assertNull(recovered.loadMoreError)
    assertEquals(3, recovered.repos.size)
    assertFalse(recovered.hasMore)
    assertEquals(Triple(AuthorRepoSort.ALL, 2, false), fake.refreshCalls[2])
  }

  @Test
  fun profileSuccessAndRetry_updateAuthorWithoutAffectingRepos() {
    val fake = FakeAuthorRepository()
    fake.authorResult = AppResult.Failure(AppError.Timeout)
    fake.refreshResults.add(AppResult.Success(PageResult(page = 1, hasMore = false)))
    fake.onRefreshSuccess = { fake.repos.value = listOf(alpha) }

    val viewModel = AuthorViewModel(fake, "owner")
    assertTrue(viewModel.uiState.value.profileFailed)

    fake.authorResult =
      AppResult.Success(Author(login = "owner", displayName = "Owner", publicRepos = 7))
    viewModel.retryProfile()
    val state = viewModel.uiState.value
    assertFalse(state.profileFailed)
    assertFalse(state.profileLoading)
    assertEquals("Owner", state.author?.displayName)
    assertEquals(7, state.author?.publicRepos)
    assertEquals(listOf("alpha"), state.repos.map { it.repo.name })
  }

  @Test
  fun filterEmptyState_andClearFilters() {
    val fake = FakeAuthorRepository()
    fake.refreshResults.add(AppResult.Success(PageResult(page = 1, hasMore = false)))
    fake.onRefreshSuccess = { fake.repos.value = listOf(alpha, beta) }

    val viewModel = AuthorViewModel(fake, "owner")
    viewModel.onQueryChange("no-such-repo")
    assertTrue(viewModel.uiState.value.visibleRepos.isEmpty())
    assertTrue(viewModel.uiState.value.hasActiveFilters)

    viewModel.clearFilters()
    val cleared = viewModel.uiState.value
    assertFalse(cleared.hasActiveFilters)
    assertEquals(2, cleared.visibleRepos.size)
    assertEquals(1, fake.refreshCalls.size)
  }
}
