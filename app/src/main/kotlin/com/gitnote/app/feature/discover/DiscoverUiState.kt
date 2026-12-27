package com.gitnote.app.feature.discover

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.common.DiscoverCategory
import com.gitnote.app.core.model.RepoCard

/**
 * 发现页的不可变 UI 状态。
 *
 * 列表数据始终来自 [com.gitnote.app.domain.repository.GitNoteRepository.observeFeed] 的 Room Flow；
 * 这里的 `error` 仅在没有任何缓存卡片时才有值，已有缓存时刷新失败只标记 [stale]/[offline]。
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
  /** 没有任何缓存可展示时的致命错误。 */
  val error: AppError? = null,
  /** 加载下一页失败；卡片保留，页脚提供重试。 */
  val loadMoreError: AppError? = null,
  /** 书签写入失败的一次性提示标记，由 UI 消费后调用 consumeNotice 清除。 */
  val bookmarkFailed: Boolean = false,
) {
  /** 空缓存 + 首屏刷新进行中 = 展示骨架。 */
  val showSkeleton: Boolean
    get() = isInitialLoading && cards.isEmpty()

  /** 列表已有内容且没有更多页。 */
  val endReached: Boolean
    get() = cards.isNotEmpty() && !hasMore
}
