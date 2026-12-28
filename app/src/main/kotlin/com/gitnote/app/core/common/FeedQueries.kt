package com.gitnote.app.core.common

import com.gitnote.app.core.model.SearchSort
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** 发现分类的稳定标识；显示文案由 UI 资源负责。 */
enum class DiscoverCategory(val key: String) {
  FOR_YOU("for_you"),
  AI_TOOLS("ai_tools"),
  PRODUCTIVITY("productivity"),
  LIFESTYLE("lifestyle"),
  DESIGN("design"),
  DEVELOPMENT("development"),
  FUN("fun"),
}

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
 * - [hotQuery] 仅用于 [HotSource.SEARCH] 的“区间涨星榜”（旧称“搜索热榜”）：按创建时间窗口 + 最低 Star 过滤，
 *   再按当前总 Star 降序；它不表示期间新增 Star，也不等同于 GitHub Trending。
 */
object FeedQueries {
  const val PER_PAGE = 24
  const val MAX_PAGES = 42 // GitHub Search 最多返回 1000 条，24 条/页时最多约 42 页

  fun discoverQuery(category: DiscoverCategory): String =
    when (category) {
      DiscoverCategory.FOR_YOU -> "stars:>1000 archived:false"
      DiscoverCategory.AI_TOOLS -> "topic:ai stars:>200 archived:false"
      DiscoverCategory.PRODUCTIVITY -> "topic:productivity stars:>100 archived:false"
      DiscoverCategory.LIFESTYLE -> "topic:lifestyle stars:>50 archived:false"
      DiscoverCategory.DESIGN -> "topic:design stars:>100 archived:false"
      DiscoverCategory.DEVELOPMENT -> "topic:developer-tools stars:>200 archived:false"
      DiscoverCategory.FUN -> "topic:fun stars:>50 archived:false"
    }

  /** 发现页按 GitHub best-match；具体页内顺序由 GitHub 决定。 */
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
