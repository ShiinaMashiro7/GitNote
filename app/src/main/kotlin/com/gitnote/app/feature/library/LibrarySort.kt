package com.gitnote.app.feature.library

import com.gitnote.app.core.model.RepoCard
import java.util.Locale

/** 来源内可选的排序字段。本地收藏支持收藏时间；Star 列表没有原始加星时间，不提供该项。 */
enum class LibrarySortKey {
  SAVED_AT,
  UPDATED_AT,
  STARS,
  NAME,
}

/** 当前排序：字段 + 方向（`descending = true` 表示从大到新 / 多到少 / Z→A）。 */
data class LibrarySort(
  val key: LibrarySortKey,
  val descending: Boolean,
)

/** 各来源在排序菜单里可选的字段（顺序即菜单展示顺序）。 */
fun sortKeysFor(source: LibrarySource): List<LibrarySortKey> =
  when (source) {
    LibrarySource.SAVED -> listOf(
      LibrarySortKey.SAVED_AT,
      LibrarySortKey.UPDATED_AT,
      LibrarySortKey.STARS,
      LibrarySortKey.NAME,
    )
    LibrarySource.STAR -> listOf(
      LibrarySortKey.UPDATED_AT,
      LibrarySortKey.STARS,
      LibrarySortKey.NAME,
    )
  }

/**
 * 默认排序：本地收藏按收藏时间倒序（即 observeSavedRepos() 的返回顺序），
 * Star 列表按更新时间倒序，其余字段默认从多到少，名称默认 A→Z。
 */
fun defaultSortFor(source: LibrarySource): LibrarySort =
  when (source) {
    LibrarySource.SAVED -> LibrarySort(LibrarySortKey.SAVED_AT, descending = true)
    LibrarySource.STAR -> LibrarySort(LibrarySortKey.UPDATED_AT, descending = true)
  }

/** 选中某字段时的默认方向：名称升序，其余降序。 */
fun defaultDescendingFor(key: LibrarySortKey): Boolean = key != LibrarySortKey.NAME

/**
 * 排序菜单点击：再点当前字段反转方向；点其它字段则切到该字段的默认方向。
 */
fun chooseSort(current: LibrarySort, clickedKey: LibrarySortKey): LibrarySort =
  if (current.key == clickedKey) {
    current.copy(descending = !current.descending)
  } else {
    LibrarySort(clickedKey, descending = defaultDescendingFor(clickedKey))
  }

/** 来源内“有更新”数量（用于筛选 chip 与空态判断）。 */
fun libraryUpdateCount(cards: List<RepoCard>): Int = cards.count { it.hasUpdate }

/**
 * 在已观察到的来源列表上做本地搜索、筛选与排序，是纯函数：
 *
 * - 搜索：不区分大小写，匹配仓库名（标题）、作者 login、`owner/name` 与描述；忽略首尾空白与开头的 `@`。
 * - 筛选：`updatesOnly = true` 时只保留 `hasUpdate` 的条目。
 * - 排序：
 *   - [LibrarySortKey.SAVED_AT]：`RepoCard` 未暴露 saved_at，直接沿用 `observeSavedRepos()`
 *     已按 saved_at DESC 排好的顺序；升序时整体反转。
 *   - [LibrarySortKey.UPDATED_AT]：取 `pushedAt`，缺失时回退 `updatedAt`；两者都缺失时始终排在末尾
 *     （不随升降序移动），符合“未知时间不冒充最新”。
 *   - [LibrarySortKey.STARS]：按 Star 数。
 *   - [LibrarySortKey.NAME]：按仓库名（不区分大小写）。
 *   - 所有字段同值时按名称升序、`fullName`、`repoId` 兜底，保证结果稳定可复现。
 */
fun filterAndSortLibrary(
  cards: List<RepoCard>,
  query: String,
  sort: LibrarySort,
  updatesOnly: Boolean,
): List<RepoCard> {
  if (cards.isEmpty()) return emptyList()
  val keyword = normalizeLibraryQuery(query)
  val filtered =
    cards.filter { card ->
      (!updatesOnly || card.hasUpdate) && matchesLibraryQuery(card, keyword)
    }
  if (filtered.size <= 1) return filtered
  if (sort.key == LibrarySortKey.SAVED_AT) {
    return if (sort.descending) filtered else filtered.reversed()
  }
  return filtered.sortedWith(libraryComparator(sort))
}

/** 去掉首尾空白与开头的 `@`（搜索作者时可直接输入 @login），统一小写。 */
fun normalizeLibraryQuery(query: String): String =
  query.trim().removePrefix("@").trim().lowercase(Locale.ROOT)

private fun matchesLibraryQuery(card: RepoCard, keyword: String): Boolean {
  if (keyword.isEmpty()) return true
  val repo = card.repo
  return repo.name.lowercase(Locale.ROOT).contains(keyword) ||
    repo.ownerLogin.lowercase(Locale.ROOT).contains(keyword) ||
    repo.fullName.lowercase(Locale.ROOT).contains(keyword) ||
    repo.description?.lowercase(Locale.ROOT)?.contains(keyword) == true
}

private fun libraryComparator(sort: LibrarySort): Comparator<RepoCard> {
  val tieBreak: Comparator<RepoCard> =
    compareBy<RepoCard> { it.repo.name.lowercase(Locale.ROOT) }
      .thenBy { it.repo.fullName.lowercase(Locale.ROOT) }
      .thenBy { it.repo.id }

  return when (sort.key) {
    LibrarySortKey.UPDATED_AT ->
      Comparator { a, b ->
        val left = a.repo.pushedAt ?: a.repo.updatedAt
        val right = b.repo.pushedAt ?: b.repo.updatedAt
        val primary =
          when {
            left == null && right == null -> 0
            left == null -> 1
            right == null -> -1
            left == right -> 0
            else -> {
              val natural = left.compareTo(right)
              if (sort.descending) -natural else natural
            }
          }
        if (primary != 0) primary else tieBreak.compare(a, b)
      }

    LibrarySortKey.STARS ->
      Comparator { a, b ->
        val natural = a.repo.stars.compareTo(b.repo.stars)
        val primary = if (sort.descending) -natural else natural
        if (primary != 0) primary else tieBreak.compare(a, b)
      }

    LibrarySortKey.NAME ->
      Comparator { a, b ->
        val natural =
          a.repo.name.lowercase(Locale.ROOT).compareTo(b.repo.name.lowercase(Locale.ROOT))
        val primary = if (sort.descending) -natural else natural
        if (primary != 0) primary else tieBreak.compare(a, b)
      }

    // SAVED_AT 在调用处单独处理（依赖仓库返回的保存顺序）。
    LibrarySortKey.SAVED_AT -> tieBreak
  }
}
