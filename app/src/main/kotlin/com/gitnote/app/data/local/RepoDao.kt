package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/** 仓库元数据缓存（`repo_cache`）读写与卡片/作者仓库聚合查询。 */
@Dao
abstract class RepoDao {
  @Query("SELECT * FROM repo_cache WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun getRepo(repoId: Long): RepoCacheEntity?

  /** 大小写不敏感按 `owner/repo` 查找（列 collation 为 NOCASE）。 */
  @Query("SELECT * FROM repo_cache WHERE full_name = :fullName COLLATE NOCASE LIMIT 1")
  abstract suspend fun getRepoByFullName(fullName: String): RepoCacheEntity?

  @Query("SELECT repo_id FROM repo_cache ORDER BY repo_id ASC")
  abstract suspend fun getAllRepoIds(): List<Long>

  @Query("SELECT * FROM repo_cache ORDER BY repo_id ASC")
  abstract suspend fun getAllRepos(): List<RepoCacheEntity>

  @Query("SELECT * FROM repo_cache WHERE repo_id = :repoId LIMIT 1")
  abstract fun observeRepo(repoId: Long): Flow<RepoCacheEntity?>

  /** 单仓库元数据 + 本地状态 + Star 状态 + 派生 has_update（供详情页）。 */
  @Query(SINGLE_CARD_QUERY)
  abstract fun observeRepoCard(repoId: Long): Flow<RepoCardRow?>

  @Query(SINGLE_CARD_QUERY)
  abstract suspend fun getRepoCard(repoId: Long): RepoCardRow?

  /**
   * 作者仓库列表（按 repo_cache.owner_login NOCASE 过滤）。
   * [sort] 传 `AuthorRepoSort.apiValue`：`updated` 按 pushed_at DESC，其余按 stargazers_count DESC。
   */
  @Query(AUTHOR_REPOS_QUERY)
  abstract fun observeAuthorRepos(login: String, sort: String): Flow<List<RepoCardRow>>

  @Query(AUTHOR_REPOS_QUERY)
  abstract suspend fun getAuthorRepos(login: String, sort: String): List<RepoCardRow>

  @Query("SELECT * FROM repo_cache WHERE trim(owner_login) = trim(:login) COLLATE NOCASE ORDER BY full_name COLLATE NOCASE ASC")
  abstract suspend fun getReposByOwner(login: String): List<RepoCacheEntity>

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertRepo(repo: RepoCacheEntity)

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertRepos(repos: List<RepoCacheEntity>)

  @Update
  abstract suspend fun updateRepo(repo: RepoCacheEntity): Int

  @Query("UPDATE repo_cache SET fetched_at = :fetchedAt, etag = :etag WHERE repo_id = :repoId")
  abstract suspend fun updateRepoFetchMeta(repoId: Long, fetchedAt: Long, etag: String?): Int

  @Query("DELETE FROM repo_cache WHERE repo_id = :repoId")
  abstract suspend fun deleteRepo(repoId: Long): Int

  @Query("SELECT COUNT(*) FROM repo_cache")
  abstract suspend fun countRepos(): Int

  /**
   * README 预加载候选：未隐藏，且 README 缺失、超过 24 小时或仓库在 README 抓取后有新推送。
   * 排序优先级：本地收藏 > 最近看过 > Star 数降序；由仓库层再按会话内的“无 README”集合过滤并截取小批。
   */
  @Query(
    "SELECT r.* FROM repo_cache r " +
      "LEFT JOIN readme_cache rm ON rm.repo_id = r.repo_id " +
      "LEFT JOIN local_repo_state l ON l.repo_id = r.repo_id " +
      "LEFT JOIN repo_history h ON h.repo_id = r.repo_id " +
      "WHERE COALESCE(l.hidden, 0) = 0 AND (" +
      "rm.repo_id IS NULL OR rm.fetched_at < :staleBefore OR " +
      "(r.pushed_at IS NOT NULL AND r.pushed_at > rm.fetched_at)) " +
      "ORDER BY CASE WHEN COALESCE(l.saved, 0) = 1 THEN 0 ELSE 1 END, " +
      "CASE WHEN h.repo_id IS NOT NULL THEN 0 ELSE 1 END, " +
      "r.stargazers_count DESC, r.repo_id ASC LIMIT :limit",
  )
  abstract suspend fun getReadmePreloadCandidates(staleBefore: Long, limit: Int): List<RepoCacheEntity>

  /**
   * 按 repo_id upsert（先查后 INSERT/UPDATE，不使用 REPLACE，避免触发 README/AI 缓存级联删除）。
   * 若新仓库的 full_name 与另一 repo_id 仅大小写不同，插入会因 NOCASE 唯一约束失败。
   */
  @Transaction
  open suspend fun upsertRepo(repo: RepoCacheEntity) {
    if (getRepo(repo.repoId) == null) insertRepo(repo) else updateRepo(repo)
  }

  /** 批量 upsert，供搜索/作者页写回与网络刷新使用（单事务）。 */
  @Transaction
  open suspend fun upsertRepos(repos: List<RepoCacheEntity>) {
    for (repo in repos) {
      if (getRepo(repo.repoId) == null) insertRepo(repo) else updateRepo(repo)
    }
  }
}
