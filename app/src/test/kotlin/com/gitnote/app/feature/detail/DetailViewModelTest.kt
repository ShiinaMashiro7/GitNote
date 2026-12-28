package com.gitnote.app.feature.detail

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository
import com.gitnote.app.feature.author.AuthorMainDispatcherRule
import com.gitnote.app.testing.FakeGitNoteRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** 只实现 DetailViewModel 用到的接口；默认行为来自共享的 [FakeGitNoteRepository]。 */
private class FakeDetailRepository : FakeGitNoteRepository() {
  val detailFlow = MutableStateFlow<RepoDetail?>(null)
  val accountFlow = MutableStateFlow<Account?>(null)
  val repoResults = ArrayDeque<AppResult<Repository>>()
  val readmeResults = ArrayDeque<AppResult<Readme?>>()
  val repoCalls = mutableListOf<Pair<Long, Boolean>>()
  val readmeCalls = mutableListOf<Pair<Long, Boolean>>()
  var openedCount = 0
  var syncCount = 0
  val setSavedCalls = mutableListOf<Pair<Long, Boolean>>()
  val setHiddenCalls = mutableListOf<Pair<Long, Boolean>>()
  val setStarCalls = mutableListOf<Pair<Long, Boolean>>()
  var retryStarCalls = 0
  var cancelStarRetryCalls = 0
  var findCachedAiCalls = 0
  var generateAiCalls = 0
  var setSavedResult: AppResult<Unit> = AppResult.Success(Unit)
  var setHiddenResult: AppResult<Unit> = AppResult.Success(Unit)
  var findCachedResult: AppResult<AiResult?> = AppResult.Success(null)
  var generateResult: AppResult<AiResult> = AppResult.Success(AiResult("译文", cached = false))
  /** 可选生成闸门：测试“README 在生成期间变化”时让 generateAi 挂起。 */
  var generateGate: CompletableDeferred<Unit>? = null
  var onRepoSuccess: ((Repository) -> Unit)? = null
  var onReadmeSuccess: ((Readme?) -> Unit)? = null

  override fun observeRepoDetail(repoId: Long): Flow<RepoDetail?> = detailFlow

  override fun observeAccount(): Flow<Account?> = accountFlow

  override suspend fun refreshRepo(repoId: Long, force: Boolean): AppResult<Repository> {
    repoCalls += repoId to force
    val result = repoResults.removeFirst()
    if (result is AppResult.Success) onRepoSuccess?.invoke(result.value)
    return result
  }

  override suspend fun refreshReadme(repoId: Long, force: Boolean): AppResult<Readme?> {
    readmeCalls += repoId to force
    val result = readmeResults.removeFirst()
    if (result is AppResult.Success) onReadmeSuccess?.invoke(result.value)
    return result
  }

  override suspend fun onDetailOpened(repoId: Long) {
    openedCount++
  }

  override suspend fun syncStarStatus(repoId: Long): AppResult<Unit> {
    syncCount++
    return AppResult.Success(Unit)
  }

  override suspend fun setSaved(repoId: Long, saved: Boolean): AppResult<Unit> {
    setSavedCalls += repoId to saved
    if (setSavedResult is AppResult.Success) {
      detailFlow.update { it?.copy(saved = saved) }
    }
    return setSavedResult
  }

  override suspend fun setHidden(repoId: Long, hidden: Boolean): AppResult<Unit> {
    setHiddenCalls += repoId to hidden
    return setHiddenResult
  }

  override suspend fun setStar(repoId: Long, target: Boolean): AppResult<Unit> {
    setStarCalls += repoId to target
    return AppResult.Success(Unit)
  }

  override suspend fun retryStar(repoId: Long): AppResult<Unit> {
    retryStarCalls++
    return AppResult.Success(Unit)
  }

  override suspend fun cancelStarRetry(repoId: Long) {
    cancelStarRetryCalls++
    detailFlow.update { it?.copy(starFailed = false, starPending = false, starTarget = null) }
  }

  override suspend fun findCachedAi(task: AiTask, repoId: Long): AppResult<AiResult?> {
    findCachedAiCalls++
    return findCachedResult
  }

  override suspend fun generateAi(task: AiTask, repoId: Long): AppResult<AiResult> {
    generateAiCalls++
    generateGate?.await()
    return generateResult
  }
}

private fun testRepo(id: Long = 1L, description: String = "cached"): Repository =
  Repository(
    id = id,
    fullName = "owner/repo",
    ownerLogin = "owner",
    name = "repo",
    description = description,
    language = "Kotlin",
    stars = 10L,
    forks = 2L,
    topics = listOf("android"),
    defaultBranch = "main",
    htmlUrl = "https://github.com/owner/repo",
    licenseSpdx = "MIT",
    isArchived = false,
    coverUrl = null,
    pushedAt = null,
    createdAt = null,
    updatedAt = null,
    fetchedAt = 0L,
  )

private fun testReadme(
  sha: String = "sha-1",
  fetchedAt: Long,
  markdown: String = "# README $sha",
): Readme =
  Readme(
    repoId = 1L,
    contentSha = sha,
    branch = "main",
    path = "README.md",
    markdown = markdown,
    contentBytes = markdown.toByteArray(Charsets.UTF_8).size,
    isTruncated = false,
    fetchedAt = fetchedAt,
    lastUsedAt = fetchedAt,
  )

private fun testAccount(): Account =
  Account(
    githubUserId = 7L,
    login = "me",
    scopes = "",
    authenticatedAt = 0L,
    lastCheckedAt = 0L,
  )

class DetailViewModelTest {

  @get:Rule
  val mainDispatcherRule = AuthorMainDispatcherRule()

  private val now = 100L * README_TTL_MILLIS

  private fun translationSetup(
    findCached: AppResult<AiResult?>,
    generate: AppResult<AiResult>,
  ): Pair<FakeDetailRepository, DetailViewModel> {
    val repo = testRepo()
    val readme = testReadme("sha-1", fetchedAt = now)
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = readme)
    fake.repoResults.add(AppResult.Success(repo))
    fake.findCachedResult = findCached
    fake.generateResult = generate
    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    return fake to viewModel
  }

  @Test
  fun cachedDetail_isShownImmediately_refreshesRepoAndMissingReadme_recordsOnce_syncsStar() {
    val repo = testRepo(description = "cached")
    val cached = RepoDetail(repo = repo, readme = null)
    val freshReadme = testReadme("sha-1", fetchedAt = now)
    val fake = FakeDetailRepository()
    fake.detailFlow.value = cached
    fake.accountFlow.value = testAccount()
    fake.repoResults.add(AppResult.Success(repo))
    fake.readmeResults.add(AppResult.Success(freshReadme))
    fake.onRepoSuccess = { repository ->
      fake.detailFlow.value = (fake.detailFlow.value ?: cached).copy(repo = repository)
    }
    fake.onReadmeSuccess = { readme ->
      fake.detailFlow.value = fake.detailFlow.value?.copy(readme = readme)
    }

    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    val state = viewModel.uiState.value

    assertNotNull(state.detail)
    assertEquals("cached", state.detail?.repo?.description)
    assertEquals(freshReadme, state.detail?.readme)
    assertTrue(state.loggedIn)
    assertEquals("me", state.accountLogin)
    assertFalse(state.repoRefreshFailed)
    assertFalse(state.readmeRefreshFailed)
    assertTrue(state.readmeChecked)
    // 有缓存即展示：onDetailOpened 只调用一次；登录态 syncStarStatus 只调用一次。
    assertEquals(1, fake.openedCount)
    assertEquals(1, fake.syncCount)
    assertEquals(listOf(1L to false), fake.repoCalls)
    assertEquals(listOf(1L to false), fake.readmeCalls)
    // 进入详情不自动请求翻译。
    assertEquals(0, fake.findCachedAiCalls)
    assertEquals(0, fake.generateAiCalls)

    // 观察源后续更新（刷新结果/用户操作）不会再次记录 onDetailOpened。
    fake.detailFlow.value =
      cached.copy(repo = repo.copy(description = "refreshed"), readme = freshReadme)
    assertEquals(1, fake.openedCount)
    assertEquals("refreshed", viewModel.uiState.value.detail?.repo?.description)
  }

  @Test
  fun readmeOlderThanLastPush_isRefreshedEvenWithinTtl() {
    val repo = testRepo().copy(pushedAt = now - 1_000L)
    val cachedReadme = testReadme("sha-1", fetchedAt = now - 5_000L)
    val freshReadme = testReadme("sha-2", fetchedAt = now)
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = cachedReadme)
    fake.repoResults.add(AppResult.Success(repo))
    fake.readmeResults.add(AppResult.Success(freshReadme))
    fake.onReadmeSuccess = { readme ->
      fake.detailFlow.value = fake.detailFlow.value?.copy(readme = readme)
    }

    val viewModel = DetailViewModel(fake, 1L, clock = { now })

    assertEquals(listOf(1L to false), fake.readmeCalls)
    assertEquals("sha-2", viewModel.uiState.value.detail?.readme?.contentSha)
  }

  @Test
  fun freshCachedReadme_isNotRefreshed() {
    val repo = testRepo()
    val cachedReadme = testReadme("sha-1", fetchedAt = now - 1_000L)
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = cachedReadme)
    fake.repoResults.add(AppResult.Success(repo))

    val viewModel = DetailViewModel(fake, 1L, clock = { now })

    assertTrue(fake.readmeCalls.isEmpty())
    assertEquals(cachedReadme, viewModel.uiState.value.detail?.readme)
    assertEquals(1, fake.openedCount)
    assertEquals(0, fake.syncCount)
  }

  @Test
  fun expiredReadme_isRefreshedAfterRepoRefresh() {
    val repo = testRepo()
    val expired = testReadme("sha-old", fetchedAt = now - README_TTL_MILLIS)
    val newReadme = testReadme("sha-new", fetchedAt = now)
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = expired)
    fake.repoResults.add(AppResult.Success(repo))
    fake.readmeResults.add(AppResult.Success(newReadme))
    fake.onReadmeSuccess = { readme ->
      fake.detailFlow.value = fake.detailFlow.value?.copy(readme = readme)
    }

    val viewModel = DetailViewModel(fake, 1L, clock = { now })

    assertEquals(listOf(1L to false), fake.readmeCalls)
    assertEquals("sha-new", viewModel.uiState.value.detail?.readme?.contentSha)
    assertEquals(1, fake.openedCount)
  }

  @Test
  fun networkFailureWithCachedRepo_keepsContentAndMarksStale() {
    val repo = testRepo()
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = null)
    fake.repoResults.add(AppResult.Failure(AppError.Offline))
    fake.readmeResults.add(AppResult.Failure(AppError.Offline))

    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    val state = viewModel.uiState.value

    assertNotNull(state.detail)
    assertFalse(state.showError)
    assertTrue(state.repoRefreshFailed)
    assertEquals(AppError.Offline, state.repoError)
    assertTrue(state.readmeRefreshFailed)
    assertEquals(AppError.Offline, state.readmeError)
    assertTrue(state.readmeChecked)
    assertFalse(state.readmeRefreshing)
    // README 缺失时即使仓库刷新失败也会尝试刷新 README；失败只影响 README 区域。
    assertEquals(1, fake.readmeCalls.size)
    assertEquals(1, fake.openedCount)
  }

  @Test
  fun noCacheFailure_showsError_doesNotRecordOpen_thenRetryLoadsEverything() {
    val repo = testRepo()
    val readme = testReadme("sha-1", fetchedAt = now)
    val fake = FakeDetailRepository()
    fake.repoResults.add(AppResult.Failure(AppError.Offline))
    fake.repoResults.add(AppResult.Success(repo))
    fake.readmeResults.add(AppResult.Success(readme))
    fake.onRepoSuccess = { repository ->
      fake.detailFlow.value = RepoDetail(repo = repository)
    }
    fake.onReadmeSuccess = { value ->
      fake.detailFlow.value = fake.detailFlow.value?.copy(readme = value)
    }

    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    val failed = viewModel.uiState.value
    assertNull(failed.detail)
    assertTrue(failed.showError)
    assertFalse(failed.showLoading)
    assertTrue(failed.repoRefreshFailed)
    assertTrue(failed.initialRefreshDone)
    assertEquals(0, fake.openedCount)
    assertTrue(fake.readmeCalls.isEmpty())

    viewModel.retryRepo()
    val retried = viewModel.uiState.value
    assertNotNull(retried.detail)
    assertFalse(retried.showError)
    assertFalse(retried.repoRefreshFailed)
    assertEquals(listOf(1L to false, 1L to true), fake.repoCalls)
    assertEquals(readme, retried.detail?.readme)
    assertEquals(1, fake.openedCount)
  }

  @Test
  fun starClick_requestsLoginWhenLoggedOut_thenFollowsPendingRetryCancelToggle() {
    val repo = testRepo()
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo)
    fake.repoResults.add(AppResult.Success(repo))
    fake.readmeResults.add(AppResult.Success(null))

    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    assertFalse(viewModel.uiState.value.loggedIn)

    // 未登录：只请求宿主登录，不写 Star。
    viewModel.onStarClick()
    assertTrue(fake.setStarCalls.isEmpty())
    assertEquals(DetailEvent.RequireLogin, runBlocking { viewModel.events.first() })

    // 登录成功：对账一次，按钮变为可点击的 Star。
    fake.accountFlow.value = testAccount()
    assertTrue(viewModel.uiState.value.loggedIn)
    assertEquals(1, fake.syncCount)

    viewModel.onStarClick()
    assertEquals(listOf(1L to true), fake.setStarCalls)

    // pending 不重复发送。
    fake.detailFlow.value = fake.detailFlow.value!!.copy(starPending = true, starTarget = true)
    viewModel.onStarClick()
    assertEquals(1, fake.setStarCalls.size)

    // failed：点击走 retryStar。
    fake.detailFlow.value =
      fake.detailFlow.value!!.copy(starPending = false, starFailed = true, starTarget = true, starred = false)
    viewModel.onStarClick()
    assertEquals(1, fake.retryStarCalls)
    assertEquals(1, fake.setStarCalls.size)

    // failed 时主按钮仍只重试，不会误触发取消。
    viewModel.onStarClick()
    assertEquals(2, fake.retryStarCalls)
    assertEquals(0, fake.cancelStarRetryCalls)

    // “取消”按钮单独走 cancelStarRetry（回到最后确认状态）。
    viewModel.onStarCancel()
    assertEquals(1, fake.cancelStarRetryCalls)
    assertEquals(2, fake.retryStarCalls)

    // 取消后点击已确认的星标：目标值取反，取消 Star。
    fake.detailFlow.value =
      fake.detailFlow.value!!.copy(starFailed = false, starPending = false, starTarget = null, starred = true)
    viewModel.onStarClick()
    assertEquals(listOf(1L to true, 1L to false), fake.setStarCalls)
  }

  @Test
  fun savedIsIndependentFromStar_andHideEmitsBackEventOrShowsError() {
    val repo = testRepo()
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, saved = false, starred = false)
    fake.repoResults.add(AppResult.Success(repo))
    fake.readmeResults.add(AppResult.Success(null))

    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    viewModel.toggleSaved()

    assertEquals(listOf(1L to true), fake.setSavedCalls)
    assertTrue(fake.detailFlow.value?.saved == true)
    assertTrue(fake.setStarCalls.isEmpty())
    assertEquals(0, fake.syncCount)

    viewModel.hide()
    assertEquals(listOf(1L to true), fake.setHiddenCalls)
    assertTrue(fake.setHiddenCalls.all { it.second })
    assertEquals(DetailEvent.HiddenDone, runBlocking { viewModel.events.first() })
    assertFalse(viewModel.uiState.value.hideInProgress)

    // 失败时保留页面并给出动作错误；不会重复发事件。
    fake.setHiddenResult = AppResult.Failure(AppError.Offline)
    viewModel.hide()
    assertEquals(2, fake.setHiddenCalls.size)
    assertEquals(DetailActionError.HIDE, viewModel.uiState.value.actionError)
    assertFalse(viewModel.uiState.value.hideInProgress)
  }

  @Test
  fun translation_usesCachedResultOnSwitch_withoutAutoRequest() {
    val (fake, viewModel) =
      translationSetup(
        findCached = AppResult.Success(AiResult("缓存译文", cached = true)),
        generate = AppResult.Success(AiResult("生成译文", cached = false)),
      )

    assertFalse(viewModel.uiState.value.showTranslation)
    assertEquals(TranslationStatus.IDLE, viewModel.uiState.value.translation.status)
    assertEquals(0, fake.findCachedAiCalls)
    assertEquals(0, fake.generateAiCalls)

    // 用户切到译文：先查缓存；命中时不调用生成。
    viewModel.setShowTranslation(true)
    assertEquals(1, fake.findCachedAiCalls)
    assertEquals(0, fake.generateAiCalls)
    val translated = viewModel.uiState.value.translation
    assertTrue(viewModel.uiState.value.showTranslation)
    assertEquals(TranslationStatus.SUCCESS, translated.status)
    assertEquals("缓存译文", translated.text)

    // 原文/译文来回切换只展示已成功的缓存结果，不重复请求。
    viewModel.setShowTranslation(false)
    assertFalse(viewModel.uiState.value.showTranslation)
    viewModel.setShowTranslation(true)
    assertEquals(1, fake.findCachedAiCalls)
    assertEquals(0, fake.generateAiCalls)
    assertEquals(TranslationStatus.SUCCESS, viewModel.uiState.value.translation.status)
    assertEquals("缓存译文", viewModel.uiState.value.translation.text)
  }

  @Test
  fun translation_cacheMissGeneratesOnce_andFailureOrBlankNeverShowsText() {
    // 缓存未命中 -> 生成成功并展示。
    val (missFake, missViewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate = AppResult.Success(AiResult("生成的译文", cached = false)),
      )
    missViewModel.setShowTranslation(true)
    assertEquals(1, missFake.findCachedAiCalls)
    assertEquals(1, missFake.generateAiCalls)
    assertEquals(TranslationStatus.SUCCESS, missViewModel.uiState.value.translation.status)
    assertEquals("生成的译文", missViewModel.uiState.value.translation.text)

    // 生成失败 -> ERROR 且只允许展示错误与重试，不展示失败输出。
    val (failFake, failViewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate = AppResult.Failure(AppError.NoAiKey),
      )
    failViewModel.setShowTranslation(true)
    val failed = failViewModel.uiState.value.translation
    assertEquals(TranslationStatus.ERROR, failed.status)
    assertEquals(AppError.NoAiKey, failed.error)
    assertEquals("", failed.text)
    assertEquals(1, failFake.generateAiCalls)

    // 重试：再次查缓存并生成。
    failFake.generateResult = AppResult.Success(AiResult("重试成功", cached = false))
    failViewModel.retryTranslation()
    assertEquals(2, failFake.findCachedAiCalls)
    assertEquals(2, failFake.generateAiCalls)
    assertEquals(TranslationStatus.SUCCESS, failViewModel.uiState.value.translation.status)
    assertEquals("重试成功", failViewModel.uiState.value.translation.text)

    // 空输出视为失败，不展示空白“成功译文”。
    val (_, blankViewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate = AppResult.Success(AiResult("   ", cached = false)),
      )
    blankViewModel.setShowTranslation(true)
    assertEquals(TranslationStatus.ERROR, blankViewModel.uiState.value.translation.status)
    assertEquals("", blankViewModel.uiState.value.translation.text)
  }

  @Test
  fun readmeChange_discardsOldTranslation_andWaitsForExplicitRetry() {
    val (fake, viewModel) =
      translationSetup(
        findCached = AppResult.Success(AiResult("旧译文", cached = true)),
        generate = AppResult.Success(AiResult("新译文", cached = false)),
      )
    viewModel.setShowTranslation(true)
    assertEquals(TranslationStatus.SUCCESS, viewModel.uiState.value.translation.status)
    assertEquals(1, fake.findCachedAiCalls)

    // README 内容 SHA 改变：旧译文失效，停留在译文页签但不自动请求。
    fake.detailFlow.value =
      fake.detailFlow.value!!.copy(readme = testReadme("sha-2", fetchedAt = now, markdown = "# new"))
    val afterChange = viewModel.uiState.value
    assertTrue(afterChange.showTranslation)
    assertEquals(TranslationStatus.IDLE, afterChange.translation.status)
    assertEquals("", afterChange.translation.text)
    assertNull(afterChange.translation.readmeSha)
    assertEquals(1, fake.findCachedAiCalls)
    assertEquals(0, fake.generateAiCalls)

    // 用户显式点击生成后才请求新 README 的译文。
    fake.findCachedResult = AppResult.Success(null)
    viewModel.retryTranslation()
    assertEquals(2, fake.findCachedAiCalls)
    assertEquals(1, fake.generateAiCalls)
    assertEquals(TranslationStatus.SUCCESS, viewModel.uiState.value.translation.status)
    assertEquals("新译文", viewModel.uiState.value.translation.text)
  }

  // ---- 翻译本次用量提示 ----

  @Test
  fun translation_freshGenerationShowsUsageNotice_andDismissClearsItWithoutLosingText() {
    val (fake, viewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate =
          AppResult.Success(
            AiResult("生成的译文", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
          ),
      )

    viewModel.setShowTranslation(true)
    // 结果仍只展示 output 文本
    assertEquals(TranslationStatus.SUCCESS, viewModel.uiState.value.translation.status)
    assertEquals("生成的译文", viewModel.uiState.value.translation.text)
    assertEquals(
      AiUsageNotice(tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
      viewModel.uiState.value.aiUsageNotice,
    )
    assertEquals(150L, viewModel.uiState.value.aiUsageNotice?.totalTokens)
    assertEquals(1, fake.findCachedAiCalls)
    assertEquals(1, fake.generateAiCalls)

    viewModel.dismissAiUsageNotice()
    assertNull(viewModel.uiState.value.aiUsageNotice)
    // 关闭提示不影响译文
    assertEquals(TranslationStatus.SUCCESS, viewModel.uiState.value.translation.status)
    assertEquals("生成的译文", viewModel.uiState.value.translation.text)
    // 已关闭时再次关闭为 no-op
    viewModel.dismissAiUsageNotice()
    assertNull(viewModel.uiState.value.aiUsageNotice)
  }

  @Test
  fun translation_freshGenerationWithoutProviderUsage_stillSetsEmptyNotice() {
    val (_, viewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate = AppResult.Success(AiResult("生成的译文", cached = false)),
      )
    viewModel.setShowTranslation(true)
    // 通知非 null：弹窗仍出现，由共享弹窗说明服务商未返回用量/费用。
    assertNotNull(viewModel.uiState.value.aiUsageNotice)
    assertEquals(
      AiUsageNotice(tokensIn = null, tokensOut = null, costUsd = null),
      viewModel.uiState.value.aiUsageNotice,
    )
  }

  @Test
  fun translation_cachedHitNeverShowsUsageNotice_evenIfCacheCarriesUsageFields() {
    val (fake, viewModel) =
      translationSetup(
        findCached =
          AppResult.Success(
            AiResult("缓存译文", cached = true, tokensIn = 999, tokensOut = 111, costUsd = 0.5),
          ),
        generate = AppResult.Success(AiResult("生成译文", cached = false)),
      )

    viewModel.setShowTranslation(true)
    assertEquals(1, fake.findCachedAiCalls)
    assertEquals(0, fake.generateAiCalls)
    assertEquals(TranslationStatus.SUCCESS, viewModel.uiState.value.translation.status)
    assertEquals("缓存译文", viewModel.uiState.value.translation.text)
    assertNull(viewModel.uiState.value.aiUsageNotice)

    // 原文/译文来回切换仍只展示缓存，不会因为切换而出现提示
    viewModel.setShowTranslation(false)
    viewModel.setShowTranslation(true)
    assertNull(viewModel.uiState.value.aiUsageNotice)
    assertEquals(0, fake.generateAiCalls)
  }

  @Test
  fun translation_generateAiReturningCachedDoesNotShowUsageNotice() {
    val (_, viewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate =
          AppResult.Success(
            AiResult("来自缓存", cached = true, tokensIn = 50, tokensOut = 5, costUsd = 0.1),
          ),
      )
    viewModel.setShowTranslation(true)
    assertEquals("来自缓存", viewModel.uiState.value.translation.text)
    assertNull(viewModel.uiState.value.aiUsageNotice)
  }

  @Test
  fun translation_failureAndBlankOutputDoNotLeaveUsageNotice() {
    val (failFake, failViewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate =
          AppResult.Success(
            AiResult("", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
          ),
      )
    failViewModel.setShowTranslation(true)
    assertEquals(TranslationStatus.ERROR, failViewModel.uiState.value.translation.status)
    assertNull(failViewModel.uiState.value.aiUsageNotice)
    assertEquals(1, failFake.generateAiCalls)

    val (_, errorViewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate = AppResult.Failure(AppError.Timeout),
      )
    errorViewModel.setShowTranslation(true)
    assertEquals(TranslationStatus.ERROR, errorViewModel.uiState.value.translation.status)
    assertNull(errorViewModel.uiState.value.aiUsageNotice)
  }

  @Test
  fun readmeChangeAfterGeneratedTranslation_clearsUsageNoticeAlongWithOldTranslation() {
    val (fake, viewModel) =
      translationSetup(
        findCached = AppResult.Success(null),
        generate =
          AppResult.Success(
            AiResult("旧译文", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
          ),
      )
    viewModel.setShowTranslation(true)
    assertNotNull(viewModel.uiState.value.aiUsageNotice)
    assertEquals(TranslationStatus.SUCCESS, viewModel.uiState.value.translation.status)

    // README SHA 变化：旧译文被丢弃，旧译文对应的用量提示也不能残留
    fake.detailFlow.value =
      fake.detailFlow.value!!.copy(readme = testReadme("sha-2", fetchedAt = now, markdown = "# new"))
    val afterChange = viewModel.uiState.value
    assertTrue(afterChange.showTranslation)
    assertEquals(TranslationStatus.IDLE, afterChange.translation.status)
    assertEquals("", afterChange.translation.text)
    assertNull(afterChange.aiUsageNotice)
    assertEquals(1, fake.generateAiCalls)
  }

  @Test
  fun readmeChangeWhileGenerating_discardsStaleTranslationAndLeavesNoUsageNotice() {
    val repo = testRepo()
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = testReadme("sha-1", fetchedAt = now))
    fake.repoResults.add(AppResult.Success(repo))
    fake.findCachedResult = AppResult.Success(null)
    fake.generateResult =
      AppResult.Success(
        AiResult("旧译文", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
      )
    val gate = CompletableDeferred<Unit>()
    fake.generateGate = gate
    val viewModel = DetailViewModel(fake, 1L, clock = { now })

    viewModel.setShowTranslation(true)
    assertEquals(1, fake.generateAiCalls)
    assertEquals(TranslationStatus.LOADING, viewModel.uiState.value.translation.status)
    assertNull(viewModel.uiState.value.aiUsageNotice)

    // 生成期间 README 变化：旧译文状态被重置，不展示旧结果
    fake.detailFlow.value =
      fake.detailFlow.value!!.copy(readme = testReadme("sha-2", fetchedAt = now, markdown = "# new"))
    assertEquals(TranslationStatus.IDLE, viewModel.uiState.value.translation.status)
    assertNull(viewModel.uiState.value.aiUsageNotice)

    // 迟到的旧 README 生成结果被丢弃：不变成成功译文，也不弹用量提示
    gate.complete(Unit)
    val finalState = viewModel.uiState.value
    assertEquals(TranslationStatus.IDLE, finalState.translation.status)
    assertEquals("", finalState.translation.text)
    assertNull(finalState.aiUsageNotice)
    assertEquals(1, fake.generateAiCalls)
  }
}
