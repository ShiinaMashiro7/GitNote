package com.gitnote.app.data.local

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * 信息流/搜索页读取：`search_page_item JOIN repo_cache`，按 position 排序，
 * LEFT JOIN local_repo_state（过滤 hidden=1，读取 saved）、star_state、repo_update_state（派生 has_update）。
 */
@Dao
interface FeedDao {
  /** 观察某缓存页的信息流；hidden=1 的仓库不出现，顺序固定为 position ASC。 */
  @Query(FEED_QUERY)
  fun observeFeed(cacheKey: String): Flow<List<RepoCardRow>>

  @Query(FEED_QUERY)
  suspend fun getFeed(cacheKey: String): List<RepoCardRow>
}
