package com.gitnote.app.feature.library

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.Account
import com.gitnote.app.core.model.RepoCard

/** Library 顶部的两个来源：本地收藏与 GitHub Star。 */
enum class LibrarySource {
  SAVED,
  STAR,
}

/**
 * 异步 Flow 的观察状态。Flow 可能永远不发射（空流），此时界面保持在 [Loading]，
 * 不会把“尚未收到数据”误显示成空列表。
 */
sealed interface Observed<out T> {
  data object Loading : Observed<Nothing>

  data class Loaded<T>(val value: T) : Observed<T>

  data class Failed(val error: AppError) : Observed<Nothing>
}

/** 已加载时返回数据，加载中 / 失败返回 null（避免调用方到处强转泛型）。 */
fun <T> Observed<T>.valueOrNull(): T? =
  when (this) {
    is Observed.Loaded -> value
    else -> null
  }

/** 一次性用户提示（展示后由 ViewModel 消费清除）。 */
sealed interface LibraryNotice {
  data object SaveFailed : LibraryNotice

  /** 手动刷新成功且当前来源存在有更新的项目；[count] 与当前来源“有更新 N”筛选一致。 */
  data class UpdatesAvailable(val count: Int) : LibraryNotice

  /** 手动刷新成功且当前来源没有更新的项目；用于确认下拉/按钮刷新已经完成。 */
  data object Refreshed : LibraryNotice
}

/** 每个来源各自记住的搜索 / 排序 / “有更新”筛选 / 列表数据。 */
data class LibrarySourceUiState(
  val query: String = "",
  val sort: LibrarySort = LibrarySort(LibrarySortKey.SAVED_AT, descending = true),
  val updatesOnly: Boolean = false,
  val cards: Observed<List<RepoCard>> = Observed.Loading,
)

data class LibraryUiState(
  val source: LibrarySource = LibrarySource.SAVED,
  val saved: LibrarySourceUiState =
    LibrarySourceUiState(sort = defaultSortFor(LibrarySource.SAVED)),
  val star: LibrarySourceUiState =
    LibrarySourceUiState(sort = defaultSortFor(LibrarySource.STAR)),
  val account: Observed<Account?> = Observed.Loading,
  val isRefreshing: Boolean = false,
  /** 最近一次自动 / 手动刷新的失败原因；成功后清空。旧数据始终保留。 */
  val refreshError: AppError? = null,
  val notice: LibraryNotice? = null,
) {
  val current: LibrarySourceUiState
    get() = if (source == LibrarySource.SAVED) saved else star

  val isLoggedIn: Boolean
    get() = account.valueOrNull() != null
}
