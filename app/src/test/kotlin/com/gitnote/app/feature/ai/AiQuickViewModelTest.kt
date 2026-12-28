package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.CachedAiSummary
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.SummaryFreshness
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * AI 速览页 ViewModel 行为测试：本地优先、无自动 AI 调用、后台新鲜度提示、
 * 重新分析保留旧结果并绕过缓存、失败/取消/关闭的竞态处理。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AiQuickViewModelTest {

  private val dispatcher = StandardTestDispatcher()

  @Before
  fun setUp() {
    Dispatchers.setMain(dispatcher)
  }

  @After
  fun tearDown() {
    Dispatchers.resetMain()
  }

  private class FakeQuickRepository : FakeGitNoteRepository() {
    val settings = MutableStateFlow(AppSettings(keyConfigured = true, model = "deepseek-chat"))
    val detail = MutableStateFlow<RepoDetail?>(RepoDetail(repo = aiTestRepo(name = "alpine")))
    var latest: AppResult<CachedAiSummary?> = AppResult.Success(null)
    var generateResult: AppResult<AiResult> =
      AppResult.Success(AiResult("## 速览\n\n- 要点", cached = false))
    var freshness: AppResult<SummaryFreshness> = AppResult.Success(SummaryFreshness())
    var regenerateResult: AppResult<AiResult> =
      AppResult.Success(AiResult("## 重新分析\n\n- 新结果", cached = false))
    var latestGate: CompletableDeferred<Unit>? = null
    var generateGate: CompletableDeferred<Unit>? = null
    var freshnessGate: CompletableDeferred<Unit>? = null
    var regenerateGate: CompletableDeferred<Unit>? = null
    var latestCalls = 0
    var generateCalls = 0
    var freshnessCalls = 0
    var regenerateCalls = 0
    var lastTask: AiTask? = null
    var lastRepoId: Long? = null
    var lastForceReadmeRefresh: Boolean? = null
    var lastFreshnessSummary: CachedAiSummary? = null
    var generateCancelled = false
    var regenerateCancelled = false
    val generateStarted = CompletableDeferred<Unit>()
    val regenerateStarted = CompletableDeferred<Unit>()

    override fun observeSettings(): Flow<AppSettings> = settings

    override fun observeRepoDetail(repoId: Long): Flow<RepoDetail?> = detail

    override suspend fun latestCachedSummary(repoId: Long): AppResult<CachedAiSummary?> {
      latestCalls++
      lastRepoId = repoId
      latestGate?.await()
      return latest
    }

    override suspend fun generateAi(task: AiTask, repoId: Long): AppResult<AiResult> {
      generateCalls++
      lastTask = task
      lastRepoId = repoId
      generateStarted.complete(Unit)
      try {
        generateGate?.await()
      } catch (e: CancellationException) {
        generateCancelled = true
        throw e
      }
      return generateResult
    }

    override suspend fun checkSummaryFreshness(
      repoId: Long,
      cached: CachedAiSummary,
    ): AppResult<SummaryFreshness> {
      freshnessCalls++
      lastFreshnessSummary = cached
      freshnessGate?.await()
      return freshness
    }

    override suspend fun regenerateSummary(
      repoId: Long,
      forceReadmeRefresh: Boolean,
    ): AppResult<AiResult> {
      regenerateCalls++
      lastForceReadmeRefresh = forceReadmeRefresh
      regenerateStarted.complete(Unit)
      try {
        regenerateGate?.await()
      } catch (e: CancellationException) {
        regenerateCancelled = true
        throw e
      }
      return regenerateResult
    }
  }

  private fun FakeQuickRepository.viewModel() = AiQuickViewModel(this, AI_TEST_REPO_ID)

  private fun summary(
    output: String = "# 已缓存速览",
    readmeSha: String = "a".repeat(40),
    model: String = "deepseek-chat",
    targetLanguage: String = "zh-CN",
    configMatchesCurrent: Boolean = true,
    createdAt: Long = 1_700_000_000_000L,
    cacheKey: String = "key-" + output.hashCode(),
    cached: Boolean = true,
  ): CachedAiSummary =
    CachedAiSummary(
      cacheKey = cacheKey,
      result = AiResult(output, cached = cached),
      readmeSha = readmeSha,
      model = model,
      targetLanguage = targetLanguage,
      provider = "deepseek",
      endpointFingerprint = "endpoint",
      promptVersion = 1,
      preprocessVersion = 1,
      createdAt = createdAt,
      configMatchesCurrent = configMatchesCurrent,
    )

  @Test
  fun openedLoadsLocalSummaryImmediatelyAndChecksFreshnessWithoutCallingAi() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val cached = summary()
    repo.latest = AppResult.Success(cached)
    repo.freshness = AppResult.Success(SummaryFreshness())

    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiQuickPhase.Ready(cached.result, fromCache = true), state.phase)
    assertEquals(cached, state.summary)
    assertEquals(AiFreshnessStatus.FRESH, state.freshness.status)
    assertFalse(state.freshness.checking)
    assertNull(state.usageNotice)
    assertEquals("alpine", state.repoName)
    assertTrue(state.keyConfigured)
    assertEquals("deepseek-chat", state.model)
    assertEquals(1, repo.latestCalls)
    assertEquals(1, repo.freshnessCalls)
    assertEquals(cached, repo.lastFreshnessSummary)
    assertEquals(0, repo.generateCalls)
    assertEquals(AI_TEST_REPO_ID, repo.lastRepoId)
  }

  @Test
  fun emptyLocalShowsIdleAndDoesNotCallAiOrGithub() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertNull(vm.state.value.summary)
    assertEquals(1, repo.latestCalls)
    assertEquals(0, repo.freshnessCalls)
    assertEquals(0, repo.generateCalls)
  }

  @Test
  fun staleReadmeMarksYellowReasonButKeepsOldResultVisible() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val cached = summary()
    repo.latest = AppResult.Success(cached)
    repo.freshness = AppResult.Success(SummaryFreshness(readmeChanged = true))

    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiQuickPhase.Ready(cached.result, fromCache = true), state.phase)
    assertEquals(AiFreshnessStatus.STALE, state.freshness.status)
    assertTrue(state.freshness.isStale)
    assertTrue(state.freshness.readmeChanged)
    assertFalse(state.freshness.configChanged)
    assertNull(state.freshness.remoteError)
    assertEquals(0, repo.generateCalls)
  }

  @Test
  fun changedConfigAloneMarksStaleWithConfigReason() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val cached = summary(model = "old-model", configMatchesCurrent = false)
    repo.latest = AppResult.Success(cached)
    repo.freshness = AppResult.Success(SummaryFreshness(configChanged = true))

    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    val freshness = vm.state.value.freshness
    assertEquals(AiFreshnessStatus.STALE, freshness.status)
    assertFalse(freshness.readmeChanged)
    assertTrue(freshness.configChanged)
  }

  @Test
  fun remoteCheckErrorIsUnknownNotStale() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val cached = summary()
    repo.latest = AppResult.Success(cached)
    repo.freshness = AppResult.Success(SummaryFreshness(remoteError = AppError.Offline))

    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiQuickPhase.Ready(cached.result, fromCache = true), state.phase)
    assertEquals(AiFreshnessStatus.UNKNOWN, state.freshness.status)
    assertFalse(state.freshness.isStale)
    assertEquals(AppError.Offline, state.freshness.remoteError)
  }

  @Test
  fun freshnessCheckFailureIsUnknownAndRetryCanRecover() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val cached = summary()
    repo.latest = AppResult.Success(cached)
    repo.freshness = AppResult.Failure(AppError.Timeout)

    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(AiFreshnessStatus.UNKNOWN, vm.state.value.freshness.status)
    assertEquals(AppError.Timeout, vm.state.value.freshness.remoteError)
    assertEquals(1, repo.freshnessCalls)

    repo.freshness = AppResult.Success(SummaryFreshness())
    vm.retryFreshness()
    advanceUntilIdle()
    assertEquals(AiFreshnessStatus.FRESH, vm.state.value.freshness.status)
    assertEquals(2, repo.freshnessCalls)
    assertEquals(0, repo.generateCalls)
  }

  @Test
  fun replacementSummaryForNewReadmeSwitchesAutomatically() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val old = summary(output = "# 旧摘要")
    val newer = summary(output = "# 新摘要", readmeSha = "b".repeat(40), cacheKey = "new-key")
    repo.latest = AppResult.Success(old)
    repo.freshness =
      AppResult.Success(SummaryFreshness(readmeChanged = true, replacement = newer))

    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiQuickPhase.Ready(newer.result, fromCache = true), state.phase)
    assertEquals(newer, state.summary)
    assertEquals(AiFreshnessStatus.FRESH, state.freshness.status)
    assertEquals(0, repo.generateCalls)
  }

  @Test
  fun cacheFailureIsRetryableByRecheckingLocal() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.latest = AppResult.Failure(AppError.Timeout)
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(
      AiQuickPhase.Failed(AppError.Timeout, AiQuickRetry.CHECK_CACHE),
      vm.state.value.phase,
    )

    vm.generate()
    advanceUntilIdle()
    assertEquals(0, repo.generateCalls)
    assertEquals(1, repo.latestCalls)

    val cached = summary("重试后命中缓存")
    repo.latest = AppResult.Success(cached)
    vm.checkCache()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Ready(cached.result, fromCache = true), vm.state.value.phase)
    assertEquals(2, repo.latestCalls)
    assertEquals(0, repo.generateCalls)
  }

  @Test
  fun cacheMissWaitsForExplicitClickAndLoadsGeneratedMetadata() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertEquals(0, repo.generateCalls)

    val generated = summary("## 速览\n\n- 要点", configMatchesCurrent = true)
    repo.latest = AppResult.Success(generated)
    vm.generate()
    assertEquals(AiQuickPhase.Generating, vm.state.value.phase)
    advanceUntilIdle()

    val state = vm.state.value
    val ready = state.phase as AiQuickPhase.Ready
    assertEquals("## 速览\n\n- 要点", ready.result.output)
    assertFalse(ready.fromCache)
    assertEquals(generated, state.summary)
    assertEquals(AiFreshnessStatus.FRESH, state.freshness.status)
    assertEquals(1, repo.generateCalls)
    assertEquals(AiTask.README_SUMMARY, repo.lastTask)
    assertEquals(AI_TEST_REPO_ID, repo.lastRepoId)
  }

  @Test
  fun missingKeyDoesNotAllowGenerate() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.settings.value = AppSettings(keyConfigured = false, model = "deepseek-chat")
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertFalse(vm.state.value.keyConfigured)
    vm.generate()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertEquals(0, repo.generateCalls)
  }

  @Test
  fun generateFailureExposesRetryableErrorAndRetryCallsGenerateAgain() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.generateResult = AppResult.Failure(AppError.Offline)
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    vm.generate()
    advanceUntilIdle()
    assertEquals(
      AiQuickPhase.Failed(AppError.Offline, AiQuickRetry.GENERATE),
      vm.state.value.phase,
    )
    assertEquals(1, repo.generateCalls)

    repo.generateResult = AppResult.Success(AiResult("恢复后的速览", cached = false))
    vm.generate()
    advanceUntilIdle()
    val ready = vm.state.value.phase as AiQuickPhase.Ready
    assertEquals("恢复后的速览", ready.result.output)
    assertEquals(2, repo.generateCalls)
  }

  @Test
  fun cancelCancelsInFlightGenerationAndIgnoresLateResult() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val gate = CompletableDeferred<Unit>()
    repo.generateGate = gate
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    vm.generate()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Generating, vm.state.value.phase)
    assertTrue(repo.generateStarted.isCompleted)

    vm.cancel()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertTrue("取消应取消在途协程", repo.generateCancelled)

    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertEquals(1, repo.generateCalls)
  }

  @Test
  fun closingPageCancelsInFlightGeneration() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.generateGate = CompletableDeferred()
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    vm.generate()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Generating, vm.state.value.phase)

    vm.onClosed()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertTrue(repo.generateCancelled)
  }

  @Test
  fun reanalyzeKeepsOldResultWhileRunningThenReplacesAndBypassesCache() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val old = summary(output = "# 旧摘要", readmeSha = "a".repeat(40))
    val updated = summary(output = "# 新摘要", readmeSha = "b".repeat(40), cacheKey = "updated-key")
    repo.latest = AppResult.Success(old)
    repo.freshness = AppResult.Success(SummaryFreshness(readmeChanged = true))
    val gate = CompletableDeferred<Unit>()
    repo.regenerateGate = gate
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(AiFreshnessStatus.STALE, vm.state.value.freshness.status)

    repo.latest = AppResult.Success(updated)
    repo.regenerateResult = AppResult.Success(AiResult(updated.result.output, cached = false))
    vm.reanalyze()
    advanceUntilIdle()
    assertTrue(vm.state.value.regenerating)
    assertEquals(AiQuickPhase.Ready(old.result, fromCache = true), vm.state.value.phase)
    assertTrue(repo.regenerateStarted.isCompleted)
    assertEquals(true, repo.lastForceReadmeRefresh)
    assertEquals(1, repo.regenerateCalls)

    gate.complete(Unit)
    advanceUntilIdle()
    val state = vm.state.value
    val ready = state.phase as AiQuickPhase.Ready
    assertEquals(updated.result.output, ready.result.output)
    assertFalse(ready.fromCache)
    assertEquals(updated, state.summary)
    assertEquals(AiFreshnessStatus.FRESH, state.freshness.status)
    assertFalse(state.regenerating)
    assertNull(state.reanalysisError)
    assertNotNull(state.usageNotice)
  }

  @Test
  fun reanalyzeFailureKeepsOldResultAndDoesNotClaimFresh() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val old = summary()
    repo.latest = AppResult.Success(old)
    repo.freshness = AppResult.Success(SummaryFreshness())
    repo.regenerateResult = AppResult.Failure(AppError.Offline)
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(AiFreshnessStatus.FRESH, vm.state.value.freshness.status)

    vm.reanalyze()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiQuickPhase.Ready(old.result, fromCache = true), state.phase)
    assertEquals(old, state.summary)
    assertFalse(state.regenerating)
    assertEquals(AppError.Offline, state.reanalysisError)
    assertEquals(AiFreshnessStatus.UNKNOWN, state.freshness.status)
    assertNull(state.usageNotice)
    assertEquals(1, repo.regenerateCalls)
  }

  @Test
  fun reanalyzeRequiresKeyAndExistingResult() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.latest = AppResult.Success(summary())
    repo.settings.value = AppSettings(keyConfigured = false, model = "deepseek-chat")
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertTrue(vm.state.value.phase is AiQuickPhase.Ready)

    vm.reanalyze()
    advanceUntilIdle()
    assertEquals(0, repo.regenerateCalls)
    assertFalse(vm.state.value.regenerating)
  }

  @Test
  fun freshGenerationReturnsUsageNoticeAndDismissKeepsResult() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.generateResult =
      AppResult.Success(
        AiResult("## 速览", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
      )
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertNull(vm.state.value.usageNotice)

    vm.generate()
    advanceUntilIdle()
    val state = vm.state.value
    assertEquals(AiUsageNotice(tokensIn = 120, tokensOut = 30, costUsd = 0.000123), state.usageNotice)
    assertEquals(150L, state.usageNotice?.totalTokens)

    vm.dismissUsageNotice()
    assertNull(vm.state.value.usageNotice)
    assertTrue(vm.state.value.phase is AiQuickPhase.Ready)
  }

  @Test
  fun freshGenerationWithoutProviderUsage_stillExposesNotice() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.generateResult = AppResult.Success(AiResult("无用量速览", cached = false))
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    vm.generate()
    advanceUntilIdle()
    assertNotNull(vm.state.value.usageNotice)
    assertEquals(AiUsageNotice(), vm.state.value.usageNotice)
  }

  @Test
  fun cachedGenerateResult_doesNotShowUsageNotice() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.generateResult =
      AppResult.Success(
        AiResult("来自缓存", cached = true, tokensIn = 50, tokensOut = 5, costUsd = 0.1),
      )
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    vm.generate()
    advanceUntilIdle()

    val ready = vm.state.value.phase as AiQuickPhase.Ready
    assertTrue(ready.fromCache)
    assertNull(vm.state.value.usageNotice)
  }

  @Test
  fun repoNameAndSettingsComeFromFlows() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.latest = AppResult.Success(summary("ok"))
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals("alpine", vm.state.value.repoName)

    repo.detail.value = RepoDetail(repo = aiTestRepo(name = "daylight"))
    repo.settings.value = AppSettings(keyConfigured = false, model = "other-model")
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals("daylight", state.repoName)
    assertEquals("other-model", state.model)
    assertFalse(state.keyConfigured)
    assertTrue(state.phase is AiQuickPhase.Ready)
  }
}
