package com.gitnote.app.data.local

/**
 * 共享查询 SQL 常量。Room 注解参数必须是编译期常量，因此这里保持单行 `const val`。
 * 所有 SQL 避免 SQLite UPSERT（`ON CONFLICT ... DO UPDATE` 需要 SQLite 3.24 / API 30+），
 * 以兼容 minSdk 26 的系统 SQLite；需要 upsert 语义的地方在 DAO 事务助手内显式 SELECT/INSERT/UPDATE。
 */

/** 卡片投影公共 SELECT 前缀；调用方追加 `, <position 表达式>` 与 FROM/WHERE/ORDER BY。 */
internal const val CARD_SELECT: String =
  "SELECT r.*, " +
    "COALESCE(l.saved, 0) AS saved, " +
    "COALESCE(l.hidden, 0) AS hidden, " +
    "COALESCE(st.is_starred, 0) AS starred, " +
    "st.pending_target AS star_pending_target, " +
    "st.sync_status AS star_sync_status, " +
    "st.last_error AS star_last_error, " +
    "l.saved_at AS saved_at, " +
    "l.hidden_at AS hidden_at, " +
    "st.last_synced_at AS star_last_synced_at, " +
    "CASE WHEN u.last_checked_at IS NOT NULL AND " +
    "(u.latest_sha IS NOT u.last_seen_sha OR u.latest_readme_sha IS NOT u.last_seen_readme_sha) " +
    "THEN 1 ELSE 0 END AS has_update"

internal const val CARD_FROM: String =
  " FROM repo_cache r" +
    " LEFT JOIN local_repo_state l ON l.repo_id = r.repo_id" +
    " LEFT JOIN star_state st ON st.repo_id = r.repo_id" +
    " LEFT JOIN repo_update_state u ON u.repo_id = r.repo_id"

internal const val FEED_FROM: String =
  " FROM search_page_item i" +
    " JOIN repo_cache r ON r.repo_id = i.repo_id" +
    " LEFT JOIN local_repo_state l ON l.repo_id = i.repo_id" +
    " LEFT JOIN star_state st ON st.repo_id = i.repo_id" +
    " LEFT JOIN repo_update_state u ON u.repo_id = i.repo_id"

internal const val LOCAL_JOIN_FROM: String =
  " FROM local_repo_state l" +
    " JOIN repo_cache r ON r.repo_id = l.repo_id" +
    " LEFT JOIN star_state st ON st.repo_id = l.repo_id" +
    " LEFT JOIN repo_update_state u ON u.repo_id = l.repo_id"

internal const val STAR_JOIN_FROM: String =
  " FROM star_state st" +
    " JOIN repo_cache r ON r.repo_id = st.repo_id" +
    " LEFT JOIN local_repo_state l ON l.repo_id = st.repo_id" +
    " LEFT JOIN repo_update_state u ON u.repo_id = st.repo_id"

/** 信息流：按 position 排序，过滤 hidden=1，带 saved/star/has_update。 */
internal const val FEED_QUERY: String =
  CARD_SELECT + ", i.position AS position" + FEED_FROM +
    " WHERE i.cache_key = :cacheKey AND COALESCE(l.hidden, 0) = 0 ORDER BY i.position ASC"

/** 单仓库卡片/详情聚合。 */
internal const val SINGLE_CARD_QUERY: String =
  CARD_SELECT + ", -1 AS position" + CARD_FROM + " WHERE r.repo_id = :repoId LIMIT 1"

/** 收藏列表：saved=1 按 saved_at DESC；保留 hidden=1 的项（设计如此）。 */
internal const val SAVED_REPOS_QUERY: String =
  CARD_SELECT + ", -1 AS position" + LOCAL_JOIN_FROM +
    " WHERE l.saved = 1 ORDER BY l.saved_at DESC, r.repo_id DESC"

/** 隐藏列表：hidden=1 按 hidden_at DESC；保留 saved=1 的项。 */
internal const val HIDDEN_REPOS_QUERY: String =
  CARD_SELECT + ", -1 AS position" + LOCAL_JOIN_FROM +
    " WHERE l.hidden = 1 ORDER BY l.hidden_at DESC, r.repo_id DESC"

/** Star 列表：is_starred=1 按 last_synced_at DESC。 */
internal const val STAR_REPOS_QUERY: String =
  CARD_SELECT + ", -1 AS position" + STAR_JOIN_FROM +
    " WHERE st.is_starred = 1 ORDER BY st.last_synced_at DESC, r.repo_id DESC"

/**
 * 作者仓库列表：按 owner_login（NOCASE）过滤；sort 传 AuthorRepoSort.apiValue：
 * `updated` 按 pushed_at DESC（NULL 在后），其余按 stargazers_count DESC，最后 full_name 排序。
 */
internal const val AUTHOR_REPOS_QUERY: String =
  CARD_SELECT + ", -1 AS position" + CARD_FROM +
    " WHERE trim(r.owner_login) = trim(:login) COLLATE NOCASE" +
    " ORDER BY CASE WHEN :sort = 'updated' THEN r.pushed_at END DESC," +
    " CASE WHEN :sort <> 'updated' THEN r.stargazers_count END DESC," +
    " r.full_name COLLATE NOCASE ASC, r.repo_id ASC"

/** 浏览历史：JOIN repo_cache，按最近查看倒序。 */
internal const val HISTORY_QUERY: String =
  "SELECT r.*, h.last_viewed_at AS last_viewed_at, h.view_count AS view_count" +
    " FROM repo_history h JOIN repo_cache r ON r.repo_id = h.repo_id" +
    " ORDER BY h.last_viewed_at DESC, r.repo_id DESC LIMIT :limit"

/** 收藏页更新徽标（派生 has_update，不物化）。 */
internal const val SAVED_UPDATES_QUERY: String =
  "SELECT r.repo_id AS repo_id, r.full_name AS full_name, u.latest_sha AS latest_sha," +
    " u.latest_commit_at AS latest_commit_at, u.last_error AS last_error," +
    " CASE WHEN u.last_checked_at IS NOT NULL AND " +
    "(u.latest_sha IS NOT u.last_seen_sha OR u.latest_readme_sha IS NOT u.last_seen_readme_sha) " +
    "THEN 1 ELSE 0 END AS has_update" +
    " FROM local_repo_state l JOIN repo_cache r ON r.repo_id = l.repo_id" +
    " LEFT JOIN repo_update_state u ON u.repo_id = l.repo_id" +
    " WHERE l.saved = 1 ORDER BY l.saved_at DESC"

/** Star 列表更新徽标（派生 has_update，不物化）。 */
internal const val STAR_UPDATES_QUERY: String =
  "SELECT r.repo_id AS repo_id, r.full_name AS full_name, u.latest_sha AS latest_sha," +
    " u.latest_commit_at AS latest_commit_at, u.last_error AS last_error," +
    " CASE WHEN u.last_checked_at IS NOT NULL AND " +
    "(u.latest_sha IS NOT u.last_seen_sha OR u.latest_readme_sha IS NOT u.last_seen_readme_sha) " +
    "THEN 1 ELSE 0 END AS has_update" +
    " FROM star_state st JOIN repo_cache r ON r.repo_id = st.repo_id" +
    " LEFT JOIN repo_update_state u ON u.repo_id = st.repo_id" +
    " WHERE st.is_starred = 1 ORDER BY st.last_synced_at DESC"

/**
 * 底部“收藏”角标：本地收藏 ∪ 已确认 Star 中有更新的仓库数（同一仓库只计一次）。
 * 判定与 SAVED_UPDATES_QUERY / STAR_UPDATES_QUERY 的 has_update 完全一致：已成功检查过，
 * 且最新 commit SHA 或 README SHA 与已读值不同；打开详情 markSeen 后 -1，检查到新 SHA 后 +1。
 */
internal const val LIBRARY_UPDATE_COUNT_QUERY: String =
  "SELECT COUNT(*) FROM repo_update_state u" +
    " WHERE u.last_checked_at IS NOT NULL" +
    " AND (u.latest_sha IS NOT u.last_seen_sha OR u.latest_readme_sha IS NOT u.last_seen_readme_sha)" +
    " AND (EXISTS (SELECT 1 FROM local_repo_state l WHERE l.repo_id = u.repo_id AND l.saved = 1)" +
    " OR EXISTS (SELECT 1 FROM star_state st WHERE st.repo_id = u.repo_id AND st.is_starred = 1))"

/** 加入追踪：INSERT OR IGNORE（兼容旧 SQLite，不存在才插入空基线行）。 */
internal const val ENSURE_UPDATE_STATE_SQL: String =
  "INSERT OR IGNORE INTO repo_update_state (repo_id, created_at, updated_at) VALUES (:repoId, :now, :now)"

/** 不再 saved=1 且不再 is_starred=1 时删除更新状态行（Q9.6）。 */
internal const val DELETE_UPDATE_STATE_IF_UNTRACKED_SQL: String =
  "DELETE FROM repo_update_state WHERE repo_id = :repoId" +
    " AND NOT EXISTS (SELECT 1 FROM local_repo_state WHERE repo_id = :repoId AND saved = 1)" +
    " AND NOT EXISTS (SELECT 1 FROM star_state WHERE repo_id = :repoId AND is_starred = 1)"

/** 清理缓存/清理孤儿仓库（4.2）：保留被任一用户表或搜索页引用的 repo_cache。 */
internal const val ORPHAN_REPO_DELETE_SQL: String =
  "DELETE FROM repo_cache WHERE NOT EXISTS (SELECT 1 FROM local_repo_state l WHERE l.repo_id = repo_cache.repo_id)" +
    " AND NOT EXISTS (SELECT 1 FROM repo_note n WHERE n.repo_id = repo_cache.repo_id)" +
    " AND NOT EXISTS (SELECT 1 FROM repo_history h WHERE h.repo_id = repo_cache.repo_id)" +
    " AND NOT EXISTS (SELECT 1 FROM star_state s WHERE s.repo_id = repo_cache.repo_id)" +
    " AND NOT EXISTS (SELECT 1 FROM repo_update_state u WHERE u.repo_id = repo_cache.repo_id)" +
    " AND NOT EXISTS (SELECT 1 FROM search_page_item i WHERE i.repo_id = repo_cache.repo_id)"

/** 登出 GitHub：仅保留本地收藏（saved=1）对应的更新状态。 */
internal const val DELETE_UNTRACKED_UPDATE_STATES_ON_LOGOUT_SQL: String =
  "DELETE FROM repo_update_state WHERE NOT EXISTS (" +
    "SELECT 1 FROM local_repo_state l WHERE l.repo_id = repo_update_state.repo_id AND l.saved = 1)"
