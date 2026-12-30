package com.gitnote.app.data.repository

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.AppResult
import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.common.TimeProvider
import com.gitnote.app.core.model.AiTask
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.AuthorRepoSort
import com.gitnote.app.core.model.SearchSort
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.core.model.TranslationReadiness
import com.gitnote.app.data.local.AiResultCacheEntity
import com.gitnote.app.data.local.GitNoteDatabase
import com.gitnote.app.data.local.RepoCacheEntity
import com.gitnote.app.data.local.SearchPageCacheEntity
import com.gitnote.app.data.local.StorageDefaults
import com.gitnote.app.data.remote.ai.AiClient
import com.gitnote.app.data.remote.github.GitHubAuthClient
import com.gitnote.app.data.remote.github.GitHubClient
import com.gitnote.app.data.translation.LocalTranslationBackend
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.SecretStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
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
 * 仓库层本地翻译分流：
 * - 不要求 AI Key、不计 AI 用量（billable=false）；
 * - 本地缓存独立于 AI 缓存，第二次命中不再调用后端；
 * - 真正需要翻译时才检查目标语言包，纯中文/无需翻译的片段不要求语言包；
 * - 切换回 AI 后仍按原逻辑要求 AI Key；
 * - 语言包状态/下载/删除委托给后端。
 */
@RunWith(AndroidJUnit4::class)
class LocalTranslationRepositoryTest {
  private lateinit var context: Context
  private lateinit var db: GitNoteDatabase
  private lateinit var http: OkHttpClient
  private lateinit var settings: MemorySettingsStore
  private lateinit var backend: FakeLocalBackend
  private val now = 1_800_000_000_000L

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    db = GitNoteDatabase.buildInMemory(context)
    http =
      OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()
    settings = MemorySettingsStore(AppSettings(translationEngine = TranslationEngine.LOCAL))
    backend = FakeLocalBackend()
  }

  @After
  fun tearDown() {
    db.close()
  }

  private suspend fun seedRepo(description: String = "示例仓库") {
    db.repoDao().upsertRepo(
      RepoCacheEntity(
        repoId = 101L,
        fullName = "octocat/hello-world",
        ownerLogin = "octocat",
        repoName = "hello-world",
        description = description,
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
    backgroundScope: CoroutineScope? = null,
    secretStore: SecretStore = MemorySecretStore(),
  ): DefaultGitNoteRepository {
    val github = GitHubClient(httpClient = http, baseUrl = "https://api.github.com", tokenProvider = null)
    val auth = GitHubAuthClient(http, githubBaseUrl = "https://api.github.com", oauthBaseUrl = "https://github.com")
    return DefaultGitNoteRepository(
      db = db,
      settingsStore = settings,
      secretStore = secretStore,
      github = github,
      authClient = auth,
      aiClient = AiClient(http),
      timeProvider = TimeProvider { now },
      localTranslationBackend = backend,
      backgroundScope = backgroundScope,
    )
  }

  @Test
  fun tagTranslation_usesEnglishAndFormatsAnEditableTopic(): Unit = runBlocking {
    val repository = repository()
    assertEquals(
      AppResult.Failure(AppError.Validation(AppError.LOCAL_TRANSLATION_PACK_MISSING)),
      repository.translateDiscoverTag("计算机视觉"),
    )
    backend.downloaded += "zh-CN"
    backend.translateResult = { AppResult.Success("Computer Vision") }
    assertEquals(AppResult.Success("computer-vision"), repository.translateDiscoverTag("计算机视觉"))
    assertEquals(listOf("计算机视觉"), backend.translateTexts)
    assertEquals(listOf("zh-CN" to "en"), backend.translateDirections)
    assertEquals(AppResult.Success("web-tools"), repository.translateDiscoverTag("Web Tools"))
    assertEquals(1, backend.translateTexts.size)
  }

  @Test
  fun localTranslation_worksWithoutAiKey_cachesSeparately_andDoesNotRecordUsage(): Unit = runBlocking {
    seedRepo()
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("你好，世界") }
    val repository = repository()
    val blockHash = CacheKeys.sha256Hex("# Hello world")

    val first = repository.translateReadmeBlock(101L, blockHash, "# Hello world")
    val firstValue =
      when (first) {
        is AppResult.Success -> first.value
        is AppResult.Failure -> throw AssertionError("local translation failed: ${first.error}")
      }
    assertEquals("# 你好，世界", firstValue.output)
    assertFalse(firstValue.cached)
    assertFalse(firstValue.billable)
    assertNull(firstValue.tokensIn)
    assertNull(firstValue.tokensOut)
    assertEquals(listOf("Hello world"), backend.translateTexts)
    assertEquals(1, backend.requiresPackChecks)
    assertEquals(0, settings.recordUsageCalls)

    val cached = db.aiCacheDao().find(
      CacheKeys.readmeBlockCacheKey(
        repoId = 101L,
        blockHash = blockHash,
        targetLanguage = "zh-CN",
        provider = "local",
        endpointFingerprint = CacheKeys.endpointFingerprint("local://mlkit-translate"),
        model = "mlkit-v1",
        promptVersion = 1,
        preprocessVersion = 1,
      ),
    )
    assertNotNull("local translation should be cached", cached)
    assertEquals("# 你好，世界", cached!!.outputText)
    assertEquals("local", cached.provider)
    assertNull(cached.tokensIn)

    val second = repository.translateReadmeBlock(101L, blockHash, "# Hello world")
    val secondValue = (second as AppResult.Success).value
    assertTrue(secondValue.cached)
    assertFalse(secondValue.billable)
    assertEquals("# 你好，世界", secondValue.output)
    assertEquals(1, backend.translateTexts.size)
    assertEquals(0, settings.recordUsageCalls)
  }

  @Test
  fun localTranslation_requiresTargetPackOnlyWhenTextNeedsTranslation(): Unit = runBlocking {
    seedRepo()
    val repository = repository()

    // 目标语言就是中文：纯中文块无需任何语言包，直接返回原文。
    val chinese = repository.translateReadmeBlock(
      101L,
      CacheKeys.sha256Hex("# 你好世界\n\n这是中文段落。"),
      "# 你好世界\n\n这是中文段落。",
    )
    val chineseValue = (chinese as AppResult.Success).value
    assertEquals("# 你好世界\n\n这是中文段落。", chineseValue.output)
    assertFalse(chineseValue.cached)
    assertFalse(chineseValue.billable)
    assertTrue(backend.translateTexts.isEmpty())

    // 需要英译中但未下载中文语言包：明确提示，且不调用翻译。
    val english = repository.translateReadmeBlock(101L, CacheKeys.sha256Hex("# Goodbye"), "# Goodbye")
    val failure = english as AppResult.Failure
    val error = failure.error as AppError.Validation
    assertTrue("unexpected reason: ${error.reason}", error.reason.contains("语言包未下载"))
    assertTrue(backend.translateTexts.isEmpty())

    // 下载后（后端已记录 downloaded）同一块可以翻译。
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("再见") }
    val retried = repository.translateReadmeBlock(101L, CacheKeys.sha256Hex("# Goodbye"), "# Goodbye")
    assertEquals("# 再见", (retried as AppResult.Success).value.output)
    assertEquals(listOf("Goodbye"), backend.translateTexts)
  }

  @Test
  fun localTranslation_toEnglishStillRequiresChineseModel(): Unit = runBlocking {
    seedRepo()
    settings.state.value = settings.state.value.copy(targetLanguage = "en")
    backend.translateResult = { text -> AppResult.Success("Hello world") }
    val repository = repository()

    // 目标英文同样需要非内置的简体中文模型（当前只有中英互译）。
    val missing = repository.translateReadmeBlock(101L, CacheKeys.sha256Hex("# 你好世界"), "# 你好世界")
    val failure = missing as AppResult.Failure
    assertTrue((failure.error as AppError.Validation).reason.contains("简体中文语言包"))
    assertTrue(backend.translateTexts.isEmpty())

    backend.downloaded += "zh-CN"
    val translated = repository.translateReadmeBlock(101L, CacheKeys.sha256Hex("# 你好世界"), "# 你好世界")
    val value = (translated as AppResult.Success).value
    assertEquals("# Hello world", value.output)
    assertFalse(value.billable)
    assertEquals(listOf("你好世界"), backend.translateTexts)
  }

  @Test
  fun switchingBackToAi_stillRequiresAiKey(): Unit = runBlocking {
    seedRepo()
    backend.downloaded += "zh-CN"
    settings.state.value = settings.state.value.copy(translationEngine = TranslationEngine.AI)
    val result = repository().translateReadmeBlock(101L, CacheKeys.sha256Hex("# Hello"), "# Hello")
    val failure = result as AppResult.Failure
    assertEquals(AppError.NoAiKey, failure.error)
    assertTrue(backend.translateTexts.isEmpty())
  }

  @Test
  fun translationReadiness_reflectsCurrentEngine_keyAndChinesePack(): Unit = runBlocking {
    seedRepo()
    var repository = repository()

    // 默认本地引擎：既没有 AI Key 也没有中文语言包。
    assertEquals(
      TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK,
      repository.translationReadiness(),
    )

    backend.downloaded += "zh-CN"
    assertEquals(TranslationReadiness.READY, repository.translationReadiness())

    settings.state.value = settings.state.value.copy(translationEngine = TranslationEngine.AI)
    assertEquals(TranslationReadiness.NO_AI_KEY, repository.translationReadiness())

    backend.downloaded.clear()
    assertEquals(
      TranslationReadiness.NO_AI_KEY_AND_MISSING_LOCAL_PACK,
      repository.translationReadiness(),
    )

    // 配置 AI Key 后：AI 引擎可翻译，即使用于本地的中文包尚未下载。
    val secrets = MemorySecretStore(mapOf(SecretStore.AI_API_KEY to "test-key"))
    repository = repository(secretStore = secrets)
    repository.ensureInitialized()
    assertEquals(TranslationReadiness.READY, repository.translationReadiness())

    // 但切回本地引擎且仍缺中文包时，提示缺少语言包而不是缺少 AI Key。
    settings.state.value = settings.state.value.copy(translationEngine = TranslationEngine.LOCAL)
    assertEquals(TranslationReadiness.MISSING_LOCAL_PACK, repository.translationReadiness())

    backend.downloaded += "zh-CN"
    assertEquals(TranslationReadiness.READY, repository.translationReadiness())
  }

  @Test
  fun translationReadiness_doesNotRequireAiKeyForLocalTranslation(): Unit = runBlocking {
    backend.downloaded += "zh-CN"
    settings.state.value = settings.state.value.copy(translationEngine = TranslationEngine.LOCAL)
    val repository = repository()
    assertEquals(TranslationReadiness.READY, repository.translationReadiness())
  }

  @Test
  fun languagePackManagement_delegatesToBackend(): Unit = runBlocking {
    val repository = repository()

    val initial = (repository.localLanguagePackStates() as AppResult.Success).value
    assertTrue(initial.isEmpty())

    assertTrue(repository.downloadLocalLanguagePack("zh-CN") is AppResult.Success)
    assertEquals(listOf("zh-CN"), backend.downloadCalls)
    assertTrue("zh-CN" in backend.downloaded)
    assertEquals(
      setOf("zh-CN"),
      (repository.localLanguagePackStates() as AppResult.Success).value,
    )

    // 英文是 ML Kit 内置模型，不下载也不删除。
    val builtIn = repository.downloadLocalLanguagePack("en") as AppResult.Failure
    assertTrue((builtIn.error as AppError.Validation).reason.contains("内置"))
    val builtInDelete = repository.deleteLocalLanguagePack("en") as AppResult.Failure
    assertTrue((builtInDelete.error as AppError.Validation).reason.contains("内置"))
    assertEquals(listOf("zh-CN"), backend.downloadCalls)
    assertTrue(backend.deleteCalls.isEmpty())

    assertTrue(repository.deleteLocalLanguagePack("zh-CN") is AppResult.Success)
    assertEquals(listOf("zh-CN"), backend.deleteCalls)
    assertFalse("zh-CN" in backend.downloaded)
    assertTrue((repository.localLanguagePackStates() as AppResult.Success).value.isEmpty())

    val unsupported = repository.downloadLocalLanguagePack("ja") as AppResult.Failure
    assertTrue((unsupported.error as AppError.Validation).reason.contains("仅支持"))
    assertEquals(listOf("zh-CN"), backend.downloadCalls)
  }

  @Test
  fun repoDescription_local_onlyTranslatesDescription_mixesScripts_cachesAndDoesNotBill(): Unit = runBlocking {
    seedRepo()
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("译($text)") }
    val repository = repository()

    val first = repository.translateRepoDescription(101L, "Hello 你好 World")
    val firstValue =
      when (first) {
        is AppResult.Success -> first.value
        is AppResult.Failure -> throw AssertionError("description translation failed: ${first.error}")
      }
    // 只翻译英文岛，保留中文和空格；不会把仓库名或 README 传入。
    assertEquals("译(Hello) 你好 译(World)", firstValue.output)
    assertFalse(firstValue.cached)
    assertFalse(firstValue.billable)
    assertNull(firstValue.tokensIn)
    assertNull(firstValue.tokensOut)
    assertEquals(listOf("Hello", "World"), backend.translateTexts)
    assertEquals(0, settings.recordUsageCalls)

    val row =
      db.aiCacheDao().find(
        CacheKeys.aiCacheKey(
          task = com.gitnote.app.core.model.AiTask.META_TRANSLATION,
          repoId = 101L,
          readmeSha = null,
          sourceSha = CacheKeys.sha256Hex("Hello 你好 World"),
          targetLanguage = "zh-CN",
          provider = "local",
          endpointFingerprint = CacheKeys.endpointFingerprint("local://mlkit-translate"),
          model = "mlkit-v1",
          promptVersion = 1,
          preprocessVersion = 1,
        ),
      )
    assertNotNull("description translation should be cached", row)
    assertEquals("meta_translation", row!!.taskKind)
    assertNull(row.readmeSha)

    val second = repository.translateRepoDescription(101L, "Hello 你好 World")
    val secondValue = (second as AppResult.Success).value
    assertTrue(secondValue.cached)
    assertFalse(secondValue.billable)
    assertEquals("译(Hello) 你好 译(World)", secondValue.output)
    assertEquals("cache hit must not call backend", 2, backend.translateTexts.size)

    backend.downloaded.clear()
    val missing = repository.translateRepoDescription(101L, "Another text")
    val missingError = (missing as AppResult.Failure).error as AppError.Validation
    assertTrue(missingError.reason.contains("语言包未下载"))
    assertEquals(2, backend.translateTexts.size)
  }

  @Test
  fun observeFeed_autoTranslatesRepoDescription_andAppendsToOriginal(): Unit = runBlocking {
    seedRepo(description = "Hello World")
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("你好世界") }
    settings.state.value = settings.state.value.copy(translateRepoDescriptions = true)
    val query = "stars:>1000 archived:false"
    val key =
      CacheKeys.searchCacheKey(
        CacheKeys.normalizeQuery(query),
        1,
        SearchSort.BEST_MATCH,
        StorageDefaults.SEARCH_PER_PAGE,
      )
    db.searchDao().replacePageWithRepoIds(
      SearchPageCacheEntity(
        cacheKey = key,
        queryText = query,
        page = 1,
        sort = SearchSort.BEST_MATCH.apiValue,
        perPage = StorageDefaults.SEARCH_PER_PAGE,
        totalCount = 1,
        fetchedAt = now,
        expiresAt = now + 60_000,
      ),
      listOf(101L),
    )
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repository = repository(backgroundScope = scope)
      val cards =
        withTimeout(5_000) {
          repository
            .observeFeed(query, SearchSort.BEST_MATCH, 1)
            .first { it.firstOrNull()?.translatedDescription != null }
        }
      val card = cards.first()
      assertEquals("Hello World", card.repo.description)
      assertEquals("你好世界", card.translatedDescription)
      assertEquals(listOf("Hello World"), backend.translateTexts)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun observeSavedRepos_autoTranslatesDescription(): Unit = runBlocking {
    seedRepo(description = "Hello Saved")
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("译($text)") }
    settings.state.value = settings.state.value.copy(translateRepoDescriptions = true)
    db.localStateDao().setSaved(101L, true, now)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repository = repository(backgroundScope = scope)
      val cards =
        withTimeout(5_000) {
          repository.observeSavedRepos().first { it.firstOrNull()?.translatedDescription != null }
        }
      assertEquals("Hello Saved", cards.first().repo.description)
      assertEquals("译(Hello Saved)", cards.first().translatedDescription)
      assertEquals(listOf("Hello Saved"), backend.translateTexts)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun observeStarRepos_autoTranslatesDescription(): Unit = runBlocking {
    seedRepo(description = "Hello Star")
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("译($text)") }
    settings.state.value = settings.state.value.copy(translateRepoDescriptions = true)
    db.starDao().confirmStarStatus(101L, isStarred = true, now = now)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repository = repository(backgroundScope = scope)
      val cards =
        withTimeout(5_000) {
          repository.observeStarRepos().first { it.firstOrNull()?.translatedDescription != null }
        }
      assertEquals("Hello Star", cards.first().repo.description)
      assertEquals("译(Hello Star)", cards.first().translatedDescription)
      assertEquals(listOf("Hello Star"), backend.translateTexts)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun observeAuthorRepos_autoTranslatesDescription(): Unit = runBlocking {
    seedRepo(description = "Hello Author")
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("译($text)") }
    settings.state.value = settings.state.value.copy(translateRepoDescriptions = true)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repository = repository(backgroundScope = scope)
      val cards =
        withTimeout(5_000) {
          repository
            .observeAuthorRepos("octocat", AuthorRepoSort.ALL)
            .first { it.firstOrNull()?.translatedDescription != null }
        }
      assertEquals("Hello Author", cards.first().repo.description)
      assertEquals("译(Hello Author)", cards.first().translatedDescription)
      assertEquals(listOf("Hello Author"), backend.translateTexts)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun observeHistory_autoTranslatesDescription(): Unit = runBlocking {
    seedRepo(description = "Hello History")
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("译($text)") }
    settings.state.value = settings.state.value.copy(translateRepoDescriptions = true)
    db.historyDao().recordView(101L, now)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repository = repository(backgroundScope = scope)
      val items =
        withTimeout(5_000) {
          repository
            .observeHistory()
            .first { it.firstOrNull()?.translatedDescription != null }
        }
      assertEquals("Hello History", items.first().repo.description)
      assertEquals("译(Hello History)", items.first().translatedDescription)
      assertEquals(listOf("Hello History"), backend.translateTexts)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun observeHiddenRepos_autoTranslatesDescription(): Unit = runBlocking {
    seedRepo(description = "Hello Hidden")
    backend.downloaded += "zh-CN"
    backend.translateResult = { text -> AppResult.Success("译($text)") }
    settings.state.value = settings.state.value.copy(translateRepoDescriptions = true)
    db.localStateDao().setHidden(101L, true, now)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val repository = repository(backgroundScope = scope)
      val cards =
        withTimeout(5_000) {
          repository.observeHiddenRepos().first { it.firstOrNull()?.translatedDescription != null }
        }
      assertEquals("Hello Hidden", cards.first().repo.description)
      assertEquals("译(Hello Hidden)", cards.first().translatedDescription)
      assertEquals(listOf("Hello Hidden"), backend.translateTexts)
    } finally {
      scope.cancel()
    }
  }

  @Test
  fun observeSavedRepos_aiTranslationUsesConfiguredKeyAndCachedResult(): Unit = runBlocking {
    seedRepo(description = "Hello AI")
    val source = "Hello AI"
    val sourceSha = CacheKeys.sha256Hex(source)
    val aiSettings =
      AppSettings(
        translationEngine = TranslationEngine.AI,
        translateRepoDescriptions = true,
      )
    settings.state.value = aiSettings
    val cacheKey =
      CacheKeys.aiCacheKey(
        task = AiTask.META_TRANSLATION,
        repoId = 101L,
        sourceSha = sourceSha,
        targetLanguage = "zh-CN",
        provider = aiSettings.provider,
        endpointFingerprint = CacheKeys.endpointFingerprint(aiSettings.baseUrl),
        model = aiSettings.model,
        promptVersion = 1,
        preprocessVersion = StorageDefaults.AI_PREPROCESS_VERSION,
      )
    db.aiCacheDao().insert(
      AiResultCacheEntity(
        cacheKey = cacheKey,
        repoId = 101L,
        taskKind = AiTask.META_TRANSLATION.dbValue,
        sourceSha = sourceSha,
        targetLang = "zh-CN",
        provider = aiSettings.provider,
        endpointFingerprint = CacheKeys.endpointFingerprint(aiSettings.baseUrl),
        model = aiSettings.model,
        promptVersion = 1,
        preprocessVersion = StorageDefaults.AI_PREPROCESS_VERSION,
        outputText = "AI 译文",
        createdAt = now,
        lastUsedAt = now,
      ),
    )
    db.localStateDao().setSaved(101L, true, now)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    try {
      val secrets = MemorySecretStore(mapOf(SecretStore.AI_API_KEY to "test-key"))
      val repository = repository(backgroundScope = scope, secretStore = secrets)
      repository.ensureInitialized()
      val cards =
        withTimeout(5_000) {
          repository.observeSavedRepos().first { it.firstOrNull()?.translatedDescription != null }
        }
      assertEquals("Hello AI", cards.first().repo.description)
      assertEquals("AI 译文", cards.first().translatedDescription)
    } finally {
      scope.cancel()
    }
  }

  private class FakeLocalBackend : LocalTranslationBackend {
    val downloaded = mutableSetOf<String>()
    val translateTexts = mutableListOf<String>()
    val translateDirections = mutableListOf<Pair<String, String>>()
    val downloadCalls = mutableListOf<String>()
    val deleteCalls = mutableListOf<String>()
    var requiresPackChecks = 0
    var translateResult: (String) -> AppResult<String> = { AppResult.Success(it) }

    override suspend fun downloadedLanguages(): AppResult<Set<String>> {
      requiresPackChecks++
      return AppResult.Success(downloaded.toSet())
    }

    override suspend fun download(languageTag: String): AppResult<Unit> {
      downloadCalls += languageTag
      downloaded += languageTag
      return AppResult.Success(Unit)
    }

    override suspend fun delete(languageTag: String): AppResult<Unit> {
      deleteCalls += languageTag
      downloaded -= languageTag
      return AppResult.Success(Unit)
    }

    override suspend fun translate(text: String, sourceLanguage: String, targetLanguage: String): AppResult<String> {
      translateTexts += text
      translateDirections += sourceLanguage to targetLanguage
      return translateResult(text)
    }
  }

  private class MemorySettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
    val state = MutableStateFlow(initial)
    var recordUsageCalls = 0

    override val settings: Flow<AppSettings> = state

    override suspend fun setOnboardingCompleted(completed: Boolean) = Unit

    override suspend fun setRecordHistory(enabled: Boolean) = Unit

    override suspend fun setDebugLoggingEnabled(enabled: Boolean) = Unit

    override suspend fun setNetworkProxy(enabled: Boolean, host: String, port: Int) = Unit

    override suspend fun setTranslationEngine(engine: TranslationEngine) {
      state.value = state.value.copy(translationEngine = engine)
    }

    override suspend fun setTranslateRepoDescriptions(enabled: Boolean) {
      state.value = state.value.copy(translateRepoDescriptions = enabled)
    }

    override suspend fun saveAiConfig(baseUrl: String, model: String) = Unit

    override suspend fun setBaseUrl(baseUrl: String) = Unit

    override suspend fun setModel(model: String) = Unit

    override suspend fun setTargetLanguage(targetLanguage: String) = Unit

    override suspend fun addRecentSearch(query: String) = Unit

    override suspend fun clearRecentSearches() = Unit

    override suspend fun recordAiUsage(tokens: Long, costMicros: Long?) {
      recordUsageCalls++
    }

    override suspend fun clearAll() {
      state.value = AppSettings()
    }
  }

  private class MemorySecretStore(initial: Map<String, String> = emptyMap()) : SecretStore {
    private val values = initial.toMutableMap()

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
