package com.gitnote.app.data.remote.github

import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.Repository
import java.time.Instant
import java.time.OffsetDateTime
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * GitHub REST DTO 与 core.model 映射。
 *
 * 所有 DTO 都是 internal：上层只依赖 core.model 与 github 包内公开结果类型。
 * 时间字段解析失败按 null 处理；关键字段（id / login / commit sha 等）缺失时抛异常，
 * 由 GitHubClient 统一转成 AppError.Validation("响应解析失败")，不把响应正文带给上层。
 */

@Serializable
internal data class GitHubUserDto(
  val login: String? = null,
  val id: Long? = null,
  val name: String? = null,
  @SerialName("avatar_url") val avatarUrl: String? = null,
  val bio: String? = null,
  @SerialName("html_url") val htmlUrl: String? = null,
  @SerialName("public_repos") val publicRepos: Int? = null,
)

@Serializable
internal data class GitHubLicenseDto(
  @SerialName("spdx_id") val spdxId: String? = null,
)

@Serializable
internal data class GitHubRepoDto(
  val id: Long,
  @SerialName("full_name") val fullName: String? = null,
  val name: String? = null,
  val owner: GitHubUserDto? = null,
  val description: String? = null,
  val language: String? = null,
  @SerialName("stargazers_count") val stargazersCount: Long = 0,
  @SerialName("forks_count") val forksCount: Long = 0,
  val topics: List<String> = emptyList(),
  @SerialName("default_branch") val defaultBranch: String? = null,
  @SerialName("html_url") val htmlUrl: String? = null,
  val license: GitHubLicenseDto? = null,
  @SerialName("is_archived") val isArchived: Boolean = false,
  @SerialName("pushed_at") val pushedAt: String? = null,
  @SerialName("created_at") val createdAt: String? = null,
  @SerialName("updated_at") val updatedAt: String? = null,
)

@Serializable
internal data class GitHubSearchReposDto(
  @SerialName("total_count") val totalCount: Int,
  @SerialName("incomplete_results") val incompleteResults: Boolean = false,
  val items: List<GitHubRepoDto>,
)

@Serializable
internal data class GitHubSearchUsersDto(
  @SerialName("total_count") val totalCount: Int,
  @SerialName("incomplete_results") val incompleteResults: Boolean = false,
  val items: List<GitHubUserDto>,
)

@Serializable
internal data class GitHubReadmeDto(
  val content: String? = null,
  val encoding: String? = null,
  val sha: String? = null,
  val path: String? = null,
  val name: String? = null,
)

/** 仓库 contents 接口的条目（根目录列表与单文件内容共用；只关心挑选 README 所需的字段）。 */
@Serializable
internal data class GitHubContentDto(
  val name: String? = null,
  val path: String? = null,
  val type: String? = null,
  /** 文件内容的 Git blob SHA；根目录文件条目会返回，用于轻量校验 README 是否更新。 */
  val sha: String? = null,
)

@Serializable
internal data class GitHubCommitActorDto(
  val date: String? = null,
)

@Serializable
internal data class GitHubCommitInnerDto(
  val author: GitHubCommitActorDto? = null,
  val committer: GitHubCommitActorDto? = null,
)

@Serializable
internal data class GitHubCommitDto(
  val sha: String? = null,
  val commit: GitHubCommitInnerDto? = null,
)

/** Device Flow 启动响应（也兼容包含 `error` / `error_description` 的错误响应）。 */
@Serializable
internal data class GitHubDeviceCodeDto(
  @SerialName("device_code") val deviceCode: String? = null,
  @SerialName("user_code") val userCode: String? = null,
  @SerialName("verification_uri") val verificationUri: String? = null,
  @SerialName("verification_uri_complete") val verificationUriComplete: String? = null,
  @SerialName("expires_in") val expiresIn: Int? = null,
  val interval: Int? = null,
  val error: String? = null,
  @SerialName("error_description") val errorDescription: String? = null,
)

/** Device Flow 轮询响应（token 成功体或 OAuth 错误体）。 */
@Serializable
internal data class GitHubTokenResponseDto(
  @SerialName("access_token") val accessToken: String? = null,
  @SerialName("token_type") val tokenType: String? = null,
  val scope: String? = null,
  /** 仅“会过期的用户访问令牌”响应携带；没有过期时为空。 */
  @SerialName("refresh_token") val refreshToken: String? = null,
  @SerialName("expires_in") val expiresIn: Int? = null,
  @SerialName("refresh_token_expires_in") val refreshTokenExpiresIn: Int? = null,
  val error: String? = null,
  @SerialName("error_description") val errorDescription: String? = null,
  val interval: Int? = null,
)

private fun String?.cleaned(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

internal fun GitHubRepoDto.toRepository(fetchedAt: Long, etag: String? = null): Repository {
  if (id <= 0L) throw IllegalArgumentException("missing repo id")
  val parsedFullName = fullName.cleaned()
  val resolvedOwner = owner?.login.cleaned()
    ?: parsedFullName?.substringBefore('/', missingDelimiterValue = "")?.cleaned()
    ?: throw IllegalArgumentException("missing owner")
  val resolvedName = name.cleaned()
    ?: parsedFullName?.substringAfter('/', missingDelimiterValue = "")?.cleaned()
    ?: throw IllegalArgumentException("missing name")
  val resolvedFullName = parsedFullName ?: "$resolvedOwner/$resolvedName"
  return Repository(
    id = id,
    fullName = resolvedFullName,
    ownerLogin = resolvedOwner,
    name = resolvedName,
    description = description.cleaned(),
    language = language.cleaned(),
    stars = stargazersCount,
    forks = forksCount,
    topics = topics,
    defaultBranch = defaultBranch.cleaned() ?: "main",
    htmlUrl = htmlUrl.cleaned() ?: "https://github.com/$resolvedFullName",
    licenseSpdx = license?.spdxId.cleaned(),
    isArchived = isArchived,
    coverUrl = null,
    pushedAt = parseGitHubTime(pushedAt),
    createdAt = parseGitHubTime(createdAt),
    updatedAt = parseGitHubTime(updatedAt),
    fetchedAt = fetchedAt,
    etag = etag.cleaned(),
  )
}

internal fun GitHubUserDto.toAuthorOrThrow(): Author {
  val resolvedLogin = login.cleaned() ?: throw IllegalArgumentException("missing login")
  return Author(
    login = resolvedLogin,
    displayName = name.cleaned(),
    avatarUrl = avatarUrl.cleaned(),
    bio = bio.cleaned(),
    htmlUrl = htmlUrl.cleaned(),
    publicRepos = publicRepos,
  )
}

internal fun GitHubUserDto.toAccountOrThrow(scopes: String, now: Long): Account {
  val userId = id ?: throw IllegalArgumentException("missing user id")
  if (userId <= 0L) throw IllegalArgumentException("invalid user id")
  val resolvedLogin = login.cleaned() ?: throw IllegalArgumentException("missing login")
  return Account(
    githubUserId = userId,
    login = resolvedLogin,
    displayName = name.cleaned(),
    avatarUrl = avatarUrl.cleaned(),
    scopes = scopes.trim(),
    authenticatedAt = now,
    lastCheckedAt = now,
    starListSyncedAt = null,
  )
}

/** GitHub 时间（`2026-01-02T03:04:05Z` / 带偏移）→ epoch 毫秒；无法解析返回 null。 */
internal fun parseGitHubTime(value: String?): Long? {
  val text = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
  return try {
    Instant.parse(text).toEpochMilli()
  } catch (_: Exception) {
    try {
      OffsetDateTime.parse(text).toInstant().toEpochMilli()
    } catch (_: Exception) {
      null
    }
  }
}

private val LINK_REL_REGEX = Regex("""<([^>]*)>\s*;\s*rel\s*=\s*"?([^";,]+)"?""")
private val LINK_REL_SPLIT_REGEX = Regex("""\s+""")

/**
 * 解析 GitHub `Link` 响应头。
 *
 * 返回 true 表示存在 `rel="next"`；false 表示头存在但没有 next（最后一页）；
 * null 表示没有 Link 头，调用方应回退到“返回条数 >= perPage”判断。
 */
internal fun linkHasNext(linkHeader: String?): Boolean? {
  if (linkHeader.isNullOrBlank()) return null
  return LINK_REL_REGEX.findAll(linkHeader).any { match ->
    match.groupValues[2]
      .trim()
      .split(LINK_REL_SPLIT_REGEX)
      .any { it.equals("next", ignoreCase = true) }
  }
}
