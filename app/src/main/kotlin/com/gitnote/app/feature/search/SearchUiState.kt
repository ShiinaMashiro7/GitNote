package com.gitnote.app.feature.search

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.Author
import com.gitnote.app.core.model.RepoCard

/** 搜索范围：仓库（GitHub 仓库搜索）或作者（GitHub 用户搜索）。 */
enum class SearchMode {
  REPOS,
  AUTHORS,
}

/**
 * 搜索页的不可变 UI 状态。
 *
 * - [query] 是输入框当前文本；[submittedQuery] 是最近一次真正执行的搜索词（已去掉前导 @）。
 * - 仓库结果按页合成自 observeFeed，作者结果来自 searchUsers（不分页）。
 * - 只会有一个范围处于激活状态；[hasActiveSearch] 为 false 时展示最近搜索与建议。
 */
data class SearchUiState(
  /** 进入搜索页的来源路由标识（discover / hot 等），仅用于展示或回退语义。 */
  val origin: String = "",
  val query: String = "",
  val mode: SearchMode = SearchMode.REPOS,
  val submittedQuery: String = "",
  val recentSearches: List<String> = emptyList(),
  val repoCards: List<RepoCard> = emptyList(),
  val authors: List<Author> = emptyList(),
  val repoInitialLoading: Boolean = false,
  val isRefreshing: Boolean = false,
  val isLoadingMore: Boolean = false,
  val hasMore: Boolean = true,
  /** 仓库第 1 页刷新（首屏或下拉）进行中；页脚据此避免在刷新期间触发加载更多。 */
  val repoRefreshInFlight: Boolean = false,
  val stale: Boolean = false,
  val offline: Boolean = false,
  /** 仓库结果已有缓存时最近一次刷新失败的具体原因；横幅据此区分超时/限流/HTTP 等并展示重试。 */
  val refreshError: AppError? = null,
  val repoError: AppError? = null,
  val loadMoreError: AppError? = null,
  val authorsLoading: Boolean = false,
  val authorsError: AppError? = null,
  val bookmarkFailed: Boolean = false,
  /** 用户主动刷新仓库结果成功的一次性提示标记；由 UI 消费后调用 consumeNotice 清除。 */
  val refreshSucceeded: Boolean = false,
) {
  /** 已经执行过搜索（仓库或作者）。 */
  val hasActiveSearch: Boolean
    get() = submittedQuery.isNotBlank()

  /** 仓库模式首屏加载骨架：加载中且还没有任何卡片。 */
  val showRepoInitialLoading: Boolean
    get() = repoInitialLoading && repoCards.isEmpty()

  /** 仓库结果已有内容且没有更多页。 */
  val repoEndReached: Boolean
    get() = repoCards.isNotEmpty() && !hasMore

  /** 作者结果为空且当前不在加载/错误中（空态）。 */
  val authorsEmpty: Boolean
    get() = mode == SearchMode.AUTHORS && hasActiveSearch && !authorsLoading && authorsError == null && authors.isEmpty()
}

private val SEARCH_WHITESPACE = Regex("\\s+")

/** 输入框允许的最大长度（与原型搜索框 maxlength 一致）。 */
internal const val SEARCH_MAX_QUERY_LENGTH = 70

/**
 * 搜索词归一化：去首尾空白、去掉一个前导 `@`、把连续空白折叠为单个空格。
 * `@login` 去掉 @ 后作为作者登录名；纯空白或单独的 `@` 归一化为空串。
 */
internal fun normalizeSearchTerm(raw: String): String =
  raw.trim().removePrefix("@").trim().replace(SEARCH_WHITESPACE, " ")
