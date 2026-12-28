package com.gitnote.app.feature.ai

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.RepoDetail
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
 * AI 速览 ViewModel 行为测试：只查缓存不自动生成、显式点击才生成、失败重试、取消/关闭取消在途请求、
 * 未配置 Key 不发起生成、结果经过 StateFlow 暴露。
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
    var cached: AppResult<AiResult?> = AppResult.Success(null)
    var generateResult: AppResult<AiResult> =
      AppResult.Success(AiResult("## 速览\n\n- 要点", cached = false))
    var cachedGate: CompletableDeferred<Unit>? = null
    var generateGate: CompletableDeferred<Unit>? = null
    var cachedCalls = 0
    var generateCalls = 0
    var lastTask: AiTask? = null
    var lastRepoId: Long? = null
    var generateCancelled = false
    val generateStarted = CompletableDeferred<Unit>()

    override fun observeSettings(): Flow<AppSettings> = settings

    override fun observeRepoDetail(repoId: Long): Flow<RepoDetail?> = detail

    override suspend fun findCachedAi(task: AiTask, repoId: Long): AppResult<AiResult?> {
      cachedCalls++
      lastTask = task
      lastRepoId = repoId
      cachedGate?.await()
      return cached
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
  }

  private fun FakeQuickRepository.viewModel() = AiQuickViewModel(this, AI_TEST_REPO_ID)

  @Test
  fun openedChecksCacheOnlyAndNeverAutoGenerates() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val cached = AiResult("# 已缓存速览", cached = true)
    repo.cached = AppResult.Success(cached)

    val vm = repo.viewModel()
    assertEquals(AiQuickPhase.CheckingCache, vm.state.value.phase)
    vm.onOpened()
    advanceUntilIdle()

    val state = vm.state.value
    assertEquals(AiQuickPhase.Ready(cached, fromCache = true), state.phase)
    assertNull("纯缓存加载不弹用量提示", state.usageNotice)
    assertEquals("alpine", state.repoName)
    assertTrue(state.keyConfigured)
    assertEquals("deepseek-chat", state.model)
    assertEquals(1, repo.cachedCalls)
    assertEquals(0, repo.generateCalls)
    assertEquals(AiTask.README_SUMMARY, repo.lastTask)
    assertEquals(AI_TEST_REPO_ID, repo.lastRepoId)
  }

  @Test
  fun cacheMissWaitsForExplicitClickBeforeGenerating() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()

    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertEquals(0, repo.generateCalls)

    vm.generate()
    // 点击后同步进入 Generating（取消按钮立即可用）
    assertEquals(AiQuickPhase.Generating, vm.state.value.phase)
    advanceUntilIdle()

    val state = vm.state.value
    val ready = state.phase as AiQuickPhase.Ready
    assertEquals("## 速览\n\n- 要点", ready.result.output)
    assertFalse(ready.fromCache)
    assertEquals(1, repo.generateCalls)
    assertEquals(AiTask.README_SUMMARY, repo.lastTask)
    assertEquals(AI_TEST_REPO_ID, repo.lastRepoId)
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
  fun cacheFailureIsRetryableByRecheckingCache() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.cached = AppResult.Failure(AppError.Timeout)
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(
      AiQuickPhase.Failed(AppError.Timeout, AiQuickRetry.CHECK_CACHE),
      vm.state.value.phase,
    )

    // 缓存检查失败时 generate() 是 no-op，重试只重新查缓存
    vm.generate()
    advanceUntilIdle()
    assertEquals(0, repo.generateCalls)
    assertEquals(1, repo.cachedCalls)

    val cached = AiResult("重试后命中缓存", cached = true)
    repo.cached = AppResult.Success(cached)
    vm.checkCache()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Ready(cached, fromCache = true), vm.state.value.phase)
    assertEquals(2, repo.cachedCalls)
    assertEquals(0, repo.generateCalls)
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
  fun noKeyFailureFromRepositorySurfacesNoAiKeyError() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.generateResult = AppResult.Failure(AppError.NoAiKey)
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    vm.generate()
    advanceUntilIdle()

    assertEquals(
      AiQuickPhase.Failed(AppError.NoAiKey, AiQuickRetry.GENERATE),
      vm.state.value.phase,
    )
  }

  @Test
  fun cancelCancelsInFlightCoroutineAndIgnoresLateResult() = runTest(dispatcher) {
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
    assertEquals(1, repo.generateCalls)

    // 即使底层请求迟到地完成，也不能把结果写回状态（不会出现半成品/已生成）
    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
    assertEquals(1, repo.generateCalls)
  }

  @Test
  fun closingSheetCancelsInFlightGeneration() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val gate = CompletableDeferred<Unit>()
    repo.generateGate = gate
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
    assertFalse(vm.state.value.phase is AiQuickPhase.Ready)

    gate.complete(Unit)
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)
  }

  @Test
  fun reopeningRechecksCacheWithoutGenerating() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Idle, vm.state.value.phase)

    vm.generate()
    advanceUntilIdle()
    repo.generateResult = AppResult.Success(AiResult("新结果", cached = false))
    assertEquals(1, repo.generateCalls)

    // 关闭后重新打开：以缓存为准（生成成功的结果由数据层缓存），不自动生成
    repo.cached = AppResult.Success(AiResult("缓存的速览", cached = true))
    vm.onClosed()
    vm.onOpened()
    advanceUntilIdle()
    val ready = vm.state.value.phase as AiQuickPhase.Ready
    assertEquals("缓存的速览", ready.result.output)
    assertTrue(ready.fromCache)
    assertEquals(2, repo.cachedCalls)
    assertEquals(1, repo.generateCalls)
  }

  @Test
  fun repoNameAndSettingsComeFromFlows() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.cached = AppResult.Success(AiResult("ok", cached = true))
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
    // 已展示的缓存结果不受设置流更新影响
    assertTrue(state.phase is AiQuickPhase.Ready)
    assertNull((state.phase as AiQuickPhase.Ready).result.tokensIn)
  }

  // ---- 本次用量提示 ----

  @Test
  fun freshGenerationExposesUsageNotice_andDismissClearsItWithoutLosingResult() = runTest(dispatcher) {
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
    assertEquals(1, repo.generateCalls)

    vm.dismissUsageNotice()
    advanceUntilIdle()
    assertNull(vm.state.value.usageNotice)
    // 关闭提示后结果仍在，Sheet 不会因此关闭或丢弃结果
    val ready = vm.state.value.phase as AiQuickPhase.Ready
    assertEquals("## 速览", ready.result.output)
    assertFalse(ready.fromCache)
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
    // 通知非 null：弹窗仍出现，由共享弹窗说明“服务商未返回本次用量信息”。
    assertNotNull(vm.state.value.usageNotice)
    assertEquals(AiUsageNotice(tokensIn = null, tokensOut = null, costUsd = null), vm.state.value.usageNotice)
    assertEquals(1, repo.generateCalls)
  }

  @Test
  fun cachedCacheHitAndCachedGenerateResult_neverExposeUsageNotice() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    val cached =
      AiResult("# 已缓存", cached = true, tokensIn = 999, tokensOut = 111, costUsd = 0.5)
    repo.cached = AppResult.Success(cached)
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    assertEquals(AiQuickPhase.Ready(cached, fromCache = true), vm.state.value.phase)
    assertNull(vm.state.value.usageNotice)
    assertEquals(0, repo.generateCalls)

    // 生成接口即使返回 cached=true，也不弹用量提示
    repo.cached = AppResult.Success(null)
    vm.checkCache()
    advanceUntilIdle()
    repo.generateResult =
      AppResult.Success(
        AiResult("来自缓存", cached = true, tokensIn = 50, tokensOut = 5, costUsd = 0.1),
      )
    vm.generate()
    advanceUntilIdle()
    val ready = vm.state.value.phase as AiQuickPhase.Ready
    assertEquals("来自缓存", ready.result.output)
    assertTrue(ready.fromCache)
    assertNull(vm.state.value.usageNotice)
  }

  @Test
  fun newCacheCheckAfterFreshGeneration_clearsOldUsageNotice() = runTest(dispatcher) {
    val repo = FakeQuickRepository()
    repo.generateResult =
      AppResult.Success(
        AiResult("新生成", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
      )
    val vm = repo.viewModel()
    vm.onOpened()
    advanceUntilIdle()
    vm.generate()
    advanceUntilIdle()
    assertNotNull(vm.state.value.usageNotice)

    // 重新查缓存（例如关闭后重新打开）先清旧通知；命中缓存时也不再生成新提示
    val cached = AiResult("缓存速览", cached = true)
    repo.cached = AppResult.Success(cached)
    vm.checkCache()
    advanceUntilIdle()
    assertNull(vm.state.value.usageNotice)
    assertEquals(AiQuickPhase.Ready(cached, fromCache = true), vm.state.value.phase)
  }
}
