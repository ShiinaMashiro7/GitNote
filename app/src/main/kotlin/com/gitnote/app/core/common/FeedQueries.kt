package com.gitnote.app.core.common

import com.gitnote.app.core.model.SearchSort
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class HotPeriod(val key: String) {
  TODAY("today"),
  WEEK("week"),
  MONTH("month"),
  ALL("all"),
}

/** 热门页的数据来源：GitHub Trending 页面，或原有的 Search API 热榜。 */
enum class HotSource(val key: String) {
  TRENDING("trending"),
  SEARCH("search"),
}

/**
 * 发现/搜索的真实 GitHub 查询映射。
 *
 * - Trending 来源由 [GitHubClient.getTrending] 抓取 `github.com/trending?since=...`，只有
 *   每日/每周/每月，没有“总共”榜；不使用下面的 Search 查询。
 * - [hotQuery] 用于 [HotSource.SEARCH] 的“高星仓库”：按创建时间和最低 Star 过滤，再按总 Star 降序。
 */
object FeedQueries {
  const val PER_PAGE = 24
  const val MAX_PAGES = 42 // GitHub Search 最多返回 1000 条，24 条/页时最多约 42 页

  /** 设置里的“喜好”最多选择的主题数。 */
  const val MAX_PREFERRED_INTERESTS = 4

  /** 首次进入或恢复默认时显示的频道，推荐固定在首位。 */
  val DEFAULT_HOME_CHANNELS: List<DiscoverCategory> =
    listOf(
      DiscoverCategory.AI_TOOLS,
      DiscoverCategory.PRODUCTIVITY,
      DiscoverCategory.DESIGN,
      DiscoverCategory.DEVELOPMENT,
    )

  // 新查询规则使用独立缓存键，升级后不会复用按旧规则筛选和排序的页面。
  const val RECOMMEND_QUERY_PREFIX = "gitnote:recommend:topic:"

  /** 内部查询前缀；仓库层据此识别推荐会话，不走普通的单查询 Search 分段缓存。 */
  fun discoverQuery(category: DiscoverCategory): String = "$RECOMMEND_QUERY_PREFIX${category.key}"

  /** 把发现页内部查询还原为分类；不是推荐会话的内部查询时返回 null。 */
  fun discoverCategoryFor(query: String, customTags: List<DiscoverCategory> = emptyList()): DiscoverCategory? {
    val normalized = CacheKeys.normalizeQuery(query)
    if (!normalized.startsWith(RECOMMEND_QUERY_PREFIX)) return null
    val key = normalized.removePrefix(RECOMMEND_QUERY_PREFIX)
    return discoverCategoryByKey(key, customTags)
  }

  private const val RECOMMEND_NEXT_SEGMENT = "next:"

  /**
   * 下拉刷新取下一批的内部查询。它不改写真实查询，只告诉仓库层：优先消费当前会话的剩余缓存候选，
   * 把下一批写回第 1 页；缓存用尽时才补取 type 的下一页或重建会话。展示端仍观察 [discoverQuery]。
   */
  fun discoverNextBatchQuery(category: DiscoverCategory): String =
    "$RECOMMEND_QUERY_PREFIX$RECOMMEND_NEXT_SEGMENT${category.key}"

  /** 把“取下一批”的内部查询还原为分类；普通刷新查询返回 null。 */
  fun discoverNextBatchCategoryFor(query: String, customTags: List<DiscoverCategory> = emptyList()): DiscoverCategory? {
    val normalized = CacheKeys.normalizeQuery(query)
    val rest = normalized.removePrefix(RECOMMEND_QUERY_PREFIX)
    if (normalized == rest || !rest.startsWith(RECOMMEND_NEXT_SEGMENT)) return null
    val key = rest.removePrefix(RECOMMEND_NEXT_SEGMENT)
    return discoverCategoryByKey(key, customTags)
  }

  fun discoverCategoryByKey(key: String, customTags: List<DiscoverCategory>): DiscoverCategory? =
    DiscoverCategory.entries.firstOrNull { it.key == key } ?: customTags.firstOrNull { it.key == key }

  /** 频道与自定义喜好共用同一查询规则。综合推荐只使用通用条件。 */
  fun discoverBaseQuery(category: DiscoverCategory): String {
    val filters = "archived:false fork:false"
    return category.topic?.let { "topic:$it $filters" } ?: filters
  }

  fun discoverSort(category: DiscoverCategory): SearchSort = SearchSort.BEST_MATCH

  fun hotQuery(period: HotPeriod, nowMillis: Long): String {
    val today = Instant.ofEpochMilli(nowMillis).atZone(ZoneOffset.UTC).toLocalDate()
    val since =
      when (period) {
        HotPeriod.TODAY -> today
        HotPeriod.WEEK -> today.minusDays(6)
        HotPeriod.MONTH -> today.minusDays(29)
        HotPeriod.ALL -> null
      }
    val window = since?.let { "created:>=${it.format(DateTimeFormatter.ISO_LOCAL_DATE)} " }.orEmpty()
    val minStars =
      when (period) {
        HotPeriod.TODAY -> "stars:>5"
        HotPeriod.WEEK -> "stars:>20"
        HotPeriod.MONTH -> "stars:>100"
        HotPeriod.ALL -> "stars:>1000"
      }
    return "$window$minStars archived:false"
  }

  fun hotSort(period: HotPeriod): SearchSort = SearchSort.STARS


  /**
   * Trending 结果复用搜索页缓存时的内部查询文本；`ALL` 没有对应的 GitHub Trending 时间范围。
   * 使用 GitNote 内部命名空间，避免和用户输入的真实搜索词混淆。
   */
  fun trendingQueryText(period: HotPeriod): String? =
    when (period) {
      HotPeriod.TODAY -> "gitnote:trending:daily"
      HotPeriod.WEEK -> "gitnote:trending:weekly"
      HotPeriod.MONTH -> "gitnote:trending:monthly"
      HotPeriod.ALL -> null
    }

  fun authorFeedQuery(login: String): String = "author:${login.lowercase()}"

  fun maxPages(perPage: Int = PER_PAGE): Int = (1000 + perPage - 1) / perPage
}
