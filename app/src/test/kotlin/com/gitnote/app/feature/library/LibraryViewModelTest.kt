package com.gitnote.app.feature.library

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryViewModelTest {

  private val dispatcher = UnconfinedTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  // ---------------------------------------------------------------------------
  // 测试替身
  // ---------------------------------------------------------------------------

  private class FakeLibraryRepository : FakeGitNoteRepository() {
    val saved = MutableStateFlow<List<RepoCard>>(emptyList())
    val star = MutableStateFlow<List<RepoCard>>(emptyList())
    val account = MutableStateFlow<Account?>(null)
    var emitSaved = true
    var emitStar = true
    var emitAccount = true
    var accountFailuresRemaining = 0

    val refreshUpdatesForces = mutableListOf<Boolean>()
    val refreshStarForces = mutableListOf<Boolean>()
    val setSavedCalls = mutableListOf<Pair<Long, Boolean>>()

    var updatesResult: AppResult<Int> = AppResult.Success(0)
    var onRefreshUpdates: (() -> Unit)? = null
    var starResult: AppResult<Unit> = AppResult.Success(Unit)
    var setSavedResult: AppResult<Unit> = AppResult.Success(Unit)

    override fun observeSavedRepos(): Flow<List<RepoCard>> =
      if (emitSaved) saved else emptyFlow()

    override fun observeStarRepos(): Flow<List<RepoCard>> =
      if (emitStar) star else emptyFlow()

    override fun observeAccount(): Flow<Account?> =
      when {
        !emitAccount -> emptyFlow()
        accountFailuresRemaining > 0 -> {
          accountFailuresRemaining -= 1
          flow { throw AppError.Offline }
        }
        else -> account
      }

    override suspend fun refreshUpdates(force: Boolean): AppResult<Int> {
      refreshUpdatesForces += force
      onRefreshUpdates?.invoke()
      return updatesResult
    }

    override suspend fun refreshStarredRepos(force: Boolean): AppResult<Unit> {
      refreshStarForces += force
      return starResult
    }

    override suspend fun setSaved(repoId: Long, saved: Boolean): AppResult<Unit> {
      setSavedCalls += repoId to saved
      return setSavedResult
    }
  }

  private fun card(
    id: Long,
    name: String,
    saved: Boolean = true,
    starred: Boolean = false,
    hasUpdate: Boolean = false,
  ): RepoCard =
    RepoCard(
      repo =
        Repository(
          id = id,
          fullName = "northlab/$name",
          ownerLogin = "northlab",
          name = name,
          description = "$name description",
          language = "Kotlin",
          stars = id * 10,
          forks = 0,
          topics = emptyList(),
          defaultBranch = "main",
          htmlUrl = "https://github.com/northlab/$name",
          licenseSpdx = null,
          isArchived = false,
          coverUrl = null,
          pushedAt = 1_000L * id,
          createdAt = null,
          updatedAt = 1_000L * id,
          fetchedAt = 0L,
        ),
      saved = saved,
      starred = starred,
      hasUpdate = hasUpdate,
    )

  private fun account(login: String = "linyu"): Account =
    Account(
      githubUserId = 1L,
      login = login,
      scopes = "public_repo",
      authenticatedAt = 1L,
      lastCheckedAt = 1L,
    )

  // ---------------------------------------------------------------------------
  // 初始状态 / 自动刷新
  // ---------------------------------------------------------------------------

  @Test
  fun `flows that never emit keep loading and entry triggers refreshUpdates without force`() =
    runTest(dispatcher) {
      val repository =
        FakeLibraryRepository().apply {
          emitSaved = false
          emitStar = false
          emitAccount = false
        }

      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()

      val state = viewModel.uiState.value
      assertEquals(Observed.Loading, state.saved.cards)
      assertEquals(Observed.Loading, state.star.cards)
      assertEquals(Observed.Loading, state.account)
      assertEquals(listOf(false), repository.refreshUpdatesForces)
      assertTrue(repository.refreshStarForces.isEmpty())
      assertFalse(state.isRefreshing)
      assertNull(state.refreshError)
    }

  @Test
  fun `saved cards load from observed flow without touching star state`() =
    runTest(dispatcher) {
      val savedCards = listOf(card(1, "Alpha"), card(2, "Beta"))
      val repository =
        FakeLibraryRepository().apply {
          saved.value = savedCards
          emitStar = false
        }

      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()

      val state = viewModel.uiState.value
      assertEquals(Observed.Loaded(savedCards), state.saved.cards)
      assertEquals(Observed.Loading, state.star.cards)
      assertEquals(LibrarySource.SAVED, state.source)
    }

  // ---------------------------------------------------------------------------
  // 每个来源独立的搜索 / 排序 / 筛选状态
  // ---------------------------------------------------------------------------

  @Test
  fun `search sort and update filter are remembered independently per source`() =
    runTest(dispatcher) {
      val repository =
        FakeLibraryRepository().apply {
          account.value = account()
          saved.value = listOf(card(1, "Alpha", hasUpdate = true), card(2, "Beta"))
          star.value = listOf(card(3, "Gamma", starred = true), card(4, "Delta", starred = true))
        }
      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()

      // 默认：本地收藏按收藏时间降序；Star 按更新时间降序。
      assertEquals(LibrarySort(LibrarySortKey.SAVED_AT, true), viewModel.uiState.value.saved.sort)
      assertEquals(LibrarySort(LibrarySortKey.UPDATED_AT, true), viewModel.uiState.value.star.sort)

      // 在本地收藏里搜索、改排序、开“有更新”。
      viewModel.updateQuery("alpha")
      viewModel.selectSort(LibrarySortKey.STARS)
      viewModel.setUpdatesOnly(true)

      // 切到 Star：条件是干净的。
      viewModel.selectSource(LibrarySource.STAR)
      val starState = viewModel.uiState.value.star
      assertEquals("", starState.query)
      assertEquals(LibrarySort(LibrarySortKey.UPDATED_AT, true), starState.sort)
      assertFalse(starState.updatesOnly)

      // 在 Star 里搜索、按名称排序。
      viewModel.updateQuery("gamma")
      viewModel.selectSort(LibrarySortKey.NAME)

      // 切回本地收藏：之前条件仍在，且未重新进入页面。
      viewModel.selectSource(LibrarySource.SAVED)
      val savedState = viewModel.uiState.value.saved
      assertEquals("alpha", savedState.query)
      assertEquals(LibrarySort(LibrarySortKey.STARS, true), savedState.sort)
      assertTrue(savedState.updatesOnly)

      // 再切回 Star：Star 自己的条件也仍在。
      viewModel.selectSource(LibrarySource.STAR)
      val starAgain = viewModel.uiState.value.star
      assertEquals("gamma", starAgain.query)
      assertEquals(LibrarySort(LibrarySortKey.NAME, false), starAgain.sort)
      assertFalse(starAgain.updatesOnly)
    }

  @Test
  fun `selecting the current sort key twice toggles direction`() = runTest(dispatcher) {
    val viewModel = LibraryViewModel(FakeLibraryRepository())
    advanceUntilIdle()

    viewModel.selectSort(LibrarySortKey.STARS)
    assertEquals(LibrarySort(LibrarySortKey.STARS, true), viewModel.uiState.value.saved.sort)
    viewModel.selectSort(LibrarySortKey.STARS)
    assertEquals(LibrarySort(LibrarySortKey.STARS, false), viewModel.uiState.value.saved.sort)
    viewModel.selectSort(LibrarySortKey.NAME)
    assertEquals(LibrarySort(LibrarySortKey.NAME, false), viewModel.uiState.value.saved.sort)
    viewModel.selectSort(LibrarySortKey.NAME)
    assertEquals(LibrarySort(LibrarySortKey.NAME, true), viewModel.uiState.value.saved.sort)
  }

  @Test
  fun `clearFilters resets query and updatesOnly but keeps sort`() = runTest(dispatcher) {
    val viewModel = LibraryViewModel(FakeLibraryRepository())
    advanceUntilIdle()

    viewModel.selectSort(LibrarySortKey.NAME)
    viewModel.updateQuery("alpha")
    viewModel.setUpdatesOnly(true)
    viewModel.clearFilters()

    val savedState = viewModel.uiState.value.saved
    assertEquals("", savedState.query)
    assertFalse(savedState.updatesOnly)
    assertEquals(LibrarySort(LibrarySortKey.NAME, false), savedState.sort)
  }

  // ---------------------------------------------------------------------------
  // Star 登录后自动同步 / 手动强制刷新
  // ---------------------------------------------------------------------------

  @Test
  fun `guest star source never syncs and login triggers starred sync once when star source is visible`() =
    runTest(dispatcher) {
      val repository =
        FakeLibraryRepository().apply {
          account.value = null
          star.value = listOf(card(3, "Gamma", starred = true))
        }
      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()

      // 游客切到 Star：只有登录 CTA，不发起 refreshStarredRepos。
      viewModel.selectSource(LibrarySource.STAR)
      advanceUntilIdle()
      assertFalse(viewModel.uiState.value.isLoggedIn)
      assertTrue(repository.refreshStarForces.isEmpty())
      assertEquals(Observed.Loaded(listOf(card(3, "Gamma", starred = true))), viewModel.uiState.value.star.cards)

      // 登录后（仍在 Star 页）：自动 refreshStarredRepos(false) 一次。
      repository.account.value = account()
      advanceUntilIdle()
      assertTrue(viewModel.uiState.value.isLoggedIn)
      assertEquals(listOf(false), repository.refreshStarForces)

      // 重复切换来源不会重复自动同步。
      viewModel.selectSource(LibrarySource.SAVED)
      viewModel.selectSource(LibrarySource.STAR)
      advanceUntilIdle()
      assertEquals(listOf(false), repository.refreshStarForces)

      // 手动刷新：强制刷新 Star 列表，并强制检查更新。
      viewModel.onRefresh()
      advanceUntilIdle()
      assertEquals(listOf(false, true), repository.refreshStarForces)
      assertEquals(listOf(false, true), repository.refreshUpdatesForces)
    }

  @Test
  fun `login while on saved source does not sync stars until star source is opened`() =
    runTest(dispatcher) {
      val repository = FakeLibraryRepository()
      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()

      repository.account.value = account()
      advanceUntilIdle()
      assertTrue(repository.refreshStarForces.isEmpty())

      viewModel.selectSource(LibrarySource.STAR)
      advanceUntilIdle()
      assertEquals(listOf(false), repository.refreshStarForces)
    }

  @Test
  fun `logout hides star list and re-login triggers a fresh sync`() = runTest(dispatcher) {
    val repository = FakeLibraryRepository().apply { account.value = account() }
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()
    viewModel.selectSource(LibrarySource.STAR)
    advanceUntilIdle()
    assertEquals(listOf(false), repository.refreshStarForces)

    repository.account.value = null
    advanceUntilIdle()
    assertFalse(viewModel.uiState.value.isLoggedIn)

    repository.account.value = account()
    advanceUntilIdle()
    assertEquals(listOf(false, false), repository.refreshStarForces)
  }

  @Test
  fun `manual refresh on saved source forces refreshUpdates only`() = runTest(dispatcher) {
    val repository = FakeLibraryRepository()
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()
    assertEquals(listOf(false), repository.refreshUpdatesForces)

    viewModel.onRefresh()
    advanceUntilIdle()
    assertEquals(listOf(false, true), repository.refreshUpdatesForces)
    assertTrue(repository.refreshStarForces.isEmpty())

    // 游客在 Star 页点刷新（下拉）不发起任何网络请求。
    viewModel.selectSource(LibrarySource.STAR)
    viewModel.onRefresh()
    advanceUntilIdle()
    assertEquals(listOf(false, true), repository.refreshUpdatesForces)
    assertTrue(repository.refreshStarForces.isEmpty())
  }

  @Test
  fun `manual saved refresh shows update notice with current source count and consumes it`() =
    runTest(dispatcher) {
      val repository =
        FakeLibraryRepository().apply {
          saved.value = listOf(card(1, "Alpha"), card(2, "Beta"))
          star.value = listOf(card(3, "Gamma", starred = true))
          updatesResult = AppResult.Success(2)
          onRefreshUpdates = {
            saved.value =
              listOf(
                card(1, "Alpha", hasUpdate = true),
                card(2, "Beta", hasUpdate = true),
              )
            star.value = listOf(card(3, "Gamma", starred = true, hasUpdate = true))
          }
        }
      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()
      // 进入页面的自动检查不弹顶部提示。
      assertNull(viewModel.uiState.value.notice)

      viewModel.onRefresh()
      advanceUntilIdle()

      // 只统计当前 SAVED 来源的 2 个有更新项目，Star 的 1 个不混入。
      assertEquals(LibraryNotice.UpdatesAvailable(2), viewModel.uiState.value.notice)
      viewModel.onNoticeShown()
      assertNull(viewModel.uiState.value.notice)
    }

  @Test
  fun `manual refresh without updates shows Refreshed notice and consumes it`() = runTest(dispatcher) {
    val repository =
      FakeLibraryRepository().apply {
        saved.value = listOf(card(1, "Alpha"), card(2, "Beta"))
        updatesResult = AppResult.Success(0)
      }
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()
    // 进入页面的自动检查不弹顶部提示。
    assertNull(viewModel.uiState.value.notice)

    viewModel.onRefresh()
    advanceUntilIdle()

    assertEquals(LibraryNotice.Refreshed, viewModel.uiState.value.notice)
    viewModel.onNoticeShown()
    assertNull(viewModel.uiState.value.notice)
  }

  @Test
  fun `auto update check with existing updates does not show top notice`() = runTest(dispatcher) {
    val repository =
      FakeLibraryRepository().apply {
        saved.value = listOf(card(1, "Alpha", hasUpdate = true), card(2, "Beta"))
      }
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()

    assertEquals(listOf(false), repository.refreshUpdatesForces)
    assertNull(viewModel.uiState.value.notice)
  }

  // ---------------------------------------------------------------------------
  // 刷新失败：保留旧数据 + 暴露错误
  // ---------------------------------------------------------------------------

  @Test
  fun `refresh failure keeps cached saved cards and exposes error until next successful refresh`() =
    runTest(dispatcher) {
      val savedCards = listOf(card(1, "Alpha"), card(2, "Beta", hasUpdate = true))
      val repository =
        FakeLibraryRepository().apply {
          saved.value = savedCards
          updatesResult = AppResult.Failure(AppError.Offline)
        }
      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()

      val failedState = viewModel.uiState.value
      assertEquals(Observed.Loaded(savedCards), failedState.saved.cards)
      assertEquals(AppError.Offline, failedState.refreshError)
      assertFalse(failedState.isRefreshing)

      repository.updatesResult = AppResult.Success(2)
      viewModel.onRefresh()
      advanceUntilIdle()

      val recoveredState = viewModel.uiState.value
      assertEquals(Observed.Loaded(savedCards), recoveredState.saved.cards)
      assertNull(recoveredState.refreshError)
      assertFalse(recoveredState.isRefreshing)
      assertEquals(listOf(false, true), repository.refreshUpdatesForces)
    }

  @Test
  fun `star sync failure keeps star cache and surfaces unauthorized error`() = runTest(dispatcher) {
    val starCards = listOf(card(3, "Gamma", starred = true))
    val repository =
      FakeLibraryRepository().apply {
        account.value = account()
        star.value = starCards
        starResult = AppResult.Failure(AppError.Unauthorized)
      }
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()
    viewModel.selectSource(LibrarySource.STAR)
    advanceUntilIdle()

    val state = viewModel.uiState.value
    assertEquals(Observed.Loaded(starCards), state.star.cards)
    assertEquals(AppError.Unauthorized, state.refreshError)
    assertEquals(listOf(false), repository.refreshStarForces)
  }

  @Test
  fun `timeout and unknown failures are exposed without clearing data`() = runTest(dispatcher) {
    val savedCards = listOf(card(1, "Alpha"))
    val repository =
      FakeLibraryRepository().apply {
        saved.value = savedCards
        updatesResult = AppResult.Failure(AppError.Timeout)
      }
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()
    assertEquals(AppError.Timeout, viewModel.uiState.value.refreshError)
    assertEquals(Observed.Loaded(savedCards), viewModel.uiState.value.saved.cards)

    repository.updatesResult = AppResult.Failure(AppError.Unknown(RuntimeException("boom")))
    viewModel.onRefresh()
    advanceUntilIdle()
    assertTrue(viewModel.uiState.value.refreshError is AppError.Unknown)
    assertEquals(Observed.Loaded(savedCards), viewModel.uiState.value.saved.cards)
  }

  @Test
  fun `manual refresh failure on star source after successful star sync still reports update failure`() =
    runTest(dispatcher) {
      val repository =
        FakeLibraryRepository().apply {
          account.value = account()
          star.value = listOf(card(3, "Gamma", starred = true))
        }
      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()
      viewModel.selectSource(LibrarySource.STAR)
      advanceUntilIdle()

      repository.updatesResult = AppResult.Failure(AppError.RateLimited())
      viewModel.onRefresh()
      advanceUntilIdle()

      assertTrue(viewModel.uiState.value.refreshError is AppError.RateLimited)
      assertEquals(listOf(false, true), repository.refreshStarForces)
      assertEquals(Observed.Loaded(listOf(card(3, "Gamma", starred = true))), viewModel.uiState.value.star.cards)
    }

  // ---------------------------------------------------------------------------
  // 书签切换（setSaved）
  // ---------------------------------------------------------------------------

  @Test
  fun `toggleSaved calls setSaved with inverted state and shows a notice on failure`() =
    runTest(dispatcher) {
      val savedCard = card(1, "Alpha", saved = true)
      val repository =
        FakeLibraryRepository().apply {
          saved.value = listOf(savedCard)
          setSavedResult = AppResult.Failure(AppError.Offline)
        }
      val viewModel = LibraryViewModel(repository)
      advanceUntilIdle()

      viewModel.toggleSaved(savedCard)
      advanceUntilIdle()

      assertEquals(listOf(1L to false), repository.setSavedCalls)
      assertEquals(LibraryNotice.SaveFailed, viewModel.uiState.value.notice)

      viewModel.onNoticeShown()
      assertNull(viewModel.uiState.value.notice)

      // Star 来源下取消本地收藏：同样调用 setSaved(id, false)。
      repository.setSavedResult = AppResult.Success(Unit)
      val starCard = card(3, "Gamma", saved = true, starred = true)
      repository.star.value = listOf(starCard)
      repository.account.value = account()
      viewModel.selectSource(LibrarySource.STAR)
      advanceUntilIdle()
      viewModel.toggleSaved(starCard)
      advanceUntilIdle()

      assertEquals(listOf(1L to false, 3L to false), repository.setSavedCalls)
      assertNull(viewModel.uiState.value.notice)
    }

  // ---------------------------------------------------------------------------
  // 观察 Flow 失败后的重试
  // ---------------------------------------------------------------------------

  @Test
  fun `retryLoad resubscribes a failed account flow and forces refresh`() = runTest(dispatcher) {
    val savedCards = listOf(card(1, "Alpha"))
    val repository =
      FakeLibraryRepository().apply {
        accountFailuresRemaining = 1
        account.value = account()
        saved.value = savedCards
      }
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()

    assertEquals(Observed.Failed(AppError.Offline), viewModel.uiState.value.account)
    assertEquals(Observed.Loaded(savedCards), viewModel.uiState.value.saved.cards)
    assertFalse(viewModel.uiState.value.isLoggedIn)

    viewModel.retryLoad()
    advanceUntilIdle()

    assertEquals(Observed.Loaded(account()), viewModel.uiState.value.account)
    assertTrue(viewModel.uiState.value.isLoggedIn)
    assertEquals(Observed.Loaded(savedCards), viewModel.uiState.value.saved.cards)
    assertEquals(listOf(false, true), repository.refreshUpdatesForces)
  }

  @Test
  fun `toggleSaved on unsaved star card saves it locally`() = runTest(dispatcher) {
    val repository =
      FakeLibraryRepository().apply {
        account.value = account()
        star.value = listOf(card(3, "Gamma", saved = false, starred = true))
      }
    val viewModel = LibraryViewModel(repository)
    advanceUntilIdle()
    viewModel.selectSource(LibrarySource.STAR)
    advanceUntilIdle()

    viewModel.toggleSaved(card(3, "Gamma", saved = false, starred = true))
    advanceUntilIdle()
    assertEquals(listOf(3L to true), repository.setSavedCalls)
  }
}
