package com.gitnote.app.data.repository

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.ReadmePreloadProgress
import com.gitnote.app.core.model.ReadmePreloadSummary
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.local.ReadmeCacheEntity
import com.gitnote.app.data.local.RepoCacheEntity
import com.gitnote.app.data.local.StorageDefaults
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.data.translation.NoopLocalTranslationBackend
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.SecretStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * README/图片手动预加载：
 * - 只处理已缓存、未隐藏且 README 缺失/过期的仓库；
 * - 成功时沿用 refreshReadme 更新封面，并把正文非徽章图片交给 Coil 预取回调；
 * - 无 README 不算错误，且本会话下一次点击会跳过；
 * - 限流时提前结束本批并保留首个错误摘要。
 */
@RunWith(AndroidJUnit4::class)
class ReadmePreloadRepositoryTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
  private lateinit var settings: MemorySettingsStore
  private val now = 1_800_000_000_000L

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
    settings = MemorySettingsStore()
  }

  @After
  fun tearDown() {
    server.shutdown()
    db.close()
  }

  private fun json(body: String): MockResponse =
    MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

  private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

  private fun readmeFileJson(markdown: String): String {
    val content = Base64.encodeToString(markdown.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    return """
      {
        "type": "file",
        "encoding": "base64",
        "name": "README.md",
        "path": "README.md",
        "content": "$content",
        "sha": "${"a".repeat(40)}"
      }
    """.trimIndent()
  }

  private suspend fun seedRepo(
    repoId: Long,
    owner: String,
    name: String,
    stars: Long = 10,
    pushedAt: Long? = null,
  ) {
    db.repoDao().upsertRepo(
      RepoCacheEntity(
        repoId = repoId,
        fullName = "$owner/$name",
        ownerLogin = owner,
        repoName = name,
        description = "示例仓库 $name",
        language = "Kotlin",
        stargazersCount = stars,
        forksCount = 0,
        topicsJson = "[]",
        defaultBranch = "main",
        htmlUrl = "https://github.com/$owner/$name",
        isArchived = false,
        pushedAt = pushedAt,
        fetchedAt = now,
      ),
    )
  }

  private suspend fun seedFreshReadme(repoId: Long) {
    db.readmeDao().saveReadme(
      ReadmeCacheEntity(
        repoId = repoId,
        contentSha = "b".repeat(40),
        branch = "main",
        readmePath = "README.md",
        markdownText = "# Fresh",
        contentBytes = 7,
        isTruncated = false,
        fetchedAt = now,
        lastUsedAt = now,
      ),
    )
  }

  private fun repository(
    prefetched: MutableList<String>,
    imageResult: AppResult<Unit> = AppResult.Success(Unit),
  ): DefaultGitNoteRepository {
    val github =
      GitHubClient(
        httpClient = http,
        baseUrl = baseUrl(),
        tokenProvider = null,
        timeProvider = TimeProvider { now },
      )
    val auth = GitHubAuthClient(http, githubBaseUrl = baseUrl(), oauthBaseUrl = baseUrl())
    return DefaultGitNoteRepository(
      db = db,
      settingsStore = settings,
      secretStore = MemorySecretStore(),
      github = github,
      authClient = auth,
      aiClient = AiClient(http),
      timeProvider = TimeProvider { now },
      localTranslationBackend = NoopLocalTranslationBackend,
      prefetchImage = { url ->
        prefetched += url
        imageResult
      },
    )
  }

  @Test
  fun preload_fetchesOnlyStaleUnhiddenReadmes_updatesCover_andPrefetchesBodyImages(): Unit = runBlocking {
    seedRepo(101L, "octocat", "stale")
    seedRepo(102L, "octocat", "fresh")
    seedRepo(103L, "octocat", "hidden")
    seedFreshReadme(102L)
    db.localStateDao().setHidden(103L, true, now)
    db.localStateDao().setSaved(101L, true, now)

    val markdown =
      "# Stale\n\n![Cover](images/cover.png)\n\n" +
        "![Badge](https://img.shields.io/badge/test-pass-green.svg)\n\n" +
        "<img src=\"images/second.png\">\n"
    val paths = mutableListOf<String>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.requestUrl!!.encodedPath
          paths += path
          return when (path) {
            "/repos/octocat/stale/contents" ->
              json("""[{"name":"README.md","path":"README.md","type":"file"}]""")
            "/repos/octocat/stale/contents/README.md" -> json(readmeFileJson(markdown))
            else -> MockResponse().setResponseCode(500)
          }
        }
      }

    val prefetched = mutableListOf<String>()
    val progress = mutableListOf<ReadmePreloadProgress>()
    val result =
      repository(prefetched).preloadReadmesAndImages { update -> progress += update }
    val summary = (result as AppResult.Success).value

    assertEquals(1, summary.selected)
    assertEquals(1, summary.processed)
    assertEquals(1, summary.readmesLoaded)
    assertEquals(0, summary.readmesMissing)
    assertEquals(0, summary.readmesFailed)
    assertEquals(2, summary.imagesPrefetched)
    assertEquals(0, summary.imagesFailed)
    assertFalse(summary.stoppedEarly)
    assertNull(summary.firstError)

    val cover = "https://cdn.jsdelivr.net/gh/octocat/stale@main/images/cover.png"
    assertEquals(cover, db.repoDao().getRepo(101L)?.coverUrl)
    assertNotNull(db.readmeDao().getReadme(101L))
    assertEquals(
      listOf(
        cover,
        "https://cdn.jsdelivr.net/gh/octocat/stale@main/images/second.png",
      ),
      prefetched,
    )

    assertTrue("fresh/hidden repos must not be requested: $paths", paths.isNotEmpty())
    assertTrue("only stale repo should be requested: $paths", paths.all { it.contains("/octocat/stale/") })
    assertEquals("octocat/stale", progress.first().currentRepo)
    assertEquals(1, progress.last().processed)
    assertNull(progress.last().currentRepo)
  }

  @Test
  fun preload_batchesAtMostEightRepos_andSkipsConfirmedMissingReadmesNextTime(): Unit = runBlocking {
    for (id in 1L..9L) {
      seedRepo(id, "owner", "r$id", stars = 100 - id)
    }
    val paths = mutableListOf<String>()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val path = request.requestUrl!!.encodedPath
          paths += path
          return when {
            path.endsWith("/contents") -> json("[]")
            path.endsWith("/readme") -> MockResponse().setResponseCode(404)
            else -> MockResponse().setResponseCode(404)
          }
        }
      }

    val prefetched = mutableListOf<String>()
    val repository = repository(prefetched)

    val first = (repository.preloadReadmesAndImages() as AppResult.Success).value
    assertEquals(8, first.selected)
    assertEquals(8, first.processed)
    assertEquals(0, first.readmesLoaded)
    assertEquals(8, first.readmesMissing)
    assertEquals(8, first.readmesFailed + first.readmesMissing)
    assertFalse(first.stoppedEarly)
    assertEquals("two requests per repo", 16, paths.size)

    val second = (repository.preloadReadmesAndImages() as AppResult.Success).value
    assertEquals(1, second.selected)
    assertEquals(1, second.readmesMissing)
    assertEquals(18, paths.size)

    val third = (repository.preloadReadmesAndImages() as AppResult.Success).value
    assertEquals(ReadmePreloadSummary(), third)
    assertEquals("nothing left, no more requests", 18, paths.size)
    assertTrue(prefetched.isEmpty())
  }

  @Test
  fun preload_stopsBatchOnRateLimit_andReportsFailure(): Unit = runBlocking {
    seedRepo(201L, "octocat", "limited-a", stars = 20)
    seedRepo(202L, "octocat", "limited-b", stars = 10)
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse =
          MockResponse()
            .setResponseCode(403)
            .setHeader("Content-Type", "application/json")
            .setHeader("X-RateLimit-Remaining", "0")
            .setHeader("X-RateLimit-Reset", "1900000000")
            .setBody("""{"message":"API rate limit exceeded"}""")
      }

    val prefetched = mutableListOf<String>()
    val result = repository(prefetched).preloadReadmesAndImages()
    val summary = (result as AppResult.Success).value

    assertEquals(2, summary.selected)
    assertEquals(1, summary.processed)
    assertEquals(1, summary.readmesFailed)
    assertEquals(0, summary.readmesLoaded)
    assertTrue(summary.stoppedEarly)
    assertNotNull(summary.firstError)
    assertTrue(prefetched.isEmpty())
  }

  @Test
  fun candidateQuery_ordersSavedThenHistoryThenStars_andExcludesHidden(): Unit = runBlocking {
    // repo1 未收藏未看过；repo2 已收藏；repo3 最近看过；repo4 未收藏但 Star 最高；repo5 隐藏；repo6 已收藏。
    seedRepo(1L, "o", "one", stars = 50)
    seedRepo(2L, "o", "two", stars = 10)
    seedRepo(3L, "o", "three", stars = 5)
    seedRepo(4L, "o", "four", stars = 100)
    seedRepo(5L, "o", "five", stars = 999)
    seedRepo(6L, "o", "six", stars = 1)
    db.localStateDao().setSaved(2L, true, now)
    db.localStateDao().setSaved(6L, true, now)
    db.historyDao().recordView(3L, now)
    db.localStateDao().setHidden(5L, true, now)

    val staleBefore = now - StorageDefaults.README_TTL_MS
    val ordered = db.repoDao().getReadmePreloadCandidates(staleBefore, 64).map { it.repoId }
    assertEquals(listOf(2L, 6L, 3L, 4L, 1L), ordered)
    assertEquals(listOf(2L, 6L), db.repoDao().getReadmePreloadCandidates(staleBefore, 2).map { it.repoId })
  }

  private class MemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: Flow<AppSettings> = state
    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit
    override suspend fun setRecordHistory(enabled: Boolean) = Unit
    override suspend fun setDebugLoggingEnabled(enabled: Boolean) = Unit
    override suspend fun setNetworkProxy(enabled: Boolean, host: String, port: Int) = Unit
    override suspend fun setTranslationEngine(engine: com.gitnote.app.core.model.TranslationEngine) = Unit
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
