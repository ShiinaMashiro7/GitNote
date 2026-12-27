package com.gitnote.app.core.model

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
)

enum class AiTask(val dbValue: String) {
  README_SUMMARY("readme_summary"),
  README_TRANSLATION("readme_translation"),
  META_TRANSLATION("meta_translation"),
}

data class AppSettings(
  val onboardingCompleted: Boolean = false,
  val recordHistory: Boolean = true,
  val baseUrl: String = DEFAULT_BASE_URL,
  val model: String = DEFAULT_MODEL,
  val keyConfigured: Boolean = false,
  val targetLanguage: String = "zh-CN",
  val recentSearches: List<String> = emptyList(),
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
