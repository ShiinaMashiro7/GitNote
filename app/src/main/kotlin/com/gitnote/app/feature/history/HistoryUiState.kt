package com.gitnote.app.feature.history

import com.gitnote.app.core.common.AppError
import com.gitnote.app.core.model.HistoryItem

/**
 * 异步 Flow 的观察状态。Flow 可能永远不发射（空流），此时界面保持在 [Loading]，
 * 不会把“尚未收到数据”误显示成空历史。
 */
sealed interface Observed<out T> {
  data object Loading : Observed<Nothing>

  data class Loaded<T>(val value: T) : Observed<T>

  data class Failed(val error: AppError) : Observed<Nothing>
}

/** 已加载时返回数据，加载中 / 失败返回 null。 */
fun <T> Observed<T>.valueOrNull(): T? =
  when (this) {
    is Observed.Loaded -> value
    else -> null
  }

/** 一次性用户提示（展示后由 ViewModel 消费清除）。 */
enum class HistoryNotice {
  DELETE_FAILED,
  CLEAR_FAILED,
}

data class HistoryUiState(
  val items: Observed<List<HistoryItem>> = Observed.Loading,
  /** 来自 observeSettings()；关闭后保留旧记录，只提示“暂停记录”。 */
  val recordHistory: Boolean = true,
  val showClearDialog: Boolean = false,
  /** 正在请求删除的仓库 id，避免同一项被重复点击。 */
  val deletingIds: Set<Long> = emptySet(),
  val notice: HistoryNotice? = null,
) {
  val loadedItems: List<HistoryItem>
    get() = items.valueOrNull().orEmpty()

  /** 只有加载完成且有数据时才允许“清空”。 */
  val hasItems: Boolean
    get() = loadedItems.isNotEmpty()
}

/**
 * 浏览历史去重：按 `repo.id` 归并重复行，保留最近查看时间最新的一条
 * （同时间保留先出现的一条），查看次数取重复行中的最大值，避免重复行放大计数；
 * 结果按最近查看时间倒序（与仓库 `observeHistory()` 的顺序一致）。
 */
fun dedupeHistory(items: List<HistoryItem>): List<HistoryItem> {
  if (items.size <= 1) return items
  val byRepo = LinkedHashMap<Long, HistoryItem>()
  for (item in items) {
    val existing = byRepo[item.repo.id]
    byRepo[item.repo.id] =
      if (existing == null) {
        item
      } else {
        val newer = if (item.lastViewedAt > existing.lastViewedAt) item else existing
        newer.copy(viewCount = maxOf(existing.viewCount, item.viewCount))
      }
  }
  return byRepo.values.sortedWith(
    compareByDescending<HistoryItem> { it.lastViewedAt }.thenByDescending { it.repo.id },
  )
}
