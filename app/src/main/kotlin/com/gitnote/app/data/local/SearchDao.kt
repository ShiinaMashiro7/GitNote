package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * 搜索页缓存（`search_page_cache` + `search_page_item`）。
 * 写入页头与 items 必须在同一事务；[replacePage] / [replacePageWithRepoIds] 已封装：
 * 先 upsert 页头 → 删除旧 items → 批量插入新 items。调用前须先 upsert 对应 `repo_cache`（外键 RESTRICT）。
 */
@Dao
abstract class SearchDao {
  @Query("SELECT * FROM search_page_cache WHERE cache_key = :cacheKey LIMIT 1")
  abstract suspend fun getPage(cacheKey: String): SearchPageCacheEntity?

  @Query("SELECT * FROM search_page_cache WHERE cache_key = :cacheKey LIMIT 1")
  abstract fun observePage(cacheKey: String): Flow<SearchPageCacheEntity?>

  @Query("SELECT * FROM search_page_cache WHERE query_text = :queryText AND page = :page AND sort = :sort AND per_page = :perPage LIMIT 1")
  abstract suspend fun findPageByTuple(queryText: String, page: Int, sort: String, perPage: Int): SearchPageCacheEntity?

  @Query("SELECT * FROM search_page_item WHERE cache_key = :cacheKey ORDER BY position ASC")
  abstract suspend fun getItems(cacheKey: String): List<SearchPageItemEntity>

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertPage(page: SearchPageCacheEntity)

  @Update
  abstract suspend fun updatePage(page: SearchPageCacheEntity): Int

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertItem(item: SearchPageItemEntity)

  @Insert(onConflict = OnConflictStrategy.ABORT)
  abstract suspend fun insertItems(items: List<SearchPageItemEntity>)

  @Query("DELETE FROM search_page_item WHERE cache_key = :cacheKey")
  abstract suspend fun deleteItemsForPage(cacheKey: String): Int

  @Query("DELETE FROM search_page_cache WHERE cache_key = :cacheKey")
  abstract suspend fun deletePage(cacheKey: String): Int

  @Query("DELETE FROM search_page_cache WHERE query_text = :query")
  abstract suspend fun deletePagesForQuery(query: String)

  @Query("DELETE FROM search_page_cache WHERE expires_at < :now")
  abstract suspend fun deleteExpiredPages(now: Long): Int

  @Query("DELETE FROM search_page_cache")
  abstract suspend fun deleteAllPages(): Int

  @Query("SELECT COUNT(*) FROM search_page_cache")
  abstract suspend fun countPages(): Int

  /**
   * 原子替换一页缓存：页头不存在则插入，否则更新；旧 items 全删后按 [items] 原样插入。
   * items 的 cacheKey 必须等于 page.cacheKey；positions/重复 repo/FK 由数据库约束兜底。
   */
  @Transaction
  open suspend fun replacePage(page: SearchPageCacheEntity, items: List<SearchPageItemEntity>) {
    require(items.all { it.cacheKey == page.cacheKey }) { "all items must belong to page.cacheKey" }
    if (getPage(page.cacheKey) == null) insertPage(page) else updatePage(page)
    deleteItemsForPage(page.cacheKey)
    if (items.isNotEmpty()) insertItems(items)
  }

  /** 便捷重载：按结果数组顺序生成 position = 0..n-1 的 items（调用方保证 repoIds 已写入 repo_cache）。 */
  @Transaction
  open suspend fun replacePageWithRepoIds(page: SearchPageCacheEntity, repoIds: List<Long>) {
    val items = repoIds.mapIndexed { index, repoId ->
      SearchPageItemEntity(cacheKey = page.cacheKey, position = index, repoId = repoId)
    }
    replacePage(page, items)
  }
}
