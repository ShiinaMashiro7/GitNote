package com.gitnote.app.core.model

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.common.FeedQueries

/** 与 Room 缓存表对应的 GitHub 仓库元数据。 */
data class Repository(
  val id: Long,
  val fullName: String,
  val ownerLogin: String,
  val name: String,
  val description: String?,
  val language: String?,
  val stars: Long,
  val forks: Long,
  val topics: List<String>,
  val defaultBranch: String,
  val htmlUrl: String,
  val licenseSpdx: String?,
  val isArchived: Boolean,
  val coverUrl: String?,
  val pushedAt: Long?,
  val createdAt: Long?,
  val updatedAt: Long?,
  val fetchedAt: Long,
  val etag: String? = null,
)

data class Readme(
  val repoId: Long,
  val contentSha: String,
  val branch: String,
  val path: String,
  val markdown: String,
  val contentBytes: Int,
  val isTruncated: Boolean,
  val fetchedAt: Long,
  val lastUsedAt: Long,
)

enum class SearchSort(val apiValue: String) {
  BEST_MATCH("best-match"),
  STARS("stars"),
  UPDATED("updated"),
}

enum class AuthorRepoSort(val apiValue: String) {
  ALL("best-match"),
  STARS("stars"),
  UPDATED("updated"),
}

/**
 * 推荐理由：只描述排序里真实命中的本地信号，不把“可能喜欢”伪装成“与你收藏相似”。
 * 展示文案由 UI 层根据资源生成，仓库层只负责给出有依据的事实。
 */
sealed interface RecommendationReason {
  /** 命中画像中的正向 topic 权重。 */
  data class Topic(val topic: String) : RecommendationReason

  /** 命中画像中的正向语言权重。 */
  data class Language(val language: String) : RecommendationReason

  /** 未命中明确的主题/语言，但属于当前会话为该分类召回的候选。 */
  data class Category(val category: DiscoverCategory) : RecommendationReason

  /** 冷启动且没有更具体的依据：按质量与新鲜度探索。 */
  data object Explore : RecommendationReason
}

/** 列表页通用的仓库卡片展示模型。 */
data class RepoCard(
  val repo: Repository,
  val saved: Boolean = false,
  val hidden: Boolean = false,
  val starred: Boolean = false,
  val starPending: Boolean = false,
  val starFailed: Boolean = false,
  val starTarget: Boolean? = null,
  val starError: String? = null,
  val hasUpdate: Boolean = false,
  /** 与原描述语言不同时的译文；仅“预翻译仓库描述”开启时由仓库填入，展示在原描述下方。 */
  val translatedDescription: String? = null,
  /** 仅发现页的推荐/分类信息流会填入；搜索、收藏、热门等列表保持 null。 */
  val recommendationReason: RecommendationReason? = null,
)

data class RepoDetail(
  val repo: Repository,
  val readme: Readme? = null,
  val saved: Boolean = false,
  val hidden: Boolean = false,
  val starred: Boolean = false,
  val starPending: Boolean = false,
  val starFailed: Boolean = false,
  val starTarget: Boolean? = null,
  val starError: String? = null,
)

data class HistoryItem(
  val repo: Repository,
  val lastViewedAt: Long,
  val viewCount: Int,
  /** 与原描述语言不同时的译文；仅在“预翻译仓库描述”开启时由仓库填入，展示在原描述下方。 */
  val translatedDescription: String? = null,
)

data class Author(
  val login: String,
  val displayName: String? = null,
  val avatarUrl: String? = null,
  val bio: String? = null,
  val htmlUrl: String? = null,
  val publicRepos: Int? = null,
)

data class Account(
  val githubUserId: Long,
  val login: String,
  val displayName: String? = null,
  val avatarUrl: String? = null,
  val scopes: String,
  val authenticatedAt: Long,
  val lastCheckedAt: Long,
  val starListSyncedAt: Long? = null,
)

data class PageResult(
  val page: Int,
  val hasMore: Boolean,
  val totalCount: Int? = null,
  val incompleteResults: Boolean = false,
)

data class AiResult(
  val output: String,
  val cached: Boolean,
  val tokensIn: Int? = null,
  val tokensOut: Int? = null,
  /** 服务商在 usage.cost 中返回的费用（USD）；未返回/不提供计费信息时为 null。 */
  val costUsd: Double? = null,
  /**
   * 本次结果是否属于可计费的 AI 调用。本地离线翻译为 false：成功时不弹 AI 用量提示，
   * 也不累计 Token/费用；默认 true 保持既有 AI 行为与测试兼容。
   */
  val billable: Boolean = true,
)

/**
 * 本地最新一份 README 速览的展示与新鲜度元数据。
 *
 * [configMatchesCurrent] 在读取时按当前设置计算；[createdAt] 是生成时间，
 * [readmeSha] 是生成时使用的 README 原文 SHA（用于和远端 README 比较，不比较 AI 摘要正文）。
 */
data class CachedAiSummary(
  val cacheKey: String,
  val result: AiResult,
  val readmeSha: String?,
  val model: String,
  val targetLanguage: String,
  val provider: String,
  val endpointFingerprint: String,
  val promptVersion: Int,
  val preprocessVersion: Int,
  val createdAt: Long,
  val configMatchesCurrent: Boolean,
)

/**
 * 一次速览新鲜度检查的结果。
 *
 * - [readmeChanged]：当前/远端 README 原文 SHA 与生成时不同；
 * - [configChanged]：模型、目标语言、provider、端点或 Prompt 版本与生成时不同；
 * - [replacement]：远端 README SHA 对应当前配置已有一份本地速览时提供，可直接换用；
 * - [remoteError]：远端校验失败，仅表示“暂时无法确认”，不等于过期。
 */
data class SummaryFreshness(
  val readmeChanged: Boolean = false,
  val configChanged: Boolean = false,
  val replacement: CachedAiSummary? = null,
  val remoteError: AppError? = null,
) {
  val hasStaleReason: Boolean
    get() = readmeChanged || configChanged
}

/** 展示本次 AI 调用花费的用量信息；字段为 null 表示服务商未返回。 */
data class AiUsageNotice(
  val tokensIn: Int? = null,
  val tokensOut: Int? = null,
  val costUsd: Double? = null,
) {
  /** 输入 + 输出 token；两者都缺失时为 null（不显示为 0 误导用户）。 */
  val totalTokens: Long?
    get() =
      if (tokensIn == null && tokensOut == null) null
      else (tokensIn ?: 0).toLong() + (tokensOut ?: 0).toLong()
}

fun AiResult.toUsageNotice(): AiUsageNotice =
  AiUsageNotice(tokensIn = tokensIn, tokensOut = tokensOut, costUsd = costUsd)

enum class AiTask(val dbValue: String) {
  README_SUMMARY("readme_summary"),
  README_TRANSLATION("readme_translation"),
  META_TRANSLATION("meta_translation"),
}

/** README 翻译引擎：AI（远程 LLM）或本地端侧模型。 */
enum class TranslationEngine(val storageValue: String) {
  AI("ai"),
  LOCAL("local");

  companion object {
    fun fromStorage(value: String?): TranslationEngine =
      entries.firstOrNull { it.storageValue == value } ?: LOCAL
  }
}

data class AppSettings(
  val onboardingCompleted: Boolean = false,
  val recordHistory: Boolean = true,
  val baseUrl: String = DEFAULT_BASE_URL,
  val model: String = DEFAULT_MODEL,
  val keyConfigured: Boolean = false,
  val targetLanguage: String = "zh-CN",
  val recentSearches: List<String> = emptyList(),
  /** 累计 AI Token（仅统计服务商实际返回 usage 的非缓存调用）；清除个人数据时复位。 */
  val aiTotalTokens: Long = 0L,
  /** 累计 AI 费用（微美元，1e-6 USD；仅累计服务商在 usage.cost 中返回的费用）。 */
  val aiTotalCostMicros: Long = 0L,
  /** 是否至少有一次响应返回过费用；用于区分“没有费用数据”和“费用为 0”。 */
  val aiCostReported: Boolean = false,
  /** debug 构建专用：开启后把 AI/翻译失败原因写入 Logcat 并弹出 Toast；release 忽略。 */
  val debugLoggingEnabled: Boolean = false,
  /** 翻译引擎；默认使用本地端侧翻译，用户可在翻译设置中切换为 AI。 */
  val translationEngine: TranslationEngine = TranslationEngine.LOCAL,
  /** App 内 HTTP 代理（仅 OkHttp 的 GitHub/AI/图片请求）；关闭时跟随系统网络设置。 */
  val networkProxyEnabled: Boolean = false,
  val networkProxyHost: String = "",
  val networkProxyPort: Int = 0,
  /** 是否在卡片原描述下方自动显示仓库描述译文；默认关闭。只翻译 description，不预生成 README/AI 速览。 */
  val translateRepoDescriptions: Boolean = false,
  /**
   * 设置里“喜好设置”维护的有序数组（旧字段名 selectedInterests，不含“推荐”本身），最多 4 个类型。
   * 顺序由用户在穿梭框里按住拖动决定并持久化；非空时“推荐”只在这些类型里取候选，
   * 留空表示按收藏 / Star / 浏览历史自动推断。它只影响“推荐”，和主页频道数组（[homeChannels]）完全独立。
   */
  val selectedInterests: List<DiscoverCategory> = emptyList(),
  /**
   * 主页顶部显示的频道（有序、不含永远固定的“推荐”），可在频道管理中调整。
   * 为空时主页只显示“推荐”。它只控制 tab 可见性和顺序，不影响推荐算法的类型范围/权重。
   */
  val homeChannels: List<DiscoverCategory> = FeedQueries.DEFAULT_HOME_CHANNELS,
  val customTags: List<DiscoverCategory> = emptyList(),
) {
  val provider: String
    get() = if (baseUrl.trim().trimEnd('/').lowercase() == "https://api.deepseek.com") "deepseek" else "custom"

  companion object {
    const val DEFAULT_BASE_URL = "https://api.deepseek.com"
    const val DEFAULT_MODEL = "deepseek-chat"
  }
}

data class CacheStats(
  val cachedRepos: Int = 0,
  val readmeCount: Int = 0,
  val aiResultCount: Int = 0,
  val searchPageCount: Int = 0,
  val databaseBytes: Long = 0,
)

data class DeviceCode(
  val deviceCode: String,
  val userCode: String,
  val verificationUri: String,
  val verificationUriComplete: String?,
  val expiresInSeconds: Int,
  val intervalSeconds: Int,
)

sealed interface DevicePollResult {
  data object Pending : DevicePollResult

  data class SlowDown(val intervalSeconds: Int) : DevicePollResult

  data class Success(val account: Account) : DevicePollResult

  data object Denied : DevicePollResult

  data object Expired : DevicePollResult
}
