package com.gitnote.app.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.local.GithubAccountEntity
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.data.remote.github.TokenProvider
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
 * 回归：Star 列表超过搜索页大小（24）时，完整同步必须把每个仓库都写入 repo_cache，
 * 否则随后写 star_state 会因外键约束失败，界面表现为“登录后打开 Star 失败”。
 */
@RunWith(AndroidJUnit4::class)
class StarSyncRepositoryTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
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
  }

  @After
  fun tearDown() {
    server.shutdown()
    db.close()
  }

  private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

  private fun repoJson(id: Long): String =
    """
    {
      "id": $id,
      "full_name": "owner$id/repo$id",
      "name": "repo$id",
      "owner": {"login": "owner$id", "id": $id},
      "description": "星标仓库 $id",
      "language": "Kotlin",
      "stargazers_count": $id,
      "forks_count": 1,
      "topics": ["ai"],
      "default_branch": "main",
      "html_url": "https://github.com/owner$id/repo$id",
      "is_archived": false
    }
    """.trimIndent()

  private fun pageResponse(ids: LongRange, nextUrl: String? = null): MockResponse {
    val body = ids.joinToString(prefix = "[", postfix = "]") { repoJson(it) }
    val response =
      MockResponse()
        .setResponseCode(200)
        .setHeader("Content-Type", "application/json")
        .setBody(body)
    if (nextUrl != null) {
      response.addHeader("Link", "<$nextUrl>; rel=\"next\"")
    }
    return response
  }

  private fun repository(tokenStore: MemorySecretStore): DefaultGitNoteRepository {
    val github =
      GitHubClient(
        httpClient = http,
        baseUrl = baseUrl(),
        tokenProvider = TokenProvider { tokenStore.get(SecretStore.GITHUB_TOKEN) },
        timeProvider = TimeProvider { now },
        webBaseUrl = baseUrl(),
      )
    val auth = GitHubAuthClient(http, githubBaseUrl = baseUrl(), oauthBaseUrl = baseUrl())
    return DefaultGitNoteRepository(
      db = db,
      settingsStore = MemorySettingsStore(),
      secretStore = tokenStore,
      github = github,
      authClient = auth,
      aiClient = AiClient(http),
      timeProvider = TimeProvider { now },
    )
  }

  @Test
  fun refreshStarredRepos_syncsMoreThan24ReposWithoutForeignKeyFailure(): Unit = runBlocking {
    val secrets = MemorySecretStore().apply { put(SecretStore.GITHUB_TOKEN, "test-token") }
    db.accountDao().upsertAccount(
      GithubAccountEntity(
        githubUserId = 1L,
        login = "octocat",
        scopes = "public_repo",
        authenticatedAt = now - 1_000L,
        lastCheckedAt = now - 1_000L,
        starListSyncedAt = null,
      ),
    )
    // 第 1 页 100 条；第 2 页 25 条。合计 125 条，远大于旧的 24 条截断。
    server.enqueue(pageResponse(1L..100L, nextUrl = "${baseUrl()}/user/starred?page=2&per_page=100"))
    server.enqueue(pageResponse(101L..125L))

    val result = repository(secrets).refreshStarredRepos(force = true)

    assertTrue("expected success but was $result", result is AppResult.Success)
    val stars = db.starDao().getConfirmedStarRepoIds()
    assertEquals(125, stars.size)
    assertEquals((1L..125L).toList(), stars.sorted())
    for (id in 1L..125L) {
      assertNotNull("repo_cache must contain starred repo $id", db.repoDao().getRepo(id))
      assertEquals("owner$id/repo$id", db.repoDao().getRepo(id)!!.fullName)
    }
    val starCards = repository(secrets).observeStarRepos().first()
    assertEquals(125, starCards.size)
    assertEquals(now, db.accountDao().getAccount()!!.starListSyncedAt!!)

    val firstRequest = server.takeRequest(1, TimeUnit.SECONDS)
    val secondRequest = server.takeRequest(1, TimeUnit.SECONDS)
    assertNotNull(firstRequest)
    assertNotNull(secondRequest)
    assertTrue(firstRequest!!.path!!.contains("/user/starred"))
    assertTrue(firstRequest.path!!.contains("page=1"))
    assertTrue(secondRequest!!.path!!.contains("page=2"))
    assertEquals(null, server.takeRequest(200, TimeUnit.MILLISECONDS))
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
