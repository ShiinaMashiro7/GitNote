package com.gitnote.app.feature.hot

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.HotPeriod
import com.gitnote.app.core.common.HotSource
import com.gitnote.app.core.model.RepoCard

/**
 * 热门时间榜的不可变 UI 状态。
 *
 * [source] 决定数据来源：Trending 为仓库趋势榜（GitHub Trending），区间涨星榜为原有的 Search API 榜单。
 * 不保存或展示任何虚假的期间增长量。
 */
data class HotUiState(
  val period: HotPeriod = HotPeriod.TODAY,
  val source: HotSource = HotSource.TRENDING,
  val cards: List<RepoCard> = emptyList(),
  val isInitialLoading: Boolean = true,
  val isRefreshing: Boolean = false,
  val isLoadingMore: Boolean = false,
  val hasMore: Boolean = true,
  /** 第 1 页刷新（首屏或下拉）进行中；页脚据此避免在刷新期间触发加载更多。 */
  val refreshInFlight: Boolean = false,
  val stale: Boolean = false,
  val offline: Boolean = false,
  val error: AppError? = null,
  val loadMoreError: AppError? = null,
  val bookmarkFailed: Boolean = false,
) {
  val showSkeleton: Boolean
    get() = isInitialLoading && cards.isEmpty()

  val endReached: Boolean
    get() = cards.isNotEmpty() && !hasMore
}

/**
 * 行优先排名徽标的纯文本：1 -> "01"，12 -> "12"。
 * 位置从 1 开始；非法位置按 1 处理，避免展示 "00"。
 */
internal fun hotRankText(position: Int): String =
  position.coerceAtLeast(1).toString().padStart(2, '0')
