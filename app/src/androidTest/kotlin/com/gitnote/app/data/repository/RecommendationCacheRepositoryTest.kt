package com.gitnote.app.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.data.remote.github.TokenProvider
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.SecretStore
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** 覆盖发现页的 GitHub 查询、候选队列、缓存续接和隐藏。 */
@RunWith(AndroidJUnit4::class)
class RecommendationCacheRepositoryTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase
  private lateinit var server: MockWebServer
  private lateinit var http: OkHttpClient
  private val now = 1_800_000_000_000L
  private val requestPaths = CopyOnWriteArrayList<String>()
  private val requestCounter = AtomicInteger(0)
  /** 指定一个 Topic，使其每次只返回少量候选。 */
  private var sparseTopic: String? = null
  private var sparseItemCount: Int? = null
  private val typeIndexByTopic =
    mapOf(
      "ai" to 0,
      "productivity" to 1,
      "lifestyle" to 2,
      "design" to 3,
      "developer-tools" to 4,
      "fun" to 5,
      "computer-vision" to 6,
      null to 7,
    )

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = GitNoteDatabase.buildInMemory(context)
    server = MockWebServer()
    server.dispatcher =
      object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
          val url = request.requestUrl ?: return MockResponse().setResponseCode(400)
          val query = url.queryParameter("q").orEmpty()
          val topic = query.split(" ").firstOrNull { it.startsWith("topic:") }?.removePrefix("topic:")
          val typeIndex = typeIndexByTopic[topic] ?: return MockResponse().setResponseCode(400)
          val perPage = url.queryParameter("per_page")?.toIntOrNull() ?: 30
          val page = url.queryParameter("page")?.toIntOrNull() ?: 1
          requestPaths += "${request.requestUrl?.encodedPath}?${url.encodedQuery}"
          requestCounter.incrementAndGet()
          val baseId = page * 100_000L + typeIndex * 10_000L
          val itemCount =
            if (topic == sparseTopic) (sparseItemCount ?: perPage) else perPage
          val items =
            (0 until itemCount).joinToString(prefix = "[", postfix = "]") { i ->
              val id = baseId + i
              """
              {
                "id": $id,
                "full_name": "owner$id/repo$id",
                "name": "repo$id",
                "owner": {"login": "owner$id", "id": $id},
                "description": "topic $topic page $page",
                "language": "Kotlin",
                "stargazers_count": ${i + 1},
                "forks_count": 1,
                "topics": ${if (topic == null) "[]" else "[\"$topic\"]"},
                "default_branch": "main",
                "html_url": "https://github.com/owner$id/repo$id",
                "is_archived": false
              }
              """.trimIndent()
            }
          val body =
            """{"total_count":1000,"incomplete_results":false,"items":$items}"""
          return MockResponse()
            .setResponseCode(200)
            .setHeader("Content-Type", "application/json")
            .setBody(body)
        }
      }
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

  private class MemorySettingsStore(
    initial: AppSettings,
    var legacyDismissedIds: Set<Long>,
  ) : SettingsStore {
    private val state = MutableStateFlow(initial)

    override val settings: Flow<AppSettings> = state

    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit

    override suspend fun setRecordHistory(enabled: Boolean) = Unit

    override suspend fun setDebugLoggingEnabled(enabled: Boolean) = Unit

    override suspend fun setNetworkProxy(enabled: Boolean, host: String, port: Int) = Unit

    override suspend fun setTranslationEngine(engine: TranslationEngine) = Unit

    override suspend fun setTranslateRepoDescriptions(enabled: Boolean) = Unit

    override suspend fun saveAiConfig(baseUrl: String, model: String) = Unit

    override suspend fun setBaseUrl(baseUrl: String) = Unit

    override suspend fun setModel(model: String) = Unit

    override suspend fun setTargetLanguage(targetLanguage: String) = Unit

    override suspend fun addRecentSearch(query: String) = Unit

    override suspend fun clearRecentSearches() = Unit

    override suspend fun recordAiUsage(tokens: Long, costMicros: Long?) = Unit

    override suspend fun clearAll() {
      state.value = AppSettings()
    }

    override fun observeSelectedInterests(): Flow<List<DiscoverCategory>> =
      state.map { it.selectedInterests }

    override suspend fun getLegacyDismissedRepoIds(): Set<Long> = legacyDismissedIds

    override suspend fun removeLegacyDismissedRepoIds(repoIds: Set<Long>) {
      legacyDismissedIds -= repoIds
    }

    override suspend fun setSelectedInterests(categories: List<DiscoverCategory>) {
      state.value = state.value.copy(selectedInterests = categories)
    }
  }

  private fun repository(
    interests: List<DiscoverCategory> = emptyList(),
    customTags: List<DiscoverCategory> = emptyList(),
    settings: SettingsStore = MemorySettingsStore(
      AppSettings(selectedInterests = interests, customTags = customTags),
      emptySet(),
    ),
  ): DefaultGitNoteRepository {
    val secrets =
      object : SecretStore {
        override suspend fun put(key: String, value: String) = Unit

        override suspend fun get(key: String): String? = null

        override suspend fun delete(key: String) = Unit

        override suspend fun has(key: String): Boolean = false

        override suspend fun clearAll() = Unit
      }
    val github =
      GitHubClient(
        httpClient = http,
        baseUrl = baseUrl(),
        tokenProvider = TokenProvider { null },
        timeProvider = TimeProvider { now },
        webBaseUrl = baseUrl(),
      )
    val auth = GitHubAuthClient(http, githubBaseUrl = baseUrl(), oauthBaseUrl = baseUrl())
    return DefaultGitNoteRepository(
      db = db,
      settingsStore = settings,
      secretStore = secrets,
      github = github,
      authClient = auth,
      aiClient = AiClient(http),
      timeProvider = TimeProvider { now },
    )
  }

  @Test
  fun legacyDismissal_canBeRestoredFromHiddenProjectsAfterUpgrade(): Unit = runBlocking {
    val category = DiscoverCategory.AI_TOOLS
    val query = FeedQueries.discoverQuery(category)
    val sort = FeedQueries.discoverSort(category)
    val initial = repository()
    assertTrue(initial.refreshFeed(query, sort, page = 1, force = false) is AppResult.Success)
    val originalIds = initial.observeFeed(query, sort, page = 1).first().map { it.repo.id }
    val dismissed = originalIds.first()
    val settings = MemorySettingsStore(AppSettings(), setOf(dismissed))
    val upgraded = repository(settings = settings)
    upgraded.ensureInitialized()

    assertTrue(settings.legacyDismissedIds.isEmpty())
    assertEquals(listOf(dismissed), upgraded.observeHiddenRepos().first().map { it.repo.id })
    assertEquals(originalIds - dismissed, upgraded.observeFeed(query, sort, page = 1).first().map { it.repo.id })

    assertTrue(upgraded.setHidden(dismissed, false) is AppResult.Success)
    assertTrue(upgraded.observeHiddenRepos().first().isEmpty())
    assertEquals(originalIds, upgraded.observeFeed(query, sort, page = 1).first().map { it.repo.id })
  }

  private fun assertEveryRequestHasPerPage(expected: Int) {
    assertEquals(requestCounter.get(), requestPaths.size)
    requestPaths.forEach { path ->
      assertTrue("unexpected path: $path", path.contains("per_page=$expected&") || path.endsWith("per_page=$expected"))
    }
  }

  @Test
  fun customTag_filtersChannelAndRecommendationByEnglishTopic(): Unit = runBlocking {
    val tag = checkNotNull(DiscoverCategory.custom("计算机视觉", "computer-vision"))
    val repo = repository(interests = listOf(tag), customTags = listOf(tag))
    for (category in listOf(tag, DiscoverCategory.FOR_YOU)) {
      requestPaths.clear()
      val query = FeedQueries.discoverQuery(category)
      val sort = FeedQueries.discoverSort(category)
      val result = repo.refreshFeed(query, sort, page = 1, force = false)
      assertTrue("Expected $query to load, got $result", result is AppResult.Success)
      assertTrue(requestPaths.isNotEmpty())
      assertTrue(requestPaths.all {
        server.url(it).queryParameter("q") == "topic:computer-vision archived:false fork:false"
      })
      val cards = repo.observeFeed(query, sort, 1).first()
      assertTrue(cards.isNotEmpty())
      assertTrue(cards.all { tag.topic in it.repo.topics })
    }
  }

  @Test
  fun forYouRefresh_loadsEightPageBatch_thenServesOnePageAtATime_fromRawQueue(): Unit =
    runBlocking {
      val query = FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU)
      val sort = FeedQueries.discoverSort(DiscoverCategory.FOR_YOU)
      val repo = repository(FeedQueries.DEFAULT_HOME_CHANNELS)

      // 四个已选主题各取 48 条，队列每次只交付 24 条。
      val first = repo.refreshFeed(query, sort, page = 1, force = false)
      assertTrue("expected success but was $first", first is AppResult.Success)
      assertEquals(4, requestCounter.get())
      assertEveryRequestHasPerPage(48)
      val firstIds = repo.observeFeed(query, sort, 1).first().map { it.repo.id }
      assertEquals(24, firstIds.size)
      assertEquals(
        listOf(0, 1, 3, 4).flatMap { index -> (0L until 6L).map { 100_000L + index * 10_000L + it } },
        firstIds,
      )

      // 第 2～8 页都从同一批原始候选队列临时拼接，不联网；每页严格 24 条且不重复。
      val shown = firstIds.toMutableSet()
      for (page in 2..8) {
        assertTrue(repo.refreshFeed(query, sort, page = page, force = false) is AppResult.Success)
        assertEquals("page $page should be served from the 8-page candidate queue", 4, requestCounter.get())
        val ids = repo.observeFeed(query, sort, page).first().map { it.repo.id }
        assertEquals(24, ids.size)
        assertTrue(shown.intersect(ids.toSet()).isEmpty())
        shown += ids
      }
      assertEquals(192, shown.size)

      // 队列 8 页耗尽后，第 9 页才重新装填 8 页：请求数从 4 增加到 8。
      assertTrue(repo.refreshFeed(query, sort, page = 9, force = false) is AppResult.Success)
      assertEquals(8, requestCounter.get())
      assertEveryRequestHasPerPage(48)
      val ninthIds = repo.observeFeed(query, sort, 9).first().map { it.repo.id }
      assertEquals(24, ninthIds.size)
      assertTrue(shown.intersect(ninthIds.toSet()).isEmpty())
      shown += ninthIds

      // 下拉刷新：从当前队列取一页（24 条）写回第 1 页；队列还有 7 页，不联网、不重复。
      assertTrue(
        repo.refreshFeed(FeedQueries.discoverNextBatchQuery(DiscoverCategory.FOR_YOU), sort, 1, force = false) is
          AppResult.Success,
      )
      assertEquals(8, requestCounter.get())
      val refreshedFirstIds = repo.observeFeed(query, sort, 1).first().map { it.repo.id }
      assertEquals(24, refreshedFirstIds.size)
      assertTrue(shown.intersect(refreshedFirstIds.toSet()).isEmpty())
      shown += refreshedFirstIds

      // 关键回归：刷新后加载第二页必须从队列临时拼接，不能命中刷新前遗留的第 2 页磁盘缓存。
      assertTrue(repo.refreshFeed(query, sort, page = 2, force = false) is AppResult.Success)
      assertEquals(8, requestCounter.get())
      val refreshedSecondIds = repo.observeFeed(query, sort, 2).first().map { it.repo.id }
      assertEquals(24, refreshedSecondIds.size)
      assertTrue(shown.intersect(refreshedSecondIds.toSet()).isEmpty())

      val invalidPage = repo.refreshFeed(query, sort, page = 0, force = false)
      assertTrue("page numbering starts at one", invalidPage is AppResult.Failure)
    }

  @Test
  fun finalGitHubPageRetainsCandidatesUpToThe1000ResultBoundary(): Unit = runBlocking {
    val category = DiscoverCategory.AI_TOOLS
    val query = FeedQueries.discoverQuery(category)
    val sort = FeedQueries.discoverSort(category)
    val repo = repository()
    val seen = mutableSetOf<Long>()
    for (page in 1..42) {
      val result = repo.refreshFeed(query, sort, page = page, force = false)
      assertTrue("page $page: $result", result is AppResult.Success)
      val cards = repo.observeFeed(query, sort, page).first()
      assertEquals(if (page == 42) 16 else 24, cards.size)
      assertTrue(cards.all { seen.add(it.repo.id) })
      assertEquals(page < 42, (result as AppResult.Success).value.hasMore)
    }
    assertEquals(1_000, seen.size)
    assertEquals(11, requestCounter.get())
    val nextBatch = FeedQueries.discoverNextBatchQuery(category)
    val firstPage = repo.observeFeed(query, sort, 1).first().map { it.repo.id }
    assertTrue(repo.refreshFeed(nextBatch, sort, 1, force = true) is AppResult.Failure)
    assertEquals(firstPage, repo.observeFeed(query, sort, 1).first().map { it.repo.id })
    assertEquals(11, requestCounter.get())
  }

  @Test
  fun sparseType_pageIsStillToppedUpTo24FromOtherTypes_untilAllTypesExhausted(): Unit =
    runBlocking {
      sparseTopic = "ai"
      sparseItemCount = 20
      val query = FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU)
      val sort = FeedQueries.discoverSort(DiscoverCategory.FOR_YOU)
      val repo = repository(FeedQueries.DEFAULT_HOME_CHANNELS)
      val shown = HashSet<Long>()
      for (page in 1..7) {
        val result = repo.refreshFeed(query, sort, page = page, force = false)
        assertTrue("page $page expected success but was $result", result is AppResult.Success)
        val ids = repo.observeFeed(query, sort, page).first().map { it.repo.id }
        // AI 工具只有 20 条候选；当其他类型还剩候选时，前 7 页必须每页补满 24 条，不能提前输出半页。
        assertEquals("page $page must still have 24 cards", 24, ids.size)
        assertTrue(shown.intersect(ids.toSet()).isEmpty())
        shown += ids
      }
      // 只有所有类型耗尽时才允许尾页不足 24 条；这里其他 3 个类型仍有下一页，hasMore 必须保持 true。
      assertTrue(repo.refreshFeed(query, sort, page = 8, force = false) is AppResult.Success)
      assertEquals(24, repo.observeFeed(query, sort, 8).first().size)
    }

  @Test
  fun processRestartAfterPullRefresh_doesNotMixOldPagesOrRewriteVisiblePrefix(): Unit =
    runBlocking {
      val query = FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU)
      val sort = FeedQueries.discoverSort(DiscoverCategory.FOR_YOU)
      val nextQuery = FeedQueries.discoverNextBatchQuery(DiscoverCategory.FOR_YOU)
      val repo = repository()

      // 批次 A：展示并缓存 1..3 页；页 2、3 属于 A，留在磁盘上。
      for (page in 1..3) {
        assertTrue(repo.refreshFeed(query, sort, page, force = false) is AppResult.Success)
      }
      val oldPage2 = repo.observeFeed(query, sort, 2).first().map { it.repo.id }
      val oldPage3 = repo.observeFeed(query, sort, 3).first().map { it.repo.id }

      // 下拉刷新：只替换第 1 页为批次 B，磁盘上的第 2、3 页仍是 A 的旧缓存。
      assertTrue(repo.refreshFeed(nextQuery, sort, page = 1, force = true) is AppResult.Success)
      val page1B = repo.observeFeed(query, sort, 1).first().map { it.repo.id }

      // 模拟进程重启：新仓库实例没有内存会话，但同一份 Room 缓存还在。
      val restarted = repository()
      assertTrue(restarted.refreshFeed(query, sort, 1, force = false) is AppResult.Success)
      assertEquals(page1B, restarted.observeFeed(query, sort, 1).first().map { it.repo.id })

      // 继续加载第 2 页：不能复用刷新前批次 A 的旧页，而是从续接会话写出一页全新的 24 条。
      assertTrue(restarted.refreshFeed(query, sort, 2, force = false) is AppResult.Success)
      val page2 = restarted.observeFeed(query, sort, 2).first().map { it.repo.id }
      assertEquals(24, page2.size)
      assertNotEquals("old page 2 from the previous batch must not be reused", oldPage2, page2)
      assertEquals(page1B, restarted.observeFeed(query, sort, 1).first().map { it.repo.id })

      // 第 3、4 页继续用同一续接会话；旧页 3 不能被复用，更不能把已展示的第 1 页整体重写。
      assertTrue(restarted.refreshFeed(query, sort, 3, force = false) is AppResult.Success)
      val page3 = restarted.observeFeed(query, sort, 3).first().map { it.repo.id }
      assertNotEquals("old page 3 from the previous batch must not be reused", oldPage3, page3)
      assertTrue(restarted.refreshFeed(query, sort, 4, force = false) is AppResult.Success)
      assertEquals(24, restarted.observeFeed(query, sort, 4).first().size)
      assertEquals(
        "page 1 already on screen must stay untouched while more pages load",
        page1B,
        restarted.observeFeed(query, sort, 1).first().map { it.repo.id },
      )

      // 已展示的 4 页 = 96 条互不重复；第 1 页保持刷新后的批次 B。
      val ids = (1..4).flatMap { page ->
        restarted.observeFeed(query, sort, page).first().map { it.repo.id }
      }
      assertEquals(96, ids.toSet().size)
    }

  @Test
  fun processRestartContinuation_keepsPagingPastFilteredFirstBatch(): Unit =
    runBlocking {
      val category = DiscoverCategory.AI_TOOLS
      val query = FeedQueries.discoverQuery(category)
      val sort = FeedQueries.discoverSort(category)
      val nextQuery = FeedQueries.discoverNextBatchQuery(category)
      val repo = repository()

      // 先展示 1..3 页并下拉刷新一次：第 1 页来自同一个 GitHub 响应页，续接会话重新取第 1 页时
      // 会有一部分候选因“已展示”被排除，不能因此就把整个 type 判成耗尽。
      for (page in 1..3) {
        assertTrue(repo.refreshFeed(query, sort, page, force = false) is AppResult.Success)
      }
      assertTrue(repo.refreshFeed(nextQuery, sort, page = 1, force = true) is AppResult.Success)
      val page1 = repo.observeFeed(query, sort, 1).first().map { it.repo.id }

      val restarted = repository()
      assertTrue(restarted.refreshFeed(query, sort, 1, force = false) is AppResult.Success)
      assertEquals(page1, restarted.observeFeed(query, sort, 1).first().map { it.repo.id })

      // 续接会话继续翻页；每页仍严格 24 条，且与第 1 页及彼此不重复。
      for (page in 2..6) {
        val result = restarted.refreshFeed(query, sort, page, force = false)
        assertTrue("page $page should succeed but was $result", result is AppResult.Success)
        val ids = restarted.observeFeed(query, sort, page).first().map { it.repo.id }
        assertEquals("page $page must still contain 24 items", 24, ids.size)
      }
      val allIds = (1..6).flatMap { page ->
        restarted.observeFeed(query, sort, page).first().map { it.repo.id }
      }
      assertEquals(144, allIds.toSet().size)
      assertEquals(page1, restarted.observeFeed(query, sort, 1).first().map { it.repo.id })
    }

  @Test
  fun selectedInterests_restrictForYouToChosenTypes_andDisableThemWithEmptySelection(): Unit =
    runBlocking {
      val query = FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU)
      val sort = FeedQueries.discoverSort(DiscoverCategory.FOR_YOU)
      val repo = repository(listOf(DiscoverCategory.AI_TOOLS, DiscoverCategory.DESIGN))

      val result = repo.refreshFeed(query, sort, page = 1, force = false)
      assertTrue("expected success but was $result", result is AppResult.Success)
      // 2 个喜好 → 每页配额 12；一次装填 8 页 = 每个 type 96 条，共 2 个 Search 请求。
      assertEquals(2, requestCounter.get())
      assertEveryRequestHasPerPage(96)
      val cards = repo.observeFeed(query, sort, 1).first()
      assertEquals(24, cards.size)
      val topics = cards.flatMap { it.repo.topics }.toSet()
      assertTrue(topics.contains("ai"))
      assertTrue(topics.contains("design"))
      assertTrue("unselected types must not be fetched: $topics", topics.none { it == "lifestyle" || it == "fun" })

      // 改成其它喜好：旧会话与旧磁盘页都必须失效，不能继续返回 AI/设计 的旧卡片。
      assertTrue(repo.setSelectedInterests(listOf(DiscoverCategory.PRODUCTIVITY)) is AppResult.Success)
      requestPaths.clear()
      requestCounter.set(0)
      val second = repo.refreshFeed(query, sort, page = 1, force = false)
      assertTrue("expected success but was $second", second is AppResult.Success)
      // 1 个 type：每页 24，一次装填 8 页需要 192 条；单次 per_page 上限 100，
      // 因此拆成两次 96 条的请求，正好凑满 192 条原始候选队列。
      assertEquals(2, requestCounter.get())
      assertEveryRequestHasPerPage(96)
      val secondCards = repo.observeFeed(query, sort, 1).first()
      assertEquals(24, secondCards.size)
      assertEquals(setOf("productivity"), secondCards.flatMap { it.repo.topics }.toSet())
      assertTrue(cards.map { it.repo.id }.intersect(secondCards.map { it.repo.id }.toSet()).isEmpty())

      // 清空喜好后按新范围取数，即使应用在此时重启。
      assertTrue(repo.setSelectedInterests(emptyList()) is AppResult.Success)
      requestPaths.clear()
      requestCounter.set(0)
      val third = repository().refreshFeed(query, sort, page = 1, force = false)
      assertTrue("expected success but was $third", third is AppResult.Success)
      assertEquals(2, requestCounter.get())
      assertEveryRequestHasPerPage(96)
      assertTrue(requestPaths.all {
        server.url(it).queryParameter("q") == "archived:false fork:false"
      })
      assertEquals(24, repo.observeFeed(query, sort, 1).first().size)

      // 喜好最多 4 个：仓库层会去重/过滤并截断到内置顺序的前 4 个。
      assertTrue(
        repo.setSelectedInterests(
          listOf(
            DiscoverCategory.AI_TOOLS,
            DiscoverCategory.PRODUCTIVITY,
            DiscoverCategory.LIFESTYLE,
            DiscoverCategory.DESIGN,
            DiscoverCategory.DEVELOPMENT,
            DiscoverCategory.FUN,
          ),
        ) is AppResult.Success,
      )
      requestPaths.clear()
      requestCounter.set(0)
      assertTrue(repo.refreshFeed(query, sort, page = 1, force = false) is AppResult.Success)
      assertEquals(4, requestCounter.get())
      assertEveryRequestHasPerPage(48)
    }

  @Test
  fun categoryRefresh_usesOneTypeQueryOf24_andProcessRestartReusesDiskCacheWithoutRequests(): Unit =
    runBlocking {
      val category = DiscoverCategory.AI_TOOLS
      val query = FeedQueries.discoverQuery(category)
      val sort = FeedQueries.discoverSort(category)
      val repo = repository()

      val first = repo.refreshFeed(query, sort, page = 1, force = false)
      assertTrue("expected success but was $first", first is AppResult.Success)
      // 单一 type：每页配额 24，一次装填 8 页 = 192 条候选（两次 per_page=96 请求）；
      // 页面仍然只展示第 1 页 24 条，剩余 7 页留在原始候选队列里。
      assertEquals(2, requestCounter.get())
      assertEveryRequestHasPerPage(96)
      assertEquals(24, repo.observeFeed(query, sort, 1).first().size)
      // 第 2～8 页都从同一批队列取，不再联网。
      assertTrue(repo.refreshFeed(query, sort, page = 2, force = false) is AppResult.Success)
      assertEquals(2, requestCounter.get())
      assertEquals(24, repo.observeFeed(query, sort, 2).first().size)
      for (page in 3..8) {
        assertTrue(repo.refreshFeed(query, sort, page = page, force = false) is AppResult.Success)
        assertEquals(24, repo.observeFeed(query, sort, page).first().size)
      }
      assertEquals(2, requestCounter.get())

      // 模拟进程重启：新仓库实例没有内存会话/候选池，但磁盘页缓存仍在，不应联网。
      val restarted = repository()
      val cached = restarted.refreshFeed(query, sort, page = 1, force = false)
      assertTrue("expected cached success but was $cached", cached is AppResult.Success)
      assertEquals(2, requestCounter.get())
      val cards = restarted.observeFeed(query, sort, 1).first()
      assertEquals(24, cards.size)

      // 在分类 tab 上调整“兴趣”只影响“推荐”，当前分类已显示的理由标签不应被清空。
      assertTrue(restarted.setSelectedInterests(listOf(DiscoverCategory.DESIGN)) is AppResult.Success)
      val afterInterestChange = restarted.observeFeed(query, sort, 1).first()
      assertEquals(24, afterInterestChange.size)
      assertFalse(
        "category results should not leak into the global recommendation feed",
        restarted.observeFeed(FeedQueries.discoverQuery(DiscoverCategory.FOR_YOU), sort, 1).first().isNotEmpty(),
      )
    }
}
