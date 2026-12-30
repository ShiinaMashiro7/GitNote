package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction

/**
 * 缓存清理、个人数据清除、容量统计与 LRU 裁剪。
 * - [clearCaches]（DESIGN 4.2）：清全部缓存表 + 未被用户数据/搜索页引用的 repo_cache；不删用户数据。
 * - [clearPersonalData]（DESIGN 4.3 / Q12）：清全部用户表与缓存表；DataStore/Keystore/Coil 由上层同时清理。
 * - [logoutCleanup]（Q11）：删 github_account 与 star_state，仅保留本地收藏（saved=1）对应的更新状态。
 */
@Dao
abstract class MaintenanceDao {
  // ---- 基础删除语句 ----

  @Query("DELETE FROM search_page_item")
  abstract suspend fun deleteAllSearchItems(): Int

  @Query("DELETE FROM search_page_cache")
  abstract suspend fun deleteAllSearchPages(): Int

  @Query("DELETE FROM ai_result_cache")
  abstract suspend fun deleteAllAiResults(): Int

  @Query("DELETE FROM readme_cache")
  abstract suspend fun deleteAllReadmes(): Int

  @Query(ORPHAN_REPO_DELETE_SQL)
  abstract suspend fun deleteOrphanRepos(): Int

  @Query("DELETE FROM local_repo_state")
  abstract suspend fun deleteAllLocalStates(): Int

  @Query("DELETE FROM repo_note")
  abstract suspend fun deleteAllNotes(): Int

  @Query("DELETE FROM repo_history")
  abstract suspend fun deleteAllHistory(): Int

  @Query("DELETE FROM star_state")
  abstract suspend fun deleteAllStarStates(): Int

  @Query("DELETE FROM repo_update_state")
  abstract suspend fun deleteAllUpdateStates(): Int

  @Query("DELETE FROM github_account")
  abstract suspend fun deleteAllAccounts(): Int

  @Query(DELETE_UNTRACKED_UPDATE_STATES_ON_LOGOUT_SQL)
  abstract suspend fun deleteUpdateStatesNotSaved(): Int

  /** 删除已过 TTL 的搜索页（级联其 items；在线刷新前的可选清理）。 */
  @Query("DELETE FROM search_page_cache WHERE expires_at < :now")
  abstract suspend fun deleteExpiredSearchPages(now: Long): Int

  // ---- 生命周期事务 ----

  /**
   * 清理缓存（4.2）：按顺序删除 search_page_item → search_page_cache → ai_result_cache → readme_cache
   * → 未被任一用户表/搜索页引用的 repo_cache。用户数据与更新的 repo_cache 锚点保留。
   */
  @Transaction
  open suspend fun clearCaches() {
    deleteAllSearchItems()
    deleteAllSearchPages()
    deleteAllAiResults()
    deleteAllReadmes()
    deleteOrphanRepos()
  }

  /**
   * 清除个人数据（Q12）：删除全部用户表，再清全部缓存表。
   * 注意：DataStore 设置、Keystore 凭证、Coil 缓存不在此方法内，由上层同时清理。
   */
  @Transaction
  open suspend fun clearPersonalData() {
    deleteAllLocalStates()
    deleteAllNotes()
    deleteAllHistory()
    deleteAllStarStates()
    deleteAllUpdateStates()
    deleteAllAccounts()
    deleteAllSearchItems()
    deleteAllSearchPages()
    deleteAllAiResults()
    deleteAllReadmes()
    deleteOrphanRepos()
  }

  /**
   * 登出 GitHub（Q11）：删 star_state → 删没有本地 saved=1 的 repo_update_state → 删 github_account。
   * 本地收藏/隐藏、备注、历史全部保留；仅本地收藏的仓库保留更新状态与基线。
   */
  @Transaction
  open suspend fun logoutCleanup() {
    deleteAllStarStates()
    deleteUpdateStatesNotSaved()
    deleteAllAccounts()
  }

  // ---- 占用统计 ----

  @Query("SELECT COUNT(*) FROM repo_cache")
  abstract suspend fun countRepos(): Int

  @Query("SELECT COUNT(*) FROM readme_cache")
  abstract suspend fun countReadmes(): Int

  @Query("SELECT COUNT(*) FROM ai_result_cache")
  abstract suspend fun countAiResults(): Int

  @Query("SELECT COUNT(*) FROM search_page_cache")
  abstract suspend fun countSearchPages(): Int

  @Query("SELECT COALESCE(SUM(content_bytes), 0) FROM readme_cache")
  abstract suspend fun readmeBytes(): Long

  @Query("SELECT COALESCE(SUM(length(CAST(output_text AS BLOB))), 0) FROM ai_result_cache")
  abstract suspend fun aiOutputBytes(): Long

  @Query(
    "SELECT COALESCE(SUM(length(CAST(full_name AS BLOB)) + length(CAST(COALESCE(description, '') AS BLOB))" +
      " + length(CAST(topics_json AS BLOB))), 0) FROM repo_cache",
  )
  abstract suspend fun repoTextBytes(): Long

  /** 一次事务内的一致占用快照；数据库文件字节数由 `GitNoteDatabase.databaseFootprintBytes` 补充。 */
  @Transaction
  open suspend fun cacheFootprint(): CacheFootprint = CacheFootprint(
    repoCount = countRepos(),
    readmeCount = countReadmes(),
    aiResultCount = countAiResults(),
    searchPageCount = countSearchPages(),
    readmeBytes = readmeBytes(),
    aiOutputBytes = aiOutputBytes(),
    repoTextBytes = repoTextBytes(),
  )

  // ---- 容量/预算裁剪（默认上限见 StorageDefaults） ----

  /**
   * 推荐会话页由仓库层按会话生命周期覆盖/失效，不参与普通搜索页的 LRU 裁剪：
   * 否则打开很多搜索页后，正在使用的推荐页可能被删掉，导致推荐加载更多无页可读。
   */
  @Query(
    "DELETE FROM search_page_cache WHERE query_text NOT LIKE 'gitnote:recommend:%' AND cache_key NOT IN (" +
      "SELECT cache_key FROM search_page_cache WHERE query_text NOT LIKE 'gitnote:recommend:%' " +
      "ORDER BY fetched_at DESC, cache_key DESC LIMIT :maxPages)",
  )
  abstract suspend fun trimSearchPages(maxPages: Int = StorageDefaults.SEARCH_PAGE_MAX): Int

  @Query(
    "DELETE FROM readme_cache WHERE repo_id NOT IN (" +
      "SELECT repo_id FROM readme_cache ORDER BY last_used_at DESC, repo_id DESC LIMIT :maxRows)",
  )
  abstract suspend fun deleteReadmesBeyondRows(maxRows: Int): Int

  @Query("SELECT repo_id FROM readme_cache ORDER BY last_used_at ASC, repo_id ASC LIMIT 1")
  abstract suspend fun oldestReadmeRepoId(): Long?

  @Query("SELECT content_bytes FROM readme_cache WHERE repo_id = :repoId LIMIT 1")
  abstract suspend fun readmeBytesFor(repoId: Long): Int?

  @Query("DELETE FROM readme_cache WHERE repo_id = :repoId")
  abstract suspend fun deleteReadmeRow(repoId: Long): Int

  @Query(
    "DELETE FROM ai_result_cache WHERE cache_key NOT IN (" +
      "SELECT cache_key FROM ai_result_cache ORDER BY last_used_at DESC, cache_key DESC LIMIT :maxRows)",
  )
  abstract suspend fun deleteAiBeyondRows(maxRows: Int): Int

  @Query("SELECT cache_key FROM ai_result_cache ORDER BY last_used_at ASC, cache_key ASC LIMIT 1")
  abstract suspend fun oldestAiCacheKey(): String?

  @Query("SELECT length(CAST(output_text AS BLOB)) FROM ai_result_cache WHERE cache_key = :cacheKey LIMIT 1")
  abstract suspend fun aiOutputBytesFor(cacheKey: String): Long?

  @Query("DELETE FROM ai_result_cache WHERE cache_key = :cacheKey")
  abstract suspend fun deleteAiRow(cacheKey: String): Int

  /**
   * README LRU 裁剪：先按行数（最近使用优先保留），再按字节预算淘汰最久未用的行。
   * 删除 README 会级联删除对应 README 类 AI 缓存（meta_translation 保留）。返回删除行数。
   */
  @Transaction
  open suspend fun trimReadmeCache(
    maxRows: Int = StorageDefaults.README_MAX_ROWS,
    maxBytes: Long = StorageDefaults.README_MAX_TOTAL_BYTES,
  ): Int {
    var deleted = deleteReadmesBeyondRows(maxRows.coerceAtLeast(1))
    var total = readmeBytes()
    while (total > maxBytes) {
      val oldest = oldestReadmeRepoId() ?: break
      val bytes = readmeBytesFor(oldest) ?: 0
      if (deleteReadmeRow(oldest) > 0) {
        deleted++
        total -= bytes
      }
    }
    return deleted
  }

  /** AI 缓存 LRU 裁剪：先按行数，再按输出字节预算淘汰最久未用的行。返回删除行数。 */
  @Transaction
  open suspend fun trimAiCache(
    maxRows: Int = StorageDefaults.AI_MAX_ROWS,
    maxBytes: Long = StorageDefaults.AI_MAX_TOTAL_BYTES,
  ): Int {
    var deleted = deleteAiBeyondRows(maxRows.coerceAtLeast(1))
    var total = aiOutputBytes()
    while (total > maxBytes) {
      val oldest = oldestAiCacheKey() ?: break
      val bytes = aiOutputBytesFor(oldest) ?: 0
      if (deleteAiRow(oldest) > 0) {
        deleted++
        total -= bytes
      }
    }
    return deleted
  }

  /** 仓库元数据上限：只淘汰未被用户数据/搜索页引用的孤儿 repo_cache，保留最新 [maxRows] 个。 */
  @Query(
    "DELETE FROM repo_cache WHERE repo_id IN (" +
      "SELECT r.repo_id FROM repo_cache r" +
      " WHERE NOT EXISTS (SELECT 1 FROM local_repo_state l WHERE l.repo_id = r.repo_id)" +
      " AND NOT EXISTS (SELECT 1 FROM repo_note n WHERE n.repo_id = r.repo_id)" +
      " AND NOT EXISTS (SELECT 1 FROM repo_history h WHERE h.repo_id = r.repo_id)" +
      " AND NOT EXISTS (SELECT 1 FROM star_state s WHERE s.repo_id = r.repo_id)" +
      " AND NOT EXISTS (SELECT 1 FROM repo_update_state u WHERE u.repo_id = r.repo_id)" +
      " AND NOT EXISTS (SELECT 1 FROM search_page_item i WHERE i.repo_id = r.repo_id)" +
      " ORDER BY r.fetched_at DESC, r.repo_id DESC LIMIT -1 OFFSET :maxRows)",
  )
  abstract suspend fun trimRepoCache(maxRows: Int = StorageDefaults.REPO_CACHE_MAX_ROWS): Int

  /** 一次性执行四类 LRU/容量裁剪（返回总删除行数）。 */
  @Transaction
  open suspend fun trimCachesToBudget(): Int =
    trimSearchPages() + trimReadmeCache() + trimAiCache() + trimRepoCache()
}
