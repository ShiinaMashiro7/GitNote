package com.gitnote.app.data.local

import android.content.Context
import android.content.SharedPreferences
import android.util.Base64
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import com.gitnote.app.preferences.DataStoreSettingsStore
import com.gitnote.app.preferences.SettingsStore
import com.gitnote.app.security.AndroidKeystoreSecretStore
import com.gitnote.app.security.SecretStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import java.util.UUID

/** DataStore 设置、AndroidKeystore AES-GCM SecretStore（含密文损坏/密钥失效恢复）测试。 */
@RunWith(AndroidJUnit4::class)
class SettingsAndSecretsTest {
  private lateinit var context: Context

  private val scopes = ArrayList<CoroutineScope>()
  private val files = ArrayList<File>()
  private val secretStores = ArrayList<AndroidKeystoreSecretStore>()
  private val secretPrefs = ArrayList<Pair<SharedPreferences, String>>()

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
  }

  @After
  fun tearDown() {
    runBlocking {
      secretStores.forEach { runCatching { it.clearAll() } }
    }
    secretPrefs.forEach { (prefs, _) -> prefs.edit().clear().commit() }
    secretPrefs.forEach { (_, alias) -> runCatching { deleteKeyAlias(alias) } }
    scopes.forEach { it.cancel() }
    files.forEach { it.delete() }
  }

  private fun newSettingsStore(): Pair<DataStoreSettingsStore, File> {
    val name = "test_settings_${UUID.randomUUID()}"
    val file = context.preferencesDataStoreFile(name)
    files.add(file)
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes.add(it) }
    val store = DataStoreSettingsStore(
      PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
    )
    return store to file
  }

  private fun deleteKeyAlias(alias: String) {
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
  }

  private fun keyStoreContains(alias: String): Boolean =
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.containsAlias(alias)

  private class KeystoreHarness(
    val store: AndroidKeystoreSecretStore,
    val prefs: SharedPreferences,
    val alias: String,
  )

  private fun newKeystoreStore(): KeystoreHarness {
    val suffix = UUID.randomUUID().toString().replace("-", "")
    val alias = "gitnote_test_master_$suffix"
    val prefsName = "gitnote_test_secrets_$suffix"
    val store = AndroidKeystoreSecretStore(context, prefsName = prefsName, keyAlias = alias)
    val prefs = context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)
    secretStores.add(store)
    secretPrefs.add(prefs to alias)
    return KeystoreHarness(store, prefs, alias)
  }

  private fun SharedPreferences.secretKeys(): Set<String> = all.keys.filter {
    it.startsWith("ciphertext_") || it.startsWith("iv_")
  }.toSet()

  // ---------------------------------------------------------------------------
  // DataStore SettingsStore
  // ---------------------------------------------------------------------------

  @Test
  fun settings_defaults_matchDesign(): Unit = runBlocking {
    val (store, file) = newSettingsStore()
    val defaults = store.settings.first()
    assertEquals(
      AppSettings(
        onboardingCompleted = false,
        recordHistory = true,
        baseUrl = "https://api.deepseek.com",
        model = "deepseek-chat",
        keyConfigured = false,
        targetLanguage = "zh-CN",
        recentSearches = emptyList(),
      ),
      defaults,
    )
    assertEquals(defaults, store.observeSettings().first())
    // 默认 Protocol Buffer 文件位于 files/datastore/ 下
    assertTrue("expected DataStore file under files/datastore", file.absolutePath.contains("${File.separator}datastore${File.separator}"))
    assertEquals(10, SettingsStore.DEFAULT_RECENT_SEARCH_LIMIT)
  }

  @Test
  fun completeOnboarding_savesInterestsAndHistoryWithCompletion(): Unit = runBlocking {
    val (store, _) = newSettingsStore()
    val interests = listOf(DiscoverCategory.ANDROID, DiscoverCategory.DESIGN)
    store.completeOnboarding(interests, recordHistory = false)

    val saved = store.settings.first()
    assertTrue(saved.onboardingCompleted)
    assertFalse(saved.recordHistory)
    assertEquals(interests, saved.selectedInterests)
    assertEquals(FeedQueries.DEFAULT_HOME_CHANNELS, saved.homeChannels)
  }

  @Test
  fun settings_setters_updateFlow_andPersistAcrossInstances(): Unit = runBlocking {
    val (store, file) = newSettingsStore()
    store.setOnboardingCompleted(true)
    store.setRecordHistory(false)
    store.setDebugLoggingEnabled(true)
    store.setNetworkProxy(true, "  proxy.example.com  ", 7890)
    store.setTranslationEngine(TranslationEngine.LOCAL)
    store.setTranslateRepoDescriptions(true)
    store.setTargetLanguage("en")
    store.saveAiConfig("  https://api.example.com/v1///  ", "  my-model  ")
    store.addRecentSearch("kotlin")
    store.addRecentSearch("room")

    val settings = store.settings.first()
    assertTrue(settings.onboardingCompleted)
    assertFalse(settings.recordHistory)
    assertTrue(settings.debugLoggingEnabled)
    assertTrue(settings.networkProxyEnabled)
    assertEquals("proxy.example.com", settings.networkProxyHost)
    assertEquals(7890, settings.networkProxyPort)
    assertEquals(TranslationEngine.LOCAL, settings.translationEngine)
    assertTrue(settings.translateRepoDescriptions)
    assertEquals("https://api.example.com/v1", settings.baseUrl) // trim + 去尾部斜杠（保留路径大小写）
    assertEquals("my-model", settings.model)
    assertEquals("en", settings.targetLanguage)
    assertEquals(false, settings.keyConfigured)
    assertEquals("custom", settings.provider)
    assertEquals(listOf("room", "kotlin"), settings.recentSearches)

    // 重新创建使用同一文件的 DataStore：先等旧 scope 的 DataStore 完全关闭，再打开同一文件
    val oldScope = scopes.last()
    oldScope.cancel()
    oldScope.coroutineContext[Job]!!.join()
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes.add(it) }
    val reopened = DataStoreSettingsStore(PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }))
    val persisted = reopened.settings.first()
    assertTrue(persisted.onboardingCompleted)
    assertFalse(persisted.recordHistory)
    assertTrue(persisted.debugLoggingEnabled)
    assertTrue(persisted.networkProxyEnabled)
    assertEquals("proxy.example.com", persisted.networkProxyHost)
    assertEquals(7890, persisted.networkProxyPort)
    assertEquals(TranslationEngine.LOCAL, persisted.translationEngine)
    assertTrue(persisted.translateRepoDescriptions)
    assertEquals("https://api.example.com/v1", persisted.baseUrl)
    assertEquals("my-model", persisted.model)
    assertEquals("en", persisted.targetLanguage)
    assertEquals(listOf("room", "kotlin"), persisted.recentSearches)

    // 单项 setter
    reopened.setBaseUrl("https://api.deepseek.com/")
    reopened.setModel(" deepseek-reasoner ")
    reopened.setTargetLanguage(" ja ")
    reopened.setNetworkProxy(false, "127.0.0.1", 1080)
    reopened.setTranslationEngine(TranslationEngine.AI)
    reopened.setTranslateRepoDescriptions(false)
    val updated = reopened.settings.first()
    assertEquals("https://api.deepseek.com", updated.baseUrl)
    assertEquals("deepseek", updated.provider)
    assertEquals("deepseek-reasoner", updated.model)
    assertEquals("ja", updated.targetLanguage)
    assertFalse(updated.networkProxyEnabled)
    assertEquals("127.0.0.1", updated.networkProxyHost)
    assertEquals(1080, updated.networkProxyPort)
    assertEquals(TranslationEngine.AI, updated.translationEngine)
    assertFalse(updated.translateRepoDescriptions)

    // AI 用量累计：token 累加，费用缺失时不计入已知费用；有费用时累加并标记已上报
    reopened.recordAiUsage(tokens = 1_500, costMicros = 250)
    reopened.recordAiUsage(tokens = 300, costMicros = 0)
    reopened.recordAiUsage(tokens = 200, costMicros = null)
    var usage = reopened.settings.first()
    assertEquals(2_000L, usage.aiTotalTokens)
    assertEquals(250L, usage.aiTotalCostMicros)
    assertTrue(usage.aiCostReported)

    // clearAll 重置为默认值（含 onboardingCompleted=false、AI 累计用量清零）
    reopened.clearAll()
    assertEquals(
      AppSettings(
        onboardingCompleted = false,
        recordHistory = true,
        baseUrl = AppSettings.DEFAULT_BASE_URL,
        model = AppSettings.DEFAULT_MODEL,
        keyConfigured = false,
        targetLanguage = SettingsStore.DEFAULT_TARGET_LANGUAGE,
        recentSearches = emptyList(),
        aiTotalTokens = 0L,
        aiTotalCostMicros = 0L,
        aiCostReported = false,
      ),
      reopened.settings.first(),
    )
  }

  @Test
  fun settings_aiUsageWithoutReportedCostKeepsCostUnknown(): Unit = runBlocking {
    val (store, _) = newSettingsStore()
    store.recordAiUsage(tokens = 42, costMicros = null)
    var usage = store.settings.first()
    assertEquals(42L, usage.aiTotalTokens)
    assertEquals(0L, usage.aiTotalCostMicros)
    assertFalse(usage.aiCostReported)

    // 费用上报为 0 也算“已知”，与从未上报区分
    store.recordAiUsage(tokens = 0, costMicros = 0)
    usage = store.settings.first()
    assertEquals(42L, usage.aiTotalTokens)
    assertEquals(0L, usage.aiTotalCostMicros)
    assertTrue(usage.aiCostReported)
  }

  @Test
  fun settings_recentSearches_dedupeMostRecentFirst_trimAndLimit(): Unit = runBlocking {
    val (store, _) = newSettingsStore()

    store.addRecentSearch("  kotlin  ")
    store.addRecentSearch("android")
    store.addRecentSearch("room")
    store.addRecentSearch("   ") // 空白忽略
    store.addRecentSearch("")
    assertEquals(listOf("room", "android", "kotlin"), store.settings.first().recentSearches)

    // 已存在：移到最前，不产生重复
    store.addRecentSearch("kotlin")
    assertEquals(listOf("kotlin", "room", "android"), store.settings.first().recentSearches)

    // 默认上限 10：最旧的被淘汰
    for (i in 1..12) store.addRecentSearch("query-$i")
    val searches = store.settings.first().recentSearches
    assertEquals(10, searches.size)
    assertEquals(listOf("query-12", "query-11", "query-10", "query-9", "query-8", "query-7", "query-6", "query-5", "query-4", "query-3"), searches)
    assertFalse(searches.contains("kotlin"))

    // 去重：重复搜索只保留一个并移到最前
    store.addRecentSearch("query-5")
    val afterDedupe = store.settings.first().recentSearches
    assertEquals(10, afterDedupe.size)
    assertEquals("query-5", afterDedupe.first())
    assertEquals(1, afterDedupe.count { it == "query-5" })

    // 清除最近搜索，其它设置不受影响
    store.setOnboardingCompleted(true)
    store.clearRecentSearches()
    val cleared = store.settings.first()
    assertTrue(cleared.recentSearches.isEmpty())
    assertTrue(cleared.onboardingCompleted)
  }

  @Test
  fun settings_dismissedRecommendations_persistRestoreAndClearAll(): Unit = runBlocking {
    val (store, file) = newSettingsStore()
    assertTrue(store.getDismissedRecommendationIds().isEmpty())

    store.dismissRecommendation(3L)
    store.dismissRecommendation(1L)
    store.dismissRecommendation(3L)
    store.dismissRecommendation(0L)
    assertEquals(setOf(3L, 1L), store.getDismissedRecommendationIds())

    store.restoreRecommendation(3L)
    store.restoreRecommendation(999L)
    assertEquals(setOf(1L), store.getDismissedRecommendationIds())

    // DataStore 同一文件同时只能有一个活动实例：先关掉旧 scope 再重开。
    val oldScope = scopes.last()
    oldScope.cancel()
    oldScope.coroutineContext[Job]!!.join()
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes.add(it) }
    val reopened =
      DataStoreSettingsStore(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
      )
    assertEquals(setOf(1L), reopened.getDismissedRecommendationIds())
    reopened.clearAll()
    assertTrue(reopened.getDismissedRecommendationIds().isEmpty())
  }

  @Test
  fun settings_selectedInterests_persistNormalizeAndClearAll(): Unit = runBlocking {
    val (store, file) = newSettingsStore()
    assertTrue(store.settings.first().selectedInterests.isEmpty())

    // “推荐”本身不是可选喜好；保存时忽略它并保留用户排好的顺序。
    store.setSelectedInterests(listOf(DiscoverCategory.DESIGN, DiscoverCategory.AI_TOOLS, DiscoverCategory.FOR_YOU))
    assertEquals(
      listOf(DiscoverCategory.DESIGN, DiscoverCategory.AI_TOOLS),
      store.settings.first().selectedInterests,
    )
    assertEquals(
      listOf(DiscoverCategory.DESIGN, DiscoverCategory.AI_TOOLS),
      store.observeSelectedInterests().first(),
    )

    val oldScope = scopes.last()
    oldScope.cancel()
    oldScope.coroutineContext[Job]!!.join()
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes.add(it) }
    val reopened =
      DataStoreSettingsStore(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
      )
    assertEquals(
      listOf(DiscoverCategory.DESIGN, DiscoverCategory.AI_TOOLS),
      reopened.settings.first().selectedInterests,
    )

    // 空数组恢复自动推断。
    reopened.setSelectedInterests(emptyList())
    assertTrue(reopened.settings.first().selectedInterests.isEmpty())

    reopened.setSelectedInterests(listOf(DiscoverCategory.DEVELOPMENT))
    reopened.clearAll()
    assertTrue(reopened.settings.first().selectedInterests.isEmpty())
  }

  @Test
  fun settings_preferredInterests_cappedAtFourInStableOrder(): Unit = runBlocking {
    val (store, _) = newSettingsStore()
    store.setSelectedInterests(DiscoverCategory.entries.toList())
    assertEquals(
      listOf(
        DiscoverCategory.AI_TOOLS,
        DiscoverCategory.PRODUCTIVITY,
        DiscoverCategory.LIFESTYLE,
        DiscoverCategory.DESIGN,
      ),
      store.settings.first().selectedInterests,
    )
  }

  @Test
  fun settings_customTags_sharedCatalogKeepsChannelAndInterestOrderSeparate(): Unit = runBlocking {
    val (store, file) = newSettingsStore()
    val tag = checkNotNull(DiscoverCategory.custom("计算机视觉", "computer-vision"))
    assertTrue(store.addCustomTag(tag))
    assertFalse(store.addCustomTag(checkNotNull(DiscoverCategory.custom("视觉", "computer-vision"))))
    assertFalse(store.addCustomTag(checkNotNull(DiscoverCategory.custom("安卓", "android"))))
    store.setHomeChannels(listOf(DiscoverCategory.DESIGN, tag))
    store.setSelectedInterests(listOf(tag, DiscoverCategory.AI_TOOLS))

    val oldScope = scopes.last()
    oldScope.cancel()
    oldScope.coroutineContext[Job]!!.join()
    val newScope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes.add(it) }
    val reopened = DataStoreSettingsStore(
      PreferenceDataStoreFactory.create(scope = newScope, produceFile = { file }),
    )
    val saved = reopened.settings.first()
    assertEquals(listOf(tag), saved.customTags)
    assertEquals(listOf(DiscoverCategory.DESIGN, tag), saved.homeChannels)
    assertEquals(listOf(tag, DiscoverCategory.AI_TOOLS), saved.selectedInterests)
    reopened.setHomeChannels(emptyList())
    assertEquals(saved.copy(homeChannels = emptyList()), reopened.settings.first())
  }

  @Test
  fun settings_homeChannels_defaultOrderedDuplicatesEmptyAndClearAll(): Unit = runBlocking {
    val (store, file) = newSettingsStore()
    assertEquals(FeedQueries.DEFAULT_HOME_CHANNELS, store.settings.first().homeChannels)

    // 有序、去重、过滤“推荐”，允许选择全部六个频道。
    store.setHomeChannels(
      listOf(
        DiscoverCategory.DESIGN,
        DiscoverCategory.AI_TOOLS,
        DiscoverCategory.DESIGN,
        DiscoverCategory.FOR_YOU,
        DiscoverCategory.LIFESTYLE,
        DiscoverCategory.FUN,
        DiscoverCategory.DEVELOPMENT,
        DiscoverCategory.PRODUCTIVITY,
      ),
    )
    assertEquals(
      listOf(
        DiscoverCategory.DESIGN,
        DiscoverCategory.AI_TOOLS,
        DiscoverCategory.LIFESTYLE,
        DiscoverCategory.FUN,
        DiscoverCategory.DEVELOPMENT,
        DiscoverCategory.PRODUCTIVITY,
      ),
      store.settings.first().homeChannels,
    )
    assertTrue(store.settings.first().selectedInterests.isEmpty())

    // 显式保存空数组 = 主页只保留“推荐”，不能回退成默认频道。
    store.setHomeChannels(emptyList())
    assertTrue(store.settings.first().homeChannels.isEmpty())

    val oldScope = scopes.last()
    oldScope.cancel()
    oldScope.coroutineContext[Job]!!.join()
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes.add(it) }
    val reopened =
      DataStoreSettingsStore(
        PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
      )
    assertTrue(reopened.settings.first().homeChannels.isEmpty())

    // 再保存一个顺序，确认重启后顺序保持不变；喜好仍然没有被频道写入影响。
    reopened.setHomeChannels(listOf(DiscoverCategory.PRODUCTIVITY, DiscoverCategory.DESIGN))
    assertEquals(
      listOf(DiscoverCategory.PRODUCTIVITY, DiscoverCategory.DESIGN),
      reopened.settings.first().homeChannels,
    )
    assertTrue(reopened.settings.first().selectedInterests.isEmpty())

    reopened.clearAll()
    assertEquals(FeedQueries.DEFAULT_HOME_CHANNELS, reopened.settings.first().homeChannels)
  }

  @Test
  fun settings_customRecentLimit_andDefaultCreateHelper(): Unit = runBlocking {
    val file = context.preferencesDataStoreFile("test_settings_limit_${UUID.randomUUID()}")
    files.add(file)
    val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes.add(it) }
    val limited = DataStoreSettingsStore(
      PreferenceDataStoreFactory.create(scope = scope, produceFile = { file }),
      recentSearchLimit = 3,
    )
    for (q in listOf("a", "b", "c", "d")) limited.addRecentSearch(q)
    assertEquals(listOf("d", "c", "b"), limited.settings.first().recentSearches)

    // 生产入口：使用默认 DataStore 名与正常文件位置
    val appStore = DataStoreSettingsStore.create(context)
    appStore.clearAll()
    assertEquals(AppSettings(), appStore.settings.first())
    appStore.setOnboardingCompleted(true)
    appStore.setRecordHistory(false)
    appStore.addRecentSearch("gitnote")
    assertTrue(File(context.filesDir, "datastore/${SettingsStore.DATASTORE_NAME}.preferences_pb").exists())
    val readBack = appStore.settings.first()
    assertTrue(readBack.onboardingCompleted)
    assertFalse(readBack.recordHistory)
    assertEquals(listOf("gitnote"), readBack.recentSearches)
    appStore.clearAll()
    assertEquals(AppSettings(), appStore.settings.first())
  }

  // ---------------------------------------------------------------------------
  // AndroidKeystoreSecretStore
  // ---------------------------------------------------------------------------

  @Test
  fun secretStore_putGetHasDelete_roundTripWithEncryptedPreferences(): Unit = runBlocking {
    val h = newKeystoreStore()
    val store = h.store
    val aiKey = SecretStore.AI_API_KEY
    val ghKey = SecretStore.GITHUB_TOKEN
    assertEquals("ai_api_key", aiKey)
    assertEquals("github_token", ghKey)

    // 不存在的 key
    assertNull(store.get(aiKey))
    assertFalse(store.has(aiKey))
    assertNull(store.get("never-stored"))

    // 保存后取回明文
    store.put(aiKey, "sk-test-1234567890")
    assertEquals("sk-test-1234567890", store.get(aiKey))
    assertTrue(store.has(aiKey))
    assertNull(store.get(ghKey))
    assertFalse(store.has(ghKey))

    // 主密钥创建在 AndroidKeyStore，且不可导出
    assertTrue(keyStoreContains(h.alias))
    val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    val key = keyStore.getKey(h.alias, null) as javax.crypto.SecretKey
    assertEquals("AES", key.algorithm)
    assertThrowsNoExportable(key)

    // SharedPreferences 只存密文 + IV，没有任何明文
    val rawPrefs = h.prefs.all
    assertTrue(rawPrefs.containsKey("ciphertext_$aiKey"))
    assertTrue(rawPrefs.containsKey("iv_$aiKey"))
    for (value in rawPrefs.values) {
      val text = value as? String ?: continue
      assertFalse("plaintext leaked into preferences", text.contains("sk-test-1234567890"))
    }
    val firstCipher = h.prefs.getString("ciphertext_$aiKey", null)!!
    val firstIv = h.prefs.getString("iv_$aiKey", null)!!
    assertTrue(Base64.decode(firstCipher, Base64.NO_WRAP).size > "sk-test-1234567890".toByteArray().size)
    assertEquals(12, Base64.decode(firstIv, Base64.NO_WRAP).size) // GCM 推荐 96-bit IV

    // 覆盖写入：新随机 IV → 密文不同；取回新值
    store.put(aiKey, "sk-rotated-key")
    assertEquals("sk-rotated-key", store.get(aiKey))
    assertNotEquals(firstCipher, h.prefs.getString("ciphertext_$aiKey", null))
    assertNotEquals(firstIv, h.prefs.getString("iv_$aiKey", null))

    // 相同明文使用不同随机 IV → 相同明文的两条密文也不同
    store.put(ghKey, "sk-rotated-key")
    assertEquals("sk-rotated-key", store.get(ghKey))
    assertNotEquals(
      h.prefs.getString("ciphertext_$aiKey", null),
      h.prefs.getString("ciphertext_$ghKey", null),
    )
    assertEquals("sk-rotated-key", store.get(aiKey))

    // 删除单个 key：只影响自己
    store.delete(aiKey)
    assertNull(store.get(aiKey))
    assertFalse(store.has(aiKey))
    assertFalse(h.prefs.contains("ciphertext_$aiKey"))
    assertFalse(h.prefs.contains("iv_$aiKey"))
    assertEquals("sk-rotated-key", store.get(ghKey))

    // clearAll：清空密文条目并删除 Keystore 主密钥；之后仍可重新保存
    store.clearAll()
    assertNull(store.get(ghKey))
    assertFalse(store.has(ghKey))
    assertTrue(h.prefs.secretKeys().isEmpty())
    assertFalse(keyStoreContains(h.alias))
    store.put(ghKey, "after-clear")
    assertEquals("after-clear", store.get(ghKey))
    assertTrue(keyStoreContains(h.alias))
    store.delete("never-stored") // no-op
    store.delete("")
    assertNull(store.get(""))
  }

  @Test
  fun secretStore_corruptOrTamperedCiphertext_returnsNullAndRemovesOnlyBadEntry(): Unit = runBlocking {
    val h = newKeystoreStore()
    val store = h.store
    store.put(SecretStore.AI_API_KEY, "ai-secret")
    store.put(SecretStore.GITHUB_TOKEN, "gh-secret")

    // 1) 非法 Base64 密文
    h.prefs.edit().putString("ciphertext_${SecretStore.AI_API_KEY}", "!!!not-base64!!!").commit()
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(store.has(SecretStore.AI_API_KEY))
    assertFalse(h.prefs.contains("ciphertext_${SecretStore.AI_API_KEY}"))
    assertFalse(h.prefs.contains("iv_${SecretStore.AI_API_KEY}"))
    assertEquals("gh-secret", store.get(SecretStore.GITHUB_TOKEN)) // 其它条目不受影响

    // 2) 篡改认证标签（合法 Base64 但内容被改）→ AEADBadTag → null + 清理
    store.put(SecretStore.AI_API_KEY, "ai-secret")
    val cipherBytes = Base64.decode(h.prefs.getString("ciphertext_${SecretStore.AI_API_KEY}", null), Base64.NO_WRAP)
    cipherBytes[cipherBytes.size - 1] = (cipherBytes[cipherBytes.size - 1].toInt() xor 0x01).toByte()
    h.prefs.edit().putString(
      "ciphertext_${SecretStore.AI_API_KEY}", Base64.encodeToString(cipherBytes, Base64.NO_WRAP),
    ).commit()
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(h.prefs.contains("ciphertext_${SecretStore.AI_API_KEY}"))
    assertFalse(h.prefs.contains("iv_${SecretStore.AI_API_KEY}"))
    assertEquals("gh-secret", store.get(SecretStore.GITHUB_TOKEN))

    // 3) IV 长度非法（合法 Base64，3 字节…）/ 非法 Base64 IV
    store.put(SecretStore.AI_API_KEY, "ai-secret")
    val goodIv = h.prefs.getString("iv_${SecretStore.AI_API_KEY}", null)
    h.prefs.edit().putString("iv_${SecretStore.AI_API_KEY}", "%%%notbase64%%%").commit()
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(h.prefs.contains("iv_${SecretStore.AI_API_KEY}"))
    assertFalse(h.prefs.contains("ciphertext_${SecretStore.AI_API_KEY}"))

    store.put(SecretStore.AI_API_KEY, "ai-secret")
    h.prefs.edit().putString(
      "iv_${SecretStore.AI_API_KEY}", Base64.encodeToString(byteArrayOf(1, 2, 3), Base64.NO_WRAP),
    ).commit()
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(h.prefs.contains("ciphertext_${SecretStore.AI_API_KEY}"))

    // 4) 缺少 IV：密文条目被视为坏条目并删除
    store.put(SecretStore.AI_API_KEY, "ai-secret")
    h.prefs.edit().remove("iv_${SecretStore.AI_API_KEY}").commit()
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(h.prefs.contains("ciphertext_${SecretStore.AI_API_KEY}"))
    assertEquals("gh-secret", store.get(SecretStore.GITHUB_TOKEN))
    assertNotNull(goodIv)

    // 5) 缺少密文只有孤立 IV：get 返回 null，并清理孤立 IV
    store.put(SecretStore.AI_API_KEY, "ai-secret")
    h.prefs.edit().remove("ciphertext_${SecretStore.AI_API_KEY}").commit()
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(h.prefs.contains("iv_${SecretStore.AI_API_KEY}"))
    assertEquals("gh-secret", store.get(SecretStore.GITHUB_TOKEN))
  }

  @Test
  fun secretStore_lostMasterKey_returnsNullWipesEntriesAndCanRecover(): Unit = runBlocking {
    val h = newKeystoreStore()
    val store = h.store
    store.put(SecretStore.AI_API_KEY, "ai-secret")
    store.put(SecretStore.GITHUB_TOKEN, "gh-secret")
    assertEquals(4, h.prefs.secretKeys().size)

    // 模拟：密文被恢复到新设备 / Keystore 主密钥丢失（alias 不存在），旧密文无法解密
    deleteKeyAlias(h.alias)
    assertFalse(keyStoreContains(h.alias))
    assertNull(store.get(SecretStore.GITHUB_TOKEN))
    assertFalse(store.has(SecretStore.GITHUB_TOKEN))
    // 所有不可解密条目被清理（包括另一条 AI Key）
    assertTrue(h.prefs.secretKeys().isEmpty())
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertFalse(keyStoreContains(h.alias)) // 读取不会凭空重建密钥

    // 重新写入：生成新主密钥，正常 round-trip
    store.put(SecretStore.AI_API_KEY, "new-ai-secret")
    assertEquals("new-ai-secret", store.get(SecretStore.AI_API_KEY))
    assertTrue(keyStoreContains(h.alias))
    assertNull(store.get(SecretStore.GITHUB_TOKEN))

    // 再次失效主密钥，但期间已保存可恢复的新值：写覆盖时也会重建密钥
    deleteKeyAlias(h.alias)
    store.put(SecretStore.GITHUB_TOKEN, "new-gh-secret")
    assertEquals("new-gh-secret", store.get(SecretStore.GITHUB_TOKEN))
    assertNull(store.get(SecretStore.AI_API_KEY))
    assertTrue(keyStoreContains(h.alias))
  }

  private fun assertThrowsNoExportable(key: javax.crypto.SecretKey) {
    // AndroidKeyStore 的 SecretKey 不实现可导出编码（getEncoded() 返回 null）
    assertNull(key.encoded)
  }
}
