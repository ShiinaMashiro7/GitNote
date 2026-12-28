package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import com.gitnote.app.core.common.TextUtils
import kotlinx.coroutines.flow.Flow

/**
 * 更新检测状态（`repo_update_state`，本地收藏与 Star 列表共用）。
 * 生命周期（DESIGN 3.11）：
 * - 首次成功检查：写 latest_*、last_checked_at=now，同时把 seen 设为 latest（基线不标新）；
 * - 之后成功检查：只写 latest_* 与 last_checked_at，不改 seen；
 * - 失败：只写 last_error 与 updated_at；
 * - 打开详情：把 latest 复制到 seen；
 * - 取消收藏/Star 且不在任一列表：删除行。
 * has_update 始终为查询时派生表达式，不物化。
 */
@Dao
abstract class RepoUpdateStateDao {
  @Query("SELECT * FROM repo_update_state WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun getUpdateState(repoId: Long): RepoUpdateStateEntity?

  @Query("SELECT * FROM repo_update_state WHERE repo_id = :repoId LIMIT 1")
  abstract fun observeUpdateState(repoId: Long): Flow<RepoUpdateStateEntity?>

  /**
   * 加入追踪：不存在才插入空基线行（created_at = updated_at = now）；已存在则保持原行不变。
   * 返回 Unit（不使用 last_insert_rowid，`INSERT OR IGNORE` 被忽略时该值不可靠）。
   */
  @Query(ENSURE_UPDATE_STATE_SQL)
  abstract suspend fun ensureTracked(repoId: Long, now: Long)

  /**
   * 检查成功（Q9.3）：写 latest_sha / latest_commit_at / latest_readme_sha 与 last_checked_at=now，
   * 仅当原 last_checked_at 为 NULL（首次成功）时把 seen 设为 same as latest。
   * latestSha/latestCommitAt 必须成对（都 NULL 或都非 NULL）；latestReadmeSha 可为 NULL（无 README）。
   */
  @Query(
    "UPDATE repo_update_state SET latest_sha = :latestSha, latest_commit_at = :latestCommitAt," +
      " latest_readme_sha = :latestReadmeSha," +
      " last_seen_sha = CASE WHEN last_checked_at IS NULL THEN :latestSha ELSE last_seen_sha END," +
      " last_seen_readme_sha = CASE WHEN last_checked_at IS NULL THEN :latestReadmeSha ELSE last_seen_readme_sha END," +
      " last_checked_at = :now, last_error = NULL, updated_at = :now WHERE repo_id = :repoId",
  )
  abstract suspend fun applySuccessfulCheck(
    repoId: Long,
    latestSha: String?,
    latestCommitAt: Long?,
    latestReadmeSha: String?,
    now: Long,
  ): Int

  /** 检查失败（Q9.4）：只写短错误与 updated_at，不改 latest/seen/last_checked。 */
  @Query("UPDATE repo_update_state SET last_error = :shortError, updated_at = :now WHERE repo_id = :repoId")
  abstract suspend fun markCheckFailedRaw(repoId: Long, shortError: String, now: Long): Int

  /** 失败入口：错误摘要先压缩为单行并截断到 500 字符。 */
  open suspend fun markCheckFailed(repoId: Long, shortError: String, now: Long): Int =
    markCheckFailedRaw(repoId, TextUtils.shortError(shortError), now)

  /** 打开详情标记已读（Q9.5）：仅在已有成功检查时把 latest 复制到 seen。 */
  @Query(
    "UPDATE repo_update_state SET last_seen_sha = latest_sha, last_seen_readme_sha = latest_readme_sha," +
      " updated_at = :now WHERE repo_id = :repoId AND last_checked_at IS NOT NULL",
  )
  abstract suspend fun markSeen(repoId: Long, now: Long): Int

  /** 不在 saved=1 或 is_starred=1 任一列表时删除该仓库的更新状态行（Q9.6）。 */
  @Query(DELETE_UPDATE_STATE_IF_UNTRACKED_SQL)
  abstract suspend fun deleteIfUntracked(repoId: Long): Int

  /**
   * 选批检查（Q9.2）：从未成功过或已过期（last_checked_at < staleBefore），
   * 且没有错误或已过失败冷却（updated_at < retryBefore）；优先从未检查过的行。
   */
  @Query(
    "SELECT u.repo_id AS repo_id, r.full_name AS full_name, r.owner_login AS owner_login," +
      " r.repo_name AS repo_name, r.default_branch AS default_branch," +
      " u.last_checked_at AS last_checked_at, u.last_error AS last_error, u.updated_at AS updated_at" +
      " FROM repo_update_state u JOIN repo_cache r ON r.repo_id = u.repo_id" +
      " WHERE (u.last_checked_at IS NULL OR u.last_checked_at < :staleBefore)" +
      " AND (u.last_error IS NULL OR u.updated_at < :retryBefore)" +
      " ORDER BY (u.last_checked_at IS NOT NULL), u.last_checked_at ASC, u.repo_id ASC LIMIT :limit",
  )
  abstract suspend fun getReposToCheck(staleBefore: Long, retryBefore: Long, limit: Int): List<UpdateCheckRow>

  /** 收藏页更新徽标：saved=1，派生 has_update。 */
  @Query(SAVED_UPDATES_QUERY)
  abstract fun observeSavedUpdates(): Flow<List<UpdateCardRow>>

  @Query(SAVED_UPDATES_QUERY)
  abstract suspend fun getSavedUpdates(): List<UpdateCardRow>

  /** Star 列表更新徽标：is_starred=1，派生 has_update。 */
  @Query(STAR_UPDATES_QUERY)
  abstract fun observeStarUpdates(): Flow<List<UpdateCardRow>>

  @Query(STAR_UPDATES_QUERY)
  abstract suspend fun getStarUpdates(): List<UpdateCardRow>

  /** 底部“收藏”角标：收藏 ∪ Star 中有更新的仓库数（去重；已读后减去，新更新后加回）。 */
  @Query(LIBRARY_UPDATE_COUNT_QUERY)
  abstract fun observeLibraryUpdateCount(): Flow<Int>

  /** 当前被追踪的 repo_id（应等于 saved=1 ∪ is_starred=1，供一致性检查/清理）。 */
  @Query("SELECT repo_id FROM repo_update_state ORDER BY repo_id ASC")
  abstract suspend fun getTrackedRepoIds(): List<Long>

  @Query("SELECT COUNT(*) FROM repo_update_state")
  abstract suspend fun countTracked(): Int

  /** 排查/测试用：批量读取全部更新状态行。 */
  @Query("SELECT * FROM repo_update_state ORDER BY repo_id ASC")
  abstract suspend fun getAll(): List<RepoUpdateStateEntity>

  /** 把指定 repo 的更新行重置为空基线（不常用；清除个人数据请用 MaintenanceDao）。 */
  @Query("DELETE FROM repo_update_state WHERE repo_id = :repoId")
  abstract suspend fun delete(repoId: Long): Int
}
