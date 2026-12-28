package com.gitnote.app.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.local.RepoCacheEntity
import com.gitnote.app.data.local.StorageDefaults
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.SecretStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Trending 抓取落库：
 * - 复用 search_page_cache，但无分页；
 * - 已有仓库只更新摘要字段，保留默认分支、封面、ETag、fetchedAt 等完整元数据；
 * - 新仓库写占位摘要（fetchedAt=0），首次打开详情时补拉完整 REST 详情；
 * - 页面解析失败不清空旧缓存。
 */
@RunWith(AndroidJUnit4::class)
class TrendingRepositoryTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
  private var now = 1_800_000_000_000L

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = GitNoteDatabase.buildInMemory(context)
    server = MockWebServer()
    server.start()
    http =
      OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()
  }

  @After
  fun tearDown() {
    server.shutdown()
    db.close()
  }

  private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

  private fun htmlResponse(body: String): MockResponse =
    MockResponse().setResponseCode(200).setHeader("Content-Type", "text/html; charset=utf-8").setBody(body)

  private fun jsonResponse(body: String): MockResponse =
    MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

  private fun article(
    id: Long,
    owner: String,
    name: String,
    description: String,
    language: String,
    stars: Long,
    forks: Long,
    periodStars: Long,
  ): String =
    """
    <article class="Box-row">
      <h2><a href="/$owner/$name">$owner / $name</a></h2>
      <p class="col-9 color-fg-muted my-1 tmp-pr-4">$description</p>
      <span itemprop="programmingLanguage">$language</span>
      <a href="/$owner/$name/stargazers">$stars</a>
      <a href="/$owner/$name/forks">$forks</a>
      <span data-hydro-click="{&quot;repository_id&quot;:$id}">$periodStars stars today</span>
    </article>
    """.trimIndent()

  private suspend fun seedExisting() {
    db.repoDao().upsertRepo(
      RepoCacheEntity(
        repoId = 101L,
        fullName = "octocat/old",
        ownerLogin = "octocat",
        repoName = "old",
        description = "旧描述",
        language = "Kotlin",
        stargazersCount = 10,
        forksCount = 2,
        topicsJson = "[\"android\"]",
        defaultBranch = "develop",
        htmlUrl = "https://github.com/octocat/old",
        licenseSpdx = "MIT",
        isArchived = false,
        coverUrl = "https://cdn.jsdelivr.net/gh/octocat/old@develop/cover.png",
        pushedAt = 1_799_999_000_000L,
        createdAt = 1_799_998_000_000L,
        updatedAt = 1_799_999_500_000L,
        fetchedAt = 1_799_998_500_000L,
        etag = "etag-101",
      ),
    )
  }

  private fun repository(): DefaultGitNoteRepository {
    val github =
      GitHubClient(
        httpClient = http,
        baseUrl = baseUrl(),
        tokenProvider = null,
        timeProvider = TimeProvider { now },
        webBaseUrl = baseUrl(),
      )
    val auth = GitHubAuthClient(http, githubBaseUrl = baseUrl(), oauthBaseUrl = baseUrl())
    return DefaultGitNoteRepository(
      db = db,
      settingsStore = MemorySettingsStore(),
      secretStore = MemorySecretStore(),
      github = github,
      authClient = auth,
      aiClient = AiClient(http),
      timeProvider = TimeProvider { now },
    )
  }

  @Test
  fun refreshTrending_cachesBoard_preservesExistingMetadata_andBackfillsNewRepoOnDetailOpen(): Unit = runBlocking {
    seedExisting()
    val html =
      listOf(
        article(101L, "octocat", "old", "新描述 &amp; 亮点", "Python", 9_951L, 877L, 1_490L),
        article(202L, "newowner", "newrepo", "新仓库", "Rust", 2_200L, 300L, 500L),
      ).joinToString("\n")
    server.enqueue(htmlResponse(html))
    val repository = repository()

    val result = repository.refreshTrending(HotPeriod.TODAY, force = true)
    assertTrue(result is AppResult.Success)
    assertEquals(false, (result as AppResult.Success).value.hasMore)

    val cards = repository.observeTrending(HotPeriod.TODAY).first()
    assertEquals(listOf(101L, 202L), cards.map { it.repo.id })
    assertEquals("新描述 & 亮点", cards[0].repo.description)
    assertEquals(9_951L, cards[0].repo.stars)
    assertEquals("新仓库", cards[1].repo.description)

    val existing = db.repoDao().getRepo(101L)!!
    assertEquals("Python", existing.language)
    assertEquals(877L, existing.forksCount)
    assertEquals("develop", existing.defaultBranch)
    assertEquals("etag-101", existing.etag)
    assertEquals(1_799_998_500_000L, existing.fetchedAt)
    assertEquals("https://cdn.jsdelivr.net/gh/octocat/old@develop/cover.png", existing.coverUrl)
    assertEquals("[\"android\"]", existing.topicsJson)
    assertEquals("MIT", existing.licenseSpdx)

    val fresh = db.repoDao().getRepo(202L)!!
    assertEquals("newowner/newrepo", fresh.fullName)
    assertEquals("Rust", fresh.language)
    assertEquals(2_200L, fresh.stargazersCount)
    assertEquals(300L, fresh.forksCount)
    assertEquals("main", fresh.defaultBranch)
    assertEquals(0L, fresh.fetchedAt)
    assertEquals(null, fresh.etag)

    val boardRequest = server.takeRequest(1, TimeUnit.SECONDS)!!
    assertEquals("/trending?since=daily", boardRequest.path)
    assertEquals(null, boardRequest.getHeader("Authorization"))

    // 新仓库 fetchedAt=0，首次打开详情不受 30 分钟 TTL 保护，会补拉完整 /repos/{owner}/{repo}。
    server.enqueue(
      jsonResponse(
        """
        {
          "id": 202,
          "full_name": "newowner/newrepo",
          "name": "newrepo",
          "owner": {"login": "newowner"},
          "description": "完整详情描述",
          "language": "Rust",
          "stargazers_count": 2300,
          "forks_count": 310,
          "topics": ["cli"],
          "default_branch": "trunk",
          "html_url": "https://github.com/newowner/newrepo",
          "license": {"spdx_id": "Apache-2.0"},
          "is_archived": false,
          "created_at": "2025-01-01T00:00:00Z",
          "updated_at": "2026-01-01T00:00:00Z",
          "pushed_at": "2026-01-01T00:00:00Z"
        }
        """.trimIndent(),
      ),
    )
    val detailResult = repository.refreshRepo(202L, force = false)
    assertTrue(detailResult is AppResult.Success)
    val detail = (detailResult as AppResult.Success).value
    assertEquals("trunk", detail.defaultBranch)
    assertEquals("完整详情描述", detail.description)
    assertEquals(now, detail.fetchedAt)
    assertEquals("/repos/newowner/newrepo", server.takeRequest(1, TimeUnit.SECONDS)!!.path)
  }

  @Test
  fun refreshTrending_usesCacheWithinTtl_andRefetchesAfterExpiry(): Unit = runBlocking {
    val todayHtml = htmlResponse(article(303L, "cache", "repo", "first", "Go", 100L, 5L, 10L))
    val laterHtml = htmlResponse(article(303L, "cache", "repo", "second", "Go", 250L, 8L, 70L))
    server.enqueue(todayHtml)
    server.enqueue(laterHtml)
    val repository = repository()

    assertTrue(repository.refreshTrending(HotPeriod.TODAY, force = false) is AppResult.Success)
    assertEquals(1, server.requestCount)
    val cached = repository.refreshTrending(HotPeriod.TODAY, force = false)
    assertTrue(cached is AppResult.Success)
    assertEquals(false, (cached as AppResult.Success).value.hasMore)
    assertEquals(1, server.requestCount)

    now += StorageDefaults.SEARCH_TTL_MS + 1
    assertTrue(repository.refreshTrending(HotPeriod.TODAY, force = false) is AppResult.Success)
    assertEquals(2, server.requestCount)
    val updated = db.repoDao().getRepo(303L)!!
    assertEquals("second", updated.description)
    assertEquals(250L, updated.stargazersCount)
    val pageKey =
      CacheKeys.searchCacheKey(
        FeedQueries.trendingQueryText(HotPeriod.TODAY)!!,
        page = 1,
        sort = SearchSort.STARS,
        perPage = StorageDefaults.SEARCH_PER_PAGE,
      )
    assertEquals(now + StorageDefaults.SEARCH_TTL_MS, db.searchDao().getPage(pageKey)!!.expiresAt)
  }

  @Test
  fun refreshTrending_all_isValidation_andParseFailureKeepsOldCache(): Unit = runBlocking {
    server.enqueue(htmlResponse(article(404L, "keep", "me", "old board", "Kotlin", 500L, 20L, 50L)))
    val repository = repository()
    assertTrue(repository.refreshTrending(HotPeriod.MONTH, force = true) is AppResult.Success)
    assertEquals(1, server.requestCount)

    val all = repository.refreshTrending(HotPeriod.ALL, force = true)
    assertTrue(all is AppResult.Failure && all.error is AppError.Validation)
    assertEquals(1, server.requestCount)

    server.enqueue(htmlResponse("<html><body>layout changed</body></html>"))
    val failed = repository.refreshTrending(HotPeriod.MONTH, force = true)
    assertTrue(failed is AppResult.Failure && failed.error is AppError.Validation)
    assertEquals(2, server.requestCount)

    val cards = repository.observeTrending(HotPeriod.MONTH).first()
    assertEquals(1, cards.size)
    val kept = cards.single().repo
    assertNotNull(kept)
    assertEquals("old board", kept.description)
    assertEquals(500L, kept.stars)
    assertEquals(404L, kept.id)
  }

  private class MemorySettingsStore : SettingsStore {
    private val state = MutableStateFlow(AppSettings())

    override val settings: Flow<AppSettings> = state

    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit

    override suspend fun setRecordHistory(enabled: Boolean) = Unit

    override suspend fun setDebugLoggingEnabled(enabled: Boolean) = Unit

    override suspend fun setNetworkProxy(enabled: Boolean, host: String, port: Int) = Unit

    override suspend fun setTranslationEngine(engine: TranslationEngine) = Unit

    override suspend fun setTranslateRepoDescriptions(enabled: Boolean) = Unit

    override suspend fun saveAiConfig(baseUrl: String, model: String, targetLanguage: String) = Unit

    override suspend fun setBaseUrl(baseUrl: String) = Unit

    override suspend fun setModel(model: String) = Unit

    override suspend fun setTargetLanguage(targetLanguage: String) = Unit

    override suspend fun addRecentSearch(query: String) = Unit

    override suspend fun clearRecentSearches() = Unit

    override suspend fun recordAiUsage(tokens: Long, costMicros: Long?) = Unit

    override suspend fun clearAll() {
      state.value = AppSettings()
    }
  }

  private class MemorySecretStore : SecretStore {
    private val values = mutableMapOf<String, String>()

    override suspend fun put(key: String, value: String) {
      values[key] = value
    }

    override suspend fun get(key: String): String? = values[key]

    override suspend fun delete(key: String) {
      values.remove(key)
    }

    override suspend fun has(key: String): Boolean = values.containsKey(key)

    override suspend fun clearAll() {
      values.clear()
    }
  }
}
