package com.gitnote.app.feature.profile

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.CacheStats
import com.gitnote.app.core.model.HistoryItem
import com.gitnote.app.core.model.ReadmePreloadProgress
import com.gitnote.app.core.model.ReadmePreloadSummary
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.Repository
import com.gitnote.app.domain.repository.DemoDataActions
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ProfileViewModel 状态测试：合并 Flow、缓存统计、二次确认、取消无副作用、
 * 演示数据可用性和记录浏览历史开关。全部使用 FakeGitNoteRepository 子类，不依赖 Android。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ProfileViewModelTest {

  private fun profileTest(block: suspend TestScope.() -> Unit) = runTest {
    Dispatchers.setMain(StandardTestDispatcher(testScheduler))
    try {
      block()
    } finally {
      Dispatchers.resetMain()
    }
  }

  @Test
  fun `merges account counts settings and cache stats`() = profileTest {
    val repo =
      ProfileFakeRepository().apply {
        account.value = testAccount()
        saved.value = listOf(testCard(1), testCard(2))
        history.value = listOf(testHistory(1), testHistory(2), testHistory(3))
        hidden.value = listOf(testCard(4))
        starred.value = listOf(testCard(5), testCard(6), testCard(7), testCard(8))
        settings.value =
          AppSettings(recordHistory = false, model = "deepseek-chat", keyConfigured = true)
        statsResult =
          AppResult.Success(
            CacheStats(
              cachedRepos = 12,
              readmeCount = 3,
              aiResultCount = 5,
              searchPageCount = 2,
              databaseBytes = 41_943_040L,
            ),
          )
      }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    val state = vm.uiState.value
    assertEquals("linyu", state.account?.login)
    assertEquals(2, state.savedCount)
    assertEquals(3, state.historyCount)
    assertEquals(1, state.hiddenCount)
    assertEquals(4, state.starCount)
    assertEquals(5, state.aiCacheCount)
    assertEquals("deepseek-chat", state.settings.model)
    assertFalse(state.settings.recordHistory)
    assertEquals(41_943_040L, state.cacheStats?.databaseBytes)
    assertEquals(1, repo.statsCalls)
    assertFalse(state.statsLoading)
    assertNull(state.statsError)
    assertNull(state.busy)
    assertFalse(state.demoAvailable)
    assertNull(state.pendingConfirmation)
    assertNull(state.notice)
  }

  @Test
  fun `clear cache waits for confirmation then reloads stats`() = profileTest {
    val repo =
      ProfileFakeRepository().apply {
        statsResult = AppResult.Success(CacheStats(aiResultCount = 4, databaseBytes = 1_000L))
      }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()
    assertEquals(1, repo.statsCalls)

    vm.requestClearCache()
    runCurrent()
    assertEquals(ProfileConfirmation.CLEAR_CACHE, vm.uiState.value.pendingConfirmation)
    assertEquals(0, repo.clearCachesCalls)
    assertNull(vm.uiState.value.notice)

    repo.statsResult = AppResult.Success(CacheStats(aiResultCount = 0, databaseBytes = 512L))
    vm.confirmConfirmation()
    runCurrent()

    val state = vm.uiState.value
    assertEquals(1, repo.clearCachesCalls)
    assertEquals(2, repo.statsCalls)
    assertEquals(ProfileNotice.CacheCleared, state.notice)
    assertNull(state.pendingConfirmation)
    assertNull(state.busy)
    assertEquals(0, state.aiCacheCount)
    assertEquals(512L, state.cacheStats?.databaseBytes)
  }

  @Test
  fun `cancelling confirmation leaves data untouched`() = profileTest {
    val repo = ProfileFakeRepository()
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.requestClearCache()
    vm.cancelConfirmation()
    runCurrent()
    assertEquals(0, repo.clearCachesCalls)
    assertEquals(1, repo.statsCalls)
    assertNull(vm.uiState.value.pendingConfirmation)
    assertNull(vm.uiState.value.notice)

    vm.requestClearPersonalData()
    vm.cancelConfirmation()
    runCurrent()
    assertEquals(0, repo.clearPersonalCalls)
    assertNull(vm.uiState.value.pendingConfirmation)
    assertNull(vm.uiState.value.notice)
  }

  @Test
  fun `clear cache failure surfaces error and closes confirmation`() = profileTest {
    val repo =
      ProfileFakeRepository().apply { clearCachesResult = AppResult.Failure(AppError.Offline) }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.requestClearCache()
    vm.confirmConfirmation()
    runCurrent()

    val state = vm.uiState.value
    assertEquals(ProfileNotice.Error(AppError.Offline), state.notice)
    assertNull(state.pendingConfirmation)
    assertNull(state.busy)
    assertEquals(1, repo.clearCachesCalls)
    assertEquals(1, repo.statsCalls)
  }

  @Test
  fun `clear personal data runs only after confirmation and reloads stats`() = profileTest {
    val repo =
      ProfileFakeRepository().apply {
        statsResult = AppResult.Success(CacheStats(aiResultCount = 3, databaseBytes = 2_048L))
      }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.requestClearPersonalData()
    runCurrent()
    assertEquals(ProfileConfirmation.CLEAR_PERSONAL_DATA, vm.uiState.value.pendingConfirmation)
    assertEquals(0, repo.clearPersonalCalls)
    assertNull(vm.uiState.value.notice)

    vm.confirmConfirmation()
    runCurrent()
    val state = vm.uiState.value
    assertEquals(1, repo.clearPersonalCalls)
    assertEquals(2, repo.statsCalls)
    assertEquals(ProfileNotice.PersonalDataCleared, state.notice)
    assertNull(state.pendingConfirmation)
    assertNull(state.busy)
  }

  @Test
  fun `clear personal data failure surfaces error notice`() = profileTest {
    val repo =
      ProfileFakeRepository().apply {
        clearPersonalResult = AppResult.Failure(AppError.Timeout)
      }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.requestClearPersonalData()
    vm.confirmConfirmation()
    runCurrent()

    val state = vm.uiState.value
    assertEquals(ProfileNotice.Error(AppError.Timeout), state.notice)
    assertNull(state.pendingConfirmation)
    assertNull(state.busy)
    assertEquals(1, repo.clearPersonalCalls)
  }

  @Test
  fun `operations are ignored while a clear is in flight`() = profileTest {
    val gate = CompletableDeferred<AppResult<Unit>>()
    val repo = ProfileFakeRepository().apply { clearCachesGate = gate }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.requestClearCache()
    vm.confirmConfirmation()
    runCurrent()
    assertEquals(ProfileBusy.CLEAR_CACHE, vm.uiState.value.busy)
    assertEquals(ProfileConfirmation.CLEAR_CACHE, vm.uiState.value.pendingConfirmation)

    vm.cancelConfirmation()
    vm.confirmConfirmation()
    vm.requestClearPersonalData()
    vm.requestClearCache()
    vm.refreshStats()
    runCurrent()

    assertEquals(1, repo.clearCachesCalls)
    assertEquals(0, repo.clearPersonalCalls)
    assertEquals(ProfileConfirmation.CLEAR_CACHE, vm.uiState.value.pendingConfirmation)
    assertEquals(ProfileBusy.CLEAR_CACHE, vm.uiState.value.busy)
    assertEquals(1, repo.statsCalls)

    gate.complete(AppResult.Success(Unit))
    runCurrent()
    assertEquals(ProfileNotice.CacheCleared, vm.uiState.value.notice)
    assertNull(vm.uiState.value.busy)
    assertNull(vm.uiState.value.pendingConfirmation)
    assertEquals(2, repo.statsCalls)
  }

  @Test
  fun `record history toggle delegates to repository and follows settings flow`() = profileTest {
    val repo = ProfileFakeRepository()
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()
    assertTrue(vm.uiState.value.settings.recordHistory)

    vm.setRecordHistory(false)
    runCurrent()
    assertEquals(listOf(false), repo.recordHistoryCalls)
    assertFalse(vm.uiState.value.settings.recordHistory)
    assertFalse(vm.uiState.value.historyTogglePending)
    assertNull(vm.uiState.value.notice)

    // 仓库 Flow 已是新值：重复设置不再写库。
    vm.setRecordHistory(false)
    runCurrent()
    assertEquals(listOf(false), repo.recordHistoryCalls)
  }

  @Test
  fun `debug log toggle delegates to repository and follows settings flow`() = profileTest {
    val repo = ProfileFakeRepository()
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()
    assertFalse(vm.uiState.value.settings.debugLoggingEnabled)

    vm.setDebugLoggingEnabled(true)
    runCurrent()

    assertEquals(listOf(true), repo.debugLoggingCalls)
    assertTrue(vm.uiState.value.settings.debugLoggingEnabled)
    assertFalse(vm.uiState.value.debugLogTogglePending)
    assertNull(vm.uiState.value.notice)

    vm.setDebugLoggingEnabled(true)
    runCurrent()
    assertEquals(listOf(true), repo.debugLoggingCalls)
  }

  @Test
  fun `debug log toggle failure surfaces error without flipping setting`() = profileTest {
    val repo = ProfileFakeRepository().apply { setDebugLoggingError = AppError.Offline }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.setDebugLoggingEnabled(true)
    runCurrent()

    assertFalse(vm.uiState.value.settings.debugLoggingEnabled)
    assertEquals(ProfileNotice.Error(AppError.Offline), vm.uiState.value.notice)
    assertFalse(vm.uiState.value.debugLogTogglePending)
  }

  @Test
  fun `record history failure surfaces error without flipping settings`() = profileTest {
    val repo = ProfileFakeRepository().apply { setRecordHistoryError = AppError.Offline }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.setRecordHistory(false)
    runCurrent()

    assertTrue(vm.uiState.value.settings.recordHistory)
    assertEquals(ProfileNotice.Error(AppError.Offline), vm.uiState.value.notice)
    assertFalse(vm.uiState.value.historyTogglePending)

    vm.dismissNotice()
    assertNull(vm.uiState.value.notice)
  }

  @Test
  fun `demo section is unavailable without available demo actions`() = profileTest {
    val unavailable = FakeDemoDataActions(available = false)
    val vm = ProfileViewModel(ProfileFakeRepository(), demoData = unavailable)
    runCurrent()
    assertFalse(vm.uiState.value.demoAvailable)

    vm.loadDemoData()
    vm.requestClearDemoData()
    vm.confirmConfirmation()
    runCurrent()
    assertEquals(0, unavailable.loadCalls)
    assertEquals(0, unavailable.clearCalls)
    assertNull(vm.uiState.value.pendingConfirmation)
    assertNull(vm.uiState.value.notice)

    val noDemoVm = ProfileViewModel(ProfileFakeRepository(), demoData = null)
    runCurrent()
    assertFalse(noDemoVm.uiState.value.demoAvailable)
    noDemoVm.loadDemoData()
    noDemoVm.requestClearDemoData()
    noDemoVm.confirmConfirmation()
    runCurrent()
    assertNull(noDemoVm.uiState.value.notice)
    assertNull(noDemoVm.uiState.value.pendingConfirmation)
  }

  @Test
  fun `demo load and clear call actions and reload stats`() = profileTest {
    val demo = FakeDemoDataActions(available = true)
    val repo = ProfileFakeRepository()
    val vm = ProfileViewModel(repo, demo)
    runCurrent()
    assertTrue(vm.uiState.value.demoAvailable)

    vm.loadDemoData()
    runCurrent()
    assertEquals(1, demo.loadCalls)
    assertEquals(ProfileNotice.DemoDataLoaded, vm.uiState.value.notice)
    assertEquals(2, repo.statsCalls)
    assertNull(vm.uiState.value.busy)
    vm.dismissNotice()

    vm.requestClearDemoData()
    runCurrent()
    assertEquals(ProfileConfirmation.CLEAR_DEMO_DATA, vm.uiState.value.pendingConfirmation)
    assertEquals(0, demo.clearCalls)

    vm.confirmConfirmation()
    runCurrent()
    assertEquals(1, demo.clearCalls)
    assertEquals(ProfileNotice.DemoDataCleared, vm.uiState.value.notice)
    assertNull(vm.uiState.value.pendingConfirmation)
    assertEquals(3, repo.statsCalls)
  }

  @Test
  fun `demo action failures surface error notice`() = profileTest {
    val demo =
      FakeDemoDataActions(available = true).apply {
        loadResult = AppResult.Failure(AppError.Offline)
        clearResult = AppResult.Failure(AppError.Timeout)
      }
    val repo = ProfileFakeRepository()
    val vm = ProfileViewModel(repo, demo)
    runCurrent()

    vm.loadDemoData()
    runCurrent()
    assertEquals(ProfileNotice.Error(AppError.Offline), vm.uiState.value.notice)
    assertNull(vm.uiState.value.busy)
    assertEquals(1, repo.statsCalls)
    vm.dismissNotice()

    vm.requestClearDemoData()
    vm.confirmConfirmation()
    runCurrent()
    assertEquals(ProfileNotice.Error(AppError.Timeout), vm.uiState.value.notice)
    assertNull(vm.uiState.value.pendingConfirmation)
    assertEquals(1, repo.statsCalls)
  }

  @Test
  fun `preload streams progress then stores summary and reloads stats`() = profileTest {
    val summary =
      ReadmePreloadSummary(
        selected = 2,
        processed = 2,
        readmesLoaded = 1,
        readmesMissing = 1,
        imagesPrefetched = 3,
      )
    val repo =
      ProfileFakeRepository().apply {
        preloadProgress =
          listOf(
            ReadmePreloadProgress(0, 2, "owner/a"),
            ReadmePreloadProgress(1, 2, null),
          )
        preloadResult = AppResult.Success(summary)
      }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.preloadReadmes()
    runCurrent()

    val state = vm.uiState.value
    assertEquals(1, repo.preloadCalls)
    assertEquals(summary, state.preloadSummary)
    assertNull(state.preloadProgress)
    assertNull(state.preloadError)
    assertNull(state.busy)
    assertEquals(2, repo.statsCalls)
  }

  @Test
  fun `preload is exclusive while in flight and exposes repository failure`() = profileTest {
    val gate = CompletableDeferred<AppResult<ReadmePreloadSummary>>()
    val repo = ProfileFakeRepository().apply { preloadGate = gate }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    vm.preloadReadmes()
    runCurrent()
    assertEquals(ProfileBusy.PRELOAD, vm.uiState.value.busy)
    vm.preloadReadmes()
    vm.refreshStats()
    vm.requestClearCache()
    runCurrent()
    assertEquals(1, repo.preloadCalls)
    assertEquals(ProfileBusy.PRELOAD, vm.uiState.value.busy)
    assertNull(vm.uiState.value.pendingConfirmation)

    gate.complete(AppResult.Failure(AppError.Offline))
    runCurrent()
    assertNull(vm.uiState.value.busy)
    assertNull(vm.uiState.value.preloadProgress)
    assertEquals(AppError.Offline, vm.uiState.value.preloadError)
    assertNull(vm.uiState.value.preloadSummary)
  }

  @Test
  fun `stats failure exposes inline error and refresh recovers`() = profileTest {
    val repo =
      ProfileFakeRepository().apply { statsResult = AppResult.Failure(AppError.Offline) }
    val vm = ProfileViewModel(repo, demoData = null)
    runCurrent()

    assertEquals(AppError.Offline, vm.uiState.value.statsError)
    assertNull(vm.uiState.value.cacheStats)
    assertNull(vm.uiState.value.notice)
    assertFalse(vm.uiState.value.statsLoading)

    repo.statsResult = AppResult.Success(CacheStats(aiResultCount = 2, databaseBytes = 4_096L))
    vm.refreshStats()
    runCurrent()

    assertNull(vm.uiState.value.statsError)
    assertEquals(2, vm.uiState.value.aiCacheCount)
    assertEquals(4_096L, vm.uiState.value.cacheStats?.databaseBytes)
    assertEquals(2, repo.statsCalls)
  }
}

private class ProfileFakeRepository : FakeGitNoteRepository() {
  val account = MutableStateFlow<Account?>(null)
  val saved = MutableStateFlow<List<RepoCard>>(emptyList())
  val history = MutableStateFlow<List<HistoryItem>>(emptyList())
  val settings = MutableStateFlow(AppSettings())
  val hidden = MutableStateFlow<List<RepoCard>>(emptyList())
  val starred = MutableStateFlow<List<RepoCard>>(emptyList())

  var statsResult: AppResult<CacheStats> = AppResult.Success(CacheStats())
  var statsCalls = 0

  var clearCachesResult: AppResult<Unit> = AppResult.Success(Unit)
  var clearCachesCalls = 0
  var clearCachesGate: CompletableDeferred<AppResult<Unit>>? = null

  var clearPersonalResult: AppResult<Unit> = AppResult.Success(Unit)
  var clearPersonalCalls = 0

  val recordHistoryCalls = mutableListOf<Boolean>()
  var setRecordHistoryError: AppError? = null
  val debugLoggingCalls = mutableListOf<Boolean>()
  var setDebugLoggingError: AppError? = null

  var preloadCalls = 0
  var preloadProgress: List<ReadmePreloadProgress> = emptyList()
  var preloadResult: AppResult<ReadmePreloadSummary> = AppResult.Success(ReadmePreloadSummary())
  var preloadGate: CompletableDeferred<AppResult<ReadmePreloadSummary>>? = null

  override fun observeAccount(): Flow<Account?> = account

  override fun observeSavedRepos(): Flow<List<RepoCard>> = saved

  override fun observeHistory(): Flow<List<HistoryItem>> = history

  override fun observeSettings(): Flow<AppSettings> = settings

  override fun observeHiddenRepos(): Flow<List<RepoCard>> = hidden

  override fun observeStarRepos(): Flow<List<RepoCard>> = starred

  override suspend fun cacheStats(): AppResult<CacheStats> {
    statsCalls++
    return statsResult
  }

  override suspend fun clearCaches(): AppResult<Unit> {
    clearCachesCalls++
    val gate = clearCachesGate
    return if (gate != null) gate.await() else clearCachesResult
  }

  override suspend fun clearPersonalData(): AppResult<Unit> {
    clearPersonalCalls++
    return clearPersonalResult
  }

  override suspend fun preloadReadmesAndImages(
    onProgress: (ReadmePreloadProgress) -> Unit,
  ): AppResult<ReadmePreloadSummary> {
    preloadCalls++
    preloadProgress.forEach(onProgress)
    val gate = preloadGate
    return if (gate != null) gate.await() else preloadResult
  }

  override suspend fun setRecordHistory(enabled: Boolean) {
    recordHistoryCalls += enabled
    setRecordHistoryError?.let { throw it }
    settings.value = settings.value.copy(recordHistory = enabled)
  }

  override suspend fun setDebugLoggingEnabled(enabled: Boolean) {
    debugLoggingCalls += enabled
    setDebugLoggingError?.let { throw it }
    settings.value = settings.value.copy(debugLoggingEnabled = enabled)
  }
}

private class FakeDemoDataActions(
  override val available: Boolean,
) : DemoDataActions {
  var loadCalls = 0
  var clearCalls = 0
  var loadResult: AppResult<Unit> = AppResult.Success(Unit)
  var clearResult: AppResult<Unit> = AppResult.Success(Unit)

  override suspend fun loadDemoData(): AppResult<Unit> {
    loadCalls++
    return loadResult
  }

  override suspend fun clearDemoData(): AppResult<Unit> {
    clearCalls++
    return clearResult
  }
}

private fun testAccount(login: String = "linyu") =
  Account(
    githubUserId = 42L,
    login = login,
    displayName = "林屿",
    avatarUrl = null,
    scopes = "public_repo",
    authenticatedAt = 1L,
    lastCheckedAt = 2L,
  )

private fun testRepo(id: Long) =
  Repository(
    id = id,
    fullName = "owner/repo-$id",
    ownerLogin = "owner",
    name = "repo-$id",
    description = "description $id",
    language = "Kotlin",
    stars = 10L + id,
    forks = 1L,
    topics = emptyList(),
    defaultBranch = "main",
    htmlUrl = "https://github.com/owner/repo-$id",
    licenseSpdx = null,
    isArchived = false,
    coverUrl = null,
    pushedAt = null,
    createdAt = null,
    updatedAt = null,
    fetchedAt = 0L,
  )

private fun testCard(id: Long) = RepoCard(repo = testRepo(id), saved = true)

private fun testHistory(id: Long) =
  HistoryItem(repo = testRepo(id), lastViewedAt = id * 1_000L, viewCount = 1)
