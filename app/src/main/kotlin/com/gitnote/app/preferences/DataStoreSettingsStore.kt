package com.gitnote.app.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.IOException

// 正常位置：context.filesDir/datastore/gitnote_settings.preferences_pb（preferencesDataStore 默认 produceFile）。
private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
  name = SettingsStore.DATASTORE_NAME,
)

/**
 * DataStore Preferences 实现。
 * 默认值：onboardingCompleted=false、recordHistory=true、
 * baseUrl=`https://api.deepseek.com`、model=`deepseek-chat`、targetLanguage=`zh-CN`、recentSearches=[]。
 * `recentSearches` 以 JSON 数组字符串有序保存（去重、最近在前、最多 [recentSearchLimit] 条）。
 */
class DataStoreSettingsStore(
  private val dataStore: DataStore<Preferences>,
  private val recentSearchLimit: Int = SettingsStore.DEFAULT_RECENT_SEARCH_LIMIT,
) : SettingsStore {
  init {
    require(recentSearchLimit >= 0) { "recentSearchLimit must be >= 0" }
  }

  override val settings: Flow<AppSettings> = dataStore.data
    .catch { e ->
      if (e is IOException) emit(emptyPreferences()) else throw e
    }
    .map { prefs -> prefs.toAppSettings() }
    .distinctUntilChanged()

  private fun Preferences.toAppSettings(): AppSettings {
    val tags = decodeCustomTags(this[KEY_CUSTOM_TAGS])
    return AppSettings(
      onboardingCompleted = this[KEY_ONBOARDING_COMPLETED] ?: false,
      recordHistory = this[KEY_RECORD_HISTORY] ?: true,
      baseUrl = this[KEY_BASE_URL]?.takeIf { it.isNotBlank() } ?: AppSettings.DEFAULT_BASE_URL,
      model = this[KEY_MODEL]?.takeIf { it.isNotBlank() } ?: AppSettings.DEFAULT_MODEL,
      keyConfigured = false,
      targetLanguage = this[KEY_TARGET_LANGUAGE]?.takeIf { it.isNotBlank() }
        ?: SettingsStore.DEFAULT_TARGET_LANGUAGE,
      recentSearches = decodeSearches(this[KEY_RECENT_SEARCHES]),
      aiTotalTokens = this[KEY_AI_TOTAL_TOKENS] ?: 0L,
      aiTotalCostMicros = this[KEY_AI_TOTAL_COST_MICROS] ?: 0L,
      aiCostReported = this[KEY_AI_COST_REPORTED] ?: false,
      debugLoggingEnabled = this[KEY_DEBUG_LOGGING_ENABLED] ?: false,
      translationEngine = TranslationEngine.fromStorage(this[KEY_TRANSLATION_ENGINE]),
      networkProxyEnabled = this[KEY_NETWORK_PROXY_ENABLED] ?: false,
      networkProxyHost = this[KEY_NETWORK_PROXY_HOST] ?: "",
      networkProxyPort = this[KEY_NETWORK_PROXY_PORT] ?: 0,
      translateRepoDescriptions = this[KEY_TRANSLATE_REPO_DESCRIPTIONS] ?: false,
      selectedInterests = decodeCategories(this[KEY_SELECTED_INTERESTS], tags, emptyList())
        .take(FeedQueries.MAX_PREFERRED_INTERESTS),
      homeChannels = decodeCategories(this[KEY_HOME_CHANNELS], tags, FeedQueries.DEFAULT_HOME_CHANNELS),
      customTags = tags,
    )
  }

  override suspend fun setOnboardingCompleted(completed: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_ONBOARDING_COMPLETED] = completed }
  }

  override suspend fun completeOnboarding(interests: List<DiscoverCategory>, recordHistory: Boolean) {
    dataStore.edit { prefs ->
      prefs.writeSelectedInterests(interests)
      prefs[KEY_RECORD_HISTORY] = recordHistory
      prefs[KEY_ONBOARDING_COMPLETED] = true
    }
  }

  override suspend fun setRecordHistory(enabled: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_RECORD_HISTORY] = enabled }
  }

  override suspend fun setDebugLoggingEnabled(enabled: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_DEBUG_LOGGING_ENABLED] = enabled }
  }

  override suspend fun setNetworkProxy(enabled: Boolean, host: String, port: Int) {
    dataStore.edit { prefs ->
      prefs[KEY_NETWORK_PROXY_ENABLED] = enabled
      prefs[KEY_NETWORK_PROXY_HOST] = host.trim()
      prefs[KEY_NETWORK_PROXY_PORT] = port
    }
  }

  override suspend fun setTranslationEngine(engine: TranslationEngine) {
    dataStore.edit { prefs -> prefs[KEY_TRANSLATION_ENGINE] = engine.storageValue }
  }

  override suspend fun setTranslateRepoDescriptions(enabled: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_TRANSLATE_REPO_DESCRIPTIONS] = enabled }
  }

  override suspend fun saveAiConfig(baseUrl: String, model: String) {
    dataStore.edit { prefs ->
      prefs[KEY_BASE_URL] = CacheKeys.canonicalBaseUrl(baseUrl)
      prefs[KEY_MODEL] = model.trim()
    }
  }

  override suspend fun setBaseUrl(baseUrl: String) {
    dataStore.edit { prefs -> prefs[KEY_BASE_URL] = CacheKeys.canonicalBaseUrl(baseUrl) }
  }

  override suspend fun setModel(model: String) {
    dataStore.edit { prefs -> prefs[KEY_MODEL] = model.trim() }
  }

  override suspend fun setTargetLanguage(targetLanguage: String) {
    dataStore.edit { prefs -> prefs[KEY_TARGET_LANGUAGE] = targetLanguage.trim() }
  }

  override suspend fun addRecentSearch(query: String) {
    val normalized = query.trim()
    if (normalized.isEmpty()) return
    dataStore.edit { prefs ->
      val current = decodeSearches(prefs[KEY_RECENT_SEARCHES])
      val next = (listOf(normalized) + current.filter { it != normalized }).take(recentSearchLimit)
      prefs[KEY_RECENT_SEARCHES] = encodeSearches(next)
    }
  }

  override suspend fun clearRecentSearches() {
    dataStore.edit { prefs -> prefs.remove(KEY_RECENT_SEARCHES) }
  }

  override suspend fun getDismissedRecommendationIds(): Set<Long> =
    dataStore.data
      .catch { e ->
        if (e is IOException) emit(emptyPreferences()) else throw e
      }
      .map { prefs -> decodeDismissed(prefs[KEY_DISMISSED_RECOMMENDATIONS]) }
      .first()
      .toSet()

  override suspend fun dismissRecommendation(repoId: Long) {
    if (repoId <= 0L) return
    dataStore.edit { prefs ->
      val current = decodeDismissed(prefs[KEY_DISMISSED_RECOMMENDATIONS])
      if (repoId in current) return@edit
      // 保留最近 500 个拒绝记录；旧记录被淘汰后对应仓库可重新进入候选。
      val next = (current + repoId).takeLast(MAX_DISMISSED_RECOMMENDATIONS)
      prefs[KEY_DISMISSED_RECOMMENDATIONS] = encodeDismissed(next)
    }
  }

  override suspend fun restoreRecommendation(repoId: Long) {
    if (repoId <= 0L) return
    dataStore.edit { prefs ->
      val current = decodeDismissed(prefs[KEY_DISMISSED_RECOMMENDATIONS])
      if (repoId !in current) return@edit
      val next = current - repoId
      if (next.isEmpty()) {
        prefs.remove(KEY_DISMISSED_RECOMMENDATIONS)
      } else {
        prefs[KEY_DISMISSED_RECOMMENDATIONS] = encodeDismissed(next)
      }
    }
  }

  override fun observeSelectedInterests(): Flow<List<DiscoverCategory>> =
    settings.map { it.selectedInterests }.distinctUntilChanged()

  override suspend fun setSelectedInterests(categories: List<DiscoverCategory>) {
    dataStore.edit { it.writeSelectedInterests(categories) }
  }

  private fun MutablePreferences.writeSelectedInterests(categories: List<DiscoverCategory>) {
    val normalized =
      categories
        .filter { it != DiscoverCategory.FOR_YOU }
        .distinct()
        .take(FeedQueries.MAX_PREFERRED_INTERESTS)
    if (normalized.isEmpty()) {
      remove(KEY_SELECTED_INTERESTS)
    } else {
      this[KEY_SELECTED_INTERESTS] =
        json.encodeToString(ListSerializer(String.serializer()), normalized.map { it.key })
    }
  }

  override fun observeHomeChannels(): Flow<List<DiscoverCategory>> =
    settings.map { it.homeChannels }.distinctUntilChanged()

  override suspend fun setHomeChannels(channels: List<DiscoverCategory>) {
    val normalized =
      channels
        .filter { it != DiscoverCategory.FOR_YOU }
        .distinct()
    dataStore.edit { prefs ->
      // 显式保存空数组（[]）表示“只保留推荐”；与缺少键时的默认频道区分开。
      prefs[KEY_HOME_CHANNELS] =
        json.encodeToString(ListSerializer(String.serializer()), normalized.map { it.key })
    }
  }

  override suspend fun addCustomTag(tag: DiscoverCategory): Boolean {
    val storedTag = StoredTag(tag.customLabel ?: return false, tag.topic ?: return false)
    if (DiscoverCategory.custom(storedTag.label, storedTag.topic) != tag) return false
    if (DiscoverCategory.entries.any { it.topic == storedTag.topic }) return false
    var added = false
    dataStore.edit { prefs ->
      val tags = decodeCustomTags(prefs[KEY_CUSTOM_TAGS])
      if (tags.any { it.key == tag.key }) return@edit
      val records = tags.map { StoredTag(checkNotNull(it.customLabel), checkNotNull(it.topic)) }
      prefs[KEY_CUSTOM_TAGS] = json.encodeToString(ListSerializer(StoredTag.serializer()), records + storedTag)
      added = true
    }
    return added
  }

  override suspend fun recordAiUsage(tokens: Long, costMicros: Long?) {
    dataStore.edit { prefs ->
      if (tokens > 0) prefs[KEY_AI_TOTAL_TOKENS] = (prefs[KEY_AI_TOTAL_TOKENS] ?: 0L) + tokens
      if (costMicros != null) {
        prefs[KEY_AI_TOTAL_COST_MICROS] = (prefs[KEY_AI_TOTAL_COST_MICROS] ?: 0L) + costMicros.coerceAtLeast(0L)
        prefs[KEY_AI_COST_REPORTED] = true
      }
    }
  }

  override suspend fun clearAll() {
    dataStore.edit { prefs -> prefs.clear() }
  }

  private fun decodeSearches(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching { json.decodeFromString(ListSerializer(String.serializer()), raw) }
      .getOrDefault(emptyList())
      .filter { it.isNotBlank() }
      .distinct()
      .take(recentSearchLimit)
  }

  private fun encodeSearches(searches: List<String>): String =
    json.encodeToString(ListSerializer(String.serializer()), searches)

  private fun decodeCategories(
    raw: String?,
    customTags: List<DiscoverCategory>,
    default: List<DiscoverCategory>,
  ): List<DiscoverCategory> {
    if (raw.isNullOrBlank()) return default
    val keys =
      runCatching { json.decodeFromString(ListSerializer(String.serializer()), raw) }
        .getOrElse { return default }
    return keys
      .mapNotNull { FeedQueries.discoverCategoryByKey(it, customTags) }
      .filter { it != DiscoverCategory.FOR_YOU }
      .distinct()
  }

  @Serializable
  private data class StoredTag(val label: String, val topic: String)

  private fun decodeCustomTags(raw: String?): List<DiscoverCategory> {
    if (raw == null) return emptyList()
    return runCatching { json.decodeFromString(ListSerializer(StoredTag.serializer()), raw) }
      .getOrDefault(emptyList())
      .mapNotNull { DiscoverCategory.custom(it.label, it.topic) }
      .filter { tag -> DiscoverCategory.entries.none { it.topic == tag.topic } }
      .distinctBy { it.key }
  }

  private fun decodeDismissed(raw: String?): List<Long> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching { json.decodeFromString(ListSerializer(Long.serializer()), raw) }
      .getOrDefault(emptyList())
      .filter { it > 0L }
      .distinct()
      .takeLast(MAX_DISMISSED_RECOMMENDATIONS)
  }

  private fun encodeDismissed(ids: List<Long>): String =
    json.encodeToString(ListSerializer(Long.serializer()), ids)

  companion object {
    private val json = Json { ignoreUnknownKeys = true }

    private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    private val KEY_RECORD_HISTORY = booleanPreferencesKey("record_history")
    private val KEY_BASE_URL = stringPreferencesKey("ai_base_url")
    private val KEY_MODEL = stringPreferencesKey("ai_model")
    private val KEY_TARGET_LANGUAGE = stringPreferencesKey("ai_target_language")
    private val KEY_RECENT_SEARCHES = stringPreferencesKey("recent_searches_json")
    private val KEY_DISMISSED_RECOMMENDATIONS = stringPreferencesKey("dismissed_recommendations_json")
    private val KEY_SELECTED_INTERESTS = stringPreferencesKey("selected_interests_json")
    private val KEY_HOME_CHANNELS = stringPreferencesKey("home_channels_json")
    private val KEY_CUSTOM_TAGS = stringPreferencesKey("custom_discover_tags_json")
    private const val MAX_DISMISSED_RECOMMENDATIONS: Int = 500
    private val KEY_AI_TOTAL_TOKENS = longPreferencesKey("ai_total_tokens")
    private val KEY_AI_TOTAL_COST_MICROS = longPreferencesKey("ai_total_cost_micros")
    private val KEY_AI_COST_REPORTED = booleanPreferencesKey("ai_cost_reported")
    private val KEY_DEBUG_LOGGING_ENABLED = booleanPreferencesKey("debug_logging_enabled")
    private val KEY_TRANSLATION_ENGINE = stringPreferencesKey("translation_engine")
    private val KEY_NETWORK_PROXY_ENABLED = booleanPreferencesKey("network_proxy_enabled")
    private val KEY_NETWORK_PROXY_HOST = stringPreferencesKey("network_proxy_host")
    private val KEY_NETWORK_PROXY_PORT = intPreferencesKey("network_proxy_port")
    private val KEY_TRANSLATE_REPO_DESCRIPTIONS = booleanPreferencesKey("translate_repo_descriptions")

    /** 使用默认 DataStore 文件（`files/datastore/gitnote_settings.preferences_pb`）的进程级单例实现。 */
    fun create(
      context: Context,
      recentSearchLimit: Int = SettingsStore.DEFAULT_RECENT_SEARCH_LIMIT,
    ): DataStoreSettingsStore = DataStoreSettingsStore(
      dataStore = context.applicationContext.settingsDataStore,
      recentSearchLimit = recentSearchLimit,
    )
  }
}
