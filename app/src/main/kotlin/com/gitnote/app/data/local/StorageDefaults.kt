package com.gitnote.app.data.local

import com.gitnote.app.core.common.CacheKeys
import com.gitnote.app.core.common.TextUtils
import com.gitnote.app.core.model.AppSettings

/**
 * 存储/缓存策略默认常量（DESIGN.md 第 6、7、13 节的默认值），供上层 Repository 使用。
 * 这些是 App 配置，不是 SQLite 自动强制项。
 */
object StorageDefaults {
  // ---- 搜索页 ----
  const val SEARCH_PER_PAGE: Int = CacheKeys.DEFAULT_SEARCH_PER_PAGE
  const val SEARCH_PAGE_MAX: Int = 200
  const val SEARCH_QUERY_MAX_LENGTH: Int = 256
  const val SEARCH_TTL_MS: Long = 15 * 60 * 1000L
  const val SEARCH_SORT_BEST_MATCH: String = "best-match"
  const val SEARCH_SORT_STARS: String = "stars"
  const val SEARCH_SORT_UPDATED: String = "updated"
  val SEARCH_SORTS: List<String> = listOf(SEARCH_SORT_BEST_MATCH, SEARCH_SORT_STARS, SEARCH_SORT_UPDATED)

  // ---- 仓库元数据 ----
  const val REPO_TTL_MS: Long = 30 * 60 * 1000L
  const val REPO_CACHE_MAX_ROWS: Int = 5_000

  // ---- README ----
  const val README_TTL_MS: Long = 24 * 60 * 60 * 1000L
  const val README_MAX_ROWS: Int = 200
  const val README_MAX_TOTAL_BYTES: Long = 32L * 1024 * 1024
  const val README_MAX_CODE_POINTS: Int = TextUtils.README_MAX_CODE_POINTS
  const val README_MAX_BYTES: Int = TextUtils.README_MAX_BYTES

  // ---- AI 缓存 ----
  const val AI_MAX_ROWS: Int = 1_000
  const val AI_MAX_TOTAL_BYTES: Long = 48L * 1024 * 1024
  const val AI_SUMMARY_MAX_OUTPUT: Int = 20_000
  const val AI_TRANSLATION_MAX_OUTPUT: Int = 300_000
  const val AI_META_MAX_OUTPUT: Int = 8_000
  const val AI_PROMPT_VERSION: Int = 1
  const val AI_TRANSLATION_BLOCK_PROMPT_VERSION: Int = 1
  const val AI_PREPROCESS_VERSION: Int = CacheKeys.AI_DEFAULT_PREPROCESS_VERSION
  /** `ai_result_cache.task_kind`：README 分块翻译（readme_sha=null，source_sha=块内容 SHA-256）。 */
  const val AI_TASK_TRANSLATION_BLOCK: String = "readme_translation_block"
  const val AI_PROVIDER_DEEPSEEK: String = "deepseek"
  const val AI_PROVIDER_CUSTOM: String = "custom"
  const val AI_DEFAULT_BASE_URL: String = AppSettings.DEFAULT_BASE_URL
  const val AI_DEFAULT_MODEL: String = AppSettings.DEFAULT_MODEL
  const val AI_DEFAULT_TARGET_LANGUAGE: String = "zh-CN"

  // ---- 历史 / 备注 / 更新检查 ----
  const val HISTORY_LIMIT: Int = 200
  const val NOTE_MAX_LENGTH: Int = 2_000
  const val ERROR_MAX_LENGTH: Int = TextUtils.ERROR_MAX_LENGTH
  const val UPDATE_FRESH_MS: Long = 30 * 60 * 1000L
  const val UPDATE_RETRY_COOLDOWN_MS: Long = 5 * 60 * 1000L
  const val UPDATE_BATCH_LIMIT: Int = 20
  const val STAR_LIST_SYNC_TTL_MS: Long = 24 * 60 * 60 * 1000L
  const val STARRED_PER_PAGE: Int = 100

  // ---- 设置 ----
  const val RECENT_SEARCH_LIMIT: Int = 10
}
