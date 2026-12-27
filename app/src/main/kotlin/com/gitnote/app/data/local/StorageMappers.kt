package com.gitnote.app.data.local

import com.gitnote.app.core.common.TextUtils
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.HistoryItem
import com.gitnote.app.core.model.Readme
import com.gitnote.app.core.model.RepoCard
import com.gitnote.app.core.model.RepoDetail
import com.gitnote.app.core.model.Repository

/** 存储实体/投影 → core.model 领域模型的映射，供上层 Repository 复用。 */

fun RepoCacheEntity.toRepository(): Repository = Repository(
  id = repoId,
  fullName = fullName,
  ownerLogin = ownerLogin,
  name = repoName,
  description = description,
  language = language,
  stars = stargazersCount,
  forks = forksCount,
  topics = TextUtils.parseTopics(topicsJson),
  defaultBranch = defaultBranch,
  htmlUrl = htmlUrl,
  licenseSpdx = licenseSpdx,
  isArchived = isArchived,
  coverUrl = coverUrl,
  pushedAt = pushedAt,
  createdAt = createdAt,
  updatedAt = updatedAt,
  fetchedAt = fetchedAt,
  etag = etag,
)

fun ReadmeCacheEntity.toReadme(): Readme = Readme(
  repoId = repoId,
  contentSha = contentSha,
  branch = branch,
  path = readmePath,
  markdown = markdownText,
  contentBytes = contentBytes,
  isTruncated = isTruncated,
  fetchedAt = fetchedAt,
  lastUsedAt = lastUsedAt,
)

fun GithubAccountEntity.toAccount(): Account = Account(
  githubUserId = githubUserId,
  login = login,
  displayName = displayName,
  avatarUrl = avatarUrl,
  scopes = scopes,
  authenticatedAt = authenticatedAt,
  lastCheckedAt = lastCheckedAt,
  starListSyncedAt = starListSyncedAt,
)

fun HistoryRow.toHistoryItem(): HistoryItem = HistoryItem(
  repo = repo.toRepository(),
  lastViewedAt = lastViewedAt,
  viewCount = viewCount,
)

/**
 * 卡片投影 → [RepoCard]。
 * `starPending`/`starFailed` 由 star_state.sync_status 推导；无 Star 行时 `starTarget`/`starError` 为 null。
 * `hasUpdate` 为查询时派生值。
 */
fun RepoCardRow.toRepoCard(): RepoCard = RepoCard(
  repo = repo.toRepository(),
  saved = saved,
  hidden = hidden,
  starred = starred,
  starPending = starSyncStatus == StarSync.PENDING,
  starFailed = starSyncStatus == StarSync.FAILED,
  starTarget = starPendingTarget,
  starError = starLastError,
  hasUpdate = hasUpdate,
)

fun RepoCardRow.toRepoDetail(readme: Readme?): RepoDetail = RepoDetail(
  repo = repo.toRepository(),
  readme = readme,
  saved = saved,
  hidden = hidden,
  starred = starred,
  starPending = starSyncStatus == StarSync.PENDING,
  starFailed = starSyncStatus == StarSync.FAILED,
  starTarget = starPendingTarget,
  starError = starLastError,
)
