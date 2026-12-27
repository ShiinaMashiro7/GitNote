package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.gitnote.app.core.common.TextUtils
import kotlinx.coroutines.flow.Flow

/**
 * GitHub Star 状态机（`star_state`）。`is_starred` 只在服务端确认后变化；
 * 失败只保留 `pending_target` 供用户重试，不把已确认值改成假值。
 *
 * 标准流程：
 * 1. 同步/对账：`confirmStarStatus(repoId, isStarred, now)`（pending 行不覆盖）；
 * 2. 用户点击：`beginStarChange(repoId, target, now)` 返回 true 才发起写请求；
 * 3. 成功：`markStarSucceeded`；失败：`markStarFailed`；
 * 4. 重试：`retryStar` → 再发请求；取消重试：`cancelStarRetry`；
 * 5. 进程重启：`markPendingInterrupted` 把遗留 pending 置为 failed('interrupted')。
 *
 * 与更新追踪同事务：Star 确认成功为 1 时确保 `repo_update_state` 行存在；
 * 确认成功为 0 时若不在本地收藏则删除该行。本地收藏/隐藏永不受 Star 操作影响。
 */
@Dao
abstract class StarDao {
  @Query("SELECT * FROM star_state WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun getStar(repoId: Long): StarStateEntity?

  @Query("SELECT * FROM star_state WHERE repo_id = :repoId LIMIT 1")
  abstract fun observeStar(repoId: Long): Flow<StarStateEntity?>

  /** Star 列表：is_starred=1，按 last_synced_at DESC，含 saved/has_update。 */
  @Query(STAR_REPOS_QUERY)
  abstract fun observeStarRepos(): Flow<List<RepoCardRow>>

  @Query(STAR_REPOS_QUERY)
  abstract suspend fun getStarRepos(): List<RepoCardRow>

  /** 待对账/待重试的行：pending 与 failed，最近更新在前。 */
  @Query("SELECT * FROM star_state WHERE sync_status IN ('pending', 'failed') ORDER BY updated_at DESC")
  abstract suspend fun getUnsettled(): List<StarStateEntity>

  /** 已确认 Star 的行（is_starred=1），按 last_synced_at DESC。 */
  @Query("SELECT * FROM star_state WHERE is_starred = 1 ORDER BY last_synced_at DESC")
  abstract suspend fun getConfirmedStars(): List<StarStateEntity>

  @Query("SELECT repo_id FROM star_state WHERE is_starred = 1 ORDER BY repo_id ASC")
  abstract suspend fun getConfirmedStarRepoIds(): List<Long>

  @Query("SELECT * FROM star_state ORDER BY repo_id ASC")
  abstract suspend fun getAll(): List<StarStateEntity>

  @Query("SELECT COUNT(*) FROM star_state")
  abstract suspend fun count(): Int

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insert(state: StarStateEntity)

  @Update
  abstract suspend fun update(state: StarStateEntity): Int

  @Query(
    "UPDATE star_state SET is_starred = :isStarred, pending_target = NULL, sync_status = 'synced'," +
      " last_synced_at = :now, last_error = NULL, updated_at = :now" +
      " WHERE repo_id = :repoId AND sync_status <> 'pending'",
  )
  abstract suspend fun updateConfirmedStatus(repoId: Long, isStarred: Boolean, now: Long): Int

  @Query(
    "UPDATE star_state SET pending_target = :target, sync_status = 'pending', last_attempt_at = :now," +
      " last_error = NULL, updated_at = :now WHERE repo_id = :repoId AND sync_status <> 'pending'",
  )
  abstract suspend fun updatePendingTarget(repoId: Long, target: Boolean, now: Long): Int

  @Query(
    "UPDATE star_state SET is_starred = pending_target, pending_target = NULL, sync_status = 'synced'," +
      " last_synced_at = :now, last_error = NULL, updated_at = :now" +
      " WHERE repo_id = :repoId AND sync_status = 'pending'",
  )
  abstract suspend fun updateSucceeded(repoId: Long, now: Long): Int

  @Query(
    "UPDATE star_state SET sync_status = 'failed', last_error = :shortError, last_attempt_at = :now," +
      " updated_at = :now WHERE repo_id = :repoId AND sync_status = 'pending'",
  )
  abstract suspend fun updateFailed(repoId: Long, shortError: String, now: Long): Int

  @Query(
    "UPDATE star_state SET sync_status = 'pending', last_attempt_at = :now, last_error = NULL," +
      " updated_at = :now WHERE repo_id = :repoId AND sync_status = 'failed'",
  )
  abstract suspend fun updateRetry(repoId: Long, now: Long): Int

  @Query(
    "UPDATE star_state SET pending_target = NULL, sync_status = 'synced', last_error = NULL," +
      " updated_at = :now WHERE repo_id = :repoId AND sync_status = 'failed'",
  )
  abstract suspend fun updateCancelRetry(repoId: Long, now: Long): Int

  @Query(
    "UPDATE star_state SET is_starred = 0, pending_target = NULL, sync_status = 'synced'," +
      " last_synced_at = :now, last_error = NULL, updated_at = :now" +
      " WHERE repo_id = :repoId AND is_starred = 1 AND sync_status <> 'pending'",
  )
  abstract suspend fun updateRemovedFromStarred(repoId: Long, now: Long): Int

  /** 进程被杀/重启：所有遗留 pending 置 failed('interrupted')，不自动重放写请求；返回影响行数。 */
  @Query(
    "UPDATE star_state SET sync_status = 'failed', last_error = 'interrupted', updated_at = :now" +
      " WHERE sync_status = 'pending'",
  )
  abstract suspend fun markPendingInterrupted(now: Long): Int

  @Query(ENSURE_UPDATE_STATE_SQL)
  abstract suspend fun ensureUpdateStateRow(repoId: Long, now: Long)

  @Query(DELETE_UPDATE_STATE_IF_UNTRACKED_SQL)
  abstract suspend fun deleteUpdateStateIfUntracked(repoId: Long): Int

  /**
   * 服务端确认 Star 状态（GET 对账 / 完整 Star 列表同步，Q8.1、Q9.7）。
   * - 无行：插入 synced 行（last_synced_at = updated_at = now）；
   * - 已有行且 sync_status = pending：不覆盖（留给在途写请求收尾），返回 false；
   * - 已有 synced/failed 行：更新 is_starred 为确认值、清 pending_target/error；
   * - is_starred=true：同事务确保 repo_update_state 行存在；false：不在收藏则删除该行。
   * 返回是否实际写入。
   */
  @Transaction
  open suspend fun confirmStarStatus(repoId: Long, isStarred: Boolean, now: Long): Boolean {
    val existing = getStar(repoId)
    if (existing == null) {
      insert(
        StarStateEntity(
          repoId = repoId,
          isStarred = isStarred,
          pendingTarget = null,
          syncStatus = StarSync.SYNCED,
          lastSyncedAt = now,
          lastAttemptAt = null,
          lastError = null,
          updatedAt = now,
        ),
      )
    } else if (existing.syncStatus == StarSync.PENDING) {
      return false
    } else if (updateConfirmedStatus(repoId, isStarred, now) == 0) {
      return false
    }
    if (isStarred) ensureUpdateStateRow(repoId, now) else deleteUpdateStateIfUntracked(repoId)
    return true
  }

  /**
   * 用户请求把已确认 Star 状态改为 [target]（目标必须与当前确认值相反）。
   * - 无行 / 正在 pending：返回 false（无行时应先 GET 对账再操作）；
   * - target 与当前确认值相同：视为取消 failed 重试（置回 synced），返回 false，不发请求；
   * - 否则置 pending、pending_target=target、last_attempt_at=now、last_error=NULL，返回 true 表示应发写请求。
   */
  @Transaction
  open suspend fun beginStarChange(repoId: Long, target: Boolean, now: Long): Boolean {
    val existing = getStar(repoId) ?: return false
    if (existing.syncStatus == StarSync.PENDING) return false
    if (target == existing.isStarred) {
      if (existing.syncStatus == StarSync.FAILED) updateCancelRetry(repoId, now)
      return false
    }
    return updatePendingTarget(repoId, target, now) > 0
  }

  /**
   * 写请求成功（204 或对账确认已到目标）：仅 pending 行生效。
   * is_starred ← pending_target，清空 pending_target/error，sync_status=synced，last_synced_at=now。
   * 新确认状态为 1 时确保更新追踪行存在；为 0 时不在本地收藏则删除更新追踪行。
   */
  @Transaction
  open suspend fun markStarSucceeded(repoId: Long, now: Long): Boolean {
    val existing = getStar(repoId) ?: return false
    if (existing.syncStatus != StarSync.PENDING) return false
    val target = existing.pendingTarget ?: return false
    if (updateSucceeded(repoId, now) == 0) return false
    if (target) ensureUpdateStateRow(repoId, now) else deleteUpdateStateIfUntracked(repoId)
    return true
  }

  /** 写请求失败：仅 pending 行生效；保留 is_starred 与 pending_target，记录短错误。 */
  open suspend fun markStarFailed(repoId: Long, shortError: String, now: Long): Boolean =
    updateFailed(repoId, TextUtils.shortError(shortError), now) > 0

  /** 重试 failed 目标：failed → pending；沿用 pending_target。返回是否进入 pending。 */
  open suspend fun retryStar(repoId: Long, now: Long): Boolean = updateRetry(repoId, now) > 0

  /** 取消 failed 重试：回到 synced 确认状态（pending_target = NULL，last_error = NULL）。 */
  open suspend fun cancelStarRetry(repoId: Long, now: Long): Boolean = updateCancelRetry(repoId, now) > 0

  /**
   * 完整 Star 列表重同步对账（Q9.7）：此前 is_starred=1 但不在 [keepRepoIds] 中的行，
   * 若没有在途 pending 写请求，则置 is_starred=0/synced，并在不在本地收藏时清理更新追踪行。
   * 只有完整分页成功后才能调用。返回被取消 Star 的仓库数。
   */
  @Transaction
  open suspend fun reconcileStarredSet(keepRepoIds: Set<Long>, now: Long): Int {
    var removed = 0
    for (row in getConfirmedStars()) {
      if (row.repoId in keepRepoIds) continue
      if (row.syncStatus == StarSync.PENDING) continue
      if (updateRemovedFromStarred(row.repoId, now) > 0) {
        deleteUpdateStateIfUntracked(row.repoId)
        removed++
      }
    }
    return removed
  }

  /**
   * 单个仓库从 Star 列表移除（完整重同步对账返回后调用）：仅 is_starred=1 且非 pending 时取消确认；
   * 随后若不在本地收藏则删除更新追踪行。返回是否改动。
   */
  @Transaction
  open suspend fun removeStarredConfirmation(repoId: Long, now: Long): Boolean {
    val existing = getStar(repoId) ?: return false
    if (!existing.isStarred || existing.syncStatus == StarSync.PENDING) return false
    if (updateRemovedFromStarred(repoId, now) == 0) return false
    deleteUpdateStateIfUntracked(repoId)
    return true
  }
}
