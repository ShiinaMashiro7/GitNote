package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

/**
 * AI 总结/翻译缓存（`ai_result_cache`）。只缓存完整成功且非空的输出；
 * 命中时更新 last_used_at（[findAndTouch] 在一次事务里完成查找 + touch）。
 */
@Dao
abstract class AiCacheDao {
  @Query("SELECT * FROM ai_result_cache WHERE cache_key = :cacheKey LIMIT 1")
  abstract suspend fun find(cacheKey: String): AiResultCacheEntity?

  @Query("SELECT output_text FROM ai_result_cache WHERE cache_key = :cacheKey LIMIT 1")
  abstract suspend fun findOutput(cacheKey: String): String?

  /**
   * 当前目标语言下、某仓库某任务最新生成的一份结果；用于 AI 速览页本地优先展示。
   * 不依赖 README 是否已在本地（实际行仍受 README 外键约束），也不发起网络请求。
   */
  @Query(
    "SELECT * FROM ai_result_cache WHERE repo_id = :repoId AND task_kind = :taskKind" +
      " AND target_lang = :targetLang ORDER BY created_at DESC, last_used_at DESC LIMIT 1",
  )
  abstract suspend fun findLatestForRepoTaskAndLanguage(
    repoId: Long,
    taskKind: String,
    targetLang: String,
  ): AiResultCacheEntity?

  @Query("UPDATE ai_result_cache SET last_used_at = :now WHERE cache_key = :cacheKey")
  abstract suspend fun touch(cacheKey: String, now: Long): Int

  /** 完整成功输出写库；同 key 重写为 REPLACE（该表无子表引用，安全）。 */
  @Insert(onConflict = OnConflictStrategy.REPLACE)
  abstract suspend fun insert(result: AiResultCacheEntity)

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  abstract suspend fun insertAll(results: List<AiResultCacheEntity>)

  @Query("DELETE FROM ai_result_cache WHERE cache_key = :cacheKey")
  abstract suspend fun delete(cacheKey: String): Int

  @Query("DELETE FROM ai_result_cache WHERE repo_id = :repoId")
  abstract suspend fun deleteForRepo(repoId: Long): Int

  @Query("DELETE FROM ai_result_cache WHERE repo_id = :repoId AND task_kind = :taskKind")
  abstract suspend fun deleteForRepoTask(repoId: Long, taskKind: String): Int

  @Query("DELETE FROM ai_result_cache")
  abstract suspend fun deleteAll(): Int

  @Query("SELECT COUNT(*) FROM ai_result_cache")
  abstract suspend fun count(): Int

  /**
   * 查找缓存并 touch；返回命中的完整行（未命中返回 null）。
   * [now] 小于旧 last_used_at 时不回写，避免破坏 `last_used_at >= created_at`。
   */
  @Transaction
  open suspend fun findAndTouch(cacheKey: String, now: Long): AiResultCacheEntity? {
    val row = find(cacheKey) ?: return null
    return if (now > row.lastUsedAt && touch(cacheKey, now) > 0) row.copy(lastUsedAt = now) else row
  }
}
