package com.gitnote.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.RoomWarnings

/** 11 张业务表的表名。 */
object DbTables {
  const val GITHUB_ACCOUNT = "github_account"
  const val REPO_CACHE = "repo_cache"
  const val README_CACHE = "readme_cache"
  const val SEARCH_PAGE_CACHE = "search_page_cache"
  const val SEARCH_PAGE_ITEM = "search_page_item"
  const val AI_RESULT_CACHE = "ai_result_cache"
  const val LOCAL_REPO_STATE = "local_repo_state"
  const val REPO_NOTE = "repo_note"
  const val REPO_HISTORY = "repo_history"
  const val STAR_STATE = "star_state"
  const val REPO_UPDATE_STATE = "repo_update_state"

  val ALL: List<String> = listOf(
    GITHUB_ACCOUNT,
    REPO_CACHE,
    README_CACHE,
    SEARCH_PAGE_CACHE,
    SEARCH_PAGE_ITEM,
    AI_RESULT_CACHE,
    LOCAL_REPO_STATE,
    REPO_NOTE,
    REPO_HISTORY,
    STAR_STATE,
    REPO_UPDATE_STATE,
  )
}

/** `star_state.sync_status` 取值。实体字段保持 String，避免枚举改名造成迁移。 */
object StarSync {
  const val SYNCED = "synced"
  const val PENDING = "pending"
  const val FAILED = "failed"
  const val ERROR_INTERRUPTED = "interrupted"
  val ALL: List<String> = listOf(SYNCED, PENDING, FAILED)
}

/** 单行 GitHub 账号资料（`id = 1`）；不含 Token。 */
@Entity(
  tableName = DbTables.GITHUB_ACCOUNT,
  indices = [Index(value = ["github_user_id"], unique = true, name = "index_github_account_github_user_id")],
)
data class GithubAccountEntity(
  @PrimaryKey @ColumnInfo(name = "id") val id: Int = 1,
  @ColumnInfo(name = "github_user_id") val githubUserId: Long,
  @ColumnInfo(name = "login") val login: String,
  @ColumnInfo(name = "display_name") val displayName: String? = null,
  @ColumnInfo(name = "avatar_url") val avatarUrl: String? = null,
  @ColumnInfo(name = "scopes", defaultValue = "''") val scopes: String = "",
  @ColumnInfo(name = "authenticated_at") val authenticatedAt: Long,
  @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long,
  @ColumnInfo(name = "star_list_synced_at") val starListSyncedAt: Long? = null,
)

/**
 * 仓库元数据缓存 + 用户数据外键锚点。
 * `full_name` 使用 `COLLATE NOCASE` + 唯一索引，大小写不敏感唯一（与 schema.sql 等价）。
 */
@Entity(
  tableName = DbTables.REPO_CACHE,
  indices = [
    Index(value = ["fetched_at"], name = "idx_repo_cache_fetched_at"),
    Index(value = ["full_name"], unique = true, name = "uq_repo_cache_full_name_nocase"),
  ],
)
data class RepoCacheEntity(
  @PrimaryKey @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "full_name", collate = ColumnInfo.NOCASE) val fullName: String,
  @ColumnInfo(name = "owner_login") val ownerLogin: String,
  @ColumnInfo(name = "repo_name") val repoName: String,
  @ColumnInfo(name = "description") val description: String? = null,
  @ColumnInfo(name = "language") val language: String? = null,
  @ColumnInfo(name = "stargazers_count", defaultValue = "0") val stargazersCount: Long = 0,
  @ColumnInfo(name = "forks_count", defaultValue = "0") val forksCount: Long = 0,
  @ColumnInfo(name = "topics_json", defaultValue = "'[]'") val topicsJson: String = "[]",
  @ColumnInfo(name = "default_branch") val defaultBranch: String,
  @ColumnInfo(name = "html_url") val htmlUrl: String,
  @ColumnInfo(name = "license_spdx") val licenseSpdx: String? = null,
  @ColumnInfo(name = "is_archived", defaultValue = "0") val isArchived: Boolean = false,
  @ColumnInfo(name = "cover_url") val coverUrl: String? = null,
  @ColumnInfo(name = "pushed_at") val pushedAt: Long? = null,
  @ColumnInfo(name = "created_at") val createdAt: Long? = null,
  @ColumnInfo(name = "updated_at") val updatedAt: Long? = null,
  @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
  @ColumnInfo(name = "etag") val etag: String? = null,
)

/** 当前 README 缓存：每个仓库一行；`(repo_id, content_sha)` 唯一索引供 AI 组合外键引用。 */
@Entity(
  tableName = DbTables.README_CACHE,
  foreignKeys = [
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [
    Index(value = ["repo_id", "content_sha"], unique = true, name = "uq_readme_cache_repo_sha"),
    Index(value = ["last_used_at"], name = "idx_readme_cache_last_used_at"),
  ],
)
data class ReadmeCacheEntity(
  @PrimaryKey @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "content_sha") val contentSha: String,
  @ColumnInfo(name = "branch") val branch: String,
  @ColumnInfo(name = "readme_path", defaultValue = "'README.md'") val readmePath: String = "README.md",
  @ColumnInfo(name = "markdown_text") val markdownText: String,
  @ColumnInfo(name = "content_bytes") val contentBytes: Int,
  @ColumnInfo(name = "is_truncated", defaultValue = "0") val isTruncated: Boolean = false,
  @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
  @ColumnInfo(name = "last_used_at") val lastUsedAt: Long,
)

/** 搜索页缓存头；`cache_key` 为规范化请求的 SHA-256 小写十六进制。 */
@Entity(
  tableName = DbTables.SEARCH_PAGE_CACHE,
  indices = [
    Index(value = ["expires_at"], name = "idx_search_page_cache_expires_at"),
    Index(value = ["query_text", "page", "sort", "per_page"], unique = true, name = "uq_search_page_cache_query"),
  ],
)
data class SearchPageCacheEntity(
  @PrimaryKey @ColumnInfo(name = "cache_key") val cacheKey: String,
  @ColumnInfo(name = "query_text") val queryText: String,
  @ColumnInfo(name = "page") val page: Int,
  @ColumnInfo(name = "sort") val sort: String,
  @ColumnInfo(name = "per_page", defaultValue = "24") val perPage: Int = 24,
  @ColumnInfo(name = "total_count") val totalCount: Int? = null,
  @ColumnInfo(name = "incomplete_results", defaultValue = "0") val incompleteResults: Boolean = false,
  @ColumnInfo(name = "fetched_at") val fetchedAt: Long,
  @ColumnInfo(name = "expires_at") val expiresAt: Long,
)

/** 搜索页内按 position 保序的仓库结果项。 */
@Entity(
  tableName = DbTables.SEARCH_PAGE_ITEM,
  primaryKeys = ["cache_key", "position"],
  foreignKeys = [
    ForeignKey(
      entity = SearchPageCacheEntity::class,
      parentColumns = ["cache_key"],
      childColumns = ["cache_key"],
      onDelete = ForeignKey.CASCADE,
    ),
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.RESTRICT,
    ),
  ],
  indices = [
    Index(value = ["repo_id"], name = "idx_search_page_item_repo_id"),
    Index(value = ["cache_key", "repo_id"], unique = true, name = "uq_search_page_item_repo"),
  ],
)
data class SearchPageItemEntity(
  @ColumnInfo(name = "cache_key") val cacheKey: String,
  @ColumnInfo(name = "position") val position: Int,
  @ColumnInfo(name = "repo_id") val repoId: Long,
)

/**
 * AI 总结/翻译缓存。README 任务通过 `(repo_id, readme_sha)` 组合外键指向 `readme_cache(repo_id, content_sha)`，
 * README 换版本或删除时级联失效；`meta_translation` 的 `readme_sha` 为 NULL，不依赖 README。
 */
@Entity(
  tableName = DbTables.AI_RESULT_CACHE,
  primaryKeys = ["cache_key"],
  foreignKeys = [
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.CASCADE,
    ),
    ForeignKey(
      entity = ReadmeCacheEntity::class,
      parentColumns = ["repo_id", "content_sha"],
      childColumns = ["repo_id", "readme_sha"],
      onDelete = ForeignKey.CASCADE,
    ),
  ],
  indices = [
    Index(value = ["repo_id", "task_kind", "last_used_at"], name = "idx_ai_result_cache_repo_task"),
    Index(value = ["last_used_at"], name = "idx_ai_result_cache_last_used_at"),
  ],
)
@SuppressWarnings(RoomWarnings.MISSING_INDEX_ON_FOREIGN_KEY_CHILD)
data class AiResultCacheEntity(
  @ColumnInfo(name = "cache_key") val cacheKey: String,
  @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "task_kind") val taskKind: String,
  @ColumnInfo(name = "readme_sha") val readmeSha: String? = null,
  @ColumnInfo(name = "source_sha") val sourceSha: String,
  @ColumnInfo(name = "target_lang") val targetLang: String,
  @ColumnInfo(name = "provider") val provider: String,
  @ColumnInfo(name = "endpoint_fingerprint") val endpointFingerprint: String,
  @ColumnInfo(name = "model") val model: String,
  @ColumnInfo(name = "prompt_version") val promptVersion: Int,
  @ColumnInfo(name = "preprocess_version", defaultValue = "1") val preprocessVersion: Int = 1,
  @ColumnInfo(name = "output_text") val outputText: String,
  @ColumnInfo(name = "tokens_in") val tokensIn: Int? = null,
  @ColumnInfo(name = "tokens_out") val tokensOut: Int? = null,
  @ColumnInfo(name = "created_at") val createdAt: Long,
  @ColumnInfo(name = "last_used_at") val lastUsedAt: Long,
)

/** 本地收藏 / 隐藏（与 star_state 完全独立）；saved=1 即使 hidden=1 仍在收藏页显示。 */
@Entity(
  tableName = DbTables.LOCAL_REPO_STATE,
  foreignKeys = [
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.RESTRICT,
    ),
  ],
  indices = [
    Index(
      value = ["saved", "saved_at"],
      name = "idx_local_repo_state_saved",
      orders = [Index.Order.ASC, Index.Order.DESC],
    ),
    Index(value = ["hidden"], name = "idx_local_repo_state_hidden"),
  ],
)
data class LocalRepoStateEntity(
  @PrimaryKey @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "saved", defaultValue = "0") val saved: Boolean = false,
  @ColumnInfo(name = "hidden", defaultValue = "0") val hidden: Boolean = false,
  @ColumnInfo(name = "saved_at") val savedAt: Long? = null,
  @ColumnInfo(name = "hidden_at") val hiddenAt: Long? = null,
  @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** 仅本机可见的备注，一个仓库可多条。 */
@Entity(
  tableName = DbTables.REPO_NOTE,
  foreignKeys = [
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.RESTRICT,
    ),
  ],
  indices = [
    Index(
      value = ["repo_id", "created_at"],
      name = "idx_repo_note_repo_created",
      orders = [Index.Order.ASC, Index.Order.DESC],
    ),
  ],
)
data class RepoNoteEntity(
  @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "note_id") val noteId: Long = 0,
  @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "body") val body: String,
  @ColumnInfo(name = "created_at") val createdAt: Long,
  @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** 浏览历史：每个仓库一行，重复打开只更新 last_viewed_at 与 view_count。 */
@Entity(
  tableName = DbTables.REPO_HISTORY,
  foreignKeys = [
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.RESTRICT,
    ),
  ],
  indices = [
    Index(value = ["last_viewed_at"], name = "idx_repo_history_last_viewed", orders = [Index.Order.DESC]),
  ],
)
data class RepoHistoryEntity(
  @PrimaryKey @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "first_viewed_at") val firstViewedAt: Long,
  @ColumnInfo(name = "last_viewed_at") val lastViewedAt: Long,
  @ColumnInfo(name = "view_count", defaultValue = "1") val viewCount: Int = 1,
)

/**
 * GitHub Star 状态：`is_starred` 是最后一次服务端确认值，`pending_target` 是待确认目标。
 * `synced` 时 pending_target 必须为 NULL；`pending/failed` 时目标必须非空且与已确认值不同。
 */
@Entity(
  tableName = DbTables.STAR_STATE,
  foreignKeys = [
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.RESTRICT,
    ),
  ],
  indices = [Index(value = ["sync_status", "updated_at"], name = "idx_star_state_sync_status")],
)
data class StarStateEntity(
  @PrimaryKey @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "is_starred") val isStarred: Boolean,
  @ColumnInfo(name = "pending_target") val pendingTarget: Boolean? = null,
  @ColumnInfo(name = "sync_status") val syncStatus: String,
  @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long,
  @ColumnInfo(name = "last_attempt_at") val lastAttemptAt: Long? = null,
  @ColumnInfo(name = "last_error") val lastError: String? = null,
  @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * 本地收藏与 Star 列表共用的更新检测状态。
 * 首次成功检查把 seen 设为 latest 作为基线；之后 SHA 不一致即“有更新”。
 */
@Entity(
  tableName = DbTables.REPO_UPDATE_STATE,
  foreignKeys = [
    ForeignKey(
      entity = RepoCacheEntity::class,
      parentColumns = ["repo_id"],
      childColumns = ["repo_id"],
      onDelete = ForeignKey.RESTRICT,
    ),
  ],
  indices = [Index(value = ["last_checked_at"], name = "idx_repo_update_state_last_checked_at")],
)
data class RepoUpdateStateEntity(
  @PrimaryKey @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "latest_sha") val latestSha: String? = null,
  @ColumnInfo(name = "latest_commit_at") val latestCommitAt: Long? = null,
  @ColumnInfo(name = "last_seen_sha") val lastSeenSha: String? = null,
  @ColumnInfo(name = "latest_readme_sha") val latestReadmeSha: String? = null,
  @ColumnInfo(name = "last_seen_readme_sha") val lastSeenReadmeSha: String? = null,
  @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long? = null,
  @ColumnInfo(name = "last_error") val lastError: String? = null,
  @ColumnInfo(name = "created_at") val createdAt: Long,
  @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

// ---------------------------------------------------------------------------
// 查询投影（POJO）
// ---------------------------------------------------------------------------

/** 列表/详情通用卡片投影：仓库元数据 + 本地状态 + Star 状态 + 派生 has_update。 */
data class RepoCardRow(
  @Embedded val repo: RepoCacheEntity,
  @ColumnInfo(name = "saved") val saved: Boolean,
  @ColumnInfo(name = "hidden") val hidden: Boolean,
  @ColumnInfo(name = "starred") val starred: Boolean,
  @ColumnInfo(name = "star_pending_target") val starPendingTarget: Boolean?,
  @ColumnInfo(name = "star_sync_status") val starSyncStatus: String?,
  @ColumnInfo(name = "star_last_error") val starLastError: String?,
  @ColumnInfo(name = "has_update") val hasUpdate: Boolean,
  @ColumnInfo(name = "saved_at") val savedAt: Long?,
  @ColumnInfo(name = "hidden_at") val hiddenAt: Long?,
  @ColumnInfo(name = "star_last_synced_at") val starLastSyncedAt: Long?,
  @ColumnInfo(name = "position") val position: Int,
)

/** 收藏页 / Star 列表的更新徽标行（has_update 为派生表达式，不物化）。 */
data class UpdateCardRow(
  @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "full_name") val fullName: String,
  @ColumnInfo(name = "latest_sha") val latestSha: String?,
  @ColumnInfo(name = "latest_commit_at") val latestCommitAt: Long?,
  @ColumnInfo(name = "has_update") val hasUpdate: Boolean,
  @ColumnInfo(name = "last_error") val lastError: String?,
)

/** 浏览历史投影。 */
data class HistoryRow(
  @Embedded val repo: RepoCacheEntity,
  @ColumnInfo(name = "last_viewed_at") val lastViewedAt: Long,
  @ColumnInfo(name = "view_count") val viewCount: Int,
)

/** 更新检查选批投影（Q9.2）。 */
data class UpdateCheckRow(
  @ColumnInfo(name = "repo_id") val repoId: Long,
  @ColumnInfo(name = "full_name") val fullName: String,
  @ColumnInfo(name = "owner_login") val ownerLogin: String,
  @ColumnInfo(name = "repo_name") val repoName: String,
  @ColumnInfo(name = "default_branch") val defaultBranch: String,
  @ColumnInfo(name = "last_checked_at") val lastCheckedAt: Long?,
  @ColumnInfo(name = "last_error") val lastError: String?,
  @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** 缓存占用快照；`databaseBytes` 由上层的 CacheStats 自行补上（GitNoteDatabase.databaseFootprintBytes）。 */
data class CacheFootprint(
  val repoCount: Int,
  val readmeCount: Int,
  val aiResultCount: Int,
  val searchPageCount: Int,
  val readmeBytes: Long,
  val aiOutputBytes: Long,
  val repoTextBytes: Long,
)
