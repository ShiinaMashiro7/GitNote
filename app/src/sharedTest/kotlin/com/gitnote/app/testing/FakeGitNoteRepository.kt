package com.gitnote.app.testing

import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.AiResult
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.CacheStats
import com.gitnote.app.core.model.CachedAiSummary
import com.gitnote.app.core.model.DeviceCode
import com.gitnote.app.core.model.DevicePollResult
import com.gitnote.app.core.model.HistoryItem
import com.gitnote.app.core.model.PageResult
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.core.model.SummaryFreshness
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.core.model.TranslationReadiness
import com.gitnote.app.domain.repository.GitNoteRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * 测试用仓库：所有方法默认抛未实现错误，测试只覆盖自己使用的那部分方法。
 * 可在测试中继承并 override 所需方法。
 */
open class FakeGitNoteRepository : GitNoteRepository {
  override fun observeFeed(query: String, sort: SearchSort, page: Int): Flow<List<RepoCard>> = emptyFlow()

  override suspend fun refreshFeed(
    query: String,
    sort: SearchSort,
    page: Int,
    force: Boolean,
  ): AppResult<PageResult> = notStubbed("refreshFeed")

  override fun observeTrending(period: HotPeriod): Flow<List<RepoCard>> = emptyFlow()

  override suspend fun refreshTrending(period: HotPeriod, force: Boolean): AppResult<PageResult> =
    notStubbed("refreshTrending")

  override suspend fun searchUsers(query: String): AppResult<List<Author>> = notStubbed("searchUsers")

  override suspend fun fetchAuthor(login: String): AppResult<Author> = notStubbed("fetchAuthor")

  override fun observeAuthorRepos(login: String, sort: AuthorRepoSort): Flow<List<RepoCard>> = emptyFlow()

  override suspend fun refreshAuthorRepos(
    login: String,
    sort: AuthorRepoSort,
    page: Int,
    force: Boolean,
  ): AppResult<PageResult> = notStubbed("refreshAuthorRepos")

  override fun observeRepoDetail(repoId: Long): Flow<RepoDetail?> = emptyFlow()

  override suspend fun refreshRepo(repoId: Long, force: Boolean): AppResult<Repository> = notStubbed("refreshRepo")

  override suspend fun refreshReadme(repoId: Long, force: Boolean): AppResult<Readme?> = notStubbed("refreshReadme")

  override suspend fun onDetailOpened(repoId: Long) = notStubbedUnit("onDetailOpened")

  override fun observeSavedRepos(): Flow<List<RepoCard>> = emptyFlow()

  override fun observeStarRepos(): Flow<List<RepoCard>> = emptyFlow()

  override fun observeLibraryUpdateCount(): Flow<Int> = emptyFlow()

  override fun observeHiddenRepos(): Flow<List<RepoCard>> = emptyFlow()

  override fun observeHistory(): Flow<List<HistoryItem>> = emptyFlow()

  override suspend fun setSaved(repoId: Long, saved: Boolean): AppResult<Unit> = notStubbed("setSaved")

  override suspend fun setHidden(repoId: Long, hidden: Boolean): AppResult<Unit> = notStubbed("setHidden")

  override suspend fun dismissRecommendation(repoId: Long): AppResult<Unit> =
    notStubbed("dismissRecommendation")

  override suspend fun restoreRecommendation(repoId: Long): AppResult<Unit> =
    notStubbed("restoreRecommendation")

  override suspend fun removeHistory(repoId: Long) = notStubbedUnit("removeHistory")

  override suspend fun clearHistory(): AppResult<Unit> = notStubbed("clearHistory")

  override fun observeSettings(): Flow<AppSettings> = emptyFlow()

  override suspend fun setOnboardingCompleted(completed: Boolean) = notStubbedUnit("setOnboardingCompleted")

  override suspend fun setRecordHistory(enabled: Boolean) = notStubbedUnit("setRecordHistory")

  override suspend fun setDebugLoggingEnabled(enabled: Boolean) = notStubbedUnit("setDebugLoggingEnabled")

  override suspend fun saveNetworkProxy(enabled: Boolean, host: String, port: Int): AppResult<Unit> =
    notStubbed("saveNetworkProxy")

  override suspend fun setTranslationEngine(engine: TranslationEngine) = notStubbedUnit("setTranslationEngine")

  override suspend fun setTranslateRepoDescriptions(enabled: Boolean) = notStubbedUnit("setTranslateRepoDescriptions")

  override suspend fun setTranslationTargetLanguage(language: String): AppResult<Unit> =
    notStubbed("setTranslationTargetLanguage")

  override suspend fun addRecentSearch(query: String) = notStubbedUnit("addRecentSearch")

  override suspend fun clearRecentSearches() = notStubbedUnit("clearRecentSearches")

  override fun observeAccount(): Flow<Account?> = emptyFlow()

  override suspend fun startDeviceFlow(): AppResult<DeviceCode> = notStubbed("startDeviceFlow")

  override suspend fun pollDeviceFlow(deviceCode: String): AppResult<DevicePollResult> = notStubbed("pollDeviceFlow")

  override suspend fun refreshAccount(): AppResult<Account> = notStubbed("refreshAccount")

  override suspend fun logout(): AppResult<Unit> = notStubbed("logout")

  override suspend fun syncStarStatus(repoId: Long): AppResult<Unit> = notStubbed("syncStarStatus")

  override suspend fun setStar(repoId: Long, target: Boolean): AppResult<Unit> = notStubbed("setStar")

  override suspend fun retryStar(repoId: Long): AppResult<Unit> = notStubbed("retryStar")

  override suspend fun cancelStarRetry(repoId: Long) = notStubbedUnit("cancelStarRetry")

  override suspend fun refreshStarredRepos(force: Boolean): AppResult<Unit> = notStubbed("refreshStarredRepos")

  override suspend fun refreshUpdates(force: Boolean): AppResult<Int> = notStubbed("refreshUpdates")

  override suspend fun saveAiConfig(
    baseUrl: String,
    model: String,
    targetLanguage: String,
  ): AppResult<Unit> = notStubbed("saveAiConfig")

  override suspend fun setAiKey(apiKey: String): AppResult<Unit> = notStubbed("setAiKey")

  override suspend fun removeAiKey() = notStubbedUnit("removeAiKey")

  override suspend fun fetchAiModels(baseUrl: String, apiKey: String?): AppResult<List<String>> =
    notStubbed("fetchAiModels")

  override suspend fun findCachedAi(task: AiTask, repoId: Long): AppResult<AiResult?> = notStubbed("findCachedAi")

  override suspend fun generateAi(task: AiTask, repoId: Long): AppResult<AiResult> = notStubbed("generateAi")

  override suspend fun latestCachedSummary(repoId: Long): AppResult<CachedAiSummary?> =
    notStubbed("latestCachedSummary")

  override suspend fun checkSummaryFreshness(
    repoId: Long,
    cached: CachedAiSummary,
  ): AppResult<SummaryFreshness> = notStubbed("checkSummaryFreshness")

  override suspend fun regenerateSummary(
    repoId: Long,
    forceReadmeRefresh: Boolean,
  ): AppResult<AiResult> = notStubbed("regenerateSummary")

  override suspend fun translateReadmeBlock(
    repoId: Long,
    blockHash: String,
    markdown: String,
  ): AppResult<AiResult> = notStubbed("translateReadmeBlock")

  override suspend fun translateRepoDescription(
    repoId: Long,
    description: String,
  ): AppResult<AiResult> = notStubbed("translateRepoDescription")

  override suspend fun localLanguagePackStates(): AppResult<Set<String>> = notStubbed("localLanguagePackStates")

  override suspend fun translationReadiness(): TranslationReadiness = TranslationReadiness.READY

  override suspend fun downloadLocalLanguagePack(language: String): AppResult<Unit> =
    notStubbed("downloadLocalLanguagePack")

  override suspend fun deleteLocalLanguagePack(language: String): AppResult<Unit> =
    notStubbed("deleteLocalLanguagePack")

  override suspend fun clearCaches(): AppResult<Unit> = notStubbed("clearCaches")

  override suspend fun clearPersonalData(): AppResult<Unit> = notStubbed("clearPersonalData")

  override suspend fun cacheStats(): AppResult<CacheStats> = notStubbed("cacheStats")

  private fun <T> notStubbed(name: String): AppResult<T> =
    throw NotImplementedError("FakeGitNoteRepository.$name is not stubbed")

  private fun notStubbedUnit(name: String): Unit =
    throw NotImplementedError("FakeGitNoteRepository.$name is not stubbed")
}
