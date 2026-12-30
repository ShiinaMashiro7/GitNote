package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * 本地收藏 / 隐藏（`local_repo_state`），并在收藏状态变化时维护 `repo_update_state`：
 * - saved 由 0→1：同一事务 `INSERT OR IGNORE` 一条空基线更新状态行；
 * - saved 由 1→0：若该仓库不在 Star 列表则删除更新状态行；
 * - hidden 变化不影响更新追踪。
 *
 * 收藏/隐藏与 Star 完全独立；saved=1 即使 hidden=1 仍在收藏列表显示。
 * `saved`/`hidden` 与对应时间字段的一致性由数据库触发器兜底。
 */
@Dao
abstract class LocalStateDao {
  /** 收藏列表：saved=1，按 saved_at DESC；保留 hidden=1 的项。 */
  @Query(SAVED_REPOS_QUERY)
  abstract fun observeSavedRepos(): Flow<List<RepoCardRow>>

  @Query(SAVED_REPOS_QUERY)
  abstract suspend fun getSavedRepos(): List<RepoCardRow>

  /** 隐藏列表：hidden=1，按 hidden_at DESC；保留 saved=1 的项。 */
  @Query(HIDDEN_REPOS_QUERY)
  abstract fun observeHiddenRepos(): Flow<List<RepoCardRow>>

  @Query(HIDDEN_REPOS_QUERY)
  abstract suspend fun getHiddenRepos(): List<RepoCardRow>

  @Query("SELECT repo_id FROM local_repo_state WHERE hidden = 1")
  abstract suspend fun getHiddenRepoIds(): List<Long>

  @Query("SELECT repo_id FROM local_repo_state WHERE hidden = 1")
  abstract fun observeHiddenRepoIds(): Flow<List<Long>>

  @Query("SELECT * FROM local_repo_state WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun getLocalState(repoId: Long): LocalRepoStateEntity?

  @Query("SELECT * FROM local_repo_state WHERE repo_id = :repoId LIMIT 1")
  abstract fun observeLocalState(repoId: Long): Flow<LocalRepoStateEntity?>

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertLocalState(state: LocalRepoStateEntity)

  @Update
  abstract suspend fun updateLocalState(state: LocalRepoStateEntity): Int

  @Query("DELETE FROM local_repo_state WHERE repo_id = :repoId AND saved = 0 AND hidden = 0")
  abstract suspend fun deleteEmptyLocalState(repoId: Long): Int

  @Query("SELECT COUNT(*) FROM local_repo_state")
  abstract suspend fun countLocalStates(): Int

  /** 确保更新追踪行存在（首次插入空基线：created_at = updated_at = now，SHA 全 NULL）；已存在则不变。 */
  @Query(ENSURE_UPDATE_STATE_SQL)
  abstract suspend fun ensureUpdateStateRow(repoId: Long, now: Long)

  /** 不在收藏也不在 Star 列表时删除更新追踪行。 */
  @Query(DELETE_UPDATE_STATE_IF_UNTRACKED_SQL)
  abstract suspend fun deleteUpdateStateIfUntracked(repoId: Long): Int

  /**
   * 设置本地收藏状态并同步维护更新追踪。
   * - 已 saved=1 再次 setSaved(true)：保留原 saved_at（不重排收藏顺序），只刷新 updated_at；
   * - saved 变 1：saved_at = now，并确保 repo_update_state 行存在；
   * - saved 变 0：saved_at = NULL，若不在 Star 列表则删除更新状态行；
   * - hidden 列与 hidden_at 保持不变；两个标志都为 0 时删除该本地状态行。
   */
  @Transaction
  open suspend fun setSaved(repoId: Long, saved: Boolean, now: Long) {
    val existing = getLocalState(repoId)
    val savedAt = when {
      !saved -> null
      existing?.saved == true -> existing.savedAt
      else -> now
    }
    val updated = LocalRepoStateEntity(
      repoId = repoId,
      saved = saved,
      hidden = existing?.hidden ?: false,
      savedAt = savedAt,
      hiddenAt = existing?.hiddenAt,
      updatedAt = now,
    )
    if (existing == null) insertLocalState(updated) else updateLocalState(updated)
    if (saved) ensureUpdateStateRow(repoId, now) else deleteUpdateStateIfUntracked(repoId)
    if (!updated.saved && !updated.hidden) deleteEmptyLocalState(repoId)
  }

  /**
   * 设置本地隐藏状态；不改变 saved 列，也不创建/删除更新追踪行。
   * hidden 变 1：hidden_at = now；变 0：hidden_at = NULL；两个标志都为 0 时删除该本地状态行。
   */
  @Transaction
  open suspend fun setHidden(repoId: Long, hidden: Boolean, now: Long) {
    val existing = getLocalState(repoId)
    val updated = LocalRepoStateEntity(
      repoId = repoId,
      saved = existing?.saved ?: false,
      hidden = hidden,
      savedAt = existing?.savedAt,
      hiddenAt = when {
        !hidden -> null
        existing?.hidden == true -> existing.hiddenAt
        else -> now
      },
      updatedAt = now,
    )
    if (existing == null) insertLocalState(updated) else updateLocalState(updated)
    if (!updated.saved && !updated.hidden) deleteEmptyLocalState(repoId)
  }
}
