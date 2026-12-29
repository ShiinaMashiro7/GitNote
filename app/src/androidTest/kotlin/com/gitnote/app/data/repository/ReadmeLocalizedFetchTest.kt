package com.gitnote.app.data.repository

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.data.local.AiResultCacheEntity
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.local.ReadmeCacheEntity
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
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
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
 * 端到端验证中文 README 的按需抓取：详情页调用 refreshReadme(force = true) 时，
 * 根目录同时有 README.md 与 README.zh-CN.md 应优先中文版，并把正文与 jsDelivr 封面写入缓存。
 * README 不再由列表刷新在后台预取；本测试只覆盖按需路径。
 */
@RunWith(AndroidJUnit4::class)
class ReadmeLocalizedFetchTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient

  private val now = 1_800_000_000_000L
  private val markdown = "# 中文说明\n\n![封面](images/cover.png)\n\n这是中文 README。\n"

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

  private fun json(body: String): MockResponse =
    MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

  private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

  private suspend fun seedRepo() {
    db.repoDao().upsertRepo(
      RepoCacheEntity(
        repoId = 101L,
        fullName = "octocat/hello-world",
        ownerLogin = "octocat",
        repoName = "hello-world",
        description = "示例仓库",
        language = "Kotlin",
        stargazersCount = 10,
        forksCount = 2,
        topicsJson = "[\"android\"]",
        defaultBranch = "main",
        htmlUrl = "https://github.com/octocat/hello-world",
        licenseSpdx = "MIT",
        isArchived = false,
        fetchedAt = now,
      ),
    )
  }

  private fun repository(
    settingsStore: SettingsStore = MemorySettingsStore(),
    secretStore: SecretStore = MemorySecretStore(),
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
      settingsStore = settingsStore,
      secretStore = secretStore,
      github = github,
      authClient = auth,
      aiClient = AiClient(http),
      timeProvider = TimeProvider { now },
    )
  }

  private fun drainRequestPaths(): List<String> {
    val paths = mutableListOf<String>()
    while (true) {
      val request = server.takeRequest(300, TimeUnit.MILLISECONDS) ?: break
      paths += request.requestUrl!!.encodedPath + (request.requestUrl!!.encodedQuery?.let { "?$it" } ?: "")
    }
    return paths
  }

  private fun readmeFileJson(sha: String = "a".repeat(40)): String {
    val content = Base64.encodeToString(markdown.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    return """
      {
        "type": "file",
        "encoding": "base64",
        "name": "README.zh-CN.md",
        "path": "README.zh-CN.md",
        "content": "$content",
        "sha": "$sha"
      }
    """.trimIndent()
  }

  private suspend fun seedReadme(sha: String = "a".repeat(40)) {
    db.readmeDao().saveReadme(
      ReadmeCacheEntity(
        repoId = 101L,
        contentSha = sha,
        branch = "main",
        readmePath = "README.zh-CN.md",
        markdownText = markdown,
        contentBytes = markdown.toByteArray(Charsets.UTF_8).size,
        isTruncated = false,
        fetchedAt = now,
        lastUsedAt = now,
      ),
    )
  }

  private suspend fun seedSummary(
    sha: String = "a".repeat(40),
    output: String = "缓存速览",
    model: String = AppSettings.DEFAULT_MODEL,
    targetLang: String = "zh-CN",
    createdAt: Long = now,
  ) {
    val settings = AppSettings(model = model, targetLanguage = targetLang)
    val endpoint = CacheKeys.endpointFingerprint(settings.baseUrl)
    val key =
      CacheKeys.aiCacheKey(
        task = AiTask.README_SUMMARY,
        repoId = 101L,
        readmeSha = sha,
        targetLanguage = targetLang,
        provider = settings.provider,
        endpointFingerprint = endpoint,
        model = model,
        promptVersion = StorageDefaults.AI_PROMPT_VERSION,
        preprocessVersion = StorageDefaults.AI_PREPROCESS_VERSION,
      )
    db.aiCacheDao().insert(
      AiResultCacheEntity(
        cacheKey = key,
        repoId = 101L,
        taskKind = AiTask.README_SUMMARY.dbValue,
        readmeSha = sha,
        sourceSha = sha,
        targetLang = targetLang,
        provider = settings.provider,
        endpointFingerprint = endpoint,
        model = model,
        promptVersion = StorageDefaults.AI_PROMPT_VERSION,
        preprocessVersion = StorageDefaults.AI_PREPROCESS_VERSION,
        outputText = output,
        createdAt = createdAt,
        lastUsedAt = createdAt,
      ),
    )
  }

  @Test
  fun refreshReadme_prefersChineseReadme_andBuildsJsDelivrCover(): Unit = runBlocking {
    seedRepo()
    // 根目录同时有中文与英文 README：按需抓取应优先读取中文版。
    server.enqueue(
      json(
        """[
          {"name":"README.md","path":"README.md","type":"file"},
          {"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file"}
        ]""",
      ),
    )
    server.enqueue(json(readmeFileJson()))

    val repository = repository()
    val result = repository.refreshReadme(101L, force = true)
    assertTrue("refreshReadme should succeed: $result", result is AppResult.Success)
    val readme =
      when (result) {
        is AppResult.Failure -> {
          throw AssertionError("refreshReadme failed: ${result.error}")
        }
        is AppResult.Success -> result.value
      }
    assertNotNull("README should be fetched on demand", readme)
    assertEquals("README.zh-CN.md", readme!!.path)
    assertEquals(markdown, readme.markdown)

    val cached = db.readmeDao().getReadme(101L)
    assertNotNull(cached)
    assertEquals("README.zh-CN.md", cached!!.readmePath)
    assertEquals(markdown, cached.markdownText)

    val cover = db.repoDao().getRepo(101L)?.coverUrl
    assertEquals(
      "https://cdn.jsdelivr.net/gh/octocat/hello-world@main/images/cover.png",
      cover,
    )

    val paths = drainRequestPaths()
    assertTrue(
      "expected root contents request in $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents?") },
    )
    assertTrue(
      "expected Chinese README file request in $paths, was $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents/README.zh-CN.md?") },
    )
    assertTrue(
      "English README must not be fetched when the Chinese one exists: $paths",
      paths.none { it.startsWith("/repos/octocat/hello-world/contents/README.md?") },
    )
  }

  @Test
  fun findCachedAi_summary_repairsCoverFromCachedReadme(): Unit = runBlocking {
    seedRepo()
    seedReadme()
    assertNull(db.repoDao().getRepo(101L)?.coverUrl)

    val result = repository().findCachedAi(AiTask.README_SUMMARY, 101L)

    assertTrue("expected cache lookup success, was $result", result is AppResult.Success)
    assertEquals(
      "https://cdn.jsdelivr.net/gh/octocat/hello-world@main/images/cover.png",
      db.repoDao().getRepo(101L)?.coverUrl,
    )
  }

  @Test
  fun findCachedAi_summary_loadsMissingReadme_thenServesCachedResult(): Unit = runBlocking {
    seedRepo()
    server.enqueue(json("""[{"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file"}]"""))
    server.enqueue(json(readmeFileJson()))
    val repository = repository()

    // 没有 README、也没有 AI Key：findCachedAi 仍先按需补拉 README，再计算缓存键。
    val first = repository.findCachedAi(AiTask.README_SUMMARY, 101L)
    assertTrue("findCachedAi should succeed after fetching README: $first", first is AppResult.Success)
    val firstValue =
      when (first) {
        is AppResult.Failure -> throw AssertionError("findCachedAi failed: ${first.error}")
        is AppResult.Success -> first.value
      }
    assertNull("no cached summary yet", firstValue)
    val fetched = db.readmeDao().getReadme(101L)
    assertNotNull("README should be fetched by findCachedAi", fetched)
    assertEquals("README.zh-CN.md", fetched!!.readmePath)

    // README 已落库后，同一路由能命中预先写入的缓存，不再请求 GitHub。
    val settings = AppSettings()
    val readmeSha = fetched.contentSha
    val endpoint = CacheKeys.endpointFingerprint(settings.baseUrl)
    val cacheKey =
      CacheKeys.aiCacheKey(
        task = AiTask.README_SUMMARY,
        repoId = 101L,
        readmeSha = readmeSha,
        targetLanguage = settings.targetLanguage,
        provider = settings.provider,
        endpointFingerprint = endpoint,
        model = settings.model,
        promptVersion = StorageDefaults.AI_PROMPT_VERSION,
        preprocessVersion = StorageDefaults.AI_PREPROCESS_VERSION,
      )
    db.aiCacheDao().insert(
      AiResultCacheEntity(
        cacheKey = cacheKey,
        repoId = 101L,
        taskKind = AiTask.README_SUMMARY.dbValue,
        readmeSha = readmeSha,
        sourceSha = readmeSha,
        targetLang = settings.targetLanguage,
        provider = settings.provider,
        endpointFingerprint = endpoint,
        model = settings.model,
        promptVersion = StorageDefaults.AI_PROMPT_VERSION,
        preprocessVersion = StorageDefaults.AI_PREPROCESS_VERSION,
        outputText = "缓存速览",
        tokensIn = 11,
        tokensOut = 22,
        createdAt = now,
        lastUsedAt = now,
      ),
    )
    val second = repository.findCachedAi(AiTask.README_SUMMARY, 101L)
    val cached =
      when (second) {
        is AppResult.Failure -> throw AssertionError("findCachedAi failed: ${second.error}")
        is AppResult.Success -> second.value
      }
    assertNotNull("cached summary should be returned", cached)
    assertEquals("缓存速览", cached!!.output)
    assertTrue(cached.cached)
    assertEquals(11, cached.tokensIn)
    assertEquals(22, cached.tokensOut)

    val paths = drainRequestPaths()
    assertTrue(
      "expected root contents request in $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents?") },
    )
    assertTrue(
      "expected Chinese README request in $paths, was $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents/README.zh-CN.md?") },
    )
    assertEquals("README should be fetched only once: $paths", 2, paths.size)
  }

  @Test
  fun latestCachedSummary_readsLocalExactCacheWithoutAnyNetworkRequest(): Unit = runBlocking {
    seedRepo()
    seedReadme()
    seedSummary(output = "本地速览")
    val repository = repository()

    val summary = repository.latestCachedSummary(101L).expectSuccess()

    assertNotNull(summary)
    assertEquals("本地速览", summary!!.result.output)
    assertTrue(summary.result.cached)
    assertTrue(summary.configMatchesCurrent)
    assertEquals("a".repeat(40), summary.readmeSha)
    assertEquals(AppSettings.DEFAULT_MODEL, summary.model)
    assertEquals(0, server.requestCount)
    assertTrue(drainRequestPaths().isEmpty())
  }

  @Test
  fun latestCachedSummary_prefersCurrentConfigAndFiltersTargetLanguage(): Unit = runBlocking {
    seedRepo()
    seedReadme()
    // 旧模型的结果更新，但当前配置已有更早的缓存：应优先展示当前配置对应的结果。
    seedSummary(output = "旧模型结果", model = "old-model", createdAt = now + 1000L)
    seedSummary(output = "当前配置结果", createdAt = now - 1000L)
    val current = repository().latestCachedSummary(101L).expectSuccess()
    assertEquals("当前配置结果", current!!.result.output)
    assertTrue(current.configMatchesCurrent)

    // 当前目标语言为英文，只有中文速览时不跨语言拿来当主结果。
    val english = repository(MemorySettingsStore(AppSettings(targetLanguage = "en")))
    assertNull(english.latestCachedSummary(101L).expectSuccess())
    assertEquals(0, server.requestCount)
  }

  @Test
  fun checkSummaryFreshness_comparesRemoteReadmeShaAndThrottlesRepeatedChecks(): Unit = runBlocking {
    seedRepo()
    seedReadme()
    seedSummary()
    val repository = repository()
    val cached = repository.latestCachedSummary(101L).expectSuccess()!!
    val remoteSha = "b".repeat(40)
    server.enqueue(
      json(
        """[{"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file","sha":"$remoteSha"}]""",
      ),
    )

    val first = repository.checkSummaryFreshness(101L, cached).expectSuccess()
    assertTrue(first.readmeChanged)
    assertFalse(first.configChanged)
    assertNull(first.remoteError)

    // 10 分钟内重复检查复用内存中的远端 SHA，不再请求 GitHub。
    val second = repository.checkSummaryFreshness(101L, cached).expectSuccess()
    assertTrue(second.readmeChanged)
    val paths = drainRequestPaths()
    assertEquals(1, paths.size)
    assertEquals("/repos/octocat/hello-world/contents?ref=main", paths.single())
  }

  @Test
  fun checkSummaryFreshness_sameShaIsFreshAndRemoteErrorIsUnknown(): Unit = runBlocking {
    seedRepo()
    seedReadme()
    seedSummary()
    val cached = repository().latestCachedSummary(101L).expectSuccess()!!
    assertNotNull(cached)

    val freshRepo = repository()
    server.enqueue(
      json("""[{"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file","sha":"${"a".repeat(40)}"}]"""),
    )
    val fresh = freshRepo.checkSummaryFreshness(101L, cached).expectSuccess()
    assertFalse(fresh.readmeChanged)
    assertFalse(fresh.configChanged)
    assertNull(fresh.remoteError)
    drainRequestPaths()

    server.enqueue(MockResponse().setResponseCode(500).setBody("""{"message":"Server Error"}"""))
    val failed = repository().checkSummaryFreshness(101L, cached).expectSuccess()
    assertFalse(failed.readmeChanged)
    assertFalse(failed.hasStaleReason)
    assertTrue(failed.remoteError is AppError.Http)
    drainRequestPaths()
  }

  @Test
  fun checkSummaryFreshness_reportsChangedConfigEvenWhenReadmeIsSame(): Unit = runBlocking {
    seedRepo()
    seedReadme()
    seedSummary(output = "旧配置", model = "old-model")
    val cached = repository().latestCachedSummary(101L).expectSuccess()!!
    assertFalse(cached.configMatchesCurrent)
    server.enqueue(
      json("""[{"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file","sha":"${"a".repeat(40)}"}]"""),
    )

    val freshness = repository().checkSummaryFreshness(101L, cached).expectSuccess()

    assertFalse(freshness.readmeChanged)
    assertTrue(freshness.configChanged)
    assertTrue(freshness.hasStaleReason)
    assertNull(freshness.remoteError)
    drainRequestPaths()
  }

  @Test
  fun regenerateSummary_refreshesReadmeBeforeBypassingCacheEvenWhenRefreshSucceedsButAiFails() =
    runBlocking {
      seedRepo()
      seedReadme()
      seedSummary(output = "旧缓存")
      val newSha = "b".repeat(40)
      server.enqueue(
        json(
          """[{"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file","sha":"$newSha"}]""",
        ),
      )
      server.enqueue(json(readmeFileJson(newSha)))
      val secrets = MemorySecretStore()
      secrets.put(SecretStore.AI_API_KEY, "test-key")
      // AI 端点指向本地拒绝连接的 https 端口：README 刷新应已完成，随后 AI 失败而不是命中旧缓存。
      val settings =
        MemorySettingsStore(
          AppSettings(
            baseUrl = "https://127.0.0.1:1",
            keyConfigured = true,
          ),
        )
      val repository = repository(settingsStore = settings, secretStore = secrets)

      val failed = repository.regenerateSummary(101L, forceReadmeRefresh = true)
      assertTrue("old cache must be bypassed; was $failed", failed is AppResult.Failure)
      assertEquals(newSha, db.readmeDao().getReadme(101L)?.contentSha)
      assertEquals(0, db.aiCacheDao().count())

      val paths = drainRequestPaths()
      assertEquals(2, paths.size)
      assertTrue(paths[0].startsWith("/repos/octocat/hello-world/contents?"))
      assertTrue(paths[1].startsWith("/repos/octocat/hello-world/contents/README.zh-CN.md?"))
    }

  @Test
  fun findCachedAi_summary_returnsReadmeMissing_whenRepoHasNoReadme(): Unit = runBlocking {
    seedRepo()
    // 根目录没有可识别 README 时 getReadme 还会回退 /readme；这里模拟两个位置都没有。
    server.enqueue(json("[]"))
    server.enqueue(MockResponse().setResponseCode(404))

    val result = repository().findCachedAi(AiTask.README_SUMMARY, 101L)

    val error = (result as? AppResult.Failure)?.error
    assertTrue(
      "expected Validation(README_MISSING), was $result",
      error is AppError.Validation && error.reason == AppError.README_MISSING,
    )
    assertNull(db.readmeDao().getReadme(101L))
    val paths = drainRequestPaths()
    assertTrue(
      "expected root contents request in $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents?") },
    )
  }

  @Test
  fun generateAi_summary_autoLoadsMissingReadme_beforeCacheLookup(): Unit = runBlocking {
    seedRepo()
    // 根目录没有可识别 README 时 getReadme 还会回退 /readme；这里模拟两个位置都没有。
    server.enqueue(json("[]"))
    server.enqueue(MockResponse().setResponseCode(404))
    val secrets = MemorySecretStore()
    secrets.put(SecretStore.AI_API_KEY, "test-key")
    val repository = repository(secretStore = secrets)

    val result = repository.generateAi(AiTask.README_SUMMARY, 101L)

    val error = (result as? AppResult.Failure)?.error
    assertTrue(
      "expected Validation(README_MISSING), was $result",
      error is AppError.Validation && error.reason == AppError.README_MISSING,
    )
    assertNull(db.readmeDao().getReadme(101L))
    val paths = drainRequestPaths()
    assertTrue(
      "expected root contents request in $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents?") },
    )
  }

  private class MemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    private val state = MutableStateFlow(initial)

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

private fun <T> AppResult<T>.expectSuccess(): T =
  when (this) {
    is AppResult.Success -> value
    is AppResult.Failure -> throw AssertionError("expected success but was $error")
  }
