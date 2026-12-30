package com.gitnote.app.feature.discover

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.model.RepoCard

/** 推荐里一次“不感兴趣”操作的结果，由 UI 以 Snackbar 展示并消费。 */
sealed interface RecommendationNotice {
  /** 已成功拒绝该仓库；Snackbar 提供撤销。 */
  data class Dismissed(val repoId: Long) : RecommendationNotice

  /** 拒绝或撤销失败；只提示，不改变当前列表。 */
  data object ActionFailed : RecommendationNotice
}

/**
 * 发现页的不可变 UI 状态。
 *
 * 列表数据始终来自 [com.gitnote.app.domain.repository.GitNoteRepository.observeFeed] 的 Room Flow；
 * 这里的 `error` 仅在没有任何缓存卡片时才有值，已有缓存时刷新失败保留具体原因 [refreshError]
 * 并标记 [stale]/[offline]。
 */
data class DiscoverUiState(
  val category: DiscoverCategory = DiscoverCategory.FOR_YOU,
  val cards: List<RepoCard> = emptyList(),
  /** 首屏刷新进行中；UI 仅在 [cards] 为空时展示骨架。 */
  val isInitialLoading: Boolean = true,
  /** 用户下拉刷新进行中（空缓存时由 [isInitialLoading] 展示骨架）。 */
  val isRefreshing: Boolean = false,
  val isLoadingMore: Boolean = false,
  val hasMore: Boolean = true,
  /** 第 1 页刷新（首屏或下拉）进行中；页脚据此避免在刷新期间触发加载更多。 */
  val refreshInFlight: Boolean = false,
  /** 刷新失败但保留了已有缓存。 */
  val stale: Boolean = false,
  /** 最近一次刷新失败是离线错误。 */
  val offline: Boolean = false,
  /** 已有缓存时最近一次刷新失败的具体原因；横幅据此区分超时/限流/HTTP 等并展示重试。 */
  val refreshError: AppError? = null,
  /** 没有任何缓存可展示时的致命错误。 */
  val error: AppError? = null,
  /** 加载下一页失败；卡片保留，页脚按错误类型提示并提供重试。 */
  val loadMoreError: AppError? = null,
  /** 书签写入失败的一次性提示标记，由 UI 消费后调用 consumeNotice 清除。 */
  val bookmarkFailed: Boolean = false,
  /** 用户主动刷新成功的一次性提示标记；由 UI 消费后调用 consumeNotice 清除。 */
  val refreshSucceeded: Boolean = false,
  /** 推荐“不感兴趣”的一次性结果；由 UI 消费后调用 consumeRecommendationNotice 清除。 */
  val recommendationNotice: RecommendationNotice? = null,
  /** 设置里“喜好设置”的有序数组；空数组表示自动推断。只作用于“推荐”。 */
  val selectedInterests: List<DiscoverCategory> = emptyList(),
  /** 主页顶部频道（有序、不含固定的“推荐”）；只控制 tab 可见性/顺序，不影响推荐算法。 */
  val homeChannels: List<DiscoverCategory> = com.gitnote.app.core.common.FeedQueries.DEFAULT_HOME_CHANNELS,
  /** 递增信号：下拉刷新成功或切换频道后，列表滚动回顶部并重置底部加载锁。 */
  val scrollToTopTick: Long = 0,
) {
  /** 空缓存 + 首屏刷新进行中 = 展示骨架。 */
  val showSkeleton: Boolean
    get() = isInitialLoading && cards.isEmpty()

  /** 列表已有内容且没有更多页。 */
  val endReached: Boolean
    get() = cards.isNotEmpty() && !hasMore
}
