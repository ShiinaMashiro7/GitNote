package com.gitnote.app.data.repository

import android.content.Context
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.SecretStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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
 * 端到端验证首屏 README 后台预取：feed 元数据写库后，不等用户点开详情就自动请求
 * 根目录 contents 与中文 README，并把正文/封面写入缓存。
 */
@RunWith(AndroidJUnit4::class)
class ReadmePrefetchTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase
  private lateinit var server: MockWebServer
  private lateinit var scope: CoroutineScope
  private lateinit var http: OkHttpClient

  private val markdown = "# 中文说明\n\n![封面](images/cover.png)\n\n这是中文 README。\n"

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = GitNoteDatabase.buildInMemory(context)
    server = MockWebServer()
    server.start()
    http = OkHttpClient.Builder().connectTimeout(2, TimeUnit.SECONDS).readTimeout(2, TimeUnit.SECONDS).build()
    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  }

  @After
  fun tearDown() {
    scope.cancel()
    server.shutdown()
    db.close()
  }

  private fun json(body: String): MockResponse =
    MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)

  private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

  private fun repoJson(): String =
    """
    {
      "id": 101,
      "full_name": "octocat/hello-world",
      "name": "hello-world",
      "owner": {"login": "octocat", "id": 42, "avatar_url": "https://avatars.githubusercontent.com/u/42?v=4"},
      "description": "示例仓库",
      "language": "Kotlin",
      "stargazers_count": 10,
      "forks_count": 2,
      "topics": ["android"],
      "default_branch": "main",
      "html_url": "https://github.com/octocat/hello-world",
      "license": {"spdx_id": "MIT"},
      "is_archived": false,
      "pushed_at": "2026-01-02T00:00:00Z",
      "created_at": "2024-01-01T00:00:00Z",
      "updated_at": "2026-01-02T00:00:00Z"
    }
    """.trimIndent()

  private fun readmeFileJson(): String {
    val content = Base64.encodeToString(markdown.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    return """
      {
        "type": "file",
        "encoding": "base64",
        "name": "README.zh-CN.md",
        "path": "README.zh-CN.md",
        "content": "$content",
        "sha": "${"a".repeat(40)}"
      }
    """.trimIndent()
  }

  @Test
  fun refreshFeed_prefetchesChineseReadmeAndCoverInBackground(): Unit = runBlocking {
    server.enqueue(json("""{"total_count":1,"incomplete_results":false,"items":[${repoJson()}]}"""))
    // 根目录同时有中文与英文 README：应优先读取中文版。
    server.enqueue(
      json(
        """[
          {"name":"README.md","path":"README.md","type":"file"},
          {"name":"README.zh-CN.md","path":"README.zh-CN.md","type":"file"},
          {"name":"images","path":"images","type":"dir"}
        ]""",
      ),
    )
    server.enqueue(json(readmeFileJson()))

    val github =
      GitHubClient(
        httpClient = http,
        baseUrl = baseUrl(),
        tokenProvider = null,
        timeProvider = TimeProvider { 1_800_000_000_000L },
      )
    val auth = GitHubAuthClient(http, githubBaseUrl = baseUrl(), oauthBaseUrl = baseUrl())
    val repository =
      DefaultGitNoteRepository(
        db = db,
        settingsStore = MemorySettingsStore(),
        secretStore = MemorySecretStore(),
        github = github,
        authClient = auth,
        aiClient = AiClient(http),
        timeProvider = TimeProvider { 1_800_000_000_000L },
        backgroundScope = scope,
      )

    val result = repository.refreshFeed("android", SearchSort.BEST_MATCH, page = 1, force = true)
    assertTrue("refreshFeed should succeed: $result", result is com.gitnote.app.core.common.AppResult.Success)

    var readme: com.gitnote.app.data.local.ReadmeCacheEntity? = null
    repeat(100) {
      readme = db.readmeDao().getReadme(101)
      if (readme != null) return@repeat
      delay(50)
    }
    assertNotNull("README should be prefetched without opening detail", readme)
    assertEquals("README.zh-CN.md", readme!!.readmePath)
    assertEquals(markdown, readme.markdownText)

    val cover = db.repoDao().getRepo(101)?.coverUrl
    assertEquals(
      "https://cdn.jsdelivr.net/gh/octocat/hello-world@main/images/cover.png",
      cover,
    )

    val paths = mutableListOf<String>()
    while (true) {
      val request = server.takeRequest(300, TimeUnit.MILLISECONDS) ?: break
      paths += request.requestUrl!!.encodedPath + (request.requestUrl!!.encodedQuery?.let { "?$it" } ?: "")
    }
    assertTrue("expected search request in $paths", paths.any { it.startsWith("/search/repositories") })
    assertTrue(
      "expected root contents request in $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents?") },
    )
    assertTrue(
      "expected Chinese README file request in $paths, was $paths",
      paths.any { it.startsWith("/repos/octocat/hello-world/contents/README.zh-CN.md?") },
    )
  }

  private class MemorySettingsStore : SettingsStore {
    private val state = MutableStateFlow(AppSettings())

    override val settings: Flow<AppSettings> = state

    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit

    override suspend fun setRecordHistory(enabled: Boolean) = Unit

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
