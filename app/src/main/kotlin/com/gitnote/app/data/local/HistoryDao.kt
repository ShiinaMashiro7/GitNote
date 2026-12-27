package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * 浏览历史（`repo_history`）：每个仓库一行；首次记录插入，之后只更新 last_viewed_at 与 view_count+1。
 * “记录浏览历史”隐私开关在 DataStore，由上层在调用 [recordView] 前判断；关闭后不写入也不自动删除旧历史。
 */
@Dao
abstract class HistoryDao {
  @Query(HISTORY_QUERY)
  abstract fun observeHistory(limit: Int = StorageDefaults.HISTORY_LIMIT): Flow<List<HistoryRow>>

  @Query(HISTORY_QUERY)
  abstract suspend fun getHistory(limit: Int = StorageDefaults.HISTORY_LIMIT): List<HistoryRow>

  @Query("SELECT * FROM repo_history WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun getHistoryRow(repoId: Long): RepoHistoryEntity?

  @Query("UPDATE repo_history SET last_viewed_at = :now, view_count = view_count + 1 WHERE repo_id = :repoId")
  abstract suspend fun updateExistingView(repoId: Long, now: Long): Int

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertHistory(row: RepoHistoryEntity)

  /** 只保留最近 [limit] 个仓库（按 last_viewed_at DESC，repo_id DESC 兜底），返回删除行数。 */
  @Query(
    "DELETE FROM repo_history WHERE repo_id NOT IN (" +
      "SELECT repo_id FROM repo_history ORDER BY last_viewed_at DESC, repo_id DESC LIMIT :limit)",
  )
  abstract suspend fun trimToLimit(limit: Int): Int

  @Query("DELETE FROM repo_history WHERE repo_id = :repoId")
  abstract suspend fun removeHistory(repoId: Long): Int

  @Query("DELETE FROM repo_history")
  abstract suspend fun clearHistory(): Int

  @Query("SELECT COUNT(*) FROM repo_history")
  abstract suspend fun count(): Int

  /**
   * 记录一次打开：已有行则 last_viewed_at=now、view_count+1（first_viewed_at 不变）；
   * 否则插入 first_viewed_at=last_viewed_at=now、view_count=1；最后裁剪到最近 [limit] 条（默认 200）。
   */
  @Transaction
  open suspend fun recordView(repoId: Long, now: Long, limit: Int = StorageDefaults.HISTORY_LIMIT) {
    val updated = updateExistingView(repoId, now)
    if (updated == 0) {
      insertHistory(
        RepoHistoryEntity(repoId = repoId, firstViewedAt = now, lastViewedAt = now, viewCount = 1),
      )
    }
    if (limit > 0) trimToLimit(limit)
  }
}
