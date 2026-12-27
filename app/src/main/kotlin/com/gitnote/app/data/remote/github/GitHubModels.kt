package com.gitnote.app.data.remote.github

import com.gitnote.app.core.model.Repository

/**
 * 一页仓库结果（搜索 / 用户仓库 / Star 列表）。
 *
 * [totalCount] 与 [incompleteResults] 仅 GitHub Search 响应提供；用户仓库与 Star 列表为 null / false。
 * [hasMore] 优先按响应 `Link: <...>; rel="next"` 判断，缺省时回退为 `items.size >= perPage`。
 */
data class GitHubPage(
  val repos: List<Repository>,
  val hasMore: Boolean,
  val totalCount: Int? = null,
  val incompleteResults: Boolean = false,
)

/**
 * GitHub README（已把 base64 内容解码为 UTF-8 Markdown）。
 *
 * 客户端不抓取也不改写图片，相对图片路径由上层结合 [branch] 与 [path] 解析；
 * [contentSha] 始终是 GitHub 返回的完整 blob SHA，与本地是否截断无关。
 */
data class GitHubReadme(
  val contentSha: String,
  val path: String,
  val markdown: String,
  val branch: String,
)

/** 默认分支最新 commit 的 SHA 与提交时间（epoch 毫秒；优先 committer.date，缺省回退 author.date）。 */
data class GitHubCommit(
  val sha: String,
  val committedAt: Long,
)

/**
 * 条件请求（ETag / If-None-Match）结果。
 *
 * 304 不携带仓库正文：上层只需把 `fetchedAt` 更新为 [NotModified.checkedAt]，
 * 并把本地 etag 更新为 [NotModified.etag] ?: 原 etag。
 * 200 时 [Fetched.value] 的 `etag` 与 [Fetched.etag] 都是本次响应头 ETag（缺省为 null）。
 */
sealed interface GitHubConditional<out T> {
  data class NotModified(val etag: String?, val checkedAt: Long) : GitHubConditional<Nothing>

  data class Fetched<T>(val value: T, val etag: String?) : GitHubConditional<T>
}
