package com.gitnote.app.preferences

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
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

  private fun Preferences.toAppSettings(): AppSettings = AppSettings(
    onboardingCompleted = this[KEY_ONBOARDING_COMPLETED] ?: false,
    recordHistory = this[KEY_RECORD_HISTORY] ?: true,
    baseUrl = this[KEY_BASE_URL]?.takeIf { it.isNotBlank() } ?: AppSettings.DEFAULT_BASE_URL,
    model = this[KEY_MODEL]?.takeIf { it.isNotBlank() } ?: AppSettings.DEFAULT_MODEL,
    keyConfigured = false, // 上层与 SecretStore.has(AI_API_KEY) 合并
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
  )

  override suspend fun setOnboardingCompleted(completed: Boolean) {
    dataStore.edit { prefs -> prefs[KEY_ONBOARDING_COMPLETED] = completed }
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

  override suspend fun saveAiConfig(baseUrl: String, model: String, targetLanguage: String) {
    dataStore.edit { prefs ->
      prefs[KEY_BASE_URL] = CacheKeys.canonicalBaseUrl(baseUrl)
      prefs[KEY_MODEL] = model.trim()
      prefs[KEY_TARGET_LANGUAGE] = targetLanguage.trim()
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

  companion object {
    private val json = Json { ignoreUnknownKeys = true }

    private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    private val KEY_RECORD_HISTORY = booleanPreferencesKey("record_history")
    private val KEY_BASE_URL = stringPreferencesKey("ai_base_url")
    private val KEY_MODEL = stringPreferencesKey("ai_model")
    private val KEY_TARGET_LANGUAGE = stringPreferencesKey("ai_target_language")
    private val KEY_RECENT_SEARCHES = stringPreferencesKey("recent_searches_json")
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
