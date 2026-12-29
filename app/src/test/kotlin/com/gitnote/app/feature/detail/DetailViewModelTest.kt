package com.gitnote.app.feature.detail

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiUsageNotice
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.TranslationReadiness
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
  val translateBlockCalls = mutableListOf<Pair<String, String>>()
  var readinessResult: TranslationReadiness = TranslationReadiness.READY
  var readinessCalls = 0
  /** 可选检查闸门：验证检查进行中切换回原文会取消旧的可用性检查。 */
  var readinessGate: CompletableDeferred<Unit>? = null
  var setSavedResult: AppResult<Unit> = AppResult.Success(Unit)
  var setHiddenResult: AppResult<Unit> = AppResult.Success(Unit)
  var translateBlockResult: AppResult<AiResult> = AppResult.Success(AiResult("译文", cached = false))
  /** 可选生成闸门：测试“README 在生成期间变化”时让 translateReadmeBlock 挂起。 */
  var translateBlockGate: CompletableDeferred<Unit>? = null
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

  override suspend fun translateReadmeBlock(
    repoId: Long,
    blockHash: String,
    markdown: String,
  ): AppResult<AiResult> {
    translateBlockCalls += blockHash to markdown
    translateBlockGate?.await()
    return translateBlockResult
  }

  override suspend fun translationReadiness(): TranslationReadiness {
    readinessCalls++
    readinessGate?.await()
    return readinessResult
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

  private fun translationSetup(translate: AppResult<AiResult>): Pair<FakeDetailRepository, DetailViewModel> {
    val repo = testRepo()
    val readme = testReadme("sha-1", fetchedAt = now)
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = readme)
    fake.repoResults.add(AppResult.Success(repo))
    fake.translateBlockResult = translate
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
    // 进入详情不自动请求任何分块翻译。
    assertTrue(fake.translateBlockCalls.isEmpty())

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
  fun translation_switchOnlyEnablesMode_andVisibleBlockRequestsOnce() {
    val (fake, viewModel) =
      translationSetup(AppResult.Success(AiResult("译文章节", cached = true)))
    val hash = "block-1"
    val block = "# 一\n\n正文"

    assertFalse(viewModel.uiState.value.showTranslation)
    assertTrue(viewModel.uiState.value.blockTranslations.isEmpty())
    // 未切到译文时，即使 UI 回调可见也不请求。
    viewModel.onTranslationBlockVisible(hash, block)
    assertEquals(0, fake.translateBlockCalls.size)

    // 切到译文只打开模式，不自动整篇/块请求。
    viewModel.setShowTranslation(true)
    assertTrue(viewModel.uiState.value.showTranslation)
    assertTrue(viewModel.uiState.value.blockTranslations.isEmpty())
    assertEquals(0, fake.translateBlockCalls.size)

    // 分块进入可见范围后才请求该块。
    viewModel.onTranslationBlockVisible(hash, block)
    assertEquals(listOf(hash to block), fake.translateBlockCalls)
    val translated = viewModel.uiState.value.blockTranslations.getValue(hash)
    assertEquals(BlockTranslationStatus.SUCCESS, translated.status)
    assertEquals("译文章节", translated.text)
    assertNull(viewModel.uiState.value.aiUsageNotice)

    // 同一块重复可见、来回切换原文/译文都不重复请求，已加载译文保留。
    viewModel.onTranslationBlockVisible(hash, block)
    viewModel.setShowTranslation(false)
    assertFalse(viewModel.uiState.value.showTranslation)
    viewModel.setShowTranslation(true)
    assertTrue(viewModel.uiState.value.showTranslation)
    assertEquals(1, fake.translateBlockCalls.size)
    assertEquals(BlockTranslationStatus.SUCCESS, viewModel.uiState.value.blockTranslations.getValue(hash).status)
    assertEquals("译文章节", viewModel.uiState.value.blockTranslations.getValue(hash).text)
  }

  @Test
  fun translation_freshBlockSetsUsageNotice_andDismissKeepsTranslation() {
    val (fake, viewModel) =
      translationSetup(
        AppResult.Success(
          AiResult("生成的译文", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
        ),
      )
    val hash = "block-1"

    viewModel.setShowTranslation(true)
    viewModel.onTranslationBlockVisible(hash, "# 一\n\n正文")
    assertEquals(BlockTranslationStatus.SUCCESS, viewModel.uiState.value.blockTranslations.getValue(hash).status)
    assertEquals("生成的译文", viewModel.uiState.value.blockTranslations.getValue(hash).text)
    assertEquals(
      AiUsageNotice(tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
      viewModel.uiState.value.aiUsageNotice,
    )
    assertEquals(150L, viewModel.uiState.value.aiUsageNotice?.totalTokens)
    assertEquals(1, fake.translateBlockCalls.size)

    // Toast 展示后清空一次性通知，不影响该块译文。
    viewModel.dismissAiUsageNotice()
    assertNull(viewModel.uiState.value.aiUsageNotice)
    assertEquals(BlockTranslationStatus.SUCCESS, viewModel.uiState.value.blockTranslations.getValue(hash).status)
    assertEquals("生成的译文", viewModel.uiState.value.blockTranslations.getValue(hash).text)
    viewModel.dismissAiUsageNotice()
    assertNull(viewModel.uiState.value.aiUsageNotice)

    // 服务商未返回任何用量时仍设置空通知，由 Toast 说明“未返回用量信息”。
    val (_, noUsageViewModel) =
      translationSetup(AppResult.Success(AiResult("无用量译文", cached = false)))
    noUsageViewModel.setShowTranslation(true)
    noUsageViewModel.onTranslationBlockVisible(hash, "# 一\n\n正文")
    assertEquals(
      AiUsageNotice(tokensIn = null, tokensOut = null, costUsd = null),
      noUsageViewModel.uiState.value.aiUsageNotice,
    )
  }

  @Test
  fun translation_cachedBlockNeverShowsUsageNotice() {
    val (fake, viewModel) =
      translationSetup(
        AppResult.Success(
          AiResult("缓存译文", cached = true, tokensIn = 999, tokensOut = 111, costUsd = 0.5),
        ),
      )
    viewModel.setShowTranslation(true)
    viewModel.onTranslationBlockVisible("block-1", "# 一")
    assertEquals(1, fake.translateBlockCalls.size)
    assertEquals(BlockTranslationStatus.SUCCESS, viewModel.uiState.value.blockTranslations.getValue("block-1").status)
    assertEquals("缓存译文", viewModel.uiState.value.blockTranslations.getValue("block-1").text)
    assertNull(viewModel.uiState.value.aiUsageNotice)
  }

  @Test
  fun translation_localNonBillableBlockNeverShowsUsageNotice() {
    val (fake, viewModel) =
      translationSetup(
        AppResult.Success(AiResult("本地译文", cached = false, billable = false)),
      )
    viewModel.setShowTranslation(true)
    viewModel.onTranslationBlockVisible("block-1", "# 一\n\n正文")

    assertEquals(1, fake.translateBlockCalls.size)
    val block = viewModel.uiState.value.blockTranslations.getValue("block-1")
    assertEquals(BlockTranslationStatus.SUCCESS, block.status)
    assertEquals("本地译文", block.text)
    assertNull(viewModel.uiState.value.aiUsageNotice)
  }

  @Test
  fun translation_failureAllowsOnlyExplicitRetry_andBlankOutputIsError() {
    val (failFake, failViewModel) =
      translationSetup(AppResult.Failure(AppError.NoAiKey))
    val hash = "block-1"
    val block = "# 一\n\n正文"
    failViewModel.setShowTranslation(true)
    failViewModel.onTranslationBlockVisible(hash, block)
    val failed = failViewModel.uiState.value.blockTranslations.getValue(hash)
    assertEquals(BlockTranslationStatus.ERROR, failed.status)
    assertEquals(AppError.NoAiKey, failed.error)
    assertNull(failed.text)
    assertNull(failViewModel.uiState.value.aiUsageNotice)
    assertEquals(1, failFake.translateBlockCalls.size)

    // 失败块再次可见不会自动重试（避免滑动时反复发请求）。
    failViewModel.onTranslationBlockVisible(hash, block)
    assertEquals(1, failFake.translateBlockCalls.size)

    // 只有用户点击“重试本段”才重新请求并更新该块。
    failFake.translateBlockResult = AppResult.Success(AiResult("重试成功", cached = false))
    failViewModel.retryTranslationBlock(hash, block)
    assertEquals(2, failFake.translateBlockCalls.size)
    val retried = failViewModel.uiState.value.blockTranslations.getValue(hash)
    assertEquals(BlockTranslationStatus.SUCCESS, retried.status)
    assertEquals("重试成功", retried.text)
    assertNull(retried.error)

    // 空输出视为失败，不展示空白“成功译文”，也不设置用量提示。
    val (blankFake, blankViewModel) =
      translationSetup(
        AppResult.Success(
          AiResult("   ", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
        ),
      )
    blankViewModel.setShowTranslation(true)
    blankViewModel.onTranslationBlockVisible(hash, block)
    val blank = blankViewModel.uiState.value.blockTranslations.getValue(hash)
    assertEquals(BlockTranslationStatus.ERROR, blank.status)
    assertNotNull(blank.error)
    assertNull(blank.text)
    assertNull(blankViewModel.uiState.value.aiUsageNotice)
    assertEquals(1, blankFake.translateBlockCalls.size)
  }

  @Test
  fun readmeChange_discardsBlockStateAndNotice_butKeepsTranslationMode() {
    val (fake, viewModel) =
      translationSetup(
        AppResult.Success(
          AiResult("旧译文", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
        ),
      )
    viewModel.setShowTranslation(true)
    viewModel.onTranslationBlockVisible("block-1", "# 一\n\n旧")
    assertEquals(BlockTranslationStatus.SUCCESS, viewModel.uiState.value.blockTranslations.getValue("block-1").status)
    assertNotNull(viewModel.uiState.value.aiUsageNotice)
    assertEquals(1, fake.translateBlockCalls.size)

    // README SHA 改变：旧块的页面状态与旧用量提示清空，但仍停留在译文模式，且不自动请求。
    fake.detailFlow.value =
      fake.detailFlow.value!!.copy(readme = testReadme("sha-2", fetchedAt = now, markdown = "# new"))
    val afterChange = viewModel.uiState.value
    assertTrue(afterChange.showTranslation)
    assertTrue(afterChange.blockTranslations.isEmpty())
    assertNull(afterChange.aiUsageNotice)
    assertEquals(1, fake.translateBlockCalls.size)

    // 新 README 的可见块通过内容 hash 重新请求；磁盘块缓存复用由仓库层负责。
    fake.translateBlockResult = AppResult.Success(AiResult("新译文", cached = false))
    viewModel.onTranslationBlockVisible("block-2", "# new")
    assertEquals(2, fake.translateBlockCalls.size)
    assertEquals("block-2" to "# new", fake.translateBlockCalls.last())
    assertEquals(BlockTranslationStatus.SUCCESS, viewModel.uiState.value.blockTranslations.getValue("block-2").status)
    assertEquals("新译文", viewModel.uiState.value.blockTranslations.getValue("block-2").text)
  }

  @Test
  fun readmeMissing_clearsBlockStateAndDisablesTranslationMode() {
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = testRepo(), readme = testReadme("sha-1", fetchedAt = now))
    fake.repoResults.add(AppResult.Success(testRepo()))
    fake.translateBlockResult = AppResult.Success(AiResult("译文", cached = true))
    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    viewModel.setShowTranslation(true)
    viewModel.onTranslationBlockVisible("block-1", "# 一")
    assertEquals(BlockTranslationStatus.SUCCESS, viewModel.uiState.value.blockTranslations.getValue("block-1").status)

    // README 被删除：旧块状态清空并强制回到原文；没有 README 时也不能再打开译文模式。
    fake.detailFlow.value = fake.detailFlow.value!!.copy(readme = null)
    assertFalse(viewModel.uiState.value.showTranslation)
    assertTrue(viewModel.uiState.value.blockTranslations.isEmpty())
    assertNull(viewModel.uiState.value.aiUsageNotice)
    viewModel.setShowTranslation(true)
    assertFalse(viewModel.uiState.value.showTranslation)
  }

  @Test
  fun readmeChangeWhileTranslating_cancelsStaleBlockAndLeavesNoNotice() {
    val repo = testRepo()
    val fake = FakeDetailRepository()
    fake.detailFlow.value = RepoDetail(repo = repo, readme = testReadme("sha-1", fetchedAt = now))
    fake.repoResults.add(AppResult.Success(repo))
    fake.translateBlockResult =
      AppResult.Success(
        AiResult("旧译文", cached = false, tokensIn = 120, tokensOut = 30, costUsd = 0.000123),
      )
    val gate = CompletableDeferred<Unit>()
    fake.translateBlockGate = gate
    val viewModel = DetailViewModel(fake, 1L, clock = { now })
    val hash = "block-1"
    val block = "# 一\n\n旧"

    viewModel.setShowTranslation(true)
    viewModel.onTranslationBlockVisible(hash, block)
    assertEquals(1, fake.translateBlockCalls.size)
    assertEquals(BlockTranslationStatus.LOADING, viewModel.uiState.value.blockTranslations.getValue(hash).status)
    assertNull(viewModel.uiState.value.aiUsageNotice)

    // 生成期间 README 变化：取消旧块的请求并清空旧状态，旧结果不能落回新 README。
    fake.detailFlow.value =
      fake.detailFlow.value!!.copy(readme = testReadme("sha-2", fetchedAt = now, markdown = "# new"))
    assertTrue(viewModel.uiState.value.blockTranslations.isEmpty())
    assertNull(viewModel.uiState.value.aiUsageNotice)
    gate.complete(Unit)
    val finalState = viewModel.uiState.value
    assertTrue(finalState.blockTranslations.isEmpty())
    assertNull(finalState.aiUsageNotice)
    assertEquals(1, fake.translateBlockCalls.size)
  }

  @Test
  fun translation_missingDependencies_keepsOriginalAndShowsReason_withoutRequestingBlocks() {
    val reasons =
      listOf(
        TranslationReadiness.NO_AI_KEY,
        TranslationReadiness.MISSING_LOCAL_PACK,
        TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK,
      )
    for (reason in reasons) {
      val (fake, viewModel) =
        translationSetup(AppResult.Success(AiResult("不应请求的译文", cached = false)))
      fake.readinessResult = reason

      viewModel.setShowTranslation(true)

      assertFalse("$reason 不应进入译文模式", viewModel.uiState.value.showTranslation)
      assertEquals(reason, viewModel.uiState.value.translationUnavailableReason)
      assertEquals(1, fake.readinessCalls)
      // 未进入译文模式：可见回调也不能触发生成请求。
      viewModel.onTranslationBlockVisible("block-1", "# 一\n\n正文")
      assertTrue(fake.translateBlockCalls.isEmpty())
    }
  }

  @Test
  fun translation_afterFix_retriesCheckAndEntersMode_andOriginalClearsNotice() {
    val (fake, viewModel) =
      translationSetup(AppResult.Success(AiResult("译文章节", cached = false)))
    fake.readinessResult = TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK

    viewModel.setShowTranslation(true)
    assertEquals(
      TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK,
      viewModel.uiState.value.translationUnavailableReason,
    )

    // 配置好依赖后再次点击“译文”：重新检查成功，进入译文模式并清除提示；仍不自动整篇请求。
    fake.readinessResult = TranslationReadiness.READY
    viewModel.setShowTranslation(true)
    assertTrue(viewModel.uiState.value.showTranslation)
    assertNull(viewModel.uiState.value.translationUnavailableReason)
    assertEquals(2, fake.readinessCalls)
    assertTrue(fake.translateBlockCalls.isEmpty())

    // 点击“原文”也清除可能残留的提示。
    viewModel.setShowTranslation(false)
    assertFalse(viewModel.uiState.value.showTranslation)
    assertNull(viewModel.uiState.value.translationUnavailableReason)
    fake.readinessResult = TranslationReadiness.MISSING_LOCAL_PACK
    viewModel.setShowTranslation(true)
    assertEquals(
      TranslationReadiness.MISSING_LOCAL_PACK,
      viewModel.uiState.value.translationUnavailableReason,
    )
    viewModel.setShowTranslation(false)
    assertNull(viewModel.uiState.value.translationUnavailableReason)
  }

  @Test
  fun translation_cancelledReadinessCheck_doesNotEnterModeAfterReturningToOriginal() {
    val (fake, viewModel) =
      translationSetup(AppResult.Success(AiResult("译文章节", cached = false)))
    fake.readinessResult = TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK
    val gate = CompletableDeferred<Unit>()
    fake.readinessGate = gate

    viewModel.setShowTranslation(true)
    assertEquals(1, fake.readinessCalls)
    assertFalse(viewModel.uiState.value.showTranslation)
    assertNull(viewModel.uiState.value.translationUnavailableReason)

    viewModel.setShowTranslation(false)
    gate.complete(Unit)
    assertFalse(viewModel.uiState.value.showTranslation)
    assertNull(viewModel.uiState.value.translationUnavailableReason)
    assertTrue(fake.translateBlockCalls.isEmpty())
  }
}
