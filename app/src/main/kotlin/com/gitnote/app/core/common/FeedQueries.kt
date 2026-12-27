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

/**
 * 发现/热门的真实 GitHub 查询映射。没有真实增长数据源，所以热门只按创建时间窗口 + Star 排序，
 * 不生成虚假的“期间增长量”。常量允许在真实网验收时微调，不改架构。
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

  fun authorFeedQuery(login: String): String = "author:${login.lowercase()}"

  fun maxPages(perPage: Int = PER_PAGE): Int = (1000 + perPage - 1) / perPage
}
