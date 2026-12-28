package com.gitnote.app.preferences

import com.gitnote.app.core.model.AppSettings
import com.gitnote.app.core.model.TranslationEngine
import kotlinx.coroutines.flow.Flow

/**
 * 应用设置（DataStore Preferences）。不保存任何凭证：`AppSettings.keyConfigured` 恒为 false，
 * 由上层 Repository 与 SecretStore 合并。
 */
interface SettingsStore {
  /** 设置流；任何 set 后发出最新值。 */
  val settings: Flow<AppSettings>

  /** 便于上层直接使用的别名。 */
  fun observeSettings(): Flow<AppSettings> = settings

  suspend fun setOnboardingCompleted(completed: Boolean)

  /** 记录浏览历史的隐私开关，默认 true；关闭只停止后续写入，不自动删除已有历史。 */
  suspend fun setRecordHistory(enabled: Boolean)

  /** debug 构建的调试日志开关；持久化保存，供下次启动恢复。release 下不显示入口。 */
  suspend fun setDebugLoggingEnabled(enabled: Boolean)

  /** 保存 App 内 HTTP 代理（host 已 trim；关闭时也保留 host/port，方便再次启用）。 */
  suspend fun setNetworkProxy(enabled: Boolean, host: String, port: Int)

  /** 切换 README 翻译引擎（AI / 本地）。 */
  suspend fun setTranslationEngine(engine: TranslationEngine)

  /** 开关“预翻译仓库描述”；只影响卡片描述，不预生成其他内容。 */
  suspend fun setTranslateRepoDescriptions(enabled: Boolean)

  /** 一次性保存 AI 配置：baseUrl（去首尾空白与末尾斜杠）、model、targetLanguage。 */
  suspend fun saveAiConfig(baseUrl: String, model: String, targetLanguage: String)

  suspend fun setBaseUrl(baseUrl: String)

  suspend fun setModel(model: String)

  suspend fun setTargetLanguage(targetLanguage: String)

  /**
   * 记录最近搜索：trim 后为空则忽略；已存在则移到最前（去重），只保留最近 [DEFAULT_RECENT_SEARCH_LIMIT] 条。
   */
  suspend fun addRecentSearch(query: String)

  suspend fun clearRecentSearches()

  /**
   * 累加 AI 用量（仅对服务商实际返回用量的非缓存调用调用）：
   * [tokens] 为本次输入+输出 token（未知传 0）；[costMicros] 为服务商返回的费用（微美元），
   * 未返回费用时传 null（不会把“未知”记成 0）。累计值在“我的”页展示，清除个人数据时复位。
   */
  suspend fun recordAiUsage(tokens: Long, costMicros: Long?)

  /** 重置全部设置回默认值（清除个人数据/重置 App 时调用，含 onboardingCompleted=false）。 */
  suspend fun clearAll()

  companion object {
    const val DEFAULT_RECENT_SEARCH_LIMIT: Int = 10
    const val DATASTORE_NAME: String = "gitnote_settings"
    const val DEFAULT_TARGET_LANGUAGE: String = "zh-CN"
  }
}
