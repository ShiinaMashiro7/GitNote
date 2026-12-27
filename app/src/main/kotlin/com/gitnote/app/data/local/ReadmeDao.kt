package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

/**
 * README 当前版本缓存（`readme_cache`）。
 *
 * 换 SHA 协议（DESIGN 6.2）：不要直接 UPDATE `content_sha`；在同一事务里删除旧行
 * （组合外键级联清掉旧 README 类 AI 结果），再插入新行。[saveReadme] 已封装该逻辑：
 * 同 SHA 只更新文本/时间且保留 AI 缓存；不同 SHA 删除旧行后插入。
 */
@Dao
abstract class ReadmeDao {
  @Query("SELECT * FROM readme_cache WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun getReadme(repoId: Long): ReadmeCacheEntity?

  @Query("SELECT * FROM readme_cache WHERE repo_id = :repoId LIMIT 1")
  abstract fun observeReadme(repoId: Long): Flow<ReadmeCacheEntity?>

  @Query("SELECT content_sha FROM readme_cache WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun getReadmeSha(repoId: Long): String?

  @Query("UPDATE readme_cache SET last_used_at = :now WHERE repo_id = :repoId")
  abstract suspend fun touchReadme(repoId: Long, now: Long): Int

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertReadme(readme: ReadmeCacheEntity)

  /** 同 SHA 刷新：更新内容与时间；last_used_at 由调用方取旧值/新值的最大值传入。 */
  @Query(
    "UPDATE readme_cache SET branch = :branch, readme_path = :readmePath, markdown_text = :markdownText," +
      " content_bytes = :contentBytes, is_truncated = :isTruncated, fetched_at = :fetchedAt," +
      " last_used_at = :lastUsedAt WHERE repo_id = :repoId AND content_sha = :contentSha",
  )
  abstract suspend fun updateReadmeSameSha(
    repoId: Long,
    contentSha: String,
    branch: String,
    readmePath: String,
    markdownText: String,
    contentBytes: Int,
    isTruncated: Boolean,
    fetchedAt: Long,
    lastUsedAt: Long,
  ): Int

  @Query("DELETE FROM readme_cache WHERE repo_id = :repoId AND content_sha <> :contentSha")
  abstract suspend fun deleteReadmeWithDifferentSha(repoId: Long, contentSha: String): Int

  /** 删除仓库 README（级联删除其 README 类 AI 缓存；meta_translation 保留）。 */
  @Query("DELETE FROM readme_cache WHERE repo_id = :repoId")
  abstract suspend fun deleteReadme(repoId: Long): Int

  @Query("SELECT COUNT(*) FROM readme_cache")
  abstract suspend fun countReadmes(): Int

  /**
   * 原子保存当前 README。
   * - 无旧行：插入；
   * - 同 content_sha：更新正文与 fetched_at，last_used_at = max(旧值, 新值, 新 fetched_at)，保证不早于 fetched_at；
   * - 不同 content_sha：DELETE 旧行（级联旧 AI 缓存）后插入新行。
   */
  @Transaction
  open suspend fun saveReadme(readme: ReadmeCacheEntity) {
    val existing = getReadme(readme.repoId)
    when {
      existing == null -> insertReadme(readme)
      existing.contentSha == readme.contentSha -> updateReadmeSameSha(
        repoId = readme.repoId,
        contentSha = readme.contentSha,
        branch = readme.branch,
        readmePath = readme.readmePath,
        markdownText = readme.markdownText,
        contentBytes = readme.contentBytes,
        isTruncated = readme.isTruncated,
        fetchedAt = readme.fetchedAt,
        lastUsedAt = maxOf(existing.lastUsedAt, readme.lastUsedAt, readme.fetchedAt),
      )
      else -> {
        deleteReadme(readme.repoId)
        insertReadme(readme)
      }
    }
  }
}
